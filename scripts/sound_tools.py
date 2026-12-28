#!/usr/bin/env python3
"""Shared tools of the sound generators (generate_ambient_sounds.py,
generate_nature_sounds.py): filters, noise and modulation curves, grain trains,
mastering, encoding and checks. Not a program of its own.

Requirements: Python 3.9+, numpy, and an ``ffmpeg`` binary with libvorbis on
PATH (it encodes the files and decodes them again for the checks).

How it is made
--------------
All filtering is done in the frequency domain (zero-phase, circular), all
modulation curves are random but made of whole cycles over the loop, impulse
trains are convolved circularly (bursts near the end ring on into the start).
Each loop is therefore exactly periodic, so Minecraft can loop the decoded
buffer with no click. A "morph" between copies of one noise filtered at several
cutoffs gives the time-varying filters.

Everything is band-limited to 25 Hz to 15 kHz, so the game can shift the pitch
by about +-25 % with nothing falling below hearing or aliasing. The loops are
mastered to -18 dBFS RMS through a look-ahead peak limiter that wraps around
the loop; if Vorbis coding error still pushes a decoded peak over -1 dBFS,
the loop is limited again to a lower ceiling and re-encoded. Each loop is
finally rotated to start at its quietest moment, so the first playback starts
gently and the joint never falls on a burst.

After encoding, every file is decoded again and checked: same sample count,
no time offset, peak level, and the loop joint: the high-frequency energy of
the 5 ms window across the joint (as if the file were played twice in a row)
is divided by the median of the windows within 0.25 s, and that ratio is
ranked against the same ratio for every other window of the loop. A rank
above the 99th percentile fails.
"""
import subprocess

import numpy as np
from numpy.lib.stride_tricks import sliding_window_view

FS = 44100
VORBIS_QUALITY = "4"
LOOP_RMS_DB = -18.0
LOOP_PEAK_LIMIT_DB = -1.0  # on the decoded file
LOOP_CEILING_DB = -2.5  # first limiter ceiling; Vorbis coding error adds to the peaks


# ---------------------------------------------------------------------------
# Small helpers
# ---------------------------------------------------------------------------

def db(level):
    """Decibels to a linear gain (works on arrays)."""
    return 10.0 ** (np.asarray(level) / 20.0)


def rms(x):
    return float(np.sqrt(np.mean(np.square(x))))


def unit(x):
    """Scale to unit RMS."""
    return x / rms(x)


def squash(s):
    """Map an unbounded control value smoothly onto 0..1 (0 -> 0.5)."""
    return 0.5 + 0.5 * np.tanh(s)


# ---------------------------------------------------------------------------
# Filter responses: functions of frequency (Hz) returning a magnitude gain
# ---------------------------------------------------------------------------

def lowpass(fc, order=2):
    return lambda f: 1.0 / np.sqrt(1.0 + (f / fc) ** (2 * order))


def highpass(fc, order=2):
    return lambda f: (f / fc) ** order / np.sqrt(1.0 + (f / fc) ** (2 * order))


def bandpass(lo, hi, order=2):
    return lambda f: highpass(lo, order)(f) * lowpass(hi, order)(f)


def tilt(exponent, ref=1000.0):
    """Power-law amplitude slope: -0.5 is pink noise, -1.0 brown noise."""
    return lambda f: (np.maximum(f, 1.0) / ref) ** exponent


def sweep(lo, hi, steps=8):
    """Low-passes with cutoffs spaced geometrically from lo to hi, for morph()."""
    return [lowpass(fc) for fc in np.geomspace(lo, hi, steps)]


# ---------------------------------------------------------------------------
# Periodic building blocks (everything wraps around the loop length n)
# ---------------------------------------------------------------------------

def filt(x, *responses):
    """Zero-phase circular filter: multiply the spectrum of x by each response."""
    f = np.fft.rfftfreq(len(x), 1.0 / FS)
    spectrum = np.fft.rfft(x)
    for response in responses:
        spectrum = spectrum * response(f)
    return np.fft.irfft(spectrum, len(x))


def noise(n, rng, *responses):
    """Gaussian noise shaped by the responses, periodic over n samples, unit RMS."""
    return unit(filt(rng.standard_normal(n), *responses))


def wander(n, rng, lo, hi):
    """Smooth random control curve with 1/f energy between lo and hi Hz.

    Zero mean, unit RMS, made of whole cycles over the n samples."""
    return noise(n, rng, bandpass(lo, hi), tilt(-0.5))


def morph(x, responses, position):
    """Time-varying filter: crossfade between copies of x filtered by each
    response (ordered dark to bright) at position (0..1, one value per sample).

    The copies are levelled to unit RMS, so only the tone changes; levels are
    always set explicitly by the callers."""
    bank = np.stack([unit(filt(x, response)) for response in responses])
    p = np.clip(position, 0.0, 1.0) * (len(responses) - 1)
    i = np.minimum(p.astype(int), len(responses) - 2)
    frac = p - i
    cols = np.arange(len(x))
    return bank[i, cols] * (1.0 - frac) + bank[i + 1, cols] * frac


def grains(rng, rate, carrier, decay_ms, sigma):
    """Bursts of `carrier` noise fired at random times.

    Events arrive at `rate` (events per second, one value per sample); each
    opens a gate with a 0.1 ms attack and an exponential decay, scaled by a
    log-normal random size. The gate train is a circular convolution, so a
    burst near the end of the loop rings on into its start."""
    n = len(rate)
    hits = rng.random(n) < rate / FS
    train = np.zeros(n)
    train[hits] = rng.lognormal(0.0, sigma, np.count_nonzero(hits))
    t = np.arange(n) / FS
    kernel = np.exp(-t / (decay_ms / 1000.0)) * np.minimum(1.0, t / 0.0001)
    gate = np.fft.irfft(np.fft.rfft(train) * np.fft.rfft(kernel), n)
    return carrier * gate


def limit(x, ceiling, window_ms):
    """Look-ahead peak limiter that wraps around the loop.

    The gain is the running minimum of ceiling/|x| over the window, smoothed by
    a Hann window of the same length; every smoothed value is an average of
    minima that each cover the sample itself, so no peak can exceed the
    ceiling. Both steps wrap around the loop."""
    need = np.minimum(1.0, ceiling / np.maximum(np.abs(x), 1e-12))
    h = int(FS * window_ms / 2000)
    hold = sliding_window_view(np.concatenate((need[-h:], need, need[:h])), 2 * h + 1).min(axis=1)
    taper = np.hanning(2 * h + 3)[1:-1]
    gain = np.convolve(np.concatenate((hold[-h:], hold, hold[:h])), taper / taper.sum(), mode="valid")
    return x * gain


def master_loop(x, limiter_ms, ceiling_db):
    """Band-limit to 25 Hz to 15 kHz, set -18 dBFS RMS, limit peaks, remove DC.

    Finally the loop is rotated to start at its quietest moment (smoothed over
    about 0.1 s): the first playback starts gently and the loop joint never
    falls on a loud burst."""
    x = filt(x, highpass(25.0), lowpass(15000.0, 4))
    gain = db(LOOP_RMS_DB) / rms(x)
    for _ in range(3):  # limiting costs a little level, so aim again
        y = limit(x * gain, db(ceiling_db), limiter_ms)
        gain *= db(LOOP_RMS_DB) / rms(y)
    y = y - y.mean()
    return np.roll(y, -int(np.argmin(filt(np.square(y), lowpass(5.0)))))


# ---------------------------------------------------------------------------
# Encoding and checks
# ---------------------------------------------------------------------------

def encode(x, path):
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(FS), "-ac", "1", "-i", "pipe:0",
         "-c:a", "libvorbis", "-q:a", VORBIS_QUALITY, "-map_metadata", "-1",
         "-fflags", "+bitexact", "-flags", "+bitexact", str(path)],
        input=x.astype(np.float32).tobytes(), check=True)


def decode(path):
    result = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-f", "f32le", "-ac", "1", "pipe:1"],
                            capture_output=True, check=True)
    return np.frombuffer(result.stdout, np.float32).astype(np.float64)


def lag(reference, decoded):
    """Time offset (samples) of decoded against reference, by circular cross-correlation."""
    c = np.fft.irfft(np.fft.rfft(decoded) * np.conj(np.fft.rfft(reference)), len(reference))
    k = int(np.argmax(c))
    return k if k < len(c) // 2 else k - len(c)


def seam(x, window_ms=5.0, context_s=0.25):
    """Click measure at the loop joint, i.e. between the last and first sample.

    The high-passed signal (sample-to-sample difference, taken circularly, as
    if the loop were concatenated with itself) is summed in 5 ms windows, one
    of them centred on the joint. Each window is divided by the median of the
    windows within +-0.25 s. Returns that ratio at the joint and the
    percentile it ranks at among the same ratio for every other window."""
    w = int(FS * window_ms / 1000)
    energy = np.square(x - np.roll(x, 1))  # energy[0] is the joint
    energy = np.roll(energy, w // 2)
    windows = energy[: len(x) // w * w].reshape(-1, w).sum(axis=1)  # windows[0] straddles the joint
    k = int(context_s * 1000 / window_ms)
    context = sliding_window_view(np.concatenate((windows[-k:], windows, windows[:k])), 2 * k + 1)
    ratio = windows / np.median(context, axis=1)
    return ratio[0], 100.0 * np.mean(ratio[1:] < ratio[0])


def to_db(value):
    return 20.0 * np.log10(value) if value > 0 else -np.inf


def encode_loop(x, limiter_ms, path):
    """Master and encode a loop. If the coding error pushed a decoded peak over
    the limit, master it again with the ceiling lowered by the excess."""
    ceiling = LOOP_CEILING_DB
    while True:
        y = master_loop(x, limiter_ms, ceiling)
        encode(y, path)
        excess = to_db(np.max(np.abs(decode(path)))) - LOOP_PEAK_LIMIT_DB
        if excess <= 0.0:
            return y
        ceiling -= excess + 0.25


def check(name, loops, intended, path):
    """Decode the file, print its measurements, and return False if a check fails."""
    decoded = decode(path)
    problems = []
    # (some decoders leave out the last short block, which is silence in a one-shot)
    if len(decoded) != len(intended) and (loops or abs(len(decoded) - len(intended)) > 256):
        problems.append(f"decoded {len(decoded)} samples, expected {len(intended)}")
    if len(decoded) != len(intended):
        decoded = np.pad(decoded, (0, max(0, len(intended) - len(decoded))))[: len(intended)]
    offset = lag(intended, decoded)
    if offset:
        problems.append(f"decoded audio is offset by {offset} samples")
    peak = to_db(np.max(np.abs(decoded)))
    spectrum = np.abs(np.fft.rfft(decoded)) ** 2
    centroid = float(np.sum(np.fft.rfftfreq(len(decoded), 1.0 / FS) * spectrum) / np.sum(spectrum))
    if loops:
        ratio, rank = seam(decoded)
        joint = f"{ratio:5.2f} (p{rank:3.0f})"
        if peak > LOOP_PEAK_LIMIT_DB:
            problems.append(f"peak {peak:.2f} dBFS")
        if rank > 99.0:
            problems.append("click at the loop joint")
    else:
        edges = max(rms(decoded[: FS // 20]), rms(decoded[-FS // 20:]))
        joint = f"first/last 50 ms {to_db(edges):.0f} dBFS"
        if edges > db(-60.0):
            problems.append("does not start and end in silence")
    print(f"{name:16s} {len(decoded) / FS:5.2f} s {len(decoded):7d} {path.stat().st_size / 1024:6.1f} KB "
          f"{to_db(rms(decoded)):6.1f} {peak:6.1f} {centroid:7.0f} Hz  {joint}"
          + "".join(f"  !! {p}" for p in problems))
    return not problems
