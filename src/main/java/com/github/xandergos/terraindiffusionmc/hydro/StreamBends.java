package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.Arrays;
import java.util.List;

/**
 * Metre worlds: gives small streams the bends their flow makes.
 *
 * <p>A stream's course is found on 30 m ground and swings in waves of 80 m or more
 * ({@code RiverRouter.STREAM_WAVE_MIN_M}): right for worlds where a brook is drawn a block of 3.75 m or more wide, dead
 * straight over dozens of widths where a block is a metre. Here that course is only the guide (which valley, which
 * confluence, which level), and the stream is laid about it bend by bend:
 * <ul>
 *   <li>Every half bend is a piece of Langbein and Leopold's (1966) sine-generated curve with a length and a greatest
 *       angle of its own: a wave of about {@link #WAVE} widths, the angle from the sinuosity the slope allows
 *       ({@link #sinuosity}), so mountain brooks hardly bend. Lively stretches change with calm ones every twenty to
 *       fifty widths. Between two bends the channel now and then
 *       runs straight for three to five widths (a riffle), and the whole drifts slowly to either side, so no two
 *       stretches are alike.</li>
 *   <li>It begins at the very edge of a cell: the point, the level and the direction of a crossing stay, the straight
 *       corridor behind it does not.</li>
 *   <li>It moves only so far that it stays on its ground ({@link Look#ground}), never tighter than its guide turns, and
 *       never more than half the way to another stream or to another stretch of itself, less both channels: so no bend
 *       cuts into the next one and no two brooks touch. Where a side stream comes in, the stream stays on its guide.</li>
 *   <li>Channels wider than {@link Look#wide} swing in waves of twelve widths already and keep their course; it eases in
 *       from {@link Look#narrow}.</li>
 * </ul>
 * Water levels go with the place along the guide, so they only fall downstream, over the longer way. A pure function of
 * the cell's streams, its ground and the seed. All lengths in metres, places from the cell's corner.
 */
final class StreamBends {
    /** Wavelength of the bends down the valley (channel widths, at least {@link Look#least} metres each), and how far a stream leaves its guide at most. */
    static final float WAVE = 12f, REACH = 5f;
    /** Furthest (m) a guide's end may lie from the course it joins. */
    static final float MEET_M = 60f;
    /** Bends come in groups: the sinuosity over level (as a share of the slope's) in the calmest stretch, what the liveliest has more, how sharply they part. */
    private static final double CALM = 0.1, LIVELY = 2.1, GROUPS = 1.6;

    /**
     * The size of what is drawn.
     *
     * @param least   width (m) a narrower channel is reckoned with where the size of its bends is meant
     * @param drawn   width (m) the narrowest channel takes up on the ground
     * @param narrow  channel width (m) up to which a stream is laid bend by bend
     * @param wide    and from which its course stays as it is
     * @param ground  how much higher or lower (m) than its guide's the ground of the course may lie
     * @param lower   how much lower (m) where that is not well above the water already
     * @param apart   bank (m) that stays between two channels
     * @param line    how far (m) the course as kept may lie off the course as laid
     * @param lengths spread of the bends' lengths (as a power of e)
     * @param swings  spread of their sinuosity (the same)
     * @param riffles share of the bends with a riffle after them
     * @param drift   slow drift to either side (radians)
     */
    record Look(float least, float drawn, float narrow, float wide, float ground, float lower, float apart, float line,
                double lengths, double swings, double riffles, double drift) {
        /** One block a metre: bends as large as nature's. */
        static final Look METRE = new Look(1.5f, 1.5f, 5f, 8f, 0.6f, 0.35f, 1f, 0.12f, 0.45, 0.45, 0.3, 0.45);
        /** Shortest wave (blocks) that looks round where a brook is a single, larger block wide. */
        static final float ROUND = 20f;

        /**
         * Blocks of {@code b} metres: a brook is one block wide whatever its flow, and nature's bends of two or three
         * blocks would be square steps. So the shortest wave is {@link #ROUND} blocks, evener and with fewer riffles.
         *
         * <p>Steep brooks still run straight, as they do in nature. Measured on 13 recorded cells at scale 8, in pieces of more
         * than 25 blocks: 14 of 22 on slopes over 10 % and 5 on 2 to 5 % (the longest 41 blocks), which is meant to be so;
         * under 2 % only 3 in 191 km, of 26 to 28 blocks, each the flank between two bends.
         */
        static Look blocks(float b) {
            return new Look(ROUND * b / WAVE, b, 7f, 12f, Math.min(1.5f, 0.4f * b), Math.min(0.9f, 0.25f * b), 1.5f * b, Math.max(0.12f, 0.1f * b),
                    0.2, 0.3, 0.12, 0.25);
        }
    }

    private static final double MOST_ANGLE = 1.35;
    private static final float BIN = 32f, RIM = 160f;
    private static final int ROUNDS = 7;

    /** Relief version 7: sinuosity a stream winds with on level ground, falling with its slope ({@link #sinuosity}). */
    static final float LEVEL_SINUOSITY = 1.45f;

    private StreamBends() {
    }

    /**
     * Relief version 7: the sinuosity a stream winds with at a slope s (m/m), after Rosgen's
     * (1994) stream types: 1.45 on level valley floors (C, E), 1.2 at 2 % (B), 1.1 at 5 %
     * and 1.06 at 10 % (A).
     */
    static float sinuosity(float s) {
        return 1f + (LEVEL_SINUOSITY - 1f) / (1f + Math.max(0f, s) / 0.015f);
    }

    /** The height of the ground (m) at a place of the cell. */
    interface Ground {
        float at(float y, float x);
    }

    /** Numbers from 0 to 1 that belong to a stream. */
    interface Dice {
        float roll(int salt);
    }

    /** A stream's guide, and after {@link #lay} its course; or a river, which stays where it is. */
    static final class Course {
        float[] y, x, level, q, width;
        int n;
        /** Lengths (m) of the straight corridors it comes in and leaves by; negative where it does not cross the edge. */
        float corridorIn = -1f, corridorOut = -1f;
        /** True for a river laid already. */
        boolean river;
        /** The course it ends on, by its place in the list, or -1. */
        int joins = -1;
        Dice dice;
        /** After {@link #lay}: whether the point lies where the corridor lay. */
        boolean[] corridor;
        /** After {@link #lay}: how far (m) along its guide each point lies; null where it kept its guide. */
        float[] s;
        private float[] nn, no, limL, limR, gy, gx, off, less;
        private boolean[] near;
        private float h;
        private Look look;
    }

    /**
     * Lays the streams of a cell in place of their guides.
     *
     * @param all  the cell's streams and rivers
     * @param side length (m) of the cell's sides
     */
    static void lay(List<Course> all, float side, Look look, Ground ground) {
        for (Course c : all) c.look = look;
        int[] order = targetsFirst(all);
        for (int id : order) {
            Course c = all.get(id);
            if (c.river) continue;
            guide(c);
            if (c.joins >= 0) meet(c, all);
            normals(c);
        }
        Bins bins = new Bins(all, side, true);
        for (int id = 0; id < all.size(); id++) {
            Course c = all.get(id);
            if (!c.river && c.h > 0f) limits(c, id, all, bins, side, ground);
        }
        for (Course c : all) {
            if (c.river) continue;
            c.corridor = new boolean[c.n];
            if (c.h <= 0f) continue;
            swing(c);
            c.gy = c.y;
            c.gx = c.x;
            place(c);
        }
        // where two channels, or two stretches of one, still come too near: both swing less there, until none does
        for (int round = 0; round < ROUNDS; round++) if (!untangle(all, side, round == ROUNDS - 1)) break;
        for (int id : order) {
            Course c = all.get(id);
            if (!c.river && c.joins >= 0 && !all.get(c.joins).river) tie(c, all.get(c.joins));
        }
    }

    /** The courses in an order in which every stream comes after the one it ends on. */
    private static int[] targetsFirst(List<Course> all) {
        int n = all.size(), m = 0;
        int[] order = new int[n];
        boolean[] in = new boolean[n];
        while (m < n) {
            int before = m;
            for (int id = 0; id < n; id++) {
                if (in[id]) continue;
                Course c = all.get(id);
                if (c.joins == id) c.joins = -1;
                if (c.joins >= 0 && !in[c.joins]) continue;
                in[id] = true;
                order[m++] = id;
            }
            if (m > before) continue;
            // (two that end on each other: the first of them ends where it is)
            for (int id = 0; id < n; id++) {
                if (in[id]) continue;
                all.get(id).joins = -1;
                break;
            }
        }
        return order;
    }

    private static float wide(Course c, int k) {
        return Math.max(c.look.least, c.width[k]);
    }

    /** Half the width (m) a channel takes up. */
    private static float half(Course c, int k) {
        return 0.5f * Math.max(c.look.drawn, c.width[k]);
    }

    /** The guide in even steps, its corners opened over a fifth of a wave. */
    private static void guide(Course c) {
        c.h = 0f;
        float[] s = new float[c.n];
        float least = Float.MAX_VALUE;
        for (int k = 0; k < c.n; k++) {
            if (k > 0) s[k] = s[k - 1] + (float) Math.hypot(c.y[k] - c.y[k - 1], c.x[k] - c.x[k - 1]);
            least = Math.min(least, wide(c, k));
        }
        float total = c.n > 0 ? s[c.n - 1] : 0f, lam = WAVE * least;
        if (least >= Math.max(c.look.least, c.look.wide) && c.corridorIn < 0f && c.corridorOut < 0f || total < 0.7f * lam) return;
        int m = Math.max(8, (int) Math.ceil(total / (lam / 14f)));
        float h = total / m;
        float[] y = new float[m + 1], x = new float[m + 1], lv = new float[m + 1], q = new float[m + 1], w = new float[m + 1], ns = new float[m + 1];
        for (int k = 0, a = 0; k <= m; k++) {
            float at = k == m ? total : h * k;
            while (a < c.n - 2 && s[a + 1] < at) a++;
            float f = s[a + 1] > s[a] ? Math.max(0f, Math.min(1f, (at - s[a]) / (s[a + 1] - s[a]))) : 0f;
            y[k] = c.y[a] + f * (c.y[a + 1] - c.y[a]);
            x[k] = c.x[a] + f * (c.x[a + 1] - c.x[a]);
            lv[k] = c.level[a] + f * (c.level[a + 1] - c.level[a]);
            q[k] = c.q[a] + f * (c.q[a + 1] - c.q[a]);
            w[k] = c.width[a] + f * (c.width[a + 1] - c.width[a]);
            ns[k] = at;
        }
        float[] sy = y.clone(), sx = x.clone();
        for (int k = 1; k < m; k++) {
            float sg = 0.2f * WAVE * Math.max(c.look.least, w[k]) / h;
            int r = Math.min(Math.min(k, m - k), Math.round(2.5f * sg));   // (even on both sides, nothing at the ends)
            if (r < 1) continue;
            float sum = 0f, ay = 0f, ax = 0f;
            for (int u = -r; u <= r; u++) {
                float g = (float) Math.exp(-0.5f * u * u / (sg * sg));
                sum += g;
                ay += g * y[k + u];
                ax += g * x[k + u];
            }
            sy[k] = ay / sum;
            sx[k] = ax / sum;
        }
        c.y = sy;
        c.x = sx;
        c.level = lv;
        c.q = q;
        c.width = w;
        c.s = ns;
        c.n = m + 1;
        c.h = h;
    }

    /**
     * Ends a guide on the course it joins, where it first comes to that course's water: at the level it finds there, the
     * last half wave eased over to it.
     */
    private static void meet(Course c, List<Course> all) {
        if (c.n < 3) return;
        float[] at = new float[4], beyond = new float[4];
        // (the course it joins may itself end earlier now, on another: then on that one)
        nearest(all.get(c.joins), c.y[c.n - 1], c.x[c.n - 1], at);
        for (int next = all.get(c.joins).joins; next >= 0; next = all.get(next).joins) {
            nearest(all.get(next), c.y[c.n - 1], c.x[c.n - 1], beyond);
            if (beyond[0] >= at[0]) break;
            c.joins = next;
            at[0] = beyond[0];
        }
        Course to = all.get(c.joins);
        int end = c.n - 1;
        for (int k = 1; k < c.n - 1; k++) {
            nearest(to, c.y[k], c.x[k], at);
            float left = at[0] - 0.5f * Math.max(c.look.drawn, at[3]) - half(c, k) - 0.5f * c.look.apart;
            if (left < 0f) {
                end = k;
                break;
            }
            // (no nearer than that before it has gone as far)
            if (c.h > 0f) k += Math.max(0, (int) (0.8f * left / c.h) - 1);
        }
        nearest(to, c.y[end], c.x[end], at);
        if (at[0] - 0.5f * at[3] > MEET_M || c.corridorIn >= 0f && end == 1) return;
        c.n = end + 1;
        // onto a stream's middle line; into a river's water, if it is not there already
        float go = to.river ? Math.max(0f, 1f - 0.5f * at[3] / Math.max(1e-3f, at[0])) : 1f;
        float dy = go * (at[1] - c.y[end]), dx = go * (at[2] - c.x[end]);
        if (c.h > 0f) {
            float ease = Math.max(0.5f * WAVE * wide(c, end), 2f * go * at[0]);
            for (int k = end; k > 0 && c.s[end] - c.s[k] < ease; k--) {
                float f = ease(1f - (c.s[end] - c.s[k]) / ease);
                c.y[k] += f * dy;
                c.x[k] += f * dx;
            }
        } else {
            c.y[end] += dy;
            c.x[end] += dx;
        }
        if (!to.river) {
            float lv = level(to, at[1], at[2]);
            if (c.corridorIn >= 0f) lv = Math.min(lv, c.level[0]);   // (the level at the cell's edge stays)
            c.level[end] = lv;
            for (int k = end - 1; k >= 0 && c.level[k] < lv; k--) c.level[k] = lv;
        }
    }

    /** The river in whose water stream i ends, or -1. */
    static int near(List<Course> all, int i) {
        Course c = all.get(i);
        float[] at = new float[4];
        float best = MEET_M;
        int which = -1;
        for (int k = 0; k < all.size(); k++) {
            if (!all.get(k).river) continue;
            nearest(all.get(k), c.y[c.n - 1], c.x[c.n - 1], at);
            if (at[0] - 0.5f * at[3] >= best) continue;
            best = at[0] - 0.5f * at[3];
            which = k;
        }
        return which;
    }

    /** The point of a course nearest to a place: its distance, y, x and the width there. */
    private static void nearest(Course c, float y, float x, float[] out) {
        out[0] = Float.MAX_VALUE;
        for (int k = 0; k + 1 < c.n; k++) {
            float ay = c.y[k], ax = c.x[k], dy = c.y[k + 1] - ay, dx = c.x[k + 1] - ax, l2 = dy * dy + dx * dx;
            if (Math.min(Math.abs(ay - y), Math.abs(c.y[k + 1] - y)) - Math.abs(dy) > out[0]) continue;
            float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((y - ay) * dy + (x - ax) * dx) / l2)) : 0f;
            float py = ay + t * dy, px = ax + t * dx, d = (float) Math.hypot(py - y, px - x);
            if (d >= out[0]) continue;
            out[0] = d;
            out[1] = py;
            out[2] = px;
            out[3] = c.width[k] + t * (c.width[k + 1] - c.width[k]);
        }
    }

    private static float level(Course c, float y, float x) {
        float best = Float.MAX_VALUE, lv = c.level[0];
        for (int k = 0; k < c.n; k++) {
            float d = (c.y[k] - y) * (c.y[k] - y) + (c.x[k] - x) * (c.x[k] - x);
            if (d >= best) continue;
            best = d;
            lv = c.level[k];
        }
        return lv;
    }

    /** Unit normals of a guide, left of the way down. */
    private static void normals(Course c) {
        if (c.h <= 0f) return;
        int m = c.n - 1;
        c.nn = new float[m + 1];
        c.no = new float[m + 1];
        for (int k = 0; k <= m; k++) {
            int a = Math.max(0, k - 1), b = Math.min(m, k + 1);
            float dy = c.y[b] - c.y[a], dx = c.x[b] - c.x[a], l = (float) Math.hypot(dy, dx);
            if (l < 1e-6f) {
                if (k > 0) {
                    c.nn[k] = c.nn[k - 1];
                    c.no[k] = c.no[k - 1];
                }
                continue;
            }
            c.nn[k] = -dx / l;
            c.no[k] = dy / l;
        }
    }

    /** Points of all courses by squares of {@link #BIN} metres, to find what lies near a place. */
    private static final class Bins {
        final int wide;
        final int[] head;
        int[] next = new int[4096], who = new int[4096], point = new int[4096];
        float[] y = new float[4096], x = new float[4096], half = new float[4096], at = new float[4096];
        int n;
        /** Widest half channel (m) in them. */
        float most;
        /** (a place where a side stream ends on a stream is held as -1 - that stream: it stays there) */
        Bins(List<Course> all, float side, boolean rivers) {
            wide = (int) Math.ceil((side + 2 * RIM) / BIN);
            head = new int[wide * wide];
            Arrays.fill(head, -1);
            for (int id = 0; id < all.size(); id++) {
                Course c = all.get(id);
                if (c.river && !rivers) continue;
                float s = 0f;
                for (int k = 0; k < c.n; k++) {
                    if (c.h > 0f) s = c.s[k];   // (its own count: the guide was smoothed since)
                    add(c.y[k], c.x[k], half(c, k), id, s, k);
                    if (k + 1 == c.n) break;
                    float l = (float) Math.hypot(c.y[k + 1] - c.y[k], c.x[k + 1] - c.x[k]);
                    int m = (int) (l / 5f);
                    for (int u = 1; u <= m; u++) {
                        float f = u / (m + 1f);
                        add(c.y[k] + f * (c.y[k + 1] - c.y[k]), c.x[k] + f * (c.x[k + 1] - c.x[k]), half(c, k), id, s + f * l, k);
                    }
                    s += l;
                }
            }
            for (Course c : all) if (c.joins >= 0 && c.n > 0 && !all.get(c.joins).river) add(c.y[c.n - 1], c.x[c.n - 1], 0f, -1 - c.joins, 0f, 0);
        }

        int bin(float v) {
            return Math.max(0, Math.min(wide - 1, (int) Math.floor((v + RIM) / BIN)));
        }

        void add(float py, float px, float hw, int id, float s, int k) {
            if (n == next.length) {
                next = Arrays.copyOf(next, 2 * n);
                who = Arrays.copyOf(who, 2 * n);
                point = Arrays.copyOf(point, 2 * n);
                y = Arrays.copyOf(y, 2 * n);
                x = Arrays.copyOf(x, 2 * n);
                half = Arrays.copyOf(half, 2 * n);
                at = Arrays.copyOf(at, 2 * n);
            }
            int b = bin(py) * wide + bin(px);
            y[n] = py;
            x[n] = px;
            half[n] = hw;
            most = Math.max(most, hw);
            who[n] = id;
            at[n] = s;
            point[n] = k;
            next[n] = head[b];
            head[b] = n++;
        }
    }

    /** How far (m) each point of a guide may be moved to its left and to its right. */
    private static void limits(Course c, int id, List<Course> all, Bins bins, float side, Ground ground) {
        int n = c.n;
        float[] left = new float[n], right = new float[n];
        for (int k = 0; k < n; k++) {
            float w = wide(c, k), y = c.y[k], x = c.x[k], hw = half(c, k), apart = c.look.apart;
            float l = REACH * w, r = l;
            // tighter than it turns: never
            if (k > 0 && k + 1 < n) {
                float turn = (c.nn[k - 1] * c.no[k + 1] - c.no[k - 1] * c.nn[k + 1]) / (2f * c.h);
                if (turn > 1e-6f) l = Math.min(l, 0.6f / turn);
                if (turn < -1e-6f) r = Math.min(r, -0.6f / turn);
            }
            // half the way to its neighbours, less both channels and a bank
            float far = 2f * REACH * w + 2f * hw + apart + 8f;
            int b0 = bins.bin(y - far), b1 = bins.bin(y + far), a0 = bins.bin(x - far), a1 = bins.bin(x + far);
            for (int b = b0; b <= b1; b++) {
                for (int a = a0; a <= a1; a++) {
                    for (int p = bins.head[b * bins.wide + a]; p >= 0; p = bins.next[p]) {
                        int o = bins.who[p];
                        if (o < 0 && -1 - o != id) continue;
                        float dy = bins.y[p] - y, dx = bins.x[p] - x, d = (float) Math.sqrt(dy * dy + dx * dx);
                        if (o < 0) {
                            l = Math.min(l, 0.8f * d);
                            r = Math.min(r, 0.8f * d);
                            continue;
                        }
                        if (d > far + bins.half[p] || o == id && Math.abs(bins.at[p] - c.s[k]) < 1.8f * d + 4f * w) continue;
                        float gap = Math.max(0f, d - hw - bins.half[p] - apart);
                        if (!all.get(o).river) gap *= 0.5f;
                        if (dy * c.nn[k] + dx * c.no[k] >= 0f) l = Math.min(l, gap);
                        else r = Math.min(r, gap);
                    }
                }
            }
            // off the cell's edges, or no nearer than its guide lies
            float edge = Math.min(Math.min(y, side - y), Math.min(x, side - x)), keep = 2f * w + 4f;
            if (edge < keep + REACH * w) {
                l = Math.min(l, room(y, x, c.nn[k], c.no[k], l, side, Math.min(edge, keep)));
                r = Math.min(r, room(y, x, -c.nn[k], -c.no[k], r, side, Math.min(edge, keep)));
            }
            left[k] = l;
            right[k] = r;
        }
        // on its ground
        for (int k = 0; k < n; k += 3) {
            float g0 = ground.at(c.y[k], c.x[k]), low = Math.min(g0 - c.look.lower, c.level[k] + 0.25f);
            float a = onGround(ground, c, k, 1f, left[k], g0, low), b = onGround(ground, c, k, -1f, right[k], g0, low);
            for (int u = Math.max(0, k - 1); u <= Math.min(n - 1, k + 1); u++) {
                left[u] = Math.min(left[u], a);
                right[u] = Math.min(right[u], b);
            }
        }
        // (no sudden steps along the stream)
        float step = 0.5f * c.h;
        for (int k = 1; k < n; k++) {
            left[k] = Math.min(left[k], left[k - 1] + step);
            right[k] = Math.min(right[k], right[k - 1] + step);
        }
        for (int k = n - 2; k >= 0; k--) {
            left[k] = Math.min(left[k], left[k + 1] + step);
            right[k] = Math.min(right[k], right[k + 1] + step);
        }
        c.limL = left;
        c.limR = right;
    }

    /** How far from (y, x) towards (ny, nx), at most {@code most}, a place keeps {@code keep} metres from the cell's edges. */
    private static float room(float y, float x, float ny, float nx, float most, float side, float keep) {
        float t = most;
        if (ny < -1e-4f) t = Math.min(t, (y - keep) / -ny);
        if (ny > 1e-4f) t = Math.min(t, (side - keep - y) / ny);
        if (nx < -1e-4f) t = Math.min(t, (x - keep) / -nx);
        if (nx > 1e-4f) t = Math.min(t, (side - keep - x) / nx);
        return Math.max(0f, t);
    }

    private static float onGround(Ground ground, Course c, int k, float sign, float most, float g0, float low) {
        float by = Math.max(0.75f, 0.4f * wide(c, k)), t = 0f;
        while (t < most) {
            float u = Math.min(most, t + by), g = ground.at(c.y[k] + sign * u * c.nn[k], c.x[k] + sign * u * c.no[k]);
            if (g < low || Math.abs(g - g0) > c.look.ground) return t;
            t = u;
        }
        return most;
    }

    /** How far a stream swings to the left (right: negative) of its guide, bend by bend. */
    private static void swing(Course c) {
        int n = c.n, salt = 0;
        float total = c.s[n - 1];
        Dice dice = c.dice;
        Look look = c.look;
        // 1) the channel's angle to its guide and how far it strays, step by step
        float[] off = new float[n];
        float h = c.h;
        double along = 0, across = 0, before = 0, sign = dice.roll(salt++) < 0.5f ? -1 : 1;
        int k = 1;
        double turn = 0;
        while (k < n) {
            float w = wide(c, k), lam = WAVE * w, win = Math.max(60f, lam);
            int a = Math.max(0, k - Math.round(win / h)), b = Math.min(n - 1, k + Math.round(win / h));
            float slope = Math.max(0f, c.level[a] - c.level[b]) / Math.max(h, c.s[b] - c.s[a]);
            // (lively and calm stretches, a few waves long each)
            double live = 0.5 + 0.5 * Math.max(-1, Math.min(1, GROUPS * vary(dice, 3, along / lam / 2.2)));
            double k0 = sinuosity(slope), ks = 1 + (k0 - 1) * (CALM + LIVELY * live) * Math.exp(look.swings * normal(dice, salt));
            double top = Math.min(1.3, 2 * Math.sqrt(1 - 1 / ks) * (1 + 0.12 * (ks - 1)));
            double half = 0.5 * lam * k0 * Math.exp(look.lengths * normal(dice, salt + 2));
            double hold = dice.roll(salt + 4) < look.riffles + 0.25 * (0.5 - live) ? (3 + 2 * dice.roll(salt + 5)) * w : 0;
            double lean = Math.exp(0.15 * normal(dice, salt + 6));
            salt += 8;
            int steps = Math.max(4, (int) Math.round((half + hold) / h));
            for (int j = 0; j < steps && k < n; j++) {
                double at = (j + 0.5) * (half + hold) / steps;
                double u = at < 0.5 * half ? at / half : at < 0.5 * half + hold ? 0.5 : (at - hold) / half;
                turn = along / lam;
                double angle = sign * top * Math.sin(Math.PI * Math.pow(u, lean))
                        + look.drift * Math.min(1, top) * (vary(dice, 1, turn / 1.1) + vary(dice, 2, turn / 2.7));
                angle = Math.max(-MOST_ANGLE, Math.min(MOST_ANGLE, angle));
                double x = along + h * Math.cos(angle);
                double y = across + h * Math.sin(angle);
                while (k < n && x >= c.s[k]) {
                    off[k] = (float) (across + (y - across) * (c.s[k] - along) / Math.max(1e-9, x - along));
                    k++;
                }
                along = x;
                across = y;
            }
            sign = -sign;
        }
        // 2) about the guide: less its mean over three waves
        double[] sum = new double[n + 1];
        for (int i = 0; i < n; i++) sum[i + 1] = sum[i] + off[i];
        c.off = new float[n];
        c.less = new float[n];
        Arrays.fill(c.less, 1f);
        for (int i = 0; i < n; i++) {
            float w = wide(c, i), lam = WAVE * w;
            int r = Math.round(1.5f * lam / h), a = Math.max(0, i - r), b = Math.min(n - 1, i + r);
            float o = off[i] - (float) ((sum[b + 1] - sum[a]) / (b + 1 - a));
            // nothing at its ends, and wide channels keep the course they have (but not the corridors)
            float s = c.s[i], e = total - s;
            float ends = ease(s / ((c.corridorIn >= 0f ? 0.5f : 0.25f) * lam)) * ease(e / (0.5f * lam));
            float corr = Math.max(c.corridorIn >= 0f ? 1f - ease((s - c.corridorIn) / lam) : 0f,
                    c.corridorOut >= 0f ? 1f - ease((e - c.corridorOut) / lam) : 0f);
            c.corridor[i] = c.corridorIn >= 0f && s <= c.corridorIn || c.corridorOut >= 0f && e <= c.corridorOut;
            o *= ends * Math.max(corr, 1f - ease((c.width[i] - c.look.narrow) / (c.look.wide - c.look.narrow)));
            c.off[i] = o;
        }
    }

    /** Puts a stream where it swings to, no further than it may: nearing the limit, never reaching it. */
    private static void place(Course c) {
        float[] y = new float[c.n], x = new float[c.n];
        for (int i = 0; i < c.n; i++) {
            float o = c.off[i], lim = o > 0f ? c.limL[i] : c.limR[i];
            if (lim < 1e-3f) o = 0f;
            else {
                float t = Math.abs(o) / lim;
                t *= t;
                o *= c.less[i] / (float) Math.sqrt(Math.sqrt(1f + t * t));
            }
            y[i] = c.gy[i] + o * c.nn[i];
            x[i] = c.gx[i] + o * c.no[i];
        }
        c.y = y;
        c.x = x;
    }

    /**
     * Finds where laid streams come nearer than half a bank to each other and lets them swing half as far there (in the
     * last round: not at all). Rivers keep their distance already by the limits.
     *
     * @return whether there was such a place
     */
    private static boolean untangle(List<Course> all, float side, boolean last) {
        Bins bins = new Bins(all, side, false);
        boolean any = false;
        boolean[] moved = new boolean[all.size()];
        for (int id = 0; id < all.size(); id++) {
            Course c = all.get(id);
            if (c.river || c.h <= 0f) continue;
            for (int k = 0; k < c.n; k++) {
                float w = wide(c, k), y = c.y[k], x = c.x[k], far = half(c, k) + 0.5f * c.look.apart;
                int b0 = bins.bin(y - far - bins.most), b1 = bins.bin(y + far + bins.most), a0 = bins.bin(x - far - bins.most), a1 = bins.bin(x + far + bins.most);
                for (int b = b0; b <= b1; b++) {
                    for (int a = a0; a <= a1; a++) {
                        for (int p = bins.head[b * bins.wide + a]; p >= 0; p = bins.next[p]) {
                            int o = bins.who[p];
                            if (o < 0 || o > id) continue;   // (each pair once)
                            float dy = bins.y[p] - y, dx = bins.x[p] - x, near = far + bins.half[p];
                            float d2 = dy * dy + dx * dx;
                            if (d2 >= near * near) continue;
                            Course t = all.get(o);
                            if (o == id && Math.abs(bins.at[p] - c.s[k]) < 1.8f * (float) Math.sqrt(d2) + 4f * w) continue;
                            if (o != id && (meeting(c, o, y, x, w) || meeting(t, id, y, x, w) || c.joins >= 0 && c.joins == t.joins && (meeting(c, c.joins, y, x, w) || meeting(t, c.joins, y, x, w)))) continue;
                            any = true;
                            moved[id] = true;
                            mark(c, k);
                            if (t.h > 0f) {
                                mark(t, bins.point[p]);
                                moved[o] = true;
                            }
                        }
                    }
                }
            }
        }
        for (int id = 0; id < moved.length; id++) {
            if (!moved[id]) continue;
            Course c = all.get(id);
            // half as far where they were marked, easing back over six tenths of a wave to either side
            float[] from = new float[c.n];
            float away = Float.MAX_VALUE;
            for (int k = 0; k < c.n; k++) from[k] = away = c.near[k] ? 0f : away + c.h;
            away = Float.MAX_VALUE;
            for (int k = c.n - 1; k >= 0; k--) {
                away = c.near[k] ? 0f : away + c.h;
                c.less[k] *= 1f - (last ? 1f : 0.5f) * (1f - ease(Math.min(from[k], away) / (0.6f * WAVE * wide(c, k))));
            }
            c.near = null;
            place(c);
        }
        return any;
    }

    private static void mark(Course c, int k) {
        if (c.near == null) c.near = new boolean[c.n];
        c.near[k] = true;
    }

    /** Whether a place lies where stream c comes to the course it ends on. */
    private static boolean meeting(Course c, int on, float y, float x, float w) {
        if (c.joins != on || c.n < 1) return false;
        float dy = y - c.y[c.n - 1], dx = x - c.x[c.n - 1], r = 3f * w + 2f;
        return dy * dy + dx * dx < r * r;
    }

    /** Ends a stream on the course it joins, now that both are laid: where it first crosses it, else at the point next to its end. */
    private static void tie(Course c, Course to) {
        int n = c.n;
        if (n < 2) return;
        float r = 6f * wide(c, n - 1) + 4f;
        float[] at = new float[4];
        int from = n - 1;
        while (from > 1 && Math.hypot(c.y[from - 1] - c.y[n - 1], c.x[from - 1] - c.x[n - 1]) < r) from--;
        for (int k = from; k < n; k++) {
            for (int j = 0; j + 1 < to.n; j++) {
                float t = crossing(c.y[k - 1], c.x[k - 1], c.y[k], c.x[k], to.y[j], to.x[j], to.y[j + 1], to.x[j + 1]);
                if (t < 0f) continue;
                c.y[k] = c.y[k - 1] + t * (c.y[k] - c.y[k - 1]);
                c.x[k] = c.x[k - 1] + t * (c.x[k] - c.x[k - 1]);
                c.n = k + 1;
                return;
            }
        }
        nearest(to, c.y[n - 1], c.x[n - 1], at);
        if (at[0] > r) return;
        float dy = at[1] - c.y[n - 1], dx = at[2] - c.x[n - 1];
        for (int k = n - 1; k >= from; k--) {
            float f = (k - from + 1f) / (n - from);
            c.y[k] += f * dy;
            c.x[k] += f * dx;
        }
    }

    /** Where on a..b the line c..d crosses it, 0 to 1, or -1. */
    private static float crossing(float ay, float ax, float by, float bx, float cy, float cx, float dy, float dx) {
        if (Math.min(cy, dy) > Math.max(ay, by) || Math.max(cy, dy) < Math.min(ay, by)
                || Math.min(cx, dx) > Math.max(ax, bx) || Math.max(cx, dx) < Math.min(ax, bx)) return -1f;
        double det = (by - ay) * (double) (dx - cx) - (bx - ax) * (double) (dy - cy);
        if (Math.abs(det) < 1e-9) return -1f;
        double u = ((cy - ay) * (double) (dx - cx) - (cx - ax) * (double) (dy - cy)) / det;
        double v = ((cy - ay) * (double) (bx - ax) - (cx - ax) * (double) (by - ay)) / det;
        return u >= 0 && u <= 1 && v >= 0 && v <= 1 ? (float) u : -1f;
    }

    private static float ease(float u) {
        u = Math.max(0f, Math.min(1f, u));
        return u * u * (3f - 2f * u);
    }

    /** A normal deviate (Box and Muller), from two rolls. */
    private static double normal(Dice dice, int salt) {
        double a = Math.max(1e-6, dice.roll(salt)), b = dice.roll(salt + 1);
        return Math.max(-2.2, Math.min(2.2, Math.sqrt(-2 * Math.log(a)) * Math.cos(2 * Math.PI * b)));
    }

    /** A number from -1 to 1 that changes slowly with t. */
    private static double vary(Dice dice, int which, double t) {
        int a = (int) Math.floor(t);
        double u = t - a;
        u = u * u * (3 - 2 * u);
        double p = dice.roll(500_000 * which + a), q = dice.roll(500_000 * which + a + 1);
        return 2 * (p + (q - p) * u) - 1;
    }
}
