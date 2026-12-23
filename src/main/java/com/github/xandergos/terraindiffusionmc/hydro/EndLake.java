package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.ArrayList;
import java.util.List;

/**
 * Relief version 7: the shape of the small lake dug where a river ends in a closed basin, or before
 * a ridge, and the ground there has no hollow to hold one.
 *
 * <p>The router leaves such a lake as a point with a radius: a round pan standing at its own level.
 * Here it becomes a drowned stretch of the river's own valley: it lies along the last of the
 * river's course and a little beyond, as wide on either side as the ground stays low (its shore a
 * contour of the ground, the wider the flatter the valley floor), and it stands no higher than any
 * river running into it.
 */
final class EndLake {
    private static final float RES = 30f;

    /** The lake's axis: how far (radii of the round one) up the river from its end, and beyond it. */
    private static final float UP = 1.9f, ON = 1f;
    /** Widest half width, and width kept however steep the ground (radii of the round one). */
    private static final float WIDEST = 0.95f, LEAST = 0.4f;
    /** The shore follows the ground this much (m) above the valley floor on the lake's axis, and this share of the radius more. */
    private static final float RISE = 2f, RISE_R = 0.02f;
    /** Points along the axis for each radius of the round lake. */
    private static final int STEPS = 6;

    private EndLake() {
    }

    /** Shapes every round lake among the reaches of cell (ci, cj); returns how many. */
    static int shape(List<RiverRouter.Reach> reaches, RiverRouter.FineGround fg, int ci, int cj) {
        int made = 0;
        for (int k = 0; k < reaches.size(); k++) {
            RiverRouter.Reach r = reaches.get(k);
            if (!round(r)) continue;
            RiverRouter.Reach o = shaped(r, reaches, fg, ci, cj);
            if (o == null) continue;
            reaches.set(k, o);
            made++;
            // the rivers running into it stand at its level where they lie in it
            for (int v = 0; v < reaches.size(); v++) {
                RiverRouter.Reach in = reaches.get(v);
                if (v != k && in.n > 2 && in.kind != RiverRouter.OXBOW && endsBy(in, r)) reaches.set(v, drowned(in, o));
            }
        }
        return made;
    }

    /** Whether a reach is a round lake: one point with a radius. */
    private static boolean round(RiverRouter.Reach r) {
        return r.n == 2 && !r.mouth && !r.junction && r.kind != RiverRouter.OXBOW && r.discharge == null
                && Math.hypot(r.i[1] - r.i[0], r.j[1] - r.j[0]) < 0.02;
    }

    /** Whether river {@code in} ends in or beside round lake r. */
    private static boolean endsBy(RiverRouter.Reach in, RiverRouter.Reach r) {
        int e = in.n - 1;
        return Math.hypot(in.i[e] - r.i[0], in.j[e] - r.j[0]) * RES < 2f * r.halfWidth[0] + 120f;
    }

    private static RiverRouter.Reach shaped(RiverRouter.Reach r, List<RiverRouter.Reach> reaches, RiverRouter.FineGround fg, int ci, int cj) {
        float radius = r.halfWidth[0], step = radius / STEPS / RES;
        RiverRouter.Reach main = null;
        for (RiverRouter.Reach in : reaches) {
            if (in == r || in.n < 3 || in.mouth || in.kind == RiverRouter.OXBOW || !endsBy(in, r)) continue;
            if (main == null || in.halfWidth[in.n - 1] > main.halfWidth[main.n - 1]) main = in;
        }
        List<float[]> axis = new ArrayList<>();
        float di, dj;
        if (main != null) {
            int e = main.n - 1;
            // up the river, in even steps
            float left = UP * radius / RES, i = main.i[e], j = main.j[e];
            axis.add(new float[]{i, j});
            int v = e - 1;
            while (left > 0f && v >= 0 && main.detail[v] > 0f) {
                float l = (float) Math.hypot(main.i[v] - i, main.j[v] - j);
                if (l < step) {
                    v--;
                    continue;
                }
                i += (main.i[v] - i) * step / l;
                j += (main.j[v] - j) * step / l;
                axis.add(0, new float[]{i, j});
                left -= step;
            }
            float[] a = axis.get(Math.max(0, axis.size() - 1 - STEPS)), b = axis.get(axis.size() - 1);
            di = b[0] - a[0];
            dj = b[1] - a[1];
        } else {
            // no river: along the contour through it
            float gi = fg.at(r.i[0] + 2f, r.j[0]) - fg.at(r.i[0] - 2f, r.j[0]), gj = fg.at(r.i[0], r.j[0] + 2f) - fg.at(r.i[0], r.j[0] - 2f);
            di = -gj;
            dj = gi;
            float l = Math.max(1e-6f, (float) Math.hypot(di, dj));
            axis.add(new float[]{r.i[0] - di / l * radius / RES, r.j[0] - dj / l * radius / RES});
        }
        float l = (float) Math.hypot(di, dj);
        if (l < 1e-6f) {
            di = 1f;
            dj = 0f;
            l = 1f;
        }
        double head = Math.atan2(dj / l, di / l);
        // on beyond it, by the lowest ground ahead
        int on = Math.round((main == null ? 2f : ON) * STEPS);
        for (int t = 0; t < on; t++) {
            float[] p = axis.get(axis.size() - 1);
            double best = head;
            float low = Float.MAX_VALUE;
            for (int u = -2; u <= 2; u++) {
                double h = head + 0.2 * u;
                float g = fg.at(p[0] + (float) Math.cos(h) * 2f * step, p[1] + (float) Math.sin(h) * 2f * step) + 0.05f * Math.abs(u);
                if (g < low) {
                    low = g;
                    best = h;
                }
            }
            head = best;
            axis.add(new float[]{p[0] + (float) Math.cos(head) * step, p[1] + (float) Math.sin(head) * step});
        }
        int n = axis.size();
        if (n < STEPS) return null;

        // how far the ground stays low on either side
        float[] wide = new float[n], off = new float[n], ni = new float[n], nj = new float[n];
        int a0 = RiverRouter.in(ci) * HydroNetwork.CELL, b0 = RiverRouter.in(cj) * HydroNetwork.CELL;
        for (int k = 0; k < n; k++) {
            float[] a = axis.get(Math.max(0, k - 2)), b = axis.get(Math.min(n - 1, k + 2)), p = axis.get(k);
            float ti = b[0] - a[0], tj = b[1] - a[1], tl = Math.max(1e-6f, (float) Math.hypot(ti, tj));
            ni[k] = -tj / tl;
            nj[k] = ti / tl;
            float top = fg.minAround(p[0], p[1], 1.5f) + RISE + RISE_R * radius;
            float[] out = new float[2];
            for (int s = 0; s < 2; s++) {
                float e = s == 0 ? 1f : -1f, x = 0f;
                // (and no smoother than ground is: a bay here, a point there)
                float far = WIDEST * radius * (1f + 0.45f * noise(ci, cj, p[0] - a0 + 97f * s, p[1] - b0, radius / RES * 0.8f)
                        + 0.2f * noise(ci, cj, p[0] - a0 + 97f * s + 31f, p[1] - b0, radius / RES * 0.35f));
                while (x < far && fg.at(p[0] + e * ni[k] * x / RES, p[1] + e * nj[k] * x / RES) < top) x += 7.5f;
                out[s] = Math.min(far, x);
            }
            wide[k] = 0.5f * (out[0] + out[1]);
            off[k] = 0.5f * (out[0] - out[1]);
        }
        wide = eased(wide);
        off = eased(off);
        float[] i = new float[n], j = new float[n], hw = new float[n], depth = new float[n], bank = new float[n], lim = new float[n],
                along = new float[n], level = new float[n], detail = new float[n];
        float lv = r.level[0], cells = HydroNetwork.CELL;
        for (int k = 0; k < n; k++) {
            float t = n > 1 ? 2f * k / (n - 1) - 1f : 0f, round = (float) Math.sqrt(Math.max(0.06f, 1f - t * t));
            float[] p = axis.get(k);
            i[k] = p[0] + ni[k] * off[k] * round / RES;
            j[k] = p[1] + nj[k] * off[k] * round / RES;
            float edge = Math.min(Math.min(i[k] - a0, a0 + cells - i[k]), Math.min(j[k] - b0, b0 + cells - j[k])) * RES;
            hw[k] = Math.min(Math.max(wide[k], LEAST * radius) * round, edge - 60f);
            if (hw[k] < 5f) return null;
            depth[k] = r.depth[0] * (0.4f + 0.6f * round);
            bank[k] = RiverRouter.bankM(hw[k] * 0.5f);
            lim[k] = Math.max(hw[k], edge - 10f);
            along[k] = k == 0 ? 0f : along[k - 1] + Math.max(0.5f, (float) Math.hypot(i[k] - i[k - 1], j[k] - j[k - 1]) * RES);
            detail[k] = 0.02f;
        }
        // no higher than the water running in where it meets the lake
        for (RiverRouter.Reach in : reaches) {
            if (in == r || in.n < 3 || in.kind == RiverRouter.OXBOW || !endsBy(in, r)) continue;
            for (int v = 0; v < in.n; v++) {
                if (within(in.i[v], in.j[v], i, j, hw)) {
                    lv = Math.min(lv, Math.max(in.level[v], in.level[in.n - 1]));
                    break;
                }
            }
        }
        java.util.Arrays.fill(level, lv);
        RiverRouter.Reach o = new RiverRouter.Reach(i, j, level, hw, depth, bank, lim, false, along, new float[n], new float[n], detail);
        o.kind = r.kind;
        return o;
    }

    /** River {@code in} with its water at the lake's level from where it enters lake o. */
    private static RiverRouter.Reach drowned(RiverRouter.Reach in, RiverRouter.Reach o) {
        int at = -1;
        for (int v = 0; v < in.n && at < 0; v++) if (in.detail[v] > 0f && within(in.i[v], in.j[v], o.i, o.j, o.halfWidth)) at = v;
        if (at < 0) return in;
        float[] lv = in.level.clone();
        for (int v = at; v < in.n; v++) lv[v] = o.level[0];
        for (int v = at - 1; v >= 0 && lv[v] < o.level[0] && in.detail[v] > 0f; v--) lv[v] = o.level[0];
        return LongProfile.with(in, lv);
    }

    private static boolean within(float pi, float pj, float[] i, float[] j, float[] hw) {
        for (int k = 0; k < i.length; k++) if (Math.hypot(pi - i[k], pj - j[k]) * RES < hw[k]) return true;
        return false;
    }

    /** Smoothed over a few points along the axis. */
    private static float[] eased(float[] v) {
        float[] o = v;
        for (int pass = 0; pass < 2; pass++) {
            float[] p = o;
            o = new float[p.length];
            for (int k = 0; k < p.length; k++) o[k] = 0.25f * p[Math.max(0, k - 1)] + 0.5f * p[k] + 0.25f * p[Math.min(p.length - 1, k + 1)];
        }
        return o;
    }

    /** Value noise, -1 to 1, of the given wavelength (native pixels) at a place in cell (ci, cj). */
    private static float noise(int ci, int cj, float y, float x, float wave) {
        y /= wave;
        x /= wave;
        int a = (int) Math.floor(y), b = (int) Math.floor(x);
        float u = RiverRouter.smoothstepPublic(y - a), v = RiverRouter.smoothstepPublic(x - b);
        float p = hash(ci, cj, a, b), q = hash(ci, cj, a + 1, b), s = hash(ci, cj, a, b + 1), t = hash(ci, cj, a + 1, b + 1);
        return (p + (q - p) * u + (s - p) * v + (p - q - s + t) * u * v) * 2f - 1f;
    }

    private static float hash(int ci, int cj, int a, int b) {
        long h = ci * 0x9E3779B97F4A7C15L ^ cj * 0xC2B2AE3D27D4EB4FL ^ a * 0x165667B19E3779F9L ^ b * 0x27D4EB2F165667C5L;
        h = (h ^ (h >>> 31)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 29)) * 0x94D049BB133111EBL;
        return ((h ^ (h >>> 32)) & 0xffffff) / (float) 0x1000000;
    }
}
