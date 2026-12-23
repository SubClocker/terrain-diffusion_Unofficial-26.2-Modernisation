package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;

/**
 * Self-checking test of the roads to the monasteries (run its main, with a folder to play in): on the made-up hills of
 * {@link MonasteriesCheck} every monastery that can be reached over land has one, from the settlement it belongs to; it is the
 * same whoever asks and in whatever order; and it ends where the monastery's own way begins.
 */
public class MonasteryRoadsCheck {
    private static final int SCALE = 8, SIDE = 2048, R = 14 * SIDE;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static int height(int x, int z) {
        double m = MonasteriesCheck.ground((z + 0.5) / SCALE, (x + 0.5) / SCALE);
        return HeightConverter.seaLevel() + (int) Math.floor(m / (30.0 / SCALE) + (m > 0 ? 1 : 0));
    }

    private static String says(RoadNetwork.PlacedLink p) {
        RoadNetwork.Link l = p.l();
        return l.a.id() + " " + l.b.id() + " " + p.shiftX() + " " + l.bShift + " " + l.cls + " " + l.width + " " + Arrays.hashCode(l.xs) + " " + Arrays.hashCode(l.zs);
    }

    private static List<RoadNetwork.PlacedLink> ours(List<RoadNetwork.PlacedLink> l) {
        l.removeIf(p -> !MonasteryRoads.is(p.l().b));
        return l;
    }

    /** The roads of all squares of the country by their key. */
    private static Map<Long, String> all(List<int[]> squares) {
        Map<Long, String> m = new HashMap<>();
        for (int[] q : squares) for (RoadNetwork.PlacedLink p : ours(RoadNetwork.linksIn(q[0], q[1], q[0] + SIDE, q[1] + SIDE, 60))) {
            String s = says(p), o = m.put(p.l().key, s);
            if (o != null && !o.equals(s)) m.put(p.l().key, "two answers");
        }
        return m;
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

        // the time of a question, with the list of the settlements there already
        SettlementIndex.in(-2 * R, -2 * R, 2 * R, 2 * R);
        List<int[]> squares = new ArrayList<>();
        for (int z = -R; z < R; z += SIDE) for (int x = -R; x < R; x += SIDE) squares.add(new int[]{x, z});
        long t = System.nanoTime();
        Map<Long, String> first = all(squares);
        double once = (System.nanoTime() - t) / 1e6 / squares.size();
        t = System.nanoTime();
        all(squares);
        System.out.printf("%d roads; %.1f ms for a square of 2048 blocks the first time, all roads and the monasteries included, %.3f ms later%n", first.size(), once, (System.nanoTime() - t) / 1e6 / squares.size());

        boolean same = true;
        for (int o = 1; o < 3; o++) {
            Collections.shuffle(squares, new Random(o));
            SettlementIndex.clear();
            if (o == 2) for (int q = 0; q < 20; q++) Monasteries.in(squares.get(q)[0], squares.get(q)[1], squares.get(q)[0] + 9000, squares.get(q)[1] + 200);
            same &= all(squares).equals(first);
        }
        check("asked in other orders: the same " + first.size(), same && first.size() > 5);

        int with = 0, sea = 0, from = 0, near = 0, ends = 0, stand = 0, found = 0, points = 0, paths = 0, big = 0, clear = 0, bare = 0, line = 0, ways = 0, on = 0, far = 0;
        List<Monasteries.Monastery> list = Monasteries.in(3000 - R, 3000 - R, R - 3000, R - 3000);
        for (Monasteries.Monastery m : list) {
            SettlementIndex.Placed to = MonasteryRoads.to(m);
            RoadNetwork.PlacedLink mine = null;
            if (to != null) for (RoadNetwork.PlacedLink p : ours(RoadNetwork.linksOf(to.s()))) if (MonasteryRoads.monastery(p.l().b).id() == m.id()) mine = p;
            if (mine == null) {
                sea++;
                continue;
            }
            with++;
            if (mine.l().a.id() == to.s().id() && Math.hypot(mine.l().b.x() + mine.l().bShift - mine.l().a.x() - m.x() + to.x(), mine.l().b.z() - m.z()) < 1) from++;
            if (to.s().id() == m.near().s().id()) near++;
            if (mine.l().cls == RoadNetwork.PATH) paths++;
            if ((mine.l().cls == RoadNetwork.ROAD) == (m.size() > 3 && !m.ruin())) big++;
            // every square it runs through names it
            RoadNetwork.Link l = mine.l();
            for (int i = 0; i < l.xs.length; i++) {
                points++;
                int x = (int) Math.floor(l.xs[i]) + to.shiftX(), z = (int) Math.floor(l.zs[i]);
                for (RoadNetwork.PlacedLink p : RoadNetwork.linksIn(x, z, x + 1, z + 1, 40)) if (p.l().key == l.key) {
                    found++;
                    break;
                }
            }
            if (with > 14) continue;
            // where it stands
            Monasteries.Site s = Monasteries.onGround(m);
            RoadNetwork.Link g = RoadNetwork.standing(listed(l, to), false, true);
            double ex = g.pbx + to.shiftX(), ez = g.pbz;
            if (s == null || !s.road().reached()) {
                if (g.bareB) bare++;
                else far++;
                continue;
            }
            stand++;
            if (Math.hypot(ex - s.road().x(), ez - s.road().z()) < 60) ends++;
            int at = s.ground().at((int) ex, (int) ez);
            if (at < 0 || s.ground().use()[at] != 2) clear++;
            if (stand > 6) continue;
            // the finished road and the way that comes to meet it
            int T = Terrain.size(), tx = Math.floorDiv((int) Math.floor(ex), T) * T, tz = Math.floorDiv((int) Math.floor(ez), T) * T;
            RoadTile tile = RoadTile.tile(tx, tz);
            boolean got = false;
            for (RoadTile.Pass p : tile.passes) if (p.link().key == l.key && p.out.edge < 0 && p.line != null) got = true;
            if (got) line++;
            else {
                System.out.println("     no road at the end: " + s.place() + " " + s.size() + " at " + s.x() + " " + s.z() + ", tile " + tx + " " + tz + " " + tile.notes);
                continue;
            }
            for (Monasteries.Standing q : Monasteries.standing(s.x(), s.z(), 0)) {
                MonasteryStand b = q.site().of().id() == m.id() ? MonasteryStand.of(q) : null;
                if (b == null || b.plan == null) continue;
                ways++;
                if (b.met) on++;
                else System.out.println("     not met: " + s.place() + " " + s.size() + ", gate " + b.plan.gate() + ", road ends " + ex + " " + ez);
            }
        }
        check(with + " of " + list.size() + " monasteries have a road, " + sea + " lie over the sea", with > 0.6 * list.size());
        check("from a settlement with roads, " + near + " of them from the nearest", from == with);
        check(paths + " are footpaths, those to abbeys country roads", big == with);
        check("every place along it knows the road, " + found + " of " + points, found == points);
        check("where one stands the road ends beside it, " + ends + " of " + stand, ends == stand && stand > 0);
        check("outside its walls, " + clear, clear >= stand - 1);
        check("where none stands it ends at a farm, " + bare, far == 0);
        check("the ground carries the last stretch, " + line + " of " + Math.min(6, stand), line >= Math.min(6, stand) - 1);
        check("the monastery's way comes to it, " + on + " of " + ways, on >= ways - 1 && ways > 0);

        // a thread that may not wait
        SettlementIndex.clear();
        SettlementIndex.missed();
        List<RoadNetwork.PlacedLink> little = new ArrayList<>();
        Thread th = new Thread(() -> {
            RoadNetwork.missed();
            little.addAll(RoadNetwork.linksIn(0, 0, 4096, 4096, 0));
            if (!RoadNetwork.missed()) little.add(null);
        }, "Render thread");
        th.start();
        th.join();
        check("the render thread is told that something is missing", !little.contains(null));
        Collections.shuffle(squares, new Random(9));
        check("and nothing of it is kept", all(squares).equals(first));
        Set<Long> keys = new HashSet<>();
        for (Monasteries.Monastery m : list) {
            SettlementIndex.Placed to = MonasteryRoads.to(m);
            if (to != null) for (RoadNetwork.PlacedLink p : ours(RoadNetwork.linksOf(to.s()))) {
                RoadNetwork.asKnown(p.l());
                keys.add(p.l().key);
            }
        }
        check("maps may ask for each, " + keys.size(), !keys.isEmpty());
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** The link as listed (linksOf may have led its other end to where the settlement stands). */
    private static RoadNetwork.Link listed(RoadNetwork.Link l, SettlementIndex.Placed to) {
        for (RoadNetwork.Link o : MonasteryRoads.of(to.s())) if (o.key == l.key) return o;
        return l;
    }
}
