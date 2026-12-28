package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.world.level.block.Blocks;

/**
 * Self-checking test of the castles as they are built (run its main, with a folder to play in; a number as the second
 * argument: how many): on the made-up hills of {@link MonasteriesCheck} with crags each stands the same whatever order the
 * chunks are made in and whether the town was planned first, on dry land, and a road leads from its town to the way up.
 */
public class CastleStandCheck {
    private static final int SCALE = 8, R = 16 * 256 * SCALE;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(Path.of(args[0]));
        SettlementListCheck.castles(true);
        SettlementListCheck.blocks();
        java.lang.reflect.Field f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, SCALE);
        MonasteriesCheck.crags = 70;
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        Terrain.source = (x, z, T) -> LightStandCheck.tile(MonasteryStandCheck::height, x, z, T);
        Country.source = (x, z) -> LightStandCheck.sheet(MonasteryStandCheck::height, x, z);
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();
        final int most = args.length > 1 ? Integer.parseInt(args[1]) : 6;

        Path maps = java.nio.file.Files.createTempDirectory("sightmaps");
        TownMap.open(maps);
        java.util.Map<Long, TownMap> plans = new java.util.HashMap<>();
        int walls = 0, bare = 0, houses = 0, ditch = 0, moats = 0, crossed = 0;
        int n = 0, gone = 0, outside = 0, towns = 0, links = 0, roads = 0, met = 0, passing = 0, seen = 0;
        long blocks = 0, spent = 0;
        double steep = 0;
        boolean same = true, dry = true, map = true, clear = true, listed = true, once = true;
        for (Castles.Castle c : Castles.in(-R, -R, R, R)) {
            if (n + gone >= most) break;
            Castles.Site s = Castles.onGround(c);
            if (s == null) continue;
            LightStandCheck.Built a = null;
            CastleStand b = null;
            for (int o = 1; o < 3; o++) {
                CastleStand.clear();
                RoadTile.clear();
                RoadNetwork.clear();
                if (o == 2 && c.ofTown()) CastleRoads.decide(c.town().s());
                long t = System.nanoTime();
                List<Castles.Standing> near = CastleStand.near(s.x() >> 4, s.z() >> 4);
                spent += System.nanoTime() - t;
                for (Castles.Standing q : near) if (q.site().of().id() == c.id()) b = CastleStand.of(q);
                if (b == null) break;
                LightStandCheck.Built w = LightStandCheck.draw(MonasteryStandCheck::height, s.x(), s.z(), s.radius() + 70, o, (sink, cx, cz) -> CastleStand.draw(CastleStand.near(cx, cz), sink, cx, cz));
                if (a != null) same &= a.put.equals(w.put);
                a = w;
                outside += w.outside;
            }
            if (a == null) {
                gone++;
                map &= Castles.peek(c) == null;
                System.out.println("     no room: " + s.place() + " " + s.size() + " of " + s.most() + " at " + s.x() + " " + s.z());
                continue;
            }
            n++;
            blocks += a.put.size();
            int took = 0;
            for (int z = s.z() - s.radius(); z <= s.z() + s.radius(); z += 3)
                for (int x = s.x() - s.radius(); x <= s.x() + s.radius(); x += 3) {
                    if (!b.plan.walled(x, z)) continue;
                    took++;
                    dry &= MonasteryStandCheck.height(x, z) >= HeightConverter.seaLevel() + 1;
                    clear &= CastleStand.keepsOff(x, z, false) && CastleStand.keepsOff(x + 5, z, true);
                }
            if (took > 0) seen++;
            // on its map: walls where walls stand, houses within them or barns below
            TownMap chart = b.plan.map();
            plans.put(Sights.id(c), chart);
            houses += chart.buildings().size();
            byte[] g = chart.ground().cells();
            int w = chart.ground().w(), was = ditch;
            boolean toYard = false, toWay = false;
            for (int i = 0; i < g.length; i++) {
                if (g[i] != TownMap.Ground.BRIDGE.ordinal()) continue;
                for (int j : new int[]{i % w > 0 ? i - 1 : i, i % w < w - 1 ? i + 1 : i, Math.max(i - w, i % w), i + w < g.length ? i + w : i}) {
                    toYard |= g[j] == TownMap.Ground.YARD.ordinal();
                    toWay |= g[j] == TownMap.Ground.STREET.ordinal();
                }
            }
            for (int i = 0; i < g.length; i++) {
                if (g[i] == TownMap.Ground.DITCH.ordinal()) ditch++;
                if (g[i] != TownMap.Ground.WALL.ordinal()) continue;
                walls++;
                int x = chart.ground().x() + i % chart.ground().w(), z = chart.ground().z() + i / chart.ground().w(), high = 0;
                for (int y = MonasteryStandCheck.height(x, z) - 6; y < MonasteryStandCheck.height(x, z) + 40; y++) {
                    net.minecraft.world.level.block.state.BlockState q = a.put.get(net.minecraft.core.BlockPos.asLong(x, y, z));
                    if (q != null && !q.isAir()) high++;
                }
                if (high < 3) bare++;
            }
            if (ditch > was) moats++;
            if (toYard && toWay) crossed++;
            // its road
            if (!c.ofTown()) {
                if (b.met) passing++;
                continue;
            }
            towns++;
            int shift = c.town().shiftX();
            RoadNetwork.Link l = CastleRoads.of(c.town().s());
            if (l == null) {
                System.out.println("     no road: " + s.place() + " at " + s.x() + " " + s.z() + ", " + s.road());
                continue;
            }
            links++;
            int in = 0;
            for (RoadNetwork.PlacedLink p : RoadNetwork.linksOf(c.town().s())) if (p.l().key == l.key) in++;
            for (RoadNetwork.PlacedLink p : RoadNetwork.away(c.town().s())) if (p.l().key == l.key) in += 10;
            listed &= in == 1;
            int T = Terrain.size(), tx = Math.floorDiv((int) Math.floor(l.pbx) + shift, T) * T, tz = Math.floorDiv((int) Math.floor(l.pbz), T) * T, had = 0;
            RoadTile tile = RoadTile.tile(tx, tz);
            boolean got = false;
            for (RoadTile.Pass p : tile.passes) if (p.link().key == l.key) {
                had++;
                got |= p.line != null && p.out.edge < 0;
            }
            if (l.cls == RoadNetwork.ROAD) steep = Math.max(steep, steepest(tile, l.key));
            once &= had == 1;
            if (got) roads++;
            else System.out.println("     the road does not get there: " + tile.notes);
            if (b.met) met++;
            else System.out.println("     not met: " + s.place() + ", gate " + b.plan.gate().x() + " " + b.plan.gate().z() + ", end " + java.util.Arrays.toString(b.plan.gate().end()) + ", road " + l.pbx + " " + l.pbz);
        }
        check(n + " of " + (n + gone) + " castles are built", n > 0 && gone <= n / 3);
        check("the same blocks in another order of the chunks, " + blocks / Math.max(1, n) + " each", same && blocks > 800L * n);
        check("no chunk looks into another, " + outside, outside == 0);
        check("walls on dry land, " + seen, dry && seen == n);
        check("where there was no room the map shows none", map);
        check("plants keep off, trees a little farther", clear);
        check(links + " of " + towns + " towns have a road to theirs", links >= towns - 1 && towns > 0);
        check("the plan of the town knows it, the list of roads does not", listed && once);
        check("the ground carries it to the foot of the hill, " + roads, roads >= links - 1);
        check(String.format("no steeper than 1 in 6 where wagons go: 1 in %.1f", 1 / Math.max(1e-6, steep)), steep <= 1 / 6.0 + 0.02);
        check("the way down from the gate comes to it, " + met, met >= roads - 1 && met > 0);
        TownMap.open(null);   // (waits for what is still to be written)
        TownMap.open(maps);
        boolean kept = true;
        for (java.util.Map.Entry<Long, TownMap> e : plans.entrySet()) kept &= e.getValue().equals(TownMap.of(e.getKey())) && TownMap.version(e.getKey()) == e.getValue().version();
        TownMap.open(null);
        LightStandCheck.delete(maps);
        check("their maps are kept as they were planned, " + plans.size(), kept && plans.size() == n);
        check("walls on the map are walls in the world: " + bare + " of " + walls + " columns lower than three blocks; " + houses + " buildings, " + ditch + " columns of ditch", bare <= walls / 50 && walls > 0 && houses >= n);
        check("over a ditch a deck leads from the way up into the yard: " + crossed + " of " + moats, crossed == moats && moats > 0);
        System.out.println("     " + passing + " of " + (n - towns) + " in the empty land lie by a road");
        System.out.printf("%.2f s to plan one with its roads%n", spent / 2e9 / Math.max(1, n + gone));
        check(LightStandCheck.broken(), LightStandCheck.whole());
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** The steepest eight blocks of a road in a tile. */
    private static double steepest(RoadTile tile, long key) {
        double most = 0;
        for (RoadTile.Way w : tile.ways) {
            if (w.pass.link().key != key) continue;
            for (int i = 0, j = 0; i < w.r.n; i++) {
                while (j < w.r.n - 1 && w.r.s[j] - w.r.s[i] < 8) j++;
                if (w.r.s[j] - w.r.s[i] >= 8) most = Math.max(most, Math.abs(w.r.y[j] - w.r.y[i]) / (w.r.s[j] - w.r.s[i]));
            }
        }
        return most;
    }
}
