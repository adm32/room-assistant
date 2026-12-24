"""Converts the downloaded background sounds and Hungarian speech to 16 kHz WAV files."""
import sys
from concurrent.futures import ProcessPoolExecutor
from math import gcd
from pathlib import Path
import numpy as np, soundfile as sf
from scipy.signal import resample_poly
def convert(job):
    src, dst = job
    try:
        a, sr = sf.read(src, dtype="float32", always_2d=True); a = a.mean(1); g = gcd(16000, sr); a = a if sr == 16000 else resample_poly(a, 16000 // g, sr // g)
        if len(a) > 8000 and np.abs(a).max() > 0.001: sf.write(dst, np.clip(a, -1, 1), 16000, subtype="PCM_16"); return len(a) / 16000
    except Exception: pass
    return 0
if __name__ == "__main__":
    jobs = []
    for src, dst in (a.split("=") for a in sys.argv[1:]):
        Path(dst).mkdir(parents=True, exist_ok=True); jobs += [(str(f), f"{dst}/{f.stem}.wav") for f in Path(src).rglob("*") if f.suffix in (".wav", ".flac", ".mp3")]
    with ProcessPoolExecutor(4) as p: s = list(p.map(convert, jobs, chunksize=16))
    print(len(jobs), "files,", round(sum(s) / 3600, 1), "hours")
