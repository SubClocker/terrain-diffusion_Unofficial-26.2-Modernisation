package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.building.Castle;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.world.FeatureVersions;
import com.github.xandergos.terraindiffusionmc.world.WorldCastles;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleSettingsState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Castles on all kinds of made-up ground, in all sizes, regions and hands: whether they find room, whether every room, tower
 * and piece of wall walk can be reached on foot from the way outside, whether nothing hangs in the air or drops, whether
 * it is light enough inside held ones, whether every chunk order gives the same, how deep walls stand and how steep the way is.
 *
 * <p>{@code CastleCheck part of} runs a share of all cases; {@code -v} tells every case. {@code CastleCheck stages} lets castles
 * grow from the watch tower to the largest and looks at every stage; {@code CastleCheck broken} breaks a castle in six ways and
 * expects the check to notice each.
 */
public final class CastleCheck {
    static final Tradition[] REGIONS = Tradition.values();

    public static Palette palette(Tradition t, int seed) {
        Province[] rocks = Province.values();
        Province r = rocks[Math.floorMod(seed * 5 + t.ordinal(), rocks.length)];
        return switch (t) {
            case WET_HILLS -> new Palette("spruce", "cobblestone", false, false, true, r, t);
            case COAST -> new Palette("oak", "stone_bricks", false, false, false, r, t);
            case INLAND -> new Palette("oak", "cobblestone", false, false, false, r, t);
            case HIGHLAND, BOREAL, NORTH_COAST -> new Palette("spruce", "cobblestone", false, true, true, r, t);
            case STEPPE -> new Palette("oak", "cobblestone", true, false, false, r, t);
            case DESERT -> new Palette("acacia", "sandstone", true, false, false, r, t);
            case SAVANNA -> new Palette("acacia", "mud_bricks", true, false, false, r, t);
            case TROPICS -> new Palette("jungle", "cobblestone", false, false, true, r, t);
        };
    }

    private static final Map<BlockState, double[]> SHAPES = new IdentityHashMap<>();

    /** Height one stands at in a block, whether one can be in it, whether it is a full block, whether one can stand on it. */
    private static double[] facts(BlockState b) {
        return SHAPES.computeIfAbsent(b, k -> {
            VoxelShape v = k.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            double top = v.isEmpty() ? 0 : v.max(Direction.Axis.Y);
            boolean open = v.isEmpty() || k.getBlock() instanceof DoorBlock || k.getBlock() instanceof FenceGateBlock || k.is(Blocks.LADDER) || k.is(net.minecraft.tags.BlockTags.TRAPDOORS) && k.getValue(BlockStateProperties.OPEN);
            boolean fluid = !k.getFluidState().isEmpty();
            return new double[]{top, open && !fluid ? 1 : 0, Block.isShapeFullBlock(v) ? 1 : 0, !open && top <= 1 && !fluid ? 1 : 0};
        });
    }

    static final class Case {
        final CastleGrounds.Land l;
        final CastlePlan p;
        final Castles.Site s;
        final int x0, y0, z0, nx, ny, nz;
        final BlockState[] b;
        final double[][] f;
        double[] feet;
        boolean[] seen;
        final List<String> bad = new ArrayList<>();
        int darkTops;
        String begin = "";

        Case(CastleGrounds.Land l, Castles.Site s, CastlePlan p) {
            this.l = l;
            this.p = p;
            this.s = s;
            int r = s.radius() + 56, ax = Integer.MAX_VALUE, az = ax, bx = Integer.MIN_VALUE, bz = bx, lo = 999, hi = 0;
            for (int z = l.cz - r; z < l.cz + r; z++) for (int x = l.cx - r; x < l.cx + r; x++) if (p.walled(x, z)) { ax = Math.min(ax, x); az = Math.min(az, z); bx = Math.max(bx, x); bz = Math.max(bz, z); lo = Math.min(lo, l.g(x, z)); }
            final int M = 24;   // wall, ditch and the first piece of the way
            x0 = ax - M; z0 = az - M;
            nx = bx + M + 1 - x0; nz = bz + M + 1 - z0;
            for (long k : l.m.keySet()) {
                int x = BlockPos.getX(k), y = BlockPos.getY(k), z = BlockPos.getZ(k);
                if (x < x0 || z < z0 || x >= x0 + nx || z >= z0 + nz) continue;
                hi = Math.max(hi, y);
                lo = Math.min(lo, y);
            }
            y0 = lo - 3;
            ny = hi + 5 - y0;
            b = new BlockState[nx * ny * nz];
            f = new double[b.length][];
            for (int i = 0; i < b.length; i++) { b[i] = l.get(x(i), y(i), z(i)); f[i] = facts(b[i]); }
        }

        int x(int i) { return x0 + i % nx; }

        int z(int i) { return z0 + i / nx % nz; }

        int y(int i) { return y0 + i / (nx * nz); }

        int at(int x, int y, int z) { return x < x0 || y < y0 || z < z0 || x >= x0 + nx || y >= y0 + ny || z >= z0 + nz ? -1 : ((y - y0) * nz + z - z0) * nx + x - x0; }

        String where(int i) { return x(i) - l.cx + " " + y(i) + " " + (z(i) - l.cz); }

        void walk() {
            int up = nx * nz, n = 0;
            feet = new double[b.length];
            seen = new boolean[b.length];
            for (int i = 0; i < b.length; i++) feet[i] = i < up || i + up >= b.length || f[i][1] == 0 && !(f[i][0] <= 0.5 && f[i][3] > 0) || f[i + up][1] == 0 ? Double.NaN
                    : f[i][1] == 0 ? y(i) + f[i][0] : b[i].is(Blocks.LADDER) || b[i - up].is(Blocks.LADDER) ? y(i) : f[i - up][3] == 0 ? Double.NaN : y(i) - 1 + f[i - up][0];
            int[] q = new int[b.length];
            CastlePlan.Gate g = p.gate();
            int[] e = p.foot != null ? p.foot : new int[]{g.x(), g.y(), g.z()};
            for (int r = 0; r < 4 && n == 0; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) for (int dy = -2; dy <= 2; dy++) {
                int i = at(e[0] + dx, e[1] + dy, e[2] + dz);
                if (i >= 0 && n == 0 && !Double.isNaN(feet[i])) { seen[i] = true; q[n++] = i; }
            }
            if (n == 0) { bad.add("no way to begin at"); return; }
            begin = where(q[0]);
            for (int h = 0; h < n; h++) {
                int i = q[h], x = x(i), y = y(i), z = z(i);
                if (b[i].is(Blocks.LADDER) && !seen[i + up] && !Double.isNaN(feet[i + up])) { seen[i + up] = true; q[n++] = i + up; }
                if (i >= up && b[i - up].is(Blocks.LADDER) && !seen[i - up] && !Double.isNaN(feet[i - up])) { seen[i - up] = true; q[n++] = i - up; }
                for (Direction d : Direction.Plane.HORIZONTAL) for (int yy = y - 3; yy <= y + 1; yy++) {
                    int j = at(x + d.getStepX(), yy, z + d.getStepZ());
                    if (j < 0 || seen[j] || Double.isNaN(feet[j]) || feet[j] - feet[i] > 1.01) continue;
                    if (yy > y && i + 2 * up < b.length && f[i + 2 * up][1] == 0) continue;
                    boolean clear = true;
                    for (int k = yy + 2; k <= y + 1; k++) { int c = at(x + d.getStepX(), k, z + d.getStepZ()); clear &= c < 0 || f[c][1] > 0; }
                    if (clear) { seen[j] = true; q[n++] = j; }
                }
            }
            Map<String, Boolean> got = new TreeMap<>();
            Map<String, Castle.Spot> of = new HashMap<>();
            for (Castle.Spot s : p.report.spots()) {
                int i = at(s.x(), s.y(), s.z());
                boolean ok = i >= 0 && (seen[i] || i >= up && seen[i - up]);
                got.merge(s.name(), ok, Boolean::logicalOr);
                of.putIfAbsent(s.name(), s);
            }
            if (!got.containsValue(true)) { got.clear(); bad.add("nothing can be reached from " + begin); }
            int walks = 0;
            String first = "";
            for (var g1 : got.entrySet()) if (!g1.getValue()) {
                Castle.Spot s = of.get(g1.getKey());
                String at = " (" + (s.x() - l.cx) + " " + s.y() + " " + (s.z() - l.cz) + ")";
                if (g1.getKey().startsWith("wall walk")) { if (walks++ == 0) first = g1.getKey() + at; } else bad.add("out of reach: " + g1.getKey() + at);
            }
            if (walks > 0) bad.add("out of reach: " + walks + " pieces of wall walk, " + first);
        }

        /** Who lives and stands there: never more than the fixed number for the size of the castle. */
        void beings(Castles.Holder who) { count = CastleCheck.beings(l, p, who, bad); }

        int[] count = new int[3];

        /** A town's castle has a road for wagons, but for the watch tower; bands and ruins may have a footpath with steps. */
        void way(Castles.Holder who) {
            if (p.gate().end() == null) bad.add("no way to the road");
            else if (p.wagons && p.steepest > CastlePlan.WAGON + 0.02) bad.add("wagon road too steep");
            else if (!p.wagons && who == Castles.Holder.TOWN && p.stage > 0) bad.add("only a footpath to a town's castle");
        }

        private static final java.util.Set<Block> EARTH = java.util.Set.of(Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.COARSE_DIRT, Blocks.ROOTED_DIRT, Blocks.PODZOL, Blocks.MUD, Blocks.DIRT_PATH, Blocks.GRAVEL, Blocks.SAND, Blocks.RED_SAND);

        /** The top of the ground or of what stands on it as one full block. */
        private int top(int x, int z) {
            int y = l.g(x, z) + 14;
            while (y > 0 && !Block.isShapeFullBlock(l.get(x, y - 1, z).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) && !l.get(x, y - 1, z).is(Blocks.DIRT_PATH) && !l.get(x, y - 1, z).is(Blocks.MUD)) y--;
            return y;
        }

        /** Level of the floor of the barn that stands on a column: walls of turf, a ramp of earth above it are its own. */
        private int barn(int x, int z) {
            for (var s : p.sites) if (x >= s.minX() && z >= s.minZ() && x < s.minX() + s.sizeX() && z < s.minZ() + s.sizeZ()) return s.groundY();
            return Integer.MAX_VALUE;
        }

        int bare;

        /** Along the way up, outside the walls, no step of bare earth is higher than one block that was not there before. */
        void steps(int reach) {
            java.util.Set<Long> near = new java.util.HashSet<>();
            for (int z = l.cz - reach; z < l.cz + reach; z++) for (int x = l.cx - reach; x < l.cx + reach; x++) if (p.walled(x, z)) near.add(SettlementIndex.key(x >> 2, z >> 2));
            int most = 0;
            StringBuilder at = new StringBuilder();
            for (int z = l.cz - reach; z < l.cz + reach; z++) for (int x = l.cx - reach; x < l.cx + reach; x++) {
                if (!p.takes(x, z)) continue;
                boolean by = false;
                for (int b = -3; b <= 3 && !by; b++) for (int a = -3; a <= 3 && !by; a++) by = near.contains(SettlementIndex.key((x >> 2) + a, (z >> 2) + b));
                if (by) continue;
                int h = top(x, z);
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    int ax = x + d.getStepX(), az = z + d.getStepZ(), h2 = top(ax, az), hi = Math.max(h, h2), lo = Math.min(h, h2), c = 0;
                    if (hi - lo < 2 || hi - lo > 14 || hi - lo <= Math.abs(l.g(x, z) - l.g(ax, az))) continue;
                    int own = h > h2 ? barn(x, z) : barn(ax, az);
                    for (int y = lo; y < Math.min(hi, own); y++) if (EARTH.contains((h > h2 ? l.get(x, y, z) : l.get(ax, y, az)).getBlock())) c++;
                    if (c < 2) continue;
                    most = Math.max(most, c);
                    if (bare++ < 6) at.append(at.isEmpty() ? "" : ", ").append(x - l.cx).append(' ').append(lo).append(' ').append(z - l.cz);
                }
            }
            if (bare > 0) bad.add("bare steps of earth along the way: " + bare + ", up to " + most + " blocks, " + at);
        }

        /** Whether one gets into the barns by the way: to the cell before each great door, and up the ramp of one on two levels to its upper floor. */
        void barns() {
            for (var s : p.sites) {
                if (s.type() != com.github.xandergos.terraindiffusionmc.village.building.BuildingType.BARN) continue;
                int c = s.width() / 2, gy = s.groundY();
                if (!Block.isShapeFullBlock(l.get(s.worldX(c, 5), gy + 3, s.worldZ(c, 5)).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) || !l.get(s.worldX(c, 7), gy + 4, s.worldZ(c, 7)).isAir()) continue;   // on one level
                if (!goes(s.worldX(c, -1), gy, s.worldZ(c, -1), s.worldX(c, 7), gy + 4, s.worldZ(c, 7), s.minX() - 3, s.minZ() - 3, s.minX() + s.sizeX() + 3, s.minZ() + s.sizeZ() + 3)) bad.add("a ramp one cannot walk up: " + (s.worldX(c, 1) - l.cx) + " " + gy + " " + (s.worldZ(c, 1) - l.cz));
                ramps++;
            }
        }

        int ramps;

        /** Level of somebody's feet in a cell of the land, NaN where nobody can stand. */
        private double stand(int x, int y, int z) {
            double[] a = facts(l.get(x, y, z)), up = facts(l.get(x, y + 1, z)), low = facts(l.get(x, y - 1, z));
            if (a[1] == 0 && !(a[0] <= 0.5 && a[3] > 0) || up[1] == 0) return Double.NaN;
            return a[1] == 0 ? y + a[0] : low[3] == 0 ? Double.NaN : y - 1 + low[0];
        }

        /** Whether one walks from near one cell to near another within a rectangle, one block up at a time. */
        private boolean goes(int x, int y, int z, int tx, int ty, int tz, int x0, int z0, int x1, int z1) {
            java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
            java.util.Set<Long> had = new java.util.HashSet<>();
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) for (int v = y - 1; v <= y + 1; v++) if (!Double.isNaN(stand(x + a, v, z + b)) && had.add(BlockPos.asLong(x + a, v, z + b))) q.add(new int[]{x + a, v, z + b});
            while (!q.isEmpty()) {
                int[] c = q.poll();
                if (Math.abs(c[0] - tx) + Math.abs(c[2] - tz) < 2 && Math.abs(c[1] - ty) < 2) return true;
                for (Direction d : Direction.Plane.HORIZONTAL) for (int v = c[1] - 3; v <= c[1] + 1; v++) {
                    int nx = c[0] + d.getStepX(), nz = c[2] + d.getStepZ();
                    if (nx < x0 || nz < z0 || nx >= x1 || nz >= z1) continue;
                    double h = stand(nx, v, nz);
                    if (Double.isNaN(h) || h - stand(c[0], c[1], c[2]) > 1.01 || !had.add(BlockPos.asLong(nx, v, nz))) continue;
                    q.add(new int[]{nx, v, nz});
                }
            }
            return false;
        }

        /** Steps on foot from the road's end to the column before the first gate, over what was built for the way alone and never more than a block up or down; -1 where it breaks off. */
        int path = -1;

        /** Looks whether the way has no gap from the road's end, wherever that lies, to the first gate. */
        void path() {
            CastlePlan.Gate g = p.gate();
            int[] e = {s.road().x(), s.road().z()};
            java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
            java.util.Set<Long> had = new java.util.HashSet<>();
            for (int z = e[1] - 2; z <= e[1] + 2; z++) for (int x = e[0] - 2; x <= e[0] + 2; x++) if (p.takes(x, z)) for (int y = l.g(x, z) - 8; y <= l.g(x, z) + 8; y++)
                if (y >= top(x, z) - 1 && !Double.isNaN(stand(x, y, z)) && had.add(BlockPos.asLong(x, y, z))) q.add(new int[]{x, y, z, 0});
            int[] last = q.isEmpty() ? null : q.peek();
            double near = 1e9;
            while (!q.isEmpty()) {
                int[] c = q.poll();
                if (Math.abs(c[0] - g.x()) <= 1 && Math.abs(c[2] - g.z()) <= 1 && Math.abs(c[1] - g.y()) < 2) { path = c[3]; return; }
                double far = Math.hypot(c[0] - g.x(), c[2] - g.z()), at = stand(c[0], c[1], c[2]);
                if (far < near) { near = far; last = c; }
                for (Direction d : Direction.Plane.HORIZONTAL) for (int y = c[1] - 1; y <= c[1] + 1; y++) {
                    int x = c[0] + d.getStepX(), z = c[2] + d.getStepZ();
                    if (!p.takes(x, z) || p.walled(x, z)) continue;
                    double h = stand(x, y, z);
                    if (Double.isNaN(h) || Math.abs(h - at) > 1.01 || !had.add(BlockPos.asLong(x, y, z))) continue;
                    q.add(new int[]{x, y, z, c[3] + 1});
                }
            }
            bad.add(last == null ? "no way at the road's end" : "a gap in the way " + Math.round(near) + " blocks before the gate, at " + (last[0] - l.cx) + " " + last[1] + " " + (last[2] - l.cz));
        }

        /** A column of the way far from the walls and from the barns; null where there is none. */
        int[] lane() {
            for (int r = 26; r < 170; r++) for (int z = l.cz - r; z <= l.cz + r; z++) for (int x = l.cx - r; x <= l.cx + r; x++) {
                if (Math.max(Math.abs(x - l.cx), Math.abs(z - l.cz)) != r || !p.takes(x, z) || barn(x, z) != Integer.MAX_VALUE || top(x, z) > l.g(x, z) + 1) continue;
                if (far(x, z)) return new int[]{x, top(x, z), z};
            }
            return null;
        }

        boolean far(int x, int z) {
            for (int b = -20; b <= 20; b += 2) for (int a = -20; a <= 20; a += 2) if (p.walled(x + a, z + b)) return false;
            return true;
        }

        /** No yard runs out into a point between two walls. */
        void ends() {
            int[] e = point(p, x0, z0, nx, nz);
            if (e != null) bad.add("a yard runs out into a point: " + e[0] + " blocks, at " + (e[1] - l.cx) + " " + (e[2] - l.cz));
        }

        void loose() {
            boolean[] held = new boolean[b.length];
            int[] q = new int[b.length];
            int n = 0;
            // (what lies on the rim may hang on something outside)
            for (int i = 0; i < b.length; i++) if (y(i) < l.g(x(i), z(i)) && l.m.get(BlockPos.asLong(x(i), y(i), z(i))) == null || i < nx * nz || !b[i].isAir() && (i % nx == 0 || i % nx == nx - 1 || i / nx % nz == 0 || i / nx % nz == nz - 1)) { held[i] = true; q[n++] = i; }
            for (int h = 0; h < n; h++) {
                int i = q[h], x = x(i), y = y(i), z = z(i);
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 2) continue;
                    int j = at(x + dx, y + dy, z + dz);
                    if (j >= 0 && !held[j] && !b[j].isAir()) { held[j] = true; q[n++] = j; }
                }
            }
            int up = nx * nz, c = 0, first = -1;
            Map<String, Integer> drop = new TreeMap<>();
            Map<String, String> spot = new HashMap<>();
            for (int i = up; i + up < b.length; i++) {
                BlockState s = b[i];
                if (s.isAir()) continue;
                if (!held[i]) { if (c++ == 0) first = i; continue; }
                Block k = s.getBlock();
                String w = null;
                if (k instanceof FallingBlock && !(f[i - up][2] > 0 || f[i - up][3] > 0)) w = "falling " + k;
                if (k instanceof WallTorchBlock || k instanceof WallBannerBlock || s.is(Blocks.LADDER)) {
                    Direction o = s.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
                    int j = at(x(i) + o.getStepX(), y(i), z(i) + o.getStepZ());
                    if (j >= 0 && (k instanceof WallBannerBlock ? b[j].isAir() : !b[j].isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, o.getOpposite()))) w = "no hold for " + k;
                }
                if (k instanceof LanternBlock && b[s.getValue(BlockStateProperties.HANGING) ? i + up : i - up].isAir()) w = "no hold for " + k;
                if (k instanceof DoorBlock) { boolean low = s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER; if (!(b[low ? i + up : i - up].getBlock() instanceof DoorBlock) || low && f[i - up][3] == 0) w = "half a door over " + b[i - up].getBlock() + " under " + b[i + up].getBlock(); }
                if (w != null) { drop.merge(w, 1, Integer::sum); spot.putIfAbsent(w, where(i)); }
                if (!s.getFluidState().isEmpty() && s.getFluidState().isSource() && k == Blocks.WATER) for (Direction d : Direction.Plane.HORIZONTAL) {
                    int j = at(x(i) + d.getStepX(), y(i), z(i) + d.getStepZ());
                    if (j >= 0 && b[j].isAir()) { drop.merge("water runs out", 1, Integer::sum); spot.putIfAbsent("water runs out", where(i)); break; }
                }
            }
            if (c > 0) bad.add("hanging in the air: " + c + " blocks, " + where(first) + " " + b[first].getBlock());
            for (var e : drop.entrySet()) bad.add(e.getKey() + ": " + e.getValue() + ", " + spot.get(e.getKey()));
        }

        void dark() {
            int up = nx * nz, n = 0;
            byte[] t = new byte[b.length];
            int[] q = new int[6 * b.length];
            for (int i = 0; i < b.length; i++) if (b[i].getLightEmission() > 0) { t[i] = (byte) b[i].getLightEmission(); q[n++] = i; }
            for (int h = 0; h < n && n < q.length - 6; h++) {
                int i = q[h], x = x(i), y = y(i), z = z(i);
                for (Direction d : Direction.values()) {
                    int j = at(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ());
                    if (j < 0 || t[j] >= t[i] - 1 || b[j].canOcclude() && f[j][2] > 0) continue;
                    t[j] = (byte) (t[i] - 1);
                    q[n++] = j;
                }
            }
            int c = 0, first = -1;
            for (int i = up; i + up < b.length; i++) {
                if (t[i] > 0 || f[i][1] == 0 || f[i + up][1] == 0 || f[i - up][2] == 0 || !b[i - up].canOcclude() || !p.walled(x(i), z(i)) || y(i) < l.g(x(i), z(i)) - 1 && !seen[i]) continue;
                if (!b[i].isAir() && b[i].getLightEmission() == 0 && !b[i].getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) continue;
                if (!seen[i]) { darkTops++; continue; }
                if (c++ == 0) first = i;
            }
            if (c > 0) bad.add("dark: " + c + " places where one walks, " + where(first));
        }
    }

    /** Farther than this from ground where a yard is 8 blocks wide nothing of it may lie: in a corner of 50 degrees between walls it is five to six blocks. */
    private static final int TIP = 7;

    /**
     * The end of a yard that runs out into a point: {how far it is from where the yard is 8 blocks wide, x, z}; null where none does. Looks at the
     * ground between the walls as it is built, not at the outline it was planned with: a round place 8 blocks wide is moved about in the yards, and what it
     * cannot come near is a point.
     */
    static int[] point(CastlePlan p, int x0, int z0, int nx, int nz) {
        boolean[] yard = new boolean[nx * nz], wide = new boolean[nx * nz];
        for (int i = 0; i < yard.length; i++) yard[i] = p.yard(x0 + i % nx, z0 + i / nx);
        for (int z = 4; z <= nz - 4; z++) for (int x = 4; x <= nx - 4; x++) for (int go = 0; go < 2; go++) {
            boolean fits = true;
            for (int b = -4; b < 4 && fits; b++) for (int a = -4; a < 4 && fits; a++) {
                if ((a + 0.5) * (a + 0.5) + (b + 0.5) * (b + 0.5) > 13) continue;
                int i = (z + b) * nx + x + a;
                if (go == 0) fits = yard[i]; else wide[i] = true;
            }
            if (!fits) break;
        }
        int[] worst = null;
        for (int i = 0; i < yard.length; i++) {
            if (!yard[i] || wide[i]) continue;
            int x = i % nx, z = i / nx;
            double near = 99;
            for (int r = 1; r <= near && r < 99; r++) for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a += Math.abs(b) == r ? 1 : 2 * r) {
                int u = x + a, v = z + b;
                if (u >= 0 && v >= 0 && u < nx && v < nz && wide[v * nx + u]) near = Math.min(near, Math.hypot(a, b));
            }
            if (near > TIP && (worst == null || near > worst[0])) worst = new int[]{(int) Math.ceil(near), x0 + x, z0 + z};
        }
        return worst;
    }

    /** Everything the check finds wrong with a castle as it stands on a land. */
    private static Case look(CastleGrounds.Land l, Castles.Site s, CastlePlan p) {
        Case c = new Case(l, s, p);
        c.walk();
        c.steps(CastleStand.window(s));
        c.barns();
        c.ends();
        c.loose();
        c.dark();
        return c;
    }

    /** One castle of every kind of ground from its first stage to the largest: each stage is whole, and the first tower stays as it was built. */
    private static int stages(java.io.PrintStream out, int n) {
        int wrong = 0;
        for (int i = 0; i < n; i++) {
            Castles.Place place = Castles.Place.values()[i % Castles.Place.values().length];
            Tradition t = REGIONS[(3 * i + 1) % REGIONS.length];
            CastleGrounds.Land l = new CastleGrounds.Land(place, 300 + i, 3, -5_000_000, 2_000_000 + 1000 * i);
            Castles.Site s = CastleGrounds.site(l, 0, 3, 0.6, Castles.Holder.TOWN);
            CastlePlan p = CastleGrounds.plan(l, s, palette(t, i));
            if (p == null) { out.println(place + " " + t + ": no room"); wrong++; continue; }
            CastleGrounds.Land before = null;
            StringBuilder b = new StringBuilder();
            boolean ok = true;
            for (int st = 0; st <= p.most(); st++) {
                CastleGrounds.Land q = new CastleGrounds.Land(place, l.seed, 3, l.cx, l.cz);
                CastlePlan g = p.stage(st);
                CastleGrounds.chunks(q, s, g, false);
                Case c = look(q, s, g);
                int same = 0, all = 0;
                if (before != null) {
                    int x0 = 1 << 30, x1 = -x0, z0 = x0, z1 = -x0, y0 = x0, y1 = -x0;
                    for (Castle.Spot v : g.report.spots()) if (v.name().startsWith("tower 0 ")) { x0 = Math.min(x0, v.x()); x1 = Math.max(x1, v.x()); z0 = Math.min(z0, v.z()); z1 = Math.max(z1, v.z()); y0 = Math.min(y0, v.y()); y1 = Math.max(y1, v.y()); }
                    for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y < y1; y++) { all++; if (q.get(x, y, z) == before.get(x, y, z)) same++; }
                }
                double share = all == 0 ? 1 : same / (double) all;
                b.append(String.format(java.util.Locale.ROOT, " | %d: %d blocks, first tower %.0f%% as before%s", st, q.m.size(), 100 * share, c.bad.isEmpty() ? "" : " " + c.bad));
                ok &= c.bad.isEmpty() && share > 0.9;
                before = q;
            }
            out.println(place + ":" + l.seed + ":0:3:0.60:" + t + b);
            if (!ok) wrong++;
        }
        out.println(n + " castles grown stage by stage, " + wrong + " with something wrong");
        return wrong > 0 ? 1 : 0;
    }

    /** Counts guards, people and animals of a castle; too many of them are a fault. */
    private static int[] beings(CastleGrounds.Land l, CastlePlan p, Castles.Holder who, List<String> bad) {
        int guards = 0, people = 0, animals = 0;
        for (String s : l.beings) if (s.startsWith("villager ")) people++; else if (s.startsWith("iron_golem ") || s.startsWith("pillager")) guards++; else animals++;
        int[] most = Castle.beings(who, p.stage), count = {guards, people, animals};
        for (int i = 0; i < 3; i++) if (count[i] > most[i]) bad.add("too many " + new String[]{"guards", "people", "animals"}[i] + ": " + count[i] + " of " + most[i]);
        return count;
    }

    /** The same castle asked for four or ten times, as when its world is loaded again: the same blocks and the same beings each time, never more than its number. */
    private static int again(java.io.PrintStream out) {
        int wrong = 0;
        for (Castles.Holder who : Castles.Holder.values()) for (int size = 0; size < 4; size++) {
            Map<Long, BlockState> blocks = null;
            java.util.Set<String> live = null;
            String bad = "", had = "";
            final int times = who == Castles.Holder.TOWN || who == Castles.Holder.PILLAGERS && size < 2 ? 4 : 10;
            for (int turn = 0; turn < times; turn++) {
                CastleGrounds.Land l = new CastleGrounds.Land(Castles.Place.SPUR, 501 + size, size, -7_000_000, 3_000_000);
                Castles.Site s = CastleGrounds.site(l, size, size, 0.6, who);
                CastlePlan p = CastleGrounds.plan(l, s, palette(Tradition.COAST, size));
                if (p == null) { bad = "no room"; break; }
                CastleGrounds.chunks(l, s, p, turn % 2 == 1);
                List<String> many = new ArrayList<>();
                int[] count = beings(l, p, who, many);
                if (!many.isEmpty()) bad = many.toString();
                java.util.Set<String> b = new java.util.HashSet<>(l.beings);
                if (b.size() != l.beings.size()) bad = "two beings at one place";
                if (blocks != null && (!blocks.equals(l.m) || !live.equals(b))) bad = "another castle at time " + (turn + 1);
                blocks = l.m;
                live = b;
                had = java.util.Arrays.toString(count) + " of " + java.util.Arrays.toString(Castle.beings(who, p.stage));
            }
            out.println(who + " size " + size + ": guards, people, animals " + had + (bad.isEmpty() ? ", " + times + " times the same" : " WRONG: " + bad));
            if (!bad.isEmpty()) wrong++;
        }
        return wrong > 0 ? 1 : 0;
    }

    /** A narrow crest that grows narrower still to both ends, with steep sides: there a yard runs out into a point if nothing stops it. */
    private static CastleGrounds.Land crest(int no) {
        int cx = 5_000_000 + 1000 * no, cz = -7_000_000;
        return new CastleGrounds.Land(Castles.Place.SPUR, 1000 + no, 1, cx, cz, (x, z) -> {
            int a = Math.abs(no % 2 == 0 ? x - cx : z - cz), b = Math.abs(no % 2 == 0 ? z - cz : x - cx);
            double out = b - Math.max(0.5, 8 - (no % 4 < 2 ? 0.125 : 0.25) * a);
            return (int) Math.round(120 - 0.01 * a - (out > 0 ? Math.min(50, out) : 0));
        });
    }

    /**
     * Castles on such crests and on broader ones, in a world made before and in a new one: the first have points, the new ones have none and are as whole as
     * the old ones, and a castle that had none is the same in both.
     */
    private static int ends(java.io.PrintStream out, int n) {
        int pointed = 0, wrong = 0;
        for (int i = 0; i < n; i++) {
            CastleGrounds.Land l = i % 4 == 3 ? new CastleGrounds.Land(Castles.Place.RIDGE, 1000 + i, 1, 5_000_000 + 1000 * i, -7_000_000) : crest(i);
            Castles.Site s = CastleGrounds.site(l, 1, 1, 0.6, Castles.Holder.TOWN);
            String[] told = {"none", "none"};
            List<Map<Long, BlockState>> drawn = new ArrayList<>();
            int[] faults = new int[2], most = {-1, -1};
            boolean pointed0 = false;
            boolean[] tip = new boolean[2];
            for (int v = WorldCastles.POINTED; v <= WorldCastles.ENDED; v++) {
                WorldCastles.set(v);
                CastlePlan p = CastleGrounds.plan(l, s, palette(REGIONS[i % REGIONS.length], i));
                if (p == null) { drawn.add(Map.of()); continue; }
                l.m.clear();
                l.beings.clear();
                CastleGrounds.chunks(l, s, p, false);
                drawn.add(new HashMap<>(l.m));
                int r = s.radius() + 56;
                String tips = "";
                for (int k = 0; k <= p.most(); k++) {   // (at every size it may have)
                    int[] e = point(k == p.stage ? p : p.stage(k), l.cx - r, l.cz - r, 2 * r, 2 * r);
                    if (e != null) tips += ", a point of " + e[0] + " blocks at size " + k;
                }
                tip[v] = !tips.isEmpty();
                if (v == WorldCastles.POINTED) pointed0 = p.pointed(); else tip[v] |= p.pointed();
                most[v] = p.most();
                List<String> bad = pointed0 ? look(l, s, p).bad : List.of();
                faults[v] = bad.size();
                told[v] = "size " + p.stage + " of " + p.most() + (p.pointed() ? ", pointed by its plan" : "") + tips + (bad.isEmpty() ? "" : " " + bad);
            }
            boolean ok = !tip[1] && (pointed0 ? most[1] >= most[0] && faults[1] <= faults[0] - (tip[0] ? 1 : 0) : drawn.get(0).equals(drawn.get(1)));
            if (tip[0]) pointed++;
            if (!ok) wrong++;
            out.println(l.place + ":" + l.seed + " before: " + told[0] + "; now: " + told[1] + (pointed0 ? "" : drawn.get(0).equals(drawn.get(1)) ? ", the same" : ", ANOTHER") + (ok ? "" : " WRONG"));
        }
        // the number is kept with the world: one made before has none and keeps its walls
        WorldScaleSettingsState saved = WorldScaleSettingsState.createDefault();
        FeatureVersions.applySaved(saved);
        boolean before = !WorldCastles.ended();
        FeatureVersions.storeNew(saved);
        FeatureVersions.applySaved(saved);
        boolean kept = before && WorldCastles.ended();
        out.println("a world without the number has the walls it had, a new one keeps the new ones: " + (kept ? "yes" : "NO"));
        if (!kept) wrong++;
        WorldCastles.set(WorldCastles.CURRENT);
        boolean seen = pointed >= 1;
        out.println(n + " castles, " + pointed + " with a point in a world made before" + (seen ? "" : ": NOTHING PLANTED") + ", " + wrong + " wrong in a new one");
        return wrong > 0 || !seen ? 1 : 0;
    }

    /** Whether the check notices what it is there for. */
    private static int broken(java.io.PrintStream out) {
        String[] want = {"", "out of reach", "dark", "hanging", "falling", "half a door", "water runs out"};
        int missed = 0;
        for (int i = 0; i < want.length; i++) {
            CastleGrounds.Land l = new CastleGrounds.Land(Castles.Place.SPUR, 401, 1, 7000, -9000);
            Castles.Site s = CastleGrounds.site(l, 1, 1, 0.6, Castles.Holder.TOWN);
            CastlePlan p = CastleGrounds.plan(l, s, palette(Tradition.COAST, 1));
            CastleGrounds.chunks(l, s, p, false);
            Castle.Spot top = null;
            for (Castle.Spot v : p.report.spots()) if (v.name().equals("tower 0 top")) top = v;
            for (long k : l.m.keySet().toLongArray()) {
                BlockState b = l.m.get(k);
                if (i == 1 && b.getBlock() instanceof DoorBlock) l.m.put(k, Blocks.STONE.defaultBlockState());
                if (i == 2 && b.getLightEmission() > 0) l.m.put(k, Blocks.AIR.defaultBlockState());
                if (i == 5 && b.getBlock() instanceof DoorBlock && b.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER) l.m.put(k, Blocks.AIR.defaultBlockState());
            }
            if (i == 3) l.m.put(BlockPos.asLong(top.x(), top.y() + 8, top.z()), Blocks.STONE.defaultBlockState());
            if (i == 4) { l.m.put(BlockPos.asLong(top.x(), top.y() + 2, top.z()), Blocks.GRAVEL.defaultBlockState()); for (int y = 0; y < 3; y++) l.m.put(BlockPos.asLong(top.x() + 1, top.y() + y, top.z()), Blocks.STONE.defaultBlockState()); }
            if (i == 6) l.m.put(BlockPos.asLong(top.x(), top.y(), top.z()), Blocks.WATER.defaultBlockState());
            List<String> bad = look(l, s, p).bad;
            String w = want[i];
            boolean seen = i == 0 ? bad.isEmpty() : bad.stream().anyMatch(b -> b.startsWith(w));
            out.println((i == 0 ? "as built" : "made: " + want[i]) + ": " + (seen ? "as expected" : "NOT NOTICED") + " " + bad);
            if (!seen) missed++;
        }
        {   // one guard more than the number
            CastleGrounds.Land l = new CastleGrounds.Land(Castles.Place.SPUR, 401, 1, 7000, -9000);
            CastlePlan p = CastleGrounds.plan(l, CastleGrounds.site(l, 1, 1, 0.6, Castles.Holder.TOWN), palette(Tradition.COAST, 1));
            List<String> bad = new ArrayList<>();
            for (int i = 0; i <= Castle.beings(Castles.Holder.TOWN, p.stage)[0]; i++) l.beings.add("iron_golem " + i + " 0 0");
            beings(l, p, Castles.Holder.TOWN, bad);
            out.println("made: one guard too many: " + (bad.size() == 1 ? "as expected" : "NOT NOTICED") + " " + bad);
            if (bad.size() != 1) missed++;
        }
        for (int i = 0; i < 2; i++) {   // a trench three blocks deep across the way
            CastleGrounds.Land l = new CastleGrounds.Land(Castles.Place.SPUR, 401, 1, 7000, -9000);
            Castles.Site s = CastleGrounds.site(l, 1, 1, 0.6, Castles.Holder.TOWN);
            CastlePlan p = CastleGrounds.plan(l, s, palette(Tradition.COAST, 1));
            CastleGrounds.chunks(l, s, p, false);
            Case c = new Case(l, s, p);
            int[] w = c.lane();
            if (i == 1) for (int z = w[2] - 6; z <= w[2] + 6; z++) for (int x = w[0] - 6; x <= w[0] + 6; x++) if (p.takes(x, z)) for (int y = w[1] - 6; y < w[1] + 6; y++) if (y >= c.top(x, z) - 3) l.m.put(BlockPos.asLong(x, y, z), Blocks.AIR.defaultBlockState());
            c = new Case(l, s, p);
            c.path();
            boolean seen = i == 0 ? c.path > 0 && c.bad.isEmpty() : c.path < 0 && c.bad.size() == 1;
            out.println((i == 0 ? "way as built, " + c.path + " steps: " : "made: a trench across the way: ") + (seen ? "as expected" : "NOT NOTICED") + " " + c.bad);
            if (!seen) missed++;
        }
        // what the check lets pass at barns and in mud must not hide the real thing: a face of earth under a barn's edge, a ramp with a gap, mud on a block one too high
        String[] at = {"as built", "earth under a barn's edge", "a ramp with a gap", "mud on a block"}, say = {"", "bare steps", "a ramp one cannot walk up", "bare steps"};
        boolean found = false;
        int tried = 0;
        for (int seed = 0; seed < 30 && !found; seed++) {
            Castles.Holder who = Castles.Holder.TOWN;
            final int no = seed;
            java.util.function.Supplier<Case> made = () -> {
                CastleGrounds.Land l = new CastleGrounds.Land(Castles.Place.SPUR, 700 + no, 3, 9000 + 500 * no, -9000);
                Castles.Site s = CastleGrounds.site(l, 3, 3, 0.6, who);
                CastlePlan p = CastleGrounds.plan(l, s, palette(Tradition.WET_HILLS, 1));
                if (p == null || p.sites.stream().noneMatch(q -> q.type() == com.github.xandergos.terraindiffusionmc.village.building.BuildingType.BARN && q.width() > 10 && q.depth() > 13)) return null;
                CastleGrounds.chunks(l, s, p, false);
                return new Case(l, s, p);
            };
            Case c = made.get();
            final Case made0 = c;
            if (c == null || c.lane() == null) continue;
            c.barns();
            tried++;
            if (c.ramps == 0 || c.p.sites.stream().noneMatch(q -> q.type() == com.github.xandergos.terraindiffusionmc.village.building.BuildingType.BARN && q.width() > 10 && q.depth() > 13 && made0.far(q.worldX(q.width() / 2, 5), q.worldZ(q.width() / 2, 5)))) continue;
            found = true;
            for (int i = 0; i < 4; i++) {
                c = made.get();
                CastleGrounds.Land l = c.l;
                var b = c.p.sites.stream().filter(q -> q.type() == com.github.xandergos.terraindiffusionmc.village.building.BuildingType.BARN && q.width() > 10 && q.depth() > 13).findFirst().get();
                int gy = b.groundY();
                BlockState dirt = Blocks.DIRT.defaultBlockState(), air = Blocks.AIR.defaultBlockState();
                if (i == 1) for (int j = 2; j < 5; j++) {   // the ground beside the barn dug away three blocks deep, on both sides
                    for (int side = -1; side <= b.width(); side += b.width() + 1) for (int y = gy - 3; y < gy + 1; y++) l.m.put(BlockPos.asLong(b.worldX(side, j), y, b.worldZ(side, j)), air);
                    for (int side = 0; side < b.width(); side += b.width() - 1) for (int y = gy - 4; y < gy; y++) l.m.put(BlockPos.asLong(b.worldX(side, j), y, b.worldZ(side, j)), dirt);
                }
                if (i == 2) for (int x = 0; x < b.width(); x++) for (int j = 2; j < 5; j++) for (int y = gy; y < gy + 6; y++) l.m.put(BlockPos.asLong(b.worldX(x, j), y, b.worldZ(x, j)), air);
                if (i == 3) { int[] w = c.lane(); l.m.put(BlockPos.asLong(w[0], w[1], w[2]), dirt); l.m.put(BlockPos.asLong(w[0], w[1] + 1, w[2]), Blocks.MUD.defaultBlockState()); }
                c = new Case(l, c.s, c.p);
                c.steps(CastleStand.window(c.s));
                c.barns();
                final int k = i;
                boolean seen = i == 0 ? c.bad.isEmpty() : c.bad.stream().anyMatch(q -> q.startsWith(say[k]));
                out.println((i == 0 ? "barn " : "made: ") + at[i] + ": " + (seen ? "as expected" : "NOT NOTICED") + " " + c.bad);
                if (!seen) missed++;
            }
        }
        if (!found) { out.println("no barn on two levels far from the walls at " + tried + " castles with a large barn, of 30: NOT TESTED"); missed++; }
        return missed > 0 ? 1 : 0;
    }

    public static void main(String[] a) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        SiteClimate.setSource((i, j) -> null);
        WorldCastles.set(WorldCastles.CURRENT);
        java.io.PrintStream out = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);
        if (a.length > 0 && a[0].equals("stages")) System.exit(stages(out, a.length > 1 ? Integer.parseInt(a[1]) : 5));
        if (a.length > 0 && a[0].equals("broken")) System.exit(broken(out));
        if (a.length > 0 && a[0].equals("again")) System.exit(again(out));
        if (a.length > 0 && a[0].equals("ends")) System.exit(ends(out, a.length > 1 ? Integer.parseInt(a[1]) : 12));
        int part = a.length > 0 ? Integer.parseInt(a[0]) : 0, of = a.length > 1 ? Integer.parseInt(a[1]) : 10;
        boolean all = a.length > 2 && a[2].equals("-v");
        int n = 0, broken = 0, none = 0, wrong = 0, small = 0, no = 0, deep = 0, tops = 0, lost = 0;
        int[] most = new int[3];
        double steep = 0, slowest = 0, total = 0;
        Map<String, Integer> kinds = new TreeMap<>(), ways = new TreeMap<>();
        for (int seed = 1; seed <= 2; seed++) for (Castles.Place place : Castles.Place.values()) for (int size = 0; size < 4; size++) for (Tradition t : REGIONS) {
            if (no++ % of != part) continue;
            int h = (int) Math.floorMod(SettlementIndex.mix(9, no, 1), 7L);
            Castles.Holder who = h == 0 ? Castles.Holder.PILLAGERS : h == 1 ? Castles.Holder.NOBODY : Castles.Holder.TOWN;
            double wealth = 0.15 + 0.35 * Math.floorMod(SettlementIndex.mix(9, no, 2), 3L);
            CastleGrounds.Land l = new CastleGrounds.Land(place, 100L * seed + t.ordinal(), size, 4_000_000 + 1000 * no, -3_000_000);
            Castles.Site s = CastleGrounds.site(l, size, size, wealth, who);
            Palette pal = palette(t, seed);
            String id = place + ":" + l.seed + ":" + size + ":" + size + ":" + String.format(java.util.Locale.ROOT, "%.2f", wealth) + ":" + t + ":" + pal.rock() + ":" + who;
            long c0 = java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
            CastlePlan p;
            try {
                p = CastleGrounds.plan(l, s, pal);
                if (p != null) CastleGrounds.chunks(l, s, p, false);
            } catch (RuntimeException e) {
                n++;
                broken++;
                out.println(id + ": broken off, " + e + " at " + java.util.Arrays.stream(e.getStackTrace()).limit(4).toList());
                continue;
            }
            double ms = (java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() - c0) / 1e6;
            n++;
            if (p == null) { none++; out.println(id + ": no room"); continue; }
            total += ms;
            slowest = Math.max(slowest, ms);
            if (p.stage < size) small++;
            Case c = new Case(l, s, p);
            c.walk();
            c.beings(who);
            c.way(who);
            c.path();
            c.steps(CastleStand.window(s));
            c.barns();
            c.ends();
            ways.merge(p.kind(), 1, Integer::sum);
            lost += p.report.lost();
            for (int i = 0; i < 3; i++) most[i] = Math.max(most[i], c.count[i]);
            c.loose();
            if (who != Castles.Holder.NOBODY) c.dark();
            if (n % 4 == 0) {
                CastleGrounds.Land q = new CastleGrounds.Land(place, l.seed, size, l.cx, l.cz);
                CastleGrounds.chunks(q, s, CastleGrounds.plan(q, s, pal), true);
                if (!q.m.equals(l.m) || !new java.util.HashSet<>(q.beings).equals(new java.util.HashSet<>(l.beings))) c.bad.add("another chunk order gives another castle");
            }
            deep = Math.max(deep, p.report.deepest());
            if (p.report.deepest() > 13) c.bad.add("a wall stands " + p.report.deepest() + " blocks below its yard");
            if (p.wagons) steep = Math.max(steep, p.steepest);
            tops += c.darkTops;
            if (all || !c.bad.isEmpty()) out.printf("%s: %.0f ms, stage %d, way %.2f, dark tops %d %s%n", id, ms, p.stage, p.steepest, c.darkTops, c.bad);
            if (!c.bad.isEmpty()) wrong++;
            for (String b : c.bad) kinds.merge(b.replaceAll("[:,(].*", "").replaceAll("\\d+", "#"), 1, Integer::sum);
        }
        out.printf("%d castles on made-up ground, %d without room, %d smaller than asked, %d with something wrong %s%n", n, none, small, wrong, kinds);
        out.printf("planned and drawn in %.0f ms on average, %.0f ms at most; walls at most %d blocks below their yard; ways for wagons at most 1 in %.1f; %d dark spots on tops where nobody walks%n", total / Math.max(1, n - none - broken), slowest, deep, 1 / Math.max(0.01, steep), tops);
        out.printf("ways %s; at most %d guards or pillagers, %d people, %d animals in one castle; %d parts of ruins and bands' castles are broken and given up%n", ways, most[0], most[1], most[2], lost);
        out.println("drawn and not taken by the plan itself, for something in it cannot be reached: " + CastleGrounds.CAUGHT.size() + " " + CastleGrounds.CAUGHT);
        out.println("broken off: " + broken + " of " + n);
        System.exit(wrong + none + broken > 0 ? 1 : 0);
    }
}
