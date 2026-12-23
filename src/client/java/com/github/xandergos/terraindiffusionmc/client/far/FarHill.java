package com.github.xandergos.terraindiffusionmc.client.far;

/**
 * A chequered hill on a plain, for trying out the drawing: every number of the picture can be worked out by hand. The plain
 * lies {@link #PLAIN} blocks over the sea, the hill's middle is at {@link #X}, {@link #Z}; squares of {@link #SQUARE} blocks.
 */
final class FarHill {
    static final double X = 120, Z = 4000, RADIUS = 1500, TOP = 400, PLAIN = 2;
    static final int SQUARE = 256;
    private static final float CELL = 32;
    private static final int GRASS = 2, STONE = 6;   // (Photon's material numbers: no matter here which)

    private FarHill() {
    }

    static double height(double x, double z) {
        double d = Math.hypot(x - X, z - Z) / RADIUS;
        return d >= 1 ? PLAIN : PLAIN + (TOP - PLAIN) * 0.5 * (1 + Math.cos(Math.PI * d));
    }

    static FarRing ring() {
        double half = CELL * FarRing.CELLS / 2.0;
        FarRing r = new FarRing(-half, -half, CELL);
        for (int j = 0, k = 0; j < FarRing.CORNERS; j++) {
            for (int i = 0; i < FarRing.CORNERS; i++, k++) {
                double x = r.x0 + i * CELL, z = r.z0 + j * CELL;
                r.height[k] = (float) height(x, z);
                boolean dark = (Math.floorDiv((long) Math.floor(x), (long) SQUARE) + Math.floorDiv((long) Math.floor(z), (long) SQUARE) & 1) == 0;
                r.colour[k] = height(x, z) > PLAIN ? STONE << 24 | (dark ? 0xA02820 : 0xE8E8E0) : GRASS << 24 | (dark ? 0x4C7A32 : 0x7FA85A);
            }
        }
        return r;
    }
}
