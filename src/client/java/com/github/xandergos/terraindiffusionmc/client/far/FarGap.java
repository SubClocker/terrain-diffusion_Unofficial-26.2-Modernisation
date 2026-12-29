package com.github.xandergos.terraindiffusionmc.client.far;

import java.util.Arrays;

/**
 * Where the distant land ends before its time, by direction from the eye: at the nearest place whose ground is not made yet. All
 * behind it fades into haze together with the place itself (td_photon_far_haze), else the land behind would float and the
 * sky under it look like a sea. Kept as 1 / distance (blocks), 0 where nothing is missing.
 */
final class FarGap {
    /** Directions told to the pack (four matrices of 16), and rays looked along for each. */
    static final int WAYS = 64, RAYS = 4;
    /** What a gap leaves of itself in the directions beside it, so that its haze has no upright edge. */
    private static final float[] SHOULDER = {1, 1, 0.7f, 0.35f, 0.1f};
    /** Seconds in which haze comes and goes; the eye's way (blocks) after which the directions are looked at anew. */
    private static final double COMES = 0.4, GOES = 2.5, MOVED = 24;

    private final float[] wanted = new float[WAYS], shown = new float[WAYS];
    private FarRing[] of = {};
    private double x, z;
    private boolean begun;

    /** What is to be shown now, {@code seconds} after the last time; direction k is {@code atan2(z, x) = 2 pi k / WAYS}. */
    float[] look(FarRing[] rings, double eyeX, double eyeZ, double seconds) {
        double way = Math.hypot(eyeX - x, eyeZ - z);
        boolean other = !Arrays.equals(of, rings);
        if (other || way > MOVED) {
            of = rings.clone();
            x = eyeX;
            z = eyeZ;
            find(rings, eyeX, eyeZ, wanted);
        }
        // (somewhere else at once: no haze of the place before)
        boolean at = !begun || way > 2000;
        begun = true;
        for (int k = 0; k < WAYS; k++) {
            double share = at ? 1 : 1 - Math.exp(-seconds / (wanted[k] > shown[k] ? COMES : GOES));
            shown[k] += (float) (share * (wanted[k] - shown[k]));
        }
        return shown;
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
