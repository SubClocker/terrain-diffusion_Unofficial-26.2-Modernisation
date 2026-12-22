package com.github.xandergos.terraindiffusionmc.client.foliage;

/** Stable random numbers from a block position: the same block always gets the same blades. */
final class DetailHash {
    private DetailHash() {
    }

    static long seed(int x, int y, int z) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ y * 0x165667B19E3779F9L;
        return mix(h);
    }

    static long mix(long h) {
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /** The n-th number of a seed, 0 (inclusive) to 1 (exclusive). */
    static float unit(long seed, int n) {
        return (mix(seed + n * 0x9E3779B97F4A7C15L) >>> 40) * 0x1p-24f;
    }

    /** The n-th number of a seed, -1 to 1. */
    static float signed(long seed, int n) {
        return unit(seed, n) * 2f - 1f;
    }
}
