package com.github.xandergos.terraindiffusionmc.client.smooth;

/** Lets the pieces that a face was cut into reach over each other: where they only touch, single pixels stay open. */
final class Overlap {
    /** How far, in blocks. */
    static final float OVER = 0.002f;

    private Overlap() {
    }

    /** Moves the four corners of a piece outward, each along the two edges that meet there, so that they stay on the slope of the piece. */
    static void widen(float[] x, float[] y, float[] z) {
        float ax = x[0], ay = y[0], az = z[0], lx = x[3], ly = y[3], lz = z[3];
        for (int i = 0; i < 4; i++) {
            float hx = x[i], hy = y[i], hz = z[i], nx = i == 3 ? ax : x[i + 1], ny = i == 3 ? ay : y[i + 1], nz = i == 3 ? az : z[i + 1];
            float a = part(hx - lx, hy - ly, hz - lz), b = part(hx - nx, hy - ny, hz - nz);
            x[i] = hx + (hx - lx) * a + (hx - nx) * b;
            y[i] = hy + (hy - ly) * a + (hy - ny) * b;
            z[i] = hz + (hz - lz) * a + (hz - nz) * b;
            lx = hx;
            ly = hy;
            lz = hz;
        }
    }

    /** What part of an edge the overlap is; none for an edge without length. */
    private static float part(float x, float y, float z) {
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return l < 1e-4f ? 0 : OVER / l;
    }
}
