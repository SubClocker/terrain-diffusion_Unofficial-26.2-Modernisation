package com.github.xandergos.terraindiffusionmc.client.smooth;

/** Where turf ends and bare soil begins on a steep slope: by the slope, broken up into patches by noise over the place. */
final class GroundPatches {
    private GroundPatches() {
    }

    /** @param up how much the wider ground faces up, 0 to 1 */
    static boolean grown(int x, int y, int z, float up) {
        if (up > 0.75f) {
            return true;
        }
        return up > 0.35f && up + 0.16f * noise(x * 0.31f, y * 0.31f, z * 0.31f) + 0.06f * noise(x * 0.9f + 40, y * 0.9f, z * 0.9f) > 0.56f;
    }

    /** Smooth noise, -1 to 1. */
    private static float noise(float x, float y, float z) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y), zi = (int) Math.floor(z);
        float fx = ease(x - xi), fy = ease(y - yi), fz = ease(z - zi), sum = 0;
        for (int i = 0; i < 8; i++) {
            int a = i & 1, b = i >> 1 & 1, c = i >> 2;
            sum += (a == 0 ? 1 - fx : fx) * (b == 0 ? 1 - fy : fy) * (c == 0 ? 1 - fz : fz) * hash(xi + a, yi + b, zi + c);
        }
        return 2 * sum - 1;
    }

    private static float ease(float t) {
        return t * t * (3 - 2 * t);
    }

    private static float hash(int x, int y, int z) {
        long h = x * 0x9E3779B97F4A7C15L ^ y * 0x165667B19E3779F9L ^ z * 0xC2B2AE3D27D4EB4FL;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return ((h ^ h >>> 31) >>> 40) * 0x1p-24f;
    }
}
