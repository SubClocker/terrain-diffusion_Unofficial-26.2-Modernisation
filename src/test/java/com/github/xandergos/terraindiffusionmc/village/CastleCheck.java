package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.building.Castle;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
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
 * <p>{@code CastleCheck part of} runs a share of all cases; {@code -v} tells every case.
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
            boolean open = v.isEmpty() || k.getBlock() instanceof DoorBlock || k.getBlock() instanceof FenceGateBlock || k.is(net.minecraft.tags.BlockTags.TRAPDOORS) && k.getValue(BlockStateProperties.OPEN);
            boolean fluid = !k.getFluidState().isEmpty();
            return new double[]{top, open && !fluid ? 1 : 0, Block.isShapeFullBlock(v) ? 1 : 0, !open && top <= 1 && !fluid ? 1 : 0};
        });
    }

    static final class Case {
        final CastleGrounds.Land l;
        final CastlePlan p;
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
                    : f[i][1] == 0 ? y(i) + f[i][0] : f[i - up][3] == 0 ? Double.NaN : y(i) - 1 + f[i - up][0];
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

    public static void main(String[] a) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        SiteClimate.setSource((i, j) -> null);
        java.io.PrintStream out = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);
        int part = a.length > 0 ? Integer.parseInt(a[0]) : 0, of = a.length > 1 ? Integer.parseInt(a[1]) : 10;
        boolean all = a.length > 2 && a[2].equals("-v");
        int n = 0, none = 0, wrong = 0, small = 0, no = 0, most = 0, deep = 0, tops = 0;
        double steep = 0, slowest = 0, total = 0;
        Map<String, Integer> kinds = new TreeMap<>();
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
            CastlePlan p = CastleGrounds.plan(l, s, pal);
            double ms = (java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() - c0) / 1e6;
            n++;
            if (p == null) { none++; out.println(id + ": no room"); continue; }
            total += ms;
            slowest = Math.max(slowest, ms);
            if (p.stage < size) small++;
            CastleGrounds.chunks(l, s, p, false);
            Case c = new Case(l, s, p);
            c.walk();
            if (who == Castles.Holder.PILLAGERS) c.bad.removeIf(b -> b.contains("wall walk"));   // the breach parts the walk
            if (who == Castles.Holder.NOBODY) c.bad.removeIf(b -> b.startsWith("out of reach"));
            c.loose();
            if (who != Castles.Holder.NOBODY) c.dark();
            if (n % 4 == 0) {
                CastleGrounds.Land q = new CastleGrounds.Land(place, l.seed, size, l.cx, l.cz);
                CastleGrounds.chunks(q, s, CastleGrounds.plan(q, s, pal), true);
                if (!q.m.equals(l.m) || !new java.util.HashSet<>(q.beings).equals(new java.util.HashSet<>(l.beings))) c.bad.add("another chunk order gives another castle");
            }
            deep = Math.max(deep, p.report.deepest());
            if (p.report.deepest() > 13) c.bad.add("a wall stands " + p.report.deepest() + " blocks below its yard");
            if (p.gate().end() == null) c.bad.add("no way to the road");
            if (place != Castles.Place.CRAG) steep = Math.max(steep, p.steepest);
            tops += c.darkTops;
            if (all || !c.bad.isEmpty()) out.printf("%s: %.0f ms, stage %d, way %.2f, dark tops %d %s%n", id, ms, p.stage, p.steepest, c.darkTops, c.bad);
            if (!c.bad.isEmpty()) wrong++;
            for (String b : c.bad) kinds.merge(b.replaceAll("[:,(].*", "").replaceAll("\\d+", "#"), 1, Integer::sum);
        }
        out.printf("%d castles on made-up ground, %d without room, %d smaller than asked, %d with something wrong %s%n", n, none, small, wrong, kinds);
        out.printf("planned in %.0f ms on average, %.0f ms at most; walls at most %d blocks below their yard; ways at most 1 in %.1f (crags left out); %d dark spots on tops where nobody walks%n", total / Math.max(1, n - none), slowest, deep, 1 / Math.max(0.01, steep), tops);
        System.exit(wrong + none > 0 ? 1 : 0);
    }
}
