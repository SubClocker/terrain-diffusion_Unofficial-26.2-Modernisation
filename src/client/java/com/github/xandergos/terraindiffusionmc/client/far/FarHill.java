package com.github.xandergos.terraindiffusionmc.client.far;

/**
 * A chequered hill on a plain, for trying out the drawing: every number of the picture can be worked out by hand. The plain
 * lies {@link #PLAIN} blocks over the sea, which begins {@link #SHORE} blocks to the east (6 blocks deep), the hill's middle is at {@link #X}, {@link #Z}; squares of {@link #SQUARE} blocks.
 */
final class FarHill {
    static final double X = 120, Z = 4000, RADIUS = 1500, TOP = 400, PLAIN = 2, SHORE = 6016;
    static final int SQUARE = 256;

    private FarHill() {
    }

    static double height(double x, double z) {
        if (x >= SHORE) return -6;
        double d = Math.hypot(x - X, z - Z) / RADIUS;
        return d >= 1 ? PLAIN : PLAIN + (TOP - PLAIN) * 0.5 * (1 + Math.cos(Math.PI * d));
    }

    /** Two rings around the world's middle, of cells of 16 and 32 blocks. */
    static FarRing[] rings() {
        FarRing outer = ring(32, null);
        return new FarRing[]{ring(16, outer), outer};
    }

    private static FarRing ring(int cell, FarRing outer) {
        int n = FarRing.CORNERS;
        FarRing ring = new FarRing(-FarRing.CELLS / 2, -FarRing.CELLS / 2, cell);
        float[] h = new float[n * n];
        int[] colour = new int[n * n];
        for (int k = 0; k < n * n; k++) {
            double x = ring.x0() + k % n * cell, z = ring.z0() + k / n * cell;
            boolean dark = (Math.floorDiv((long) x, (long) SQUARE) + Math.floorDiv((long) z, (long) SQUARE) & 1) == 0;
            h[k] = (float) height(x, z);
            colour[k] = h[k] > PLAIN ? FarRing.STONE << 24 | (dark ? 0xA02820 : 0xE8E8E0) : FarRing.SOFT << 24 | (dark ? 0x4C7A32 : 0x7FA85A);
        }
        ring.join(h, colour, outer);
        return ring;
    }
}
