"""python rays_music.py out.wav seconds [cut cut ...] : the soundtrack of the film of the sun's rays, synthesised here.
No beat: a drone on D, a chord for each shot that changes on the cut (one every ten seconds in a long shot), bells picked from the
chord, a swell into every cut and a low note under it; it opens out of silence and dies away under the signature.
seconds: the film's length; cuts: when each shot after the first comes, in seconds (rays_montage.py gives them)."""
import sys
import numpy as np
from scipy.signal import butter, sosfilt, fftconvolve
from scipy.io import wavfile

SR = 48000
out, T = sys.argv[1], float(sys.argv[2])
cuts = sorted(float(v) for v in sys.argv[3:])
L = int(round(T * SR))
rng = np.random.default_rng(7)

def t_(d): return np.arange(int(d * SR)) / SR
def note(n): return 440 * 2 ** ((n - 69) / 12)
def flt(x, f, kind='low', o=2): return sosfilt(butter(o, np.array(f) / (SR / 2), kind, output='sos'), x, axis=0)
def smooth(x): x = np.clip(x, 0, 1); return x * x * (3 - 2 * x)

def add(bus, sig, t, g=1.0, pan=0.0):
    """placed at t; what runs past the end of the film is dropped"""
    if sig.ndim == 1: sig = np.stack([sig * np.cos((pan + 1) * np.pi / 4), sig * np.sin((pan + 1) * np.pi / 4)], 1) * 1.2
    i = int(round(t * SR))
    if i < 0: sig, i = sig[-i:], 0
    n = min(len(sig), L - i)
    if n > 0: bus[i:i + n] += sig[:n] * g

def saw(f, d): return 2 * ((t_(d) * f + rng.random()) % 1) - 1

def sweep(x, f0, f1, n=24):
    """a low-pass that goes from f0 to f1, in overlapping slices"""
    y = np.zeros_like(x); N = len(x); h = N // n + 1; w = np.hanning(2 * h)
    for k in range(-1, n):
        a = max(0, k * h); b = min(N, (k + 2) * h); pre = max(0, a - 4096)
        if a >= b: continue
        f = min(18000, f0 * (f1 / f0) ** (np.clip(k + 1, 0, n) / n))
        y[a:b] += flt(x[pre:b], f)[a - pre:] * w[a - k * h:a - k * h + b - a][(slice(None),) + (None,) * (x.ndim - 1)]
    return y

def level(t):
    """how full the music is along the film: it grows to the middle and comes down to the end"""
    return float(np.interp(t / T, [0, .12, .45, .58, .72, .88, 1], [.35, .6, .85, 1., .8, .6, .4]))

# the shots, a long one cut in equal parts: a chord each
edges = [0.0] + [c for c in cuts if 0 < c < T] + [T]
segs = []
for a, b in zip(edges, edges[1:]):
    n = int(np.ceil((b - a) / 10.0)) if b - a > 12.5 else 1            # a long shot: a chord every ten seconds or less
    segs += [(a + (b - a) * k / n, a + (b - a) * (k + 1) / n) for k in range(n)]
DM9, BB7, F9, C9, GM7, AM7, DSUS = ((50, 57, 62, 64, 65), (46, 53, 57, 62, 65), (41, 53, 57, 60, 67), (48, 55, 60, 62, 64),
                                    (43, 55, 58, 62, 65), (45, 52, 57, 60, 67), (50, 57, 62, 64, 69))
PROG = [DM9, BB7, F9, C9, GM7, BB7, C9, DM9, F9, AM7, BB7, C9, GM7]
chords = [PROG[k % len(PROG)] for k in range(len(segs))]
chords[-1] = DSUS
if len(chords) > 1 and chords[-2] in (DSUS, DM9): chords[-2] = C9

pads, bass, bells, fx = (np.zeros((L, 2)) for _ in range(4))
for (a, b), c in zip(segs, chords):
    d = b - a; lv = level((a + b) / 2); tail = 3.2; n = int((d + tail) * SR)
    x = np.zeros((n, 2))
    for m in c:
        for dt in (-.0085, -.004, .0035, .0078):
            s = saw(note(m) * (1 + dt), d + tail)[:n]; p = np.sign(dt) * .7; x += np.stack([s * (1 - p), s * (1 + p)], 1)
    f = 640 * 2 ** (2.3 * lv)
    x = sweep(x, f * .75, f * 1.35)                                   # each chord opens while it lasts
    x = flt(x, 120, 'high')                                           # the low end is the bass's
    t = np.arange(n) / SR
    env = smooth(t / min(2.4, d / 2.5)) * smooth((d + tail - t) / tail)   # the next chord comes in under this one's tail
    add(pads, x * env[:, None], a - .6, .050 * (.6 + .4 * lv))
    root = note(c[0] - 12)
    lo = (np.sin(2 * np.pi * root * t) + .30 * np.sin(2 * np.pi * 2 * root * t + 1.0) + .12 * np.sin(2 * np.pi * 3 * root * t)) * env
    add(bass, lo, a - .6, .11 * (.5 + .5 * lv))
    glass = sum(np.sin(2 * np.pi * note(m + o) * t + rng.random() * 6.28) * (.55 + .45 * np.sin(2 * np.pi * rng.uniform(.12, .4) * t + rng.random() * 6.28)) * g
                for m in c[1:4] for o, g in ((24, 1.), (36, .45)))          # the same notes far above, each coming and going
    add(pads, glass * env, a - .6, .011 * (.4 + .6 * lv), rng.uniform(-.4, .4))
    # bells: notes of the chord, higher, at uneven moments, each with two echoes
    k = 0.0
    while k < d - .4:
        if rng.random() < .30 + .45 * lv:
            m = c[1 + rng.integers(len(c) - 1)] + 12 * (1 + rng.integers(2)) + (12 if rng.random() < .15 else 0)
            s = t_(1.6); fq = note(m)
            w = np.sin(2 * np.pi * fq * s + 2.2 * np.exp(-7 * s) * np.sin(2 * np.pi * 2.0 * fq * s)) * np.exp(-4.2 * s) * smooth(s / .004)
            g = .10 * (.5 + .5 * lv) * (.6 + .4 * rng.random()); pan = rng.uniform(-.7, .7)
            for e, (dt, gg) in enumerate(((0, 1), (.375, .42), (.75, .2))): add(bells, w, a + k + dt, g * gg, pan * (-1) ** e)
        k += .5 if rng.random() < .7 else .25

for c in cuts:                                                         # into each cut a breath that rises, under it a low note
    lv = level(c)
    d = 2.2; s = t_(d); r = sweep(rng.normal(size=(len(s), 2)), 260, 8000) * ((s / d) ** 2.8)[:, None]; add(fx, flt(r, 180, 'high'), c - d, .11 * (.6 + .4 * lv))
    s = t_(3.2); boom = np.sin(2 * np.pi * (34 * s + 14 * (1 - np.exp(-4 * s)))) * np.exp(-1.5 * s) * smooth(s / .02); add(fx, np.tanh(1.5 * boom), c, .26 * (.6 + .4 * lv))
    s = t_(2.4); add(fx, flt(rng.normal(size=(len(s), 2)), 2400, 'high') * (np.exp(-2.6 * s) * smooth(s / .05))[:, None], c, .05)

s = np.arange(L) / SR                                                   # the drone, all along
drone = sum(np.sin(2 * np.pi * f * s + p) * (.6 + .4 * np.sin(2 * np.pi * k * s / T + p)) for f, p, k in ((36.71, 0, 2), (73.42, 1, 3), (110.0, 2, 5), (146.83, .5, 4)))
add(pads, drone, 0, .020)

# the room: four seconds of dark, decaying noise
ir = rng.normal(size=(4 * SR, 2)) * np.exp(-t_(4) * 1.9)[:, None]; ir = flt(flt(ir, 4800), 200, 'high'); ir /= np.sqrt((ir ** 2).sum(0))
def verb(x): return np.stack([fftconvolve(x[:, c], ir[:, c])[:L] for c in (0, 1)], 1)

m = pads + bass + bells + fx + verb(pads * .45 + bells * .9 + fx * .30) * .60
m = flt(m, 28, 'high')
m *= (smooth(s / 2.5) * smooth((T - s) / 5.0))[:, None]                 # out of silence; away under the signature
m = np.tanh(m * 0.9 / np.percentile(np.abs(m), 99.9)) * .80
wavfile.write(out, SR, (m * 32767).astype(np.int16))
rms = np.sqrt((m ** 2).mean())
print(f'{out}: {T:.1f} s, {len(segs)} chords, {len(cuts)} cuts, peak {np.abs(m).max():.2f}, rms {20 * np.log10(rms):.1f} dB')
