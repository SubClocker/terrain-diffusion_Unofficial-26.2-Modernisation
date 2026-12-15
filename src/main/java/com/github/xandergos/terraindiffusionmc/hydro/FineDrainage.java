package com.github.xandergos.terraindiffusionmc.hydro;

/**
 * Relief version 7: drainage on the finished 30 m ground, as pure functions of the ground, the
 * world seed and absolute pixel positions (see {@link RiverRouter}).
 *
 * <p>Everything two cells must agree on (where a river crosses their shared edge, its level and
 * discharge) is worked out on arrays laid out in absolute pixel coordinates, read only from pixels
 * at least four pixels inside either cell's window of the finished ground (which match bit for bit
 * there), with ties broken by a hash of the seed and the absolute position, never by an index into
 * a window.
 */
final class FineDrainage {
    /** A pixel a flood may enter. */
    static final byte OPEN = 0;
    /** An outlet: water reaching it leaves (the sea, a lake, a river, the edge of a window). */
    static final byte SEED = 1;
    /** A pixel water may not enter. */
    static final byte CLOSED = 2;

    /** D8 neighbour offsets: four sides, then four corners. */
    static final int[] DI = {-1, 1, 0, 0, -1, -1, 1, 1}, DJ = {0, 0, -1, 1, -1, 1, -1, 1};
    /** Steps of the distance across a flat: ten to a side, fourteen to a corner, near enough 1 : sqrt(2). */
    private static final int[] FLAT_STEP = {10, 10, 10, 10, 14, 14, 14, 14};
    /**
     * How much dearer a step across a flat may be where the wander noise ({@link #wander}) is
     * highest (by its square, so the cheap ground lies in winding lanes): a flat drains along the
     * cheapest way across, which winds round the dear patches as water finds its way across a
     * flat valley floor instead of running ruler-straight.
     */
    private static final float FLAT_WANDER = 7f;
    /**
     * Share of the sideways drift a course carries on from the pixel above it when it picks its
     * next pixel down a slope (the least transversal deviation of Orlandini et al. 2003): 1 keeps
     * the course on the true direction of the slope on average, 0 is plain steepest descent.
     */
    private static final float DRIFT_KEEP = 0.9f;
    /**
     * Fall (m per pixel of 30 m, here 3%) below which the way down a slope swings from side to side
     * ({@link #GENTLE_SWING} on level ground, none from this fall up).
     */
    private static final float GENTLE_SLOPE_PX = 0.9f;
    /** Largest swing (radians) of the way down on level ground, by a smooth noise of the position. */
    private static final float GENTLE_SWING = 0.9f;
    /** D8 neighbour (index into {@link #DI}) in each of the eight directions, anticlockwise from east (+column). */
    private static final int[] DIR_AT = {3, 7, 1, 6, 2, 4, 0, 5};

    private FineDrainage() {
    }

    /** The result of a priority flood. */
    static final class Flood {
        final int w, h;
        /** The level water at each pixel must rise to on its way out (m): its spill level. */
        final float[] fill;
        /** The pixel each pixel drains to: -1 at an outlet, -2 where none was reached. */
        final int[] rec;
        /** Pixels in the order the flood reached them (outlets first, the highest ground last). */
        final int[] order;
        /** How many pixels {@link #order} holds. */
        int count;

        Flood(int w, int h) {
            this.w = w;
            this.h = h;
            int n = w * h;
            fill = new float[n];
            rec = new int[n];
            order = new int[n];
        }
    }

    /**
     * A priority flood (Barnes, Lehman and Mulla 2014) from the outlets over the pixels not closed:
     * each pixel is reached over the lowest pass between it and an outlet, from a neighbour no
     * higher than that pass, which becomes its receiver (D8). Pixels whose spill level is the same
     * (a filled hollow, a flat) are taken nearest the way out first (their distance across the flat
     * from where it drains, Barnes' gradient towards the outlet, with each step dearer where a
     * smooth noise of the absolute position is high: {@link #FLAT_WANDER}), and equal distances by
     * a hash of the seed and the absolute position, so flats drain towards their outlet in winding
     * lines rather than ruler-straight ones, and alike in every window that holds them.
     *
     * <p>On slopes each pixel then drains to whichever of the two neighbours either side of the
     * direction the ground falls in keeps the course nearest that direction, counting the drift
     * it has carried from the pixel above ({@link #DRIFT_KEEP}): so courses run down a slope
     * along its fall rather than along the eight directions of the grid, as plain D8 would. Only a
     * lower pixel than the one draining can receive it, so the courses still never climb and the
     * flood's order still has every pixel after the one it drains to.
     *
     * @param z     ground (m), row-major, w x h
     * @param state {@link #OPEN}, {@link #SEED} or {@link #CLOSED} per pixel
     * @param absI0 absolute pixel row of the array's first row
     * @param absJ0 absolute pixel column of the array's first column
     */
    static Flood flood(float[] z, int w, int h, byte[] state, long seed, int absI0, int absJ0) {
        return flood(z, w, h, state, seed, absI0, absJ0, false);
    }

    /**
     * {@link #flood}; where {@code transpose}, the array's rows are absolute columns and its columns
     * absolute rows (a band across a vertical edge), so pixel (r, c) hashes as (absJ0 + c, absI0 + r).
     */
    static Flood flood(float[] z, int w, int h, byte[] state, long seed, int absI0, int absJ0, boolean transpose) {
        Flood f = new Flood(w, h);
        int n = w * h;
        java.util.Arrays.fill(f.rec, -2);
        int[] flat = new int[n];
        long[] keys = new long[n + 8];
        int[] vals = new int[n + 8];
        int hn = 0;
        for (int p = 0; p < n; p++) {
            if (state[p] != SEED) continue;
            f.rec[p] = -1;
            f.fill[p] = z[p];
            int ti = transpose ? absJ0 + p % w : absI0 + p / w, tj = transpose ? absI0 + p / w : absJ0 + p % w;
            hn = push(keys, vals, hn, key(z[p], 0, tie(seed, ti, tj)), p);
        }
        int count = 0;
        while (hn > 0) {
            int v = vals[0];
            hn = pop(keys, vals, hn);
            f.order[count++] = v;
            int row = v / w, col = v % w;
            float fv = f.fill[v];
            for (int d = 0; d < 8; d++) {
                int r = row + DI[d], c = col + DJ[d];
                if (r < 0 || c < 0 || r >= h || c >= w) continue;
                int u = r * w + c;
                if (f.rec[u] != -2 || state[u] == CLOSED) continue;
                f.rec[u] = v;
                int ti = transpose ? absJ0 + c : absI0 + r, tj = transpose ? absI0 + r : absJ0 + c;
                if (z[u] <= fv) {
                    f.fill[u] = fv;
                    float wn = wander(seed, ti, tj);
                    int step = Math.round(FLAT_STEP[d] * (1f + FLAT_WANDER * wn * wn));
                    flat[u] = Math.min(0xffff, flat[v] + step);
                } else {
                    f.fill[u] = z[u];
                    flat[u] = 0;
                }
                hn = push(keys, vals, hn, key(f.fill[u], flat[u], tie(seed, ti, tj)), u);
            }
        }
        f.count = count;
        downSlopes(f, z, state, flat, seed, absI0, absJ0, transpose);
        return f;
    }

    /**
     * The receivers ({@link #flood}), from the highest pixel down. On a slope (a pixel standing
     * above every pixel of the flood draining to it) the way down is the way its ground falls
     * (Horn's slope over the 3 x 3 pixels round it); on a flat or in a filled hollow, the way its
     * distance across the flat to where it drains falls. On gentle ground and flats that way swings
     * from side to side with a smooth noise of the position ({@link #GENTLE_SWING}). The pixel
     * drains to the one of the two neighbours bracketing that way that leaves the course's drift
     * across it the smaller, among those it may drain to (lower, or on the same flat nearer its
     * outlet); the drift handed on to the receiver is that of its largest inflow.
     */
    private static void downSlopes(Flood f, float[] z, byte[] state, int[] flat, long seed, int absI0, int absJ0, boolean transpose) {
        int w = f.w, h = f.h, n = w * h;
        float[] drift = new float[n];
        int[] size = new int[n];
        int[] best = new int[n];
        float[] nb = new float[9];
        float diag = (float) Math.sqrt(2.0);
        for (int k = f.count - 1; k >= 0; k--) {
            int u = f.order[k];
            size[u] += 1;
            if (f.rec[u] < 0) continue;
            float out = 0f;
            int row = u / w, col = u % w;
            if (row > 0 && col > 0 && row < h - 1 && col < w - 1) {
                boolean onFlat = flat[u] > 0 || z[u] < f.fill[u];
                // the surface the way down is taken on: the ground, or across a flat the distance
                // to where it drains (beyond the flat: lower where the flood got lower, else higher)
                for (int t = 0; t < 9; t++) {
                    int v = u + (t / 3 - 1) * w + (t % 3 - 1);
                    if (!onFlat) nb[t] = z[v];
                    else if (f.fill[v] == f.fill[u] && f.rec[v] != -2) nb[t] = flat[v];
                    else nb[t] = flat[u] + (f.fill[v] < f.fill[u] && f.rec[v] != -2 ? -FLAT_STEP[0] : FLAT_STEP[0]);
                }
                // Horn's gradient (rows down, columns right)
                float gc = ((nb[2] + 2f * nb[5] + nb[8]) - (nb[0] + 2f * nb[3] + nb[6])) / 8f;
                float gr = ((nb[6] + 2f * nb[7] + nb[8]) - (nb[0] + 2f * nb[1] + nb[2])) / 8f;
                if (gc != 0f || gr != 0f) {
                    // the way down, anticlockwise from +column, in eighths of a turn
                    double theta = Math.atan2(-gr, -gc);
                    // on gentle ground the way down swings from side to side with a smooth noise
                    // of the position, as streams wind across a plain
                    float slope = onFlat ? 0f : (float) Math.sqrt(gc * gc + gr * gr) / GENTLE_SLOPE_PX;
                    if (slope < 1f) {
                        int ti = transpose ? absJ0 + col : absI0 + row, tj = transpose ? absI0 + row : absJ0 + col;
                        theta += (1f - slope) * GENTLE_SWING * (2f * wander(seed ^ 0x5717L, ti, tj) - 1f);
                    }
                    theta %= 2 * Math.PI;
                    if (theta < 0) theta += 2 * Math.PI;
                    double e = theta / (Math.PI / 4);
                    int s0 = (int) Math.floor(e) & 7, s1 = (s0 + 1) & 7;
                    float p0 = (float) ((e - Math.floor(e)) * (Math.PI / 4)), p1 = (float) (Math.PI / 4) - p0;
                    int c0 = toward(f, z, state, flat, u, DIR_AT[s0], onFlat), c1 = toward(f, z, state, flat, u, DIR_AT[s1], onFlat);
                    float in = drift[u] * DRIFT_KEEP;
                    float d0 = in + (s0 % 2 == 0 ? 1f : diag) * (float) Math.sin(p0);
                    float d1 = in - (s1 % 2 == 0 ? 1f : diag) * (float) Math.sin(p1);
                    if (c0 >= 0 && (c1 < 0 || Math.abs(d0) <= Math.abs(d1))) {
                        f.rec[u] = c0;
                        out = d0;
                    } else if (c1 >= 0) {
                        f.rec[u] = c1;
                        out = d1;
                    }
                }
            }
            int r = f.rec[u];
            if (size[u] > best[r]) {
                best[r] = size[u];
                drift[r] = out;
            }
            size[r] += size[u];
        }
    }

    /**
     * The neighbour of u in direction d if water at u may drain to it (reached, not closed, and
     * lower: on a flat, with a lower spill level or on the same flat nearer its outlet), else -1.
     * Every such neighbour comes before u in the flood's order.
     */
    private static int toward(Flood f, float[] z, byte[] state, int[] flat, int u, int d, boolean onFlat) {
        int w = f.w, r = u / w + DI[d], c = u % w + DJ[d];
        if (r < 0 || c < 0 || r >= f.h || c >= w) return -1;
        int v = r * w + c;
        if (state[v] == CLOSED || f.rec[v] == -2) return -1;
        if (onFlat) return f.fill[v] < f.fill[u] || (f.fill[v] == f.fill[u] && flat[v] < flat[u]) ? v : -1;
        return f.fill[v] < z[u] ? v : -1;
    }

    /**
     * Smooth noise in [0, 1] of an absolute pixel (two octaves of value noise, 7 and 19 pixels
     * across), by which steps across a flat cost more or less ({@link #FLAT_WANDER}).
     */
    static float wander(long seed, int i, int j) {
        j = wrapCol(j);
        return 0.6f * valueNoise(seed, i, j, 7, 11) + 0.4f * valueNoise(seed, i, j, 19, 12);
    }

    private static float valueNoise(long seed, int i, int j, int cell, int salt) {
        int a = Math.floorDiv(i, cell), b = Math.floorDiv(j, cell);
        float u = (i - a * cell + 0.5f) / cell, v = (j - b * cell + 0.5f) / cell;
        u = u * u * (3f - 2f * u);
        v = v * v * (3f - 2f * v);
        float h00 = hash01(seed, a, b, salt), h01 = hash01(seed, a, b + 1, salt);
        float h10 = hash01(seed, a + 1, b, salt), h11 = hash01(seed, a + 1, b + 1, salt);
        return (h00 * (1f - v) + h01 * v) * (1f - u) + (h10 * (1f - v) + h11 * v) * u;
    }

    /**
     * Flow accumulation: each pixel's own weight plus everything draining through it, summed
     * from the top of the flood down.
     */
    static float[] accumulate(Flood f, float[] weight) {
        float[] a = weight.clone();
        for (int k = f.count - 1; k >= 0; k--) {
            int p = f.order[k], r = f.rec[p];
            if (r >= 0) a[r] += a[p];
        }
        return a;
    }

    /** The pixels from p down its receivers to (and including) an outlet, or up to {@code max} pixels. */
    static int[] downstream(Flood f, int p, int max) {
        int[] buf = new int[Math.min(max, 4096)];
        int m = 0;
        while (p >= 0 && m < max) {
            if (m == buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
            buf[m++] = p;
            p = f.rec[p];
        }
        return java.util.Arrays.copyOf(buf, m);
    }

    /**
     * The lowest pass across a band of ground lying across a cell edge, from its upstream far row
     * to its downstream far row: rows run across the edge, columns along it, the edge lying between
     * rows {@code rows / 2 - 1} and {@code rows / 2}. The flood starts from the downstream far row;
     * on the upstream far row the pixel with the lowest spill level (ties by hash) is where the
     * water comes from, and its way down crosses the edge where it last passes from the upstream
     * half to the downstream half.
     *
     * @param forward   whether the water runs towards higher row indices
     * @param absRow    absolute coordinate (across the edge) of row r is absRow + r
     * @param absCol    absolute coordinate (along the edge) of column c is absCol + c
     * @param transpose whether rows are absolute columns (a vertical edge), for the hash
     * @param avoidLo   first column closed (kept clear of another crossing), or -1 for none
     * @param avoidHi   last column closed
     * @return {column of the crossing, ground just upstream of the edge, ground just downstream (m)}
     *         as floats, or null where nothing gets across
     */
    static float[] bandPass(float[] z, int rows, int cols, boolean forward, long seed, int absRow, int absCol, boolean transpose,
                            int avoidLo, int avoidHi) {
        byte[] state = new byte[rows * cols];
        int down = forward ? rows - 1 : 0, up = forward ? 0 : rows - 1;
        for (int c = 0; c < cols; c++) state[down * cols + c] = SEED;
        if (avoidLo >= 0 || avoidHi >= 0) {
            for (int r = 0; r < rows; r++) {
                for (int c = Math.max(0, avoidLo); c <= Math.min(cols - 1, avoidHi); c++) state[r * cols + c] = CLOSED;
            }
        }
        // hashes in absolute (row, column) order whichever way the edge runs
        Flood f = flood(z, cols, rows, state, seed, absRow, absCol, transpose);
        int best = -1;
        long bestKey = Long.MAX_VALUE;
        for (int c = 0; c < cols; c++) {
            int p = up * cols + c;
            if (f.rec[p] == -2) continue;
            int ai = transpose ? absCol + c : absRow + up, aj = transpose ? absRow + up : absCol + c;
            long k = key(f.fill[p], 0, tie(seed ^ 0x5eedL, ai, aj));
            if (k < bestKey) {
                bestKey = k;
                best = p;
            }
        }
        if (best < 0) return null;
        int half = rows / 2;
        int[] path = downstream(f, best, rows * cols);
        int cross = -1;
        for (int t = 0; t + 1 < path.length; t++) {
            int ra = path[t] / cols, rb = path[t + 1] / cols;
            boolean aUp = forward ? ra < half : ra >= half, bUp = forward ? rb < half : rb >= half;
            if (aUp && !bUp) cross = t;
        }
        if (cross < 0) return null;
        int pa = path[cross], pb = path[cross + 1];
        return new float[]{pa % cols, z[pa], z[pb]};
    }

    /**
     * Water levels down a course (m), upstream first: {@code incision} below the ground, never
     * rising downstream, and never cut deeper into the ground than the river can ({@code floor}:
     * the ground less its greatest cut): behind a sill it cannot cut through the water rises into
     * a pond until it spills over the sill cut as deep as it can.
     *
     * @param ground   ground under the course
     * @param want     ground less the river's incision
     * @param floor    lowest level the water may stand at each point (ground less the deepest cut),
     *                 or -infinity where it may cut freely
     * @param start    level the water comes in at (an entry's crossing), above the first point,
     *                 which it may fall below at once; or NaN to start at want[0]
     * @param endFloor level the water cannot fall below at the end (the crossing it leaves by, the
     *                 river it joins), or -infinity
     */
    static float[] levels(float[] ground, float[] want, float[] floor, float start, float endFloor) {
        int n = ground.length;
        float[] hold = new float[n];
        float h = endFloor;
        for (int k = n - 1; k >= 0; k--) {
            h = Math.max(h, floor[k]);
            hold[k] = h;
        }
        float[] lv = new float[n];
        float prev = Float.isNaN(start) ? Float.MAX_VALUE : start;
        for (int k = 0; k < n; k++) {
            float l = Math.max(Math.min(prev, want[k]), hold[k]);
            lv[k] = l;
            prev = l;
        }
        return lv;
    }

    /**
     * A native column moved into a planet's canonical range (unchanged in every other world): a planet repeats
     * every circumference, so the hashes of the drainage must too, or the courses of a river would not meet over
     * the seam.
     */
    static int wrapCol(int j) {
        return com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()
                ? com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(j, com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_PX)
                : j;
    }

    /** A hash of the seed and an absolute pixel, 16 bits, for breaking ties. */
    static int tie(long seed, int i, int j) {
        j = wrapCol(j);
        long h = seed ^ (i * 0x9E3779B97F4A7C15L) ^ (j * 0xC2B2AE3D27D4EB4FL) ^ 0x3C6EF372FE94F82BL;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        h ^= h >>> 31;
        return (int) (h >>> 48);
    }

    /** A hash of the seed, an absolute pixel and a salt in [0, 1). */
    static float hash01(long seed, int i, int j, int salt) {
        return tie(seed ^ (salt * 0x165667B19E3779F9L), i, j) / 65536f;
    }

    /** Heap key: the spill level (ordered as a signed int), then the flat distance, then the tie hash. */
    static long key(float fill, int flat, int tie) {
        int bits = Float.floatToIntBits(fill);
        bits ^= (bits >> 31) & 0x7fffffff;
        return ((long) bits << 32) | ((long) (flat & 0xffff) << 16) | (tie & 0xffff);
    }

    private static int push(long[] keys, int[] vals, int n, long key, int val) {
        int i = n;
        while (i > 0) {
            int up = (i - 1) >> 1;
            if (keys[up] < key || (keys[up] == key && vals[up] <= val)) break;
            keys[i] = keys[up];
            vals[i] = vals[up];
            i = up;
        }
        keys[i] = key;
        vals[i] = val;
        return n + 1;
    }

    private static int pop(long[] keys, int[] vals, int n) {
        n--;
        long key = keys[n];
        int val = vals[n];
        int i = 0;
        while (true) {
            int l = 2 * i + 1;
            if (l >= n) break;
            int s = l;
            if (l + 1 < n && (keys[l + 1] < keys[l] || (keys[l + 1] == keys[l] && vals[l + 1] < vals[l]))) s = l + 1;
            if (keys[s] > key || (keys[s] == key && vals[s] >= val)) break;
            keys[i] = keys[s];
            vals[i] = vals[s];
            i = s;
        }
        if (n > 0) {
            keys[i] = key;
            vals[i] = val;
        }
        return n;
    }
}
