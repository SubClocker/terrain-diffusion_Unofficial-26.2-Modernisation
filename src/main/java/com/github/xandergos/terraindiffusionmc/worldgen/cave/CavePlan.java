package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.ArrayList;
import java.util.List;

/**
 * What the caves of one cell of the river network share: its regions, the level of the water in each, where it comes out, and
 * the gates between regions. Everything follows from the cell's own ground, rivers and rock, so a region is the same whatever
 * was made before it, and both sides of a gate read the same gate. No passage crosses the edge of a cell.
 *
 * <p>A region with a spring has its water at the level of the lowest river, lake or shore that soluble rock reaches. A region
 * without one drains through a gate to a neighbour that is nearer to a spring; its water stands just under the sill of that
 * gate. So water goes to ever nearer springs and never round. Where neither is to be had the water comes out on a hillside, at
 * the lowest place where a bed of soluble rock is cut by it. A region with none of the three has no caves of this kind.
 */
public final class CavePlan {
    /** Blocks along a cell of the grid the passages are sought on, and rock kept over them. */
    static final int GRID = 16, ROOF = 12;
    /** Largest region (blocks). */
    private static final int REGION = 1024;
    /** Rock that dissolves less carries no passage. */
    static final float SOLUBLE = 0.25f;
    /** How much higher (blocks) than the water on both sides a gate lies. */
    private static final int SILL = 6;
    /** Cells of the slab of rock under each level, one above the other, and their height (blocks). */
    static final int DEEP = 6, STEP = 4;
    /** Gates and springs are joined to passages at most this many cells away. */
    private static final int NEAR = 4;
    /**
     * How much of a network is made: {@link #MANY} for worlds that are fun to explore, {@link #NATURE} for about as much passage
     * under a square kilometre as well-known real systems have.
     */
    public static final double MANY = 1, NATURE = 0.1;

    /** A passage from one region to the next: straight across their edge at (x, y, z), counted from the cell's corner. */
    record Gate(int from, int to, boolean alongX, double x, double y, double z, boolean drain) {
        /** Half its length (blocks): so far it is the same from both sides. */
        static final int REACH = 24;

        /** Its end in one of its two regions: x and z. */
        double[] end(int region) {
            int s = region == Math.min(from, to) ? -REACH : REACH;
            return new double[]{x + (alongX ? s : 0), z + (alongX ? 0 : s)};
        }
    }

    final CaveGround ground;
    final CaveRock rock;
    final long seed;
    /** Regions along a side, blocks along a region, grid cells along a region. */
    final int n, blocks, grid;
    final double mpb, amount;
    /** Per region: level of the water (NaN: none), regions to go to the next spring (-1: no way out), and the spring {x, y, z, water x, water z} or null. */
    final double[] water;
    final int[] hops;
    final double[][] spring;
    /** Whether that spring lies on a hillside, not at a river, a lake or the sea. */
    final boolean[] onHill;
    /** Per region the grid column its water leaves by, and the columns that hang together with it below the water: z * grid + x. */
    final int[] root;
    private final boolean[][] joined;
    private final short[][] roofs;
    final List<Gate> gates = new ArrayList<>();
    private final CaveRock.Point p = new CaveRock.Point();

    /**
     * @param seed   of the world and the cell together
     * @param amount how much of the network is made, {@link #NATURE} .. {@link #MANY}
     */
    public CavePlan(CaveGround ground, CaveRock rock, long seed, double amount) {
        this.ground = ground;
        this.rock = rock;
        this.seed = seed;
        this.amount = amount;
        this.mpb = ground.metresPerBlock();
        this.n = Math.max(1, (ground.size() + REGION - 1) / REGION);
        this.blocks = ground.size() / n;
        this.grid = blocks / GRID;
        int all = n * n;
        water = new double[all];
        hops = new int[all];
        spring = new double[all][];
        onHill = new boolean[all];
        root = new int[all];
        joined = new boolean[all][];
        roofs = new short[all][];
        java.util.Arrays.fill(water, Double.NaN);
        java.util.Arrays.fill(hops, -1);
        for (int r = 0; r < all; r++) {
            double[] s = spring(r);
            if (s != null) leaves(r, 0, s[1], s);
        }
        drains();
        for (int r = 0; r < all; r++) {
            double[] s = hops[r] < 0 ? hillside(r) : null;
            if (s == null) continue;
            onHill[r] = true;
            leaves(r, 0, s[1], s);
        }
        drains();
        links();
    }

    /** A region's water stands at {@code level} and leaves it at a place {@code at} (x, any, z). */
    private void leaves(int r, int far, double level, double[] at) {
        water[r] = level;
        hops[r] = far;
        if (far == 0) spring[r] = at;
        double low = bottom(level);
        root[r] = near(r, at[0], at[2], low, null);
        short[] roof = roofs(r);
        boolean[] in = new boolean[grid * grid];
        int[] stack = new int[grid * grid];
        int k = 0;
        stack[k++] = root[r];
        in[root[r]] = true;
        while (k > 0) {
            int c = stack[--k], cx = c % grid, cz = c / grid;
            for (int d = 0; d < 4; d++) {
                int px = cx + (d == 0 ? 1 : d == 2 ? -1 : 0), pz = cz + (d == 1 ? 1 : d == 3 ? -1 : 0), o = pz * grid + px;
                if (px < 1 || pz < 1 || px >= grid - 1 || pz >= grid - 1 || in[o] || roof[o] < low) continue;
                in[o] = true;
                stack[k++] = o;
            }
        }
        joined[r] = in;
    }

    /** Middle of the lowest cells under a level. */
    private static double bottom(double level) {
        return level - (DEEP - 1) * STEP;
    }

    /** The column nearest to a place that has rock over height {@code low} and, if given, is one of {@code of}; -1 none within {@link #NEAR}. */
    private int near(int r, double x, double z, double low, boolean[] of) {
        int cx = (int) Math.floor(x / GRID) - r % n * grid, cz = (int) Math.floor(z / GRID) - r / n * grid, best = -1, d2 = Integer.MAX_VALUE;
        short[] roof = roofs(r);
        for (int dz = -NEAR; dz <= NEAR; dz++)
            for (int dx = -NEAR; dx <= NEAR; dx++) {
                int px = cx + dx, pz = cz + dz, d = dx * dx + dz * dz;
                if (px < 1 || pz < 1 || px >= grid - 1 || pz >= grid - 1 || d >= d2 || roof[pz * grid + px] < low || of != null && !of[pz * grid + px]) continue;
                d2 = d;
                best = pz * grid + px;
            }
        return best;
    }

    /** The column of a region with a way to its spring that is nearest to a place, -1 none. */
    int joined(int r, double x, double z) {
        return near(r, x, z, bottom(water[r]), joined[r]);
    }

    /** Per grid column of a region: highest place (blocks over the sea, rounded down) for the middle of a passage. */
    short[] roofs(int r) {
        if (roofs[r] != null) return roofs[r];
        short[] out = new short[grid * grid];
        for (int cz = 0; cz < grid; cz++)
            for (int cx = 0; cx < grid; cx++) out[cz * grid + cx] = (short) Math.floor(roof(r % n * grid + cx, r / n * grid + cz));
        return roofs[r] = out;
    }

    /** Regions of the cell. */
    public int regions() {
        return n * n;
    }

    public double water(int region) {
        return water[region];
    }

    float dissolves(double x, double y, double z) {
        rock.at(ground.originX() + x * mpb, y * mpb, ground.originZ() + z * mpb, p);
        return p.dissolves;
    }

    private boolean inside(int region, double x, double z) {
        return Math.floor(x / blocks) == region % n && Math.floor(z / blocks) == region / n;
    }

    /** The lowest water of a region that soluble rock reaches: {x, level, z of the rock, x and z of the water}, or null. */
    private double[] spring(int region) {
        List<double[]> all = new ArrayList<>();
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        for (double[] w : ground.water()) {
            if (!inside(region, w[0], w[1])) continue;
            if (seen.add((int) (w[1] / GRID) * 4096 + (int) (w[0] / GRID))) all.add(w);
        }
        all.sort((a, b) -> a[2] != b[2] ? Double.compare(a[2], b[2]) : a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        int x0 = region % n * grid, z0 = region / n * grid;
        for (double[] w : all) {
            int cx = (int) (w[0] / GRID), cz = (int) (w[1] / GRID);
            double[] best = null;
            double near = Double.POSITIVE_INFINITY;
            for (int dz = -5; dz <= 5; dz++)
                for (int dx = -5; dx <= 5; dx++) {
                    int gx = cx + dx, gz = cz + dz;
                    if (gx < x0 + 1 || gz < z0 + 1 || gx >= x0 + grid - 1 || gz >= z0 + grid - 1) continue;
                    double x = (gx + 0.5) * GRID, z = (gz + 0.5) * GRID, d = dx * dx + dz * dz;
                    if (d >= near || roof(gx, gz) < w[2] || dissolves(x, w[2], z) < SOLUBLE) continue;
                    near = d;
                    best = new double[]{x, w[2], z, w[0], w[1]};
                }
            if (best != null) return best;
        }
        return null;
    }

    static final int[][] ROUND = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}, {2, 0}, {0, 2}, {-2, 0}, {0, -2}};

    /** Lowest ground two cells round a column, as far as the roofs tell. */
    static double valley(short[] roof, int grid, int cx, int cz) {
        int low = Integer.MAX_VALUE;
        for (int[] d : ROUND) low = Math.min(low, roof[(cz + d[1]) * grid + cx + d[0]]);
        return low + ROOF + 4;
    }

    /** The lowest place of a region where a hillside cuts soluble rock with some more of it below: {x, level of the water, z, x, z}, or null. */
    private double[] hillside(int r) {
        short[] roof = roofs(r);
        double[] best = null;
        double low = Double.POSITIVE_INFINITY;
        for (int cz = 2; cz < grid - 2; cz++)
            for (int cx = 2; cx < grid - 2; cx++) {
                double x = (r % n * grid + cx + 0.5) * GRID, z = (r / n * grid + cz + 0.5) * GRID, y = valley(roof, grid, cx, cz) + 3;
                for (; y <= roof[cz * grid + cx] && y < low; y += STEP) {
                    if (dissolves(x, y, z) < SOLUBLE || dissolves(x, y - 13, z) < SOLUBLE) continue;
                    low = y;
                    best = new double[]{x, y - 3, z, x, z};
                }
            }
        return best;
    }

    /** Highest place (blocks over the sea) for the middle of a passage in a grid column: under {@link #ROOF} blocks of rock and its own height. */
    double roof(int gx, int gz) {
        double t = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 5; k++)
            t = Math.min(t, ground.top((gx + (k == 4 ? 0.5 : (k & 1))) * GRID, (gz + (k == 4 ? 0.5 : k >> 1)) * GRID));
        return t - ROOF - 4;
    }

    /** Leads every region without a spring to one that is nearer to a spring, over the lowest sill of soluble rock. */
    private void drains() {
        for (int far = 1; far <= 2 * n; far++) {
            Gate[] found = new Gate[n * n];
            for (int r = 0; r < n * n; r++) {
                if (hops[r] >= 0) continue;
                for (int d = 0; d < 4; d++) {
                    int o = beside(r, d);
                    if (o < 0 || hops[o] != far - 1) continue;
                    Gate g = gate(r, o, water[o] + SILL, 0, true);
                    if (g != null && (found[r] == null || g.y < found[r].y)) found[r] = g;
                }
            }
            for (int r = 0; r < n * n; r++) {
                if (found[r] == null) continue;
                double[] e = found[r].end(r);
                leaves(r, far, Math.floor(found[r].y) - 2, new double[]{e[0], 0, e[1]});
                gates.add(found[r]);
            }
        }
    }

    /** Dry ways between regions that drain each for itself, over the water of both. */
    private void links() {
        for (int r = 0; r < n * n; r++)
            for (int d = 0; d < 2; d++) {
                int o = beside(r, d);
                if (o < 0 || hops[r] < 0 || hops[o] < 0) continue;
                boolean drain = false;
                for (Gate g : gates) drain |= g.from == r && g.to == o || g.from == o && g.to == r;
                long h = mix(seed ^ 0x51AB1E5L * (r * 64L + d));
                if (!drain && unit(h) > 0.8) continue;
                Gate g = gate(r, o, Math.max(water[r], water[o]) + SILL + 24 * unit(mix(h + 1)), 1 + d, false);
                if (g != null) gates.add(g);
            }
    }

    /** Neighbour of a region: 0 east, 1 south, 2 west, 3 north; -1 past the cell's edge. */
    private int beside(int r, int d) {
        int x = r % n + (d == 0 ? 1 : d == 2 ? -1 : 0), z = r / n + (d == 1 ? 1 : d == 3 ? -1 : 0);
        return x < 0 || z < 0 || x >= n || z >= n ? -1 : z * n + x;
    }

    /**
     * The lowest way through soluble rock from region a to region b at {@code least} blocks over the sea or more, or null. Only
     * where passages can lead on from it on both sides.
     */
    private Gate gate(int a, int b, double least, int salt, boolean drain) {
        boolean alongX = a / n == b / n;
        int ex = Math.max(a % n, b % n) * blocks, ez = Math.max(a / n, b / n) * blocks;
        Gate best = null;
        double worst = Double.POSITIVE_INFINITY;
        for (int t = 1; t < grid / 2 - 1; t++) {
            double at = (2 * t + 1) * GRID, x = alongX ? ex : ex + at, z = alongX ? ez + at : ez;
            double top = Double.POSITIVE_INFINITY;
            for (int s = -Gate.REACH; s <= Gate.REACH; s += 12) top = Math.min(top, ground.top(alongX ? x + s : x, alongX ? z : z + s));
            top -= ROOF + 4;
            Gate g = new Gate(a, b, alongX, x, 0, z, drain);
            double[] ea = g.end(a), eb = g.end(b);
            if (joined(b, eb[0], eb[1]) < 0 || !drain && joined(a, ea[0], ea[1]) < 0) continue;
            // (a little chance in the choice, or all gates would sit at the lowest corner of the edge)
            double luck = 14 * unit(mix(seed ^ (a * 31L + b) * 0x9E3779B97F4A7C15L ^ (t * 7919L + salt)));
            for (double y = Math.ceil(least); y <= Math.min(top, least + 160) && y + luck < worst; y += 4) {
                boolean open = true;
                for (int s = -Gate.REACH; s <= Gate.REACH && open; s += 6) open = dissolves(alongX ? x + s : x, y, alongX ? z : z + s) >= SOLUBLE;
                if (!open || drain && near(a, ea[0], ea[1], bottom(Math.floor(y) - 2), null) < 0) continue;
                worst = y + luck;
                best = new Gate(a, b, alongX, x, y, z, drain);
                break;
            }
        }
        return best;
    }

    /** The passages of a region; none where its water has no way out. */
    public CaveNet solve(int region) {
        return new CaveSolver(this, region).solve();
    }

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    /** A number 0..1 from a mixed one. */
    static double unit(long h) {
        return (mix(h) >>> 11) * 0x1.0p-53;
    }
}
