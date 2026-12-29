package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * The pool of a hot spring and the runnel that leads its water to the nearest brook, planned on the finished columns alone:
 * every chunk they cross lays its own part of the same plan. Water stays where it is laid: all round it the ground is as high,
 * or is raised by one block.
 */
public final class SpringPool {
    /** The finished columns with their heights in blocks. */
    interface Ground {
        /** The first free block over the ground. */
        int top(int x, int z);

        /** The first free block over the water that stands or runs here, or {@link #DRY}. */
        int water(int x, int z);
    }

    static final int DRY = Integer.MIN_VALUE;
    /** How far (m) the runnel goes for a brook, and the pool and runnel from the column at most, with the ground they ask for. */
    static final double FAR = 120;
    /** Blocks it is dug into the ground at most. */
    private static final int DEEP = 2;

    /** What becomes of a column. */
    public enum Part { POOL, RUNNEL, BANK }

    /**
     * One column of the plan.
     *
     * @param y    height of its topmost block of water, or of the bank
     * @param from first free block over the ground before: what is above {@code y} below it goes
     * @param fall height up to which water falls onto {@code y}: {@code y} where it does not
     */
    public record Cell(Part part, int y, int from, int fall) {
    }

    /** By column ({@link #key}). */
    final Map<Long, Cell> cells = new HashMap<>();
    /** Whether the water finds a brook. */
    boolean runs;

    private SpringPool() {
    }

    static long key(int x, int z) {
        return (long) x << 32 ^ z & 0xFFFFFFFFL;
    }

    /** How far (blocks) from the column's pixel anything of it can lie. */
    static int reach(double m) {
        return (int) Math.ceil((SpringPlace.FROM_PIXEL + FAR) / m) + SpringPlace.pool(m) + 2;
    }

    /** The plan for a pool at {@code c}, or null where the ground does not hold one. {@code m}: metres a block. */
    static SpringPool plan(SpringPlace.Column c, double m, Ground g) {
        SpringPool p = new SpringPool();
        int r = c.pool(), y = g.top(c.x(), c.z()) - 1;
        // as low as the lowest ground of the pool, so that it is let into the ground and not built upon it
        for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) if (in(a, b, r)) y = Math.min(y, g.top(c.x() + a, c.z() + b) - 1);
        for (int b = -r; b <= r; b++)
            for (int a = -r; a <= r; a++) {
                if (!in(a, b, r)) continue;
                int t = g.top(c.x() + a, c.z() + b);
                if (t - 1 - y > DEEP || g.water(c.x() + a, c.z() + b) != DRY) return null;
                p.cells.put(key(c.x() + a, c.z() + b), new Cell(Part.POOL, y, t, y));
            }
        p.runnel(c, y, (int) Math.floor(FAR / m), g);
        return p.banks(g) ? p : null;
    }

    private static boolean in(int a, int b, int r) {
        return a * a + b * b <= r * r + (r > 1 ? 1 : 0);
    }

    private static final int[] DX = {1, 0, -1, 0}, DZ = {0, 1, 0, -1};

    /** Leads the water to the nearest brook, downhill and round what rises; leaves the pool alone where none can be reached. */
    private void runnel(SpringPlace.Column c, int y0, int far, Ground g) {
        int n = 2 * far + 1, x0 = c.x() - far, z0 = c.z() - far;
        if (far < c.pool() + 1) return;
        int[] back = new int[n * n];
        double[] cost = new double[n * n];
        Arrays.fill(cost, Double.MAX_VALUE);
        int start = far * n + far, end = -1;
        cost[start] = 0;
        back[start] = -1;
        PriorityQueue<double[]> open = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        open.add(new double[]{0, start});
        while (!open.isEmpty()) {
            double[] q = open.poll();
            int k = (int) q[1], i = k / n, j = k % n;
            if (q[0] > cost[k]) continue;
            if (g.water(x0 + j, z0 + i) != DRY) {
                end = k;
                break;
            }
            int t = g.top(x0 + j, z0 + i);
            for (int d = 0; d < 4; d++) {
                int a = i + DZ[d], b = j + DX[d];
                if (a < 0 || b < 0 || a >= n || b >= n || (a - far) * (a - far) + (b - far) * (b - far) > far * far) continue;
                int u = g.top(x0 + b, z0 + a);
                if (u - 1 - y0 > DEEP) continue;
                double w = q[0] + 1 + 4 * Math.max(0, u - t) + 4 * Math.max(0, u - 1 - y0);
                int l = a * n + b;
                if (w < cost[l]) {
                    cost[l] = w;
                    back[l] = k;
                    open.add(new double[]{w, l});
                }
            }
        }
        if (end < 0) return;
        int len = 0;
        for (int k = back[end]; k >= 0; k = back[k]) len++;
        int[] way = new int[len];
        for (int k = back[end]; k >= 0; k = back[k]) way[--len] = k;
        int brook = g.water(x0 + end % n, z0 + end / n) - 1, y = y0;
        if (brook > y0) return;
        Map<Long, Cell> cut = new HashMap<>();
        for (int k : way) {
            int x = x0 + k % n, z = z0 + k / n;
            if (cells.containsKey(key(x, z))) continue;
            int t = g.top(x, z), was = y;
            y = Math.max(brook, Math.min(y, t - 1));
            // rather one block deeper than with a bank on both sides
            int low = Integer.MAX_VALUE;
            for (int d = 0; d < 4; d++) if (g.water(x + DX[d], z + DZ[d]) == DRY) low = Math.min(low, g.top(x + DX[d], z + DZ[d]) - 1);
            if (low < y && t - 1 - low <= DEEP) y = Math.max(brook, low);
            if (t - 1 - y > DEEP || y > t) return;
            cut.put(key(x, z), new Cell(Part.RUNNEL, y, t, was));
        }
        cells.putAll(cut);
        runs = true;
    }

    /** Raises the ground beside the water where it is lower. False where one block does not do. */
    private boolean banks(Ground g) {
        Map<Long, Cell> more = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            int x = (int) (e.getKey() >> 32), z = e.getKey().intValue(), y = e.getValue().y;
            for (int d = 0; d < 4; d++) {
                long k = key(x + DX[d], z + DZ[d]);
                if (cells.containsKey(k) || g.water(x + DX[d], z + DZ[d]) != DRY) continue;
                int t = g.top(x + DX[d], z + DZ[d]);
                if (t - 1 >= y) continue;
                if (y - t > 0) return false;
                more.merge(k, new Cell(Part.BANK, y, t, y), (a, b) -> a.y >= b.y ? a : b);
            }
        }
        cells.putAll(more);
        return true;
    }
}
