package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * The shape of a crown of big leaves ({@link CrownKind}), all drawn from the one cell it grows from: every feather leaf
 * an arching midrib with two rows of leaflets, every fan a folded round blade on its stalk, every sword a strip.
 * Not thread safe; use one per thread.
 */
public final class CrownMesh {
    /** Pictures ({@code CrownPaint}). */
    public static final int FEATHER = 0, FAN = 1, SWORD = 2, FERN = 3, BUNCH = 4, NUT = 5, STALK = 6, SPRIG = 7, NEEDLES = 8, BLOOM = 9, PAD = 10, PICTURES = 11;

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
        if (k.shrub()) {
            switch (k.leaf) {
                case WANDS -> wands(k, s);
                case PADS -> pads(k, s);
                case JOINTS -> joints(k, s);
                default -> bush(k, s, radius > 0);
            }
            out = null;
            return;
        }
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
            default -> sword((float) Math.cos(a), (float) Math.sin(a), elevation, len, Math.max(0.03f, k.half * (0.5f + 0.5f * s)), bend, colour);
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

    // ------------------------------------------------------------------ low shrubs

    /**
     * Sprays of twigs over the whole outline, each on a stem from the stock: the outer ones at the outline, every third
     * deeper inside, all pointing outwards and up.
     */
    private void bush(CrownKind k, float s, boolean tuft) {
        int n = Math.max(8, Math.round(k.leaves * (0.4f + 0.6f * s)));
        float height = k.length * s * (0.88f + 0.24f * rnd(1, 50)), radius = k.half * (0.35f + 0.65f * s) * (0.88f + 0.24f * rnd(2, 50));
        // no two bushes alike: one side reaches further, the top is uneven, the whole leans a little
        double lob = 2 * Math.PI * rnd(3, 50), turn = 2 * Math.PI * rnd(4, 50), to = 2 * Math.PI * rnd(5, 50);
        float two = 0.06f + 0.2f * rnd(6, 50), three = 0.04f + 0.14f * rnd(7, 50), lean = 0.3f * rnd(8, 50) * radius;
        float foot = tuft ? -0.25f * height : 0;
        for (int i = 0; i < n; i++) {
            float f = (i + 0.5f) / n;
            double a = turn + i * 2.399963;
            float cx = (float) Math.cos(a), cz = (float) Math.sin(a);
            boolean deep = i % 3 == 2;
            float lobe = 1f + two * (float) Math.cos(2 * a - lob) + three * (float) Math.cos(3 * a + lob);
            // height of the spray's middle; the outline is widest at the share given and closes to a dome above
            float v = 0.1f + 0.78f * (float) Math.pow(f, 0.8);
            float r = v < k.widest ? 0.5f + 0.5f * (float) Math.sin(0.5 * Math.PI * v / k.widest) : (float) Math.sqrt(Math.max(0.02f, 1 - Math.pow((v - k.widest) / (1.08f - k.widest), 2)));
            r *= radius * lobe;
            float rim = r + 0.1f;
            r *= deep ? 0.45f : 0.72f + 0.16f * rnd(i, 51);
            float y = foot + height * v * (0.92f + 0.16f * rnd(i, 52));
            // direction of growth: out below, up at the top
            float up = Math.min(0.98f, k.upright + (1 - k.upright) * (float) Math.pow(f, 1.6)), o = (float) Math.sqrt(1 - up * up);
            float gx = cx * o + 0.35f * (rnd(i, 53) - 0.5f), gy = up, gz = cz * o + 0.35f * (rnd(i, 54) - 0.5f);
            // (a cushion of lichen has no twigs with leaves: many small tufts, a hand's width at most)
            float len = (0.36f + 0.22f * Math.min(1.5f, height)) * (0.55f + 0.45f * s) * (0.85f + 0.3f * rnd(i, 55)) * (k == CrownKind.REINDEER_LICHEN ? 0.45f : 1), half = len * (k.fine ? 0.4f : 0.47f);
            float px = hx + cx * r, py = hy + y, pz = hz + cz * r;
            float bx = px - gx * len * 0.5f, by = Math.max(hy + foot, py - gy * len * 0.5f), bz = pz - gz * len * 0.5f;
            float tx = px + gx * len * 0.5f, ty = Math.max(hy + foot + 0.08f, py + gy * len * 0.5f), tz = pz + gz * len * 0.5f;
            // across the spray: level, turned a little out of the tangent so that some faces show from every side
            double w = a + Math.PI / 2 + 1.5 * (rnd(i, 56) - 0.5);
            float sx = (float) Math.cos(w) * half, sz = (float) Math.sin(w) * half, sy = half * 0.5f * (rnd(i, 57) - 0.5f);
            // no spray stands out of the outline: a long one sits further in
            float far = Math.max(Math.max(far(bx - sx, bz - sz), far(bx + sx, bz + sz)), Math.max(far(tx - sx, tz - sz), far(tx + sx, tz + sz))) - rim;
            float mx = (float) Math.cos(to) * lean * v, mz = (float) Math.sin(to) * lean * v;
            if (far > 0) {
                mx -= cx * far;
                mz -= cz * far;
            }
            bx += mx;
            tx += mx;
            bz += mz;
            tz += mz;
            float inside = (deep ? 0.72f : 0.88f + 0.2f * v) * (0.93f + 0.14f * rnd(i, 58));
            put(0, bx - sx, by - sy, bz - sz, 0, 16);
            put(1, bx + sx, by + sy, bz + sz, 16, 16);
            put(2, tx + sx, ty + sy, tz + sz, 16, 0);
            put(3, tx - sx, ty - sy, tz - sz, 0, 0);
            both(shade(k.colour, inside), k.fine ? NEEDLES : SPRIG, 1.1f);
            if (!deep && s > 0.7f && rnd(i, 59) < k.blooms * (0.5f + v)) {
                float e = 0.02f + 0.04f * len, ex = gz * e, ez = -gx * e;
                for (int j = 0; j < 4; j++) {
                    q[j * 3] += gx * 0.07f + ex;
                    q[j * 3 + 1] += 0.05f;
                    q[j * 3 + 2] += gz * 0.07f + ez;
                }
                both(shade(k.bloom, 0.92f + 0.16f * rnd(i, 60)), BLOOM, 1.1f);
            }
            if (i % (height < 0.8f ? 5 : 2) == 0) twig(hx + cx * 0.06f, hy + foot, hz + cz * 0.06f, bx + gx * len * 0.3f, by + gy * len * 0.3f, bz + gz * len * 0.3f, 0.028f * (0.5f + 0.5f * s) + 0.008f * height, shade(k.twig, 0.75f + 0.2f * v));
        }
    }

    /** Distance of a point from the axis of the crown, seen from above. */
    private float far(float x, float z) {
        return (float) Math.sqrt((x - hx) * (x - hx) + (z - hz) * (z - hz));
    }

    /** A bent stem between two points, two crossed strips. */
    private void twig(float x, float y, float z, float x1, float y1, float z1, float w, int colour) {
        float mx = x * 0.52f + x1 * 0.48f, my = y * 0.42f + y1 * 0.58f, mz = z * 0.52f + z1 * 0.48f;
        for (int c = 0; c < 2; c++) {
            float ax = c == 0 ? w : 0, az = c == 0 ? 0 : w;
            put(0, x - ax, y, z - az, 0, 16);
            put(1, x + ax, y, z + az, 4, 16);
            put(2, mx + ax * 0.8f, my, mz + az * 0.8f, 4, 8);
            put(3, mx - ax * 0.8f, my, mz - az * 0.8f, 0, 8);
            both(colour, STALK, 0.6f);
            put(0, mx - ax * 0.8f, my, mz - az * 0.8f, 0, 8);
            put(1, mx + ax * 0.8f, my, mz + az * 0.8f, 4, 8);
            put(2, x1 + ax * 0.45f, y1, z1 + az * 0.45f, 4, 0);
            put(3, x1 - ax * 0.45f, y1, z1 - az * 0.45f, 0, 0);
            both(colour, STALK, 0.6f);
        }
    }

    /** Long thorny wands that lean out of one point, clothed with small leaves, flowers at their tips. */
    private void wands(CrownKind k, float s) {
        int n = Math.max(4, Math.round(k.leaves * (0.5f + 0.5f * s)));
        double turn = 2 * Math.PI * rnd(4, 50);
        for (int i = 0; i < n; i++) {
            double a = turn + i * 2.399963;
            float cx = (float) Math.cos(a), cz = (float) Math.sin(a), out1 = k.half * s * (0.25f + 0.75f * (float) Math.sqrt((i + 0.5f) / n));
            float len = k.length * s * (0.72f + 0.3f * rnd(i, 51)), y1 = len * (0.98f - 0.1f * out1);
            float x1 = hx + cx * out1, z1 = hz + cz * out1;
            twig(hx + cx * 0.05f, hy, hz + cz * 0.05f, x1, hy + y1, z1, 0.05f, shade(k.twig, 0.85f + 0.25f * rnd(i, 52)));
            // small leaves close to the wand
            for (int j = 0; j < 4; j++) {
                float f0 = 0.22f + 0.19f * j, f1 = f0 + 0.2f;
                double w = a + j * 1.3;
                float sx = (float) Math.cos(w) * 0.09f, sz = (float) Math.sin(w) * 0.09f;
                float[] p0 = along(x1, y1, z1, f0), p1 = along(x1, y1, z1, f1);
                put(0, p0[0] - sx, p0[1], p0[2] - sz, 4, 16);
                put(1, p0[0] + sx, p0[1], p0[2] + sz, 12, 16);
                put(2, p1[0] + sx, p1[1], p1[2] + sz, 12, 0);
                put(3, p1[0] - sx, p1[1], p1[2] - sz, 4, 0);
                both(shade(k.colour, 0.85f + 0.2f * rnd(i * 7 + j, 53)), NEEDLES, 0.8f);
            }
            if (s > 0.7f && rnd(i, 59) < k.blooms) {
                for (int c = 0; c < 2; c++) {
                    float sx = c == 0 ? 0.11f : 0, sz = c == 0 ? 0 : 0.11f;
                    put(0, x1 - sx, hy + y1 - 0.08f, z1 - sz, 3, 14);
                    put(1, x1 + sx, hy + y1 - 0.08f, z1 + sz, 13, 14);
                    put(2, x1 + sx + cx * 0.06f, hy + y1 + 0.34f, z1 + sz + cz * 0.06f, 13, 0);
                    put(3, x1 - sx + cx * 0.06f, hy + y1 + 0.34f, z1 - sz + cz * 0.06f, 3, 0);
                    both(k.bloom, BLOOM, 0.8f);
                }
            }
        }
    }

    /** A point of a stem bent as {@link #twig} bends it. */
    private float[] along(float x1, float y1, float z1, float f) {
        float mx = hx * 0.52f + x1 * 0.48f, my = hy + y1 * 0.58f, mz = hz * 0.52f + z1 * 0.48f;
        if (f < 0.58f) {
            float g = f / 0.58f;
            return new float[]{hx + (mx - hx) * g, hy + (my - hy) * g, hz + (mz - hz) * g};
        }
        float g = (f - 0.58f) / 0.42f;
        return new float[]{mx + (x1 - mx) * g, my + (hy + y1 - my) * g, mz + (z1 - mz) * g};
    }

    /** Flat pads, each growing from the edge of an older one. */
    private void pads(CrownKind k, float s) {
        int n = Math.max(3, Math.round(k.leaves * s * (0.8f + 0.4f * rnd(1, 50))));
        float[][] tips = new float[n + 1][];
        double turn = 2 * Math.PI * rnd(4, 50);
        for (int i = 0; i < n; i++) {
            int p = i < 3 ? -1 : (i - 3) / 2 + (i > 6 ? 1 : 0);
            float r = k.half * (0.55f + 0.45f * s) * (0.8f + 0.35f * rnd(i, 51)) * (i < 3 ? 1.1f : 1f);
            double a = p < 0 ? turn + i * 2.1 : tips[p][3] + (rnd(i, 52) - 0.5) * 1.5;
            // each pad leans out along its own plane, right or left
            float lean = (p < 0 ? 0.45f : 0.75f) * (rnd(i, 53) < 0.5f ? -1 : 1) * (0.5f + rnd(i, 54));
            float cx = (float) Math.cos(a), cz = (float) Math.sin(a), up = (float) Math.cos(lean), o = (float) Math.sin(lean);
            float bx = p < 0 ? hx + 0.16f * (float) Math.cos(turn + i * 2.1) : tips[p][0], by = p < 0 ? hy - 0.05f : tips[p][1], bz = p < 0 ? hz + 0.16f * (float) Math.sin(turn + i * 2.1) : tips[p][2];
            float dx = cx * o, dz = cz * o, sx = cx * up, sy = -o, sz = cz * up;
            float len = 2.3f * r, tilt = 0.3f * (rnd(i, 56) - 0.5f);
            float tx = bx + dx * len - cz * tilt, ty = by + up * len, tz = bz + dz * len + cx * tilt;
            tips[i] = new float[]{bx + (tx - bx) * 0.86f + sx * r * 0.4f * (rnd(i, 55) - 0.5f), by + (ty - by) * 0.86f, bz + (tz - bz) * 0.86f + sz * r * 0.4f * (rnd(i, 55) - 0.5f), (float) a};
            int colour = shade(k.colour, 0.86f + 0.24f * rnd(i, 57));
            // a pad has a thickness: two faces and a rim between them would cost much; two faces set apart do
            float nx = -cz * 0.045f, nz = cx * 0.045f;
            for (int f = -1; f <= 1; f += 2) {
                put(0, bx - sx * r + nx * f, by - sy * r, bz - sz * r + nz * f, 0, 16);
                put(1, bx + sx * r + nx * f, by + sy * r, bz + sz * r + nz * f, 16, 16);
                put(2, tx + sx * r + nx * f, ty + sy * r, tz + sz * r + nz * f, 16, 0);
                put(3, tx - sx * r + nx * f, ty - sy * r, tz - sz * r + nz * f, 0, 0);
                both(colour, PAD, 0.4f);
            }
            if (s > 0.9f && i >= 3 && rnd(i, 59) < k.blooms) {
                for (int j = -1; j <= 1; j++) nut(tx + sx * r * 0.55f * j, ty - 0.05f - 0.09f * Math.abs(j), tz + sz * r * 0.55f * j, 0.045f, 0.075f, k.bloom);
            }
        }
    }

    /** A stem of joints that breaks up into arms, every joint wrapped in spines. */
    private void joints(CrownKind k, float s) {
        int n = Math.max(3, Math.round(k.leaves * s));
        float[][] tip = new float[n][];
        double turn = 2 * Math.PI * rnd(4, 50);
        for (int i = 0; i < n; i++) {
            int p = i == 0 ? -1 : i < 3 ? i - 1 : 1 + (i - 3) / 2;
            float len = k.length * s * (i < 3 ? 0.27f : 0.24f) * (0.8f + 0.4f * rnd(i, 51)), r = k.half * (0.6f + 0.4f * s) * (i < 3 ? 1.15f : 0.9f);
            double a = p > 1 && i % 2 == 0 ? tip[p][3] + 1.2 : turn + i * 2.399963;
            float lean = i < 3 ? 0.12f : 0.95f - 0.05f * i * rnd(i, 52), o = (float) Math.sin(lean), u = (float) Math.cos(lean);
            float x = p < 0 ? hx : tip[p][0], y = p < 0 ? hy - 0.05f : tip[p][1], z = p < 0 ? hz : tip[p][2];
            float x1 = x + (float) Math.cos(a) * o * len, y1 = y + u * len, z1 = z + (float) Math.sin(a) * o * len;
            tip[i] = new float[]{x1, y1, z1, (float) a};
            boolean old = i < 2;
            rod(x, y, z, x1, y1, z1, r, shade(old ? k.twig : k.colour, 0.85f + 0.2f * rnd(i, 53)), 5);
            // the spines: two crossed cards as wide as three stems
            for (int c = 0; c < 2 && !old; c++) {
                double w = a + (c == 0 ? 0.8 : 0.8 + Math.PI / 2);
                float sx = (float) Math.cos(w) * r * 2.3f, sz = (float) Math.sin(w) * r * 2.3f;
                put(0, x - sx, y, z - sz, 0, 16);
                put(1, x + sx, y, z + sz, 16, 16);
                put(2, x1 + sx, y1 + r, z1 + sz, 16, 0);
                put(3, x1 - sx, y1 + r, z1 - sz, 0, 0);
                both(shade(k.bloom, 0.85f + 0.2f * rnd(i, 54)), NEEDLES, 0.8f);
            }
        }
    }

    /** A closed rod of n sides between any two points. */
    private void rod(float x, float y, float z, float x1, float y1, float z1, float r, int colour, int n) {
        float dx = x1 - x, dy = y1 - y, dz = z1 - z, l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (l < 1e-4f) return;
        dx /= l;
        dy /= l;
        dz /= l;
        // two directions across the rod
        float ax = Math.abs(dy) < 0.9f ? dz : 0, ay = Math.abs(dy) < 0.9f ? 0 : -dz, az = Math.abs(dy) < 0.9f ? -dx : dy;
        float al = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        ax /= al;
        ay /= al;
        az /= al;
        float bx = dy * az - dz * ay, by = dz * ax - dx * az, bz = dx * ay - dy * ax;
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n, a2 = 2 * Math.PI * (i + 1) / n, m = (a + a2) / 2;
            float c = (float) Math.cos(a) * r, s = (float) Math.sin(a) * r, c2 = (float) Math.cos(a2) * r, s2 = (float) Math.sin(a2) * r;
            put(0, x + ax * c + bx * s, y + ay * c + by * s, z + az * c + bz * s, 0, 16);
            put(1, x + ax * c2 + bx * s2, y + ay * c2 + by * s2, z + az * c2 + bz * s2, 8, 16);
            put(2, x1 + ax * c2 + bx * s2, y1 + ay * c2 + by * s2, z1 + az * c2 + bz * s2, 8, 0);
            put(3, x1 + ax * c + bx * s, y1 + ay * c + by * s, z1 + az * c + bz * s, 0, 0);
            float nx = (float) (ax * Math.cos(m) + bx * Math.sin(m)), ny = (float) (ay * Math.cos(m) + by * Math.sin(m)), nz = (float) (az * Math.cos(m) + bz * Math.sin(m));
            // corners anticlockwise from outside
            float ex = q[3] - q[0], ey = q[4] - q[1], ez = q[5] - q[2], fx = q[9] - q[0], fy = q[10] - q[1], fz = q[11] - q[2];
            if ((ey * fz - ez * fy) * nx + (ez * fx - ex * fz) * ny + (ex * fy - ey * fx) * nz < 0) {
                for (int j = 0; j < 3; j++) {
                    float t0 = q[3 + j];
                    q[3 + j] = q[9 + j];
                    q[9 + j] = t0;
                }
                float u0 = t[2], v0 = t[3];
                t[2] = t[6];
                t[3] = t[7];
                t[6] = u0;
                t[7] = v0;
            }
            out.quad(q, t, nx, ny, nz, NUT, colour);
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
