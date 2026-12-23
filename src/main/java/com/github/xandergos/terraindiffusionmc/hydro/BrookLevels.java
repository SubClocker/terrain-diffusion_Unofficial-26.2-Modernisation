package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.Arrays;
import java.util.List;

/**
 * Metre worlds: brings the water of small streams down below both their banks.
 *
 * <p>A stream's level is found on the pixels it was traced over. Beside its course the ground can lie lower, in a hollow or
 * on a slope across the stream, and the water would have to be held there by a bank built up over the meadow. In a world
 * of large blocks that is a lip of one block; here it would be a dam. A brook cuts in instead: its water comes down to
 * {@link #BELOW_M} under the lower of its banks, and all water after it as far as it must never to rise.
 *
 * <ul>
 *   <li>A side stream never ends below the stream it joins: that one comes down with it. Where a stream was lowered past
 *   the end of a side stream, the side stream's last stretch follows, steeper than before by {@link #FALL} at most.</li>
 *   <li>The level where a stream crosses the cell's edge stays, because the cell beside has it too, and so does the level
 *   of the river, the pond or the pool it ends in. The water above them is not lowered below them.</li>
 *   <li>In a lake or pond the banks are not asked.</li>
 * </ul>
 */
final class BrookLevels {
    /** How far (m) the water stays below the lower bank. */
    static final float BELOW_M = 0.15f;
    /** How much steeper (m/m) than before the water comes down behind the cell's edge, and to a stream that was lowered. */
    static final float FALL = 0.3f;
    /** The bank is looked at this far (m) beyond the water's edge, every so many metres down the stream. */
    private static final float BESIDE_M = 1f, EVERY_M = 6f;
    /** How far (m) from a course's edge an end counts as lying on it. */
    private static final float ON_M = 3f;
    private static final float RES = RiverRouter.RES;

    private BrookLevels() {
    }

    /** Lowers them, in place of the old reaches (which other cells may share). */
    static void lower(List<RiverRouter.Reach> reaches, List<RiverRouter.Lake> lakes, RiverRouter.FineGround fg, StringBuilder notes) {
        int m = reaches.size();
        boolean[] stream = new boolean[m];
        int[] onto = new int[m], at = new int[m];
        Arrays.fill(onto, -1);
        for (int id = 0; id < m; id++) {
            RiverRouter.Reach r = reaches.get(id);
            stream[id] = r.kind == STREAM && r.n >= 2;
        }
        for (int id = 0; id < m; id++) if (stream[id]) join(reaches, id, onto, at);
        // side streams first
        int[] order = new int[m];
        boolean[] in = new boolean[m];
        int n = 0;
        for (int before = -1; n > before; ) {
            before = n;
            for (int id = 0; id < m; id++) {
                if (in[id] || !stream[id]) continue;
                boolean waits = false;
                for (int o = 0; o < m && !waits; o++) waits = o != id && stream[o] && !in[o] && onto[o] == id;
                if (waits) continue;
                in[id] = true;
                order[n++] = id;
            }
        }
        for (int id = 0; id < m; id++) if (stream[id] && !in[id]) order[n++] = id;   // (none left over is known; none is left out)
        float[][] level = new float[m][];
        for (int id = 0; id < m; id++) level[id] = reaches.get(id).level;
        for (int t = 0; t < n; t++) {
            int id = order[t];
            RiverRouter.Reach r = reaches.get(id);
            // no lower than the water it ends in
            float floor = r.level[r.n - 1];
            int go = 0;
            for (int o = onto[id]; o >= 0 && go < m; o = onto[o], go++) {
                RiverRouter.Reach to = reaches.get(o);
                floor = Math.min(floor, stream[o] ? to.level[to.n - 1] : to.level[Math.min(to.n - 1, at[id] + 1)]);
                if (!stream[o]) break;
            }
            if (go == m) floor = -Float.MAX_VALUE;   // (round in a ring, into nothing)
            float[] lv = r.level.clone();
            float run = Float.MAX_VALUE;
            boolean edge = onEdge(r, 0);
            float before = -Float.MAX_VALUE;
            for (int k = 0; k < r.n; k++) {
                float after = k + 1 < r.n ? over(r, k, lakes, fg) : -Float.MAX_VALUE;
                float cut = Math.max(before, after) + BELOW_M;
                before = after;
                if (edge) cut = Math.min(cut, FALL * (r.along[k] - r.along[0]));
                if (cut > 0f) run = Math.min(run, r.level[k] - cut);
                for (int o = 0; o < m; o++) if (stream[o] && onto[o] == id && at[o] == k) run = Math.min(run, level[o][level[o].length - 1]);
                lv[k] = Math.min(lv[k], Math.max(floor, run));
            }
            level[id] = lv;
        }
        // then down to the streams that were lowered, the largest first
        int lowered = 0;
        float most = 0f;
        for (int t = n - 1; t >= 0; t--) {
            int id = order[t];
            RiverRouter.Reach r = reaches.get(id);
            float[] lv = level[id];
            int o = onto[id];
            if (o >= 0 && stream[o]) {
                RiverRouter.Reach to = reaches.get(o);
                int k = at[id];
                float di = to.i[k + 1] - to.i[k], dj = to.j[k + 1] - to.j[k], l2 = di * di + dj * dj;
                float f = l2 > 0f ? Math.max(0f, Math.min(1f, ((r.i[r.n - 1] - to.i[k]) * di + (r.j[r.n - 1] - to.j[k]) * dj) / l2)) : 0f;
                float end = level[o][k] + f * (level[o][k + 1] - level[o][k]);
                float by = lv[r.n - 1] - end;
                for (int v = r.n - 1; v >= 0 && !(v == 0 && onEdge(r, 0)); v--) {
                    float cut = by - FALL * (r.along[r.n - 1] - r.along[v]);
                    if (cut <= 0f) break;
                    lv[v] -= cut;
                }
            }
            float deepest = 0f;
            for (int v = 0; v < r.n; v++) deepest = Math.max(deepest, r.level[v] - lv[v]);
            if (deepest <= 0f) continue;
            reaches.set(id, r.at(lv));
            lowered++;
            most = Math.max(most, deepest);
        }
        if (notes != null) notes.append(String.format(" [brooks lowered %d most %.1f]", lowered, most));
    }

    /** {@link RiverRouter.Reach#kind} of a small stream. */
    private static final int STREAM = 3;

    /** Whether a vertex lies on an edge of its cell. */
    private static boolean onEdge(RiverRouter.Reach r, int k) {
        return near(r.i[k]) || near(r.j[k]);
    }

    private static boolean near(float v) {
        float c = v / HydroNetwork.CELL;
        return Math.abs(c - Math.round(c)) * HydroNetwork.CELL * RES < 0.75f;
    }

    /** How far (m) the water between vertex k and the next stands over the lowest ground beside it, both banks and the middle, at most (place by place: on a slope the ground falls with the water). */
    private static float over(RiverRouter.Reach r, int k, List<RiverRouter.Lake> lakes, RiverRouter.FineGround fg) {
        float di = r.i[k + 1] - r.i[k], dj = r.j[k + 1] - r.j[k], l = (float) Math.hypot(di, dj), most = -Float.MAX_VALUE;
        if (l <= 0f) return most;
        int parts = Math.max(1, (int) Math.ceil(l * RES / EVERY_M));
        for (int s = 0; s <= parts; s++) {
            float f = (float) s / parts, i = r.i[k] + f * di, j = r.j[k] + f * dj;
            boolean lake = false;
            for (int q = 0; q < lakes.size() && !lake; q++) lake = lakes.get(q).covers(i, j);
            if (lake) continue;
            float off = (r.halfWidth[k] + f * (r.halfWidth[k + 1] - r.halfWidth[k]) + BESIDE_M) / RES / l;
            float bank = Math.min(fg.atCubic(i, j), Math.min(fg.atCubic(i - off * dj, j + off * di), fg.atCubic(i + off * dj, j - off * di)));
            most = Math.max(most, r.level[k] + f * (r.level[k + 1] - r.level[k]) - bank);
        }
        return most;
    }

    /** Which course a stream ends on (or at whose head), and between which of its vertices ({@code at} and the next). */
    private static void join(List<RiverRouter.Reach> reaches, int id, int[] onto, int[] at) {
        RiverRouter.Reach r = reaches.get(id);
        float ei = r.i[r.n - 1], ej = r.j[r.n - 1], best = ON_M / RES;
        if (r.mouth || onEdge(r, r.n - 1)) return;
        for (int o = 0; o < reaches.size(); o++) {
            RiverRouter.Reach p = reaches.get(o);
            if (o == id || p.kind == RiverRouter.OXBOW || p.n < 2 || ei < p.minI || ei > p.maxI || ej < p.minJ || ej > p.maxJ) continue;
            // (two that end at one place, in one pond or river, do not join each other)
            if (Math.hypot(p.i[p.n - 1] - ei, p.j[p.n - 1] - ej) * RES < ON_M + p.halfWidth[p.n - 1]) continue;
            for (int k = 0; k + 1 < p.n; k++) {
                float di = p.i[k + 1] - p.i[k], dj = p.j[k + 1] - p.j[k], l2 = di * di + dj * dj;
                float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((ei - p.i[k]) * di + (ej - p.j[k]) * dj) / l2)) : 0f;
                float d = (float) Math.hypot(p.i[k] + t * di - ei, p.j[k] + t * dj - ej) - (p.halfWidth[k] + t * (p.halfWidth[k + 1] - p.halfWidth[k])) / RES;
                if (d >= best) continue;
                best = d;
                onto[id] = o;
                at[id] = k;
            }
        }
    }
}
