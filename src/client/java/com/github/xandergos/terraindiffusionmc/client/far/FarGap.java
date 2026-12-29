package com.github.xandergos.terraindiffusionmc.client.far;

import java.util.Arrays;

/**
 * Where the distant land ends before its time, by direction from the eye: at the nearest place whose ground is not made yet. All
 * behind it fades into haze together with the place itself (td_photon_far_haze), else the land behind would float and the
 * sky under it look like a sea. Kept as 1 / distance (blocks), 0 where nothing is missing.
 * <p>
 * <b>Ground that stands in for finer ground</b> until that is made is smooth: over the floor of a valley it may lie two hundred metres over the
 * player's head, and it would cover the sky, black from below. As long as it does, all is haze; and in a direction in which it rises over
 * the eye near by, it is haze from there on.
 */
final class FarGap {
    /** Directions told to the pack (four matrices of 16), and rays looked along for each. */
    static final int WAYS = 64, RAYS = 4;
    /** What a gap leaves of itself in the directions beside it, so that its haze has no upright edge. */
    private static final float[] SHOULDER = {1, 1, 0.7f, 0.35f, 0.1f};
    /** Seconds in which haze comes and goes; the eye's way (blocks) after which the directions are looked at anew. */
    private static final double COMES = 0.4, GOES = 1.2, MOVED = 24;
    /** How far under the eye smooth ground that has lain over it has to be to be shown again (blocks), and where the haze begins as long as it is not: 1 / distance. */
    private static final double CLEAR = 8;
    private static final float ALL = 1 / 48f;
    /**
     * So far (blocks) smooth ground that stands in is not to rise over the eye, and finished ground of coarser points that does; and how far under the eye's height that begins (blocks
     * per block of distance: the horizon of a high place lies lower than the eye). Checked from 1,000 eyes in the high mountains, 64 directions each: what stands in covers sky over the
     * finished land's horizon nowhere up to 500 m away, up to 5 km in at most 22 of the 64,000 directions and by 1.3 degrees, farther away in at most 253 and by 1.5.
     */
    private static final double NEAR = 4000, BESIDE = 800, DOWN = 0.06;

    private final float[] wanted = new float[WAYS], shown = new float[WAYS];
    private FarRing[] of = {};
    private double x, y, z;
    private boolean begun, under;

    /**
     * What is to be shown now, {@code seconds} after the last time; direction k is {@code atan2(z, x) = 2 pi k / WAYS}.
     *
     * @param eyeY blocks over the sea
     */
    float[] look(FarRing[] rings, double eyeX, double eyeY, double eyeZ, double seconds) {
        double way = Math.hypot(eyeX - x, eyeZ - z);
        boolean other = !Arrays.equals(of, rings);
        if (other || way > MOVED || Math.abs(eyeY - y) > MOVED / 4) {
            of = rings.clone();
            x = eyeX;
            y = eyeY;
            z = eyeZ;
            find(rings, eyeX, eyeZ, wanted);
            rising(rings, eyeX, eyeY, eyeZ, wanted);
        }
        // (where the finest ground is there, the eye may well be in a cave)
        under = standing(rings, eyeX, eyeZ, FarRing.ROUGH) > eyeY - (under ? CLEAR : 0);
        // (somewhere else at once: no haze of the place before)
        boolean at = !begun || way > 2000;
        begun = true;
        for (int k = 0; k < WAYS; k++) {
            float to = under ? Math.max(ALL, wanted[k]) : wanted[k];
            double share = at ? 1 : 1 - Math.exp(-seconds / (to > shown[k] ? COMES : GOES));
            shown[k] += (float) (share * (to - shown[k]));
        }
        return shown;
    }

    /** How high ground that stands in for finer ground is shown at a place (blocks over the sea); far below where it is the ground that belongs there, or none. */
    private static double standing(FarRing[] rings, double x, double z, int from) {
        for (FarRing r : rings) {
            if (r == null) continue;
            double u = z / r.cell - r.i0, v = x / r.cell - r.j0;
            if (u < 0 || v < 0 || u > FarRing.CELLS || v > FarRing.CELLS) continue;
            if (r.standing == null || r.standing[(int) Math.rint(u) * FarRing.CORNERS + (int) Math.rint(v)] < from) break;
            float h = r.between(u, v);
            return Float.isNaN(h) ? Double.NEGATIVE_INFINITY : h;
        }
        return Double.NEGATIVE_INFINITY;
    }

    /** Into {@code out} what is nearer: 1 / distance to the first ground that stands in and rises over the eye, looked for up to {@link #NEAR}. */
    private static void rising(FarRing[] rings, double x, double y, double z, float[] out) {
        // (that near all lies in the innermost ring)
        if (rings.length == 0 || rings[0] == null || rings[0].standing == null) return;
        for (int i = 0; i < WAYS * RAYS; i++) {
            double a = 2 * Math.PI * i / (WAYS * RAYS), c = Math.cos(a), s = Math.sin(a);
            for (double d = 30; d < NEAR; d *= 1.1) {
                if (!(standing(rings, x + c * d, z + s * d, d < BESIDE ? FarRing.ROUGH : FarRing.SMOOTH) > y - DOWN * d)) continue;
                int k = (i + RAYS / 2) / RAYS % WAYS;
                out[k] = Math.max(out[k], (float) (1.1 / d));
                break;
            }
        }
    }

    /** Into {@code out}: 1 / distance to the nearest patch without all of its ground that no ring further in covers. */
    static void find(FarRing[] rings, double x, double z, float[] out) {
        int n = WAYS * RAYS;
        double[] near = new double[n];
        Arrays.fill(near, Double.POSITIVE_INFINITY);
        for (int k = 0; k < rings.length; k++) {
            FarRing r = rings[k];
            if (r == null) continue;
            double w = r.cell * FarRing.PATCH, x0 = r.x0() - x, z0 = r.z0() - z;
            for (int a = 0; a < FarRing.PATCHES; a++) {
                for (int b = 0; b < FarRing.PATCHES; b++) {
                    if (r.whole[a * FarRing.PATCHES + b] || r.covered(k == 0 ? null : rings[k - 1], a, b)) continue;
                    patch(near, x0 + b * w, z0 + a * w, w);
                }
            }
        }
        float[] g = new float[WAYS];
        for (int i = 0; i < n; i++) {
            // (a ray belongs to the direction it lies nearest to)
            int k = (i + RAYS / 2) / RAYS % WAYS;
            g[k] = Math.max(g[k], (float) (1 / Math.max(1, near[i])));
        }
        for (int k = 0; k < WAYS; k++) {
            out[k] = 0;
            for (int d = 1 - SHOULDER.length; d < SHOULDER.length; d++) out[k] = Math.max(out[k], SHOULDER[Math.abs(d)] * g[Math.floorMod(k + d, WAYS)]);
        }
    }

    /** The rays that meet a square (from the eye), and where they do. */
    private static void patch(double[] near, double x0, double z0, double w) {
        int n = near.length;
        double x1 = x0 + w, z1 = z0 + w;
        if (x0 <= 0 && x1 >= 0 && z0 <= 0 && z1 >= 0) {
            Arrays.fill(near, 0);
            return;
        }
        double middle = Math.atan2(z0 + z1, x0 + x1), from = 0, to = 0;
        for (int q = 0; q < 4; q++) {
            double d = Math.atan2((q & 2) == 0 ? z0 : z1, (q & 1) == 0 ? x0 : x1) - middle;
            d -= 2 * Math.PI * Math.rint(d / (2 * Math.PI));
            from = Math.min(from, d);
            to = Math.max(to, d);
        }
        double step = 2 * Math.PI / n;
        for (int i = (int) Math.floor((middle + from) / step); i <= Math.ceil((middle + to) / step); i++) {
            // (the rays at both sides take the corner)
            double t = Math.clamp(i * step, middle + from, middle + to), c = Math.cos(t), s = Math.sin(t);
            double tx = c > 1e-12 ? x0 / c : c < -1e-12 ? x1 / c : Double.NEGATIVE_INFINITY, tz = s > 1e-12 ? z0 / s : s < -1e-12 ? z1 / s : Double.NEGATIVE_INFINITY;
            int k = Math.floorMod(i, n);
            near[k] = Math.min(near[k], Math.max(0, Math.max(tx, tz)));
        }
    }

    /** How much is still drawn of what lies at a place (from the eye), as the pack's programs work it out: 1 all, 0 nothing. */
    static float seen(float[] gaps, double dx, double dz) {
        return 1 - step(FADE, 1, way(gaps, dx, dz));
    }

    /** How much of its colour is that of the air: 0 nothing, 1 all. */
    static float dim(float[] gaps, double dx, double dz) {
        return step(DIM, DIMMED, way(gaps, dx, dz));
    }

    /** The part of the way to the gap in that direction. */
    private static double way(float[] gaps, double dx, double dz) {
        double a = Math.atan2(dz, dx) * WAYS / (2 * Math.PI), f = Math.floor(a), t = a - f;
        double g = (1 - t) * gaps[Math.floorMod((int) f, WAYS)] + t * gaps[Math.floorMod((int) f + 1, WAYS)];
        return Math.hypot(dx, dz) * g;
    }

    private static float step(double from, double to, double at) {
        double u = Math.clamp((at - from) / (to - from), 0, 1);
        return (float) (u * u * (3 - 2 * u));
    }

    /** From this part of the way to the gap on the land goes point by point; its colour turns into the air's between these two (td_photon_far_haze has the same numbers). */
    static final double FADE = 0.9, DIM = 0.5, DIMMED = 0.92;
}
