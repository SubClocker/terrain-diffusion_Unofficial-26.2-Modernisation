package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Light on the streets as the game reckons it: it spreads from every lantern, one less with each block, round corners but
 * not through walls. {@link PlanFurniture#lamps} has set its lamps by then; where a walked column between the houses would
 * still be dark, one more is hung on a wall, on a fence, beyond the edge of the way or, where there is room, on it: the one
 * that lights most of what is dark. Only the back lanes of poor places stay without.
 */
final class StreetLight {
    private static final int FULL = 15, HIGH = 6;
    /** How far the light of one lamp reaches, and the side of the box it fills. */
    private static final int R = FULL - 1, D = 2 * R + 1;
    /** No post stands nearer than this to another lamp, in blocks. */
    private static final int APART = 6;

    private final PlanFurniture f;
    private final StreetLife s;
    private final Layout l;
    private final Terrain t;
    /** The light on every column, at the feet or at the head, whichever has more. */
    private final byte[] light;
    /** Of the seven blocks above every column: 0 not looked at yet, 1 light passes, 2 it does not. */
    private final byte[] shut;
    /** Columns where the drawing has blocks below or above those seven that may let light through. */
    private final boolean[] odd;
    /** The height of the feet on every column: nothing changes it any more. */
    private final int[] foot;
    /** The columns that a lamp at a place would reach, by place: neighbours in the dark ask for the same ones. */
    private final java.util.Map<Long, long[]> known = new java.util.HashMap<>();
    /** Columns with a lamp nearer than {@link #APART}. */
    private final boolean[] beside;
    /** The owners of the ways that loaded wagons pass: no post stands on these. */
    private final java.util.Set<Long> carts = new java.util.HashSet<>();
    /** The light of the lamp looked at, in a box round it, and the {@link #lit} places of the box it has reached. */
    private final byte[] box = new byte[D * D * D];
    private final int[] queue = new int[D * D * D];
    private int bx, by, bz, lit;

    StreetLight(PlanFurniture f, StreetLife s) {
        this.f = f;
        this.s = s;
        this.l = f.l;
        this.t = f.t;
        light = new byte[t.w * t.h];
        shut = new byte[t.w * t.h * (HIGH + 1)];
        odd = new boolean[t.w * t.h];
        beside = new boolean[t.w * t.h];
        foot = new int[t.w * t.h];
        for (int i = 0; i < foot.length; i++) foot[i] = l.y(t.x0 + i % t.w, t.z0 + i / t.w);
        for (Way w : f.ways) if (w.carts()) carts.add((long) w.owner);
    }

    /** A place for a lamp: where its light comes from, and what hangs it there. */
    private record Spot(int x, int y, int z, double cost, java.util.function.BooleanSupplier hang) {
    }

    /** The first of the columns that stay dark. */
    final StringBuilder where = new StringBuilder();

    /** Hangs what is missing and returns how many columns stay dark. */
    int run() {
        if (f.wealth <= 0.35) f.p.notes.add("back lanes without lamps");
        // what the drawing sets goes before what the houses have
        Arrays.fill(shut, (byte) 1);
        s.houses(this::look);
        l.o.each(this::look);
        for (int[] o : s.lamps()) add(o[0], o[1], o[2]);
        boolean[] near = near();
        List<int[]> dark = new ArrayList<>();
        for (int i = 0; i < near.length; i++) {
            if (!near[i] || !Layout.walk(l.kind[i]) || l.kind[i] == Layout.JETTY || quiet(i)) continue;
            int x = t.x0 + i % t.w, z = t.z0 + i / t.w;
            if (light[i] == 0) dark.add(new int[]{x, z});
        }
        int left = 0;
        for (int[] c : dark) {
            if (light[t.i(c[0], c[1])] > 0) continue;
            Spot best = best(c, dark, 6);
            if (best == null) best = best(c, dark, 11);
            if (best == null || !best.hang.getAsBoolean()) {
                if (left < 6) where.append(' ').append(c[0]).append(' ').append(l.y(c[0], c[1])).append(' ').append(c[1]);
                left++;
                continue;
            }
            forget(best.x, best.z);
            add(best.x, best.y, best.z);
        }
        return left;
    }

    /** The place within reach of a dark column whose lamp would light that one and most of the others; null without one. */
    private Spot best(int[] c, List<int[]> dark, int reach) {
        Spot best = null;
        List<int[]> open = new ArrayList<>();
        for (int[] d : dark) if (Math.abs(d[0] - c[0]) < reach + FULL && Math.abs(d[1] - c[1]) < reach + FULL && light[t.i(d[0], d[1])] == 0) open.add(d);
        // the most a place could light is all that lies near enough; the most promising come first, and of two as good the nearer one is taken
        List<Spot> from = spots(c[0], c[1], reach);
        int[] most = new int[from.size()];
        Integer[] order = new Integer[most.length];
        for (int n = 0; n < most.length; n++) {
            Spot p = from.get(n);
            order[n] = n;
            for (int[] d : open) {
                int up = l.y(d[0], d[1]) - p.y;
                if (Math.abs(d[0] - p.x) + Math.abs(d[1] - p.z) + (up > 0 ? up : Math.max(0, -1 - up)) < FULL) most[n]++;
            }
        }
        Arrays.sort(order, (a, b) -> Double.compare(most[b] * from.get(b).cost, most[a] * from.get(a).cost));
        double v = 0;
        int at = -1;
        for (int n : order) {
            Spot p = from.get(n);
            if (most[n] * p.cost < v || most[n] == 0) break;
            long[] on = reached(p.x, p.y, p.z);
            if (!on(on, p, c)) continue;
            int m = 0;
            for (int[] d : open) if (on(on, p, d)) m++;
            if (m * p.cost < v || m * p.cost == v && n > at) continue;
            v = m * p.cost;
            at = n;
            best = p;
        }
        return best;
    }

    /** Columns within twelve blocks of a house, all quays and squares, and the main streets of the core also where no house stands at them. */
    private boolean[] near() {
        boolean[] near = new boolean[t.w * t.h];
        for (Plot q : f.plots) {
            if (q.gone) continue;
            for (int z = Math.max(t.z0, q.minZ - 12); z < Math.min(t.z0 + t.h, q.minZ + q.sizeZ() + 12); z++)
                for (int x = Math.max(t.x0, q.minX - 12); x < Math.min(t.x0 + t.w, q.minX + q.sizeX() + 12); x++) near[t.i(x, z)] = true;
        }
        java.util.Set<Long> main = new java.util.HashSet<>();
        for (Way w : f.ways) if (w.rank <= 1) main.add((long) w.owner);
        for (int i = 0; i < near.length; i++) {
            byte k = l.kind[i];
            near[i] |= k == Layout.QUAY || k == Layout.SQUARE || (k == Layout.STREET || k == Layout.KERB) && main.contains((long) l.owner[i])
                    && Math.hypot(t.x0 + i % t.w - f.p.centreX, t.z0 + i / t.w - f.p.centreZ) <= f.p.coreRadius;
        }
        return near;
    }

    /** Whether a column lies on the back lane of a poor place. */
    private boolean quiet(int i) {
        if (f.wealth > 0.35) return false;
        for (Way w : f.ways) if (w.owner == l.owner[i]) return w.rank > 1;
        return false;
    }

    /** The columns round a place, in rows of {@link #D}, on which a lamp there would shine at the feet or at the head. */
    private long[] reached(int x0, int y0, int z0) {
        return known.computeIfAbsent(net.minecraft.core.BlockPos.asLong(x0, y0, z0), k -> {
            spread(x0, y0, z0);
            long[] on = new long[D * D + 63 >> 6];
            for (int n = 0; n < lit; n++) {
                int at = queue[n], a = at % (D * D), x = bx + a % D, z = bz + a / D;
                if (!t.in(x, z)) continue;
                int up = by + at / (D * D) - foot[t.i(x, z)];
                if (up == 0 || up == 1) on[a >> 6] |= 1L << a;
            }
            return on;
        });
    }

    private static boolean on(long[] on, Spot p, int[] c) {
        int a = c[0] - p.x + R, b = c[1] - p.z + R;
        return a >= 0 && b >= 0 && a < D && b < D && (on[b * D + a >> 6] >>> b * D + a & 1) != 0;
    }

    /** Lets a lamp that hangs shine on the streets. */
    private void add(int x0, int y0, int z0) {
        spread(x0, y0, z0);
        for (int z = z0 - APART; z <= z0 + APART; z++) for (int x = x0 - APART; x <= x0 + APART; x++) if (t.in(x, z) && Math.hypot(x - x0, z - z0) < APART) beside[t.i(x, z)] = true;
        for (int n = 0; n < lit; n++) {
            int at = queue[n], x = bx + at % D, z = bz + at / D % D, y = by + at / (D * D);
            if (!t.in(x, z)) continue;
            int i = t.i(x, z), up = y - foot[i];
            if ((up == 0 || up == 1) && light[i] < box[at]) light[i] = box[at];
        }
    }

    /** Fills the box with the light of one lamp. */
    private void spread(int x0, int y0, int z0) {
        for (int n = 0; n < lit; n++) box[queue[n]] = 0;
        bx = x0 - R;
        by = y0 - R;
        bz = z0 - R;
        queue[0] = (R * D + R) * D + R;
        box[queue[0]] = (byte) FULL;
        lit = 1;
        for (int n = 0; n < lit; n++) {
            int c = queue[n], k = box[c] - 1;
            if (k < 1) break;   // the farthest come last
            int x = bx + c % D, z = bz + c / D % D, y = by + c / (D * D);
            reach(c + 1, x + 1, y, z, k);
            reach(c - 1, x - 1, y, z, k);
            reach(c + D, x, y, z + 1, k);
            reach(c - D, x, y, z - 1, k);
            reach(c + D * D, x, y + 1, z, k);
            reach(c - D * D, x, y - 1, z, k);
        }
    }

    private void reach(int to, int x, int y, int z, int k) {
        if (box[to] >= k || !t.in(x, z) || shut(x, y, z)) return;
        box[to] = (byte) k;
        queue[lit++] = to;
    }

    private void look(int x, int y, int z, BlockState b) {
        if (!t.in(x, z)) return;
        int up = y - foot[t.i(x, z)];
        if (up < 0 || up > HIGH) odd[t.i(x, z)] |= b.getLightDampening() < FULL;
        else shut[t.i(x, z) * (HIGH + 1) + up] = (byte) (b.getLightDampening() >= FULL ? 2 : 1);
    }

    private boolean shut(int x, int y, int z) {
        int i = t.i(x, z), up = y - foot[i];
        if (up < 0 || up > HIGH) return !odd[i] || blocks(x, y, z);
        int at = i * (HIGH + 1) + up;
        if (shut[at] == 0) shut[at] = (byte) (blocks(x, y, z) ? 2 : 1);
        return shut[at] == 2;
    }

    /** A lamp has been set: the blocks round it are looked at anew. */
    private void forget(int x0, int z0) {
        known.keySet().removeIf(k -> Math.abs(net.minecraft.core.BlockPos.getX(k) - x0) <= R + 4 && Math.abs(net.minecraft.core.BlockPos.getZ(k) - z0) <= R + 4);
        for (int z = Math.max(t.z0, z0 - 4); z < Math.min(t.z0 + t.h, z0 + 5); z++) {
            int a = Math.max(t.x0, x0 - 4), b = Math.min(t.x0 + t.w, x0 + 5);
            if (a >= b) continue;
            Arrays.fill(shut, t.i(a, z) * (HIGH + 1), (t.i(b - 1, z) + 1) * (HIGH + 1), (byte) 0);
            Arrays.fill(odd, t.i(a, z), t.i(b - 1, z) + 1, true);
        }
    }

    private boolean blocks(int x, int y, int z) {
        BlockState b = l.o.get(x, y, z);
        if (b != null) return b.getLightDampening() >= FULL;
        int g = foot[t.i(x, z)];
        if (y < g || y > g + HIGH) return true;
        b = s.house(x, y, z);
        return b != null && b.getLightDampening() >= FULL;
    }

    /** Where a lamp could be that lights a column. */
    private List<Spot> spots(int cx, int cz, int reach) {
        List<Spot> out = new ArrayList<>();
        for (int[] h : s.hooks(cx + 0.5, cz + 0.5, reach)) out.add(new Spot(h[0], h[1] - 1, h[2], 1, () -> s.hang(h)));
        for (int z = cz - reach; z <= cz + reach; z++)
            for (int x = cx - reach; x <= cx + reach; x++) {
                double d = Math.hypot(x - cx, z - cz);
                if (d > reach || !t.in(x, z)) continue;
                int px = x, pz = z, y = l.y(x, z);
                if (s.bracket(x, y, z)) out.add(new Spot(x, y + 2, z, 0.95, () -> s.hang(new int[]{px, y + 3, pz})));
                Direction to = Things.dir(Math.atan2(cz - z, cx - x));
                boolean edge = false;
                for (Direction e : Direction.Plane.HORIZONTAL) if (l.walkable(x + e.getStepX(), z + e.getStepZ())) {
                    edge = true;
                    if (!l.walkable(x + to.getStepX(), z + to.getStepZ())) to = e;
                }
                byte k = l.at(x, z);
                if (beside[t.i(x, z)]) {
                    // (two posts side by side light little more than one)
                } else if (k == Layout.WALL) {
                    int at = edge ? f.fenceTop(x, z) : Integer.MIN_VALUE;
                    if (at != Integer.MIN_VALUE) out.add(new Spot(x, at, z, 0.9, () -> f.onFence(px, pz)));
                } else if (edge && l.free(x, z) && !l.taken(x, z) && !l.trunk(x, z) && Math.abs(t.ground(x, z) - l.y(x + to.getStepX(), z + to.getStepZ())) <= 1) {
                    out.add(new Spot(x, y + 3, z, 0.8, () -> post(px, pz, 1)));
                } else if ((k == Layout.STREET && !carts.contains((long) l.owner[t.i(x, z)]) || k == Layout.SQUARE || k == Layout.QUAY) && !l.walkable(x - to.getStepX(), z - to.getStepZ()) && f.room(x, z, 3) && !l.trunk(x, z) && !f.lane(x, z)) {
                    out.add(new Spot(x, y + 3, z, 0.6, () -> post(px, pz, 1)));
                }
            }
        // the nearest are enough to choose from
        out.sort((a, b) -> Double.compare(Math.hypot(a.x - cx, a.z - cz) - 4 * a.cost, Math.hypot(b.x - cx, b.z - cz) - 4 * b.cost));
        return out.size() > 3 * reach ? out.subList(0, 3 * reach) : out;
    }

    private boolean post(int x, int z, int style) {
        int y = l.y(x, z);
        Things.lamp(l, x, z, y, Direction.NORTH, f.pal, style);
        s.lit(x, y + 3, z);
        return true;
    }
}
