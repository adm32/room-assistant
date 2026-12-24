"""Compares the new "Gemini" with the one in the app: voices, rooms and noise it has never heard, and hours of speech."""
import random, sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
import numpy as np
from features import across, load, sound, talking, trim
MODELS = {"new": "trained/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite", "now": "gemini.tflite"}; WINDOWS = (3, 5, 8); PAUSE = 70
CONDITIONS = {"clear": (None, None, None), "room, noise 10 dB": (0, 10, None), "room, noise 3 dB": (0, 3, None), "turned away": (1, None, None), "turned away, noise 10 dB": (1, 10, None), "turned away, TV 10 dB": (1, None, 10), "turned away, TV 5 dB": (1, None, 5)}
def average(p, window): return np.convolve(p, np.ones(window) / window, "valid")
def run(job):
    what, path, arg = job; from microwakeword.inference import Model
    model = Model(path); rng = np.random.default_rng(1); random.seed(1); score = lambda a: np.array(model.predict_clip(a.astype(np.float32), 10))
    if what == "speech":  # The highest score of each stretch, so that wakes can be counted for any cutoff
        x = np.concatenate([np.concatenate([load(f) * 0.8, np.zeros(8000, np.float32)]) for f in arg]); p = score(x)
        return len(x) / 16000 / 3600, {w: [float(s[i:i + PAUSE].max()) for s in (average(p, w),) for i in range(0, len(s), PAUSE)] for w in WINDOWS}
    folder, condition = arg; turned, noise, tv = CONDITIONS[condition]; rooms = sound("rirs_test"); noises = sound("background_test"); talk = sound("en/test"); peaks = {w: [] for w in WINDOWS}
    for f in sound(folder):
        a = trim(load(f)); a = np.concatenate([np.zeros(16000), a / np.abs(a).max() * 0.4, np.zeros(9600)]).astype(np.float32); name = a[16000:-9600]
        if turned is not None: a = across(a, load(random.choice(rooms)), turned, random.uniform(0.6, 1.5))
        loud = np.sqrt((name ** 2).mean())
        if noise is not None: n = np.resize(load(random.choice(noises)), len(a)); a = a + n * loud / max(1e-5, np.sqrt((n ** 2).mean())) / 10 ** (noise / 20)
        if tv is not None: a = talking(a, load(random.choice(talk)), tv)
        a = a / max(1, np.abs(a).max() / 0.9) * 0.1; p = score(a + rng.normal(0, 0.0001, len(a)))
        for w in WINDOWS: peaks[w].append(float(average(p, w)[25:].max()))
    return peaks
if __name__ == "__main__":
    speech = {"Hungarian": sound("hu/test"), "English": sound("en/test")}; folders = [str(g) for g in sorted(Path("test/name").iterdir())]
    jobs = [("speech", m, speech[k][i::4]) for m in MODELS.values() for k in speech for i in range(4)] + [("wake", m, (g, c)) for m in MODELS.values() for c in CONDITIONS for g in folders]
    with ProcessPoolExecutor(4) as p: res = list(p.map(run, jobs))
    for key, m in MODELS.items():
        hours = sum(r[0] for j, r in zip(jobs, res) if j[0] == "speech" and j[1] == m)
        for w in WINDOWS:
            wrong = np.sort(np.concatenate([r[1][w] for j, r in zip(jobs, res) if j[0] == "speech" and j[1] == m]))[::-1]
            for allowed in (3, 8, 15, 25):
                cutoff = float(wrong[allowed]); got = {c: [np.array(r[w]) > cutoff for j, r in zip(jobs, res) if j[0] == "wake" and j[1] == m and j[2][1] == c] for c in CONDITIONS}
                hu = {c: round(100 * np.mean(np.concatenate([x for x, g in zip(v, folders) if "/hu_" in g]))) for c, v in got.items()}; other = {c: round(100 * np.mean(np.concatenate([x for x, g in zip(v, folders) if "/hu_" not in g]))) for c, v in got.items()}
                print(f"RESULT {key} window {w} cutoff {cutoff:.3f} {allowed:2} wrong in {hours:.1f} h | Hungarian", *hu.values(), "| English", *other.values(), flush=True)
    print("RESULT columns:", ", ".join(CONDITIONS))
