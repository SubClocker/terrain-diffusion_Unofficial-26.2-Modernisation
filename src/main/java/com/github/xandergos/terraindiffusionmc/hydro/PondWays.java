package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.FineGround;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Lake;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Reach;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * The way of brooks and rivers through ponds too shallow for water to stand in.
 *
 * <p>A course ends where it runs into a pond and begins again where the water leaves it: the pond's own water joins the two. But
 * a pond less than a block deep is dry ground when it is drawn in blocks, and the brook broke off at one end of it to go on at
 * the other. Such a pond is a wet meadow with the brook winding through it, so the brook gets a channel there: from where it
 * comes in to where the water goes out, by the deepest ground, in the bends of a stream on level ground ({@link StreamBends}).
 * Where more than one runs in, the smaller ones join the largest. Where the pond is deep enough to stand in blocks there is no
 * channel.
 *
 * <p>A pond lies within its cell, so the cells beside need not know of it.
 */
final class PondWays {
    /** A pond deeper than this many blocks stands in blocks whatever the rounding; shallower, the channel is needed. */
    static final float NEED = 1.3f;
    /** How far (m) a course's end may stand off the pond's level and still belong to it. */
    private static final float LEVEL_M = 0.6f;
    /** What shallow ground and chance add to the cost of a way, as shares of its length; pixels a channel goes on into deeper water. */
    private static final float SHALLOW = 4f, CHANCE = 0.8f;
    private static final int ON = 2;
    private static final float RES = RiverRouter.RES;
    private static final int CELLS = HydroNetwork.CELL;

    /** Numbers from 0 to 1 that belong to a place. */
    interface Chance {
        float at(int row, int column, int salt);
    }

    /** A way over the pond's pixels, from where the water comes in to where it goes out, or to a larger way. */
    private static final class Way {
        Reach in, out;
        Way onto;
        int[] path = new int[64];
        int n;
        /** The stretches of the path that need a channel (first and last pixel of each), and their courses. */
        final List<int[]> spans = new ArrayList<>();
        final List<StreamBends.Course> parts = new ArrayList<>();
    }

    /** Adds the channels through the shallow ponds of cell (ci, cj) to its reaches; how many. */
    static int lay(int ci, int cj, List<Reach> reaches, List<Lake> lakes, FineGround fg, Chance chance) {
        List<Reach> found = new ArrayList<>();
        for (Lake lk : lakes) if (lk.finePixels() >= 0 && lk.level > 0f) new PondWays(ci, cj, lk, fg, chance).add(reaches, found);
        reaches.addAll(found);
        return found.size();
    }

    private final int ci, cj;
    private final Lake lk;
    private final FineGround fg;
    private final Chance chance;
    private final float need = NEED * RES / WorldScaleManager.getCurrentScale();
    /** The pond's pixels with one more on every side: the first row and column, counted as the reaches' places are, and how many; and the cell's own first ones. */
    private final int r0, c0, H, W, top, left;
    /** What a way costs over each pixel (none: NaN), and whether the pond is too shallow there. */
    private final float[] cost;
    private final boolean[] shallow;

    private PondWays(int ci, int cj, Lake lk, FineGround fg, Chance chance) {
        this.ci = ci;
        this.cj = cj;
        this.lk = lk;
        this.fg = fg;
        this.chance = chance;
        r0 = (int) Math.floor(lk.minI) - 1;
        c0 = (int) Math.floor(lk.minJ) - 1;
        H = (int) Math.ceil(lk.maxI) + 2 - r0;
        W = (int) Math.ceil(lk.maxJ) + 2 - c0;
        top = RiverRouter.in(ci) * CELLS;
        left = RiverRouter.in(cj) * CELLS;
        cost = new float[H * W];
        shallow = new boolean[H * W];
    }

    private void add(List<Reach> reaches, List<Reach> found) {
        List<Reach> in = new ArrayList<>(), out = new ArrayList<>();
        for (Reach r : reaches) {
            if (r.kind == RiverRouter.OXBOW || r.n < 2) continue;
            int e = r.n - 1;
            if (!r.mouth && !r.junction && Math.abs(r.level[e] - lk.level) <= LEVEL_M && lk.covers(r.i[e], r.j[e])) in.add(r);
            if (Math.abs(r.level[0] - lk.level) <= LEVEL_M && lk.covers(r.i[0], r.j[0])) out.add(r);
        }
        if (in.isEmpty() || out.isEmpty()) return;
        in.sort((a, b) -> Float.compare(flow(b, b.n - 1), flow(a, a.n - 1)));
        ground();
        List<Way> ways = ways(in, out);
        List<StreamBends.Course> all = new ArrayList<>();
        for (Way w : ways) guides(w, all);
        if (all.isEmpty()) return;
        StreamBends.Look look = ExactPlaces.on() ? StreamBends.Look.METRE : StreamBends.Look.blocks(RES / WorldScaleManager.getCurrentScale());
        // (it keeps to the pond: beyond its shore the ground counts as far too high)
        StreamBends.lay(all, CELLS * RES, look, (y, x) -> {
            float g = fg.atCubic(top + y / RES, left + x / RES);
            return g < lk.level ? g : g + 50f;
        });
        for (Way w : ways) for (int k = 0; k < w.parts.size(); k++) found.add(reach(w, w.spans.get(k), w.parts.get(k)));
    }

    private void ground() {
        Arrays.fill(cost, Float.NaN);
        for (int p = 0; p < H * W; p++) {
            int y = r0 + p / W, x = c0 + p % W;
            if (y < top || x < left || y >= top + CELLS || x >= left + CELLS || !lk.covers(y + 0.5f, x + 0.5f)) continue;
            float deep = lk.level - fg.g[(y - fg.fi) * fg.n + x - fg.fj];
            if (deep > 0f) set(p, deep, chance.at(ci * CELLS + y - top, cj * CELLS + x - left, 0x90d1));
        }
    }

    private void set(int p, float deep, float luck) {
        shallow[p] = deep < need;
        cost[p] = 1f + SHALLOW * Math.max(0f, 1f - deep / (1.5f * need)) + CHANCE * luck;
    }

    /** The pixel an end lies on, or -1; it belongs to the pond then, whatever its ground. */
    private int end(Reach r, int k) {
        int y = (int) Math.floor(r.i[k]) - r0, x = (int) Math.floor(r.j[k]) - c0;
        if (y < 0 || x < 0 || y >= H || x >= W) return -1;
        int p = y * W + x;
        if (Float.isNaN(cost[p])) set(p, 0f, 0f);
        return p;
    }

    private static float flow(Reach r, int k) {
        return r.discharge == null ? 0f : r.discharge[k];
    }

    /** The cheapest way from every inlet to an outlet, the largest first; a later one ends where it meets an earlier one. */
    private List<Way> ways(List<Reach> in, List<Reach> out) {
        int[] root = new int[H * W], next = new int[H * W];
        float[] far = new float[H * W];
        Arrays.fill(root, -1);
        Arrays.fill(next, -1);
        Arrays.fill(far, Float.MAX_VALUE);
        int[] from = new int[in.size()];
        for (int k = 0; k < from.length; k++) from[k] = end(in.get(k), in.get(k).n - 1);
        PriorityQueue<Step> queue = new PriorityQueue<>();
        for (int k = 0; k < out.size(); k++) {
            int p = end(out.get(k), 0);
            if (p < 0 || root[p] >= 0) continue;
            root[p] = k;
            far[p] = 0f;
            queue.add(new Step(0f, p));
        }
        while (!queue.isEmpty()) {
            Step at = queue.poll();
            int p = at.p, y = p / W, x = p % W;
            if (at.far > far[p]) continue;
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    int yy = y + a, xx = x + b, q = yy * W + xx;
                    if (a == 0 && b == 0 || yy < 0 || xx < 0 || yy >= H || xx >= W || Float.isNaN(cost[q])) continue;
                    float d = far[p] + (a != 0 && b != 0 ? 1.4142135f : 1f) * 0.5f * (cost[p] + cost[q]);
                    if (d >= far[q]) continue;
                    far[q] = d;
                    next[q] = p;
                    root[q] = root[p];
                    queue.add(new Step(d, q));
                }
            }
        }
        List<Way> all = new ArrayList<>();
        Way[] on = new Way[H * W];
        for (int k = 0; k < from.length; k++) {
            if (from[k] < 0 || root[from[k]] < 0) continue;
            Way w = new Way();
            w.in = in.get(k);
            for (int q = from[k]; q >= 0 && w.onto == null; q = next[q]) {
                if (w.n == w.path.length) w.path = Arrays.copyOf(w.path, 2 * w.n);
                w.path[w.n++] = q;
                if (on[q] != null) w.onto = on[q];
                else on[q] = w;
            }
            if (w.onto == null) w.out = out.get(root[from[k]]);
            int start = -1, last = -1;
            for (int v = 0; v < w.n; v++) {
                if (shallow[w.path[v]]) {
                    if (start < 0) start = Math.max(0, v - ON);
                    last = v;
                }
                if (start >= 0 && (v == w.n - 1 || v - last > 2 * ON)) {
                    int e = Math.min(w.n - 1, last + ON);
                    if (e > start) w.spans.add(new int[]{start, e});
                    start = -1;
                }
            }
            all.add(w);
        }
        return all;
    }

    private record Step(float far, int p) implements Comparable<Step> {
        @Override
        public int compareTo(Step o) {
            return far != o.far ? Float.compare(far, o.far) : Integer.compare(p, o.p);
        }
    }

    /** The guides of a way's stretches: from pixel to pixel, the corners rounded off. */
    private void guides(Way w, List<StreamBends.Course> all) {
        for (int[] s : w.spans) {
            int n = s[1] - s[0] + 1, m = 2 * n - 2;
            float[] y = new float[n], x = new float[n];
            for (int v = 0; v < n; v++) {
                int p = w.path[s[0] + v];
                y[v] = (r0 - top + p / W + 0.5f) * RES;
                x[v] = (c0 - left + p % W + 0.5f) * RES;
            }
            if (s[0] == 0) {
                y[0] = (w.in.i[w.in.n - 1] - top) * RES;
                x[0] = (w.in.j[w.in.n - 1] - left) * RES;
            }
            if (s[1] == w.n - 1 && w.out != null) {
                y[n - 1] = (w.out.i[0] - top) * RES;
                x[n - 1] = (w.out.j[0] - left) * RES;
            }
            StreamBends.Course c = new StreamBends.Course();
            c.n = m;
            c.y = new float[m];
            c.x = new float[m];
            for (int v = 0; v + 1 < n; v++) {
                // (Chaikin's corners; the ends stay)
                float a = v == 0 ? 0f : 0.25f, b = v + 2 == n ? 1f : 0.75f;
                c.y[2 * v] = y[v] + a * (y[v + 1] - y[v]);
                c.x[2 * v] = x[v] + a * (x[v + 1] - x[v]);
                c.y[2 * v + 1] = y[v] + b * (y[v + 1] - y[v]);
                c.x[2 * v + 1] = x[v] + b * (x[v + 1] - x[v]);
            }
            c.level = new float[m];
            c.q = new float[m];
            c.width = new float[m];
            Arrays.fill(c.level, lk.level);
            for (int v = 0; v < m; v++) {
                float t = part(w, s, v / (m - 1f));
                c.q[v] = between(w, w.in.discharge, w.out == null ? null : w.out.discharge, t);
                c.width[v] = 2f * between(w, w.in.halfWidth, w.out == null ? null : w.out.halfWidth, t);
            }
            int row = ci * CELLS + r0 - top + w.path[s[0]] / W, column = cj * CELLS + c0 - left + w.path[s[0]] % W;
            c.dice = salt -> chance.at(row, column, 0x90d20000 + salt);
            if (s[1] == w.n - 1 && w.onto != null) {
                // the stretch of the larger way it ends on (none: the pond is deep there)
                int at = 0;
                while (w.onto.path[at] != w.path[w.n - 1]) at++;
                for (int k = 0; k < w.onto.spans.size(); k++) {
                    int[] o = w.onto.spans.get(k);
                    if (at >= o[0] && at <= o[1]) c.joins = all.indexOf(w.onto.parts.get(k));
                }
            }
            w.parts.add(c);
            all.add(c);
        }
    }

    /** How much of its way a stretch has behind it, a share {@code t} of the stretch down. */
    private static float part(Way w, int[] s, float t) {
        return (s[0] + t * (s[1] - s[0])) / Math.max(1f, w.n - 1f);
    }

    /** A number of the course coming in, which becomes that of the one going out on the way there; a side stream keeps its own. */
    private static float between(Way w, float[] in, float[] out, float t) {
        float a = in == null ? 0f : in[w.in.n - 1];
        return w.out == null || out == null ? a : a + t * (out[0] - a);
    }

    private Reach reach(Way w, int[] s, StreamBends.Course c) {
        int n = c.n;
        float[] i = new float[n], j = new float[n], level = new float[n], half = new float[n], depth = new float[n], bank = new float[n],
                far = new float[n], along = new float[n], detail = new float[n], q = new float[n];
        for (int k = 0; k < n; k++) {
            i[k] = top + c.y[k] / RES;
            j[k] = left + c.x[k] / RES;
            if (k > 0) along[k] = along[k - 1] + (float) Math.hypot(c.y[k] - c.y[k - 1], c.x[k] - c.x[k - 1]);
        }
        if (s[0] == 0) {
            i[0] = w.in.i[w.in.n - 1];
            j[0] = w.in.j[w.in.n - 1];
        }
        if (s[1] == w.n - 1 && w.out != null) {
            i[n - 1] = w.out.i[0];
            j[n - 1] = w.out.j[0];
        }
        for (int k = 0; k < n; k++) {
            float t = part(w, s, along[n - 1] > 0f ? along[k] / along[n - 1] : 0f);
            level[k] = lk.level;
            half[k] = between(w, w.in.halfWidth, w.out == null ? null : w.out.halfWidth, t);
            depth[k] = between(w, w.in.depth, w.out == null ? null : w.out.depth, t);
            q[k] = between(w, w.in.discharge, w.out == null ? null : w.out.discharge, t);
            bank[k] = RiverRouter.bankM(half[k]);
            far[k] = Math.max(0f, Math.min(Math.min(c.y[k], CELLS * RES - c.y[k]), Math.min(c.x[k], CELLS * RES - c.x[k])) - 10f);
            detail[k] = 1f;
        }
        Reach r = new Reach(i, j, level, half, depth, bank, far, false, along, null, null, detail);
        r.discharge = q;
        r.kind = w.in.kind == 3 ? 3 : 2;
        r.junction = c.joins >= 0;
        return r;
    }
}
