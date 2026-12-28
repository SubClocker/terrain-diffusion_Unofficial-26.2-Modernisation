#!/usr/bin/env python3
"""Synthesise the surf and the water's edge of terrain-diffusion-mc.

These are the sounds the client's AmbientSoundHandler plays on the shores around
the player (wind and running water: generate_nature_sounds.py). Writes mono 44.1 kHz Ogg Vorbis files to
src/main/resources/assets/terrain-diffusion-mc/sounds/ambient/. Everything is
built from seeded random noise (no recorded audio), so every run produces the
same sounds. Positional sounds must be mono (stereo is not placed in 3D).

Requirements: Python 3.9+, numpy, and an ``ffmpeg`` binary with libvorbis on
PATH. The filters, modulation curves, grain trains, mastering, encoding and
checks are those of sound_tools.py, so the loops
are exactly periodic and join without a click. From the repository root:

    python3 scripts/generate_ambient_sounds.py

The sounds
----------
surf_wash (12 s loop)
    Foam and backwash between the breakers: fizzing hiss (800 Hz to 9 kHz and
    thousands of tiny bubbles) in slow swells, a shingle roll rising in the
    backwash, and a low body 12 dB down.
surf_slap_1/2 (2.5 s, one-shot)
    A small wave: a short rise, a slap (200 Hz to 2.5 kHz) and 2 s of fizz.
surf_break_1/2 (5 s, one-shot)
    A breaker: a 1.2 s rising roar whose low-pass opens from 300 Hz to 1.5
    kHz, the plunge (the low-pass opens to 8 kHz, with a 60 to 120 Hz thump)
    and 3.5 s of foam.
surf_crash_1/2 (6.5 s, one-shot)
    A big breaker: a longer rise, a heavy 40 to 100 Hz boom, a second smaller
    collapse 0.7 s after the first and 4.5 s of foam.
surf_roar_1/2 (8 s loop)
    The air a breaking wave beats under, breaking up into bubbles: noise with
    most of its power from 60 to 400 Hz that falls by 6 dB per octave above
    (10 for the plunging waves of Means and Heitmeyer 2002 together with the
    thump), lumpy at 2 to 12 Hz, over large bubbles (4 to 20 mm, 160 to 800 Hz).
surf_rush_1/2 (8 s loop)
    The hiss of the lip, the spray and the foam: 900 Hz to 10 kHz noise that
    falls by 5 dB per octave above 2 kHz, and thousands of bubbles of 0.3 to 2
    mm (Deane and Stokes 2002's smaller ones, under the Hinze scale).
surf_hollow (6 s loop)
    The ring of the air in a tube of water of 0.6 m radius: noise through the
    first five modes across a round pipe (1.841, 3.054, 3.832, 4.201, 5.318
    times c / (2 pi R): 168 to 484 Hz), a tenth of its pitch wide, over a
    quiet low rush. The game sets the pitch to the tube's size.
surf_rip_1/2 (1.4 s, one-shot)
    The lip thrown: a tearing hiss from 1.5 kHz up that rises for half a
    second, ragged at 20 to 60 Hz, and ends as the water lands.
surf_thump_1/2/3 (2.6 s, one-shot)
    The lip of a wave of 1 m landing on the air it shuts in: the plume of
    air and bubbles swings in its first three round modes (33, 76 and 119 Hz,
    the zeros of J0 at a sound speed of 26 m/s in water with 30 % of air and a
    radius of 0.3 m: Carey and others 1993, Loewen and Melville 1994), each
    dying within a few swings, with the slap of the water and a rumble that
    goes on for a second. The game sets the pitch to the wave's size.
surf_spit_1/2 (1.8 s, one-shot)
    The air of a tube that shuts, blown out of its end with spray: a breath
    that opens within 0.1 s from 300 Hz to 6 kHz and dies in half a second,
    with a patter of drops.
surf_clap_1/2 (4.5 s, one-shot)
    A wave against rock: the clap of the air pocket between water and wall (a
    few milliseconds of rise), the slap of the sheet going up, drops that fall
    back a second later and the water draining out of the cracks.
shore_hiss_1/2 (7 and 9 s loops)
    The thin sheet of water on its way up the sand, close by: noise of 1.2 to
    9 kHz, lumpy at 3 to 9 Hz, and the fizz of bubbles of 0.35 to 1 mm. The
    game plays it as loud as the edge of the water is fast.
shore_lap_1..5 (1.0 s, one-shot)
    A small lap: the edge folds over with a soft splash of 300 to 2600 Hz and
    leaves two to five bubbles of 1.5 to 4 mm (0.8 to 2.2 kHz).
shore_drip_1..6 (0.75 s, one-shot)
    What trickles back: one to three single bubbles of 1 to 3 mm (1.1 to
    3.3 kHz, Minnaert 1933), each some ten to thirty swings long.
shore_pebbles_1..4 (1.3 s, one-shot)
    Pebbles rolling back with the water: knocks of stones of 5 to 25 mm (each
    three partials of 2 to 9 kHz that die within ten milliseconds), dense at
    first and then fewer.
shore_gurgle_1..3 (1.3 s, one-shot)
    Water in the joints of a wall or between rocks: a soft slap, then five to
    nine bubbles of 4 to 9 mm (360 to 800 Hz), each a little higher than the
    one before as the gap fills.
shore_far_1/2 (11 and 13 s loops)
    All the other waves along the shore at once, from the left and from the
    right: a steady soft roar of 45 to 700 Hz with a trace up to 2.6 kHz. The
    game lets each rise and fall slowly by chance.
surf_distant (16 s loop)
    Surf heard from afar: brown-ish noise under 600 Hz (30 dB down by
    1.2 kHz) swelling with two waves per loop, each rising over 2 to 3 s, and
    a very faint 1 to 2 kHz hiss following the swells.

The loops are mastered (-18 dBFS RMS, decoded peak at
most -1 dBFS, rotated to their quietest moment, joint checked against every
other window of the loop); the one-shots start and end in digital silence and
peak at -3 dBFS. Broadband water noise is coded at Vorbis quality 3, the rest
at 4. The script fails if any check fails or if all the files together come
to more than 3 MB.
"""
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sound_tools as W  # noqa: E402

from sound_tools import (  # noqa: E402
    FS, bandpass, db, filt, grains, highpass, lowpass, morph, noise, squash, sweep, tilt, unit, wander)

OUT_DIR = (Path(__file__).resolve().parent.parent
           / "src/main/resources/assets/terrain-diffusion-mc/sounds/ambient")
ONE_SHOT_PEAK_DB = -3.0
MAX_TOTAL_BYTES = 3 * 1024 * 1024


# ---------------------------------------------------------------------------
# Building blocks
# ---------------------------------------------------------------------------

def place(out, start, burst):
    """Add burst into out at start, wrapping around the end (circular)."""
    n = len(out)
    idx = (start + np.arange(len(burst))) % n
    np.add.at(out, idx, burst)


def arrivals(n, rng, rate):
    """Random event times (sample indices) at `rate` events/s (array per sample)."""
    return np.flatnonzero(rng.random(n) < rate / FS)


def bubbles(n, rng, rate, r_mm, amp_sigma=0.5, chirp=0.1, max_s=0.25):
    """Water bubbles (van den Doel 2005), placed circularly over n samples.

    Each bubble of radius r rings at the Minnaert frequency f0 = 3.26 / r Hz
    (r in metres) with damping d = 0.13 f0 + 0.0072 f0^1.5 per second, and its
    pitch rises as it nears the surface: f(t) = f0 (1 + chirp d t). The
    amplitude grows as r^1.5. Radii are log-uniform within r_mm (mm)."""
    out = np.zeros(n)
    starts = arrivals(n, rng, rate)
    lo, hi = np.log(r_mm[0]), np.log(r_mm[1])
    for s in starts:
        r = np.exp(rng.uniform(lo, hi)) / 1000.0
        f0 = 3.26 / r
        d = 0.13 * f0 + 0.0072 * f0 ** 1.5
        length = int(min(max_s, 6.0 / d) * FS)
        if length < 4 or f0 > 15000.0:
            continue
        t = np.arange(length) / FS
        phase = 2 * np.pi * f0 * (t + 0.5 * chirp * d * t * t)
        a = (r * 1000.0) ** 1.5 * rng.lognormal(0.0, amp_sigma)
        place(out, int(s), a * np.sin(phase) * np.exp(-d * t))
    return out


def gate_bursts(n, rng, rate, carrier, decay_s, sigma=0.5, attack_s=0.002):
    """Like W.grains but with an explicit attack and decays drawn from a range."""
    out = np.zeros(n)
    for s in arrivals(n, rng, rate):
        decay = rng.uniform(*decay_s)
        length = int(min(6 * decay + attack_s, 2.0) * FS)
        t = np.arange(length) / FS
        env = np.minimum(1.0, t / attack_s) * np.exp(-np.maximum(t - attack_s, 0.0) / decay)
        idx = (s + np.arange(length)) % n
        place(out, int(s), carrier[idx] * env * rng.lognormal(0.0, sigma))
    return out


# ---------------------------------------------------------------------------
# Sea
# ---------------------------------------------------------------------------

def surf_wash(n, rng):
    swell = unit(wander(n, rng, 1.0 / 12.0, 1.0 / 6.0) + 0.3 * wander(n, rng, 0.2, 0.6))
    hiss = noise(n, rng, bandpass(800.0, 9000.0)) * db(3.5 * swell)
    fizz = bubbles(n, rng, np.full(n, 4000.0) * np.exp(0.5 * swell), (0.3, 1.0), max_s=0.01)
    back = squash(-1.5 * swell)  # the backwash runs while the swell falls
    roll = grains(rng, 600.0 * (0.3 + back), noise(n, rng, bandpass(2000.0, 5000.0)), 1.5, 0.5)
    body = noise(n, rng, tilt(-0.8), bandpass(80.0, 300.0)) * db(3.0 * swell)
    return unit(hiss) + 0.8 * unit(fizz) + db(-8.0) * unit(roll) + db(-12.0) * body


def breaker(n, rng, rise, plunge_at, decay, boom_hz, boom_db, second, slap_only=False):
    """One wave breaking (one-shot, n samples, silent at both ends)."""
    t = np.arange(n) / FS
    lead = 0.03
    u = np.clip((t - lead) / rise, 0.0, 1.0)
    rise_env = (0.5 - 0.5 * np.cos(np.pi * u)) ** 1.5
    after = np.maximum(t - plunge_at, 0.0)
    tail_end = n / FS - 0.06
    fade = np.clip((tail_end - t) / 0.6, 0.0, 1.0) ** 2
    env = np.where(t < plunge_at, rise_env, np.exp(-after / (decay / 3.0)) * 0.75 + 0.25 * np.exp(-after / decay))
    if slap_only:
        roar = noise(n, rng, tilt(-0.3), bandpass(200.0, 2500.0))
        fizz = noise(n, rng, bandpass(2000.0, 8000.0))
        fizz_env = np.where(t < plunge_at, 0.0, np.exp(-after / (decay / 2.5)))
        y = roar * env * np.where(t < plunge_at, 0.4, 1.0) + 0.7 * fizz * fizz_env
    else:
        roar = noise(n, rng, tilt(-0.9), highpass(30.0), lowpass(12000.0, 4))
        bright = np.clip(np.where(t < plunge_at, 0.45 * u, 1.0 - 0.5 * np.clip(after / decay, 0, 1)), 0, 1)
        roar = morph(roar, sweep(300.0, 8000.0, 10), bright)
        thump = noise(n, rng, bandpass(boom_hz[0], boom_hz[1])) * np.exp(-after / 0.25) * (t >= plunge_at)
        thump_env = np.minimum(1.0, after / 0.02)
        fizz = noise(n, rng, bandpass(2000.0, 9000.0))
        fizz += unit(bubbles(n, rng, np.full(n, 3000.0), (0.3, 1.0), max_s=0.01))
        fizz_env = np.where(t < plunge_at, 0.0, np.minimum(1.0, after / 0.15) * np.exp(-after / decay))
        turb = db(2.0 * wander(n, rng, 2.0, 10.0))
        y = roar * env * turb + db(boom_db) * thump * thump_env + db(-4.0) * unit(fizz) * fizz_env
        if second:
            a2 = np.maximum(t - plunge_at - 0.7, 0.0)
            y += 0.6 * roar * np.minimum(1.0, a2 / 0.05) * np.exp(-a2 / 0.6) * (t >= plunge_at + 0.7)
    y = y * fade
    y[: int(lead * FS)] = 0.0
    y[-int(0.05 * FS):] = 0.0
    y = filt(y, highpass(25.0), lowpass(15000.0, 4))
    y[: int(0.02 * FS)] = 0.0
    y[-int(0.05 * FS):] = 0.0
    return y * (db(ONE_SHOT_PEAK_DB) / np.max(np.abs(y)))


def surf_slap(n, rng):
    return breaker(n, rng, 0.15, 0.2, 1.4, (100, 200), -30, False, slap_only=True)


def surf_break(n, rng):
    return breaker(n, rng, 1.2, 1.25, 2.6, (60.0, 120.0), -2.0, False)


def surf_crash(n, rng):
    return breaker(n, rng, 1.6, 1.65, 3.2, (40.0, 100.0), 2.0, True)


def surf_roar(n, rng):
    lumps = db(2.2 * unit(wander(n, rng, 2.0, 12.0)) + 1.6 * unit(wander(n, rng, 0.2, 1.0)))
    body = noise(n, rng, highpass(55.0), lowpass(420.0), lowpass(9000.0, 4))
    mid = noise(n, rng, tilt(-1.0), bandpass(250.0, 3000.0))
    big = bubbles(n, rng, np.full(n, 260.0) * np.clip(lumps, 0.3, 3.0), (4.0, 20.0), max_s=0.12)
    return (unit(body) + db(-7.0) * unit(mid)) * lumps + db(-8.0) * unit(big)


def surf_rush(n, rng):
    lumps = db(1.8 * unit(wander(n, rng, 3.0, 14.0)) + 1.2 * unit(wander(n, rng, 0.2, 1.0)))
    hiss = noise(n, rng, tilt(-0.85), highpass(900.0), lowpass(10000.0, 4))
    fizz = bubbles(n, rng, np.full(n, 5000.0) * np.clip(lumps, 0.3, 3.0), (0.3, 2.0), max_s=0.012)
    return unit(hiss) * lumps + db(-4.0) * unit(fizz)


# zeros of the derivatives of the Bessel functions: the modes across a round pipe with rigid walls
PIPE = (1.841, 3.054, 3.832, 4.201, 5.318)
# zeros of J0: the round modes of a column that gives way at its edge
COLUMN = (2.405, 5.520, 8.654)
AIR_SPEED, FROTH_SPEED = 343.0, float(np.sqrt(1.4 * 101325 / (1025 * 0.3 * 0.7)))


def surf_hollow(n, rng):
    out = np.zeros(n)
    for i, zero in enumerate(PIPE):
        f0 = zero * AIR_SPEED / (2 * np.pi * 0.6)
        out += unit(noise(n, rng, bandpass(f0 * 0.95, f0 * 1.05, 3))) * db(-2.5 * i) * db(1.5 * unit(wander(n, rng, 0.5, 4.0)))
    return out + db(-9.0) * unit(noise(n, rng, tilt(-1.0), bandpass(80.0, 900.0)))


def one_shot(y, n):
    """Silent at both ends, without what loudspeakers cannot play, the peak at -3 dBFS."""
    t = np.arange(n) / FS
    y = y * np.clip((n / FS - 0.06 - t) / 0.4, 0.0, 1.0) ** 2
    y[: int(0.03 * FS)] = 0.0
    y = filt(y, highpass(22.0), lowpass(15000.0, 4))
    y[: int(0.02 * FS)] = 0.0
    y[-int(0.05 * FS):] = 0.0
    return y * (db(ONE_SHOT_PEAK_DB) / np.max(np.abs(y)))


def surf_rip(n, rng):
    t = np.arange(n) / FS
    land = 0.75
    rise = np.clip((t - 0.03) / (land - 0.03), 0.0, 1.0) ** 1.7
    env = np.where(t < land, rise, np.exp(-(t - land) / 0.10))
    ragged = db(5.0 * unit(wander(n, rng, 18.0, 60.0)) + 2.0 * unit(wander(n, rng, 3.0, 9.0)))
    tear = noise(n, rng, tilt(-0.4), highpass(1500.0), lowpass(11000.0))
    drops = grains(rng, 900.0 * (0.2 + rise), noise(n, rng, bandpass(2500.0, 9000.0)), 1.2, 0.7)
    return one_shot((unit(tear) * ragged + 0.6 * unit(drops)) * env, n)


def surf_thump(n, rng):
    t = np.arange(n) / FS
    at = 0.05
    after = np.maximum(t - at, 0.0)
    on = t >= at
    y = np.zeros(n)
    for i, zero in enumerate(COLUMN):
        f0 = zero * FROTH_SPEED / (2 * np.pi * 0.3) * rng.uniform(0.94, 1.06)
        swings = 3.2 - 0.5 * i   # heavily damped: a few swings
        y += db(-4.0 * i) * np.sin(2 * np.pi * f0 * (after + 0.10 * after * np.exp(-after / 0.1))) * np.exp(-after * f0 / swings) * on
    slap = noise(n, rng, tilt(-0.9), bandpass(90.0, 5000.0)) * np.minimum(1.0, after / 0.006) * (0.75 * np.exp(-after / 0.05) + 0.25 * np.exp(-after / 0.25)) * on
    # the plume goes on breaking up: a rumble in lumps
    rumble = noise(n, rng, bandpass(28.0, 160.0)) * db(3.5 * unit(wander(n, rng, 3.0, 11.0))) * np.minimum(1.0, after / 0.06) * np.exp(-after / 0.5) * on
    return one_shot(y + 0.42 * slap + 0.42 * rumble, n)


def surf_spit(n, rng):
    t = np.arange(n) / FS
    u = np.clip((t - 0.03) / 0.12, 0.0, 1.0)
    after = np.maximum(t - 0.15, 0.0)
    env = np.sin(0.5 * np.pi * u) ** 2 * (0.7 * np.exp(-after / 0.18) + 0.3 * np.exp(-after / 0.5))
    breath = noise(n, rng, tilt(-0.6), highpass(180.0), lowpass(12000.0, 4))
    breath = morph(breath, sweep(500.0, 7000.0, 8), np.clip(u - 0.6 * np.clip(after / 0.9, 0.0, 1.0), 0.0, 1.0))
    huff = noise(n, rng, bandpass(120.0, 450.0))
    drops = grains(rng, 1500.0 * np.exp(-((t - 0.55) / 0.35) ** 2), noise(n, rng, bandpass(1800.0, 8000.0)), 2.0, 0.8)
    flutter = db(2.5 * unit(wander(n, rng, 9.0, 30.0)))
    return one_shot((unit(breath) + 0.6 * unit(huff)) * env * flutter + 0.16 * unit(drops) * np.clip(t / 0.2, 0.0, 1.0), n)


def surf_clap(n, rng):
    t = np.arange(n) / FS
    at = 0.05
    after = np.maximum(t - at, 0.0)
    on = t >= at
    clap = noise(n, rng, tilt(-0.7), bandpass(60.0, 7000.0)) * np.minimum(1.0, after / 0.002) * np.exp(-after / 0.035) * on
    knock = sum(np.sin(2 * np.pi * f * after) * np.exp(-after * f / 4.0) for f in (58.0, 97.0, 171.0)) * on
    sheet = noise(n, rng, tilt(-0.4), bandpass(500.0, 9000.0)) * np.minimum(1.0, after / 0.05) * np.exp(-after / 0.45) * db(2.0 * unit(wander(n, rng, 5.0, 20.0)))
    falling = np.exp(-((t - 1.25) / 0.4) ** 2)
    drops = gate_bursts(n, rng, 140.0 * falling, noise(n, rng, bandpass(900.0, 6000.0)), (0.004, 0.03), 0.7)
    drain = np.clip((t - 1.0) / 0.8, 0.0, 1.0) * np.exp(-np.maximum(t - 1.8, 0.0) / 0.9)
    gurgle = bubbles(n, rng, 260.0 * drain, (2.0, 9.0), max_s=0.12)
    trickle = noise(n, rng, tilt(-0.6), bandpass(500.0, 5000.0)) * drain * db(2.0 * unit(wander(n, rng, 1.0, 5.0)))
    return one_shot(clap + 0.35 * knock + 0.30 * sheet + 0.35 * unit(drops) * (falling > 1e-3) + 0.14 * unit(gurgle) + 0.07 * unit(trickle), n)


def short(y, n):
    """As one_shot, for sounds of a second or less."""
    t = np.arange(n) / FS
    y = filt(y * np.clip((n / FS - 0.07 - t) / 0.12, 0.0, 1.0) ** 2, highpass(60.0), lowpass(15000.0, 4))
    y = y * np.clip((t - 0.05) / 0.004, 0.0, 1.0) * np.clip((n / FS - 0.055 - t) / 0.01, 0.0, 1.0)
    return y * (db(ONE_SHOT_PEAK_DB) / np.max(np.abs(y)))


def bubble(n, at, r_mm, a, chirp=0.1):
    """One bubble of this radius that rings from `at` seconds on (see bubbles)."""
    f0 = 3260.0 / r_mm
    d = 0.13 * f0 + 0.0072 * f0 ** 1.5
    t = np.maximum(np.arange(n) / FS - at, 0.0)
    return a * np.sin(2 * np.pi * f0 * (t + 0.5 * chirp * d * t * t)) * np.exp(-d * t)


def shore_hiss(n, rng):
    lumps = db(2.2 * unit(wander(n, rng, 3.0, 9.0)) + 1.0 * unit(wander(n, rng, 0.3, 1.2)))
    sheet = noise(n, rng, tilt(-0.7), highpass(1200.0), lowpass(9000.0, 4))
    fizz = bubbles(n, rng, np.full(n, 1400.0) * np.clip(lumps, 0.3, 3.0), (0.35, 1.0), max_s=0.01)
    return unit(sheet) * lumps + db(-3.0) * unit(fizz)


def shore_lap(n, rng):
    t = np.arange(n) / FS
    y = np.zeros(n)
    for k in range(int(rng.integers(1, 3))):   # it folds once or twice
        at = 0.054 + 0.16 * k * rng.uniform(0.8, 1.3)
        after = np.maximum(t - at, 0.0)
        body = noise(n, rng, tilt(-0.9), bandpass(300.0, 2600.0))
        y += (0.6 if k else 1.0) * body * np.minimum(1.0, after / 0.035) * np.exp(-after / rng.uniform(0.07, 0.12)) * (t >= at)
    y = 0.45 * unit(y)
    for _ in range(int(rng.integers(2, 6))):
        y += bubble(n, rng.uniform(0.09, 0.6), np.exp(rng.uniform(np.log(1.5), np.log(4.0))), 0.9 * rng.lognormal(0.0, 0.5))
    return short(y, n)


def shore_drip(n, rng):
    y, at = np.zeros(n), 0.056
    for _ in range(int(rng.integers(1, 4))):
        y += bubble(n, at, np.exp(rng.uniform(0.0, np.log(3.0))), rng.lognormal(0.0, 0.5), 0.14)
        at += rng.uniform(0.05, 0.19)
    return short(y, n)


def shore_pebbles(n, rng):
    y = np.zeros(n)
    t = 0.056
    while t < n / FS - 0.14:
        # (a stone's note goes as one over its size)
        size = np.exp(rng.uniform(np.log(5.0), np.log(25.0)))
        base, a = 2000.0 * (25.0 / size) ** 0.8, (size / 25.0) ** 0.8 * rng.lognormal(0.0, 0.6)
        k = int(t * FS)
        tt = np.arange(min(n - k, int(0.05 * FS))) / FS
        knock = sum(b * np.sin(2 * np.pi * min(base * m, 14000.0) * tt + rng.uniform(0, 6.28)) for m, b in ((1.0, 1.0), (1.51, 0.6), (2.24, 0.4)))
        y[k:k + len(tt)] += a * knock * np.exp(-tt / rng.uniform(0.002, 0.007)) * np.minimum(1.0, tt / 0.0003)
        t += rng.exponential(0.012 + 0.05 * (t / (n / FS)) ** 1.5)
    return short(y, n)


def shore_gurgle(n, rng):
    t = np.arange(n) / FS
    after = np.maximum(t - 0.054, 0.0)
    slap = unit(noise(n, rng, tilt(-1.0), bandpass(140.0, 1600.0)) * np.minimum(1.0, after / 0.012) * np.exp(-after / 0.07) * (t >= 0.054))
    y, at, r = 0.30 * slap, rng.uniform(0.15, 0.23), rng.uniform(7.0, 9.0)
    for _ in range(int(rng.integers(5, 10))):
        y += bubble(n, at, r, 1.1 * rng.lognormal(0.0, 0.35), 0.18)
        at += rng.uniform(0.05, 0.13)
        r = max(3.8, r * rng.uniform(0.84, 0.99))
    return short(y, n)


def shore_far(n, rng):
    """All the waves along a shore at once: no single one stands out."""
    lumps = db(0.8 * unit(wander(n, rng, 0.3, 1.5)))
    body = unit(noise(n, rng, tilt(-1.1), highpass(45.0), lowpass(700.0, 2)))
    high = unit(noise(n, rng, tilt(-1.2), bandpass(600.0, 2600.0)))
    return (body + db(-13.0) * high) * lumps


def surf_distant(n, rng):
    t = np.arange(n) / FS
    period = n / FS
    waves = np.zeros(n)
    for c in (rng.uniform(0.1, 0.3) * period, rng.uniform(0.55, 0.8) * period):
        rise = rng.uniform(2.0, 3.0)
        d = (t - c + period / 2) % period - period / 2  # wrapped distance from the crest
        waves += np.where(d < 0, np.exp(-0.5 * (d / (rise / 2.0)) ** 2), np.exp(-d / 2.5))
    swell = 0.35 + waves / waves.max()
    body = noise(n, rng, tilt(-0.9), highpass(40.0), lowpass(600.0, 3)) * swell * db(1.0 * wander(n, rng, 0.2, 1.0))
    hiss = noise(n, rng, bandpass(1000.0, 2000.0)) * swell ** 2
    return body + db(-30.0) * hiss


# name, seconds, seed, recipe, limiter window ms (None: one-shot), vorbis quality
SOUNDS = (
    ("surf_wash", 12.0, 7211, surf_wash, 5.0, "3"),
    ("surf_slap_1", 2.5, 7221, surf_slap, None, "3"),
    ("surf_slap_2", 2.5, 7222, surf_slap, None, "3"),
    ("surf_break_1", 5.0, 7223, surf_break, None, "3"),
    ("surf_break_2", 5.0, 7224, surf_break, None, "3"),
    ("surf_crash_1", 6.5, 7225, surf_crash, None, "3"),
    ("surf_crash_2", 6.5, 7226, surf_crash, None, "3"),
    ("surf_roar_1", 8.0, 7231, surf_roar, 5.0, "3"),
    ("surf_roar_2", 8.0, 7232, surf_roar, 5.0, "3"),
    ("surf_rush_1", 8.0, 7233, surf_rush, 5.0, "3"),
    ("surf_rush_2", 8.0, 7234, surf_rush, 5.0, "3"),
    ("surf_hollow", 6.0, 7235, surf_hollow, 10.0, "3"),
    ("surf_rip_1", 1.4, 7236, surf_rip, None, "3"),
    ("surf_rip_2", 1.4, 7237, surf_rip, None, "3"),
    ("surf_thump_1", 2.6, 7238, surf_thump, None, "3"),
    ("surf_thump_2", 2.6, 7239, surf_thump, None, "3"),
    ("surf_thump_3", 2.6, 7240, surf_thump, None, "3"),
    ("surf_spit_1", 1.8, 7241, surf_spit, None, "3"),
    ("surf_spit_2", 1.8, 7242, surf_spit, None, "3"),
    ("surf_clap_1", 4.5, 7243, surf_clap, None, "3"),
    ("surf_clap_2", 4.5, 7244, surf_clap, None, "3"),
    ("shore_hiss_1", 7.0, 7251, shore_hiss, 5.0, "3"),
    ("shore_hiss_2", 9.0, 7252, shore_hiss, 5.0, "3"),
    ("shore_far_1", 11.0, 7290, shore_far, 10.0, "3"),
    ("shore_far_2", 13.0, 7291, shore_far, 10.0, "3"),
    *((f"shore_lap_{k}", 1.0, 7252 + k, shore_lap, None, "4") for k in range(1, 6)),
    *((f"shore_drip_{k}", 0.75, 7259 + k, shore_drip, None, "4") for k in range(1, 7)),
    *((f"shore_pebbles_{k}", 1.3, 7269 + k, shore_pebbles, None, "3") for k in range(1, 5)),
    *((f"shore_gurgle_{k}", 1.3, 7279 + k, shore_gurgle, None, "4") for k in range(1, 4)),
    ("surf_distant", 16.0, 7212, surf_distant, 10.0, "3"),
)


def main():
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    print(f"writing to {OUT_DIR}")
    print(f"{'sound':24s} {'length':>7s} {'samples':>7s} {'size':>9s} {'RMS':>6s} {'peak':>6s} "
          f"{'centroid':>10s}  loop joint: ratio (rank)")
    ok = True
    total = 0
    only = set(sys.argv[1:])
    for name, seconds, seed, recipe, limiter_ms, quality in SOUNDS:
        path = OUT_DIR / f"{name}.ogg"
        if only and name not in only:
            total += path.stat().st_size if path.exists() else 0
            continue
        W.VORBIS_QUALITY = quality
        x = recipe(int(round(seconds * FS)), np.random.default_rng(seed))
        loops = limiter_ms is not None
        if loops:
            x = W.encode_loop(x, limiter_ms, path)
        else:
            W.encode(x, path)
        ok &= W.check(f"{name:24s}"[:24], loops, x, path)
        total += path.stat().st_size
    print(f"total {total / 1024 / 1024:.2f} MB")
    if total > MAX_TOTAL_BYTES:
        ok = False
        print("!! the files come to more than 3 MB")
    if not ok:
        sys.exit("some checks failed")


if __name__ == "__main__":
    main()
