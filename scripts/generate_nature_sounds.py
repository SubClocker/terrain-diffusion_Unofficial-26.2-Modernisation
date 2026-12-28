#!/usr/bin/env python3
"""Make the sounds of wind and running water of terrain-diffusion-mc from their physics.

Writes mono Ogg Vorbis files to src/main/resources/assets/terrain-diffusion-mc/sounds/nature/. No recorded audio: every
file is built from seeded random events, so every run makes the same sounds. From the repository root:

    python3 scripts/generate_nature_sounds.py [name ...]

Requirements: Python 3.9+, numpy, ffmpeg with libvorbis.

Two sorts of files:

* **Pieces** (names ending in a number, 4.5 s): a steady texture that fades in over the first and out over the last second
  at equal power. The game lays them end over end, drawn at random and never the same twice running, each at its own
  pitch, so there is no loop to learn. They hold no swell of their own: loudness and pitch come from the wind and the
  water of the game, tick by tick.
* **Events** (half a second to three seconds): one thing that happens, silent at both ends.

The models
----------
``aeolian``
    Wind on thin round things: each sheds eddies at 0.2 U / d (measured again by Prinja and others, arXiv 2404.11434), and none below a Reynolds number of about
    50. Many needles or twigs of different thickness, in sprays that each have their own swinging wind, give a broad sough
    that keeps moving inside while its loudness is steady. The level of each goes with the cube of its wind (a dipole).
``contacts``
    Leaves, stems and husks that touch: each contact is a handful of tiny knocks within 3 to 60 ms, coloured by the
    thing's own dull ring. Kinds differ in how many contacts there are, how long and how high they are.
``water``
    Bubbles: a bubble of radius r rings at 3.26 / r Hz (Minnaert's law; checked on drops by Yang and others,
    arXiv 2512.09336) and dies with a damping of 0.13 / r + 0.0072 r^-1.5 a second. Their number goes as r^-1.5 up to
    about 1 mm and as r^-10/3 above, as under a breaking wave (Mostert and others, arXiv 2103.05851), up to a largest
    size that the drop of the water sets. They come in bursts, where water folds over.
"""
import subprocess
import sys
from functools import lru_cache
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from sound_tools import bandpass, db, filt, highpass, lowpass, tilt, unit  # noqa: E402

FS = 44100
OUT = Path(__file__).resolve().parent.parent / "src/main/resources/assets/terrain-diffusion-mc/sounds/nature"
PIECE, FADE = 4.458231292517, 1.0   # (196608 samples: quick to transform)
NU = 1.5e-5   # kinematic viscosity of air, m2/s


# --- small things -----------------------------------------------------------------------------

def noise(n, rng, *responses):
    return unit(filt(rng.standard_normal(n), *responses))


def wander(n, rng, lo, hi, per=FS):
    """A slow random curve, mean 0 and rms 1, with most of its strength between lo and hi (Hz); made at a low rate."""
    rate = 12.0 * hi
    m = 2 ** int(np.ceil(np.log2(max(16.0, n / per * rate))))
    f = np.fft.rfftfreq(m, n / per / m)
    x = np.fft.irfft(np.fft.rfft(rng.standard_normal(m)) * bandpass(lo, hi)(f) * tilt(-0.5)(f), m)
    x = unit(x)
    return np.interp(np.arange(n) * (m / n), np.arange(m + 1), np.append(x, x[0]))


def add(out, at, burst):
    """Adds a burst at sample `at`; what runs over the end comes in again at the start, so that a piece is as full there."""
    n = len(out)
    at %= n
    k = min(len(burst), n - at)
    out[at:at + k] += burst[:k]
    if k < len(burst):
        out[:len(burst) - k] += burst[k:]


def times(n, rng, rate):
    """Chance times (samples) at `rate` a second, a number or a curve."""
    return np.flatnonzero(rng.random(n) < np.broadcast_to(rate, n) / FS)


def level(x):
    """Evens out the slow part of the loudness (over about half a second), which is the game's to give."""
    n = len(x)
    e = filt(np.square(x), lowpass(1.0, 2))
    e = np.maximum(e, 0.05 * e.mean())
    return x * (e / e.mean()) ** -0.4


# --- wind on thin round things ------------------------------------------------------------------

def aeolian(n, rng, wind, d_mm, spread, sprays, q, gust=0.28):
    """The sough of `sprays` sprays of needles or twigs about `d_mm` thick (log-normal, `spread`) in a wind of `wind` m/s."""
    # (made at a half, a quarter or an eighth of the rate where all of it lies low enough, and transformed up)
    high = 2.2 * 0.2 * wind / (d_mm / 1000.0) * np.exp(1.5 * spread)
    step = next((k for k in (8, 4, 2) if n % k == 0 and high < 0.4 * FS / k), 1)
    if step > 1:
        x = np.fft.rfft(_aeolian(n // step, rng, wind, d_mm, spread, sprays, q, gust, FS / step))
        return unit(np.fft.irfft(np.append(x, np.zeros(n // 2 + 1 - len(x))), n))
    return unit(_aeolian(n, rng, wind, d_mm, spread, sprays, q, gust, FS))


def _aeolian(n, rng, wind, d_mm, spread, sprays, q, gust, rate):
    out = np.zeros(n)
    sway = wander(n * 8, rng, 0.25, 6.0, rate)   # (each spray meets its own stretch of it)
    for _ in range(sprays):
        d = d_mm * np.exp(rng.normal(0.0, spread)) / 1000.0
        # the wind at the spray: the crown's own turbulence, and the spray nods in it
        u = wind * np.clip(1.0 + gust * sway[(k := rng.integers(7 * n)):k + n], 0.15, 3.0) * np.exp(rng.normal(0.0, 0.18))
        hz = np.minimum(0.2 * u / d, 0.42 * rate)
        a = (u / wind) ** 3 * 1.0 / (1.0 + np.exp(-(u * d / NU - 50.0) / 8.0))
        # a band of 1/q of its note: the needles of a spray are not alike, and their eddies lose step
        width = float(np.mean(hz)) / q
        m = 2 ** int(np.ceil(np.log2(max(16.0, n / rate * 7.0 * width))))   # (made at a low rate and moved up to its note)
        f = np.fft.fftfreq(m, n / rate / m)
        base = np.fft.ifft(np.fft.fft(rng.standard_normal(m) + 1j * rng.standard_normal(m)) / np.sqrt(1.0 + (2.0 * f / width) ** 4))
        base /= np.sqrt(np.mean(np.abs(base) ** 2))
        at, knots = np.arange(n) * (m / n), np.arange(m + 1)
        phase = 2 * np.pi * np.cumsum(hz) / rate
        out += a * d ** 0.5 * (np.interp(at, knots, np.append(base.real, base.real[0])) * np.cos(phase)
                               - np.interp(at, knots, np.append(base.imag, base.imag[0])) * np.sin(phase))
    return out


# --- things that touch ----------------------------------------------------------------------------

@lru_cache(None)
def crackle(hz, wide, knocks, m=65536):
    """Tiny knocks (`knocks` a second) through one dull ring at `hz`, `wide` octaves broad; unit rms. Contacts cut theirs out of it."""
    rng = np.random.default_rng(int(hz * 7 + wide * 1000 + knocks))
    x = np.zeros(m)
    k = rng.random(m) < knocks / FS
    x[k] = rng.standard_normal(np.count_nonzero(k)) * rng.lognormal(0.0, 0.5, np.count_nonzero(k))
    x = unit(filt(x, bandpass(hz * 2 ** (-wide / 2), min(hz * 2 ** (wide / 2), 17000.0))))
    return np.concatenate((x, x))


def contacts(n, rng, rate, lo, hi, ms, size=0.8, wide=0.9, knocks=2500.0, slope=-0.3, bands=14, at=None):
    """
    Contacts at `rate` a second (a number or a curve), or at the times `at`: rings from lo to hi Hz, lasting about ms[0]
    to ms[1] ms (log-uniform), sizes log-normal; a high ring is weaker by `slope` (amplitude ~ f^slope).
    """
    hz = np.geomspace(lo, hi, bands)
    bank = [crackle(float(round(h)), wide, knocks) for h in hz]
    out = np.zeros(n)
    if at is None:
        at = times(n, rng, rate)
    m = len(at)
    band = rng.integers(bands, size=m)
    length = np.exp(rng.uniform(np.log(ms[0]), np.log(ms[1]), m)) / 1000.0
    a = rng.lognormal(0.0, size, m) * (hz[band] / lo) ** slope
    src = rng.integers(65536, size=m)
    for i in range(m):
        # (a high ring dies sooner)
        t = length[i] * (lo / hz[band[i]]) ** 0.25
        k = max(12, int(3.5 * t * FS))
        u = np.arange(k) / FS
        env = np.minimum(1.0, u / min(0.0006, 0.2 * t)) * np.exp(-u / (0.5 * t))
        add(out, int(at[i]), a[i] * bank[band[i]][src[i]:src[i] + k] * env)
    return out


def clumped(n, rng, rate, bunch, within):
    """Chance times in clumps: `rate` a second in all, `bunch` in a clump on average, spread over about `within` s."""
    out = []
    for s in times(n, rng, rate / bunch):
        k = 1 + rng.poisson(max(0.0, bunch - 1.0))
        out.append(s + rng.exponential(within, k) * FS)
    return np.concatenate(out).astype(int) % n if out else np.zeros(0, int)


# --- water --------------------------------------------------------------------------------------------

def radii(m, rng, small, large, hinze=1.0):
    """m bubble radii (mm): n(r) ~ r^-1.5 below `hinze`, r^-10/3 above, from small to large."""
    grid = np.geomspace(small, large, 400)
    p = np.where(grid < hinze, (grid / hinze) ** -1.5, (grid / hinze) ** (-10.0 / 3.0)) * grid
    c = np.cumsum(p)
    return np.interp(rng.random(m) * c[-1], c, grid)


@lru_cache(None)
def ring(step, rise, longest=0.35):
    """One bubble of radius 0.1 mm * 1.02^step. `rise`: how much its note climbs as it comes to the surface."""
    r_mm = 0.1 * 1.02 ** step
    r = r_mm / 1000.0
    f0, d = 3.26 / r, 0.13 / r + 0.0072 * r ** -1.5
    k = max(16, int(min(longest, 5.5 / d) * FS))
    t = np.arange(k) / FS
    swell = np.minimum(1.0, t * f0 / 1.5)   # it is pinched off within a swing or so
    return swell * np.sin(2 * np.pi * f0 * t * (1.0 + 0.5 * rise * d * t)) * np.exp(-d * t)


def bubbles(n, rng, at, small, large, hinze=1.0, uneven=0.7, weigh=0.0, rising=0.3):
    """
    Bubbles at the times `at`. A bubble's loudness goes with its size times how hard it was squeezed (log-normal); `weigh`
    tilts it towards the small ones (r^(1 - weigh)). A share of them climbs in pitch.
    """
    out = np.zeros(n)
    r = radii(len(at), rng, small, large, hinze)
    a = r ** (1.0 - weigh) * rng.lognormal(0.0, uneven, len(at))
    up = np.where(rng.random(len(at)) < rising, rng.integers(1, 5, len(at)) * 0.06, 0.0)
    step = np.round(np.log(r / 0.1) / np.log(1.02)).astype(int)
    for i in range(len(at)):
        add(out, int(at[i]), a[i] * ring(int(step[i]), float(up[i])))
    return out


# --- the pieces --------------------------------------------------------------------------------------------

def broad_soft(n, rng):
    """Broad leaves in a light wind: here and there a twig stirs and its leaves brush each other, a few dozen touches a second."""
    twigs = clumped(n, rng, 230.0, 9.0, 0.16)
    near = contacts(n, rng, 0, 900.0, 7500.0, (5.0, 60.0), 0.85, 1.0, 2200.0, -0.35, at=twigs)
    far = contacts(n, rng, 500.0, 900.0, 5000.0, (8.0, 60.0), 0.6, 1.1, 2500.0, -0.5)
    return unit(near) + 0.45 * unit(far)


def broad_hard(n, rng):
    """The same crown thrown about: thousands of touches a second, harder and so higher, whole boughs that brush."""
    twigs = clumped(n, rng, 1500.0, 14.0, 0.14)
    near = contacts(n, rng, 0, 900.0, 9000.0, (4.0, 45.0), 0.9, 1.0, 3000.0, -0.25, at=twigs)
    boughs = contacts(n, rng, 60.0, 300.0, 1500.0, (40.0, 160.0), 0.6, 1.3, 4000.0, -0.6, bands=8)
    air = aeolian(n, rng, 6.0, 5.0, 0.6, 40, 3.0)
    return unit(near) + 0.4 * unit(boughs) + 0.22 * air


def needles_low(n, rng):
    """Conifers in a light wind (2.5 m/s among the needles, which are about 0.9 mm thick): a sough about 550 Hz."""
    sough = aeolian(n, rng, 2.5, 0.9, 0.28, 60, 3.5)
    twigs = aeolian(n, rng, 2.5, 3.5, 0.5, 30, 3.0)
    fine = aeolian(n, rng, 2.5, 0.5, 0.3, 40, 3.0)
    brush = contacts(n, rng, 400.0, 1200.0, 8000.0, (8.0, 50.0), 0.7, 1.2, 6000.0, -0.7)
    return sough + 0.35 * twigs + 0.3 * fine + 0.12 * unit(brush)


def needles_high(n, rng):
    """In a fresh wind (6.5 m/s among the needles): about 1450 Hz, over the lower note of the twigs."""
    sough = aeolian(n, rng, 6.5, 0.9, 0.3, 60, 3.0)
    twigs = aeolian(n, rng, 6.5, 4.0, 0.6, 40, 2.5)
    fine = aeolian(n, rng, 6.5, 0.5, 0.3, 40, 2.5)
    brush = contacts(n, rng, 900.0, 1500.0, 9000.0, (6.0, 45.0), 0.7, 1.2, 6000.0, -0.6)
    return sough + 0.4 * twigs + 0.3 * fine + 0.16 * unit(brush)


def brook(n, rng):
    """
    Water over stones: seven places where it folds over, each with its own rhythm (three to seven gulps a second), some near,
    some further. A gulp is the pocket of air that was folded in (3 to 7 mm) and the small bubbles torn off it.
    """
    out = np.zeros(n)
    for k in range(7):
        large, beat = np.exp(rng.uniform(np.log(2.8), np.log(6.5))), rng.uniform(3.0, 7.0)
        at, pocket, t = [], [], rng.uniform(0, 0.3)
        while t < n / FS:
            m = 1 + rng.poisson(6.0)
            pocket += [t] * int(rng.random() < 0.7)
            at.append(t + 0.01 + rng.exponential(0.035, m) + rng.uniform(0, 0.02))
            t += rng.gamma(4.0, 1.0 / (4.0 * beat))   # (fairly even, never regular)
        at = (np.concatenate(at) * FS).astype(int)
        first = bubbles(n, rng, (np.array(pocket) * FS).astype(int), 0.55 * large, large, 9.0, 0.6, 0.6, 0.6)
        place = unit(first) + 0.95 * unit(bubbles(n, rng, at, 0.35, 0.7 * large, 1.0, 0.75, 0.35))
        out += unit(place) * (1.0 if k < 3 else 0.55) * rng.lognormal(0.0, 0.2)
    fine = bubbles(n, rng, times(n, rng, 700.0), 0.25, 1.6, 1.0, 0.8, 0.4)
    wash = noise(n, rng, tilt(-0.7), bandpass(250.0, 5000.0)) * db(1.5 * wander(n, rng, 1.0, 8.0))
    return unit(out) + 0.26 * unit(fine) + 0.12 * wash


def riffle(n, rng):
    """Quick shallow water over cobbles: the places run together into a bright rustle of small bubbles."""
    at = clumped(n, rng, 2600.0, 10.0, 0.03)
    small = bubbles(n, rng, at, 0.25, 3.2, 0.9, 0.8, 0.5)
    folds = bubbles(n, rng, clumped(n, rng, 120.0, 6.0, 0.05), 1.0, 5.5, 1.0, 0.6, 0.4)
    wash = noise(n, rng, tilt(-0.65), bandpass(200.0, 7000.0)) * db(1.2 * wander(n, rng, 1.0, 10.0))
    return unit(small) + 0.55 * unit(folds) + 0.42 * wash


def rapid(n, rng):
    """
    A strong river with standing waves: air beaten under in lumps (bubbles to 12 mm and whole clouds of them that swing
    together, 60 to 300 Hz), water that falls on water.
    """
    at = clumped(n, rng, 5200.0, 40.0, 0.06)
    cloud = bubbles(n, rng, at, 0.3, 12.0, 1.0, 0.7, 0.35)
    lumps = db(2.2 * wander(n, rng, 1.2, 8.0))
    deep = noise(n, rng, highpass(50.0), lowpass(300.0), tilt(-0.4)) * lumps
    body = noise(n, rng, tilt(-0.85), bandpass(120.0, 9000.0)) * db(1.3 * wander(n, rng, 2.0, 14.0))
    slaps = contacts(n, rng, 14.0, 350.0, 3500.0, (25.0, 120.0), 0.7, 1.6, 9000.0, -0.5, bands=8)
    return unit(cloud) + 0.75 * deep + 0.85 * body + 0.4 * unit(slaps)


def white(n, rng):
    """White water behind a boulder or below a step: the same, higher and lumpier, without the deep part."""
    at = clumped(n, rng, 4200.0, 30.0, 0.045)
    cloud = bubbles(n, rng, at, 0.25, 7.0, 1.0, 0.8, 0.45)
    body = noise(n, rng, tilt(-0.7), bandpass(200.0, 10000.0)) * db(1.8 * wander(n, rng, 2.0, 16.0))
    slaps = contacts(n, rng, 22.0, 500.0, 4500.0, (15.0, 80.0), 0.7, 1.5, 9000.0, -0.4, bands=8)
    return unit(cloud) + 0.6 * body + 0.4 * unit(slaps)


def aspen(n, rng):
    """
    Aspen and birch: leaves on flat stalks, each swinging four to seven times a second in the lightest wind and tapping its
    neighbours at every swing. A good hundred of them at once patter like rain.
    """
    at = []
    for s in times(n, rng, 75.0):
        k = 3 + rng.poisson(5.0)
        beat = rng.uniform(4.0, 7.5)
        at.append(s + (np.cumsum(rng.normal(1.0, 0.16, k)) / beat) * FS)
    at = np.concatenate(at).astype(int) % n
    near = contacts(n, rng, 0, 1800.0, 10000.0, (2.5, 14.0), 0.75, 0.9, 3500.0, -0.25, at=at)
    far = contacts(n, rng, 900.0, 1500.0, 8000.0, (3.0, 18.0), 0.6, 1.0, 3500.0, -0.35)
    return unit(near) + 0.5 * unit(far)


def palm(n, rng):
    """Fronds that swing about once a second: stiff leaflets clack against each other in runs, over their dry hiss."""
    at = []
    for _ in range(9):   # fronds
        t, beat = rng.uniform(0, 1.0), rng.uniform(0.7, 1.5)
        while t < n / FS:
            at.append(t + rng.gamma(2.0, 0.07, 6 + rng.poisson(16.0)))
            t += rng.normal(1.0, 0.18) / beat
    at = (np.concatenate(at) * FS).astype(int) % n
    clack = contacts(n, rng, 0, 420.0, 3600.0, (6.0, 26.0), 0.8, 0.7, 2500.0, -0.3, at=at)
    hiss = contacts(n, rng, 900.0, 1800.0, 8000.0, (6.0, 40.0), 0.7, 1.1, 3500.0, -0.3)
    return unit(clack) + 0.65 * unit(hiss)


def twigs(n, rng):
    """A bare crown (made for 6.5 m/s among its twigs of 1.5 to 12 mm): a hollow sough of 100 to 900 Hz, now and then a tap."""
    fine = aeolian(n, rng, 6.5, 2.2, 0.35, 45, 3.5)
    thick = aeolian(n, rng, 6.5, 6.0, 0.5, 45, 3.0)
    # (wood taps dully: without the filter the edge of each would click)
    taps = filt(contacts(n, rng, 5.0, 700.0, 4000.0, (3.0, 14.0), 0.8, 0.7, 3000.0, -0.3), lowpass(3200.0, 3))
    return fine + 0.9 * thick + 0.12 * unit(taps)


def grass_soft(n, rng):
    """Green blades that brush along each other: long soft strokes, no single one stands out."""
    strokes = contacts(n, rng, 0, 1400.0, 6500.0, (40.0, 190.0), 0.7, 1.2, 12000.0, -0.45, at=clumped(n, rng, 260.0, 7.0, 0.15))
    fine = contacts(n, rng, 500.0, 2500.0, 8000.0, (10.0, 60.0), 0.6, 1.0, 8000.0, -0.4)
    return unit(strokes) + 0.4 * unit(fine)


def grass_dry(n, rng):
    """Dry stems, husks and blades: short scratches by the thousand, a trace of the stems' own whistle (1.5 mm, 530 Hz at 4 m/s)."""
    near = contacts(n, rng, 0, 2200.0, 10500.0, (1.5, 13.0), 0.85, 0.9, 5000.0, -0.25, at=clumped(n, rng, 1500.0, 9.0, 0.09))
    far = contacts(n, rng, 1800.0, 1600.0, 7000.0, (3.0, 25.0), 0.6, 1.1, 6000.0, -0.4)
    return unit(near) + 0.55 * unit(far) + 0.10 * aeolian(n, rng, 4.0, 1.5, 0.35, 30, 4.0)


def sand(n, rng):
    """
    Grains that hop along (saltation) and hit the ground: thousands of clicks, bunched where a streak goes over, and below
    them the rush of the air that carries them.
    """
    bunch = db(3.0 * wander(n, rng, 1.2, 9.0))
    clicks = contacts(n, rng, 3200.0 * bunch, 2600.0, 11000.0, (0.4, 2.2), 0.9, 1.3, 14000.0, -0.35)
    sheet = noise(n, rng, tilt(-0.75), bandpass(700.0, 9000.0)) * bunch ** 0.6
    air = noise(n, rng, tilt(-1.0), bandpass(150.0, 1800.0)) * db(1.5 * wander(n, rng, 1.0, 6.0))
    return unit(clicks) + 0.8 * sheet + 0.5 * air


def snow(n, rng):
    """Drifting snow: lighter grains on a soft ground, the high sounds swallowed."""
    bunch = db(2.4 * wander(n, rng, 0.8, 6.0))
    sheet = noise(n, rng, tilt(-1.0), bandpass(500.0, 4500.0)) * bunch
    grains = contacts(n, rng, 1400.0 * bunch, 1800.0, 6500.0, (0.6, 3.0), 0.7, 1.2, 9000.0, -0.7)
    air = noise(n, rng, tilt(-1.1), bandpass(120.0, 1200.0))
    return sheet + 0.35 * unit(grains) + 0.45 * air


def ear(n, rng):
    """
    The wind at one's own ears, made for 9 m/s: eddies as large as the head and smaller that beat on it, most of it under
    150 Hz and 27 dB weaker for each tenfold of the frequency.
    """
    roar = noise(n, rng, tilt(-1.33), highpass(32.0), lowpass(3000.0))
    return roar * db(2.6 * wander(n, rng, 2.0, 11.0)) + 0.35 * noise(n, rng, tilt(-1.0), bandpass(90.0, 1500.0)) * db(3.0 * wander(n, rng, 3.0, 16.0))


def air(n, rng):
    """Wind over open ground, made for 8 m/s: round stones, stalks, posts and walls of 4 to 60 mm, each with its own note, all blurred."""
    things = aeolian(n, rng, 8.0, 7.0, 0.95, 70, 2.2, 0.35)
    rush = noise(n, rng, tilt(-0.95), bandpass(110.0, 5000.0)) * db(1.6 * wander(n, rng, 0.8, 7.0))
    return things + 0.6 * rush


def whistle(n, rng):
    """
    Wind at an edge or through a gap, made for 14 m/s: one or two thin notes that never hold still, half drowned in the
    breath that makes them. The game bends them with the wind.
    """
    f = np.fft.fftfreq(n, 1.0 / FS)
    out = np.zeros(n)
    base = rng.uniform(520.0, 760.0)
    for hz, a, width in ((base, 1.0, 26.0), (base * rng.uniform(1.42, 1.68), 0.45, 40.0)):
        c = hz * np.exp(0.045 * wander(n, rng, 0.3, 2.5) + 0.012 * wander(n, rng, 3.0, 9.0))
        b = np.fft.ifft(np.fft.fft(rng.standard_normal(n) + 1j * rng.standard_normal(n)) / np.sqrt(1.0 + (2.0 * f / width) ** 2))
        b /= np.sqrt(np.mean(np.abs(b) ** 2))
        out += a * np.real(b * np.exp(2j * np.pi * np.cumsum(c) / FS)) * db(2.5 * wander(n, rng, 0.4, 3.0))
    breath = noise(n, rng, tilt(-0.8), bandpass(300.0, 5000.0)) * db(2.0 * wander(n, rng, 0.8, 8.0))
    return unit(out) + 0.55 * breath


def hum(n, rng):
    """Ropes, chains, rails and bars in the wind, made for 9 m/s: three round things of about 9 mm, near 200 Hz."""
    return aeolian(n, rng, 9.0, 9.0, 0.22, 4, 14.0, 0.10) + 0.10 * noise(n, rng, tilt(-0.9), bandpass(150.0, 2500.0))


def fall(n, rng):
    """A sheet of water that comes down on a pool: sprays of drops, bubbles to 9 mm, slaps of whole lumps."""
    cloud = bubbles(n, rng, clumped(n, rng, 5200.0, 25.0, 0.04), 0.2, 9.0, 1.0, 0.8, 0.5)
    spray = noise(n, rng, tilt(-0.6), bandpass(300.0, 12000.0)) * db(1.2 * wander(n, rng, 2.0, 14.0))
    lumps = contacts(n, rng, 45.0, 250.0, 3000.0, (12.0, 90.0), 0.8, 1.6, 12000.0, -0.5, bands=9)
    return unit(cloud) + 0.85 * spray + 0.6 * unit(lumps)


def fall_deep(n, rng):
    """The thunder of a big fall: clouds of air driven down that swing as one (30 to 250 Hz), lump after lump."""
    lumps = db(2.4 * wander(n, rng, 1.0, 7.0))
    return noise(n, rng, tilt(-0.9), highpass(30.0), lowpass(260.0)) * lumps + 0.35 * noise(n, rng, tilt(-1.0), bandpass(150.0, 1400.0)) * db(1.6 * wander(n, rng, 2.0, 12.0))


def patter(n, rng):
    """A thin fall that breaks into drops on its way: each hits with a tick and leaves a bubble or none."""
    at = times(n, rng, 260.0)
    ticks = contacts(n, rng, 0, 900.0, 7500.0, (1.5, 14.0), 0.9, 1.3, 9000.0, -0.35, at=at)
    left = at[rng.random(len(at)) < 0.45] + int(0.004 * FS)
    ring_ = bubbles(n, rng, left, 0.5, 3.4, 1.2, 0.7, 0.3)
    rain = contacts(n, rng, 900.0, 1500.0, 8000.0, (1.0, 8.0), 0.6, 1.3, 9000.0, -0.4)
    return unit(ticks) + 0.8 * unit(ring_) + 0.45 * unit(rain)


# --- the events ---------------------------------------------------------------------------------------------

def modes(n, at, hz, swings, a):
    """A knock at `at` s: damped tones hz, each lasting so many swings."""
    t = np.maximum(np.arange(n) / FS - at, 0.0)
    on = np.minimum(1.0, t / 0.0008)
    return sum(b * np.sin(2 * np.pi * h * t) * np.exp(-t * h / s) * on for h, s, b in zip(hz, swings, a))


def knock(n, rng):
    """Two canes of bamboo meet: the air in a joint of 26 to 45 cm (half a wave: 380 to 660 Hz), the wall, a click; they bounce."""
    out = np.zeros(n)
    joint, wall = 343.0 / (2 * rng.uniform(0.26, 0.45)), rng.uniform(1050.0, 2000.0)
    t, a, gap = 0.012, 1.0, rng.uniform(0.09, 0.22)
    for _ in range(int(rng.integers(1, 5))):
        k = rng.uniform(0.97, 1.03)
        out += a * modes(n, t, (joint * k, 2.02 * joint * k, wall * k, 1.9 * wall), (11.0, 14.0, 16.0, 12.0), (1.0, 0.35, 0.5, 0.2))
        out += a * 0.5 * contacts(n, rng, 0, 1500.0, 6000.0, (1.0, 3.0), 0.2, 1.4, 14000.0, at=np.array([int(t * FS)]))
        t += gap
        gap *= rng.uniform(0.6, 0.95)
        a *= rng.uniform(0.35, 0.75)
    return out


def creak(n, rng):
    """Wood on wood that sticks and slips as the stem sways: 15 to 70 slips a second, faster in the middle of the sway, through the stem's own notes."""
    s = n / FS
    t = np.arange(n) / FS
    sway = np.sin(np.pi * np.clip((t - 0.05) / (s - 0.2), 0, 1)) ** 0.8
    rate = rng.uniform(26.0, 48.0) * (0.35 + 0.65 * sway) * np.exp(0.05 * wander(n, rng, 2.0, 9.0))
    turn = np.floor(np.cumsum(rate) / FS)
    hits = np.flatnonzero(np.diff(turn) > 0)
    x = np.zeros(n)
    x[hits] = rng.lognormal(0.0, 0.35, len(hits)) * sway[hits]
    base = rng.uniform(230.0, 420.0)
    out = np.zeros(n)
    tt = np.arange(int(0.06 * FS)) / FS
    for m, q, a in ((1.0, 5.0, 1.0), (1.63, 6.0, 0.8), (2.71, 8.0, 0.6), (4.2, 9.0, 0.35), (6.6, 10.0, 0.2)):
        h = base * m * rng.uniform(0.95, 1.05)
        out += a * np.convolve(x, np.sin(2 * np.pi * h * tt) * np.exp(-tt * h / q))[:n]
    return out


def scuttle(n, rng):
    """A dry leaf that the wind drives over the ground: it hops, tips over and scrapes."""
    at, t, s = [], 0.03, n / FS
    while t < s - 0.15:
        k, long = 4 + rng.poisson(12.0), rng.uniform(0.04, 0.16)
        at.append(t + long * np.sort(rng.random(k)))
        t += long + rng.exponential(0.09)
    return contacts(n, rng, 0, 1300.0, 7500.0, (1.5, 11.0), 0.8, 0.8, 3500.0, -0.3, at=(np.concatenate(at) * FS).astype(int) % n)


def reed(n, rng):
    """Reeds: hollow stems of 5 to 9 mm rattle against each other (900 to 2600 Hz), their long leaves scrape along."""
    out = np.zeros(n)
    for t in 0.02 + (n / FS - 0.35) * np.sort(rng.beta(1.4, 2.4, rng.integers(4, 13))):
        h = rng.uniform(900.0, 2600.0)
        out += rng.lognormal(0.0, 0.6) * modes(n, t, (h, 2.3 * h), (7.0, 8.0), (1.0, 0.4))
    scrape = contacts(n, rng, 160.0 * np.sin(np.pi * np.clip(np.arange(n) / n, 0, 1)), 2000.0, 8000.0, (10.0, 60.0), 0.6, 1.0, 6000.0, -0.3)
    return unit(out) + 0.55 * unit(scrape)


def streak(n, rng):
    """A streak of sand that runs past close by: it swells, opens and is gone."""
    u = np.arange(n) / n
    env = np.sin(np.pi * u ** 0.8) ** 2
    clicks = contacts(n, rng, 5000.0 * env, 2600.0, 11000.0, (0.4, 2.0), 0.9, 1.3, 14000.0, -0.35)
    sheet = noise(n, rng, tilt(-0.7), bandpass(900.0, 9000.0)) * env * db(1.5 * wander(n, rng, 2.0, 12.0))
    return unit(clicks) + 0.8 * unit(sheet)


def grains(n, rng):
    """Sand thrown against one's clothes: a few dozen dull ticks."""
    m = rng.integers(25, 80)
    at = 0.02 + (n / FS - 0.12) * rng.beta(1.3, 1.8, m)
    return contacts(n, rng, 0, 1100.0, 5500.0, (0.6, 3.0), 0.8, 1.3, 14000.0, -0.5, at=(at * FS).astype(int))


def trickle(n, rng):
    """A rill: a few gulps of water, each a bubble or two of 1 to 4 mm."""
    at, t = [], 0.02
    while t < n / FS - 0.25:
        at += [t] * int(rng.integers(1, 3))
        t += rng.gamma(2.0, 0.07)
    at = np.array(at) + rng.exponential(0.006, len(at))
    return bubbles(n, rng, (at * FS).astype(int), 0.9, 4.2, 2.0, 0.5, 0.2, 0.55)


def leaf_drip(n, rng):
    """A drop off the leaves lands on a leaf or on wet litter: a dull tap and a spray too fine to hear one by one."""
    tap = modes(n, 0.012, (rng.uniform(320.0, 900.0), rng.uniform(1100.0, 2400.0)), (2.2, 2.5), (1.0, 0.7))
    return tap + 0.7 * contacts(n, rng, 0, 1500.0, 7000.0, (2.0, 9.0), 0.6, 1.3, 12000.0, -0.3, at=(np.array([0.012, 0.016, 0.022]) * FS).astype(int))


def flutter(n, rng):
    """One twig of broad leaves stirs and lies still again: twenty to fifty touches."""
    s = n / FS - 0.12
    m = rng.integers(20, 50)
    at = 0.03 + (s - 0.1) * np.sort(rng.beta(1.6, 2.6, m))
    return contacts(n, rng, 0, 1100.0, 7500.0, (6.0, 60.0), 0.55, 0.9, 5000.0, -0.3, at=(at * FS).astype(int))


# name, number of variants, seed, recipe, seconds (None: a piece), rms (pieces) or peak (events) in dBFS, vorbis quality
SOUNDS = {
    "broad_soft": (4, 100, broad_soft, None, -22.0, 3),
    "broad_hard": (4, 110, broad_hard, None, -20.0, 3),
    "needles_low": (4, 120, needles_low, None, -20.0, 3),
    "needles_high": (4, 130, needles_high, None, -20.0, 3),
    "brook": (5, 140, brook, None, -23.0, 3),
    "riffle": (4, 150, riffle, None, -21.0, 3),
    "rapid": (4, 160, rapid, None, -19.0, 3),
    "white": (4, 170, white, None, -20.0, 3),
    "aspen": (4, 180, aspen, None, -22.0, 3),
    "palm": (3, 300, palm, None, -22.0, 3),
    "twigs": (4, 310, twigs, None, -19.0, 3),
    "grass_soft": (3, 320, grass_soft, None, -21.0, 3),
    "grass_dry": (4, 330, grass_dry, None, -21.0, 3),
    "sand": (3, 340, sand, None, -20.0, 3),
    "snow": (2, 350, snow, None, -20.0, 3),
    "ear": (3, 360, ear, None, -15.0, 3),
    "air": (3, 370, air, None, -18.0, 3),
    "whistle": (3, 380, whistle, None, -20.0, 3),
    "hum": (2, 390, hum, None, -18.0, 3),
    "fall": (3, 400, fall, None, -18.0, 3),
    "fall_deep": (3, 410, fall_deep, None, -15.0, 3),
    "patter": (3, 420, patter, None, -23.0, 3),
    "flutter": (6, 200, flutter, 0.9, -6.0, 3),
    "knock": (6, 500, knock, 0.9, -6.0, 3),
    "creak": (4, 510, creak, 1.6, -8.0, 3),
    "scuttle": (6, 520, scuttle, 1.1, -6.0, 3),
    "reed": (5, 530, reed, 0.8, -6.0, 3),
    "streak": (3, 540, streak, 2.6, -6.0, 3),
    "grains": (4, 550, grains, 0.7, -6.0, 3),
    "trickle": (6, 560, trickle, 1.2, -6.0, 3),
    "leaf_drip": (5, 570, leaf_drip, 0.25, -6.0, 3),
}


def rounded(x, top):
    """Rare peaks are rounded off towards `top`."""
    return np.where(np.abs(x) > 0.7 * top, np.sign(x) * (0.7 * top + 0.3 * top * np.tanh((np.abs(x) - 0.7 * top) / (0.3 * top))), x)


def shaped(x, seconds, target):
    """A piece with its fades at its rms, or an event at its peak."""
    n = len(x)
    x = filt(x, highpass(25.0), lowpass(16000.0, 4))
    if seconds is None:
        x = level(x)
        x = rounded(x / np.sqrt(np.mean(x * x)) * db(target), db(min(target + 18.0, -1.5)))
        t = np.arange(n) / FS
        return x * np.sin(0.5 * np.pi * np.clip(t / FADE, 0, 1)) * np.sin(0.5 * np.pi * np.clip((n / FS - t) / FADE, 0, 1))
    t = np.arange(n) / FS
    x = x * np.clip((t - 0.004) / 0.006, 0, 1) * np.clip((seconds - 0.03 - t) / 0.05, 0, 1)
    k = int(0.1 * FS)   # (no single click more than 17 dB over the loudest tenth of a second)
    loud = np.sqrt(np.max(np.convolve(x * x, np.ones(k) / k, "same")))
    x = rounded(x, loud * db(17.0))
    return x * db(target) / np.max(np.abs(x))


def write(x, path, quality):
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(FS), "-ac", "1", "-i", "pipe:0", "-c:a", "libvorbis",
                    "-q:a", str(quality), "-map_metadata", "-1", "-fflags", "+bitexact", "-flags", "+bitexact", str(path)],
                   input=x.astype(np.float32).tobytes(), check=True)


def make(name):
    count, seed, recipe, seconds, target, quality = SOUNDS[name]
    for k in range(count):
        rng = np.random.default_rng(9000 + seed + k)
        n = int((PIECE if seconds is None else seconds) * FS)
        write(shaped(recipe(n, rng), seconds, target), OUT / f"{name}_{k + 1}.ogg", quality)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    only = sys.argv[1:] or list(SOUNDS)
    for name in only:
        make(name)
    files = sorted(OUT.glob("*.ogg"))
    print(f"{len(files)} files, {sum(f.stat().st_size for f in files) / 1024:.0f} KB")


if __name__ == "__main__":
    main()
