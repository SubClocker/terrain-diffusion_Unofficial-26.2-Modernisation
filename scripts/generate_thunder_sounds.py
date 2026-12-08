#!/usr/bin/env python3
"""Synthesise the thunder of terrain-diffusion-mc.

Writes mono Ogg Vorbis files to
src/main/resources/assets/terrain-diffusion-mc/sounds/weather/. Everything is
built from seeded random numbers (no recorded audio), so every run produces the
same sounds.

Requirements: Python 3.9+, numpy, and an ``ffmpeg`` binary with libvorbis on
PATH (it encodes the files and decodes them again for the checks). From the
repository root:

    python3 scripts/generate_thunder_sounds.py

The sounds
----------
Thunder is the sound of a long, crooked lightning channel: every few metres of
it sends out a pressure pulse (an N-wave a few milliseconds long), and the
pulses reach the listener one after another, the nearest part of the channel
first. Where a stretch of the channel lies square to the listener its pulses
arrive almost together: the loud claps and peals. The farther the channel, the
more the air takes away the high frequencies (about 1.5 dB per km at 2 kHz,
a tenth of that at 100 Hz), so distant thunder is a low rumble.

Four bands, from near to far, each in three lengths (4, 8 and 14 s; the game
picks the one that fits how long the channel's sound takes to pass):

thunder_crack_*   (under 1.5 km) a sharp, broadband clap (an N-wave of 2 to
                  4 ms) followed by a dense, bright roll; 44.1 kHz.
thunder_peal_*    (1.5 to 6 km) no clap: a rolling peal, low-passed at about
                  2 kHz, its onset a tenth of a second long; 44.1 kHz.
thunder_rumble_*  (6 to 15 km) low-passed at about 500 Hz, soft onset, long
                  rolls; 22.05 kHz.
thunder_rumble_far_* (beyond 12 km) low-passed at about 150 Hz, a slow swell
                  and fade; 22.05 kHz.

The game crossfades two neighbouring bands by distance, lowers the pitch a
little with distance (which also lengthens the sound) and sets the level from
the distance (spreading and air absorption); see ThunderAcoustics.

Each file starts and ends in digital silence, is normalised to -20 dBFS RMS
with its peaks softly limited below -1 dBFS, and is checked after decoding:
length, peak, and the spectrum (the clap must have energy above 4 kHz, the far
rumble none to speak of above 500 Hz).
"""
import subprocess
import sys
from pathlib import Path

import numpy as np

OUT_DIR = (Path(__file__).resolve().parent.parent
           / "src/main/resources/assets/terrain-diffusion-mc/sounds/weather")
VORBIS_QUALITY = "3"
RMS_DB = -20.0
PEAK_LIMIT_DB = -1.0
LENGTHS = (4.0, 8.0, 14.0)

# band: sample rate, low-pass cutoff (Hz) and order, onset (s), mean pulse length (ms), clap
BANDS = {
    "crack": (44100, 9000.0, 2, 0.004, 3.0, True),
    "peal": (44100, 2000.0, 2, 0.10, 6.0, False),
    "rumble": (22050, 500.0, 3, 0.35, 14.0, False),
    "rumble_far": (22050, 150.0, 4, 1.0, 28.0, False),
}


def db(level):
    return 10.0 ** (np.asarray(level) / 20.0)


def rms(x):
    return float(np.sqrt(np.mean(np.square(x))))


def to_db(v):
    return 20.0 * np.log10(v) if v > 0 else -np.inf


def nwave(fs, ms):
    """An N-wave (the pressure pulse of a short stretch of channel), ms long."""
    n = max(3, int(fs * ms / 1000.0))
    return np.linspace(1.0, -1.0, n)


def lowpass(x, fs, fc, order):
    f = np.fft.rfftfreq(len(x), 1.0 / fs)
    h = 1.0 / np.sqrt(1.0 + (f / fc) ** (2 * order))
    h *= 1.0 / np.sqrt(1.0 + (25.0 / np.maximum(f, 1e-3)) ** 4)   # and above 25 Hz
    return np.fft.irfft(np.fft.rfft(x) * h, len(x))


def thunder(band, seconds, seed):
    fs, fc, order, onset, pulse_ms, clap = BANDS[band]
    rng = np.random.default_rng(seed)
    n = int(round(seconds * fs))
    x = np.zeros(n + fs)   # (room for the last pulses)
    t = np.arange(n) / fs
    end = seconds - 0.6

    # How the channel's pulses arrive: a decaying rate with peals, where stretches of
    # the channel lie square to the listener and their pulses bunch up.
    peals = rng.uniform(onset, end * 0.8, size=int(2 + seconds / 2.5))
    peal_w = rng.uniform(0.05, 0.35, size=len(peals)) * (1.0 + seconds / 8.0)
    peal_a = rng.lognormal(0.0, 0.5, size=len(peals))
    rise = np.clip(t / max(onset, 1e-3), 0.0, 1.0) ** 1.5
    decay = np.exp(-np.maximum(t - onset, 0.0) / (0.35 * seconds))
    fade = np.clip((end - t) / 0.9, 0.0, 1.0) ** 2
    density = rise * (0.35 + decay)
    for c, w, a in zip(peals, peal_w, peal_a):
        density += a * np.exp(-0.5 * ((t - c) / w) ** 2)
    density *= fade
    rate = 900.0 * density / density.max()   # pulses per second at the busiest
    count = rng.poisson(rate / fs)
    starts = np.repeat(np.arange(n), count)
    amps = rng.lognormal(0.0, 0.6, size=len(starts)) * rng.choice((-1.0, 1.0), size=len(starts))
    lengths = rng.gamma(4.0, pulse_ms / 4.0, size=len(starts))
    for s, a, ms in zip(starts, amps, lengths):
        p = nwave(fs, ms) * a
        x[s:s + len(p)] += p
    if clap:
        # the clap: the nearest stretch of the channel, a few loud, sharp N-waves together
        s0 = int(0.05 * fs)
        for k in range(4):
            p = nwave(fs, rng.uniform(1.5, 4.0)) * (12.0 / (k + 1))
            s = s0 + int(rng.uniform(0.0, 0.012) * fs)
            x[s:s + len(p)] += p
    x = x[:n]
    # the low, rolling body under it all (brown noise following the arrivals)
    body = np.cumsum(rng.standard_normal(n))
    body = lowpass(body - np.mean(body), fs, min(fc, 120.0), 2)
    body *= np.sqrt(np.convolve(density, np.ones(int(0.2 * fs)) / int(0.2 * fs), mode="same"))
    x = lowpass(x, fs, fc, order) + 0.6 * rms(lowpass(x, fs, fc, order)) / max(rms(body), 1e-12) * body
    # digital silence at both ends (a 30 ms ramp after the first 20 ms)
    a, b = int(0.02 * fs), int(0.05 * fs)
    x[:a] = 0.0
    x[a:b] *= 0.5 - 0.5 * np.cos(np.linspace(0.0, np.pi, b - a))
    x *= fade
    x[-int(0.05 * fs):] = 0.0
    x *= db(RMS_DB) / rms(x)
    ceiling = db(PEAK_LIMIT_DB - 0.8)
    x = ceiling * np.tanh(x / ceiling)
    return x, fs


def encode(x, fs, path):
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(fs), "-ac", "1", "-i", "pipe:0",
         "-c:a", "libvorbis", "-q:a", VORBIS_QUALITY, "-map_metadata", "-1",
         "-fflags", "+bitexact", "-flags", "+bitexact", str(path)],
        input=x.astype(np.float32).tobytes(), check=True)


def decode(path):
    r = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-f", "f32le", "-ac", "1", "pipe:1"],
                       capture_output=True, check=True)
    return np.frombuffer(r.stdout, np.float32).astype(np.float64)


def band_db(x, fs, lo, hi):
    """Energy between lo and hi Hz relative to all of it, dB."""
    s = np.abs(np.fft.rfft(x)) ** 2
    f = np.fft.rfftfreq(len(x), 1.0 / fs)
    return 10.0 * np.log10(max(np.sum(s[(f >= lo) & (f < hi)]), 1e-30) / np.sum(s))


def check(name, band, x, fs, path):
    d = decode(path)
    problems = []
    if abs(len(d) - len(x)) > 0:
        problems.append(f"decoded {len(d)} samples, expected {len(x)}")
    peak = to_db(np.max(np.abs(d)))
    if peak > PEAK_LIMIT_DB:
        problems.append(f"peak {peak:.2f} dBFS")
    hi4k = band_db(d, fs, 4000.0, fs / 2) if fs > 8000 else -np.inf
    hi500 = band_db(d, fs, 500.0, fs / 2)
    if band == "crack" and hi4k < -35.0:
        problems.append(f"too little above 4 kHz ({hi4k:.1f} dB)")
    if band == "rumble_far" and hi500 > -30.0:
        problems.append(f"too much above 500 Hz ({hi500:.1f} dB)")
    edges = max(rms(d[: fs // 200]), rms(d[-fs // 50:]))
    if edges > db(-60.0):
        problems.append("does not start and end in silence")
    print(f"{name:24s} {len(d) / fs:5.2f} s {fs:5d} Hz {path.stat().st_size / 1024:6.1f} KB "
          f"rms {to_db(rms(d)):6.1f} peak {peak:6.1f}  >4k {hi4k:6.1f} dB  >500 {hi500:6.1f} dB"
          + "".join(f"  !! {p}" for p in problems))
    return not problems


def main():
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    ok = True
    for b, band in enumerate(BANDS):
        for l, seconds in enumerate(LENGTHS):
            name = f"thunder_{band}_{int(seconds)}s"
            x, fs = thunder(band, seconds, 2201 + 10 * b + l)
            path = OUT_DIR / f"{name}.ogg"
            encode(x, fs, path)
            ok &= check(name, band, x, fs, path)
    if not ok:
        sys.exit("some thunder sounds failed their checks")


if __name__ == "__main__":
    main()
