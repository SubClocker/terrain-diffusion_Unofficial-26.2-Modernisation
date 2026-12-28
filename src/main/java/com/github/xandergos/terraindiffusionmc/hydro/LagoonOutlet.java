package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.Arrays;
import java.util.PriorityQueue;

/**
 * The way a large river holds open from a lagoon to the sea.
 *
 * <p>Water below sea level behind a beach counts as the sea wherever it is long enough ({@code pipeline.CoastStep}), so a
 * river that reaches it ends there. Where a strip of low sand shuts such a water off from the sea on all sides, a large
 * river cannot end in it: what comes in has to leave, and keeps an outlet open through the sand. Whether a water is shut off
 * is seen on ground that reaches {@link #WIDE} pixels beyond the cell; a longer one counts as open. The outlet runs where
 * the strip is lowest and shortest, within the cell of the river's mouth.
 */
final class LagoonOutlet {
    /** Native pixels beyond the cell within which the shores of a closed water must lie. */
    static final int WIDE = 128;
    /** Highest ground (m) an outlet runs through: a beach ridge and low dunes. */
    static final float RIDGE_M = 4f;
    /** The most land on its way, in metres of way that count (1 + height in m) times. */
    static final float STRIP_M = 1500f;
    /** Least depth (m) of the channel in the middle: the sea's tides run through it as well as the river. */
    static final float DEPTH_M = 6f;

    /** Depth (m) of an outlet that carries q m^3/s: that of a river with as much water (rivers inland are drawn several times deeper than they are; so deep, it would end in a wall at the lagoon's flat bed). */
    static float depth(float q) {
        return Math.max(DEPTH_M, 0.47f * (float) Math.pow(q, 0.4));
    }

    /** Ground below the sea's level on a square of n x n native pixels, by the water it belongs to (counted from 1, 0 land). */
    static final class Waters {
        final float[] g;
        final int n;
        final int[] of;
        /** Pixels of each water, and whether it runs on over the square's edge. */
        int[] size = new int[8];
        boolean[] open = new boolean[8];

        Waters(float[] g, int n) {
            this.g = g;
            this.n = n;
            of = new int[n * n];
            int[] queue = new int[n * n];
            int count = 0;
            for (int s = 0; s < n * n; s++) {
                if (of[s] != 0 || !(g[s] < 0f)) continue;
                if (++count == size.length) {
                    size = Arrays.copyOf(size, 2 * count);
                    open = Arrays.copyOf(open, 2 * count);
                }
                int head = 0, tail = 0;
                queue[tail++] = s;
                of[s] = count;
                while (head < tail) {
                    int p = queue[head++], y = p / n, x = p % n;
                    if (y == 0 || x == 0 || y == n - 1 || x == n - 1) open[count] = true;
                    for (int a = Math.max(0, y - 1); a <= Math.min(n - 1, y + 1); a++)
                        for (int b = Math.max(0, x - 1); b <= Math.min(n - 1, x + 1); b++) {
                            int v = a * n + b;
                            if (of[v] != 0 || !(g[v] < 0f)) continue;
                            of[v] = count;
                            queue[tail++] = v;
                        }
                }
                size[count] = tail;
            }
        }

        /** The water at pixel (y, x), or the nearest within three pixels: one of its pixels, or -1. */
        int at(int y, int x) {
            int best = -1, least = 19;
            for (int a = Math.max(0, y - 3); a <= Math.min(n - 1, y + 3); a++)
                for (int b = Math.max(0, x - 3); b <= Math.min(n - 1, x + 3); b++) {
                    int d = (a - y) * (a - y) + (b - x) * (b - x);
                    if (of[a * n + b] == 0 || d >= least) continue;
                    least = d;
                    best = a * n + b;
                }
            return best;
        }

        /** The mean height (m) of the ground over the sea on the square {@code half} pixels to each side of every pixel (water counts 0). */
        private float[] heights(int half) {
            double[] sum = new double[(n + 1) * (n + 1)];
            for (int y = 0; y < n; y++)
                for (int x = 0; x < n; x++)
                    sum[(y + 1) * (n + 1) + x + 1] = sum[y * (n + 1) + x + 1] + sum[(y + 1) * (n + 1) + x] - sum[y * (n + 1) + x] + Math.max(0f, g[y * n + x]);
            float[] mean = new float[n * n];
            for (int y = 0; y < n; y++)
                for (int x = 0; x < n; x++) {
                    int a = Math.max(0, y - half), b = Math.min(n, y + half + 1), c = Math.max(0, x - half), d = Math.min(n, x + half + 1);
                    mean[y * n + x] = (float) ((sum[b * (n + 1) + d] - sum[a * (n + 1) + d] - sum[b * (n + 1) + c] + sum[a * (n + 1) + c]) / ((b - a) * (d - c)));
                }
            return mean;
        }

        /**
         * The way from pixel {@code from} through its water and over the lowest and shortest strip of land into a larger water
         * that runs on over the square's edge, the sea: its pixels in order, or null. On land it keeps to rows and columns
         * lo..hi. How low the ground is counts over the whole channel, {@code half} pixels to each side: beside a hill the
         * way keeps clear of its foot where the sand is wide enough. With {@code half} 0 the way is the lowest and shortest
         * one, whose land decides whether there is an outlet at all ({@link #STRIP_M}).
         */
        int[] way(int from, int half, int lo, int hi) {
            int home = of[from];
            float[] height = heights(half);
            float[] cost = new float[n * n], land = new float[n * n];
            int[] back = new int[n * n];
            Arrays.fill(cost, Float.MAX_VALUE);
            PriorityQueue<long[]> queue = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
            cost[from] = 0f;
            back[from] = -1;
            queue.add(new long[]{0, from});
            while (!queue.isEmpty()) {
                long[] e = queue.poll();
                int p = (int) e[1], y = p / n, x = p % n, w = of[p];
                if ((long) (cost[p] * 256f) != e[0]) continue;
                if (w != 0 && w != home && open[w] && size[w] > size[home]) {
                    int m = 0;
                    for (int v = p; v >= 0; v = back[v]) m++;
                    int[] way = new int[m];
                    for (int v = p; v >= 0; v = back[v]) way[--m] = v;
                    return way;
                }
                for (int d = 0; d < 8; d++) {
                    int di = HydroNetwork.DI[d], dj = HydroNetwork.DJ[d], yy = y + di, xx = x + dj, v = yy * n + xx;
                    if (yy < 0 || xx < 0 || yy >= n || xx >= n) continue;
                    float far = (di != 0 && dj != 0 ? 1.41421f : 1f) * RiverRouter.RES, weigh;
                    if (of[v] == home) {
                        weigh = 0.02f;   // (anywhere from the lagoon, the nearer to the river's mouth the better)
                    } else {
                        if (yy < lo || xx < lo || yy > hi || xx > hi || g[v] > RIDGE_M) continue;
                        weigh = of[v] != 0 ? 0.1f : 1f;
                    }
                    float c = cost[p] + far * weigh * (1f + height[v]), l = of[v] == home ? land[p] : land[p] + far * weigh * (1f + Math.max(0f, g[v]));
                    if (l > (half > 0 ? 3f * STRIP_M : STRIP_M) || c >= cost[v]) continue;
                    cost[v] = c;
                    land[v] = l;
                    back[v] = p;
                    queue.add(new long[]{(long) (c * 256f), v});
                }
            }
            return null;
        }
    }

    /**
     * The part of a way that the outlet's channel follows: from {@code lead} pixels before it leaves the lagoon to as many
     * beyond the sea's shore, straight on, all within rows and columns lo..hi. Null where nothing is left of it.
     */
    static int[] channel(Waters w, int[] way, int lead, int lo, int hi) {
        int n = w.n, home = w.of[way[0]], last = way.length - 1, leaves = last;
        while (leaves > 0 && w.of[way[leaves]] != home) leaves--;
        int first = leaves;
        while (first > 0 && leaves - first < lead && in(way[first - 1], n, lo, hi)) first--;
        if (!in(way[first], n, lo, hi)) first++;
        int sea = w.of[way[last]], a = Math.max(leaves, last - 6), y0 = way[a] / n, x0 = way[a] % n, y1 = way[last] / n, x1 = way[last] % n;
        double l = Math.max(1e-6, Math.hypot(y1 - y0, x1 - x0));
        int more = 0;
        int[] on = new int[lead];
        for (int t = 1, p = way[last]; t <= lead; t++) {
            int y = (int) Math.round(y1 + t * (y1 - y0) / l), x = (int) Math.round(x1 + t * (x1 - x0) / l), v = y * n + x;
            if (y < lo || x < lo || y > hi || x > hi || w.of[v] != sea) break;
            if (v != p) on[more++] = p = v;
        }
        int[] out = Arrays.copyOf(Arrays.copyOfRange(way, first, last + 1), last + 1 - first + more);
        System.arraycopy(on, 0, out, last + 1 - first, more);
        return out.length < 3 ? null : out;
    }

    private static boolean in(int p, int n, int lo, int hi) {
        return p / n >= lo && p / n <= hi && p % n >= lo && p % n <= hi;
    }

    private LagoonOutlet() {
    }
}
