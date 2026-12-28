package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.ArrayList;
import java.util.List;

/**
 * What the caves of one cell of the river network share: its regions, the level of the water in each, where it comes out, and
 * the gates between regions. Everything follows from the cell's own ground, rivers and rock, so a region is the same whether or
 * not anything beside the cell is known, and both sides of a gate read the same gate. No passage crosses the edge of a cell.
 *
 * <p>A region with a spring has its water at the level of the lowest river, lake or shore that soluble rock reaches. A region
 * without one drains through a gate to a neighbour that is nearer to a spring; its water stands just under the sill of that
 * gate. So water goes to ever nearer springs and never round.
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

    /** A passage from one region to the next: straight across their edge at (x, y, z), counted from the cell's corner. */
    record Gate(int from, int to, boolean alongX, double x, double y, double z, boolean drain) {
        /** Half its length (blocks): so far it is the same from both sides. */
        static final int REACH = 24;
    }

    final CaveGround ground;
    final CaveRock rock;
    final long seed;
    /** Regions along a side, blocks along a region, grid cells along a region. */
    final int n, blocks, grid;
    final double mpb;
    /** Per region: level of the water, regions to go to the next spring (-1: no way out), and the spring {x, y, z, water x, water z} or null. */
    final double[] water;
    final int[] hops;
    final double[][] spring;
    final List<Gate> gates = new ArrayList<>();
    private final CaveRock.Point p = new CaveRock.Point();

    /** @param seed of the world and the cell together */
    public CavePlan(CaveGround ground, CaveRock rock, long seed) {
        this.ground = ground;
        this.rock = rock;
        this.seed = seed;
        this.mpb = ground.metresPerBlock();
        this.n = Math.max(1, (ground.size() + REGION - 1) / REGION);
        this.blocks = ground.size() / n;
        this.grid = blocks / GRID;
        water = new double[n * n];
        hops = new int[n * n];
        spring = new double[n * n][];
        for (int r = 0; r < n * n; r++) {
            hops[r] = -1;
            spring[r] = spring(r);
            if (spring[r] != null) {
                hops[r] = 0;
                water[r] = spring[r][1];
            }
        }
        drains();
        for (int r = 0; r < n * n; r++) if (hops[r] < 0) water[r] = hollow(r);
        links();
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
                hops[r] = far;
                water[r] = Math.floor(found[r].y) - 2;
                gates.add(found[r]);
            }
        }
    }

    /** Dry ways between regions that drain each for itself, over the water of both. */
    private void links() {
        for (int r = 0; r < n * n; r++)
            for (int d = 0; d < 2; d++) {
                int o = beside(r, d);
                if (o < 0) continue;
                boolean joined = false;
                for (Gate g : gates) joined |= g.from == r && g.to == o || g.from == o && g.to == r;
                long h = mix(seed ^ 0x51AB1E5L * (r * 64L + d));
                if (!joined && unit(h) > 0.8) continue;
                Gate g = gate(r, o, Math.max(water[r], water[o]) + SILL + 24 * unit(mix(h + 1)), 1 + d, false);
                if (g != null) gates.add(g);
            }
    }

    /** Neighbour of a region: 0 east, 1 south, 2 west, 3 north; -1 past the cell's edge. */
    private int beside(int r, int d) {
        int x = r % n + (d == 0 ? 1 : d == 2 ? -1 : 0), z = r / n + (d == 1 ? 1 : d == 3 ? -1 : 0);
        return x < 0 || z < 0 || x >= n || z >= n ? -1 : z * n + x;
    }

    /** The lowest way through soluble rock from region a to region b at {@code least} blocks over the sea or more, or null. */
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
            // (a little chance in the choice, or all gates would sit at the lowest corner of the edge)
            double luck = 14 * unit(mix(seed ^ (a * 31L + b) * 0x9E3779B97F4A7C15L ^ (t * 7919L + salt)));
            for (double y = Math.ceil(least); y <= Math.min(top, least + 160) && y + luck < worst; y += 4) {
                boolean open = true;
                for (int s = -Gate.REACH; s <= Gate.REACH && open; s += 6) open = dissolves(alongX ? x + s : x, y, alongX ? z : z + s) >= SOLUBLE;
                if (!open) continue;
                worst = y + luck;
                best = new Gate(a, b, alongX, x, y, z, drain);
                break;
            }
        }
        return best;
    }

    /** Level of the water in a region it can't leave: a little under the lowest ground. */
    private double hollow(int r) {
        double low = Double.POSITIVE_INFINITY;
        for (int gz = 0; gz < grid; gz += 2)
            for (int gx = 0; gx < grid; gx += 2) low = Math.min(low, roof(r % n * grid + gx, r / n * grid + gz));
        return Math.floor(low);
    }

    /** The passages of a region. */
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
