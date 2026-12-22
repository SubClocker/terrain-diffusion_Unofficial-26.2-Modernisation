package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.Arrays;
import java.util.List;

/**
 * The long profile of the rivers: the height of their water along their final course.
 *
 * <p>A river's water never rises downstream, but the ground it is laid on does, wherever a bump or a
 * hollow of the relief lies across its way. Carving a profile down through every bump (each point
 * at the lowest ground met so far) follows the lower envelope of that noise: one hollow lowers the
 * river for kilometres below it, and it runs in a trench through level ground. Filling the hollows
 * alone follows the upper envelope. A real river does both. It wears down the sills and fills the
 * hollows with its load, and settles to a smooth graded profile between them.
 *
 * <p>So the profile here is the one of Schwanghart and Scherler (2017), <i>Bumps in river profiles:
 * uncertainty assessment and smoothing using quantile regression techniques</i> (Earth Surface
 * Dynamics 5, 821-839; {@code quantcarve} of TopoToolbox): of all profiles that never rise
 * downstream, the one with the least tilted absolute deviation from the ground, so a share
 * {@link #TAU} of the ground lies below the river's bank (it is filled) and the rest above it (it is
 * cut). For one course without branches the solution is an isotonic quantile regression, worked out by
 * pooling adjacent violators. The steps it leaves are then smoothed over a few widths, as their
 * constrained regularized smoothing does.
 *
 * <p>The river fills a hollow no deeper than it builds its bed above its flood plain ({@link
 * RiverRouter#perchM}); a deeper one still lowers it. Its levels hold at the crossings of the cell's
 * edges, in lakes and at its end, and near those it keeps to {@link #STEP_SLOPE} as long as the cut stays
 * within a bankfull depth.
 */
final class LongProfile {
    private static final float RES = RiverRouter.RES;
    /** Share of the ground along a large river that lies under its banks' height and is filled. */
    static final float TAU = 0.35f;
    /** Widths (m) between which a river takes up its graded profile: smaller ones follow the lowest ground. */
    static final float W0 = 10f;
    private static final float W1 = 24f;
    /** Slope (m/m) a river comes up at from a level held on its way (a crossing, a lake, the sea, a confluence). */
    private static final float STEP_SLOPE = 0.02f;

    private LongProfile() {
    }

    /** How far (0 to 1) a river of discharge q takes up a graded profile. */
    static float share(float q) {
        return RiverRouter.smoothstep(Math.max(0f, Math.min(1f, (HydroNetwork.width(q) - W0) / (W1 - W0))));
    }

    /** Deepest (m) hollow a river of discharge q fills to its banks. */
    static float fill(float q) {
        return share(q) * RiverRouter.perchM(q);
    }

    /**
     * Isotonic quantile regression: the non-increasing sequence with the least tilted absolute
     * deviation from y (tau: share of the values under it), by pooling adjacent violators.
     */
    static float[] carve(float[] y, float tau) {
        int n = y.length, m = 0;
        float[][] block = new float[n][];
        float[] v = new float[n];
        for (float a : y) {
            float[] b = {a};
            float q = a;
            while (m > 0 && v[m - 1] < q) {
                b = merge(block[--m], b);
                q = quantile(b, tau);
            }
            block[m] = b;
            v[m++] = q;
        }
        float[] o = new float[n];
        for (int k = 0, p = 0; k < m; k++) for (int t = 0; t < block[k].length; t++) o[p++] = v[k];
        return o;
    }

    private static float[] merge(float[] a, float[] b) {
        float[] o = new float[a.length + b.length];
        int i = 0, j = 0;
        for (int k = 0; k < o.length; k++) o[k] = j == b.length || i < a.length && a[i] <= b[j] ? a[i++] : b[j++];
        return o;
    }

    private static float quantile(float[] s, float tau) {
        float p = tau * (s.length - 1);
        int k = Math.min(s.length - 1, (int) p), l = Math.min(s.length - 1, k + 1);
        return s[k] + (p - k) * (s[l] - s[k]);
    }

    /**
     * Ground (m) a river of discharge q crosses a cell's edge at: the graded profile of the ground z
     * along the way over the edge, between points k and k + 1 (the two sides of the edge), no
     * more than it fills above the lower of the two. Both cells see the same ground there.
     */
    static float atEdge(float[] z, int k, float q) {
        float low = Math.min(z[k], z[k + 1]), s = share(q);
        if (s <= 0f) return low;
        float[] g = carve(z, TAU);
        return low + s * Math.max(0f, Math.min(RiverRouter.perchM(q), 0.5f * (g[k] + g[k + 1]) - low));
    }

    /** Grades the final rivers of a cell. A reach changed is replaced. @return the most (m) any was raised by */
    static float apply(List<RiverRouter.Reach> reaches, List<RiverRouter.Lake> lakes, RiverRouter.FineGround fg) {
        int m = reaches.size();
        RiverRouter.Reach[] old = reaches.toArray(new RiverRouter.Reach[0]);
        float[][] lv = new float[m][];
        // which river each begins and ends on
        int[] from = new int[m], to = new int[m];
        float[] fromAt = new float[m], toAt = new float[m], hit = new float[2];
        for (int k = 0; k < m; k++) {
            from[k] = to[k] = -1;
            RiverRouter.Reach r = old[k];
            if (r.kind == RiverRouter.OXBOW || r.n < 2) continue;
            if (r.detail[r.n - 1] > 0f && on(old, k, r.n - 1, hit)) {
                to[k] = (int) hit[0];
                toAt[k] = hit[1];
            }
            if (r.detail[0] > 0f && on(old, k, 0, hit) && to[(int) hit[0]] != k) {
                from[k] = (int) hit[0];
                fromAt[k] = hit[1];
            }
        }
        float[] most = {0f};
        byte[] state = new byte[m];
        for (int k = 0; k < m; k++) visit(k, old, lv, from, to, fromAt, toAt, lakes, fg, state, most);
        for (int k = 0; k < m; k++) {
            RiverRouter.Reach r = old[k];
            if (r.kind == RiverRouter.OXBOW) {
                // an old channel goes with the river beside it
                float best = 60f * 60f, up = 0f;
                for (int o = 0; o < m; o++) {
                    if (lv[o] == null || old[o].kind == RiverRouter.OXBOW) continue;
                    for (int v = 0; v < old[o].n; v++) {
                        float di = old[o].i[v] - r.i[r.n / 2], dj = old[o].j[v] - r.j[r.n / 2], d = di * di + dj * dj;
                        if (d < best) {
                            best = d;
                            up = lv[o][v] - old[o].level[v];
                        }
                    }
                }
                if (up > 0.01f) {
                    lv[k] = r.level.clone();
                    for (int v = 0; v < r.n; v++) lv[k][v] = Math.min(lv[k][v] + up, Math.max(lv[k][v], fg.at(r.i[v], r.j[v]) - 1f));
                }
            }
            if (lv[k] != null) reaches.set(k, with(r, lv[k]));
        }
        return most[0];
    }

    /**
     * Brings the streams up to the water they end in. A river that filled a hollow of its flood plain
     * stands above the stream draining it; such a valley dammed by the river's own deposits backs the
     * stream's water up to the river's level (a blocked valley). The stream runs over the low ground
     * between its own levees there ({@code Reach.fill}).
     */
    static int backwater(List<RiverRouter.Reach> reaches, RiverRouter.FineGround fg) {
        int raised = 0;
        float[] hit = new float[2];
        for (int pass = 0; pass < 3; pass++) {
            boolean any = false;
            RiverRouter.Reach[] rs = reaches.toArray(new RiverRouter.Reach[0]);
            for (int k = 0; k < rs.length; k++) {
                RiverRouter.Reach r = rs[k];
                if (r.kind == RiverRouter.OXBOW || !r.junction || r.n < 2 || r.mouth || r.detail[r.n - 1] <= 0f || !on(rs, k, r.n - 1, hit)) continue;
                RiverRouter.Reach q = rs[(int) hit[0]];
                float to = at(q.along, q.level, q.n, hit[1]);
                if (r.level[r.n - 1] >= to - 0.05f || to - r.level[r.n - 1] > 12f) continue;
                float[] lv = r.level.clone(), fill = r.fill != null ? r.fill.clone() : new float[r.n];
                for (int v = r.n - 1; v >= 0 && lv[v] < to && r.detail[v] > 0f; v--) {
                    lv[v] = to;
                    fill[v] = Math.max(fill[v], Math.max(0f, Math.min(12f, to + 1f - fg.at(r.i[v], r.j[v]))));
                }
                RiverRouter.Reach o = with(r, lv);
                o.fill = fill;
                reaches.set(k, o);
                raised++;
                any = true;
            }
            if (!any) break;
        }
        return raised;
    }

    /** The river's course and all else, with other levels. */
    static RiverRouter.Reach with(RiverRouter.Reach r, float[] level) {
        RiverRouter.Reach o = new RiverRouter.Reach(r.i, r.j, level, r.halfWidth, r.depth, r.bank, r.reachLimit, r.mouth, r.along,
                r.curvature, r.braid, r.detail);
        o.junction = r.junction;
        o.discharge = r.discharge;
        o.floor = r.floor;
        o.kind = r.kind;
        o.meandered = r.meandered;
        o.oxbowAge = r.oxbowAge;
        o.plain = r.plain;
        o.side = r.side;
        o.cut = r.cut;
        o.fill = r.fill;
        return o;
    }

    /** Finds the river vertex v of reach k lies on (not at that river's own end): its index and the distance along it. */
    private static boolean on(RiverRouter.Reach[] rs, int k, int v, float[] hit) {
        float pi = rs[k].i[v], pj = rs[k].j[v], best = 1f;
        boolean found = false;
        for (int o = 0; o < rs.length; o++) {
            RiverRouter.Reach q = rs[o];
            if (o == k || q.kind == RiverRouter.OXBOW || q.n < 2) continue;
            if (pi < q.minI - 1f || pi > q.maxI + 1f || pj < q.minJ - 1f || pj > q.maxJ + 1f) continue;
            for (int s = 0; s + 1 < q.n; s++) {
                float di = q.i[s + 1] - q.i[s], dj = q.j[s + 1] - q.j[s], l2 = di * di + dj * dj;
                float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((pi - q.i[s]) * di + (pj - q.j[s]) * dj) / l2)) : 0f;
                float ei = q.i[s] + t * di - pi, ej = q.j[s] + t * dj - pj, d = ei * ei + ej * ej;
                if (d < best) {
                    best = d;
                    hit[0] = o;
                    hit[1] = q.along[s] + t * (q.along[s + 1] - q.along[s]);
                    found = true;
                }
            }
        }
        return found;
    }

    private static float at(float[] al, float[] v, int n, float s) {
        int k = 0;
        while (k + 2 < n && al[k + 1] < s) k++;
        float t = al[k + 1] > al[k] ? Math.max(0f, Math.min(1f, (s - al[k]) / (al[k + 1] - al[k]))) : 0f;
        return v[k] + t * (v[k + 1] - v[k]);
    }

    /** Grades reach k, the rivers it begins and ends on first. */
    private static void visit(int k, RiverRouter.Reach[] rs, float[][] lv, int[] from, int[] to, float[] fromAt, float[] toAt,
                              List<RiverRouter.Lake> lakes, RiverRouter.FineGround fg, byte[] state, float[] most) {
        if (state[k] != 0) return;
        state[k] = 1;
        RiverRouter.Reach r = rs[k];
        int n = r.n;
        if (r.kind == RiverRouter.OXBOW || n < 4 || r.discharge == null) return;
        if (to[k] >= 0) visit(to[k], rs, lv, from, to, fromAt, toAt, lakes, fg, state, most);
        if (from[k] >= 0) visit(from[k], rs, lv, from, to, fromAt, toAt, lakes, fg, state, most);
        float wide = 0f;
        for (int v = 0; v < n; v++) wide = Math.max(wide, share(r.discharge[v]));
        boolean tied = to[k] >= 0 && lv[to[k]] != null;
        if (wide <= 0f && !tied) return;
        float[] al = r.along, now = r.level;
        // where its level holds: the crossings' corridors, the lakes, its ends
        boolean[] pin = new boolean[n];
        float[] at = now.clone();
        for (int v = 0; v < n; v++) {
            pin[v] = r.detail[v] <= 0f;
            for (int l = 0; l < lakes.size() && !pin[v]; l++) pin[v] = lakes.get(l).covers(r.i[v], r.j[v]) && now[v] <= lakes.get(l).level + 0.5f;
        }
        if (!pin[n - 1]) {
            pin[n - 1] = true;
            if (tied) at[n - 1] = Math.max(now[n - 1], at(rs[to[k]].along, lv[to[k]], rs[to[k]].n, toAt[k]));
        }
        if (!pin[0] && from[k] >= 0) {
            pin[0] = true;
            if (lv[from[k]] != null) at[0] = Math.max(now[0], at(rs[from[k]].along, lv[from[k]], rs[from[k]].n, fromAt[k]));
        }
        // no higher, below a tributary's mouth, than the level that comes in at
        float[] cap = new float[n];
        Arrays.fill(cap, Float.MAX_VALUE);
        for (int t = 0; t < rs.length; t++) {
            if (to[t] != k) continue;
            RiverRouter.Reach q = rs[t];
            float held = Float.MAX_VALUE;
            for (int v = 0; v < q.n; v++) if (q.detail[v] <= 0f) held = Math.min(held, q.level[v]);
            if (held == Float.MAX_VALUE) continue;
            float above = toAt[t] - q.halfWidth[q.n - 1] - 15f;
            for (int v = 0; v < n; v++) if (al[v] >= above) cap[v] = Math.min(cap[v], held);
        }
        // the ground by the river: its middle, and how high the river may stand over the lower side of it
        float[] want = new float[n], top = new float[n];
        float[] side = new float[5];
        for (int v = 0; v < n; v++) {
            int a = Math.max(0, v - 1), b = Math.min(n - 1, v + 1);
            float di = r.i[b] - r.i[a], dj = r.j[b] - r.j[a], l = Math.max(1e-6f, (float) Math.hypot(di, dj));
            float hw = r.halfWidth[v];
            for (int s = 0; s < 5; s++) {
                float x = (s - 2) * 0.5f * hw + (s == 0 ? -10f : s == 4 ? 10f : 0f);
                side[s] = fg.at(r.i[v] - dj / l * x / RES, r.j[v] + di / l * x / RES);
            }
            float low = Math.min(Math.min(side[0], side[4]), side[2]), q = r.discharge[v];
            Arrays.sort(side);
            want[v] = side[2] - RiverRouter.incision(q);
            top[v] = low - 0.3f * RiverRouter.incision(q) + fill(q);
        }
        float[] out = now.clone();
        int a = 0;
        boolean any = false;
        while (a < n) {
            if (pin[a]) {
                out[a] = at[a];
                a++;
                continue;
            }
            int b = a;
            while (b < n && !pin[b]) b++;
            any |= stretch(a, b, a > 0 ? at[a - 1] : Float.MAX_VALUE, b < n ? at[b] : -Float.MAX_VALUE, r, want, top, cap, now, out);
            a = b;
        }
        // never rising, whatever the levels held
        for (int v = 1; v < n; v++) out[v] = Math.min(out[v], out[v - 1]);
        for (int v = 0; v < n; v++) {
            most[0] = Math.max(most[0], out[v] - now[v]);
            any |= Math.abs(out[v] - now[v]) > 0.01f;
        }
        if (any) lv[k] = out;
    }

    /** The free vertices a to b - 1 between the levels held before (hi) and after (lo) them. */
    private static boolean stretch(int a, int b, float hi, float lo, RiverRouter.Reach r, float[] want, float[] top, float[] cap,
                                   float[] now, float[] out) {
        int len = b - a;
        float[] al = r.along, y = new float[len];
        for (int t = 0; t < len; t++) y[t] = want[a + t];
        float[] g = carve(y, TAU);
        // smoothed over a few widths (a mean of a sequence that never rises never does either)
        float[] s = new float[len];
        for (int t = 0; t < len; t++) {
            float sig = Math.max(40f, Math.min(400f, 4f * r.halfWidth[a + t])), sum = 0f, ws = 0f;
            float rad = Math.min(2.5f * sig, Math.min(al[a + t] - al[a], al[b - 1] - al[a + t]));
            for (int u = t; u >= 0 && al[a + t] - al[a + u] <= rad; u--) {
                float d = (al[a + t] - al[a + u]) / sig, e = (float) Math.exp(-0.5f * d * d);
                sum += e * g[u];
                ws += e;
            }
            for (int u = t + 1; u < len && al[a + u] - al[a + t] <= rad; u++) {
                float d = (al[a + u] - al[a + t]) / sig, e = (float) Math.exp(-0.5f * d * d);
                sum += e * g[u];
                ws += e;
            }
            s[t] = sum / ws;
        }
        boolean any = false;
        float prev = hi;
        for (int t = 0; t < len; t++) {
            int v = a + t;
            float q = r.discharge[v], w = share(q);
            float l = s[t];
            if (lo > -Float.MAX_VALUE) {
                // up from the level held below it, no steeper than it must be to cut no deeper than a channel's depth
                float rise = lo + STEP_SLOPE * (al[b] - al[v]);
                if (l > rise) l = Math.max(rise, l - HydroNetwork.depth(q));
            }
            l = Math.min(l, Math.min(top[v], cap[v]));
            l = Math.max(now[v], now[v] + w * (l - now[v]));
            l = Math.max(lo, Math.min(prev, l));
            out[v] = l;
            prev = l;
            any |= Math.abs(l - now[v]) > 0.01f;
        }
        return any;
    }
}
