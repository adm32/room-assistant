"""Mixes the spoken phrases with rooms and noise and writes the training data."""
import random, sys, zlib
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
import numpy as np, soundfile as sf
from scipy.signal import resample_poly
OUT = Path("features"); PARTS = 4
def load(f):
    a, sr = sf.read(f, dtype="float32")
    return a if sr == 16000 else resample_poly(a, 320, 441).astype(np.float32) if sr == 22050 else sys.exit(f"{f}: {sr} Hz")
def trim(a):
    loud = np.flatnonzero(np.abs(a) > 0.02 * np.abs(a).max()); return a[loud[0]:loud[-1] + 1]
def build(job):
    kind, split, files, repeat, slide, part = job; seed = zlib.crc32(f"{kind}{split}{part}".encode()); random.seed(seed); np.random.seed(seed)
    from mmap_ninja.ragged import RaggedMmap
    from microwakeword.audio.augmentation import Augmentation
    from microwakeword.audio.audio_utils import generate_features_for_clip
    speech = sorted(Path("hu/train").glob("*.wav"))
    if kind == "hungarian":
        def spectrograms():
            for f in files: yield generate_features_for_clip(load(f) * random.uniform(0.1, 1.2), 10)
    else:
        augment = Augmentation(augmentation_duration_s=3.2, impulse_paths=["rirs"], background_paths=["background/fma", "background/audioset"], background_min_snr_db=-3, background_max_snr_db=15, min_gain_db=-35,
            augmentation_probabilities={"SevenBandParametricEQ": 0.2, "TanhDistortion": 0.1, "PitchShift": 0.2, "BandStopFilter": 0.1, "AddColorNoise": 0.15, "AddBackgroundNoise": 0.7, "Gain": 1.0, "RIR": 0.6})
        def spectrograms():
            for _ in range(repeat):
                for f in files:
                    a = trim(load(f)); a = a / np.abs(a).max() * 0.5; after = int(random.uniform(0.17, 0.22) * 16000); tail = np.zeros(after, np.float32)
                    if random.random() < 0.4:  # A command that starts right after the name
                        s = trim(load(random.choice(speech))); gap = int(random.uniform(0, 0.15) * 16000); s = s[:after - gap]; s = s / max(0.01, np.abs(s).max()) * 0.4; tail[gap:gap + len(s)] = s
                    parts = [a, tail]
                    if random.random() < 0.25:
                        s = load(random.choice(speech)); n = min(len(s), 24000); parts = [s[-n:] / max(0.01, np.abs(s[-n:]).max()) * 0.4, np.zeros(int(random.uniform(0.05, 0.4) * 16000), np.float32)] + parts
                    x = generate_features_for_clip(augment.augment_clip(np.concatenate(parts).astype(np.float32)), 10)
                    for i in range(slide): yield x[i:len(x) - slide + 1 + i]
    d = OUT / kind / split; d.mkdir(parents=True, exist_ok=True); RaggedMmap.from_generator(out_dir=str(d / f"part{part}_mmap"), sample_generator=spectrograms(), batch_size=100, verbose=False)
    return f"{kind} {split} {part}: {len(files)} clips"
if __name__ == "__main__":
    jobs = []; rng = random.Random(5)
    for kind in ("yes", "no"):
        files = sorted(Path(kind).rglob("*.wav"))
        if kind == "yes":
            sizes = {f: len(trim(load(f))) / 16000 for f in files}; files = [f for f in files if 0.25 < sizes[f] < 1.2]; print("name clips", len(files), "of", len(sizes), "median s", round(float(np.median(list(sizes.values()))), 2), flush=True)
        rng.shuffle(files); n = len(files) // 12
        for split, part_files, repeat, slide in (("testing", files[:n], 1, 1), ("validation", files[n:2 * n], 1, 10), ("training", files[2 * n:], 2 if kind == "yes" else 1, 10)):
            jobs += [(kind, split, part_files[i::PARTS], repeat, slide, i) for i in range(PARTS)]
    hu = sorted(Path("hu/train").glob("*.wav")); jobs += [("hungarian", "training", hu[i::PARTS], 1, 1, i) for i in range(PARTS)]
    with ProcessPoolExecutor(4) as p:
        for r in p.map(build, jobs): print(r, flush=True)
