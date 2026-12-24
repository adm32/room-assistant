"""Sends Hungarian commands to the speech program the way Home Assistant does, and counts the mistakes."""
import asyncio, glob, json, re, statistics, sys, time
from math import gcd
import numpy as np, soundfile as sf, jiwer
from scipy.signal import resample_poly
from piper import PiperVoice, SynthesisConfig
from wyoming.asr import Transcribe, Transcript
from wyoming.audio import AudioStart, AudioChunk, AudioStop
from wyoming.client import AsyncTcpClient
FEW = len(sys.argv) > 1
HU = """Kapcsold fel a lámpát|Kapcsold le a lámpát|Kapcsold fel az asztali lámpát|Oltsd le a villanyt|Kapcsold le az összes lámpát|Állítsd a led szalagot pirosra|Állítsd a led szalagot kékre|Legyen a led szalag halványabb|Állítsd a fényerőt ötven százalékra|Kapcsold be a számítógépet|Kapcsold ki a számítógépet|Kapcsold ki a gépet|Kapcsold be a tévét|Halkítsd le a tévét|Hangosítsd fel a tévét|Némítsd le a tévét|Hány óra van|Milyen nap van ma|Milyen idő lesz holnap|Fog ma esni az eső|Hány fok van kint|Állíts be egy időzítőt tíz percre|Állíts be egy időzítőt öt percre|Mennyi van még hátra az időzítőből|Állítsd le az időzítőt|Ébressz fel holnap reggel hétkor|Játssz valami zenét|Állítsd meg a zenét|Következő szám|Mondj egy viccet|Mennyi százhuszonöt szorozva nyolccal|Ki volt Magyarország első királya|Hogy mondják angolul azt hogy szék|Mennyire van feltöltve a telefonom|Be van kapcsolva a számítógép|Kapcsold ki a konnektort|Tedd a tejet a bevásárlólistára|Jó éjszakát kapcsolj le mindent|Mit főzzek ma vacsorára|Mennyibe kerül egy repülőjegy Londonba""".split("|")
EN = """Turn on the desk lamp|Turn off the lights|Set the led strip to blue|Shut down the computer|Turn the volume down|What time is it|What's the weather like tomorrow|Set a timer for ten minutes|Play some music|Tell me a joke""".split("|")
NUM = {"50 százalékra": "ötven százalékra", "50-ra": "ötven százalékra", "10 percre": "tíz percre", "5 percre": "öt percre", "7-kor": "hétkor", "7 kor": "hétkor", "125": "százhuszonöt", "8-cal": "nyolccal", "8 cal": "nyolccal", "8-al": "nyolccal", "tv-t": "tévét", "tv": "tévé", "10 minutes": "ten minutes", "%-ra": " százalékra", "50 %": "ötven %", "50%": "ötven%"}
def norm(t):
    t = t.lower().replace("’", "'")
    for a, b in NUM.items(): t = t.replace(a, b)
    t = t.replace("50", "ötven").replace("led-", "led ").replace("ledszalag", "led szalag").replace("-", " ")
    return " ".join(re.sub(r"[^\w' ]", " ", t).split())
def to16(a, sr):
    a = a.astype(np.float32); g = gcd(16000, sr); return a if sr == 16000 else resample_poly(a, 16000 // g, sr // g).astype(np.float32)
rng = np.random.default_rng(3)
fl = sorted(glob.glob("raw/en_us/**/*.wav", recursive=True))
def noise(n):  # Two people talking and a hiss, like a TV
    out = np.zeros(n, np.float32)
    for f in rng.choice(fl, 2, replace=False):
        a = to16(*sf.read(f, dtype="float32")); a = np.resize(a[4000:], n); out += a / (a.std() + 1e-6)
    return out / out.std() + rng.normal(0, .3, n)
def mix(a, snr):
    b = noise(len(a)); lev = np.sqrt(np.mean(a[np.abs(a) > .02 * np.abs(a).max()] ** 2)); a = a + b / b.std() * lev / 10 ** (snr / 20); return a / np.abs(a).max() * .5
async def ask(a):
    pcm = (np.clip(a, -1, 1) * 32767).astype("<i2").tobytes()
    async with AsyncTcpClient("127.0.0.1", 10300) as c:
        await c.write_event(Transcribe(language="hu").event()); await c.write_event(AudioStart(16000, 2, 1).event())
        for i in range(0, len(pcm), 2048): await c.write_event(AudioChunk(16000, 2, 1, pcm[i:i + 2048]).event())
        t = time.perf_counter(); await c.write_event(AudioStop().event())
        while True:
            e = await c.read_event()
            if e is None: return "", time.perf_counter() - t
            if Transcript.is_type(e.type): return Transcript.from_event(e).text, time.perf_counter() - t
# What Home Assistant understands by itself, for a home with a few things in it
from hassil import Intents, recognize; from hassil.string_matcher import MatchSettings
from hassil.intents import TextSlotList
import home_assistant_intents as hai
try:
    data = hai.get_intents("hu"); INT = Intents.from_dict(data)
    names = TextSlotList.from_tuples([(n, n, {"domain": d}) for n, d in (("lámpa", "light"), ("asztali lámpa", "light"), ("led szalag", "light"), ("számítógép", "switch"), ("tévé", "media_player"), ("konnektor", "switch"))], name="name")
    areas = TextSlotList.from_tuples([("szoba", "szoba")], name="area")
    def local(t): return recognize(t, INT, slot_lists={"name": names, "area": areas, "floor": areas}, intent_context={"area": "szoba"}) is not None
    local("hány óra van")
except Exception as x: print("intents:", type(x), x); local = None
def report(name, rows):
    ref = [norm(r) for r, h, t, *_ in rows]; hyp = [norm(h) for r, h, t, *_ in rows]; ts = sorted(t for _, _, t, *_ in rows)
    print(f"RESULT {name}: {len(rows)} clips, wrong words {100 * jiwer.wer(ref, hyp):.1f}%, wrong letters {100 * jiwer.cer(ref, hyp):.1f}%, fully right {100 * np.mean([a == b for a, b in zip(ref, hyp)]):.0f}%, time {statistics.median(ts):.2f}s, slowest tenth {ts[int(len(ts) * .9)]:.2f}s", flush=True)
async def main():
    voices = {n: PiperVoice.load(f"voices/{n}.onnx") for n in ("berta", "anna", "imre")}
    def say(v, text, **k):
        c = list(v.synthesize(text, syn_config=SynthesisConfig(**k))); return np.concatenate([np.zeros(4800, np.float32), to16(np.concatenate([x.audio_float_array for x in c]), c[0].sample_rate), np.zeros(9600, np.float32)])
    clips = [(i, n, t, say(v, t + ".")) for i, t in enumerate(HU) for j, (n, v) in enumerate(voices.items()) if not FEW or i % 3 == j]
    await ask(clips[0][3])
    if local: print("Home Assistant itself understands", sum(bool(local(t)) for t in HU), "of", len(HU), "typed commands:", [t for t in HU if not local(t)])
    for label, snr in (("commands, quiet", None), ("commands, some noise (10 dB)", 10), ("commands, loud TV (5 dB)", 5)):
        rows = []
        for i, n, t, a in clips: h, s = await ask(a if snr is None else mix(a, snr)); rows.append((t, h, s, i, n))
        report(label, rows)
        if not FEW: report(label + ", same clips as the others", [r for r in rows if r[3] % 3 == list(voices).index(r[4])])
        for r in rows:
            if norm(r[0]) != norm(r[1]) and (snr is None or r[3] % 3 == 0): print("   ", r[4], "|", r[0], "->", r[1])
    pre = [(t, say(voices[list(voices)[i % 3]], "Dzsemini, " + t[0].lower() + t[1:] + ".")) for i, t in enumerate(HU[:24])]
    print("With the wake word in front:"); [print("   ", (await ask(a))[0]) for t, a in pre[:12]]
    v = PiperVoice.load("voices/l2arctic.onnx"); rows = []
    for i, t in enumerate(EN * (1 if FEW else 3)): h, s = await ask(say(v, t + ".", speaker_id=int(rng.integers(v.config.num_speakers)))); rows.append((t, h, s)); print("   ", t, "->", h) if norm(t) != norm(h) else None
    report("English commands with accents, while set to Hungarian", rows)
    files = {f.split("/")[-1]: f for f in glob.glob("raw/hu_hu/**/*.wav", recursive=True)}; rows = []; seen = set()
    for l in open("raw/hu_hu.tsv", encoding="utf8"):
        p = l.rstrip("\n").split("\t")
        if p[1] in files and p[0] not in seen and not re.search(r"\d", p[2]): seen.add(p[0]); rows.append((p[3], files[p[1]]))
    rows = rows[:60 if FEW else 150]; out = []
    for t, f in rows: h, s = await ask(to16(*sf.read(f, dtype="float32"))); out.append((t, h, s))
    report("real people reading long sentences", out); [print("   ", r[0], "\n     ->", r[1]) for r in out[:4]]
asyncio.run(main())
