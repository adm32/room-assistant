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
def sound(folder): return sorted(Path(folder).glob("*.wav"))
def level(a): return float(np.sqrt(np.mean(a[np.abs(a) > 0.05 * np.abs(a).max()] ** 2))) + 1e-6
def across(a, room, turned, distance):
    """Someone across the room. turned: 1 when facing 90 degrees away, which dulls the direct sound but not the echo."""
    from scipy.signal import fftconvolve, firwin2, lfilter
    away = 10 ** (np.array([0, 1, 2.5, 6, 10, 14]) * -turned / 20); direct = lfilter(firwin2(129, [0, 500, 1000, 2000, 4000, 8000], away, fs=16000), 1, np.concatenate([a, np.zeros(64)]))[64:]
    r = room[np.argmax(np.abs(room)):].copy(); r[:48] = 0; r /= np.sqrt((r ** 2).sum()) + 1e-9
    return (direct + distance * fftconvolve(a, r)[:len(a)]).astype(np.float32)
def talking(a, other, snr):
    """Someone else talks at the same time, like on TV."""
    start = random.randrange(max(1, len(other) - len(a))); b = np.resize(other[start:start + len(a)], len(a)); return (a + b * level(a) / level(b) / 10 ** (snr / 20)).astype(np.float32)
def pitch(a, factor):
    """A higher or deeper voice, that is also faster or slower."""
    return resample_poly(a, 100, max(1, round(100 * factor))).astype(np.float32)
def whisper(a, rng=np.random):
    """Keeps how the mouth is shaped, but replaces the voice with breath."""
    from scipy.signal import istft, stft
    from scipy.ndimage import gaussian_filter1d
    f, _, s = stft(a, 16000, nperseg=400, noverlap=300); _, _, n = stft(rng.standard_normal(len(a)), 16000, nperseg=400, noverlap=300); size = gaussian_filter1d(np.abs(s), 3.5, axis=0)
    out = istft(size * n / (np.abs(n) + 1e-9) * np.clip(f / 900, 0.05, 1)[:, None], 16000, nperseg=400, noverlap=300)[1]
    return (np.resize(out, len(a)) / (np.abs(out).max() + 1e-6) * np.abs(a).max()).astype(np.float32)
def shout(a): return (np.tanh(np.append(a[0], a[1:] - 0.7 * a[:-1]) / (np.abs(a).max() + 1e-6) * 6) * 0.5).astype(np.float32)
def faster(a, speed):
    """The same voice speaking faster: leaves out pieces where the sound repeats itself."""
    n, hop, seek = 400, 200, 100; size = int(len(a) / speed); a = np.concatenate([np.zeros(seek), a, np.zeros(3 * n)]); out = np.zeros(size + 2 * n); window = np.hanning(n + 1)[:n]; start = seek
    for k in range(size // hop + 1):
        if k:
            want = min(int(k * hop * speed), len(a) - n - 2 * seek - 1); start = want + int(np.argmax(np.correlate(a[want:want + 2 * seek + n], a[start + hop:start + hop + n], "valid")[:2 * seek])) if start + hop + n <= len(a) else want
        out[k * hop:k * hop + n] += a[start:start + n] * window
    return out[:size].astype(np.float32)
def hurried(a, speed=None):
    """Someone who rushes: faster, and often the end of the word is nearly swallowed."""
    speed = min(speed or random.uniform(1.15, 1.9), max(1, len(a) / 3500)); a = faster(a, speed)
    if random.random() < 0.4: a = a * np.linspace(1, 10 ** (-random.uniform(3, 14) / 20), len(a), dtype=np.float32)
    return a.astype(np.float32)
def attach(a, b, overlap):
    """Two words without a pause: the end of the first one melts into the second."""
    n = min(overlap, len(a), len(b)); fade = np.linspace(0, 1, n, dtype=np.float32); return np.concatenate([a[:len(a) - n], a[len(a) - n:] * (1 - fade) + b[:n] * fade, b[n:]]).astype(np.float32)
def odd(a):
    """Someone who makes a strange voice."""
    x = random.random()
    if x < 0.3: return pitch(a, random.uniform(0.78 if len(a) < 14400 else 1, 1.35))
    return whisper(a) if x < 0.36 else shout(a) if x < 0.42 else a
def moving(a, room, other):
    """Someone who walks and turns around while they speak."""
    t = np.linspace(0, 1, len(a), dtype=np.float32); before = across(a, room, random.random(), random.uniform(0.2, 1.6)); after = across(a, other, random.random(), random.uniform(0.2, 1.6))
    steps = random.uniform(0, 3) * np.sin(2 * np.pi * (random.uniform(1.2, 2.6) * t * len(a) / 16000 + random.random())); gain = random.uniform(-10, 0) * (1 - t) + random.uniform(-10, 0) * t + steps
    return ((before * (1 - t) + after * t) * 10 ** (gain / 20)).astype(np.float32)
def build(job):
    kind, split, files, repeat, slide, part = job; seed = zlib.crc32(f"{kind}{split}{part}".encode()); random.seed(seed); np.random.seed(seed)
    from mmap_ninja.ragged import RaggedMmap
    from microwakeword.audio.augmentation import Augmentation
    from microwakeword.audio.audio_utils import generate_features_for_clip
    speech = sound("hu/train") + sound("en/train"); rooms = [load(f) for f in sound("rirs")]
    def hard(a):
        x = random.random()
        if x < 0.25: a = moving(a, random.choice(rooms), random.choice(rooms))
        elif x < 0.75: a = across(a, random.choice(rooms), random.random() ** 0.5 if random.random() < 0.7 else 0, random.uniform(0.3, 1.8))
        if random.random() < 0.35: a = talking(a, load(random.choice(speech)), random.uniform(-2, 15))
        return a / max(1e-6, np.abs(a).max()) * 0.5
    if kind == "hungarian":
        def spectrograms():
            for f in files:
                a = load(f); yield generate_features_for_clip(a * random.uniform(0.1, 1.2), 10)
                yield generate_features_for_clip(hard(odd(a)) * random.uniform(0.01, 1.5), 10)
    else:
        augment = Augmentation(augmentation_duration_s=3.2, impulse_paths=["rirs"], background_paths=["background/fma", "background/audioset"], background_min_snr_db=-5, background_max_snr_db=15, min_gain_db=-35,
            augmentation_probabilities={"SevenBandParametricEQ": 0.2, "TanhDistortion": 0.1, "PitchShift": 0.2, "BandStopFilter": 0.1, "AddColorNoise": 0.15, "AddBackgroundNoise": 0.7, "Gain": 1.0, "RIR": 0.15})
        def spectrograms():
            for _ in range(repeat):
                for f in files:
                    a = trim(load(f)); a = odd(hurried(a) if random.random() < 0.4 else a); a = a / np.abs(a).max() * 0.5; after = int(random.uniform(0.17, 0.22) * 16000); tail = np.zeros(after, np.float32)
                    if random.random() < 0.4:  # A command that starts right after the name
                        s = trim(load(random.choice(speech))); gap = int(random.uniform(0, 0.15) * 16000); s = s[:after - gap]; s = s / max(0.01, np.abs(s).max()) * 0.4; tail[gap:gap + len(s)] = s
                    parts = [a, tail]
                    if random.random() < 0.3:  # Everything in one breath
                        s = load(random.choice(speech)); start = random.randrange(max(1, len(s) - 2 * after - 6000)); s = faster(s[start:start + 2 * after + 6000], random.uniform(1, 1.6)); n = random.randrange(160, 1100); s = s[:after + n]; parts = [attach(a, s / max(0.01, np.abs(s).max()) * random.uniform(0.25, 0.5), n)]
                    if random.random() < 0.25:
                        s = load(random.choice(speech)); n = min(len(s), 24000); parts = [s[-n:] / max(0.01, np.abs(s[-n:]).max()) * 0.4, np.zeros(int(random.uniform(0.05, 0.4) * 16000), np.float32)] + parts
                    x = generate_features_for_clip(augment.augment_clip(hard(np.concatenate(parts).astype(np.float32))), 10)
                    for i in range(slide): yield x[i:len(x) - slide + 1 + i]
    d = OUT / kind / split; d.mkdir(parents=True, exist_ok=True); RaggedMmap.from_generator(out_dir=str(d / f"part{part}_mmap"), sample_generator=spectrograms(), batch_size=100, verbose=False)
    return f"{kind} {split} {part}: {len(files)} clips"
if __name__ == "__main__":
    jobs = []; rng = random.Random(5)
    for kind in ("yes", "no"):
        files = sorted(Path(kind).rglob("*.wav"))
        if kind == "yes":
            sizes = {f: len(trim(load(f))) / 16000 for f in files}; files = [f for f in files if 0.22 < sizes[f] < 1.2]; print("name clips", len(files), "of", len(sizes), "median s", round(float(np.median(list(sizes.values()))), 2), flush=True)
        rng.shuffle(files); n = len(files) // 12
        for split, part_files, repeat, slide in (("testing", files[:n], 1, 1), ("validation", files[n:2 * n], 1, 10), ("training", files[2 * n:], 3 if kind == "yes" else 2, 10)):
            jobs += [(kind, split, part_files[i::PARTS], repeat, slide, i) for i in range(PARTS)]
    hu = sound("hu/train") + sound("en/train"); rng.shuffle(hu); jobs += [("hungarian", "training", hu[i::PARTS], 1, 1, i) for i in range(PARTS)]
    with ProcessPoolExecutor(4) as p:
        for r in p.map(build, jobs): print(r, flush=True)
