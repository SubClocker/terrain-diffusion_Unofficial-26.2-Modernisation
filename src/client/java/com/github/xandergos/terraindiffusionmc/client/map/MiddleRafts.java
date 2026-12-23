package com.github.xandergos.terraindiffusionmc.client.map;

/**
 * Where the rafts of altocumulus stand: the same sums as {@code td_ac_raft} and {@code td_ac_floc} in td_weather.glsl, so that
 * the map shows its middle cloud where the sky has it. MiddleRaftsCheck compares the two at 1000 points.
 *
 * <p>In floats where the shader has them: its hash is as good as its rounding.
 */
public final class MiddleRafts {
    private MiddleRafts() {
    }

    /** From one element to the next, metres: close cells and tufts. */
    public static final float ELEMENT_M = 500f, TUFT_M = 210f;

    /**
     * The raft at q = (x, z) metres in the layer that drifts with the middle wind (block position less
     * {@code cloudOffset(CLOUD_MID)}, times metres a block), under middle cover {@code cover}.
     *
     * @param out 0 the share of the sky that its elements fill, 0..0.94; 1 how much they are tufts apart from each other
     *            (floccus, 1) rather than close cells (perlucidus, 0); 2 how far in from the raft's edge, 0..1: towards its edge
     *            the elements thin away; 3 how closed a grey sheet (altostratus) is there, 0 in its openings
     * @return whether there is any of it
     */
    public static boolean raft(double x, double z, float cover, float[] out) {
        out[0] = out[1] = out[2] = out[3] = 0f;
        if (cover <= 0.01f) return false;
        float tufts = smoothstep(0.44f, 0.3f, cover + 0.2f * (noise2(x / 30000.0, z / 30000.0, 24) - 0.5f));
        // (the shader's mat2 come column by column)
        float a = noise2((0.6 * x + 0.8 * z) / 21000.0, (-0.8 * x + 0.6 * z) / 21000.0, 13);
        float b = noise2((0.96 * x - 0.28 * z) / 7300.0 + 1.6f * a, (0.28 * x + 0.96 * z) / 7300.0 - 1.1f * a, 22);
        float r = a * 0.5f + b * 0.33f
                + noise2((0.28 * x + 0.96 * z) / 2300.0 - 1.3f * b, (-0.96 * x + 0.28 * z) / 2300.0 + 2.4f * b, 23) * 0.17f;
        float c = Math.min(cover, 0.62f), open = 0.805f - 0.52f * cover, sheet = smoothstep(0.6f, 0.92f, cover);
        float from = 0.6f + c * (-1.474f + c * (2.906f - 2.533f * c));
        from += (open + 0.02f - from) * sheet + 0.3f * smoothstep(0.08f, 0.03f, cover);
        float in = smoothstep(0f, 1f, (r - from) / 0.26f);
        tufts *= 1f - 0.8f * smoothstep(0.45f, 1f, in);
        out[0] = in * (0.94f + (0.72f - 0.94f) * tufts);
        out[1] = tufts;
        out[2] = in;
        out[3] = Math.max(smoothstep(open - 0.05f, open + 0.05f, r), smoothstep(0.93f, 0.99f, cover));
        return in > 0f || out[3] > 0f;
    }

    /** td_noise2: value noise, 0..1. */
    static float noise2(double px, double pz, int salt) {
        double ix = Math.floor(px), iz = Math.floor(pz);
        float fx = (float) (px - ix), fz = (float) (pz - iz);
        float ux = fx * fx * (3f - 2f * fx), uz = fz * fz * (3f - 2f * fz);
        float x0 = fract((float) ix * 0.1031f), x1 = fract((float) (ix + 1) * 0.1031f);
        float z0 = fract((float) iz * 0.1031f), z1 = fract((float) (iz + 1) * 0.1031f), s = fract(salt * 0.1031f);
        float a = hash(x0, z0, s), b = hash(x1, z0, s), c = hash(x0, z1, s), d = hash(x1, z1, s);
        a += (c - a) * uz;
        b += (d - b) * uz;
        return a + (b - a) * ux;
    }

    private static float hash(float x, float y, float s) {
        float d = 2f * x * s + 31.32f * (x + s) + y * (y + 31.32f);
        return fract((x + y + 2f * d) * (s + d));
    }

    private static float fract(float v) {
        return v - (float) Math.floor(v);
    }

    private static float smoothstep(float a, float b, float v) {
        float t = Math.max(0f, Math.min(1f, (v - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }
}
