package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/**
 * Self-checking test of the monasteries as they are built (run its main, with a folder to play in; a number as the second
 * argument: how many): on the made-up hills of {@link MonasteriesCheck} each stands the same whatever order the chunks are
 * made in, within its ground, on dry land, and one gets from the way outside through the gate to the church; from the
 * landing too, where no road leads to it: three of those are looked for on the same hills with the sea so much higher that
 * they are islands.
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
        SettlementListCheck.blocks();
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
        int n = 0, gone = 0, outside = 0, small = 0, open = 0, boats = 0, land = 0, edge = 0, fields = 0;
        long blocks = 0, spent = 0, worst = 0;
        boolean same = true, dry = true, inside = true, map = true, clear = true, drawn = true;
        Map<Long, TownMap> plans = new java.util.HashMap<>();
        Map<String, Integer> forms = new TreeMap<>();
        int alone = 0, dropped = 0;
        for (int k = -4; k < 36; k++) {   // (four regions of the hills, then up to 36 of the islands)
            if (k == 0) {
                MonasteriesCheck.flood = 400;
                MonasteriesCheck.world();
                SettlementIndex.open(null, null);
            }
            if (k >= 0 && boats >= 3) break;
            int x0 = (k < 0 ? (k >> 1 & 1) - 1 : k % 6 - 3) * R, z0 = (k < 0 ? (k & 1) - 1 : k / 6 - 3) * R;
            for (Monasteries.Monastery m : Monasteries.in(x0, z0, x0 + R, z0 + R)) {
                boolean boat = !MonasteryRoads.leads(m);
                if (k < 0 ? boat || n + gone >= most : !boat || boats >= 3) continue;
                Monasteries.Site s = Monasteries.onGround(m);
                if (boat) alone++;
                if (s == null) {
                    if (boat) dropped++;
                    continue;
                }
                if (boat) boats++;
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
                    if (boat) System.out.println("     no way down to a landing: " + s.place() + " " + s.size() + " at " + s.x() + " " + s.z() + ", landing " + s.landX() + " " + s.landZ());
                    map &= Monasteries.peek(m) == null;
                    continue;
                }
                n++;
                blocks += a.put.size();
                List<BuildingSite> built = new java.util.ArrayList<>(b.plan.sites);
                if (b.pier != null) built.add(b.pier);
                TownMap p = b.plan.map(built);
                plans.put(Sights.id(m), p);
                drawn &= p.buildings().size() == built.size() && p.x() == s.x() && p.z() == s.z();
                for (byte v : p.ground().cells()) if (v == TownMap.Ground.WALL.ordinal()) edge++;
                for (byte v : p.land().cells()) if (v != 0) fields++;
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
                if (boat) {
                    int[] d = b.pier == null ? null : LightStand.door(b.pier);
                    if (d != null && walk(a, b.plan.gate(), s, d)) land++;
                    else System.out.println("     does not get to the landing: " + s.place() + " " + b.plan.form + " " + b.plan.size + " at " + s.x() + " " + s.z() + ", gate " + b.plan.gate() + ", landing " + (d == null ? "none" : d[0] + " " + d[1]));
                }
                if (boat ? walk(a, b.plan.gate(), s, null) : passes(a, b.plan.gate(), s)) open++;
                else System.out.println("     shut: " + s.place() + " " + b.plan.form + " " + b.plan.size + " at " + s.x() + " " + s.z() + ", gate " + b.plan.gate());
            }
        }
        check(n + " of " + (n + gone) + " monasteries that have a place are built, " + small + " smaller than their ground allows: " + forms, n > 0 && gone == 0);
        check("the same blocks in another order of the chunks, " + blocks / Math.max(1, n) + " each", same && blocks > 1000L * n);
        check("no chunk looks into another, " + outside, outside == 0);
        check("on dry land", dry);
        check("within their ground", inside);
        check("where there was no room the map shows none", map);
        check("plants keep off, trees a little farther", clear);
        check(open + " of " + n + " can be walked into from outside", open == n);
        check(land + " of " + boats + " on islands without a road have a landing one can walk down to; " + dropped + " of " + alone + " had no shore for one and are left out", boats > 0 && land >= boats - 1);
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
        return walk(w, g, s, 30, null);
    }

    /** Whether one gets from the gate to a column (null: only through the gate). */
    private static boolean walk(LightStandCheck.Built w, MonasteryPlan.Gate g, Monasteries.Site s, int[] to) {
        return walk(w, g, s, to == null ? 4 : -1, to);
    }

    private static boolean walk(LightStandCheck.Built w, MonasteryPlan.Gate g, Monasteries.Site s, int before, int[] to) {
        if (g == null) return false;
        final int wide = to == null ? 60 : 400;
        java.util.ArrayDeque<BlockPos> q = new java.util.ArrayDeque<>();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        for (int y = g.y() + 6; y > g.y() - 6 && q.isEmpty(); y--) if (stands(w, g.x(), y, g.z())) q.add(new BlockPos(g.x(), y, g.z()));
        seen.addAll(q);
        boolean in = false, out = false;
        while (!q.isEmpty() && !(in && out)) {
            BlockPos p = q.poll();
            int ahead = (p.getX() - g.x()) * g.out().getStepX() + (p.getZ() - g.z()) * g.out().getStepZ();
            in |= ahead <= -8;
            out |= to == null ? ahead >= before : Math.abs(p.getX() - to[0]) + Math.abs(p.getZ() - to[1]) < 2;
            if (Math.abs(ahead) > (to == null ? 34 : 400) || Math.abs(p.getX() - g.x()) > wide || Math.abs(p.getZ() - g.z()) > wide || Math.max(Math.abs(p.getX() - s.x()), Math.abs(p.getZ() - s.z())) > s.radius() + 66) continue;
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
        if (y <= HeightConverter.seaLevel()) return false;   // (in the water)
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
