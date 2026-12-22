package com.github.xandergos.terraindiffusionmc.client.smooth;

/** Where turf ends and bare soil begins on a steep slope: by the slope, broken up into patches by noise over the place. */
final class GroundPatches {
    /** Below this, by how much the wider ground faces up, no turf grows at all. */
    static final float STEEP = 0.22f;
    /** Below this soil is a coat on the rock, if there is rock close behind it. */
    static final float WALL = 0.42f;

    private GroundPatches() {
    }

    /** @param up how much the wider ground faces up, 0 to 1 */
    static boolean grown(int x, int y, int z, float up) {
        // turf holds on slopes up to about 60 degrees
        if (up > 0.66f) {
            return true;
        }
        return up > STEEP && up + 0.16f * noise(x * 0.31, y * 0.31, z * 0.31) + 0.06f * noise(x * 0.9 + 40, y * 0.9, z * 0.9) > 0.44f;
    }

    /** Smooth noise, -1 to 1. In double, for places far from the origin. */
    private static float noise(double x, double y, double z) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y), zi = (int) Math.floor(z);
        float fx = ease((float) (x - xi)), fy = ease((float) (y - yi)), fz = ease((float) (z - zi)), sum = 0;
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
