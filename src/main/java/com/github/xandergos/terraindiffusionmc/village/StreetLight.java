package com.github.xandergos.terraindiffusionmc.village;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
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

    private final PlanFurniture f;
    private final StreetLife s;
    private final Layout l;
    private final Terrain t;
    private final Long2ByteOpenHashMap light = new Long2ByteOpenHashMap();

    StreetLight(PlanFurniture f, StreetLife s) {
        this.f = f;
        this.s = s;
        this.l = f.l;
        this.t = f.t;
    }

    /** A place for a lamp: where its light comes from, and what hangs it there. */
    private record Spot(int x, int y, int z, double cost, java.util.function.BooleanSupplier hang) {
    }

    /** The first of the columns that stay dark. */
    final StringBuilder where = new StringBuilder();

    /** Hangs what is missing and returns how many columns stay dark. */
    int run() {
        if (f.wealth <= 0.35) f.p.notes.add("back lanes without lamps");
        for (int[] o : s.lamps()) spread(light, o[0], o[1], o[2]);
        boolean[] near = near();
        List<int[]> dark = new ArrayList<>();
        for (int i = 0; i < near.length; i++) {
            if (!near[i] || !Layout.walk(l.kind[i]) || l.kind[i] == Layout.JETTY || quiet(i)) continue;
            int x = t.x0 + i % t.w, z = t.z0 + i / t.w;
            if (light(light, x, z) == 0) dark.add(new int[]{x, z});
        }
        int left = 0;
        for (int[] c : dark) {
            if (light(light, c[0], c[1]) > 0) continue;
            Spot best = best(c, dark, 6);
            if (best == null) best = best(c, dark, 11);
            if (best == null || !best.hang.getAsBoolean()) {
                if (left < 6) where.append(' ').append(c[0]).append(' ').append(l.y(c[0], c[1])).append(' ').append(c[1]);
                left++;
                continue;
            }
            spread(light, best.x, best.y, best.z);
        }
        return left;
    }

    /** The place within reach of a dark column whose lamp would light that one and most of the others; null without one. */
    private Spot best(int[] c, List<int[]> dark, int reach) {
        Spot best = null;
        double most = 0;
        for (Spot p : spots(c[0], c[1], reach)) {
            Long2ByteOpenHashMap more = new Long2ByteOpenHashMap();
            spread(more, p.x, p.y, p.z);
            if (light(more, c[0], c[1]) == 0) continue;
            int lit = 0;
            for (int[] d : dark) if (Math.abs(d[0] - p.x) < FULL && Math.abs(d[1] - p.z) < FULL && light(light, d[0], d[1]) == 0 && light(more, d[0], d[1]) > 0) lit++;
            double v = lit * p.cost;
            if (v <= most) continue;
            most = v;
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

    private int light(Long2ByteOpenHashMap in, int x, int z) {
        int y = l.y(x, z);
        return Math.max(in.get(BlockPos.asLong(x, y, z)), in.get(BlockPos.asLong(x, y + 1, z)));
    }

    /** Lets the light of a lamp into a map. */
    private void spread(Long2ByteOpenHashMap in, int x0, int y0, int z0) {
        long at = BlockPos.asLong(x0, y0, z0);
        if (in.get(at) >= FULL) return;
        in.put(at, (byte) FULL);
        ArrayDeque<Long> q = new ArrayDeque<>();
        q.add(at);
        while (!q.isEmpty()) {
            long c = q.poll();
            int k = in.get(c) - 1;
            if (k < 1) continue;
            for (Direction d : Direction.values()) {
                int x = BlockPos.getX(c) + d.getStepX(), y = BlockPos.getY(c) + d.getStepY(), z = BlockPos.getZ(c) + d.getStepZ();
                long n = BlockPos.asLong(x, y, z);
                if (in.get(n) >= k || !t.in(x, z) || shut(x, y, z)) continue;
                in.put(n, (byte) k);
                q.add(n);
            }
        }
    }

    private boolean shut(int x, int y, int z) {
        BlockState b = l.o.get(x, y, z);
        if (b != null) return b.getLightDampening() >= FULL;
        int g = l.y(x, z);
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
                if (k == Layout.YARD || k == Layout.GARDEN) {
                    if (edge && l.taken(x, z)) out.add(new Spot(x, y + 2, z, 0.9, () -> f.onFence(px, pz)));
                } else if (edge && l.free(x, z) && !l.taken(x, z) && !l.trunk(x, z) && Math.abs(t.ground(x, z) - l.y(x + to.getStepX(), z + to.getStepZ())) <= 1) {
                    out.add(new Spot(x, y + 3, z, 0.8, () -> post(px, pz, 1)));
                } else if ((k == Layout.STREET || k == Layout.SQUARE || k == Layout.QUAY) && !l.walkable(x - to.getStepX(), z - to.getStepZ()) && f.room(x, z, 3) && !l.trunk(x, z)) {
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
