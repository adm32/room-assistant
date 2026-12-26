"""Speaks the wake name and similar phrases with many voices."""
import json, os, random, shutil, subprocess, sys, itertools, unicodedata
from pathlib import Path
from names import NAMES, SOFT, SIMILAR, SIMILAR_HU, COMMON, COMMON_HU
name, scale = sys.argv[1], float(sys.argv[2]); N = NAMES[name]; PSG = Path("psg"); jobs = []
# The generator's memory grows with every batch, so big jobs run as many short processes. Each one gets
# random voice pairs and speeds, or they would all start with the same ones.
CHUNK = int(os.environ.get("CHUNK", 1000)); source = PSG / "piper_sample_generator/__main__.py"; code = source.read_text()
if "import random" not in code:
    a = "speakers_iter = it.cycle(it.product(range(num_speakers), range(num_speakers)))"; b = """    settings_iter = it.cycle(
        it.product(
            slerp_weights,
            length_scales,
            noise_scales,
            noise_scale_ws,
        )
    )"""
    assert code.count(a) == 1 and code.count(b) == 1
    code = code.replace(a, "speakers_iter = ((random.randrange(num_speakers), random.randrange(num_speakers)) for _ in it.count())")
    code = code.replace(b, "    settings_iter = list(it.product(slerp_weights, length_scales, noise_scales, noise_scale_ws)); random.shuffle(settings_iter); settings_iter = it.cycle(settings_iter)")
    source.write_text(code.replace("import os\n", "import os\nimport random\n", 1))
def job(out, texts, model, count, phonemes=False, **scales):
    count = max(20, int(count * scale))
    if str(model).endswith(".pt") and count > CHUNK and "#" not in out:
        for i in range(0, count, CHUNK): job(f"{out}#{i}", random.sample(texts, len(texts)), model, min(CHUNK, count - i) / scale, phonemes, **scales)
        return
    Path("texts").mkdir(exist_ok=True); f = Path("texts") / (out.replace("/", "_") + ".txt"); f.write_text("\n".join(texts))
    cmd = [sys.executable, "-m", "piper_sample_generator", str(Path(f).resolve()), "--max-samples", str(count), "--output-dir", str(Path(out).resolve())]
    for m in model if isinstance(model, list) else [model]: cmd += ["--model", str(Path(m).resolve())]
    if str(model).endswith(".pt"): cmd += ["--batch-size", "40", "--slerp-weights", "0.5", "0.75", "0.95"]
    cmd += ["--length-scales", *scales.get("length", ["0.75", "0.9", "1.05", "1.25"]), "--noise-scales", *scales.get("noise", ["0.5", "0.667", "0.85"]), "--noise-scale-ws", "0.6", "0.8", "1.0"]
    if phonemes: cmd.append("--phoneme-input")
    jobs.append((out, cmd))
G = PSG / "models"; V = Path("voices"); hu = [V / "hu_HU-berta-medium.onnx", V / "hu_HU-anna-medium.onnx"]; test_hu = V / "hu_HU-imre-medium.onnx"
lib, de, nl = (G / f"{m}.pt" for m in ("en_US-libritts_r-medium", "de_DE-mls-medium", "nl_NL-mls-medium"))
# The German and Dutch voices stretch a single word to 3 to 17 seconds, which is useless and fills the memory
PACE = ["0.6", "0.75", "0.9", "1.05", "1.25", "1.5"]
job("yes/en", N["en"], lib, 6000, length=PACE); job("yes/phonemes", N["phonemes"], lib, 8000, True, length=PACE); job("yes/hu", N["hu"], hu, 2500)
job("no/en", SIMILAR * 3 + COMMON, lib, 9000, length=PACE); job("no/hu", SIMILAR_HU * 3 + COMMON_HU, hu, 3500)
# People from many countries. Each voice says the name in its own way, and similar words that must be ignored
def able(folder):
    """The voices that know all sounds of the name."""
    needed = {c for p in N["phonemes"] for c in unicodedata.normalize("NFD", p)}; good = []
    for f in sorted(Path(folder).glob("*.onnx")):
        c = json.loads(Path(f"{f}.json").read_text(encoding="utf-8")); missing = needed - set(c["phoneme_id_map"])
        if c.get("phoneme_type", "espeak") == "espeak" and len(missing) < 3: good.append((f, c.get("num_speakers", 1)))
        else: print("left out", f.name, missing, flush=True)
    return good
for f, speakers in able("voices/accents"):
    count = 130 if speakers == 1 else min(600, 70 * speakers)
    job(f"yes/{f.stem}", random.sample(N["phonemes"], len(N["phonemes"])), f, count, True, length=["0.7", "0.85", "1.0", "1.2", "1.4"])
    job(f"no/{f.stem}", random.sample(SIMILAR, len(SIMILAR)) + COMMON, f, count * 0.7, length=["0.7", "0.85", "1.0", "1.2", "1.4"])
# Voices that aren't used for the training
for f, speakers in able("voices/unknown"): job(f"test/name/foreign_{f.stem}", SOFT["phonemes"][:4], f, 24 / scale, True, length=["0.85", "1.0", "1.2"])
vctk, accents = V / "en_GB-vctk-medium.onnx", V / "en_US-l2arctic-medium.onnx"
for key, text, hungarian in (("name", "Gemini", {"dzsemini": "Dzsemini", "dzseminaj": "Dzsemináj", "gemini": "Gemini"}), ("alexa", "Alexa", {"alexa": "Alexa"}), ("jarvis", "Hey Jarvis", {"jarvis": "Héj, dzsárvisz"})):
    job(f"test/{key}/british", [text], vctk, 109 / scale, length=["1.0"]); job(f"test/{key}/accents", [text], accents, 72 / scale, length=["0.9", "1.0", "1.15"], noise=["0.667"])
    for k, t in hungarian.items(): job(f"test/{key}/hu_{k}", [t], V / "hu_HU-imre-medium.onnx", 40 / scale)
running = []; todo = list(jobs); failed = []
def wait(limit):
    while len(running) >= limit:
        for r in list(running):
            try: code = r[1].wait(timeout=0.5)
            except subprocess.TimeoutExpired: continue
            running.remove(r); print(r[0], "exit", code, len(list(Path(r[0]).glob("*.wav"))), flush=True)
            if "#" in r[0]: # Back together with the other parts
                folder, part = r[0].split("#"); Path(folder).mkdir(parents=True, exist_ok=True)
                for f in Path(r[0]).glob("*.wav"): f.rename(Path(folder) / f"{part}_{f.name}")
                shutil.rmtree(r[0])
            if code: failed.append(r[0]); print(Path("texts/" + r[0].replace("/", "_") + ".log").read_text()[-1500:], flush=True)
for out, cmd in todo:
    wait(4); Path(out).mkdir(parents=True, exist_ok=True)
    running.append((out, subprocess.Popen(cmd, cwd=PSG, stdout=subprocess.DEVNULL, stderr=open("texts/" + out.replace("/", "_") + ".log", "w"), env={**__import__("os").environ, "OMP_NUM_THREADS": "1"})))
wait(1); print("samples", {d: len(list(Path(d).glob("*.wav"))) for d in sorted({o.split("#")[0] for o, _ in jobs})}); print(subprocess.run(["free", "-m"], capture_output=True, text=True).stdout); sys.exit(bool(failed))
