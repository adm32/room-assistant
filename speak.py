"""Speaks the wake name and similar phrases with many voices."""
import json, subprocess, sys, itertools
from pathlib import Path
from names import NAMES, SIMILAR, SIMILAR_HU, COMMON, COMMON_HU
name, scale = sys.argv[1], float(sys.argv[2]); N = NAMES[name]; PSG = Path("psg"); jobs = []
def job(out, texts, model, count, phonemes=False, **scales):
    count = max(20, int(count * scale)); Path("texts").mkdir(exist_ok=True); f = Path("texts") / (out.replace("/", "_") + ".txt"); f.write_text("\n".join(texts))
    cmd = [sys.executable, "-m", "piper_sample_generator", str(Path(f).resolve()), "--max-samples", str(count), "--output-dir", str(Path(out).resolve())]
    for m in model if isinstance(model, list) else [model]: cmd += ["--model", str(Path(m).resolve())]
    if str(model).endswith(".pt"): cmd += ["--batch-size", "40", "--slerp-weights", "0.5", "0.75", "0.95"]
    cmd += ["--length-scales", *scales.get("length", ["0.75", "0.9", "1.05", "1.25"]), "--noise-scales", *scales.get("noise", ["0.5", "0.667", "0.85"]), "--noise-scale-ws", "0.6", "0.8", "1.0"]
    if phonemes: cmd.append("--phoneme-input")
    jobs.append((out, cmd))
G = PSG / "models"; V = Path("voices"); hu = [V / "hu_HU-berta-medium.onnx", V / "hu_HU-anna-medium.onnx"]; test_hu = V / "hu_HU-imre-medium.onnx"
lib, de, nl = (G / f"{m}.pt" for m in ("en_US-libritts_r-medium", "de_DE-mls-medium", "nl_NL-mls-medium"))
job("yes/en", N["en"], lib, 5000); job("yes/phonemes", N["phonemes"], lib, 6000, True); job("yes/de", N["de"], de, 2500); job("yes/nl", N["nl"], nl, 1500); job("yes/hu", N["hu"], hu, 2500)
job("no/en", SIMILAR * 3 + COMMON, lib, 7000); job("no/hu", SIMILAR_HU * 3 + COMMON_HU, hu, 3500)
# Voices that aren't used for the training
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
            if code: failed.append(r[0]); print(Path("texts/" + r[0].replace("/", "_") + ".log").read_text()[-1500:], flush=True)
for out, cmd in todo:
    wait(4); Path(out).mkdir(parents=True, exist_ok=True)
    running.append((out, subprocess.Popen(cmd, cwd=PSG, stdout=subprocess.DEVNULL, stderr=open("texts/" + out.replace("/", "_") + ".log", "w"), env={**__import__("os").environ, "OMP_NUM_THREADS": "1"})))
wait(1); sys.exit(bool(failed))
