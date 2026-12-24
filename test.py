"""Real people saying Hungarian voice-assistant commands (Speech-MASSIVE), sent the way Home Assistant does."""
import asyncio, glob, io, re, statistics, sys, time
from math import gcd
import jiwer, numpy as np, pyarrow.parquet as pq, soundfile as sf
from num2words import num2words
from scipy.signal import resample_poly
from wyoming.asr import Transcribe, Transcript
from wyoming.audio import AudioStart, AudioChunk, AudioStop
from wyoming.client import AsyncTcpClient
N = int(sys.argv[1]); rng = np.random.default_rng(3); fl = sorted(glob.glob("en/**/*.wav", recursive=True))
def norm(t):
    t = re.sub(r"\d+", lambda m: " " + num2words(int(m[0]), lang="hu") + " ", t.lower().replace("%", " százalék"))
    return " ".join(re.sub(r"[^\w ]|_", " ", t).split())
def to16(a, sr):
    g = gcd(16000, sr); return a if sr == 16000 else resample_poly(a, 16000 // g, sr // g).astype(np.float32)
def mix(a, snr):  # A person talking on TV
    b = np.resize(to16(*sf.read(rng.choice(fl), dtype="float32"))[4000:], len(a)); lev = np.sqrt(np.mean(a[np.abs(a) > .05 * np.abs(a).max()] ** 2)); lb = np.sqrt(np.mean(b[np.abs(b) > .05 * np.abs(b).max()] ** 2))
    a = a + b / lb * lev / 10 ** (snr / 20); return a / np.abs(a).max() * .5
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

async def main():
    t = pq.read_table("massive.parquet"); print(t.column_names, t.num_rows); rows = t.to_pylist(); clips = []
    for r in rows[:N]:
        a, sr = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float32", always_2d=True); a = to16(a.mean(1), sr); clips.append((r["utt"], a / (np.abs(a).max() + 1e-6) * .5))
    print("seconds:", round(statistics.median(len(a) / 16000 for _, a in clips), 1)); await ask(clips[0][1])
    for label, snr in (("quiet", None), ("TV at 10 dB", 10)):
        out = [(u, *await ask(a if snr is None else mix(a, snr))) for u, a in clips]
        for m in sorted({40, 60, N}):
            if m > N: continue
            o = out[:m]; ref = [norm(x[0]) for x in o]; hyp = [norm(x[1]) for x in o]; ts = sorted(x[2] for x in o); let = [jiwer.cer(a, b) for a, b in zip(ref, hyp)]
            print(f"RESULT {label}, first {m}: wrong words {100 * jiwer.wer(ref, hyp):.1f}%, wrong letters {100 * jiwer.cer(ref, hyp):.1f}%, fully right {100 * np.mean([a == b for a, b in zip(ref, hyp)]):.0f}%, nearly right {100 * np.mean([x <= .1 for x in let]):.0f}%, time {statistics.median(ts):.2f}s, slowest tenth {ts[int(len(ts) * .9)]:.2f}s", flush=True)
        for u, h, s in out[:40]: print("   ", "=" if norm(u) == norm(h) else "x", u, "->", h)
asyncio.run(main())
