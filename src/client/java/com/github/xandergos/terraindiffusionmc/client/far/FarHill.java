package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.far.FarWorld;

/**
 * A chequered hill on a plain, for trying out the drawing: every number of the picture can be worked out by hand. The plain
 * lies {@link #PLAIN} blocks over the sea, which begins {@link #SHORE} blocks to the east (6 blocks deep), the hill's middle is at {@link #X}, {@link #Z}; squares of {@link #SQUARE} blocks.
 * To its right, seen from the world's middle, a low mound with a round lake {@link #LAKE} blocks across in it, {@link #LEVEL} blocks over the sea.
 */
final class FarHill {
    static final double X = 120, Z = 4000, RADIUS = 1500, TOP = 400, PLAIN = 2, SHORE = 6016;
    static final double LAKE_X = -1080, LAKE_Z = 2600, LAKE = 800, RIM = 60, LEVEL = 40;
    static final int SQUARE = 256;

    private FarHill() {
    }

    static double height(double x, double z) {
        if (x >= SHORE) return -6;
        double d = Math.hypot(x - X, z - Z) / RADIUS, l = Math.hypot(x - LAKE_X, z - LAKE_Z) - LAKE / 2;
        double hill = d >= 1 ? PLAIN : PLAIN + (TOP - PLAIN) * 0.5 * (1 + Math.cos(Math.PI * d));
        // (the lake's shore is as steep inside as outside: 45 degrees up to the rim, then a long slope down)
        return l < 0 ? LEVEL + Math.max(-10, l) : Math.max(hill, l < RIM - LEVEL ? LEVEL + l : RIM - (l - RIM + LEVEL) / 8);
    }

    /** The water's surface: the lake's as far as its rim, else the sea's. */
    static double water(double x, double z) {
        return Math.hypot(x - LAKE_X, z - LAKE_Z) - LAKE / 2 < RIM - LEVEL ? LEVEL : FarWorld.SEA;
    }

    /** Two rings around the world's middle, of cells of 16 and 32 blocks. */
    static FarRing[] rings() {
        FarRing outer = ring(32, null);
        return new FarRing[]{ring(16, outer), outer};
    }

    private static FarRing ring(int cell, FarRing outer) {
        int n = FarRing.CORNERS;
        FarRing ring = new FarRing(-FarRing.CELLS / 2, -FarRing.CELLS / 2, cell);
        float[] h = new float[n * n], w = new float[n * n];
        int[] colour = new int[n * n];
        for (int k = 0; k < n * n; k++) {
            double x = ring.x0() + k % n * cell, z = ring.z0() + k / n * cell;
            boolean dark = (Math.floorDiv((long) x, (long) SQUARE) + Math.floorDiv((long) z, (long) SQUARE) & 1) == 0;
            h[k] = (float) height(x, z);
            w[k] = (float) water(x, z);
            colour[k] = h[k] > PLAIN ? FarRing.STONE << 24 | (dark ? 0xA02820 : 0xE8E8E0) : FarRing.SOFT << 24 | (dark ? 0x4C7A32 : 0x7FA85A);
        }
        ring.join(h, w, colour, outer);
        return ring;
    }
}
