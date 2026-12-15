package com.github.xandergos.terraindiffusionmc.worldgen.disturbance;

/** Pure position hashes and value noise for the disturbance field (no state, no shared random streams). */
final class DHash {
    private DHash() {
    }

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static long h(long seed, long salt, long a, long b) {
        return mix(mix(mix(seed ^ salt * 0x9E3779B97F4A7C15L) + a * 0xC2B2AE3D27D4EB4FL) + b * 0x165667B19E3779F9L);
    }

    static long h(long seed, long salt, long a, long b, long c) {
        return mix(h(seed, salt, a, b) + c * 0x27D4EB2F165667C5L);
    }

    /** The i-th uniform number in [0, 1) drawn from hash {@code k}. */
    static double u(long k, int i) {
        return (mix(k + i * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53;
    }

    /** Standard normal from hash {@code k} (Box-Muller on two of its numbers). */
    static double gauss(long k, int i) {
        double a = Math.max(1e-12, u(k, i)), b = u(k, i + 1);
        return Math.sqrt(-2 * Math.log(a)) * Math.cos(2 * Math.PI * b);
    }

    /** Smooth value noise in [-1, 1] with lattice spacing {@code cell} blocks. */
    static double noise(long seed, long salt, double x, double z, double cell) {
        double fx = x / cell, fz = z / cell;
        long ix = (long) Math.floor(fx), iz = (long) Math.floor(fz);
        double tx = fx - ix, tz = fz - iz;
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        double v00 = u(h(seed, salt, ix, iz), 0), v10 = u(h(seed, salt, ix + 1, iz), 0);
        double v01 = u(h(seed, salt, ix, iz + 1), 0), v11 = u(h(seed, salt, ix + 1, iz + 1), 0);
        double v = (v00 + (v10 - v00) * tx) * (1 - tz) + (v01 + (v11 - v01) * tx) * tz;
        return v * 2 - 1;
    }

    /** One-dimensional smooth noise in [-1, 1] (along a path), spacing {@code cell}. */
    static double noise1(long k, double t, double cell) {
        double f = t / cell;
        long i = (long) Math.floor(f);
        double s = f - i;
        s = s * s * (3 - 2 * s);
        double a = u(mix(k + i), 0), b = u(mix(k + i + 1), 0);
        return (a + (b - a) * s) * 2 - 1;
    }
}
