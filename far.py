"""Real people saying Hungarian commands, made to sound like someone 3 m away who faces another way."""
import asyncio, glob, io, re, statistics, sys, time
from math import gcd
import jiwer, numpy as np, pyarrow.parquet as pq, soundfile as sf
from num2words import num2words
from pyspeex_noise import AudioProcessor
from scipy.signal import fftconvolve, firwin2, lfilter, resample_poly
from wyoming.asr import Transcribe, Transcript
from wyoming.audio import AudioStart, AudioChunk, AudioStop
from wyoming.client import AsyncTcpClient
rng = np.random.default_rng(3); fl = sorted(glob.glob("en/**/*.wav", recursive=True))
def norm(t):
    t = re.sub(r"\d+", lambda m: " " + num2words(int(m[0]), lang="hu") + " ", t.lower().replace("%", " százalék"))
    return " ".join(re.sub(r"[^\w ]|_", " ", t).split())
def to16(a, sr):
    g = gcd(16000, sr); return a if sr == 16000 else resample_poly(a, 16000 // g, sr // g).astype(np.float32)
def level(a): return a[np.abs(a) > .05 * np.abs(a).max()].std()
rirs = []
for f in sorted(glob.glob("rirs/**/*.wav", recursive=True)):
    a, sr = sf.read(f, dtype="float32", always_2d=True); a = to16(a.mean(1), sr); a = a[np.argmax(np.abs(a)):]; e = np.cumsum(a[::-1] ** 2)[::-1]; t = np.argmax(e < e[0] / 1e3) / 16000
    if .15 < t < .7: rirs.append(a / np.abs(a).max())
print(len(rirs), "rooms")
SIDE = firwin2(257, [0, 500, 1000, 2000, 4000, 8000], [1, .9, .75, .5, .32, .2], fs=16000)
def far(a, r, side=True):  # The direct sound is weaker and duller when facing another way, the echo isn't
    direct = lfilter(SIDE, 1, a) * .7 if side else a; tail = r.copy(); tail[:80] = 0; tail /= max(1e-6, np.sqrt((tail ** 2).sum()))
    return direct + fftconvolve(a, tail)[:len(a)] * (.9 if side else .6)
def finish(a, rms, tv, snr, hiss=4):
    a = a / level(a) * rms
    if snr is not None: b = np.resize(tv, len(a)); a = a + b / level(b) * rms / 10 ** (snr / 20)
    return np.clip(np.round(a + rng.normal(0, hiss, len(a))), -32768, 32767)
def speex(a, gain, ns, mul=1.0):
    a = np.clip(a * mul, -32768, 32767).astype("<i2")
    if gain or ns:
        p = AudioProcessor(gain * 300, ns * -15); b = a.tobytes(); a = np.frombuffer(b"".join(p.Process10ms(b[i:i + 320]).audio for i in range(0, len(b) - 319, 320)), "<i2")
    return a.astype("<i2")
async def ask(pcm, language="hu"):
    pcm = pcm.astype("<i2").tobytes()
    async with AsyncTcpClient("127.0.0.1", 10300) as c:
        await c.write_event(Transcribe(language=language).event()); await c.write_event(AudioStart(16000, 2, 1).event())
        for i in range(0, len(pcm), 2048): await c.write_event(AudioChunk(16000, 2, 1, pcm[i:i + 2048]).event())
        t = time.perf_counter(); await c.write_event(AudioStop().event())
        while True:
            e = await c.read_event()
            if e is None: return ""
            if Transcript.is_type(e.type): return Transcript.from_event(e).text
async def report(label, utts, pcms, language="hu", show=0):
    hyp = [norm(await ask(p, language)) for p in pcms]; ref = [norm(u) for u in utts]; let = [jiwer.cer(a, b) for a, b in zip(ref, hyp)]
    print(f"RESULT {label:44} fully right {100 * np.mean([a == b for a, b in zip(ref, hyp)]):3.0f}%, nearly right {100 * np.mean([x <= .1 for x in let]):3.0f}%, wrong letters {100 * jiwer.cer(ref, hyp):5.1f}%, empty {100 * np.mean([not h for h in hyp]):.0f}%", flush=True)
    for a, b in list(zip(ref, hyp))[:show]: print("   ", a, "->", b)
async def main():
    part = sys.argv[1]; clips = []
    for r in pq.read_table("massive.parquet").to_pylist():
        a, sr = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float32", always_2d=True); a = to16(a.mean(1), sr); loud = np.flatnonzero(np.abs(a) > .03 * np.abs(a).max()); a = a[loud[0]:loud[-1] + 1]
        clips.append((r["utt"], a / np.abs(a).max()))
    utts = [u for u, _ in clips]; pad = lambda a, before=4800: np.concatenate([np.zeros(before), a, np.zeros(9600)]); tvs = [to16(*sf.read(rng.choice(fl), dtype="float32"))[4000:] for _ in clips]; rs = [rirs[rng.integers(len(rirs))] for _ in clips]
    near = [pad(a) for _, a in clips]; side = [far(pad(a), r) for (_, a), r in zip(clips, rs)]; face = [far(pad(a), r, False) for (_, a), r in zip(clips, rs)]
    await ask(np.zeros(16000)); make = lambda xs, rms, snr: [finish(x, rms, t, snr) for x, t in zip(xs, tvs)]
    if part == "language":
        for name, xs, rms, snr in (("close", near, 2500, None), ("3 m facing the phone", face, 250, None), ("3 m facing the TV", side, 150, None), ("3 m facing the TV, TV at 10 dB", side, 150, 10)):
            p = make(xs, rms, snr)
            for l in ("hu", "en"): await report(f"{name}, set to {l}", utts, p, l, 8 if snr is None else 0)
    elif part.startswith("cleaning"):
        p = make(side, 150, None if part.endswith("far") else 10)
        for gain, ns in ((0, 0), (0, 1), (0, 2), (0, 4), (15, 0), (31, 0), (15, 1), (31, 2), (31, 4)): await report(f"{part} gain {gain}, noise suppression {ns}", utts, [speex(x, gain, ns) for x in p])
    elif part == "gain":
        for rms in (400, 100, 40, 15):
            p = make(side, rms, None)
            for mul in (1, 4, 16): await report(f"speech level {rms}, times {mul}", utts, [speex(x, 0, 0, mul) for x in p])
    else:
        ch = to16(*(lambda a, sr: (a.mean(1), sr))(*sf.read("chime.flac", dtype="float32", always_2d=True))); p = make([far(pad(a, 1600), r) for (_, a), r in zip(clips, rs)], 150, None)
        await report("spoken at once, all sent", utts, p)
        for cut in (.3, .6, 1.1): await report(f"spoken at once, first {cut} s lost (now)", utts, [x[int(cut * 16000):] for x in p])
        for loud in (150, 600, 2400):
            c = ch / level(ch) * loud; await report(f"spoken at once, wake sound over it at {loud}", utts, [np.clip(x + np.pad(c, (3200, max(0, len(x))))[:len(x)], -32768, 32767) for x in p])
            await report(f"spoken after it, wake sound in front at {loud}", utts, [np.concatenate([np.clip(c, -32768, 32767), x]) for x in p])
asyncio.run(main())
