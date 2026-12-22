package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * The trees round one tree, as it meets them: how much room its crown has to each side, and which points of the air
 * another crown holds already.
 *
 * <p>Crowns share the light instead of growing through each other: a point belongs to the tree whose trunk is nearer
 * in terms of its own reach (a power diagram of the crowns, as in crown-shape models of closed stands, after Strigul
 * et al. 2008), as far down as the other crown casts shade; over the top of a lower neighbour the air is free. The
 * answer depends on the two trees only, so both agree on the border whichever chunk asks.
 */
public final class Neighbours {
    /** Pairs of trees farther apart than this (blocks, either axis) ignore each other. */
    public static final int REACH = 8;

    private int n;
    private float[] x = new float[32], z = new float[32], h = new float[32], r = new float[32], base = new float[32], gy = new float[32];
    private float ownR, ownH;

    /** Starts a new tree of this height and open-grown crown radius. */
    public void begin(float height, float radius) {
        n = 0;
        ownH = height;
        ownR = radius;
    }

    /** Adds a neighbour at (dx, dz), its foot dy higher, with its height, open-grown crown radius and crown base. */
    public void add(float dx, float dz, float dy, float height, float radius, float crownBase) {
        if (Math.abs(dx) > REACH || Math.abs(dz) > REACH || (dx == 0 && dz == 0)) return;
        if (n == x.length) {
            int m = n * 2;
            x = java.util.Arrays.copyOf(x, m);
            z = java.util.Arrays.copyOf(z, m);
            h = java.util.Arrays.copyOf(h, m);
            r = java.util.Arrays.copyOf(r, m);
            base = java.util.Arrays.copyOf(base, m);
            gy = java.util.Arrays.copyOf(gy, m);
        }
        x[n] = dx;
        z[n] = dz;
        gy[n] = dy;
        h[n] = height;
        r[n] = Math.max(0.8f, radius);
        base[n++] = crownBase;
    }

    public int count() {
        return n;
    }

    /** Closeness of the neighbours in each sector: 0 open sky, 1 crowded. */
    public void room(float[] out) {
        java.util.Arrays.fill(out, 0f);
        for (int i = 0; i < n; i++) {
            float d = (float) Math.sqrt(x[i] * x[i] + z[i] * z[i]);
            float tall = Math.min(1f, Math.max(0f, (h[i] + gy[i]) / ownH * 1.4f - 0.4f));
            float c = Math.min(1f, Math.max(0f, 1f - (d / (ownR + r[i]) - 0.4f) / 0.6f)) * tall;
            if (c <= 0f) continue;
            for (int s = 0; s < out.length; s++) {
                // sector s points along s * 45 degrees
                float cos = (COS[s] * x[i] + SIN[s] * z[i]) / d;
                float w = cos <= 0.2f ? 0f : Math.min(1f, (cos - 0.2f) / 0.6f);
                out[s] = Math.max(out[s], c * w);
            }
        }
    }

    private static final float R2 = 0.70710677f;
    private static final float[] COS = {1, R2, 0, -R2, -1, -R2, 0, R2}, SIN = {0, R2, 1, R2, 0, -R2, -1, -R2};

    /** Light at a point relative to the tree's foot: 1 free, less where a neighbour's crown holds the air. */
    public float light(float px, float py, float pz) {
        float own = (px * px + pz * pz) / (ownR * ownR);
        float l = 1f;
        for (int i = 0; i < n; i++) {
            float dx = px - x[i], dz = pz - z[i];
            float o = (dx * dx + dz * dz) / (r[i] * r[i]);
            if (o > 1.1f || o >= own) continue;
            float top = gy[i] + base[i] + (h[i] - base[i]) * (float) Math.sqrt(Math.max(0f, 1f - 0.85f * o));
            if (py < top) l = Math.min(l, 0.15f);
            // light falls slanting: next to a taller crown it is dim, not dark
        }
        return l;
    }
}
