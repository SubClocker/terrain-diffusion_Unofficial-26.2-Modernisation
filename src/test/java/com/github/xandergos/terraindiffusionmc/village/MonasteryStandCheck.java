package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;

/**
 * Self-checking test of the monasteries as they are built (run its main, with a folder to play in; a number as the second
 * argument: how many): on the made-up hills of {@link MonasteriesCheck} each stands the same whatever order the chunks are
 * made in, within its ground, on dry land, and one gets from the way outside through the gate to the church.
 */
public class MonasteryStandCheck {
    private static final int SCALE = 8, R = 16 * 256 * SCALE;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    static int height(int x, int z) {
        double m = MonasteriesCheck.ground((z + 0.5) / SCALE, (x + 0.5) / SCALE);
        return HeightConverter.seaLevel() + (int) Math.floor(m / (30.0 / SCALE) + (m > 0 ? 1 : 0));
    }

    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(Path.of(args[0]));
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        java.lang.reflect.Field f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, SCALE);
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        Terrain.source = (x, z, T) -> LightStandCheck.tile(MonasteryStandCheck::height, x, z, T);
        Country.source = (x, z) -> LightStandCheck.sheet(MonasteryStandCheck::height, x, z);
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();
        final int most = args.length > 1 ? Integer.parseInt(args[1]) : 8;

        Path maps = java.nio.file.Files.createTempDirectory("sightmaps");
        TownMap.open(maps);
        int n = 0, gone = 0, outside = 0, small = 0, open = 0, edge = 0, fields = 0;
        long blocks = 0, spent = 0, worst = 0;
        boolean same = true, dry = true, inside = true, map = true, clear = true, drawn = true;
        Map<Long, TownMap> plans = new java.util.HashMap<>();
        Map<String, Integer> forms = new TreeMap<>();
        List<Monasteries.Monastery> list = Monasteries.in(-R, -R, R, R);
        for (Monasteries.Monastery m : list) {
            if (n + gone >= most) break;
            Monasteries.Site s = Monasteries.onGround(m);
            if (s == null) continue;
            LightStandCheck.Built a = null;
            MonasteryStand b = null;
            for (int o = 1; o < 3; o++) {
                MonasteryStand.clear();
                long t = System.nanoTime();
                List<Monasteries.Standing> near = MonasteryStand.near(s.x() >> 4, s.z() >> 4);
                t = System.nanoTime() - t;
                spent += t;
                worst = Math.max(worst, t);
                for (Monasteries.Standing q : near) if (q.site().of().id() == m.id()) b = MonasteryStand.of(q);
                if (b == null || b.plan == null) break;
                LightStandCheck.Built w = LightStandCheck.draw(MonasteryStandCheck::height, s.x(), s.z(), s.radius() + 70, o, (sink, cx, cz) -> MonasteryStand.draw(MonasteryStand.near(cx, cz), sink, cx, cz));
                if (a != null) same &= a.put.equals(w.put);
                a = w;
                outside += w.outside;
            }
            if (a == null) {
                gone++;
                map &= Monasteries.peek(m) == null;
                continue;
            }
            n++;
            blocks += a.put.size();
            if (b.plan.size < s.size()) small++;
            forms.merge(b.plan.form + " " + b.plan.size, 1, Integer::sum);
            for (BuildingSite h : b.plan.sites) {
                for (int c = 0; c < 4; c++) {
                    int x = h.minX() + (c & 1) * (h.sizeX() - 1), z = h.minZ() + (c >> 1) * (h.sizeZ() - 1);
                    dry &= height(x, z) >= HeightConverter.seaLevel() + 1;
                    inside &= Math.hypot(x - s.x(), z - s.z()) <= s.radius() + 8;
                    clear &= MonasteryStand.keepsOff(x, z, false) || !b.plan.takes(x, z);
                }
                clear &= MonasteryStand.keepsOff(h.minX() - 6, h.minZ() + h.sizeZ() / 2, true);
            }
            plans.put(Sights.id(m), b.plan.map());
            // on its map: the houses where they stand, the edge a line, nothing in the sea
            TownMap p = b.plan.map();
            drawn &= p.buildings().size() == b.plan.sites.size() && p.x() == s.x() && p.z() == s.z();
            for (byte v : p.ground().cells()) if (v == TownMap.Ground.WALL.ordinal()) edge++;
            for (byte v : p.land().cells()) if (v != 0) fields++;
            if (passes(a, b.plan.gate(), s)) open++;
            else System.out.println("     shut: " + s.place() + " " + b.plan.form + " " + b.plan.size + " at " + s.x() + " " + s.z() + ", gate " + b.plan.gate());
        }
        check(n + " of " + (n + gone) + " monasteries are built, " + small + " smaller than their ground allows: " + forms, n > 0 && gone <= n / 4);
        check("the same blocks in another order of the chunks, " + blocks / Math.max(1, n) + " each", same && blocks > 1000L * n);
        check("no chunk looks into another, " + outside, outside == 0);
        check("on dry land", dry);
        check("within their ground", inside);
        check("where there was no room the map shows none", map);
        check("plants keep off, trees a little farther", clear);
        check(open + " of " + n + " can be walked into from outside", open == n);
        TownMap.open(null);   // (waits for what is still to be written)
        TownMap.open(maps);
        boolean kept = true;
        for (Map.Entry<Long, TownMap> e : plans.entrySet()) kept &= e.getValue().equals(TownMap.of(e.getKey())) && TownMap.version(e.getKey()) == 1;
        TownMap.open(null);
        LightStandCheck.delete(maps);
        check("their maps are kept as they were planned, " + plans.size(), kept && plans.size() == n);
        check("the maps show their houses, " + edge / Math.max(1, n) + " columns of edge and " + fields * 16 / Math.max(1, n) + " blocks of land each", drawn && edge > 0 && fields > 0);
        System.out.printf("%.2f s to plan one, %.2f s the longest%n", spent / 2e9 / Math.max(1, n + gone), worst / 1e9);
        check(LightStandCheck.broken(), LightStandCheck.whole());
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** Whether one gets on foot from 30 blocks before the gate to 8 blocks behind it. */
    private static boolean passes(LightStandCheck.Built w, MonasteryPlan.Gate g, Monasteries.Site s) {
        if (g == null) return false;
        java.util.ArrayDeque<BlockPos> q = new java.util.ArrayDeque<>();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        for (int y = g.y() + 6; y > g.y() - 6 && q.isEmpty(); y--) if (stands(w, g.x(), y, g.z())) q.add(new BlockPos(g.x(), y, g.z()));
        seen.addAll(q);
        boolean in = false, out = false;
        while (!q.isEmpty() && !(in && out)) {
            BlockPos p = q.poll();
            int ahead = (p.getX() - g.x()) * g.out().getStepX() + (p.getZ() - g.z()) * g.out().getStepZ();
            in |= ahead <= -8;
            out |= ahead >= 30;
            if (Math.abs(ahead) > 34 || Math.abs(p.getX() - g.x()) > 60 || Math.abs(p.getZ() - g.z()) > 60) continue;
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL)
                for (int e = 1; e >= -1; e--) {
                    BlockPos o = p.relative(d).above(e);
                    if (!stands(w, o.getX(), o.getY(), o.getZ())) continue;
                    if (seen.add(o)) q.add(o);
                    break;
                }
        }
        return in && out;
    }

    private static boolean stands(LightStandCheck.Built w, int x, int y, int z) {
        for (int k = 0; k < 2; k++) {
            var s = at(w, x, y + k, z);
            var b = s.getBlock();
            if (!s.getFluidState().isEmpty()) return false;
            if (!s.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() && !(b instanceof net.minecraft.world.level.block.DoorBlock)
                    && !(b instanceof net.minecraft.world.level.block.FenceGateBlock) && !(k == 0 && b instanceof net.minecraft.world.level.block.SlabBlock)) return false;
        }
        var u = at(w, x, y - 1, z);
        return !u.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() && !(u.getBlock() instanceof net.minecraft.world.level.block.FenceBlock)
                && !(u.getBlock() instanceof net.minecraft.world.level.block.WallBlock);
    }

    private static net.minecraft.world.level.block.state.BlockState at(LightStandCheck.Built w, int x, int y, int z) {
        var s = w.put.get(BlockPos.asLong(x, y, z));
        return s != null ? s : y < height(x, z) ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
    }
}
