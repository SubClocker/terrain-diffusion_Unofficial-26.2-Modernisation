package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Steep water ({@code world.WorldBrooks.STEEP}): a river that comes down by a block and more within its own width stood as a flight
 * of one-block sills from bank to bank, a block of drop and a block or two of level water, for as long as it was steep. Large
 * rivers gather their fall: in the Grand Canyon half of the Colorado's lies in 9 % of its length, its pools fall less than 0.2 %
 * and none of its rapids more than 1.7 % (Leopold 1969, USGS Professional Paper 669-D). What is steeper than that by far, on a
 * wide river, is a chain of falls with pools between them.
 *
 * <p>So the level of such a stretch becomes a staircase: a drop, a pool, a drop. The drops stand {@link #APART} widths of the river
 * apart, each at the steepest place near by, and are as high as the water falls from one to the next. A pool stands at ONE level,
 * that of its lower end: the water is only ever lowered, by one drop at most, so it can stand over no bank, and where the
 * stretch ends the river has the level it had. At the edge of a router's cell that is the level the cell beside knows too; the drop
 * that follows stands just behind the edge, in the lower cell. The banks are laid afterwards, by {@link ValleyShape}, as
 * for any river, and what flows in comes down to the pool ({@link RiverRouter#meetRivers}).
 *
 * <p>A short stretch gets one drop. Where {@link Waterfalls} makes a fall, that stays as it is. Worlds of one block to the metre
 * are left out: two blocks are a riffle there.
 */
public final class SteepWater {
    /** Fall (m) within the river's own width from which on it comes down in drops and pools; at least a block, too, or there are no sills to gather. */
    static final float WITHIN_M = 3.75f;
    /** Narrowest river (m, and blocks) that does: on a brook a block wide every sill is a little fall already. */
    private static final float LEAST_M = 15f, LEAST_BLOCKS = 4f;
    /** Widths from one drop to the next (chosen; steps and pools of small streams stand one to four widths apart), and how uneven that is. */
    static final float APART = 1.5f, UNEVEN = 0.3f;
    /** Lowest and highest drop, shortest pool (blocks). */
    static final int LEAST_DROP = 2, MOST_DROP = 16, LEAST_POOL = 6;
    /** Length (m) of the river in which it drops: next to none, so that hardly a block's middle lies on it. */
    static final float LIP_M = 0.05f;
    /** Least (m) it falls over a lip: two blocks at the least, but levels are kept in whole metres. */
    private static final float DROP_M = 3f;
    /** Most the river may turn within its width where a drop stands: from bank to bank the water would drop at different places. */
    private static final float TURN = 0.35f;
    private static final float RES = RiverRouter.RES;

    private SteepWater() {
    }

    /** A steep stretch of a reach, from {@code a} to {@code b} (m along it). */
    record Stretch(int reach, float a, float b) {
    }

    /** The steep stretches of a cell's rivers. */
    static List<Stretch> stretches(List<RiverRouter.Reach> reaches, float bm) {
        List<Stretch> out = new ArrayList<>();
        for (int idx = 0; idx < reaches.size(); idx++) {
            RiverRouter.Reach r = reaches.get(idx);
            if (r.n < 2 || r.discharge == null || r.kind == RiverRouter.OXBOW || r.kind == RiverDelta.ARM || r.kind == RiverRouter.OUTLET) continue;
            if (r.level[0] - r.level[r.n - 1] < LEAST_DROP * bm) continue;
            stretches(r, idx, bm, out);
        }
        return out;
    }

    private static void stretches(RiverRouter.Reach r, int idx, float bm, List<Stretch> out) {
        float least = Math.max(LEAST_M, LEAST_BLOCKS * bm), drop = Math.max(WITHIN_M, bm), first = r.along[0], last = r.along[r.n - 1], step = Math.max(2f, bm);
        float a = Float.NaN, b = 0f;
        for (float s = first; ; s = Math.min(last, s + step)) {
            float w = 2f * at(r, r.halfWidth, s), h = 0.5f * Math.max(w, 2f * bm);
            float s0 = Math.max(first, s - h), s1 = Math.min(last, s + h);
            // (its fall within its width; by an end of the reach, of what there is of it)
            if (w >= least && s1 > s0 && (at(r, r.level, s0) - at(r, r.level, s1)) / (s1 - s0) * w >= drop) {
                if (Float.isNaN(a)) a = s0;
                else if (s0 - b > APART * w) {
                    add(r, idx, a, b, bm, out);
                    a = s0;
                }
                b = s1;
            }
            if (s >= last) break;
        }
        if (!Float.isNaN(a)) add(r, idx, a, b, bm, out);
    }

    /** Takes a stretch in, without the gentle water at its ends that only lay within a width of the steep. */
    private static void add(RiverRouter.Reach r, int idx, float a, float b, float bm, List<Stretch> out) {
        float la = at(r, r.level, a), lb = at(r, r.level, b), off = Math.min(0.25f * bm, 0.02f * (la - lb));
        for (int k = 0; k < r.n; k++) if (r.along[k] > a && r.along[k] < b && r.level[k] >= la - off) a = r.along[k];
        for (int k = r.n - 1; k >= 0; k--) if (r.along[k] < b && r.along[k] > a && r.level[k] <= lb + off) b = r.along[k];
        if (b - a > 1f && blocks(at(r, r.level, a), bm) - blocks(at(r, r.level, b), bm) >= LEAST_DROP) out.add(new Stretch(idx, a, b));
    }

    /**
     * Lays the staircases.
     *
     * @param reaches  the cell's courses with their settled levels; those that change are replaced
     * @param steep    their steep stretches
     * @param oi       what the courses' positions are counted from
     * @return the reaches that changed (now in {@code reaches})
     */
    static List<RiverRouter.Reach> lay(List<RiverRouter.Reach> reaches, List<Stretch> steep, int oi, int oj, float bm) {
        List<RiverRouter.Reach> changed = new ArrayList<>();
        for (int idx = 0; idx < reaches.size(); idx++) {
            RiverRouter.Reach r = reaches.get(idx), x = r;
            for (Stretch t : steep) {
                if (t.reach != idx) continue;
                float[] lips = lips(r, t, oi, oj, bm);
                if (lips != null) x = stairs(x, r, lips, t.b);
            }
            if (x == r) continue;
            reaches.set(idx, x);
            changed.add(x);
        }
        return changed;
    }

    /** Where (m along the reach) the water of a stretch drops, from the first at its upper end down; null: nowhere. */
    static float[] lips(RiverRouter.Reach r, Stretch t, int oi, int oj, float bm) {
        // the way down the stretch in distances between two drops
        int parts = Math.max(8, Math.min(4000, Math.round((t.b - t.a) / (0.5f * bm))));
        float ds = (t.b - t.a) / parts;
        float[] way = new float[parts + 1];
        for (int p = 1; p <= parts; p++) way[p] = way[p - 1] + ds / Math.max(APART * 2f * at(r, r.halfWidth, t.a + (p - 0.5f) * ds), LEAST_POOL * bm);
        int drop = blocks(at(r, r.level, t.a), bm) - blocks(at(r, r.level, t.b), bm);
        int many = Math.max(1, Math.max(Math.round(way[parts]), (drop + MOST_DROP - 1) / MOST_DROP));
        many = Math.max(1, Math.min(many, Math.min(drop / LEAST_DROP, (int) ((t.b - t.a) / (LEAST_POOL * bm)))));
        List<Float> lips = new ArrayList<>();
        lips.add(t.a);
        for (int m = 1, p = 0; m < many; m++) {
            float to = way[parts] * m / many, half = UNEVEN * way[parts] / many;
            while (p < parts && way[p] < to - half) p++;
            float best = -1e9f, where = Float.NaN;
            for (int q = p; q <= parts && way[q] <= to + half; q++) {
                float s = t.a + q * ds, w = 2f * at(r, r.halfWidth, s), near = Math.max(bm, 0.15f * w);
                float fall = (at(r, r.level, Math.max(t.a, s - near)) - at(r, r.level, Math.min(t.b, s + near))) / (2f * near) * (t.b - t.a) / (drop * bm);
                float turn = Math.abs(at(r, r.curvature, s)) * w;
                float u = (way[q] - to) / Math.max(1e-6f, half);
                float good = Math.min(3f, fall) + 0.6f * Waterfalls.hash(oi + (double) at(r, r.i, s), oj + (double) at(r, r.j, s), 0x57E9) - 0.3f * u * u - 8f * Math.max(0f, turn - TURN);
                if (good > best) {
                    best = good;
                    where = s;
                }
            }
            if (!Float.isNaN(where)) lips.add(where);
        }
        // no drop lower than two blocks: it goes in with the next one up; none far higher than the highest, where there is room for one more
        for (boolean again = true; again && lips.size() > 1; ) {
            again = false;
            for (int m = lips.size() - 1; m >= 0; m--) {
                if (high(r, lips, m, t.b, bm) >= LEAST_DROP) continue;
                lips.remove(Math.max(1, m));
                again = true;
                break;
            }
        }
        for (int m = 0; m < lips.size() && lips.size() < 200; m++) {
            float a = lips.get(m), b = m + 1 < lips.size() ? lips.get(m + 1) : t.b;
            if (high(r, lips, m, t.b, bm) <= MOST_DROP || b - a < 2f * LEAST_POOL * bm) continue;
            float half = 0.5f * (at(r, r.level, a) + at(r, r.level, b)), s = a;
            while (s < b && at(r, r.level, s) > half) s += ds;
            lips.add(m + 1, Math.max(a + LEAST_POOL * bm, Math.min(b - LEAST_POOL * bm, s)));
            if (high(r, lips, m, t.b, bm) < LEAST_DROP || high(r, lips, m + 1, t.b, bm) < LEAST_DROP) lips.remove(m + 1);   // (all of it at one spot)
            else m--;
        }
        if (high(r, lips, 0, t.b, bm) < LEAST_DROP) return null;
        float[] out = new float[lips.size()];
        for (int m = 0; m < out.length; m++) out[m] = lips.get(m);
        return out;
    }

    /** How high (blocks) the water drops at a lip: from the level it comes to it with to that at the next. */
    private static int high(RiverRouter.Reach r, List<Float> lips, int m, float end, float bm) {
        return blocks(at(r, r.level, lips.get(m)), bm) - blocks(at(r, r.level, m + 1 < lips.size() ? lips.get(m + 1) : end), bm);
    }

    /** Reach x (reach r, perhaps with staircases already) with drops at {@code lips} and pools between them, the last one to {@code end}. */
    private static RiverRouter.Reach stairs(RiverRouter.Reach x, RiverRouter.Reach r, float[] lips, float end) {
        if (x == r) x = Waterfalls.copy(r);
        for (int m = lips.length - 1; m >= 0; m--) {
            float s = lips[m], to = m + 1 < lips.length ? lips[m + 1] : end, pool = at(r, r.level, to), over = at(r, r.level, s);
            x = with(x, s);
            x = with(x, s + LIP_M);
            for (int k = 0; k < x.n; k++) if (x.along[k] > s && x.along[k] < to) x.level[k] = Math.min(x.level[k], pool);
            for (int k = 0; k < x.n; k++) if (x.along[k] == s) x.level[k] = Math.min(x.level[k], over);
        }
        return with(x, end);
    }

    /** River {@code valley} with the levels of {@code laid}, the same course with drops, or null where its course is another by now. */
    static RiverRouter.Reach in(RiverRouter.Reach valley, RiverRouter.Reach laid) {
        RiverRouter.Reach x = Waterfalls.copy(valley);
        for (int k = 0; k < laid.n; k++) x = with(x, laid.along[k]);
        if (!Arrays.equals(x.along, laid.along)) return null;
        System.arraycopy(laid.level, 0, x.level, 0, laid.n);
        return x;
    }

    /** A copy of the reach with a vertex at s (m along it), or itself where it has one. */
    private static RiverRouter.Reach with(RiverRouter.Reach r, float s) {
        int k = 0;
        while (k < r.n && r.along[k] < s) k++;
        if (k == 0 || k == r.n || r.along[k] == s) return r;
        RiverRouter.Reach x = Waterfalls.insertVertex(r, k - 1, (s - r.along[k - 1]) / (r.along[k] - r.along[k - 1]));
        x.along[k] = s;
        x.meandered = r.meandered;
        return x;
    }

    /** Steepest the land beside a pool rises towards the next one above, by its distance from the water and over its own slope: so far from the water stands rock beside a drop. */
    static final float ROCK = 1f;
    /** Below a drop the land beside a pool begins to rise like that a little farther from the water with every so many metres downstream. */
    private static final float FLOOR = 3f;

    /**
     * The land beside a river that drops from pool to pool. By the water it follows each pool, but a valley's sides know nothing of
     * where the water drops: farther out they run on evenly, from the level above a drop to that above the next, as they did beside
     * the water before. Only at the drop itself does a wall of rock stand beside it, no longer than it is high.
     */
    public static final class Sides {
        /** The drops, downstream: where (m along the reach), how high (m), how far it is to the end of the pool below. */
        private final float[] at, high, way;

        private Sides(float[] at, float[] high, float[] way) {
            this.at = at;
            this.high = high;
            this.way = way;
        }

        /** Those of a reach, or null where it has no such drop. */
        public static Sides of(RiverRouter.Reach r) {
            float bm = RiverRouter.RES / WorldScaleManager.getCurrentScale();   // (the world's, not that of the cells the ground is worked out on)
            int m = 0;
            for (int k = 0; k + 1 < r.n; k++) if (drop(r, k)) m++;
            if (m == 0) return null;
            float[] at = new float[m], high = new float[m], way = new float[m];
            m = 0;
            for (int k = 0; k + 1 < r.n; k++) {
                if (!drop(r, k)) continue;
                at[m] = r.along[k];
                high[m] = r.level[k] - r.level[k + 1];
                // to the end of its pool, where the river was at that level before
                int e = k + 1;
                while (e + 1 < r.n && r.level[e + 1] >= r.level[k + 1] - 0.01f) e++;
                way[m] = Math.max(bm, Math.min(r.along[e] - r.along[k], 3f * APART * r.halfWidth[k]));
                m++;
            }
            return new Sides(at, high, way);
        }

        /** How far (m) the water stands under the river's even course at s (m along the reach). */
        public float deep(float s) {
            int k = above(s);
            return k < 0 ? 0f : Math.max(0f, high[k] * (1f - (s - at[k]) / way[k]));
        }

        /**
         * How far (m) under that course the land {@code out} metres from the water still goes by: as far as the water, right beside it, and
         * less and less away from it. (So much deeper the river may have cut into the land there, too.)
         */
        public float under(float s, float out) {
            int k = above(s);
            return k < 0 ? 0f : Math.max(0f, deep(s) - ROCK * Math.max(0f, out - (s - at[k]) / FLOOR));
        }

        /** The last drop above s, or -1. */
        private int above(float s) {
            int k = Arrays.binarySearch(at, s);
            return k >= 0 ? k - 1 : -k - 2;
        }
    }

    /** Whether the reach drops as laid here between vertex k and the next: the water beside it stands above or below, never between. */
    public static boolean drop(RiverRouter.Reach r, int k) {
        return r.along[k + 1] - r.along[k] < 2f * LIP_M && r.level[k] - r.level[k + 1] > DROP_M;
    }

    /** Whether reach r drops as laid here anywhere from {@code a} to {@code b} (m along it). */
    static boolean drops(RiverRouter.Reach r, float a, float b) {
        for (int k = 0; k + 1 < r.n; k++) {
            if (r.along[k] >= a && r.along[k] <= b && drop(r, k)) return true;
        }
        return false;
    }

    /** The block water at a level (m) stands in: a tile keeps its heights in whole metres. */
    private static int blocks(float level, float bm) {
        return (int) Math.floor(Math.floor(level) / bm);
    }

    /** What the reach's vertices have of {@code v} at s (m along it). */
    private static float at(RiverRouter.Reach r, float[] v, float s) {
        float[] al = r.along;
        int lo = 0, hi = r.n - 1;
        if (s <= al[0]) return v[0];
        if (s >= al[hi]) return v[hi];
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (al[m] <= s) lo = m;
            else hi = m;
        }
        float d = al[hi] - al[lo];
        return d > 0f ? v[lo] + (s - al[lo]) / d * (v[hi] - v[lo]) : v[lo];
    }
}
