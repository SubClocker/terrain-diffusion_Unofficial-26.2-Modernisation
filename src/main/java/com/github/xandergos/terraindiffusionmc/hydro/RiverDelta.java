package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A delta grown at a river's mouth ({@link DeltaGrowth}), laid into the world: where its land lies, and its arms as rivers
 * for the cells they run through.
 *
 * <p>The river is laid as if there were no delta, down to the coast as it was before it. From some way above that coast
 * (the delta's head) its course is the first arm, and the others leave it there and further out. Every cell an arm
 * touches holds the same reach, so both sides of a cell's edge carve it alike.
 */
public final class RiverDelta {
    /** Metres per native pixel. */
    private static final float RES = com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution();
    /** The cell of the river's mouth. */
    public final int ci, cj;
    /** Native pixel of the grid's corner; native pixels a cell of the grid. */
    public final int oi, oj;
    public final float px;
    public final int n;
    public final DeltaGrowth growth;
    /** Signed distance (m) to the shore as it is now (positive on land), and from the land the river has built (positive outside). */
    public final float[] shore, away;
    /** Furthest the delta reaches from the old mouth (m), as planned; discharge (m^3/s). */
    public final float radius, q;
    /** Native position of the old mouth. */
    public final float mouthI, mouthJ;
    /** The river it grew from (as laid before it), and the vertex where its delta begins. */
    final RiverRouter.Reach river;
    final int head;
    /** The arms, each from its fork to its end. */
    public final List<RiverRouter.Reach> arms = new ArrayList<>();
    /** The river's last stretch above the head and the arms: native {@code i, j}, half width (m) and level (m) of each segment's ends. */
    public final float[] lines;
    public final int nLines;

    /** Where rivers end on the way to the sea, by the grid: the cell a creek runs to from each cell, -1 in water. */
    private int[] down;

    /** Grows the delta of the river {@code r} of cell (ci, cj) from its vertex {@code head} on, on a grid of {@code s} at (oi, oj). */
    public RiverDelta(int ci, int cj, int oi, int oj, RiverRouter.Reach r, int head, float radius, DeltaGrowth.Site s) {
        this.ci = ci;
        this.cj = cj;
        this.oi = oi;
        this.oj = oj;
        this.px = s.dx / RES;
        this.n = s.n;
        this.river = r;
        this.head = head;
        this.radius = radius;
        this.q = s.q;
        this.mouthI = r.i[r.n - 1];
        this.mouthJ = r.j[r.n - 1];
        growth = DeltaGrowth.grow(s);
        float[] f = new float[n * n];
        for (int x = 0; x < f.length; x++) f[x] = growth.land[x] - 0.5f;
        shore = DeltaGrowth.distance(f, n, 60f);
        for (int x = 0; x < f.length; x++) f[x] = growth.before[x] + 0.25f - growth.land[x];
        away = DeltaGrowth.distance(f, n, 60f);
        for (int x = 0; x < f.length; x++) {
            shore[x] *= s.dx;
            away[x] *= s.dx;
        }
        build(s);
        int m = 0;
        for (RiverRouter.Reach a : arms) m += a.n - 1;
        float[] l = new float[8 * (m + r.n)];
        int k = 0;
        for (int v = 1; v <= head; v++) k = line(l, k, r, v);
        for (RiverRouter.Reach a : arms) for (int v = 1; v < a.n; v++) k = line(l, k, a, v);
        lines = l;
        nLines = k;
    }

    private static int line(float[] l, int k, RiverRouter.Reach r, int v) {
        int o = 8 * k;
        l[o] = r.i[v - 1];
        l[o + 1] = r.j[v - 1];
        l[o + 2] = r.i[v];
        l[o + 3] = r.j[v];
        l[o + 4] = r.halfWidth[v - 1];
        l[o + 5] = r.halfWidth[v];
        l[o + 6] = r.level[v - 1];
        l[o + 7] = r.level[v];
        return k + 1;
    }

    /** Native bounds within which it changes ground or water. */
    public boolean touches(float i0, float j0, float i1, float j1) {
        return oi < i1 && oi + n * px > i0 && oj < j1 && oj + n * px > j0;
    }

    /** A field of the grid at native position (i, j), smoothly between its cells' centres (Catmull-Rom). */
    public float at(float[] f, float i, float j) {
        float r = Math.max(1f, Math.min(n - 2.001f, (i - oi) / px - 0.5f)), c = Math.max(1f, Math.min(n - 2.001f, (j - oj) / px - 0.5f));
        int a = (int) r, b = (int) c;
        float u = r - a, v = c - b, sum = 0f;
        float c0 = w(v, -1), c1 = w(v, 0), c2 = w(v, 1), c3 = w(v, 2);
        for (int k = -1; k <= 2; k++) {
            int x = (a + k) * n + b;
            sum += w(u, k) * (c0 * f[x - 1] + c1 * f[x] + c2 * f[x + 1] + c3 * f[x + 2]);
        }
        return sum;
    }

    private static float w(float t, int k) {
        float t2 = t * t, t3 = t2 * t;
        return switch (k) {
            case -1 -> 0.5f * (-t3 + 2f * t2 - t);
            case 0 -> 0.5f * (3f * t3 - 5f * t2 + 2f);
            case 1 -> 0.5f * (-3f * t3 + 4f * t2 + t);
            default -> 0.5f * (t3 - t2);
        };
    }

    // ------------------------------------------------------------------ the arms

    /** Depth (m) by which an arm is still cut below the sea floor at its mouth, fading to none where it ends. */
    private static final float SEA_CUT = 8f;

    private void build(DeltaGrowth.Site s) {
        int count = growth.arms.size();
        // the river's own levels along its old course, by the way (m) left to the old mouth
        float all = river.along[river.n - 1];
        int g = 0;
        for (DeltaGrowth.Arm m : growth.arms) g += Math.max(0, m.given - 1);
        quarter = (all - river.along[head]) / Math.max(1, g);
        float[] first = new float[count], last = new float[count];
        boolean[] done = new boolean[count];
        for (int round = 0, left = count; left > 0 && round <= count; round++) {
            left = 0;
            for (int a = 0; a < count; a++) {
                if (done[a]) continue;
                DeltaGrowth.Arm m = growth.arms.get(a);
                if (m.from >= 0 && !done[m.from]) {
                    left++;
                    continue;
                }
                first[a] = m.from < 0 ? river.level[head] : last[m.from];
                if (m.given >= m.n) last[a] = levelLeft(givenLeft(a), all);
                else if (m.given >= 2) last[a] = 0f;
                else last[a] = first[a] * Math.max(0f, 1f - 0.25f * s.dx * (m.n - 1) / fall(first[a], growth.width(a, 0)));
                done[a] = true;
            }
        }
        for (int a = 0; a < count; a++) {
            DeltaGrowth.Arm m = growth.arms.get(a);
            if (m.dead || m.share <= 0f || m.n < 3) continue;
            RiverRouter.Reach r = reach(s, a, m, first[a], all);
            if (r != null) arms.add(r);
        }
    }

    /** Way (m) over which an arm leaving the river above sea level comes down to it. */
    private static float fall(float level, float width) {
        return Math.max(10f * width, level / 0.002f);
    }

    /** Quarter cells left to the old mouth at the end of an arm that lies wholly on the river's old course. */
    private float givenLeft(int id) {
        // the lower halves of the old course, down to the old mouth
        float left = 0f;
        int at = id;
        for (int guard = 0; guard < growth.arms.size(); guard++) {
            int next = -1;
            for (int b = 0; b < growth.arms.size(); b++) if (growth.arms.get(b).from == at && growth.arms.get(b).given >= 2) next = b;
            if (next < 0) break;
            left += growth.arms.get(next).given - 1;
            at = next;
        }
        return left;
    }

    /** The river's level (m) as laid, a way (m) from its head. */
    private float levelAt(float s) {
        int k = 1;
        while (k < river.n - 1 && river.along[k] < s) k++;
        float a = river.along[k - 1], b = river.along[k], t = b > a ? Math.max(0f, Math.min(1f, (s - a) / (b - a))) : 0f;
        return river.level[k - 1] + t * (river.level[k] - river.level[k - 1]);
    }

    private float levelLeft(float quarters, float all) {
        // (the grid's course may be a little shorter than the river's own: scaled to it)
        return levelAt(all - quarters * quarter);
    }

    private float quarter;

    private RiverRouter.Reach reach(DeltaGrowth.Site s, int id, DeltaGrowth.Arm m, float from, float all) {
        float step = 0.25f * s.dx;
        float w0 = growth.width(id, 0);
        int skip = Math.max(1, Math.round(Math.max(25f, 0.3f * w0) / step));
        int core = 1;
        for (int k = skip; k < m.n - 1; k += skip) core++;
        core++;
        int out = m.mouth ? 4 : 0, len = core + out;
        float[] i = new float[len], j = new float[len], level = new float[len], hw = new float[len], depth = new float[len], q = new float[len],
                bank = new float[len], lim = new float[len], along = new float[len], detail = new float[len], cut = new float[len];
        float share = m.share * s.q, left = m.given >= 2 ? givenLeft(id) + m.given - 1 : 0f;
        float total = 0f;
        for (int k = 0; k < len; k++) {
            int v = Math.min(m.n - 1, k * skip);
            if (k >= core - 1) v = m.n - 1;
            float width;
            if (k < core) {
                i[k] = oi + (m.r[v] + 0.5f) * px;
                j[k] = oj + (m.c[v] + 0.5f) * px;
                width = growth.width(id, v);
            } else {
                // on into the sea: opening, and fading into the sea's bed
                int a = Math.max(0, core - 1 - Math.max(1, Math.round(1.5f * w0 / (skip * step))));
                float dr = i[core - 1] - i[a], dc = j[core - 1] - j[a], l = (float) Math.hypot(dr, dc) + 1e-6f;
                float far = (k - core + 1) * 0.7f * 2f * hw[core - 1] / RES;
                i[k] = i[core - 1] + far * dr / l;
                j[k] = j[core - 1] + far * dc / l;
                width = 2f * hw[core - 1] * (1f + 0.12f * (k - core + 1));
            }
            hw[k] = 0.5f * width;
            q[k] = share;
            depth[k] = HydroNetwork.depth(share);
            detail[k] = 1f;
            bank[k] = 15f;
            lim[k] = hw[k] + bank[k];
            cut[k] = 1e6f;
            if (k > 0) along[k] = along[k - 1] + (float) Math.hypot(i[k] - i[k - 1], j[k] - j[k - 1]) * RES;
            if (k == core - 1) total = along[k];
            if (v < m.given && k < core) level[k] = Math.max(0f, levelLeft(left - v, all));
        }
        for (int k = 0; k < len; k++) {
            int v = k >= core - 1 ? m.n - 1 : k * skip;
            if (!(v < m.given && k < core)) level[k] = m.given >= 2 ? 0f : from * Math.max(0f, 1f - along[k] / fall(from, w0));
            // (never rising, whatever way its two stretches meet)
            if (k > 0) level[k] = Math.min(level[k], level[k - 1]);
            if (out > 0) {
                // the channel cuts less and less into the sea's bed as it opens
                float u = (along[k] - (total - 2f * w0)) / Math.max(1f, along[len - 1] - total + 2f * w0);
                if (u > 0f) cut[k] = SEA_CUT * 2f * Math.max(0f, 1f - u);
                if (u > 0f) depth[k] *= 1f - 0.5f * Math.min(1f, u);
            }
        }
        if (id == 0 && head > 0) {
            // eased from the river's own width at the head
            float ratio = river.halfWidth[head] / Math.max(1f, hw[0]), deep = river.depth[head] / Math.max(0.1f, depth[0]);
            for (int k = 0; k < len; k++) {
                float u = Math.min(1f, along[k] / (5f * w0));
                hw[k] *= ratio + (1f - ratio) * u;
                depth[k] *= deep + (1f - deep) * u;
                lim[k] = hw[k] + bank[k];
            }
        }
        RiverRouter.Reach o = new RiverRouter.Reach(i, j, level, hw, depth, bank, lim, m.mouth, along, turns(i, j), new float[len], detail);
        o.discharge = q;
        o.plain = new float[len];
        o.side = new float[len];
        Arrays.fill(o.side, 0.1f);
        o.fill = new float[len];
        o.cut = cut;
        o.kind = ARM;
        return o;
    }

    /** {@link RiverRouter.Reach#kind} of a delta's arm. */
    public static final int ARM = 6;

    /** Curvature (1/m) of a course, over a few vertices. */
    private static float[] turns(float[] i, float[] j) {
        int m = i.length;
        float[] raw = new float[m], out = new float[m];
        for (int k = 1; k + 1 < m; k++) {
            float ai = i[k] - i[k - 1], aj = j[k] - j[k - 1], bi = i[k + 1] - i[k], bj = j[k + 1] - j[k];
            float la = (float) Math.hypot(ai, aj), lb = (float) Math.hypot(bi, bj);
            if (la < 1e-6f || lb < 1e-6f) continue;
            raw[k] = (ai * bj - aj * bi) / (la * lb) / (0.5f * (la + lb) * RES);
        }
        for (int k = 0; k < m; k++) {
            float sum = 0f, ws = 0f;
            for (int d = -2; d <= 2; d++) {
                if (k + d < 0 || k + d >= m) continue;
                float w = 3f - Math.abs(d);
                sum += w * raw[k + d];
                ws += w;
            }
            out[k] = sum / ws;
        }
        return out;
    }

    // ------------------------------------------------------------------ the cells' rivers

    /** The rivers of a cell with this delta's arms, given those before it. */
    public RiverRouter.CellRivers join(RiverRouter.CellRivers b) {
        int cells = HydroNetwork.CELL;
        float i0 = b.ci * cells, j0 = b.cj * cells;
        if (!touches(i0, j0, i0 + cells, j0 + cells)) return b;
        List<RiverRouter.Reach> list = new ArrayList<>();
        boolean home = b.ci == ci && b.cj == cj;
        for (RiverRouter.Reach r : b.reaches) {
            if (home && r == river) {
                if (head >= 2) list.add(part(r, head + 1, false));
                continue;
            }
            // (what led the river on from its old mouth into the sea)
            if (home && r.mouth && Math.hypot(r.i[0] - mouthI, r.j[0] - mouthJ) < 1.5f) continue;
            RiverRouter.Reach c = clipped(r, i0, j0);
            if (c != null) list.add(c);
        }
        for (RiverRouter.Reach a : arms) {
            if (a.maxI < i0 || a.maxJ < j0 || a.minI > i0 + cells || a.minJ > j0 + cells) continue;
            list.add(a);
        }
        RiverRouter.CellRivers o = new RiverRouter.CellRivers(b.ci, b.cj, list, b.lakes, b.pondRise, b.info);
        o.gorges = b.gorges;
        o.turns = b.turns;
        o.notes.append(b.notes).append(String.format(" [delta of cell %d,%d: %.0f m3/s, %d arms, %.0f years]", ci, cj, q, arms.size(), growth.years));
        return o;
    }

    /** The first {@code m} vertices of a reach. */
    private static RiverRouter.Reach part(RiverRouter.Reach r, int m, boolean junction) {
        RiverRouter.Reach o = new RiverRouter.Reach(cut(r.i, m), cut(r.j, m), cut(r.level, m), cut(r.halfWidth, m), cut(r.depth, m), cut(r.bank, m),
                cut(r.reachLimit, m), false, cut(r.along, m), cut(r.curvature, m), cut(r.braid, m), cut(r.detail, m));
        o.junction = junction;
        o.discharge = cut(r.discharge, m);
        o.floor = cut(r.floor, m);
        o.plain = cut(r.plain, m);
        o.fill = cut(r.fill, m);
        o.side = cut(r.side, m);
        o.cut = cut(r.cut, m);
        o.kind = r.kind;
        o.oxbowAge = r.oxbowAge;
        o.meandered = r.meandered;
        return o;
    }

    private static float[] cut(float[] a, int m) {
        return a == null ? null : Arrays.copyOf(a, m);
    }

    /**
     * Another river of a cell the delta reaches into: it ends in the first arm it meets; and where its old mouth now lies
     * on the delta's land, it runs on as a creek to the nearest arm or the sea.
     */
    private RiverRouter.Reach clipped(RiverRouter.Reach r, float i0, float j0) {
        if (r.maxI < oi || r.maxJ < oj || r.minI > oi + n * px || r.minJ > oj + n * px) return r;
        int n = r.n;
        for (int k = 0; k < n; k++) {
            if (!inArm(r.i[k], r.j[k])) continue;
            if (k >= n - 2) return r;       // (it ends there anyway)
            if (k < 1) return null;
            return part(r, k + 1, true);
        }
        if (!r.mouth) return r;
        float e = at(shore, r.i[n - 1], r.j[n - 1]);
        if (e < 40f) return r;
        // down the grid to water
        if (down == null) down = drains();
        int a = Math.max(0, Math.min(this.n - 1, (int) ((r.i[n - 1] - oi) / px))), b = Math.max(0, Math.min(this.n - 1, (int) ((r.j[n - 1] - oj) / px)));
        int x = a * this.n + b;
        float[] ci = new float[64], cj = new float[64];
        int m = 0;
        float lo = 3f, hi = HydroNetwork.CELL - 3f;
        while (down[x] >= 0 && m < 64) {
            x = down[x];
            float i = oi + (x / this.n + 0.5f) * px, j = oj + (x % this.n + 0.5f) * px;
            if (i - i0 < lo || j - j0 < lo || i - i0 > hi || j - j0 > hi) break;   // (it stays in its cell, and ends in the marsh there)
            ci[m] = i;
            cj[m++] = j;
            if (inArm(i, j)) break;
        }
        if (m == 0) return r;
        int len = n + 2 * m;
        float[] i = Arrays.copyOf(r.i, len), j = Arrays.copyOf(r.j, len);
        float pi = r.i[n - 1], pj = r.j[n - 1];
        for (int k = 0; k < m; k++) {
            // (rounded: through the middles between the grid's cells)
            i[n + 2 * k] = 0.5f * (pi + ci[k]);
            j[n + 2 * k] = 0.5f * (pj + cj[k]);
            float ni = k + 1 < m ? ci[k + 1] : ci[k], nj = k + 1 < m ? cj[k + 1] : cj[k];
            i[n + 2 * k + 1] = 0.25f * pi + 0.5f * ci[k] + 0.25f * ni;
            j[n + 2 * k + 1] = 0.25f * pj + 0.5f * cj[k] + 0.25f * nj;
            pi = ci[k];
            pj = cj[k];
        }
        float[] along = Arrays.copyOf(r.along, len);
        for (int k = n; k < len; k++) along[k] = along[k - 1] + (float) Math.hypot(i[k] - i[k - 1], j[k] - j[k - 1]) * RES;
        RiverRouter.Reach o = new RiverRouter.Reach(i, j, Arrays.copyOf(r.level, len), held(r.halfWidth, n, len), held(r.depth, n, len), held(r.bank, n, len),
                held(r.reachLimit, n, len), true, along, Arrays.copyOf(r.curvature, len), Arrays.copyOf(r.braid, len), held(r.detail, n, len));
        o.discharge = held(r.discharge, n, len);
        o.floor = held(r.floor, n, len);
        o.plain = held(r.plain, n, len);
        o.fill = held(r.fill, n, len);
        o.side = held(r.side, n, len);
        o.cut = held(r.cut, n, len);
        if (o.cut != null) Arrays.fill(o.cut, Math.max(0, n - 6), len, 20f);
        o.kind = r.kind;
        o.meandered = r.meandered;
        return o;
    }

    /** An array with its value at {@code n - 1} held on to {@code len}. */
    private static float[] held(float[] a, int n, int len) {
        if (a == null) return null;
        float[] o = Arrays.copyOf(a, len);
        Arrays.fill(o, n, len, a[n - 1]);
        return o;
    }

    private boolean inArm(float i, float j) {
        for (RiverRouter.Reach a : arms) {
            if (i < a.minI || j < a.minJ || i > a.maxI || j > a.maxJ) continue;
            for (int k = 0; k + 1 < a.n; k++) {
                float di = a.i[k + 1] - a.i[k], dj = a.j[k + 1] - a.j[k], l2 = di * di + dj * dj;
                float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((i - a.i[k]) * di + (j - a.j[k]) * dj) / l2)) : 0f;
                float qi = a.i[k] + t * di - i, qj = a.j[k] + t * dj - j, hw = Math.min(a.halfWidth[k], a.halfWidth[k + 1]) / RES;
                if (qi * qi + qj * qj < hw * hw) return true;
            }
        }
        return false;
    }

    /** For each cell of land the neighbour nearer to water. */
    private int[] drains() {
        int nn = n * n;
        int[] to = new int[nn], queue = new int[nn];
        Arrays.fill(to, -2);
        int head = 0, tail = 0;
        for (int x = 0; x < nn; x++) {
            int r = x / n, c = x % n;
            if (growth.land[x] <= 0.5f || inArm(oi + (r + 0.5f) * px, oj + (c + 0.5f) * px)) {
                to[x] = -1;
                queue[tail++] = x;
            }
        }
        while (head < tail) {
            int x = queue[head++], r = x / n, c = x % n;
            for (int d = 0; d < 8; d++) {
                int rr = r + HydroNetwork.DI[d], cc = c + HydroNetwork.DJ[d];
                if (rr < 0 || cc < 0 || rr >= n || cc >= n || to[rr * n + cc] != -2) continue;
                to[rr * n + cc] = x;
                queue[tail++] = rr * n + cc;
            }
        }
        return to;
    }
}
