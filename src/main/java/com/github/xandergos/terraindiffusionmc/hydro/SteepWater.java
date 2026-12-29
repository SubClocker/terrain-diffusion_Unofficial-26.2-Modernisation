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
    /** Shortest pool (widths) where a lip went upstream: two lips bowed and broken by joints must not meet. */
    private static final float NARROW = 0.3f;
    /** How far (blocks) the land right beside a pool may lie under its water: a bank holds that much. Beyond, the water would pour out sideways. */
    private static final float HANGS = 2.5f;
    private static final float RES = RiverRouter.RES;

    private SteepWater() {
    }

    /** The ground (m) at a place, counted from where the courses' positions are. */
    interface Ground {
        float at(float i, float j);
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

    /** Leaves out the stretches where the cell's courses, as they lie in their valleys, get a waterfall. */
    static void leaveFalls(List<Stretch> steep, RiverRouter.CellRivers in, float bm) {
        for (Stretch f : Waterfalls.zones(in, bm)) steep.removeIf(s -> s.reach == f.reach && s.a < f.b && f.a < s.b);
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
     * @param valleys  the same courses as they lie in their valleys, as wide as the blocks get them
     * @param ground   the ground those lie in; null: any bank holds
     * @return the reaches that changed (now in {@code reaches})
     */
    static List<RiverRouter.Reach> lay(List<RiverRouter.Reach> reaches, List<Stretch> steep, int oi, int oj, float bm, List<RiverRouter.Reach> valleys, Ground ground) {
        List<RiverRouter.Reach> changed = new ArrayList<>();
        for (int idx = 0; idx < reaches.size(); idx++) {
            RiverRouter.Reach r = reaches.get(idx), x = r;
            for (Stretch t : steep) {
                if (t.reach != idx) continue;
                float[] lips = lips(r, t, oi, oj, bm);
                if (lips == null) continue;
                float[] pools = new float[lips.length];
                for (int m = 0; m < lips.length; m++) pools[m] = at(r, r.level, m + 1 < lips.length ? lips[m + 1] : t.b);
                int many = ground == null ? lips.length : hold(valleys.get(idx), lips, pools, ground, bm);
                x = stairs(x, r, Arrays.copyOf(lips, many), pools, t.b);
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

    /**
     * Ends each pool where the land beside it no longer holds it. The river ran down evenly there, and by low ground its water stood over
     * its bank and came down with it at the very edge; a pool as high as the river was at the lip poured over that edge all along it. So
     * the lip goes upstream to where the low bank begins, those above it move together as they stood, and every pool keeps its level.
     *
     * @param v     the course in its valley
     * @param lips  where the water drops; changed
     * @param pools the level of the pool below each; changed
     * @return how many drops are left: a pool with no room above its low bank goes, and the drop before it falls on to the next
     */
    private static int hold(RiverRouter.Reach v, float[] lips, float[] pools, Ground ground, float bm) {
        int n = lips.length;
        for (int m = 1, kept = 0, tries = 0; m < n; m++) {
            float level = pools[m - 1], was = lips[m], to = was, top = lips[0];
            for (float s = lips[m - 1] + 0.5f * bm; s < to; s += bm) if (bank(v, s, ground, bm) < level - HANGS * bm) to = s - bm;
            if (to == was) continue;
            float room = Math.max(LEAST_POOL * bm, NARROW * 2f * at(v, v.halfWidth, was)), over = m > 1 ? pools[m - 2] : at(v, v.level, top);
            to = Math.max(to, lips[kept] + (m - kept) * room);
            if (to >= was || to - lips[m - 1] < room && tries >= n) {
                // no room for all of them: one pool less, if that makes no drop higher than the highest
                if (blocks(over, bm) - blocks(pools[m], bm) > MOST_DROP) continue;
                pools[m - 1] = pools[m];
                System.arraycopy(lips, m + 1, lips, m, n - m - 1);
                System.arraycopy(pools, m + 1, pools, m, n - m - 1);
                n--;
                m--;
                continue;
            }
            float from = lips[kept], share = (to - from) / (was - from);
            for (int k = kept + 1; k < m; k++) lips[k] = from + (lips[k] - from) * share;
            lips[m] = to;
            if (m > kept + 1 && tries++ < n) m = kept;   // (those moved may have come by low land in turn)
            else kept = m;
        }
        return n;
    }

    /** The lower bank (m) of a river at s (m along it): the ground a block and two blocks from its water, on either side. */
    private static float bank(RiverRouter.Reach r, float s, Ground ground, float bm) {
        int k = 0;
        while (k + 2 < r.n && r.along[k + 1] < s) k++;
        while (k > 0 && r.along[k + 1] - r.along[k] < 1f) k--;
        float di = r.i[k + 1] - r.i[k], dj = r.j[k + 1] - r.j[k], l = (float) Math.sqrt(di * di + dj * dj);
        if (!(l > 0f)) return Float.MAX_VALUE;
        float i = at(r, r.i, s), j = at(r, r.j, s), hw = at(r, r.halfWidth, s), low = Float.MAX_VALUE;
        for (int a = -1; a <= 1; a += 2)
            for (int b = 1; b <= 2; b++) {
                float o = a * (hw + b * bm) / (RES * l);
                low = Math.min(low, ground.at(i + dj * o, j - di * o));
            }
        return low;
    }

    /** How high (blocks) the water drops at a lip: from the level it comes to it with to that at the next. */
    private static int high(RiverRouter.Reach r, List<Float> lips, int m, float end, float bm) {
        return blocks(at(r, r.level, lips.get(m)), bm) - blocks(at(r, r.level, m + 1 < lips.size() ? lips.get(m + 1) : end), bm);
    }

    /** Reach x (reach r, perhaps with staircases already) with drops at {@code lips}, below each a pool at the level given, the last one to {@code end}. */
    private static RiverRouter.Reach stairs(RiverRouter.Reach x, RiverRouter.Reach r, float[] lips, float[] pools, float end) {
        if (x == r) x = Waterfalls.copy(r);
        for (int m = lips.length - 1; m >= 0; m--) {
            float s = lips[m], to = m + 1 < lips.length ? lips[m + 1] : end, pool = pools[m], over = m > 0 ? pools[m - 1] : at(r, r.level, s);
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
        x.under = new float[x.n];
        for (int k = 0; k < x.n; k++) x.under[k] = Math.max(0f, at(valley, valley.level, x.along[k]) - x.level[k]);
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
        /** The drops, downstream: where (m along the reach), the level above (m), how high (m), how far it is to the end of the pool below. */
        private final float[] at, top, high, way;
        /** How far under the even course the water stands ({@link RiverRouter.Reach#under}), and where (m along the reach); null: taken to even out along each pool. */
        private final float[] under, along;

        private Sides(float[] at, float[] top, float[] high, float[] way, RiverRouter.Reach r) {
            this.under = r.under;
            this.along = r.along;
            this.at = at;
            this.top = top;
            this.high = high;
            this.way = way;
        }

        /** Those of a reach, or null where it has no such drop. */
        public static Sides of(RiverRouter.Reach r) {
            float bm = RiverRouter.RES / WorldScaleManager.getCurrentScale();   // (the world's, not that of the cells the ground is worked out on)
            int m = 0;
            for (int k = 0; k + 1 < r.n; k++) if (drop(r, k)) m++;
            if (m == 0) return null;
            float[] at = new float[m], top = new float[m], high = new float[m], way = new float[m];
            m = 0;
            for (int k = 0; k + 1 < r.n; k++) {
                if (!drop(r, k)) continue;
                at[m] = r.along[k];
                top[m] = r.level[k];
                high[m] = r.level[k] - r.level[k + 1];
                // to the end of its pool, where the river was at that level before
                int e = k + 1;
                while (e + 1 < r.n && r.level[e + 1] >= r.level[k + 1] - 0.01f) e++;
                way[m] = Math.max(bm, Math.min(r.along[e] - r.along[k], 3f * APART * r.halfWidth[k]));
                m++;
            }
            return new Sides(at, top, high, way, r);
        }

        /**
         * The level of the pool at s, where a column of water has {@code level}: the water of a block a drop runs through stands below it all
         * over, and land that went by it there ran down the valley's side in a groove along the line of the drop.
         */
        public float pool(float s, float level) {
            int k = above(s);
            if (k >= 0 && level > top[k] - 0.5f * high[k]) return top[k] - high[k];
            return ++k < at.length && level < top[k] - 0.5f * high[k] ? top[k] : level;
        }

        /** Whether a pool lies at s (m along the reach). */
        public boolean pools(float s) {
            int k = above(s);
            return k >= 0 && s - at[k] <= way[k];
        }

        /** How far (m) the water stands under the river's even course at s (m along the reach). */
        public float deep(float s) {
            int k = above(s);
            if (k < 0) return 0f;
            if (under == null) return Math.max(0f, high[k] * (1f - (s - at[k]) / way[k]));
            int v = Arrays.binarySearch(along, s);
            if (v < 0) v = -v - 2;
            if (v < 0 || v + 1 >= along.length) return under[Math.max(0, Math.min(v, along.length - 1))];
            float d = along[v + 1] - along[v];
            return under[v] + (d > 0f ? (s - along[v]) / d : 0f) * (under[v + 1] - under[v]);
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

    /** Most a lip bends back in the middle, and most it stands uneven between its joints, by the river's width (both chosen): a quarter of it together. */
    static final float BOW = 0.17f, JOINTS = 0.08f;
    /** How wide the pieces between two joints are: by the river's width, and in blocks at the least (chosen). */
    private static final float PIECE = 0.08f, PIECES = 0.12f, PIECE_LEAST = 3f;
    /** Rivers (blocks wide) from which on lips begin to bend, and from which on they do in full. */
    private static final float BENDS = 6f, BENT = 14f;

    /**
     * The line each drop runs along from bank to bank. Straight across it looks like a weir somebody built. A real lip wears back
     * fastest where most of the water goes over, so it bows upstream in the middle (Gilbert 1907 on the Horseshoe Fall), and it breaks
     * off along the joints of its rock, piece by piece. It never stands farther down than laid, only up to a quarter of the width
     * farther up, so the water is still only lowered; and it is straight where the level is held close by: at the edge of the cell.
     */
    public static final class Lips {
        /** The drops, downstream: where (m along the reach), how high (m), over which way (m) above and below the water runs along with them. */
        private final float[] at, high, up, down;
        /** How far (m) each stands back: at most in the middle of its bow, and by its joints; where that middle is (-1 to 1). */
        private final float[] bow, uneven, middle;
        /** The point of the river's middle each stands at (native px), the way the river takes over it (a unit vector), and its width (m). */
        private final float[] ci, cj, ti, tj, wide;
        /** The joints of each (-1 to 1 across the river), and how far (0 to 1) the piece after each stands back at its left and right end. */
        private final float[][] joint, left, right;

        private Lips(int m) {
            at = new float[m];
            high = new float[m];
            up = new float[m];
            down = new float[m];
            bow = new float[m];
            uneven = new float[m];
            middle = new float[m];
            ci = new float[m];
            cj = new float[m];
            ti = new float[m];
            tj = new float[m];
            wide = new float[m];
            joint = new float[m][];
            left = new float[m][];
            right = new float[m][];
        }

        /** Those of a reach whose level is held at {@code held} (m along it, upwards, its ends among them), or null where it has no such drop. */
        public static Lips of(RiverRouter.Reach r, float[] held) {
            float bm = RiverRouter.RES / WorldScaleManager.getCurrentScale();   // (the world's, as in Sides)
            int m = 0;
            for (int k = 0; k + 1 < r.n; k++) if (drop(r, k)) m++;
            if (m == 0) return null;
            Lips l = new Lips(m);
            m = 0;
            for (int k = 0; k + 1 < r.n; k++) {
                if (!drop(r, k)) continue;
                float s = r.along[k], w = 2f * r.halfWidth[k], above = s - held[0], below = held[held.length - 1] - s, mouth = Float.MAX_VALUE;
                for (int q = 1; q + 1 < held.length && held[q] <= s; q++) mouth = s - held[q];
                l.at[m] = s;
                l.high[m] = r.level[k] - r.level[k + 1];
                // (never past the end of the reach nor half way to the next drop; and by the bank not past the mouth of what flows in there)
                float free = Math.min(0.9f * above, m > 0 ? 0.5f * (s - l.at[m - 1]) : Float.MAX_VALUE);
                float much = Math.min(RiverRouter.smoothstepPublic(clamp01((w / bm - BENDS) / (BENT - BENDS))), free / ((BOW + JOINTS) * w));
                int salt = Math.round(4f * r.level[k]) * 64;
                l.bow[m] = BOW * (0.8f + 0.2f * random(r, k, salt)) * w * much;
                l.uneven[m] = Math.min(JOINTS * w * much, 0.9f * mouth);
                l.middle[m] = 0.5f * random(r, k, salt + 1) - 0.25f;
                l.up[m] = Math.min(w, above);
                l.down[m] = Math.min(w, below);
                l.ci[m] = r.i[k];
                l.cj[m] = r.j[k];
                l.wide[m] = w;
                float di = SteepWater.at(r, r.i, s + 0.25f * w) - SteepWater.at(r, r.i, s - 0.25f * w);
                float dj = SteepWater.at(r, r.j, s + 0.25f * w) - SteepWater.at(r, r.j, s - 0.25f * w), dl = Math.max(1e-6f, (float) Math.hypot(di, dj));
                l.ti[m] = di / dl;
                l.tj[m] = dj / dl;
                l.pieces(m, r, k, salt, Math.max(PIECE, PIECE_LEAST * bm / w), Math.max(PIECES, 0.5f * PIECE_LEAST * bm / w));
                m++;
            }
            return l;
        }

        /** The joints of drop m, {@code least} to {@code least + more} of the width apart. */
        private void pieces(int m, RiverRouter.Reach r, int k, int salt, float least, float more) {
            float[] j = new float[(int) Math.ceil(1f / least) + 1], a = new float[j.length], b = new float[j.length];
            int n = 0;
            for (float u = -1f; u < 1f - least && n < j.length; n++) {
                j[n] = u;
                a[n] = random(r, k, salt + 4 + 3 * n);
                b[n] = clamp01(a[n] + 0.6f * (random(r, k, salt + 5 + 3 * n) - 0.5f));
                u += 2f * (least + more * random(r, k, salt + 6 + 3 * n));
            }
            joint[m] = Arrays.copyOf(j, n);
            left[m] = Arrays.copyOf(a, n);
            right[m] = Arrays.copyOf(b, n);
        }

        private static float random(RiverRouter.Reach r, int k, int salt) {
            return Waterfalls.hash(16.0 * r.i[k], 16.0 * r.j[k], salt);
        }

        /** How far (m) upstream of its place on the middle's course drop k stands, u of the half width from the middle (-1 to 1). */
        public float back(int k, float u) {
            float c = middle[k], v = (u - c) / (u < c ? -1f - c : 1f - c);
            int q = Arrays.binarySearch(joint[k], u);
            if (q < 0) q = Math.max(0, -q - 2);
            float a = joint[k][q], b = q + 1 < joint[k].length ? joint[k][q + 1] : 1f, t = b > a ? clamp01((u - a) / (b - a)) : 0f;
            return bow[k] * (1f - v * v) + uneven[k] * (left[k][q] + t * (right[k][q] - left[k][q]));
        }

        private static float ease(float x) {
            return RiverRouter.smoothstepPublic(clamp01(x));
        }

        /**
         * How far (m) along the river a column lies, native px (i, j) from the course's origin, where its nearest piece of the course says
         * {@code s}: near a drop as far as it stands from the line across the river there. (Where
         * the river widens, columns above a drop belong to the wider piece below it, and a bent lip ran on up the river in a slot.) A drop
         * at the very start of the reach is left out: what lies above it is another river's.
         *
         * @param across in and out: how far (m) from the middle of the river, as {@code (i - i0) * dj - (j - j0) * di} is signed
         */
        public float along(float i, float j, float s, float[] across) {
            // the nearest line above the column and the nearest below it
            int above = -1, below = -1;
            float a0 = 0f, b0 = 0f, a1 = 0f, b1 = 0f;
            for (int k = 0; k < at.length; k++) {
                if (up[k] <= 0f || Math.abs(s - at[k]) > 2f * wide[k]) continue;
                float y = (i - ci[k]) * RiverRouter.RES, x = (j - cj[k]) * RiverRouter.RES, a = y * ti[k] + x * tj[k], b = y * tj[k] - x * ti[k];
                if (a >= 0f && (above < 0 || a < a0)) {
                    above = k;
                    a0 = a;
                    b0 = b;
                } else if (a < 0f && (below < 0 || a > a1)) {
                    below = k;
                    a1 = a;
                    b1 = b;
                }
            }
            if (above < 0 && below < 0) return s;
            int best = below < 0 || above >= 0 && a0 <= -a1 ? above : below;
            float a = best == above ? a0 : a1, b = best == above ? b0 : b1, place = at[best] + a;
            if (above >= 0 && below == above + 1) {
                // between two lines, which need not run alongside: from one to the other
                float f = a0 / Math.max(1e-3f, a0 - a1);
                place = at[above] + f * (at[below] - at[above]);
                b = b0 + f * (b1 - b0);
            }
            // half a width from the drop its nearest place counts again; in the river itself only where that is as far on the same side of it
            float w = wide[best], by = s - at[best], out = Math.abs(b) / w;
            float g = (1f - ease((Math.abs(a) / w - 0.35f) / 0.3f)) * (1f - ease(2f * out - 2f));
            if (a * by <= 0f || Math.abs(by) < Math.abs(a)) g = Math.max(g, (1f - ease((Math.abs(a) / w - 1.2f) / 0.3f)) * (1f - ease((out - 0.55f) / 0.3f)));
            g *= 1f - ease(2f * Math.abs(by) / w - 3f);
            across[0] += g * (b - across[0]);
            float to = s + g * (place - s), first = at[0] + 0.1f;
            return up[0] <= 0f && s > first ? Math.max(first, to) : to;   // (above a drop at its start the reach has no water to give)
        }

        /**
         * The place (m along the middle) whose level the water at s and u takes: the drops stand where they do across the river, the
         * pools reach from one to the next. Farther from them than a width it is {@code other}.
         */
        public float way(float s, float u, float other) {
            int k = Arrays.binarySearch(at, s);
            if (k < 0) k = -k - 1;
            float next = 0f;
            for (; k < at.length; k++) {
                next = at[k] - back(k, u);
                if (next >= s) break;
            }
            float last = k > 0 ? at[k - 1] - back(k - 1, u) : 0f;
            if (k > 0 && k < at.length && next - last <= down[k - 1] + up[k]) {
                float a = at[k - 1] + 2f * LIP_M, b = at[k];
                return a + (s - last) / Math.max(1e-3f, next - last) * (b - a);
            }
            float to = other;
            if (k > 0) {
                float t = RiverRouter.smoothstepPublic(clamp01((s - last) / Math.max(1e-3f, down[k - 1])));
                to = Math.max(at[k - 1] + 2f * LIP_M, at[k - 1] + s - last + t * (to - (at[k - 1] + s - last)));
            }
            if (k < at.length) {
                float ease = up[k] - (at[k] - next), t = RiverRouter.smoothstepPublic(clamp01((next - s) / Math.max(1e-3f, ease)));
                to = Math.min(at[k], at[k] - next + s + t * (to - (at[k] - next + s)));
            }
            return to;
        }

        /**
         * How far below the last drop above it a place lies on the middle's course: 0 at its foot, 1 as far from it as it is high (three
         * blocks at the least) and more in the rest of its pool; -1 beyond that, a width below it.
         */
        public float foot(float s, float bm) {
            int k = Arrays.binarySearch(at, s);
            k = k >= 0 ? k - 1 : -k - 2;
            return k < 0 || s - at[k] > down[k] ? -1f : (s - at[k]) / Math.max(3f * bm, high[k]);
        }

        private static float clamp01(float x) {
            return Math.max(0f, Math.min(1f, x));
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
