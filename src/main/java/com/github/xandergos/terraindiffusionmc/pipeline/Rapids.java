package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.hydro.SteepWater;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * How the water of a river several blocks wide steps down (relief version 7). Its level is known along the middle of
 * the course only. Taken straight across, every block it falls was a weir from bank to bank, and an even slope a
 * flight of evenly spaced ones. A real river of some width does neither:
 *
 * <ul>
 *   <li>its fall is gathered in rapids with quiet stretches between them: half of the Colorado's drop through the
 *       Grand Canyon lies in a tenth of its length (Leopold 1969; Magirl, Webb and Griffiths 2005);</li>
 *   <li>the lip of a fall or a rapid bends upstream in the middle, where most of the water runs over it and wears it
 *       back fastest (Gilbert 1907 on Niagara's Horseshoe Fall; Lapotre and Lamb 2015 on how the lip draws the flow to
 *       its middle), and is ragged where the rock is uneven;</li>
 *   <li>rock stands out of a wide one and parts it into arms and chutes.</li>
 * </ul>
 *
 * <p>So a column takes the level the middle of the river has some way further down or up, {@code L(s + D(s, u))}, with
 * a shift {@code D} that varies along the river and across it ({@code u}, -1 to 1 from bank to bank). Along any line down
 * the river {@code s + D} never falls, so the water never rises downstream, its highest and lowest levels stay as
 * routed, and only where its steps lie changes; it stands at most a block over the level routed there. The shift fades
 * out to nothing at the reach's ends (so at a cell's edge as well) and where other rivers come in, so all levels meet
 * as they did.
 */
final class Rapids {
    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Widths (blocks) between which a river takes this shape. */
    private static final float W0 = 6f, W1 = 14f;
    /** Share of a river's width: how far its steps shift as a whole, how far they bend back in the middle, how ragged they are. */
    private static final float WHOLE = 0.32f, BACK = 0.45f, RAGGED = 0.24f;
    /** Most its water may stand above, and below, the level routed at the same place (blocks): it is not to leave its valley. */
    private static final float UP = 0.8f, DOWN = 3f;
    /** Widths over which the shift fades out towards a level that is held. */
    private static final float FADE_W = 1f;
    private static final FastNoiseLite NOISE = new FastNoiseLite(0x5A71D);

    static {
        NOISE.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        NOISE.SetFrequency(1f);
    }

    /** By the size of a block (m): the ground of the tiles and that of the 30 m maps is made of the same reaches. */
    private static final Map<Float, Map<RiverRouter.Reach, Rapids>> CACHE = WorldCaches.kept(new HashMap<>());
    private static final Rapids NONE = new Rapids(null, 0, 0f, null, null, null, null);

    /** The reach's own position and level along its middle (not the reach: it is the key this is kept by). */
    private final float[] al, lv;
    private final int lanes, rows;
    private final float ds;
    /** Position (m) along the reach whose level each row and lane takes. */
    private final float[] to;
    /** How far (0 to 1) each row takes the shape. */
    private final float[] share;
    /** How much (0 to 1) boulders gather in each row, by what the river does there: a drop, a mouth, a narrow place. */
    private final float[] pile;
    /** From which vertices the river drops to the next as {@link SteepWater} lays it, or null: from none; and along which lines. */
    private final boolean[] falls;
    private final SteepWater.Lips lips;
    /** The vertex at or before the start of every half row, to find a position's stretch at once. */
    private final short[] vertex;

    private Rapids(RiverRouter.Reach r, int lanes, float ds, float[] to, float[] share, float[] pile, SteepWater.Lips lips) {
        this.al = r == null ? null : r.along;
        this.lv = r == null ? null : r.level;
        this.lanes = lanes;
        this.ds = ds;
        this.to = to;
        this.share = share;
        this.pile = pile;
        this.lips = lips;
        this.rows = lanes == 0 ? 0 : to.length / lanes;
        this.vertex = new short[2 * rows + 2];
        boolean[] falls = null;
        for (int v = 0; lips != null && v + 1 < r.n; v++) {
            if (!SteepWater.drop(r, v)) continue;
            if (falls == null) falls = new boolean[r.n];
            falls[v] = true;
        }
        this.falls = falls;
        for (int q = 0, v = 0; r != null && q < vertex.length; q++) {
            while (v + 2 < r.n && al[v + 1] <= al[0] + 0.5f * ds * q) v++;
            vertex[q] = (short) v;
        }
    }

    /** For checks. */
    boolean sameAs(Rapids o) {
        return lanes == o.lanes && ds == o.ds && Arrays.equals(to, o.to) && Arrays.equals(share, o.share) && Arrays.equals(pile, o.pile);
    }

    /** The shape of a reach's steps, or null for a narrow one, an old channel or one without fall. */
    static Rapids of(RiverRouter.Reach r, List<RiverRouter.Reach> all, float bm) {
        synchronized (CACHE) {
            Map<RiverRouter.Reach, Rapids> made = CACHE.get(bm);
            Rapids c = made == null ? null : made.get(r);
            if (c != null) return c == NONE ? null : c;
        }
        int world = WorldCaches.number();
        Rapids c = build(r, all, bm);
        synchronized (CACHE) {
            if (WorldCaches.open(world)) CACHE.computeIfAbsent(bm, k -> new WeakHashMap<>()).put(r, c == null ? NONE : c);
        }
        return c;
    }

    private static Rapids build(RiverRouter.Reach r, List<RiverRouter.Reach> all, float bm) {
        int n = r.n;
        if (r.kind == RiverRouter.OXBOW || n < 3) return null;
        float[] al = r.along;
        float len = al[n - 1] - al[0], widest = 0f;
        for (int k = 0; k < n; k++) widest = Math.max(widest, 2f * r.halfWidth[k]);
        if (widest <= W0 * bm || len < 4f * bm || r.level[0] - r.level[n - 1] < 0.5f * bm) return null;
        // how close its steps come: a block over the slope of its steeper stretches, over a width or so
        float[] slope = new float[n];
        for (int k = 0; k < n; k++) {
            float h = Math.max(2f * bm, r.halfWidth[k]), a = Math.max(al[0], al[k] - h), b = Math.min(al[n - 1], al[k] + h);
            slope[k] = Math.max(0f, level(al, r.level, a) - level(al, r.level, b)) / Math.max(1e-3f, b - a);
        }
        float[] sorted = slope.clone();
        Arrays.sort(sorted);
        float step = bm / Math.max(1e-5f, sorted[(int) (0.9f * (n - 1))]);
        float ds = Math.max(1.5f * bm, Math.min(widest / 24f, 0.3f * step));
        int rows = Math.min(4000, (int) Math.ceil(len / ds) + 1);
        ds = len / (rows - 1);
        int lanes = Math.max(9, Math.min(65, Math.round(widest / ds) | 1));
        // where its level is held: its ends (at the cell's edge, too), the mouths of other rivers
        float[] held = new float[2 * all.size() + 2];
        int m = 0;
        held[m++] = al[0];
        held[m++] = al[n - 1];
        for (RiverRouter.Reach o : all) {
            if (o == r || o.n < 2 || o.kind == RiverRouter.OXBOW) continue;
            for (int e = 0; e < 2; e++) {
                float s = on(r, o.i[e == 0 ? 0 : o.n - 1], o.j[e == 0 ? 0 : o.n - 1]);
                if (!Float.isNaN(s)) held[m++] = s;
            }
        }
        held = Arrays.copyOf(held, m);
        Arrays.sort(held);
        float[] to = new float[rows * lanes], share = new float[rows];
        SteepWater.Lips lips = WorldBrooks.steepWater() ? SteepWater.Lips.of(r, held) : null;
        float run = 0f, salt = (Math.round(r.i[0] * 31f + r.j[0] * 17f) % 9973) * 7.31f;
        int seg = 0, h = 0;
        for (int row = 0; row < rows; row++) {
            float s = al[0] + row * ds;
            while (seg + 2 < n && al[seg + 1] < s) seg++;
            float t = al[seg + 1] > al[seg] ? clamp01((s - al[seg]) / (al[seg + 1] - al[seg])) : 0f;
            float w = Math.max(bm, 2f * lerp(r.halfWidth[seg], r.halfWidth[seg + 1], t));
            if (row > 0) run += ds / Math.max(w, W0 * bm);
            while (h + 1 < m && held[h + 1] < s) h++;
            float gap = Math.min(Math.abs(s - held[h]), Math.abs(held[Math.min(m - 1, h + 1)] - s));
            float fade = smooth(gap / (FADE_W * w)) * smooth((w / bm - W0) / (W1 - W0));
            share[row] = fade;
            float near = bm / Math.max(1e-4f, lerp(slope[seg], slope[seg + 1], t));   // distance between steps here
            float fine = Math.min(0.5f * near, 0.1f * w), wave = 1f / Math.max(2f * ds, 1.7f * near);
            float whole = 0f, back = 0f;
            if (fade > 0f) {
                whole = WHOLE * NOISE.GetNoise(0.42f * run, salt) * w;
                back = BACK * (0.5f + 0.5f * NOISE.GetNoise(0.5f * run, salt + 57.3f)) * w;
            }
            for (int q = 0; q < lanes; q++) {
                float d = 0f;
                if (fade > 0f) {
                    float u = 2f * q / (lanes - 1f) - 1f;
                    d = whole + back * (1f - u * u) + RAGGED * w * NOISE.GetNoise(0.5f * run, 1.9f * u + salt + 113.9f)
                            + 0.25f * RAGGED * w * NOISE.GetNoise(1.7f * run, 6.1f * u + salt + 163.3f);
                    if (fine > 0.5f * bm) d += fine * NOISE.GetNoise(s * wave, 0.5f * u * w * wave + salt + 211.7f);
                    d = fade * (d < 0f ? -UP * near * (float) Math.tanh(-d / (UP * near)) : DOWN * near * (float) Math.tanh(d / (DOWN * near)));
                    d = Math.max(-0.9f * gap, Math.min(0.9f * gap, d));   // (never past a held level)
                }
                float v = s + d;
                if (lips != null) v = lips.way(s, 2f * q / (lanes - 1f) - 1f, v);
                v = Math.max(al[0], Math.min(al[n - 1], v));
                if (row > 0) v = Math.max(v, to[(row - 1) * lanes + q]);
                to[row * lanes + q] = v;
            }
        }
        return new Rapids(r, lanes, ds, to, share, piles(r, all, bm, rows, ds), lips);
    }

    /**
     * Where boulders gather along a wide river: over a width or so below a drop, below the mouth of a tributary, whose floods
     * bring them, and where the river is narrower than above and below. Rapids lie at such places, and the stones of a rapid
     * are what its floods cannot carry on (Leopold 1969; Magirl, Webb and Griffiths 2005).
     */
    private static float[] piles(RiverRouter.Reach r, List<RiverRouter.Reach> all, float bm, int rows, float ds) {
        float[] al = r.along, out = new float[rows], w = new float[rows], sum = new float[rows + 1];
        for (int row = 0, k = 0; row < rows; row++) {
            float s = al[0] + row * ds;
            while (k + 2 < r.n && al[k + 1] < s) k++;
            float t = al[k + 1] > al[k] ? clamp01((s - al[k]) / (al[k + 1] - al[k])) : 0f;
            w[row] = 2f * lerp(r.halfWidth[k], r.halfWidth[k + 1], t);
            sum[row + 1] = sum[row] + w[row];
        }
        for (int row = 0; row < rows; row++) {
            float s = al[0] + row * ds;
            float drop = (level(al, r.level, s - w[row]) - level(al, r.level, s + 0.25f * w[row])) / bm;
            int far = Math.max(1, (int) (5f * w[row] / ds)), a = Math.max(0, row - far), b = Math.min(rows, row + far + 1);
            float narrow = 1f - w[row] * (b - a) / (sum[b] - sum[a]);
            out[row] = Math.max(clamp01(1.5f * drop - 0.5f), clamp01(6f * narrow - 0.3f));
        }
        for (RiverRouter.Reach o : all) {
            if (o == r || o.n < 2 || o.kind == RiverRouter.OXBOW || o.level[0] - o.level[o.n - 1] < 1f) continue;
            float s = on(r, o.i[o.n - 1], o.j[o.n - 1]);
            if (Float.isNaN(s)) continue;
            int at = (int) ((s - al[0]) / ds);
            float wide = w[Math.max(0, Math.min(rows - 1, at))], big = clamp01(12f * o.halfWidth[o.n - 1] / wide);
            for (int row = Math.max(0, (int) (at - 0.3f * wide / ds)); row < Math.min(rows, at + 2f * wide / ds + 1); row++) {
                float d = (row - at) * ds / wide;
                out[row] = Math.max(out[row], big * (d < 0f ? 1f + d / 0.3f : 1f - 0.5f * d));
            }
        }
        return out;
    }

    /**
     * Whether boulders are piled in the bed at a place: in patches of a dozen blocks or two, where the river runs fast; and at the foot
     * of a drop from pool to pool.
     *
     * @param u     position across it (-1 to 1)
     * @param v     its mean speed at mean flow (m/s): from 1.4 m/s on, where it runs at 2 m/s at the surface of its thread
     * @param outer how much (0 to 1) it runs against the outer bank of a bend here
     */
    boolean pile(float s, float u, float w, float bm, float v, float outer) {
        float foot = lips == null ? -1f : lips.foot(shifted(s, u), bm);
        if (foot >= 0f) {
            // (at the foot of a drop a few of the blocks that broke off its lip, fewer away from it; the rest of its pool is deep and quiet)
            return foot < 1f && Math.abs(u) <= 0.92f && NOISE.GetNoise(0.5f * u * w / bm / 7f + 87.7f, s / bm / 7f) > 0.35f + 0.4f * foot;
        }
        float a = Math.max(0f, Math.min(rows - 1.001f, (s - al[0]) / ds));
        float why = Math.max(lerp(pile[(int) a], pile[(int) a + 1], a - (int) a), 0.8f * outer);
        float g = why * smooth((v - 1.4f) / 0.5f);
        if (g < 0.1f || Math.abs(u) > 0.92f) return false;
        float x = 0.5f * u * w / bm, y = s / bm;
        return NOISE.GetNoise(x / 13f + 219.3f, y / 17f) + 0.35f * NOISE.GetNoise(x / 5f - 41.7f, y / 6f + 9.1f) > 0.75f - 0.75f * g;
    }

    /** The water's level (m) at distance s along the reach, u of its half width from its middle (-1 to 1). */
    float level(float s, float u) {
        s = shifted(s, u);
        int v = vertex[Math.max(0, Math.min(vertex.length - 1, (int) ((s - al[0]) / (0.5f * ds))))];
        while (v + 2 < al.length && al[v + 1] <= s) v++;
        float d = al[v + 1] - al[v];
        if (falls != null && falls[v] && s > al[v]) return lv[v + 1];
        return d > 0f ? lv[v] + clamp01((s - al[v]) / d) * (lv[v + 1] - lv[v]) : lv[v];
    }

    /** The lines of its drops from pool to pool, or null. */
    SteepWater.Lips lips() {
        return lips;
    }

    /** Position (m) along the middle of the river whose level the water has there. */
    float shifted(float s, float u) {
        float a = Math.max(0f, Math.min(rows - 1.001f, (s - al[0]) / ds)), b = Math.max(0f, Math.min(lanes - 1.001f, 0.5f * (u + 1f) * (lanes - 1)));
        int i = (int) a, j = (int) b, p = i * lanes + j;
        a -= i;
        b -= j;
        return lerp(lerp(to[p], to[p + 1], b), lerp(to[p + lanes], to[p + lanes + 1], b), a);
    }

    /** Distance along the reach at which a point lies on its course (within half a width of its middle), or NaN. */
    private static float on(RiverRouter.Reach r, float pi, float pj) {
        float best = Float.MAX_VALUE, at = Float.NaN;
        if (pi < r.minI - 1f || pi > r.maxI + 1f || pj < r.minJ - 1f || pj > r.maxJ + 1f) return at;
        for (int k = 0; k + 1 < r.n; k++) {
            float di = r.i[k + 1] - r.i[k], dj = r.j[k + 1] - r.j[k], l2 = di * di + dj * dj;
            float t = l2 > 0f ? clamp01(((pi - r.i[k]) * di + (pj - r.j[k]) * dj) / l2) : 0f;
            float ei = r.i[k] + t * di - pi, ej = r.j[k] + t * dj - pj, d = ei * ei + ej * ej;
            float reach = lerp(r.halfWidth[k], r.halfWidth[k + 1], t) / RES + 1f;
            if (d < best && d < reach * reach) {
                best = d;
                at = lerp(r.along[k], r.along[k + 1], t);
            }
        }
        return at;
    }

    private static float level(float[] al, float[] lv, float s) {
        int lo = 0, hi = al.length - 1;
        if (s <= al[0]) return lv[0];
        if (s >= al[hi]) return lv[hi];
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (al[m] <= s) lo = m;
            else hi = m;
        }
        float d = al[hi] - al[lo];
        return d > 0f ? lv[lo] + (s - al[lo]) / d * (lv[hi] - lv[lo]) : lv[lo];
    }

    /** How far (0 to 1) the river takes this shape at distance s along the reach. */
    float share(float s) {
        float a = Math.max(0f, Math.min(rows - 1.001f, (s - al[0]) / ds));
        return lerp(share[(int) a], share[(int) a + 1], a - (int) a);
    }

    /**
     * Whether rock stands in the way where the river falls {@code blocks} within a few blocks of a column: ribs of it part a
     * wide lip into arms and chutes, a few blocks to a few dozen apart, over a quarter to a third of its length.
     *
     * @param s  distance along the reach (m)
     * @param nl distance from its middle (m, signed)
     * @param w  its width (m)
     * @return how far into a rock it stands (growing by about {@link #RIM} a block), below 0 beside it; from {@link #HIGH} on
     *         the rock stands a block over the water above it, else level with it
     */
    float rock(float s, float nl, float w, float bm, int blocks) {
        float a = Math.max(8f, Math.min(20f, w / bm / 6f)), x = nl / bm, y = s / bm;
        // (gathered here, wide open there; never a comb of single blocks)
        float v = NOISE.GetNoise(x / a, y / (2.5f * a) + 31.7f) + 0.22f * NOISE.GetNoise(x / 6f + 77.1f, y / 7f)
                + 0.45f * NOISE.GetNoise(x / (3.5f * a) - 12.9f, y / (4f * a) + 55.3f);
        return v - (0.42f - 0.05f * Math.min(4, blocks)) - 1.5f * (1f - share(s));
    }

    /** What {@link #rock} grows by over a block towards a rock, about, and from where on that stands higher. */
    static final float RIM = 0.4f, HIGH = 0.28f;

    private static float smooth(float x) {
        return RiverRouter.smoothstepPublic(clamp01(x));
    }

    private static float clamp01(float x) {
        return Math.max(0f, Math.min(1f, x));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
