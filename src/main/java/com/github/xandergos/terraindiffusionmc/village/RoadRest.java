package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;

/**
 * A place to rest at the end of a road: a spring, in dry countries a well with a sweep, a trough beside it for the beasts,
 * and a bench under a tree, on trodden ground round the last blocks of the road. It stands where the road to a monastery
 * ends and the ground has no room for a house ({@link Monasteries.Site#rest}).
 */
final class RoadRest {
    /** Blocks from the end of the road within which its things find their places. */
    private static final int NEAR = 4, FAR = 40;

    private final Terrain t;
    private final Layout l;
    private final boolean[] road;
    private final int cx, cz;

    private RoadRest(Terrain t, boolean[] road, int x, int z) {
        this.t = t;
        this.road = road;
        l = new Layout(t);
        int best = -1;
        double least = Double.MAX_VALUE;
        for (int i = 0; i < road.length; i++) {
            double d = Math.hypot(t.x0 + i % t.w - x, t.z0 + i / t.w - z);
            if (!road[i] || d >= least) continue;
            least = d;
            best = i;
        }
        cx = best < 0 ? x : t.x0 + best % t.w;
        cz = best < 0 ? z : t.z0 + best / t.w;
    }

    /** Lays one out where the road ends that was to lead to (x, z), on ground the road leaves free. */
    static Layout lay(Terrain t, boolean[] road, int x, int z, Palette pal, long seed) {
        RoadRest r = new RoadRest(t, road, x, z);
        r.lay(pal, seed);
        return r.l;
    }

    /** A place on a ring round the end, and the way one looks from there to the road. */
    private record Spot(int x, int z, int y, Direction to) {
    }

    private void lay(Palette pal, long seed) {
        boolean dry = pal.arid();
        // the water first: it needs the most room; then what stands beside it or anywhere else on the ring
        Spot w = find(seed, dry ? 1 : 0, 1, dry ? 5 : 2);
        if (w != null) {
            if (dry) Decor.sweep(l, w.x, w.z, w.y, w.to, pal);
            else Decor.spring(l, w.x, w.z, w.y, w.to, pal);
        }
        Spot q = w == null ? null : beside(w, dry ? 1 : 0);
        if (q == null) q = find(seed, 0, 1, 0);
        if (q == null) q = any();
        if (q != null) Things.trough(l, q.x, q.z, q.y, SettlementPlanner.positive(q.to.getClockWise()), room(q.x, q.z, SettlementPlanner.positive(q.to.getClockWise()), 1, q.y) ? 2 : 1, pal);
        Spot b = find(seed >> 8, 0, 1, 4);
        if (b == null) b = find(seed >> 8, 0, 1, 0);
        if (b != null) {
            Direction along = SettlementPlanner.positive(b.to.getClockWise());
            Things.bench(l, b.x, b.z, b.y, along, b.to, room(b.x, b.z, along, 1, b.y) ? 2 : 1, pal, (seed & 3) == 0);
            shade: for (int far = 3; far < 6; far++)
                for (int o : new int[]{0, 1, -1, 2, -2, 3, -3}) {   // (off the trough and the water, which its roots would take)
                    int tx = b.x - far * b.to.getStepX() + o * along.getStepX(), tz = b.z - far * b.to.getStepZ() + o * along.getStepZ();
                    if (!free(tx, tz, b.y, 2) || !l.alone(tx, tz)) continue;
                    Things.tree(l, tx, tz, t.ground(tx, tz), Things.treeOf(pal, true, SettlementIndex.unit(SettlementIndex.mix(seed, 1, 1))), Things.ageOf(0.6, seed), Things.Use.WAYSIDE, seed);
                    break shade;
                }
        }
        // trodden round the end of the road and before each of them
        for (int z = cz - 14; z <= cz + 14; z++)
            for (int x = cx - 14; x <= cx + 14; x++) {
                double d = Math.hypot(x - cx, z - cz) - 2;
                for (Spot s : new Spot[]{w, q, b}) if (s != null) d = Math.min(d, line(x, z, s));
                if (!t.in(x, z) || road[t.i(x, z)] || l.taken(x, z) || !l.free(x, z) || SettlementIndex.unit(SettlementIndex.mix(seed, x, z)) < d / 3 - 0.1) continue;
                l.claim(x, z, Layout.VERGE, 2 * t.ground(x, z), 3);
                l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
            }
    }

    /** Blocks from a column to the line between the end of the road and a thing beside it. */
    private double line(int x, int z, Spot s) {
        double dx = s.x - cx, dz = s.z - cz, n = Math.max(1, dx * dx + dz * dz), u = Math.max(0, Math.min(1, ((x - cx) * dx + (z - cz) * dz) / n));
        return Math.hypot(x - cx - u * dx, z - cz - u * dz);
    }

    /** The nearest place that has {@code side} free blocks to either side, {@code front} before and {@code back} behind, all level with it. */
    private Spot find(long seed, int front, int side, int back) {
        for (int d = NEAR; d <= FAR; d++) {
            int n = 8 * d, at = (int) Math.floorMod(seed, (long) n);
            for (int k = 0; k < n; k++) {
                int a = (at + k) % n, e = a / (2 * d), v = a % (2 * d) - d;
                int x = cx + (e == 0 ? v : e == 1 ? d : e == 2 ? -v : -d), z = cz + (e == 0 ? -d : e == 1 ? v : e == 2 ? d : -v);
                if (!free(x, z, Integer.MIN_VALUE, 0)) continue;
                int y = t.ground(x, z);
                Direction to = Things.dir(Math.atan2(cz - z, cx - x)), r = to.getClockWise();
                boolean ok = true;
                for (int o = -back; o <= front && ok; o++)
                    for (int c = -side; c <= side && ok; c++) ok = free(x + to.getStepX() * o + r.getStepX() * c, z + to.getStepZ() * o + r.getStepZ() * c, y, 0);
                if (ok) return new Spot(x, z, y, to);
            }
        }
        return null;
    }

    /** Beside the water, in line with its front. */
    private Spot beside(Spot w, int front) {
        Direction r = w.to.getClockWise();
        for (int side = 1; side >= -1; side -= 2) {
            // (two blocks along the front, counted from the one nearer to where the axis begins)
            int far = side * 3 + (SettlementPlanner.positive(r) == r ? side > 0 ? 0 : -1 : side > 0 ? 1 : 0);
            int x = w.x + r.getStepX() * far + w.to.getStepX() * front, z = w.z + r.getStepZ() * far + w.to.getStepZ() * front;
            Direction al = SettlementPlanner.positive(r);
            if (free(x, z, w.y, 0) && free(x + al.getStepX(), z + al.getStepZ(), w.y, 0)) return new Spot(x, z, t.ground(x, z), w.to);
        }
        return null;
    }

    /** Any dry column beside the road, however steep the land is. */
    private Spot any() {
        for (int d = 1; d <= FAR; d++)
            for (int a = -d; a <= d; a++)
                for (int b = -d; b <= d; b += Math.abs(a) == d ? 1 : 2 * d)
                    if (free(cx + a, cz + b, Integer.MIN_VALUE, 0)) return new Spot(cx + a, cz + b, t.ground(cx + a, cz + b), Things.dir(Math.atan2(-b, -a)));
        return null;
    }

    private boolean room(int x, int z, Direction along, int steps, int y) {
        return free(x + along.getStepX() * steps, z + along.getStepZ() * steps, y, 0) && t.ground(x + along.getStepX() * steps, z + along.getStepZ() * steps) == y;
    }

    /** Whether nothing is on a column yet and it lies about level with {@code y}. */
    private boolean free(int x, int z, int y, int rough) {
        return t.in(x - 1, z - 1) && t.in(x + 1, z + 1) && !road[t.i(x, z)] && l.free(x, z) && !l.taken(x, z) && (y == Integer.MIN_VALUE || Math.abs(t.ground(x, z) - y) <= 1 + rough);
    }
}
