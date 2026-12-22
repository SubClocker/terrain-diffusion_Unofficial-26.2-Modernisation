package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * The shape of a crown of big leaves ({@link CrownKind}), all drawn from the one cell it grows from: every feather leaf
 * an arching midrib with two rows of leaflets, every fan a folded round blade on its stalk, every sword a strip.
 * Not thread safe; use one per thread.
 */
public final class CrownMesh {
    /** Pictures ({@code CrownPaint}). */
    public static final int FEATHER = 0, FAN = 1, SWORD = 2, FERN = 3, BUNCH = 4, NUT = 5, STALK = 6;

    /** Receives quads, both sides of thin leaves one after the other. */
    public interface Sink {
        void quad(float[] xyz, float[] uv, float nx, float ny, float nz, int picture, int colour);
    }

    private static final int DEAD = 0xB59467, WITHERED = 0xA98B5E;
    private final float[] q = new float[12], t = new float[8], b = new float[12], bt = new float[8];
    private Sink out;
    private long seed;
    private float hx, hy, hz;

    private float rnd(int a, int c) {
        return (TreeGrowth.mix(seed ^ TreeGrowth.mix(a * 0x9E3779B97F4A7C15L + c * 0xC2B2AE3D27D4EB4FL)) >>> 40) / (float) (1L << 24);
    }

    /**
     * Draws a crown whose heart is at (x, y, z) relative to the cell; {@code size} 0..3 ({@link CrownKind#SIZES});
     * {@code radius} of the stem it sits on (blocks, 0 for none).
     */
    public void emit(CrownKind k, int size, long seed, float x, float y, float z, float radius, Sink sink) {
        out = sink;
        this.seed = seed;
        float s = CrownKind.SIZES[size];
        hx = x;
        hy = y;
        hz = z;
        if (k.shaft > 0) {
            float len = k.shaft * s, r = Math.max(0.09f, radius * 0.95f);
            tube(hx, hy, hz, hx, hy + len, hz, r * 1.12f, r * 0.55f, shade(k.colour, 0.92f), 8);
            hy += len;
        }
        int n = Math.max(4, Math.round(k.leaves * (0.55f + 0.45f * s)));
        double turn = 2 * Math.PI * rnd(1, 0);
        for (int i = 0; i < n; i++) {
            float age = (i + 0.5f) / n;
            double a = turn + i * 2.399963 + 0.25 * (rnd(i, 2) - 0.5);
            // the elevation falls faster towards the old leaves: more of them stand out than up
            float el = k.young + (k.old - k.young) * (float) Math.pow(age, 0.85) + 10 * (rnd(i, 3) - 0.5f);
            float len = k.length * s * (0.55f + 0.45f * Math.min(1f, age * 3.2f + 0.1f)) * (0.92f + 0.16f * rnd(i, 4));
            float bright = 1.1f - 0.26f * age + 0.08f * (rnd(i, 5) - 0.5f);
            int colour = shade(k.colour, bright);
            leaf(k, i, a, el, len, s, k.bend * (0.45f + 0.7f * age), colour, false);
        }
        if (size >= 2 && radius > 0) {
            for (int i = 0; i < k.dead; i++) {
                double a = turn + i * 2.399963 + 1.1;
                boolean sleeve = k.leaf == CrownKind.Leaf.SWORD;
                float len = k.length * s * (sleeve ? 0.8f : 0.75f + 0.2f * rnd(i, 12));
                hy = y - (sleeve ? 0.7f * i / Math.max(1, k.dead) : 0.08f);
                leaf(k, 100 + i, a, sleeve ? -58 - 18 * rnd(i, 11) : -52 - 22 * rnd(i, 11), len, s * 0.85f, 24, shade(DEAD, 0.8f + 0.3f * rnd(i, 13)), true);
            }
            for (int i = 0; i < k.skirt * 9; i++) {
                double a = turn + i * 2.399963 + 0.5;
                hy = y - 0.1f - k.skirt * s * (i + rnd(i, 14)) / (k.skirt * 9);
                leaf(k, 200 + i, a, -62 - 14 * rnd(i, 11), k.length * 0.42f, s * 0.8f, 14, shade(WITHERED, 0.72f + 0.35f * rnd(i, 13)), true);
            }
            hy = y + (k.shaft > 0 ? 0.05f : 0);
            if (size == 3) fruit(k, turn, radius);
        }
        out = null;
    }

    private void leaf(CrownKind k, int i, double a, float elevation, float len, float s, float bend, int colour, boolean dead) {
        switch (k.leaf) {
            case FEATHER, FERN -> feather(k, i, (float) Math.cos(a), (float) Math.sin(a), elevation, len, k.half * (0.4f + 0.6f * s), bend, colour, dead);
            case FAN -> fan(k, i, (float) Math.cos(a), (float) Math.sin(a), elevation, len, k.half * s * (0.9f + 0.2f * rnd(i, 6)), bend, colour, dead);
            case SWORD -> sword((float) Math.cos(a), (float) Math.sin(a), elevation, len, Math.max(0.03f, k.half * (0.5f + 0.5f * s)), bend, colour);
        }
    }

    /** An arching midrib with a row of leaflets to each side. */
    private void feather(CrownKind k, int i, float cx, float cz, float el, float len, float half, float bend, int colour, boolean dead) {
        int n = len > 3f ? 5 : len > 1.6f ? 4 : 3;
        float x = hx, y = hy, z = hz;
        // the leaf is rolled a little to one side, as old palm leaves are
        float roll = (rnd(i, 7) - 0.5f) * (dead ? 80 : 44);
        float w0 = 0;
        float[] l = new float[3], r = new float[3], l0 = new float[3], r0 = new float[3];
        for (int s = 0; s <= n; s++) {
            float f = s / (float) n;
            float e = (float) Math.toRadians(Math.max(-88, el - bend * (float) Math.pow(f, 1.25)));
            float dh = (float) Math.cos(e), dv = (float) Math.sin(e);
            // across the leaf, and the leaf's own up
            float sx = -cz, sz = cx;
            float ux = -dv * cx, uy = dh, uz = -dv * cz;
            float w = half * width(k.leaf, f);
            double fr = Math.toRadians(k.fold - (dead ? 30 : 0) - 12 * f), rr = Math.toRadians(roll * f);
            edge(l, x, y, z, sx, sz, ux, uy, uz, w, fr + rr, 1);
            edge(r, x, y, z, sx, sz, ux, uy, uz, w, fr - rr, -1);
            if (s > 0) {
                float px = x - cx * lastH, py = y - lastV, pz = z - cz * lastH;
                strip(px, py, pz, x, y, z, l, l0, colour, k.leaf == CrownKind.Leaf.FERN ? FERN : FEATHER, 0.85f);
                strip(px, py, pz, x, y, z, r, r0, colour, k.leaf == CrownKind.Leaf.FERN ? FERN : FEATHER, 0.85f);
            }
            System.arraycopy(l, 0, l0, 0, 3);
            System.arraycopy(r, 0, r0, 0, 3);
            if (s < n) {
                float step = len / n;
                float e2 = (float) Math.toRadians(Math.max(-88, el - bend * (float) Math.pow((s + 0.5f) / n, 1.25)));
                lastH = (float) Math.cos(e2) * step;
                lastV = (float) Math.sin(e2) * step;
                x += cx * lastH;
                y += lastV;
                z += cz * lastH;
            }
        }
    }

    private float lastH, lastV;

    private static float width(CrownKind.Leaf leaf, float f) {
        if (leaf == CrownKind.Leaf.FERN) return f < 0.35f ? 0.45f + 0.55f * f / 0.35f : 1f - 0.9f * (f - 0.35f) / 0.65f;
        return f < 0.12f ? 0.16f : f < 0.4f ? 0.16f + 0.84f * (f - 0.12f) / 0.28f : f < 0.7f ? 1f : 1f - 0.72f * (f - 0.7f) / 0.3f;
    }

    private static void edge(float[] o, float x, float y, float z, float sx, float sz, float ux, float uy, float uz, float w, double fold, int side) {
        float c = (float) Math.cos(fold) * w * side, u = (float) Math.sin(fold) * w;
        o[0] = x + sx * c + ux * u;
        o[1] = y + uy * u;
        o[2] = z + sz * c + uz * u;
    }

    /** A piece of blade between the midrib (p, c) and the edge (e0 at p, e1 at c), both faces. */
    private void strip(float px, float py, float pz, float x, float y, float z, float[] e1, float[] e0, int colour, int picture, float up) {
        put(0, px, py, pz, 0, 16);
        put(1, x, y, z, 16, 16);
        put(2, e1[0], e1[1], e1[2], 16, 0);
        put(3, e0[0], e0[1], e0[2], 0, 0);
        both(colour, picture, up);
    }

    /** A stalk and a round pleated blade folded along its midrib. */
    private void fan(CrownKind k, int i, float cx, float cz, float el, float stalk, float r, float bend, int colour, boolean dead) {
        float e = (float) Math.toRadians(el), h = (float) Math.cos(e), v = (float) Math.sin(e);
        float ex = hx + cx * h * stalk, ey = hy + v * stalk, ez = hz + cz * h * stalk;
        float sx = -cz, sz = cx, w = 0.035f;
        // the stalk
        put(0, hx - sx * w, hy, hz - sz * w, 0, 16);
        put(1, hx + sx * w, hy, hz + sz * w, 4, 16);
        put(2, ex + sx * w, ey, ez + sz * w, 4, 0);
        put(3, ex - sx * w, ey, ez - sz * w, 0, 0);
        both(colour, STALK, 0.8f);
        // the blade goes on bending down over the stalk's end
        float e2 = (float) Math.toRadians(Math.max(-89, el - bend - (dead ? 6 : 12))), dh = (float) Math.cos(e2), dv = (float) Math.sin(e2);
        float ux = -dv * cx, uy = dh, uz = -dv * cz;
        double fold = Math.toRadians(dead ? k.fold + 14 : k.fold);
        float c = (float) Math.cos(fold), u = (float) Math.sin(fold);
        for (int side = -1; side <= 1; side += 2) {
            float ox = sx * c * side + ux * u, oy = uy * u, oz = sz * c * side + uz * u;
            // half of the picture: from its middle line to its edge; the stalk joins a quarter up from the foot
            float bx = ex - cx * dh * r * 0.5f, by = ey - dv * r * 0.5f, bz = ez - cz * dh * r * 0.5f;
            float tx = bx + cx * dh * 2 * r, ty = by + dv * 2 * r, tz = bz + cz * dh * 2 * r;
            put(0, bx, by, bz, 8, 16);
            put(1, bx + ox * r, by + oy * r, bz + oz * r, 8 + 8 * side, 16);
            put(2, tx + ox * r, ty + oy * r, tz + oz * r, 8 + 8 * side, 0);
            put(3, tx, ty, tz, 8, 0);
            both(colour, FAN, 0.7f);
        }
    }

    /** A stiff or arching strip. */
    private void sword(float cx, float cz, float el, float len, float half, float bend, int colour) {
        int n = bend > 30 ? 3 : bend > 14 ? 2 : 1;
        float x = hx, y = hy, z = hz, sx = -cz, sz = cx;
        for (int s = 0; s < n; s++) {
            float e = (float) Math.toRadians(Math.max(-88, el - bend * (s + 0.5f) / n)), dh = (float) Math.cos(e) * len / n, dv = (float) Math.sin(e) * len / n;
            float nx = x + cx * dh, ny = y + dv, nz = z + cz * dh;
            float v0 = 16 - 16f * s / n, v1 = 16 - 16f * (s + 1) / n;
            put(0, x - sx * half, y, z - sz * half, 0, v0);
            put(1, x + sx * half, y, z + sz * half, 16, v0);
            put(2, nx + sx * half, ny, nz + sz * half, 16, v1);
            put(3, nx - sx * half, ny, nz - sz * half, 0, v1);
            both(colour, SWORD, 0.7f);
            x = nx;
            y = ny;
            z = nz;
        }
    }

    // ------------------------------------------------------------------ fruit

    private void fruit(CrownKind k, double turn, float radius) {
        float r = Math.max(0.12f, radius);
        switch (k.fruit) {
            case NUTS -> {
                int bunches = 2 + (int) (rnd(1, 30) * 2.5f);
                for (int b = 0; b < bunches; b++) {
                    double a = turn + 0.8 + b * 2.4;
                    int nuts = 3 + (int) (rnd(b, 31) * 4);
                    int c = rnd(b, 32) < 0.45f ? 0x8FA83A : rnd(b, 33) < 0.5f ? 0xC79A3A : 0x8A6238;
                    for (int i = 0; i < nuts; i++) {
                        double an = a + 0.55 * (rnd(b * 9 + i, 34) - 0.5) * 2;
                        float d = r + 0.12f + 0.16f * rnd(b * 9 + i, 35), s = 0.12f + 0.03f * rnd(b * 9 + i, 36);
                        nut(hx + (float) Math.cos(an) * d, hy - 0.12f - 0.4f * rnd(b * 9 + i, 37), hz + (float) Math.sin(an) * d, s, s * 1.25f, c);
                    }
                }
            }
            case DATES -> bunches(turn, 5, 0.85f, 0.34f, 0.95f, 0xD9862E);
            case BERRIES -> bunches(turn, 2, 0.25f, 0.24f, 0.6f, 0x4A2F4F);
            case OIL -> {
                for (int b = 0; b < 4; b++) {
                    double a = turn + b * 1.9;
                    nut(hx + (float) Math.cos(a) * (r + 0.14f), hy - 0.04f, hz + (float) Math.sin(a) * (r + 0.14f), 0.17f, 0.2f, b % 2 == 0 ? 0xA8401E : 0x54201A);
                }
            }
            case BALL -> {
                if (rnd(2, 40) < 0.6f) {
                    double a = turn + 2;
                    float d = r + 0.22f;
                    nut(hx + (float) Math.cos(a) * d, hy + (k == CrownKind.NIPA ? 0.75f : -0.18f), hz + (float) Math.sin(a) * d, 0.16f, 0.17f,
                            k == CrownKind.SCREW_PINE ? 0xD48A3A : 0x7B4A2A);
                }
            }
            case SPIKE -> {
                if (rnd(3, 40) < 0.3f) tube(hx, hy, hz, hx, hy + 2.4f, hz, 0.05f, 0.045f, 0xCDBB8E, 4);
            }
            default -> {
            }
        }
    }

    /** Strings of small fruit on stalks that arch out of the crown and hang. */
    private void bunches(double turn, int n, float reach, float half, float len, int colour) {
        for (int i = 0; i < n; i++) {
            double a = turn + i * 2.399963 + 0.4;
            float cx = (float) Math.cos(a), cz = (float) Math.sin(a), d = 0.3f + reach * (0.35f + 0.4f * rnd(i, 41));
            float x = hx + cx * d, y = hy - 0.02f, z = hz + cz * d;
            float w = 0.03f;
            put(0, hx + cz * w, hy, hz - cx * w, 0, 16);
            put(1, hx - cz * w, hy, hz + cx * w, 4, 16);
            put(2, x - cz * w, y, z + cx * w, 4, 0);
            put(3, x + cz * w, y, z - cx * w, 0, 0);
            both(0xD8B25A, STALK, 0.8f);
            for (int c = 0; c < 2; c++) {
                float dx = c == 0 ? cx : -cz, dz = c == 0 ? cz : cx;
                put(0, x - dx * half, y - len, z - dz * half, 0, 16);
                put(1, x + dx * half, y - len, z + dz * half, 16, 16);
                put(2, x + dx * half, y + 0.05f, z + dz * half, 16, 0);
                put(3, x - dx * half, y + 0.05f, z - dz * half, 0, 0);
                both(shade(colour, 0.85f + 0.3f * rnd(i, 42)), BUNCH, 0.3f);
            }
        }
    }

    /** A nut: a stout six-sided body, narrower at both ends. */
    private void nut(float x, float y, float z, float r, float h, int colour) {
        tube(x, y - h, z, x, y, z, r * 0.55f, r, colour, 6);
        tube(x, y, z, x, y + h, z, r, r * 0.35f, colour, 6);
    }

    /** A closed upright tube of n sides between two heights. */
    private void tube(float x, float y, float z, float x1, float y1, float z1, float r, float r1, int colour, int n) {
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n, a2 = 2 * Math.PI * (i + 1) / n;
            float c = (float) Math.cos(a), s = (float) Math.sin(a), c2 = (float) Math.cos(a2), s2 = (float) Math.sin(a2);
            float u0 = 16f * i / n, u1 = 16f * (i + 1) / n;
            put(0, x + c2 * r, y, z + s2 * r, u1, 16);
            put(1, x + c * r, y, z + s * r, u0, 16);
            put(2, x1 + c * r1, y1, z1 + s * r1, u0, 0);
            put(3, x1 + c2 * r1, y1, z1 + s2 * r1, u1, 0);
            float slope = (r - r1) / Math.max(0.01f, y1 - y), l = (float) Math.sqrt(1 + slope * slope);
            out.quad(q, t, (float) Math.cos((a + a2) / 2) / l, slope / l, (float) Math.sin((a + a2) / 2) / l, NUT, colour);
        }
    }

    // ------------------------------------------------------------------ quads

    private void put(int k, float x, float y, float z, float u, float v) {
        q[k * 3] = x;
        q[k * 3 + 1] = y;
        q[k * 3 + 2] = z;
        t[k * 2] = u;
        t[k * 2 + 1] = v;
    }

    /** Sends the quad and its back; light falls on it as on a leaf: more by the sky over it than by its own tilt. */
    private void both(int colour, int picture, float up) {
        float ax = q[6] - q[0], ay = q[7] - q[1], az = q[8] - q[2], bx = q[9] - q[3], by = q[10] - q[4], bz = q[11] - q[5];
        float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-9f) return;
        nx /= l;
        ny /= l;
        nz /= l;
        for (int k = 0; k < 4; k++) {
            int j = 3 - k;
            b[k * 3] = q[j * 3];
            b[k * 3 + 1] = q[j * 3 + 1];
            b[k * 3 + 2] = q[j * 3 + 2];
            bt[k * 2] = t[j * 2];
            bt[k * 2 + 1] = t[j * 2 + 1];
        }
        send(q, t, nx, ny, nz, picture, colour, up);
        send(b, bt, -nx, -ny, -nz, picture, colour, up);
    }

    private void send(float[] p, float[] uv, float nx, float ny, float nz, int picture, int colour, float up) {
        float y = ny + up, l = (float) Math.sqrt(nx * nx + y * y + nz * nz);
        if (l < 0.2f) out.quad(p, uv, 0, 1, 0, picture, colour);
        else out.quad(p, uv, nx / l, y / l, nz / l, picture, colour);
    }

    static int shade(int c, float f) {
        int r = Math.min(255, Math.round((c >> 16 & 255) * f)), g = Math.min(255, Math.round((c >> 8 & 255) * f)), b = Math.min(255, Math.round((c & 255) * f));
        return r << 16 | g << 8 | b;
    }
}
