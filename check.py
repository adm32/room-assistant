"""Compares the new wake name with the ones in the app: voices it has never heard, rooms, noise and hours of Hungarian speech."""
import random, sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
import numpy as np
from features import load, trim
CUTOFFS = [0.5, 0.7, 0.8, 0.85, 0.9, 0.93, 0.95, 0.97, 0.98, 0.99]; WINDOW = 5; NEW = "trained/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite"
def score(model, a):
    p = np.array(model.predict_clip(a.astype(np.float32), 10)); return np.convolve(p, np.ones(WINDOW) / WINDOW, "valid")
def run(job):
    what, path, arg = job; from microwakeword.inference import Model
    model = Model(path); rng = np.random.default_rng(1); random.seed(1)
    if what == "speech":
        x = np.concatenate([np.concatenate([load(f) * 0.8, np.zeros(8000, np.float32)]) for f in arg]); s = score(model, x); res = []
        for c in CUTOFFS:
            hits = np.flatnonzero(s > c); res.append(int(len(hits) > 0) + int((np.diff(hits) > 70).sum()))
        return what, path, len(x) / 16000 / 3600, res
    folder, condition = arg; noises = sorted(Path("background/audioset").glob("*.wav"))[-300:]; rirs = sorted(Path("rirs").glob("*.wav")); peaks = []
    from scipy.signal import fftconvolve
    for f in sorted(Path(folder).glob("*.wav")):
        a = trim(load(f)); a = np.concatenate([np.zeros(16000), a / np.abs(a).max() * 0.4, np.zeros(9600)])
        if condition != "clear":
            r = load(random.choice(rirs)); a = fftconvolve(a, r / np.sqrt((r**2).sum()))[:len(a)]
            n = load(random.choice(noises)); n = np.resize(n, len(a)); v = a[16000:-9600]; a = a + n * np.sqrt((v**2).mean() / max(1e-9, (n**2).mean()) / 10 ** (int(condition) / 10)); a = a / max(1, np.abs(a).max() / 0.9)
        a = a + rng.normal(0, 0.0008, len(a)); peaks.append(score(model, a)[25:].max())
    return folder, path, condition, [round(100 * float((np.array(peaks) > c).mean())) for c in CUTOFFS]
if __name__ == "__main__":
    speech = {k: sorted(Path(d).glob("*.wav")) for k, d in (("Hungarian", "hu/test"), ("English", "en/test"))}; models = {"name": NEW, "alexa": "alexa.tflite", "jarvis": "hey_jarvis.tflite"}; jobs = []
    for m in models.values(): jobs += [("speech", m, speech[k][i::3]) for k in speech for i in range(3)]
    for key, m in models.items(): jobs += [("wake", m, (str(g), c)) for g in sorted(Path(f"test/{key}").iterdir()) for c in ("clear", "10", "3")]
    with ProcessPoolExecutor(4) as p: res = list(p.map(run, jobs))
    print("RESULT cutoffs", CUTOFFS); langs = [k for k in speech for _ in range(3)] * len(models)
    for key, m in models.items():
        for lang in speech:
            r = [x for x, l in zip(res, langs) if x[1] == m and l == lang]; h = sum(x[2] for x in r); print(f"RESULT {key:6} wrong wakes in {h:.1f} h of {lang:9} speech", [sum(x[3][i] for x in r) for i in range(len(CUTOFFS))])
    for folder, m, condition, r in (x for x in res if x[0] != "speech"): print(f"RESULT woke up, {folder:24} {condition:>5}", r)
