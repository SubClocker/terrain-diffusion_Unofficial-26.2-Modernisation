package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.hydro.WakeFlow;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds what stands in running water and comes through its surface, or nearly: rocks, posts, piers, walls, logs, whatever the
 * blocks are. Works on a square of columns that {@link Wakes} has read from the world; blocks that touch are one thing. Pure
 * Java.
 */
final class WakeObstacles {
    /** What a column is. */
    static final byte UNKNOWN = 0, LAND = 1, WATER = 2, BLOCK = 3, BUMP = 4;

    /** A square of columns, one per block. */
    static final class Grid {
        final int ox, oz, m;
        final byte[] kind;
        /** The river's current (m/s, x east, z south) and depth (blocks). */
        final float[] u, v, depth;
        /** Of a {@link #BLOCK}: its box in the water's top layer (0..1), how far its underside lies below the surface and its top over it. */
        final float[] x0, x1, z0, z1, draft, rise;
        /** The water over a {@link #BUMP} (blocks). */
        final float[] over;
        /** The height of the water's surface (block y), another one above a step than below it. */
        final int[] level;

        Grid(int ox, int oz, int m) {
            this.ox = ox;
            this.oz = oz;
            this.m = m;
            kind = new byte[m * m];
            u = new float[m * m];
            v = new float[m * m];
            depth = new float[m * m];
            x0 = new float[m * m];
            x1 = new float[m * m];
            z0 = new float[m * m];
            z1 = new float[m * m];
            draft = new float[m * m];
            rise = new float[m * m];
            over = new float[m * m];
            level = new int[m * m];
        }

        void water(int k, float uu, float vv, float d) {
            kind[k] = WATER;
            u[k] = uu;
            v[k] = vv;
            depth[k] = d;
        }

        void block(int k, float ax, float bx, float az, float bz, float down, float up) {
            kind[k] = BLOCK;
            x0[k] = ax;
            x1[k] = bx;
            z0[k] = az;
            z1[k] = bz;
            draft[k] = down;
            rise[k] = up;
        }

        /** The current at a place in blocks into {@code out} (u, v, depth); false where no water runs. */
        boolean at(double x, double z, double[] out) {
            int i = (int) Math.floor(x) - ox, j = (int) Math.floor(z) - oz;
            if (i < 0 || j < 0 || i >= m || j >= m) return false;
            int k = j * m + i;
            if (kind[k] != WATER && kind[k] != BUMP) return false;
            out[0] = u[k];
            out[1] = v[k];
            out[2] = depth[k];
            return true;
        }
    }

    /** One thing in the water. */
    static final class Thing {
        /** Its middle (blocks), the way of the water there (unit). */
        double x, z, dx, dz;
        /** Width across the current and length along it (blocks); joined to a bank it counts twice as wide, its middle on the bank. */
        double d, l;
        /** The river's speed and what is left of it behind others (m/s), its depth, the water over the thing's top (0: it stands out). */
        double river, u, h, over;
        /** How far its top stands out of the still water (blocks). */
        double rise;
        /** Which part of the depth it bars, 0..1. */
        double share = 1;
        /** Joined to the bank on the left (1), the right (2) looking downstream; both: a wall across the river. */
        int banks;
        /** How the current turns (1 / blocks). */
        double bend;
        /** Its edges against and with the current, for strips STRIP wide from n0 on. */
        double n0;
        float[] front, back;
        long seed;
        static final double STRIP = 0.25;

        double front(double n) {
            return front[strip(n)];
        }

        double back(double n) {
            return back[strip(n)];
        }

        private int strip(double n) {
            if (banks == 1 && n < 0 || banks == 2 && n > 0) n = -n;
            return Math.max(0, Math.min(front.length - 1, (int) Math.floor((n - n0) / STRIP)));
        }

        /** A number 0..1 of its own. */
        double own(int i) {
            long h = (seed + i * 0x9E3779B97F4A7C15L) * 0xBF58476D1CE4E5B9L;
            h = (h ^ h >>> 30) * 0x94D049BB133111EBL;
            return ((h ^ h >>> 31) >>> 12) * 0x1p-52;
        }

        /** What this thing's picture depends on. */
        long print() {
            long a = seed;
            for (double v : new double[]{dx * 100, dz * 100, d * 8, l * 8, u * 40, h * 4, over * 8, share * 8, Math.min(rise, 2) * 8, banks, bend * 2000}) a = a * 1000003 + Math.round(v);
            return a * 31 + Arrays.hashCode(front);
        }
    }

    /** The largest things that count as standing in the river, across it and in blocks; larger ones divide it. */
    private static final int LARGE = 40, ISLAND = 60;

    private WakeObstacles() {
    }

    /** All things in the grid, those that come out of the water first; at most {@code most}, the nearest to (px, pz). */
    static List<Thing> find(Grid g, double px, double pz, int most) {
        int m = g.m;
        islands(g);
        List<Thing> out = new ArrayList<>(), low = new ArrayList<>();
        int[] group = new int[m * m], stack = new int[m * m];
        Arrays.fill(group, -1);
        int next = 0;
        for (int k0 = 0; k0 < m * m; k0++) {
            byte kind = g.kind[k0];
            if (kind != BLOCK && kind != BUMP || group[k0] >= 0) continue;
            int from = 0, to = 0;
            stack[to++] = k0;
            group[k0] = next;
            while (from < to) {
                int k = stack[from++], x = k % m, z = k / m;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int a = x + dx, b = z + dz, q = b * m + a;
                        if ((dx | dz) == 0 || a < 0 || b < 0 || a >= m || b >= m || g.kind[q] != kind || group[q] >= 0) continue;
                        if (kind == BLOCK && !touch(g, k, q, dx, dz)) continue;
                        group[q] = next;
                        stack[to++] = q;
                    }
                }
            }
            next++;
            Thing t = thing(g, stack, to, kind == BUMP);
            if (t != null) (kind == BUMP ? low : out).add(t);
        }
        java.util.Comparator<Thing> near = java.util.Comparator.comparingDouble(t -> Math.hypot(t.x - px, t.z - pz));
        out.sort(near);
        low.sort(near);
        out.addAll(low);
        List<Thing> kept = out.size() > most ? new ArrayList<>(out.subList(0, most)) : out;
        shade(g, kept);
        return kept;
    }

    /**
     * Rocks close under the surface: a block of water over them, and deeper all round. Only water of the same level counts:
     * over the lip of a step the river is shallow too, with the pool below it deep, and that is no rock.
     */
    static void sunken(Grid g) {
        int m = g.m;
        for (int z = 2; z < m - 2; z++) {
            for (int x = 2; x < m - 2; x++) {
                int k = z * m + x;
                if (g.kind[k] != WATER || g.depth[k] > 1) continue;
                double sum = 0;
                int n = 0;
                for (int q = 0; q < 8; q++) {
                    int a = k + (q % 4 == 0 ? 2 : q % 4 == 1 ? -2 : q % 4 == 2 ? 2 * m : -2 * m) + (q < 4 ? 0 : q % 4 < 2 ? m : 1);
                    if (g.kind[a] != WATER || g.level[a] != g.level[k]) continue;
                    sum += g.depth[a];
                    n++;
                }
                if (n >= 5 && sum / n >= g.depth[k] + 0.9) {
                    g.over[k] = g.depth[k];
                    g.kind[k] = BUMP;
                }
            }
        }
    }

    /** Land that the river runs round on all sides and that is not large is a thing in it. */
    private static void islands(Grid g) {
        int m = g.m;
        boolean[] seen = new boolean[m * m];
        int[] stack = new int[m * m];
        for (int k0 = 0; k0 < m * m; k0++) {
            if (g.kind[k0] != LAND || seen[k0]) continue;
            int from = 0, to = 0;
            boolean edge = false;
            stack[to++] = k0;
            seen[k0] = true;
            while (from < to) {
                int k = stack[from++], x = k % m, z = k / m;
                if (x == 0 || z == 0 || x == m - 1 || z == m - 1) {
                    edge = true;
                    continue;
                }
                for (int d = 0; d < 4; d++) {
                    int q = k + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? m : -m);
                    if (g.kind[q] == UNKNOWN) edge = true;
                    if (g.kind[q] != LAND || seen[q]) continue;
                    seen[q] = true;
                    stack[to++] = q;
                }
            }
            if (edge || to > ISLAND) continue;
            for (int i = 0; i < to; i++) g.block(stack[i], 0, 1, 0, 1, 99, 9);
        }
    }

    private static final float GAP = 0.07f;

    private static boolean touch(Grid g, int k, int q, int dx, int dz) {
        boolean x = dx == 0 ? g.x0[k] < g.x1[q] + GAP && g.x0[q] < g.x1[k] + GAP : dx > 0 ? g.x1[k] > 1 - GAP && g.x0[q] < GAP : g.x0[k] < GAP && g.x1[q] > 1 - GAP;
        boolean z = dz == 0 ? g.z0[k] < g.z1[q] + GAP && g.z0[q] < g.z1[k] + GAP : dz > 0 ? g.z1[k] > 1 - GAP && g.z0[q] < GAP : g.z0[k] < GAP && g.z1[q] > 1 - GAP;
        return x && z;
    }

    private static Thing thing(Grid g, int[] at, int count, boolean bump) {
        int m = g.m;
        double u = 0, v = 0, h = 0, cx = 0, cz = 0, draft = 0, over = 0, rise = 0;
        int w = 0;
        for (int i = 0; i < count; i++) {
            int k = at[i], x = k % m, z = k / m;
            cx += x + 0.5;
            cz += z + 0.5;
            draft += g.draft[k];
            over += g.over[k];
            rise += g.rise[k];
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int a = x + dx, b = z + dz, q = b * m + a;
                    if (a < 0 || b < 0 || a >= m || b >= m || g.kind[q] != WATER) continue;
                    u += g.u[q];
                    v += g.v[q];
                    h += g.depth[q];
                    w++;
                }
            }
        }
        if (w == 0) return null;
        double speed = Math.hypot(u, v) / w;
        if (speed < 0.2) return null;
        Thing t = new Thing();
        t.dx = u / w / speed;
        t.dz = v / w / speed;
        cx /= count;
        cz /= count;
        // the extent along and across the current, from the corners of the boxes
        double s0 = 1e9, s1 = -1e9, n0 = 1e9, n1 = -1e9;
        for (int i = 0; i < count; i++) {
            int k = at[i];
            for (int c = 0; c < 4; c++) {
                double x = k % m + (bump ? c & 1 : (c & 1) == 0 ? g.x0[k] : g.x1[k]) - cx, z = k / m + (bump ? c >> 1 : c < 2 ? g.z0[k] : g.z1[k]) - cz;
                double s = x * t.dx + z * t.dz, n = -x * t.dz + z * t.dx;
                s0 = Math.min(s0, s);
                s1 = Math.max(s1, s);
                n0 = Math.min(n0, n);
                n1 = Math.max(n1, n);
            }
        }
        double wide = n1 - n0;
        if (bump && (count > 16 || speed < 1.1)) return null;
        // where it is joined to the bank
        if (!bump) {
            for (int i = 0; i < count; i++) {
                int k = at[i], x = k % m, z = k / m;
                for (int d = 0; d < 4; d++) {
                    int dx = d == 0 ? 1 : d == 1 ? -1 : 0, dz = d == 2 ? 1 : d == 3 ? -1 : 0, a = x + dx, b = z + dz;
                    if (a < 0 || b < 0 || a >= m || b >= m || g.kind[b * m + a] != LAND) continue;
                    if ((dx > 0 ? 1 - g.x1[k] : dx < 0 ? g.x0[k] : dz > 0 ? 1 - g.z1[k] : g.z0[k]) > GAP) continue;
                    double n = -(x + 0.5 + 0.6 * dx - cx) * t.dz + (z + 0.5 + 0.6 * dz - cz) * t.dx;
                    t.banks |= n < 0.5 * (n0 + n1) ? 1 : 2;
                }
            }
        }
        if (wide > LARGE && t.banks == 0) return null;
        // its strips
        double s = Thing.STRIP;
        int strips = Math.max(1, (int) Math.ceil(wide / s - 1e-6));
        t.front = new float[strips];
        t.back = new float[strips];
        Arrays.fill(t.front, Float.NaN);
        for (int i = 0; i < count; i++) {
            int k = at[i];
            double ax = k % m + (bump ? 0 : g.x0[k]) - cx, bx = k % m + (bump ? 1 : g.x1[k]) - cx, az = k / m + (bump ? 0 : g.z0[k]) - cz, bz = k / m + (bump ? 1 : g.z1[k]) - cz;
            for (int j = 0; j < strips; j++) {
                double n = n0 + (j + 0.5) * wide / strips, lo = -1e9, hi = 1e9;
                // the line p = s (dx, dz) + n (-dz, dx) through the box
                double px = -n * t.dz, pz = n * t.dx;
                if (Math.abs(t.dx) > 1e-6) {
                    double a = (ax - px) / t.dx, b = (bx - px) / t.dx;
                    lo = Math.max(lo, Math.min(a, b));
                    hi = Math.min(hi, Math.max(a, b));
                } else if (px < ax || px > bx) continue;
                if (Math.abs(t.dz) > 1e-6) {
                    double a = (az - pz) / t.dz, b = (bz - pz) / t.dz;
                    lo = Math.max(lo, Math.min(a, b));
                    hi = Math.min(hi, Math.max(a, b));
                } else if (pz < az || pz > bz) continue;
                if (lo > hi) continue;
                if (Float.isNaN(t.front[j])) {
                    t.front[j] = (float) lo;
                    t.back[j] = (float) hi;
                } else {
                    t.front[j] = Math.min(t.front[j], (float) lo);
                    t.back[j] = Math.max(t.back[j], (float) hi);
                }
            }
        }
        for (int j = 0; j < strips; j++) {
            if (!Float.isNaN(t.front[j])) continue;
            int q = j;
            while (q < strips - 1 && Float.isNaN(t.front[q])) q++;
            if (Float.isNaN(t.front[q])) q = Math.max(0, j - 1);
            t.front[j] = Float.isNaN(t.front[q]) ? (float) s0 : t.front[q];
            t.back[j] = Float.isNaN(t.front[q]) ? (float) s1 : t.back[q];
        }
        // the water that comes: a block before it, over its width
        double[] f = new double[3];
        double su = 0, sh = 0;
        int got = 0;
        for (int j = 0; j < strips; j++) {
            double n = n0 + (j + 0.5) * wide / strips, sf = t.front[j] - 1.2;
            if (!g.at(g.ox + cx + sf * t.dx - n * t.dz, g.oz + cz + sf * t.dz + n * t.dx, f)) continue;
            su += Math.max(0, f[0] * t.dx + f[1] * t.dz);
            sh += f[2];
            got++;
        }
        t.river = got > 0 ? su / got : speed;
        t.h = Math.max(0.3, got > 0 ? sh / got : h / w);
        if (t.river < 0.2) return null;
        // the middle: of its extent, or the bank it is joined to
        double ms = 0.5 * (s0 + s1), mn = t.banks == 1 ? n0 : t.banks == 2 ? n1 : 0.5 * (n0 + n1);
        t.x = g.ox + cx + ms * t.dx - mn * t.dz;
        t.z = g.oz + cz + ms * t.dz + mn * t.dx;
        t.n0 = n0 - mn;
        for (int j = 0; j < strips; j++) {
            t.front[j] -= (float) ms;
            t.back[j] -= (float) ms;
        }
        t.d = Math.max(0.1, t.banks == 1 || t.banks == 2 ? 2 * wide : wide);
        t.l = Math.max(0.1, s1 - s0);
        t.over = bump ? Math.max(0.05, over / count) : 0;
        t.rise = rise / count;
        t.share = bump ? 1 : Math.min(1, draft / count / t.h);
        t.seed = Math.round(t.x * 4) * 0x8da6b343L ^ Math.round(t.z * 4) * 0xd8163841L * 0x10001L;
        // how the current goes on
        double turn = 0;
        for (double way = 14; way >= 6 && turn == 0; way -= 4) {
            if (!g.at(t.x + t.dx * (0.5 * t.l + way), t.z + t.dz * (0.5 * t.l + way), f)) continue;
            double l = Math.hypot(f[0], f[1]);
            if (l > 0.1) turn = Math.max(-0.05, Math.min(0.05, (t.dx * f[1] - t.dz * f[0]) / l / way));
            break;
        }
        t.bend = turn;
        t.u = t.river;
        return t;
    }

    /** How far to either side (blocks) the river brings along what is missing in the lee of its rocks, and in what steps that is reckoned. */
    private static final int EVEN = 12, EVEN_STEP = 2;

    /**
     * Behind another one the water comes slower: by the slack of the one that shades it most, as {@link com.github.xandergos.terraindiffusionmc.hydro.WakeShelter}
     * has it for a swimmer. But the river brings the same water past every rock: what is missing in the lees runs the faster
     * between them, so that among many rocks the mean stays the river's.
     */
    private static void shade(Grid g, List<Thing> all) {
        if (all.isEmpty()) return;
        double mx = 0, mz = 0;
        for (Thing t : all) {
            mx += t.dx;
            mz += t.dz;
        }
        double fx = mx, fz = mz;
        List<Thing> order = new ArrayList<>(all);
        order.sort(java.util.Comparator.comparingDouble(t -> t.x * fx + t.z * fz));
        List<Thing> above = new ArrayList<>();
        double[] f = new double[3];
        for (int i = 0; i < order.size(); i++) {
            Thing t = order.get(i);
            double hx = t.x - t.dx * (0.5 * t.l + 0.6), hz = t.z - t.dz * (0.5 * t.l + 0.6);
            above.clear();
            for (int j = 0; j < i; j++) {
                Thing o = order.get(j);
                if (o.over > 0) continue;
                double ax = hx - o.x, az = hz - o.z, s = ax * o.dx + az * o.dz, n = -ax * o.dz + az * o.dx;
                if (s >= 0 && s <= 16 * o.d + 4 && Math.abs(n) <= 2 * o.d + 2 + EVEN) above.add(o);
            }
            if (above.isEmpty()) continue;
            double sum = 0;
            int n = 0;
            for (int k = -EVEN; k <= EVEN; k += EVEN_STEP) {
                double x = hx - k * t.dz, z = hz + k * t.dx;
                if (!g.at(x, z, f)) continue;
                sum += left(above, x, z);
                n++;
            }
            double mean = n == 0 ? 1 : Math.max(0.5, sum / n);
            t.u = t.river * Math.max(0.12, Math.min(1.15, left(above, hx, hz) / mean));
        }
    }

    /** What the things up the river leave of the current at a place, 0..1. */
    private static double left(List<Thing> above, double x, double z) {
        double left = 1;
        for (Thing o : above) {
            double ax = x - o.x, az = z - o.z, s = ax * o.dx + az * o.dz, n = -ax * o.dz + az * o.dx - 0.5 * o.bend * s * s;
            if (s < 0 || s > 16 * o.d + 4 || Math.abs(n) > 2 * o.d + 2) continue;
            left = Math.min(left, 1 - o.share * WakeFlow.deficit(s - 0.5 * o.l, n, o.d, o.h));
        }
        return Math.max(0, left);
    }
}
