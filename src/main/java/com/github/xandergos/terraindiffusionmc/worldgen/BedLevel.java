package com.github.xandergos.terraindiffusionmc.worldgen;

import java.util.Arrays;

/**
 * How far (m, up) the beds of layered rock lie above where the rock model hangs them, so that strong beds meet the walls of
 * the ground and weak ones its gentle slopes. On real ground beds make the walls: steep ground keeps to certain heights, those
 * of the strong beds. The 30 m ground here knows nothing of the beds, and the beds nothing of it.
 *
 * <p>Nodes stand every {@value #STEP} native pixels. Each looks at the ground {@value #WINDOW} pixels to all sides, and asks
 * for every shift of up to {@value #MOST} m how strong the beds in its steep ground would be. (Gentle ground has no say: the
 * flat top of a mesa lies on a strong bed too.) Neighbours differ by
 * {@value #BEND} m at most, which bounds the dip that is added. Nodes at the corners of a cell of {@value #CELL} pixels (a cell
 * of the rivers) choose alone, those on its edges together between their corners, those inside together between the edges. So a
 * cell needs no ground but its own and {@value #WINDOW} pixels around, which its rivers have loaded anyway, and the cells on
 * both sides of an edge find the same.
 *
 * <p>That is not enough where much weak rock lies in one piece. So the whole pile is moved first, by {@value #WIDE_MOST} m at
 * most and as slowly as nodes {@value #WIDE} cells apart allow. These go by what the terrain models know of whole cells before
 * they make any ground: their mean and their low height, between and a little above which the walls stand. Two strong beds may
 * suit the same walls, and were each node to choose alone, neighbours would choose different ones, and between them the walls
 * would lie in the weak rock that parts the two. So half of the nodes, like the white squares of a chessboard, choose alone, and
 * each of the others by how the beds come to lie between it and the four beside it.
 *
 * <p>Little to gain leaves the beds where they are: in ground without walls, and in rock that is as strong at every height.
 */
public final class BedLevel {
    private BedLevel() {
    }

    /** What a rock model tells of itself. */
    public interface Beds {
        /**
         * Strength, -1 (clay) to 1 (massive), of the rock that the model has at world metres x, z and height y (m) before any
         * shift, by step: {@code out[k]} for y = low + k * {@link #RISE}.
         */
        void strength(double x, double z, double regional, double low, float[] out);

        /** How level (0..1) the beds lie at a place: where they are folded, one best height for all means little. */
        default double level(double x, double z) {
            return 1;
        }
    }

    /** The 30 m ground over native pixels i0..i1, j0..j1 (rows along z), m. */
    public interface Ground {
        float[] get(int i0, int j0, int i1, int j1);
    }

    /** The mean and the low (5 in 100) height (m) of the cells of rows ci0..ci1 and columns cj0..cj1: {@code [0]} and {@code [1]}, row by row. */
    public interface Cells {
        float[][] get(int ci0, int cj0, int ci1, int cj1);
    }

    /** Cells between the wide nodes, and how far (m) they move the beds. */
    public static final int WIDE = 2, WIDE_MOST = 300;
    /** Walls stand from the low height of a cell to this share of (mean - low) above its mean. (Fitted: half of the wall ground of real canyon country lies near the mean of its cell.) */
    private static final double ABOVE = 1.2;
    /** Relief (mean - low, m) from which a cell begins to have a say, and has it fully. */
    private static final double FLAT = 60, DEEP = 150;

    public static final int CELL = 256, STEP = 64, WINDOW = 40, SIDE = CELL / STEP + 1;
    /** Step of heights and shifts (m), the furthest shift, and the most by which neighbours differ (1.8 degrees over {@value #STEP} pixels of 30 m). */
    public static final int RISE = 10, MOST = 200, BEND = 60;
    private static final int M = MOST / RISE, V = 2 * M + 1, B = BEND / RISE;
    /**
     * The furthest shift on the edge of a cell, in steps: each edge is chosen without its opposite, which is {@code SIDE - 1}
     * nodes away, and however the two turn out, the nodes between them must be able to go from one to the other.
     */
    private static final int EDGE = (SIDE - 1) * B / 2;
    /** Slopes (rise over run) from which ground begins to count as a wall, and counts fully. */
    private static final double GENTLE = 1.0, STEEP = 1.4;
    /** Share of a window that is wall from which its walls begin to have a say, and have it fully. */
    private static final double FEW = 0.01, ENOUGH = 0.06;
    /** What the full shift must gain at least in the mean strength of the walls (from -1 to 1); half the shift a quarter of it. */
    private static final double WORTH = 0.12;
    /** Patches along a window's side: each asks for the beds at its own middle, since they dip and change. */
    private static final int PATCHES = 3;

    /** The wide shift (m) at the corner of cell (ci, cj), as {@link #wide} finds it; both are multiples of {@value #WIDE}. */
    public interface Nodes {
        float get(int ci, int cj);
    }

    /** Whether a wide node chooses first and alone. The others lie between four of these, as on a chessboard, and know only them. */
    private static boolean first(int ci, int cj) {
        return (Math.floorDiv(ci, WIDE) + Math.floorDiv(cj, WIDE) & 1) == 0;
    }

    /**
     * The wide shift (m) at the corner of cell (ci, cj) that is nearest to cell (0, 0) on both axes; both are multiples of
     * {@value #WIDE}. {@code nodes}: those that choose first; only the four beside a node that does not are asked for.
     */
    public static float wide(Cells cells, Beds beds, Nodes nodes, int ci, int cj, double res) {
        int n = 2 * WIDE, most = WIDE_MOST / RISE, v = 2 * most + 1;
        float[][] h = cells.get(ci - WIDE, cj - WIDE, ci + WIDE, cj + WIDE);
        boolean[] known = new boolean[9];
        float[] shift = new float[9];
        double[] sum = new double[v];
        double all = 0;
        boolean asked = first(ci, cj);
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                double mean = h[0][r * n + c], low = Math.max(0, h[1][r * n + c]), relief = mean - low, w = Math.max(0, Math.min(1, (relief - FLAT) / (DEEP - FLAT)));
                if (w <= 0) continue;
                double x = (cj - WIDE + c + 0.5) * CELL * res, z = (ci - WIDE + r + 0.5) * CELL * res;
                w *= beds.level(x, z);
                if (w <= 0) continue;
                for (int k = 1; !asked && k < 9; k += 2) {
                    known[k] = true;
                    shift[k] = nodes.get(ci + (k / 3 - 1) * WIDE, cj + (k % 3 - 1) * WIDE);
                }
                asked = true;
                // the beds in this cell lie between those of the four nodes around it; one that has not chosen yet will do as this one does
                int first = r / WIDE * 3 + c / WIDE;
                double tr = (r % WIDE + 0.5) / WIDE, tc = (c % WIDE + 0.5) / WIDE, fixed = 0, own = 0;
                for (int k = 0; k < 4; k++) {
                    int at = first + k / 2 * 3 + k % 2;
                    double part = (k / 2 == 0 ? 1 - tr : tr) * (k % 2 == 0 ? 1 - tc : tc);
                    if (known[at]) fixed += part * shift[at];
                    else own += part;
                }
                int rows = (int) ((1 + ABOVE) * relief / RISE);
                float[] strength = new float[rows + v - 1];
                beds.strength(x, z, mean, low - WIDE_MOST + 0.5 * RISE, strength);
                double[] walls = new double[v];
                for (int s = 0; s < v; s++) {
                    for (int y = 0; y < rows; y++) walls[s] += strength[y + 2 * most - s];
                }
                for (int s = 0; s < v; s++) sum[s] += w * walls[(int) Math.round((fixed + own * (s - most) * RISE) / RISE) + most] / rows;
                all += w * own;   // (what lies nearer to the others is little moved by this one, and tells it little)
            }
        }
        if (all <= 0) return 0f;
        float[] gain = new float[v];
        for (int s = 0; s < v; s++) {
            double far = (s - most) / (double) most;
            gain[s] = (float) ((sum[s] - sum[most]) / all - WORTH * far * far);
        }
        return (best(gain, most, most) - most) * RISE;
    }

    /** The wide shift (m) at row r and column c, in native pixels of the world. */
    private static double wide(Nodes nodes, double r, double c) {
        double w = WIDE * (double) CELL, a = r / w, b = c / w;
        int ia = (int) Math.floor(a), ib = (int) Math.floor(b), i = ia * WIDE, j = ib * WIDE;
        double ta = a - ia, tb = b - ib;
        double up = nodes.get(i, j) * (1 - tb) + (tb > 0 ? nodes.get(i, j + WIDE) * tb : 0);
        return ta > 0 ? up * (1 - ta) + (nodes.get(i + WIDE, j) * (1 - tb) + (tb > 0 ? nodes.get(i + WIDE, j + WIDE) * tb : 0)) * ta : up;
    }

    /** Shifts (m), wide and fine together, of the nodes of cell (ci, cj): {@value #SIDE} x {@value #SIDE}, rows along z. */
    public static float[] cell(Ground ground, Beds beds, Nodes nodes, int ci, int cj, double res) {
        float[] out = fine(ground, (x, z, regional, low, o) -> beds.strength(x, z, regional, low - wide(nodes, z / res, x / res), o), beds, ci, cj, res);
        // (between the nodes of a cell the wide shift is what it is between the wide nodes: both go in a straight line along each axis)
        for (int k = 0; k < out.length; k++) out[k] += (float) wide(nodes, ci * (double) CELL + k / SIDE * STEP, cj * (double) CELL + k % SIDE * STEP);
        return out;
    }

    /** What the fine shift adds at the nodes of a cell. */
    private static float[] fine(Ground ground, Beds beds, Beds level, int ci, int cj, double res) {
        int n = CELL + 2 * WINDOW, i0 = ci * CELL - WINDOW, j0 = cj * CELL - WINDOW;
        float[] g = ground.get(i0, j0, i0 + n, j0 + n);
        float[][] gain = new float[SIDE * SIDE][];
        for (int a = 0; a < SIDE; a++) {
            for (int b = 0; b < SIDE; b++) gain[a * SIDE + b] = gains(g, n, a * STEP, b * STEP, i0, j0, beds, level, res);
        }
        int[] at = choose(gain);
        float[] out = new float[at.length];
        for (int k = 0; k < out.length; k++) out[k] = (at[k] - M) * RISE;
        return out;
    }

    /** What each shift gains at the node whose window begins at row r0 and column c0 of the ground g (n wide). */
    private static float[] gains(float[] g, int n, int r0, int c0, int i0, int j0, Beds beds, Beds level, double res) {
        int w = 2 * WINDOW;
        double[] wall = new double[w * w];
        double all = 0, mean = 0;
        float lowest = Float.MAX_VALUE, highest = -Float.MAX_VALUE;
        for (int r = 0; r < w; r++) {
            for (int c = 0; c < w; c++) {
                int q = (r0 + r) * n + c0 + c, up = r0 + r > 0 ? q - n : q, down = r0 + r < n - 1 ? q + n : q, left = c0 + c > 0 ? q - 1 : q, right = c0 + c < n - 1 ? q + 1 : q;
                // (windows of the same node in two cells lie at other places of their ground: so the outermost pixels, whose slope is one-sided in one of them, do not count)
                if (r == 0 || c == 0 || r == w - 1 || c == w - 1) {
                    wall[r * w + c] = -1;
                    continue;
                }
                double gz = (g[down] - g[up]) / (2 * res), gx = (g[right] - g[left]) / (2 * res), t = (Math.sqrt(gx * gx + gz * gz) - GENTLE) / (STEEP - GENTLE);
                t = g[q] <= 0f ? 0 : Math.max(0, Math.min(1, t));
                all += wall[r * w + c] = t * t * (3 - 2 * t);
                mean += g[q];
                lowest = Math.min(lowest, g[q]);
                highest = Math.max(highest, g[q]);
            }
        }
        float[] gain = new float[V];
        int inner = (w - 2) * (w - 2);
        double share = all / inner, say = Math.max(0, Math.min(1, (share - FEW) / (ENOUGH - FEW)));
        if (say <= 0) {
            for (int s = 0; s < V; s++) gain[s] = -loss(s);
            return gain;
        }
        say *= level.level((j0 + c0 + WINDOW) * res, (i0 + r0 + WINDOW) * res);
        mean /= inner;
        int low = (int) Math.floor(lowest / RISE), rows = (int) Math.floor(highest / RISE) - low + 1;
        float[] strength = new float[rows + V - 1];
        double[] walls = new double[rows], sum = new double[V];
        for (int a = 0; a < PATCHES; a++) {
            for (int b = 0; b < PATCHES; b++) {
                int ra = a * w / PATCHES, rb = (a + 1) * w / PATCHES, ca = b * w / PATCHES, cb = (b + 1) * w / PATCHES;
                Arrays.fill(walls, 0);
                for (int r = ra; r < rb; r++) {
                    for (int c = ca; c < cb; c++) {
                        double t = wall[r * w + c];
                        if (t > 0) walls[(int) Math.floor(g[(r0 + r) * n + c0 + c] / RISE) - low] += t;
                    }
                }
                beds.strength((j0 + c0 + 0.5 * (ca + cb)) * res, (i0 + r0 + 0.5 * (ra + rb)) * res, mean, (low - M + 0.5) * RISE, strength);
                // beds moved up by s stand at height y with what they had at y - s
                for (int s = 0; s < V; s++) {
                    double v = 0;
                    for (int y = 0; y < rows; y++) if (walls[y] != 0) v += walls[y] * strength[y + 2 * M - s];
                    sum[s] += v;
                }
            }
        }
        for (int s = 0; s < V; s++) {
            gain[s] = (float) (say * (sum[s] - sum[M]) / all) - loss(s);
        }
        return gain;
    }

    private static float loss(int s) {
        double far = (s - M) / (double) M;
        return (float) (WORTH * far * far);
    }

    /** Each node's shift (an index into its gains): the most for all together, neighbours at most {@link #B} apart. */
    static int[] choose(float[][] gain) {
        int n = SIDE, e = n - 1;
        int[] at = new int[n * n];
        for (int a = 0; a < n; a += e) {
            for (int b = 0; b < n; b += e) at[a * n + b] = best(gain[a * n + b], M, EDGE);
        }
        for (int a = 0; a < n; a += e) line(gain, at, a * n, 1, null);
        for (int b = 0; b < n; b += e) line(gain, at, b, n, null);
        // inside: begun from the highest that fits all of the edge, then row after row between its neighbours
        for (int a = 1; a < e; a++) {
            for (int b = 1; b < e; b++) {
                int m = Integer.MAX_VALUE;
                for (int k = 0; k < n * n; k++) {
                    int ka = k / n, kb = k % n;
                    if (ka == 0 || kb == 0 || ka == e || kb == e) m = Math.min(m, at[k] + B * (Math.abs(ka - a) + Math.abs(kb - b)));
                }
                at[a * n + b] = Math.min(V - 1, m);
            }
        }
        for (int sweep = 0; sweep < 4; sweep++) {
            for (int a = 1; a < e; a++) line(gain, at, a * n, 1, at);
        }
        return at;
    }

    /** The shift of at most {@code far} steps from {@code none} that gains most; of two alike the smaller one. */
    private static int best(float[] gain, int none, int far) {
        int k = none;
        for (int d = 1; d <= Math.min(none, far); d++) {
            if (gain[none - d] > gain[k]) k = none - d;
            if (gain[none + d] > gain[k]) k = none + d;
        }
        return k;
    }

    /** The best way from the first to the last node of a line, whose ends stand; {@code sides}: the nodes one line up and down bind it too. */
    private static void line(float[][] gain, int[] at, int from, int by, int[] sides) {
        int e = SIDE - 1;
        float[][] sum = new float[SIDE][V];
        int[][] back = new int[SIDE][V];
        for (float[] s : sum) Arrays.fill(s, Float.NEGATIVE_INFINITY);
        sum[0][at[from]] = 0f;
        for (int k = 1; k <= e; k++) {
            int q = from + k * by, low = sides == null ? M - EDGE : 0, high = sides == null ? M + EDGE : V - 1;
            if (k == e) low = high = at[q];
            else if (sides != null) {
                low = Math.max(low, Math.max(sides[q - SIDE], sides[q + SIDE]) - B);
                high = Math.min(high, Math.min(sides[q - SIDE], sides[q + SIDE]) + B);
            }
            for (int v = low; v <= high; v++) {
                for (int u = Math.max(0, v - B); u <= Math.min(V - 1, v + B); u++) {
                    float s = sum[k - 1][u];
                    if (s > sum[k][v]) {
                        sum[k][v] = s;
                        back[k][v] = u;
                    }
                }
                sum[k][v] += gain[q][v];
            }
        }
        for (int k = e, v = at[from + e * by]; k > 0; k--) {
            at[from + k * by] = v;
            v = back[k][v];
        }
    }

    /** The shift (m) at row r and column c (native pixels from the cell's first) between a cell's nodes. */
    public static float between(float[] nodes, double r, double c) {
        double a = r / STEP, b = c / STEP;
        int ia = Math.max(0, Math.min(SIDE - 2, (int) a)), ib = Math.max(0, Math.min(SIDE - 2, (int) b)), q = ia * SIDE + ib;
        double ta = a - ia, tb = b - ib;
        return (float) ((nodes[q] * (1 - tb) + nodes[q + 1] * tb) * (1 - ta) + (nodes[q + SIDE] * (1 - tb) + nodes[q + SIDE + 1] * tb) * ta);
    }
}
