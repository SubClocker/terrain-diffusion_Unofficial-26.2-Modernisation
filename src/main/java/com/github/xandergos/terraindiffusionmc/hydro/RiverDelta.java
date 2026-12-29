package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldDeltas;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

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
    /** The native pixel the positions of the river and of its arms are counted from, as those of its cell ({@link RiverRouter#origin}: 0 at scales 1 to 8); and the grid's corner counted from there. */
    private final int fi, fj, li, lj;
    public final float px;
    public final int n;
    public final DeltaGrowth growth;
    /** Signed distance (m) to the shore as it is now (positive on land), and from the land the river has built (positive outside). */
    public final float[] shore, away;
    /** When the ground became land, 0 (as old as the coast) to 1 (now), smoothed; and how often its beaches double, see {@link #RIDGE_M}. */
    public final float[] age, ridges;
    /** How open to the waves the ground lay when it became land (0 to 1), smoothed. */
    public final float[] open;
    /** Way (m) between one beach ridge and the next that the ridges keep to, whether the shore ran on fast or slowly. */
    public static final float RIDGE_M = 230f;
    /** Furthest the delta reaches from the old mouth (m), as planned; discharge (m^3/s). */
    public final float radius, q;
    /** Position of the old mouth, counted as the river's. */
    public final float mouthI, mouthJ;
    /** The river it grew from (as laid before it), and the vertex where its delta begins. */
    final RiverRouter.Reach river;
    /** The same as wide as its water makes it ({@link #unopened}). */
    private RiverRouter.Reach laid;
    /** Whether it has the later form ({@link WorldDeltas#BENDS}): the river's last way to the first fork in bends, and brooks that wind. */
    private final boolean bends;
    /** Whether its river widens only behind its cell's edge ({@link RiverRouter#openings}), and the brooks that ended in the wider river run on to the one that is there. */
    private final boolean later;
    final int head;
    /** The arms, each from its fork to its end, counted as the river. */
    public final List<RiverRouter.Reach> arms = new ArrayList<>();
    /** The river's last stretch above the head and the arms, from the grid's corner: native {@code i, j}, half width (m) and level (m) of each segment's ends. */
    public final float[] lines;
    public final int nLines;

    /**
     * Arms that silted up, on the older plain: {@code i, j, i, j} native from the grid's corner, half width (m), how open (0 to 1) at both
     * ends of each segment, where a long bent lake is left, and how much of the bed is still marsh there: all of it beside the lake (1), none at
     * the ends of the course (0), which the mud of the younger arms has covered.
     */
    public final float[] olds;
    /** Numbers of a segment in {@link #olds}. */
    public static final int OLD_NUMBERS = 9;
    /** Most lakes of this kind in a delta; youngest ground (as {@link #age}) they lie on; longest (channel widths). */
    private static final int OLD_LAKES = 4;
    private static final float OLD_AGE = 0.62f, OLD_LONG = 16f;
    private final long seed;
    /** Where rivers end on the way to the sea, by the grid: the cell a creek runs to from each cell, -1 in water. */
    private int[] down;

    /** The delta of the river {@code r} of cell (ci, cj) from its vertex {@code head} on, as it has grown on its grid, whose corner is at (li, lj), counted as the river's places are; {@code form}: {@link WorldDeltas}. */
    public RiverDelta(int ci, int cj, int li, int lj, RiverRouter.Reach r, int head, float radius, DeltaGrowth grown, int form) {
        DeltaGrowth.Site s = grown.s;
        this.ci = ci;
        this.cj = cj;
        fi = RiverRouter.origin(ci);
        fj = RiverRouter.origin(cj);
        this.li = li;
        this.lj = lj;
        oi = fi + li;
        oj = fj + lj;
        this.px = s.dx / RES;
        this.n = s.n;
        this.river = r;
        bends = form >= WorldDeltas.BENDS;
        later = WorldBrooks.mouths() || form >= WorldDeltas.MOUTHS;
        laid = unopened(r, later);
        this.radius = radius;
        this.q = s.q;
        this.seed = s.seed;
        this.mouthI = r.i[r.n - 1];
        this.mouthJ = r.j[r.n - 1];
        growth = grown;
        float[] f = new float[n * n];
        for (int x = 0; x < f.length; x++) f[x] = growth.land[x] - 0.5f;
        shore = DeltaGrowth.distance(f, n, 60f);
        for (int x = 0; x < f.length; x++) f[x] = growth.before[x] + 0.25f - growth.land[x];
        away = DeltaGrowth.distance(f, n, 60f);
        for (int x = 0; x < f.length; x++) {
            shore[x] *= s.dx;
            away[x] *= s.dx;
        }
        age = land(growth.born, 1f);
        open = land(growth.open, 1f);
        ridges = ridges(s.dx);
        build(s, head);
        this.head = bends ? bend(head) : head;
        head = this.head;
        int m = 0;
        for (RiverRouter.Reach a : arms) m += a.n - 1;
        // (where the river bends on its way to the first fork it has more points above it than it was given)
        float[] l = new float[8 * (m + Math.max(r.n, head))];
        int k = 0;
        for (int v = 1; v <= head; v++) k = line(l, k, laid, v);
        for (RiverRouter.Reach a : arms) for (int v = 1; v < a.n; v++) k = line(l, k, a, v);
        lines = l;
        nLines = k;
        olds = olds(s.dx);
        growth.trim();
    }

    /** A field of the land, carried on into the water beside it ({@code far} further out), and smoothed once. */
    private float[] land(float[] f, float far) {
        float[] a = new float[n * n], o = new float[n * n];
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                int x = r * n + c;
                a[x] = f[x];
                if (growth.born[x] <= 1f) continue;
                float sum = 0f, ws = 0f;
                for (int d = 0; d < 8; d++) {
                    int rr = r + HydroNetwork.DI[d], cc = c + HydroNetwork.DJ[d];
                    if (rr < 0 || cc < 0 || rr >= n || cc >= n || growth.born[rr * n + cc] > 1f) continue;
                    sum += f[rr * n + cc];
                    ws++;
                }
                a[x] = ws > 0f ? sum / ws : far;
            }
        smooth(a, o);
        return o;
    }

    /** One pass of a 3 x 3 binomial mean of {@code a} into {@code o}. */
    private void smooth(float[] a, float[] o) {
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                float sum = 0f;
                for (int d = -1; d <= 1; d++)
                    for (int e = -1; e <= 1; e++) {
                        int rr = Math.max(0, Math.min(n - 1, r + d)), cc = Math.max(0, Math.min(n - 1, c + e));
                        sum += a[rr * n + cc] * (2 - Math.abs(d)) * (2 - Math.abs(e));
                    }
                o[r * n + c] = sum / 16f;
            }
    }

    /**
     * The beach ridges of a shore the waves rule are its old shorelines. Where it ran on fast a ridge stands for little time, where it
     * crept for much: this is the binary logarithm of the number of ridges per unit of {@link #age} that keeps them {@link #RIDGE_M} apart.
     */
    private float[] ridges(float dx) {
        float[] a = new float[n * n], o = new float[n * n];
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                int u = Math.max(0, r - 1), d = Math.min(n - 1, r + 1), l = Math.max(0, c - 1), e = Math.min(n - 1, c + 1);
                float gr = (age[d * n + c] - age[u * n + c]) / (d - u), gc = (age[r * n + e] - age[r * n + l]) / (e - l);
                double per = Math.hypot(gr, gc) / dx * RIDGE_M;
                a[r * n + c] = (float) Math.max(0.0, Math.min(10.0, -Math.log(Math.max(per, 1e-4)) / Math.log(2.0)));
            }
        smooth(a, o);
        smooth(o, a);
        return a;
    }

    private float[] olds(float dx) {
        List<Integer> dead = new ArrayList<>();
        for (int a = 0; a < growth.arms.size(); a++) if (growth.arms.get(a).dead && growth.arms.get(a).was > 0f) dead.add(a);
        dead.sort((a, b) -> growth.arms.get(a).n != growth.arms.get(b).n ? growth.arms.get(b).n - growth.arms.get(a).n : a - b);
        List<float[]> out = new ArrayList<>();
        int lakes = 0, most = Math.min(OLD_LAKES, 1 + (int) (radius / 2500f));
        for (int a : dead) {
            if (lakes >= most) break;
            DeltaGrowth.Arm m = growth.arms.get(a);
            float w = Math.max(25f, 0.8f * HydroNetwork.width(m.was * q)), step = 0.25f * dx;
            // the longest stretch on ground old enough, away from the shore, the river and its arms
            int from = -1, best = 0, bestFrom = 0;
            for (int k = Math.max(0, m.given); k <= m.n; k++) {
                boolean good = false;
                if (k < m.n) {
                    float i = (m.r[k] + 0.5f) * px, j = (m.c[k] + 0.5f) * px;
                    good = at(age, i, j) <= OLD_AGE && at(shore, i, j) > 150f + w && clear(i, j, 60f + w);
                }
                if (good && from < 0) from = k;
                if (!good && from >= 0) {
                    if (k - from > best) {
                        best = k - from;
                        bestFrom = from;
                    }
                    from = -1;
                }
            }
            if (best * step < 7f * w) continue;
            lakes++;
            // open in the middle, silted up towards both ends
            float half = Math.min(0.5f * OLD_LONG * w, 0.36f * best * step), mid = 0.5f * best * step;
            int skip = Math.max(1, Math.round(0.5f * w / step)), many = (best - 1) / skip + 1;
            float[] i = new float[many], j = new float[many];
            for (int k = 0; k < many; k++) {
                int v = bestFrom + k * skip, b = Math.max(0, v - 2 * skip), e = Math.min(m.n - 1, v + 2 * skip);
                float di = m.r[e] - m.r[b], dj = m.c[e] - m.c[b], l = (float) Math.hypot(di, dj) + 1e-6f, s = k * skip * step;
                // (winding as a river of its width does, one bend in some eleven widths, and straight at its ends)
                float side = 0.5f * w * (float) Math.sin(6.2832f * s / (11f * w) + 2.4f * a) * smooth(Math.min(s, best * step - s) / (3f * w)) / RES;
                i[k] = (m.r[v] + 0.5f) * px - side * dj / l;
                j[k] = (m.c[v] + 0.5f) * px + side * di / l;
            }
            for (int k = 0; k + 1 < many; k++) {
                float s = k * skip * step, t = s + skip * step;
                out.add(new float[]{i[k], j[k], i[k + 1], j[k + 1], 0.5f * w, smooth((half - Math.abs(s - mid)) / (0.35f * half)),
                        smooth((half - Math.abs(t - mid)) / (0.35f * half)), marshAt(s, mid, half), marshAt(t, mid, half)});
            }
        }
        float[] o = new float[OLD_NUMBERS * out.size()];
        for (int k = 0; k < out.size(); k++) System.arraycopy(out.get(k), 0, o, OLD_NUMBERS * k, OLD_NUMBERS);
        return o;
    }

    /** How much of an old arm's bed is marsh, a way {@code s} from one end of a course of {@code 2 mid} with a lake of {@code 2 half} in its middle. */
    private static float marshAt(float s, float mid, float half) {
        return Math.max(0f, Math.min(1f, (mid - Math.abs(s - mid)) / Math.max(1f, mid - half)));
    }

    private static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    /** Whether (i, j) from the corner lies further than {@code m} metres from the edge of the river and its arms. */
    private boolean clear(float i, float j, float m) {
        for (int s = 0; s < nLines; s++) {
            int o = 8 * s;
            float di = lines[o + 2] - lines[o], dj = lines[o + 3] - lines[o + 1], l2 = di * di + dj * dj;
            float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((i - lines[o]) * di + (j - lines[o + 1]) * dj) / l2)) : 0f;
            float qi = lines[o] + t * di - i, qj = lines[o + 1] + t * dj - j, r = (m + Math.max(lines[o + 4], lines[o + 5])) / RES;
            if (qi * qi + qj * qj < r * r) return false;
        }
        return true;
    }

    private int line(float[] l, int k, RiverRouter.Reach r, int v) {
        int o = 8 * k;
        l[o] = r.i[v - 1] - li;
        l[o + 1] = r.j[v - 1] - lj;
        l[o + 2] = r.i[v] - li;
        l[o + 3] = r.j[v] - lj;
        l[o + 4] = r.halfWidth[v - 1];
        l[o + 5] = r.halfWidth[v];
        l[o + 6] = r.level[v - 1];
        l[o + 7] = r.level[v];
        return k + 1;
    }

    /** Whether it may change ground or water in native rows i0..i1, columns j0..j1. */
    public boolean touches(int i0, int j0, int i1, int j1) {
        return i1 - oi > 0 && i0 - oi < n * px && j1 - oj > 0 && j0 - oj < n * px;
    }

    /** A field of the grid at (i, j) native pixels from its corner, smoothly between its cells' centres (Catmull-Rom). */
    public float at(float[] f, float i, float j) {
        float r = Math.max(1f, Math.min(n - 2.001f, i / px - 0.5f)), c = Math.max(1f, Math.min(n - 2.001f, j / px - 0.5f));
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

    private void build(DeltaGrowth.Site s, int head) {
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
            RiverRouter.Reach r = reach(s, a, m, first[a], all, head);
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

    private RiverRouter.Reach reach(DeltaGrowth.Site s, int id, DeltaGrowth.Arm m, float from, float all, int head) {
        float step = 0.25f * s.dx;
        float w0 = growth.width(id, 0);
        int skip = Math.max(1, Math.round(Math.max(25f, 0.3f * w0) / step));
        int core = 1;
        for (int k = skip; k < m.n - 1; k += skip) core++;
        core++;
        int out = m.mouth ? OUT : 0, len = core + out;
        float[] i = new float[len], j = new float[len], level = new float[len], hw = new float[len], depth = new float[len], q = new float[len],
                bank = new float[len], lim = new float[len], along = new float[len], detail = new float[len], cut = new float[len], islands = new float[len];
        float share = m.share * s.q, left = m.given >= 2 ? givenLeft(id) + m.given - 1 : 0f;
        float total = 0f;
        for (int k = 0; k < len; k++) {
            int v = Math.min(m.n - 1, k * skip);
            if (k >= core - 1) v = m.n - 1;
            float width;
            if (k < core) {
                i[k] = li + (m.r[v] + 0.5f) * px;
                j[k] = lj + (m.c[v] + 0.5f) * px;
                width = growth.width(id, v);
            } else {
                // on into the sea: opening, and fading into the sea's bed
                int a = Math.max(0, core - 1 - Math.max(1, Math.round(1.5f * w0 / (skip * step))));
                float dr = i[core - 1] - i[a], dc = j[core - 1] - j[a], l = (float) Math.hypot(dr, dc) + 1e-6f;
                float far = (k - core + 1) * Math.min(150f, 0.7f * 2f * hw[core - 1]) / RES;
                i[k] = i[core - 1] + far * dr / l;
                j[k] = j[core - 1] + far * dc / l;
                width = 2f * hw[core - 1] * (1f + 0.12f * (k - core + 1));
            }
            hw[k] = 0.5f * width;
            q[k] = share;
            // where the tide has opened an arm wide, long islands lie along the stream in it
            islands[k] = k >= core ? 0f : 0.9f * Math.max(0f, Math.min(1f, (width / HydroNetwork.width(Math.max(1f, share)) - 1.7f) / 2f));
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
            float ratio = laid.halfWidth[head] / Math.max(1f, hw[0]), deep = laid.depth[head] / Math.max(0.1f, depth[0]);
            for (int k = 0; k < len; k++) {
                float u = Math.min(1f, along[k] / (5f * w0));
                hw[k] *= ratio + (1f - ratio) * u;
                depth[k] *= deep + (1f - deep) * u;
                lim[k] = hw[k] + bank[k];
            }
        }
        RiverRouter.Reach o = new RiverRouter.Reach(i, j, level, hw, depth, bank, lim, m.mouth, along, turns(i, j), islands, detail);
        o.discharge = q;
        o.plain = new float[len];
        o.side = new float[len];
        Arrays.fill(o.side, 0.1f);
        o.fill = new float[len];
        o.cut = cut;
        o.kind = ARM;
        return o;
    }

    /**
     * The river's way from the cell's edge to the first fork, bent as a river of its size bends. The router lays it straight for some way
     * behind the edge, so that both cells meet, and from there in straight stretches between points far apart; that is mended where a river
     * runs through a cell, but not on this short piece. Its course becomes a running mean of itself over about its width: no corner is left,
     * and it still leaves the edge and comes to the fork where it did, and at the edge in the same direction.
     *
     * @return the vertex of {@link #laid} at the delta's head, for it has more of them now
     */
    private int bend(int head) {
        RiverRouter.Reach t = arms.isEmpty() || growth.arms.get(0).dead || growth.arms.get(0).share <= 0f || growth.arms.get(0).n < 3 ? null : arms.get(0);
        if (t == null || laid.n < 2) return head;
        int core = t.n - (growth.arms.get(0).mouth ? OUT : 0);
        float w = 2f * laid.halfWidth[head], above = laid.along[head] - laid.along[0], end = above + Math.min(t.along[core - 1], 3f * w);
        if (end < w) return head;
        // both stretches as one course, with a point every so often
        int m = head + core;
        float[] i = new float[m], j = new float[m], s = new float[m];
        for (int k = 0; k < m; k++) {
            RiverRouter.Reach o = k <= head ? laid : t;
            int v = k <= head ? k : k - head;
            i[k] = o.i[v];
            j[k] = o.j[v];
            s[k] = k <= head ? laid.along[k] - laid.along[0] : above + t.along[v];
        }
        int many = Math.max(12, Math.round(end / Math.max(10f, w / 12f)));
        float step = end / many, sigma = BEND * w / step;
        int far = (int) Math.ceil(2.5f * sigma);
        float[] y = new float[many + 1 + 2 * far], x = new float[y.length];
        for (int k = 0; k < y.length; k++) {
            // (beyond its ends it goes on straight)
            float at = (k - far) * step;
            int v = 1;
            while (v < m - 1 && s[v] < at) v++;
            float f = (at - s[v - 1]) / Math.max(1e-3f, s[v] - s[v - 1]);
            y[k] = i[v - 1] + f * (i[v] - i[v - 1]);
            x[k] = j[v - 1] + f * (j[v] - j[v - 1]);
        }
        float[] di = new float[many + 1], dj = new float[many + 1];
        for (int k = 0; k <= many; k++) {
            float sum = 0f, a = 0f, b = 0f;
            for (int u = -far; u <= far; u++) {
                float g = (float) Math.exp(-0.5f * u * u / (sigma * sigma));
                sum += g;
                a += g * y[k + far + u];
                b += g * x[k + far + u];
            }
            float ease = smooth(k * step / w) * smooth((end - k * step) / w);
            di[k] = ease * (a / sum - y[k + far]);
            dj[k] = ease * (b / sum - x[k + far]);
        }
        // the river above the head, with more points; and the first arm
        int more = head < 1 ? 1 : Math.max(head + 1, 1 + Math.round(above / Math.max(25f, 0.25f * w)));
        if (head >= 1) {
            float[] at = new float[more + laid.n - head - 1];
            for (int k = 0; k < at.length; k++) at[k] = k < more ? laid.along[0] + above * k / (more - 1f) : laid.along[head + 1 + k - more];
            laid = moved(laid, at, laid.along[0], step, di, dj);
        }
        arms.set(0, moved(t, t.along, -above, step, di, dj));
        return more - 1;
    }

    /** Over how many of its widths (as a standard deviation) the river's course above the first fork is a mean. */
    private static final float BEND = 0.8f;

    /** A reach with vertices at these places along it, moved by {@code di, dj}, which are given every {@code step} metres from the place {@code from} on. */
    private static RiverRouter.Reach moved(RiverRouter.Reach r, float[] at, float from, float step, float[] di, float[] dj) {
        RiverRouter.Reach o = at(r, at);
        for (int k = 0; k < at.length; k++) {
            float t = (at[k] - from) / step;
            if (t < 0f || t >= di.length - 1) continue;
            int v = (int) t;
            o.i[k] += di[v] + (t - v) * (di[v + 1] - di[v]);
            o.j[k] += dj[v] + (t - v) * (dj[v + 1] - dj[v]);
        }
        return again(o);
    }

    /** A reach with vertices at these places along it (m, rising). */
    private static RiverRouter.Reach at(RiverRouter.Reach r, float[] at) {
        RiverRouter.Reach o = new RiverRouter.Reach(at(r, r.i, at), at(r, r.j, at), at(r, r.level, at), at(r, r.halfWidth, at), at(r, r.depth, at), at(r, r.bank, at),
                at(r, r.reachLimit, at), r.mouth, at(r, r.along, at), at(r, r.curvature, at), at(r, r.braid, at), at(r, r.detail, at));
        o.junction = r.junction;
        o.discharge = at(r, r.discharge, at);
        o.floor = at(r, r.floor, at);
        o.plain = at(r, r.plain, at);
        o.fill = at(r, r.fill, at);
        o.side = at(r, r.side, at);
        o.cut = at(r, r.cut, at);
        o.kind = r.kind;
        o.oxbowAge = r.oxbowAge;
        o.meandered = r.meandered;
        return o;
    }

    private static float[] at(RiverRouter.Reach r, float[] a, float[] at) {
        if (a == null) return null;
        float[] o = new float[at.length];
        for (int k = 0, v = 1; k < at.length; k++) {
            while (v < r.n - 1 && r.along[v] < at[k]) v++;
            float l = r.along[v] - r.along[v - 1], t = l > 0f ? Math.max(0f, Math.min(1f, (at[k] - r.along[v - 1]) / l)) : 0f;
            o[k] = t == 0f ? a[v - 1] : t == 1f ? a[v] : a[v - 1] + t * (a[v] - a[v - 1]);
        }
        return o;
    }

    /** A reach whose vertices were moved, with its length, bends and bounds reckoned again. */
    private static RiverRouter.Reach again(RiverRouter.Reach r) {
        for (int k = 1; k < r.n; k++) r.along[k] = r.along[k - 1] + (float) Math.hypot(r.i[k] - r.i[k - 1], r.j[k] - r.j[k - 1]) * RES;
        float[] turns = turns(r.i, r.j);
        for (int k = 0; k < r.n; k++) r.curvature[k] = turns[k] * r.detail[k];
        return r.with(r.halfWidth, r.depth, r.bank, r.plain);
    }

    /** {@link RiverRouter.Reach#kind} of a delta's arm. */
    public static final int ARM = 6;
    /** Vertices by which an arm that reaches the coast goes on into the sea. */
    public static final int OUT = 4;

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
    public RiverRouter.CellRivers join(RiverRouter.CellRivers cell) {
        int cells = HydroNetwork.CELL;
        if (!touches(cell.ci * cells, cell.cj * cells, (cell.ci + 1) * cells, (cell.cj + 1) * cells)) return cell;
        // (a cell may count its rivers from elsewhere than the mouth's cell does: put side by side here, and put back below)
        RiverRouter.CellRivers b = cell.from(fi, fj);
        int i0 = b.ci * cells - fi, j0 = b.cj * cells - fj, bi = fi - cell.oi, bj = fj - cell.oj;
        List<RiverRouter.Reach> list = new ArrayList<>();
        boolean home = b.ci == ci && b.cj == cj;
        boolean[] used = new boolean[n * n];   // by the creeks of this cell
        List<RiverRouter.Reach> creeks = new ArrayList<>();
        for (int k = 0; k < b.reaches.size(); k++) {
            RiverRouter.Reach r = b.reaches.get(k);
            if (home && same(r)) {
                if (head >= 1) list.add(part(laid, head + 1, false).moved(bi, bj));
                continue;
            }
            // (what led the river on from its old mouth into the sea)
            if (home && r.mouth && Math.hypot(r.i[0] - mouthI, r.j[0] - mouthJ) < 1.5f) continue;
            int before = creeks.size();
            RiverRouter.Reach c = clipped(r, i0, j0, used, b.reaches, creeks);
            if (c != null && later && (home || r.mouth)) {
                List<RiverRouter.Reach> others = new ArrayList<>(b.reaches);
                others.remove(k);
                // (in the cells round the mouth's own only what found no way on, for it would have had to leave its cell)
                List<RiverRouter.Reach> own = creeks.subList(before, creeks.size()), rest = creeks.subList(0, before);
                if (home || !meets(c, others) && !meets(c, rest)) {
                    RiverRouter.Reach on = reaching(c, i0, j0, home, others, new ArrayList<>(rest));
                    if (on != c) {
                        own.clear();
                        creeks.add(on);
                    }
                    c = on;
                }
            }
            if (c != null) list.add(c == r ? cell.reaches.get(k) : c.moved(bi, bj));
        }
        for (RiverRouter.Reach a : arms) {
            if (a.maxI < i0 || a.maxJ < j0 || a.minI > i0 + cells || a.minJ > j0 + cells) continue;
            list.add(a.moved(bi, bj));
        }
        RiverRouter.CellRivers o = new RiverRouter.CellRivers(cell.ci, cell.cj, list, cell.lakes, cell.pondRise, cell.info);
        o.gorges = cell.gorges;
        o.turns = cell.turns;
        o.notes.append(cell.notes).append(String.format(" [delta of cell %d,%d: %.0f m3/s, %d arms, %.0f years]", ci, cj, q, arms.size(), growth.years));
        return o;
    }

    /** Whether this is the delta's river, or the same laid once more (the router lets go of cells not asked for a while). */
    private boolean same(RiverRouter.Reach r) {
        return r == river || r.mouth && r.n == river.n && r.i[r.n - 1] == mouthI && r.j[r.n - 1] == mouthJ && r.i[0] == river.i[0] && r.j[0] == river.j[0];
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
    private RiverRouter.Reach clipped(RiverRouter.Reach r, float i0, float j0, boolean[] used, List<RiverRouter.Reach> beside, List<RiverRouter.Reach> creeks) {
        if (r.maxI < li || r.maxJ < lj || r.minI > li + n * px || r.minJ > lj + n * px) return r;
        int n = r.n;
        for (int k = 0; k < n; k++) {
            if (!inArm(r.i[k], r.j[k])) continue;
            if (k >= n - 2) return r;       // (it ends there anyway)
            if (k < 1) return null;
            return narrowed(part(r, k + 1, true), r.mouth);
        }
        if (!r.mouth) return r;
        float e = at(shore, r.i[n - 1] - li, r.j[n - 1] - lj);
        if (e < 40f) return r;
        // down the grid to water
        if (down == null) down = drains();
        int a = Math.max(0, Math.min(this.n - 1, (int) ((r.i[n - 1] - li) / px))), b = Math.max(0, Math.min(this.n - 1, (int) ((r.j[n - 1] - lj) / px)));
        int x = a * this.n + b;
        float[] ci = new float[64], cj = new float[64];
        int m = 0;
        float lo = 3f, hi = HydroNetwork.CELL - 3f;
        while (down[x] >= 0 && m < 64) {
            x = down[x];
            // (off the grid's straight lines; to the middle of the water it ends in)
            float off = down[x] >= 0 ? 0.7f : 0f;
            float i = li + (x / this.n + 0.5f + off * (chance(x, 41) - 0.5f)) * px;
            float j = lj + (x % this.n + 0.5f + off * (chance(x, 43) - 0.5f)) * px;
            if (i - i0 < lo || j - j0 < lo || i - i0 > hi || j - j0 > hi) break;   // (it stays in its cell, and ends in the marsh there)
            ci[m] = i;
            cj[m++] = j;
            // (one creek runs into the other)
            if (inArm(i, j) || used[x]) break;
            used[x] = true;
        }
        if (m == 0) return r;
        return ledOn(r, ci, cj, m, 0f, beside, creeks);
    }

    /**
     * A brook that ends beside the river or an arm, short of its water: its end was the bank of the river as it was, up to three times as
     * wide towards its mouth, or a shore that lies next to an arm now. It runs on into the water. In another cell than the mouth's
     * ({@code home}) the same goes for a large river that runs through that cell.
     */
    private RiverRouter.Reach reaching(RiverRouter.Reach r, float i0, float j0, boolean home, List<RiverRouter.Reach> beside, List<RiverRouter.Reach> creeks) {
        if (r.kind == RiverRouter.OXBOW || r.discharge == null || r.n < 2) return r;
        float i = r.i[r.n - 1], j = r.j[r.n - 1];
        float[] was = beside(river, river.n, i, j);
        float most = 3f * was[3];
        if (!home || was[0] > RES) {
            if (!r.mouth || i < li || j < lj || i > li + n * px || j > lj + n * px) return r;
            float e = at(shore, i - li, j - lj);   // (metres from there to water)
            if (e <= 0f) return r;
            most = 2f * e + RES;
        }
        float[] to = home && head >= 1 ? beside(laid, head + 1, i, j) : null;
        for (RiverRouter.Reach a : beside) {
            if (home || a.kind == RiverRouter.OXBOW || a.discharge == null || a.discharge[0] < RiverRouter.DELTA_MIN_Q) continue;
            float[] o = beside(a, a.n, i, j);
            if (to == null || o[0] < to[0]) to = o;
        }
        for (RiverRouter.Reach a : arms) {
            float[] o = beside(a, a.n, i, j);
            if (to == null || o[0] < to[0]) to = o;
        }
        if (to == null || to[0] <= 0f || to[0] > (home ? most : Math.min(most, 3f * to[3]))) return r;
        // half way from the bank to the river's middle
        float share = 0.5f * to[3] / (to[0] + to[3]), ti = to[1] + share * (i - to[1]), tj = to[2] + share * (j - to[2]), lo = 3f, hi = HydroNetwork.CELL - 3f;
        if (ti - i0 < lo || tj - j0 < lo || ti - i0 > hi || tj - j0 > hi) return r;
        int m = Math.max(1, Math.min(32, Math.round((to[0] + 0.5f * to[3]) / 60f)));
        float[] ci = new float[m], cj = new float[m];
        for (int k = 0; k < m; k++) {
            ci[k] = i + (k + 1f) / m * (ti - i);
            cj[k] = j + (k + 1f) / m * (tj - j);
        }
        return ledOn(r, ci, cj, m, Math.min(r.level[r.n - 1], to[4]), beside, creeks);
    }

    /** Whether a brook ends in one of these. */
    private static boolean meets(RiverRouter.Reach r, List<RiverRouter.Reach> others) {
        for (RiverRouter.Reach a : others) if (a != r && a.kind != RiverRouter.OXBOW && a.n > 1 && beside(a, a.n, r.i[r.n - 1], r.j[r.n - 1])[0] <= 0.5f * RES) return true;
        return false;
    }

    /** The nearest of a river's first {@code m} vertices' stretches to a place: metres from its bank (less than 0 in its water), the point of its middle, its half width and its level there. */
    private static float[] beside(RiverRouter.Reach r, int m, float i, float j) {
        float[] best = {Float.MAX_VALUE, 0f, 0f, 0f, 0f};
        for (int k = 0; k + 1 < m; k++) {
            float di = r.i[k + 1] - r.i[k], dj = r.j[k + 1] - r.j[k], l2 = di * di + dj * dj;
            float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((i - r.i[k]) * di + (j - r.j[k]) * dj) / l2)) : 0f;
            float pi = r.i[k] + t * di, pj = r.j[k] + t * dj, hw = r.halfWidth[k] + t * (r.halfWidth[k + 1] - r.halfWidth[k]);
            float d = (float) Math.hypot(pi - i, pj - j) * RES - hw;
            if (d < best[0]) best = new float[]{d, pi, pj, hw, r.level[k] + t * (r.level[k + 1] - r.level[k])};
        }
        return best;
    }

    /** A river of a cell that goes on from its end through the {@code m} points at (ci, cj), at this level (m). */
    private RiverRouter.Reach ledOn(RiverRouter.Reach r, float[] ci, float[] cj, int m, float level, List<RiverRouter.Reach> beside, List<RiverRouter.Reach> creeks) {
        int n = r.n, len = n + 2 * m;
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
        float[] levels = Arrays.copyOf(r.level, len);
        Arrays.fill(levels, n, len, level);
        RiverRouter.Reach o = new RiverRouter.Reach(i, j, levels, held(r.halfWidth, n, len), held(r.depth, n, len), held(r.bank, n, len),
                held(r.reachLimit, n, len), r.mouth, along, Arrays.copyOf(r.curvature, len), Arrays.copyOf(r.braid, len), held(r.detail, n, len));
        o.discharge = held(r.discharge, n, len);
        o.floor = held(r.floor, n, len);
        o.plain = held(r.plain, n, len);
        o.fill = held(r.fill, n, len);
        o.side = held(r.side, n, len);
        o.cut = held(r.cut, n, len);
        if (o.cut != null) Arrays.fill(o.cut, Math.max(0, n - 6), len, 20f);
        o.kind = r.kind;
        o.meandered = r.meandered;
        o.junction = r.junction && !r.mouth;
        if (bends) creeks.add(o = winding(o, n - 1, beside, r, creeks));
        return narrowed(o, r.mouth);
    }

    /**
     * A brook that runs on over the delta's land, from its vertex {@code from} on in the bends such a brook makes ({@link StreamBends}): the way
     * found down the grid is only its guide. It ends in the arm or the brook it ended in.
     */
    private RiverRouter.Reach winding(RiverRouter.Reach r, int from, List<RiverRouter.Reach> beside, RiverRouter.Reach self, List<RiverRouter.Reach> creeks) {
        // (a little of the brook above comes along, or a corner would stay at its old mouth)
        while (from > 1 && self.along[self.n - 1] - r.along[from] < 60f) from--;
        List<StreamBends.Course> all = new ArrayList<>();
        StreamBends.Course c = course(r, from, 1f);
        float[] guide = c.y.clone();
        guide[0] = r.along[from];
        for (int k = 1; k < c.n; k++) guide[k] = guide[k - 1] + (float) Math.hypot(c.y[k] - c.y[k - 1], c.x[k] - c.x[k - 1]);
        int x0 = Math.max(0, Math.min(n * n - 1, (int) ((r.i[from] - li) / px) * n + (int) ((r.j[from] - lj) / px)));
        c.dice = salt -> chance(x0, 0x5b1d + salt);
        all.add(c);
        float i0 = Float.MAX_VALUE, j0 = i0, i1 = -i0, j1 = -i0, room = 300f / RES;
        for (int k = from; k < r.n; k++) {
            i0 = Math.min(i0, r.i[k] - room);
            j0 = Math.min(j0, r.j[k] - room);
            i1 = Math.max(i1, r.i[k] + room);
            j1 = Math.max(j1, r.j[k] + room);
        }
        // (onto the middle of another brook of the new land, not just to its edge)
        for (RiverRouter.Reach a : creeks) if (a.maxI > i0 && a.maxJ > j0 && a.minI < i1 && a.minJ < j1) all.add(river(course(a, 0, 0.01f)));
        for (RiverRouter.Reach a : arms) if (a.maxI > i0 && a.maxJ > j0 && a.minI < i1 && a.minJ < j1) all.add(river(course(a, 0, 1f)));
        if (later && head >= 1) all.add(river(course(part(laid, head + 1, false), 0, 1f)));
        for (RiverRouter.Reach a : beside)
            if (a != self && a.kind != RiverRouter.OXBOW && !same(a) && a.maxI > i0 && a.maxJ > j0 && a.minI < i1 && a.minJ < j1) all.add(river(course(a, 0, 1f)));
        c.joins = StreamBends.near(all, 0);
        StreamBends.Look look = ExactPlaces.on() ? StreamBends.Look.METRE : StreamBends.Look.blocks(RES / WorldScaleManager.getCurrentScale());
        StreamBends.lay(all, n * px * RES, look, (y, x) -> 1f);
        float[] s = new float[from + c.n];
        for (int k = 0; k < s.length; k++) s[k] = k < from ? r.along[k] : c.s != null ? r.along[from] + c.s[k - from] : guide[k - from];
        RiverRouter.Reach o = at(r, s);
        for (int k = from + 1; k < s.length; k++) {
            o.i[k] = li + c.y[k - from] / RES;
            o.j[k] = lj + c.x[k - from] / RES;
        }
        return again(o);
    }

    private static StreamBends.Course river(StreamBends.Course c) {
        c.river = true;
        return c;
    }

    /** A reach from one of its vertices on, in metres from the grid's corner, {@code wide} times as wide. */
    private StreamBends.Course course(RiverRouter.Reach r, int from, float wide) {
        StreamBends.Course c = new StreamBends.Course();
        c.n = r.n - from;
        c.y = new float[c.n];
        c.x = new float[c.n];
        c.width = new float[c.n];
        c.level = Arrays.copyOfRange(r.level, from, r.n);
        c.q = r.discharge == null ? new float[c.n] : Arrays.copyOfRange(r.discharge, from, r.n);
        for (int k = 0; k < c.n; k++) {
            c.y[k] = (r.i[from + k] - li) * RES;
            c.x[k] = (r.j[from + k] - lj) * RES;
            c.width[k] = 2f * wide * r.halfWidth[from + k];
        }
        return c;
    }

    /**
     * The delta's river as it runs above any mouth. Laid as if there were no delta, it widens up to three times towards its old
     * mouth, as an estuary does, and shoals over that mouth's bar; there is land now, and where the river comes over its cell's
     * edge on that last stretch, the cell above has laid it plainly: it stood twice as wide on one side of the edge as on the
     * other, with square shoulders. {@code behind}: whether it was laid to widen only behind that edge ({@link RiverRouter#openings}).
     */
    private static RiverRouter.Reach unopened(RiverRouter.Reach r, boolean behind) {
        if (r.discharge == null) return r;
        int n = r.n, a = 0;
        float[] hw = r.halfWidth.clone(), depth = r.depth.clone(), bank = r.bank.clone(), plain = r.plain == null ? null : r.plain.clone(),
                open = RiverRouter.openings(r.discharge, r.along, r.detail, n, behind);
        for (int k = 0; k < n; k++) {
            if (open[k] <= 1f || r.detail[k] <= 0f) a = k;
        }
        // (from there on with the share of its water's width that its banks give it where the opening begins, and the depth)
        float share = hw[a] / open[a] / RiverRouter.halfWidthM(r.discharge[a]);
        for (int k = 0; k < n; k++) {
            if (k > a) depth[k] = Math.max(depth[k], depth[a] * HydroNetwork.depth(r.discharge[k]) / HydroNetwork.depth(r.discharge[a]));
            float own = k <= a ? hw[k] / open[k] : Math.min(hw[k], share * RiverRouter.halfWidthM(r.discharge[k]));
            if (own >= hw[k]) continue;
            if (plain != null) plain[k] *= own / hw[k];
            bank[k] = Math.max(Math.min(bank[k], own + 15f), bank[k] - (hw[k] - own));
            hw[k] = own;
        }
        return r.with(hw, depth, bank, plain);
    }

    /** A river that opened towards the sea and now runs over the delta's land, as wide as its water makes it. */
    private static RiverRouter.Reach narrowed(RiverRouter.Reach r, boolean opened) {
        if (!opened || r.discharge == null) return r;
        for (int k = 0; k < r.n; k++) {
            float hw = Math.max(1f, 0.55f * HydroNetwork.width(r.discharge[k]));
            if (r.halfWidth[k] <= hw) continue;
            r.reachLimit[k] -= r.halfWidth[k] - hw;
            r.halfWidth[k] = hw;
        }
        return r;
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

    /** A number from 0 to 1 for a cell of the grid, the same whichever cell of the world asks. */
    private float chance(int x, int salt) {
        long h = (x * 0x9E3779B97F4A7C15L ^ seed) + salt * 0xC2B2AE3D27D4EB4FL;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return ((h ^ h >>> 31) >>> 40) / (float) (1 << 24);
    }

    /** For each cell of land the neighbour on the easiest way to water, over ground that is easier here and harder there. */
    private int[] drains() {
        int nn = n * n;
        int[] to = new int[nn];
        float[] way = new float[nn];
        Arrays.fill(to, -2);
        Arrays.fill(way, Float.MAX_VALUE);
        java.util.PriorityQueue<long[]> queue = new java.util.PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        for (int x = 0; x < nn; x++) {
            int r = x / n, c = x % n;
            if (growth.land[x] <= 0.5f || inArm(li + (r + 0.5f) * px, lj + (c + 0.5f) * px)) {
                to[x] = -1;
                way[x] = 0f;
                queue.add(new long[]{0, x});
            }
        }
        while (!queue.isEmpty()) {
            long[] e = queue.poll();
            int x = (int) e[1], r = x / n, c = x % n;
            if (e[0] > (long) (way[x] * 1000f)) continue;
            for (int d = 0; d < 8; d++) {
                int di = HydroNetwork.DI[d], dj = HydroNetwork.DJ[d], rr = r + di, cc = c + dj, y = rr * n + cc;
                if (rr < 0 || cc < 0 || rr >= n || cc >= n || to[y] == -1) continue;
                float w = way[x] + (di == 0 || dj == 0 ? 1f : 1.414f) * (0.3f + 2f * chance(y, 47));
                if (w >= way[y]) continue;
                way[y] = w;
                to[y] = x;
                queue.add(new long[]{(long) (w * 1000f), y});
            }
        }
        return to;
    }
}
