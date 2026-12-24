package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.lang.reflect.Field;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Self-checking test of the roads to the monasteries (run its main, with a folder to play in): on the made-up hills of
 * {@link MonasteriesCheck} every monastery that can be reached over land has one, from the settlement it belongs to; it is the
 * same whoever asks and in whatever order; and it ends where the monastery's own way begins. One that no road leads to has
 * a landing. An abbey is looked for until there is one, and one is told that nothing found room, to see what stands there then.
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
        SettlementListCheck.blocks();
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

        int with = 0, sea = 0, from = 0, near = 0, ends = 0, stand = 0, found = 0, points = 0, paths = 0, big = 0, clear = 0, bare = 0, line = 0, ways = 0, on = 0, far = 0, boats = 0, lost = 0, unlike = 0, last = 0;
        List<Monasteries.Monastery> list = Monasteries.in(3000 - R, 3000 - R, R - 3000, R - 3000);
        for (Monasteries.Monastery m : list) {
            SettlementIndex.Placed to = MonasteryRoads.to(m);
            RoadNetwork.PlacedLink mine = null;
            if (to != null) for (RoadNetwork.PlacedLink p : ours(RoadNetwork.linksOf(to.s()))) if (MonasteryRoads.monastery(p.l().b).id() == m.id()) mine = p;
            if (MonasteryRoads.leads(m) != (mine != null)) unlike++;
            if (mine == null) {
                sea++;
                Monasteries.Site s = Monasteries.onGround(m);
                if (s != null && s.landing() && !s.road().reached()) boats++;
                else if (s != null) lost++;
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
            if (with > 40) continue;
            // where it stands
            Monasteries.Site s = Monasteries.onGround(m);
            RoadNetwork.Link g = RoadNetwork.standing(listed(l, to), false, true);
            double ex = g.pbx + to.shiftX(), ez = g.pbz;
            if (s == null || !s.road().reached()) {
                if (RoadNetwork.gone(g)) bare++;
                else far++;
                continue;
            }
            stand++;
            if (Math.hypot(ex - s.gate().x(), ez - s.gate().z()) < 28) ends++;
            int at = s.ground().at((int) ex, (int) ez);
            if (at < 0 || s.ground().use()[at] != 2) clear++;
            if (stand > 6 && (stand > 30 || walkers > 13 || height(s.x(), s.z()) - height(s.road().x(), s.road().z()) < 4)) continue;   // (more of those that lie above their road)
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
                if (b.met) walks(tile, l.key, s, b);
                if (b.met) on++;
                if (b.met && Math.hypot(b.walk[0][b.walk[0].length - 1] + q.shift() - ex, b.walk[1][b.walk[1].length - 1] - ez) < 12) last++;
                else System.out.println("     not met: " + s.place() + " " + s.size() + ", gate " + b.plan.gate() + ", road ends " + ex + " " + ez);
            }
        }
        check(with + " of " + list.size() + " monasteries have a road, " + sea + " lie over the sea", with > 0.6 * list.size());
        check("and their settlement knows of each, " + unlike + " not", unlike == 0);
        check("from a settlement with roads, " + near + " of them from the nearest", from == with);
        check(paths + " are footpaths, those to abbeys country roads", big == with);
        check("every place along it knows the road, " + found + " of " + points, found == points);
        check("where one stands the road ends before its gate, " + ends + " of " + stand, ends == stand && stand > 0);
        check("outside its walls, " + clear, clear >= stand - 1);
        check("where none stands there is no road, " + bare, far == 0);
        check("the ground carries the last stretch, " + line + " of " + Math.min(6, stand), line >= Math.min(6, stand) - 1);
        check("the monastery's way comes to it, " + on + " of " + ways, on >= ways - 1 && ways > 0);
        check("where the road ends, not to a bend before that, " + last + " of " + on, last >= on - 1);
        check("somebody who walks it comes to the gate, " + there + " of " + walkers + ", and home again, " + back, walkers > 0 && there == walkers && back == walkers);
        System.out.println("steps on the ways: " + above + " of " + walkers + " gates lie 3 blocks and more above the road; " + stepped + " ways have a step of a whole block up, " + steps + " in all");
        check("nothing stands in the way or is too high to jump, " + walls + " times it is", walls == 0);

        check(boats + " of the " + sea + " without a road have a landing, the others no place", lost == 0);

        once();

        // an abbey: its country road, and the way from its gate to that
        int abbeys = 0, broad = 0, laid = 0, joined = 0;
        for (int q = 0; q < 49 && joined < 2; q++) {
            int x0 = (q % 7 - 3) * 32768, z0 = (q / 7 - 3) * 32768;
            for (Monasteries.Monastery m : Monasteries.in(x0, z0, x0 + 32768, z0 + 32768)) {
                if (m.ruin() || m.size() < 4 || !MonasteryRoads.leads(m) || joined > 1) continue;
                Monasteries.Site s = Monasteries.onGround(m);
                if (s == null || !s.road().reached()) continue;
                abbeys++;
                SettlementIndex.Placed to = MonasteryRoads.to(m);
                RoadNetwork.Link l = null;
                for (RoadNetwork.Link o : MonasteryRoads.of(to.s())) if (MonasteryRoads.monastery(o.b).id() == m.id()) l = o;
                if (l == null) continue;
                if (l.cls == RoadNetwork.ROAD && l.width == 3) broad++;
                RoadTile tile = end(l, to);
                boolean got = false;
                for (RoadTile.Pass p : tile.passes) got |= p.link().key == l.key && p.out.edge < 0 && p.line != null;
                if (got) laid++;
                boolean met = false;
                String gate = "";
                for (Monasteries.Standing o : Monasteries.standing(s.x(), s.z(), 0)) if (o.site().of().id() == m.id()) {
                    MonasteryStand b = MonasteryStand.of(o);
                    met = b != null && b.met;
                    gate = b == null ? "none" : b.plan.size + " " + b.plan.gate();
                }
                if (met) joined++;
                System.out.println("     abbey " + s.place() + " " + s.size() + " at " + s.x() + " " + s.z() + ": road " + (got ? "laid" : "not laid " + tile.notes) + ", " + (met ? "met" : "not met") + ", built " + gate);
            }
        }
        check(abbeys + " abbeys, each at the end of a country road; laid to " + laid + ", met by the way from the gate of " + joined, abbeys > 0 && broad == abbeys && laid > 0 && joined > 0);

        // where the ground carries none after all
        SettlementIndex.clear();
        list = Monasteries.in(3000 - R, 3000 - R, R - 3000, R - 3000);   // (nothing is known of them before the list is asked for)
        int told = 0, left = 0, laid2 = 0, named = 0;
        for (Monasteries.Monastery m : list) {
            if (told > 3 || !MonasteryRoads.leads(m)) continue;
            Monasteries.none(m);
            told++;
            SettlementIndex.Placed to = MonasteryRoads.to(m);
            for (RoadNetwork.Link l : MonasteryRoads.of(to.s())) {
                if (MonasteryRoads.monastery(l.b).id() != m.id()) continue;
                if (RoadNetwork.gone(l) && RoadNetwork.linksOf(to.s()).stream().noneMatch(p -> p.l().key == l.key)) left++;
                // (both ends, and the middle)
                int T = Terrain.size(), k = l.xs.length / 2;
                for (double[] q : new double[][]{{l.pax, l.paz}, {l.xs[k], l.zs[k]}, {l.pbx, l.pbz}})
                    for (RoadTile.Pass p : RoadTile.tile(Math.floorDiv((int) Math.floor(q[0] + to.shiftX()), T) * T, Math.floorDiv((int) Math.floor(q[1]), T) * T).passes) if (p.link().key == l.key) laid2++;
                if (Sights.name(Sights.id(m)) != null) named++;
            }
        }
        check("where nothing has room for " + told + " the town knows of no road, " + left + "; tiles with one of them " + laid2 + ", maps with their names " + named, told > 0 && left == told && laid2 == 0 && named == 0);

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
        for (Monasteries.Monastery m : Monasteries.in(3000 - R, 3000 - R, R - 3000, R - 3000)) {
            SettlementIndex.Placed to = MonasteryRoads.to(m);
            if (to != null) for (RoadNetwork.PlacedLink p : ours(RoadNetwork.linksOf(to.s()))) {
                RoadNetwork.asKnown(p.l());
                keys.add(p.l().key);
            }
        }
        check("maps may ask for each, " + keys.size(), !keys.isEmpty());
        // castles, if the world has any
        int keeps = Castles.in(-R, -R, R, R).size(), up = 0, stood = 0;
        for (SettlementIndex.Placed p : SettlementIndex.in(3000 - R, 3000 - R, R - 3000, R - 3000)) if (p.shiftX() == 0) up += RoadNetwork.linksOf(p.s()).stream().anyMatch(l -> CastleRoads.is(l.l().b)) ? 1 : 0;
        for (int[] q : squares) if ((q[0] / SIDE + q[1] / SIDE) % 5 == 0) for (RoadNetwork.PlacedLink p : RoadNetwork.onGround(q[0], q[1], q[0] + 256, q[1] + 256, 60)) stood += CastleRoads.is(p.l().b) ? 1 : 0;
        System.out.println("castles " + (Castles.enabled() ? "on" : "off") + ": " + keeps + " listed, " + up + " towns with a road to one, " + stood + " of these on the ground");
        check("the switch decides about them", Castles.enabled() ? keeps > 0 : keeps + up + stood == 0 && !Sights.castles() && Sights.in(-R, -R, R, R).stream().noneMatch(id -> Sights.castle(id) != null));
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /**
     * In a larger part of the country: every town knows its road, and once, wherever that begins; so does whoever asks for the
     * squares round it. Their lists hold the road of a square in which only the town lies too, and that one is no second road.
     */
    private static void once() {
        final int S = 1024;
        long until = System.nanoTime() + 100_000_000_000L;
        int all = 0, asked = 0, beyond = 0, lacks = 0, twice = 0, round = 0, alone = 0, ground = 0, tried = 0, streets = 0, planned = 0;
        for (int q = 0; q < 49 && System.nanoTime() < until; q++) {
            int x0 = (q % 7 - 3) * 32768, z0 = (q / 7 - 3) * 32768;
            for (Monasteries.Monastery m : Monasteries.in(x0, z0, x0 + 32768, z0 + 32768)) {
                if (!MonasteryRoads.leads(m)) continue;
                SettlementIndex.Settlement s = MonasteryRoads.to(m).s();
                all++;
                RoadNetwork.Link l = null;
                for (RoadNetwork.Link o : MonasteryRoads.of(s)) if (MonasteryRoads.monastery(o.b).id() == m.id()) l = o;
                if (l == null) {
                    lacks++;
                    continue;
                }
                long key = l.key;
                boolean near = meets(l, Math.floorDiv(s.x(), S) * S, Math.floorDiv(s.z(), S) * S, S);
                if (!near) beyond++;
                if (near ? all > 40 : beyond > 12) continue;   // (the rest is only counted)
                asked++;
                if (RoadNetwork.linksOf(s).stream().filter(p -> p.l().key == key).count() != 1) twice++;
                int sx = Math.floorDiv(s.x(), S) * S, sz = Math.floorDiv(s.z(), S) * S;
                if (times(RoadNetwork.linksIn(sx - S, sz - S, sx + 2 * S, sz + 2 * S, 0), l) != (meets(l, sx - S, sz - S, 3 * S) ? 1 : 0)) round++;
                if (near) continue;
                // the square in which only the town lies, and the one beside it in which the road begins
                int bx = Math.floorDiv((int) Math.floor(l.pax), S) * S, bz = Math.floorDiv((int) Math.floor(l.paz), S) * S;
                if (times(RoadNetwork.linksIn(sx, sz, sx + S, sz + S, 0), l) != 0 || times(RoadNetwork.linksIn(bx, bz, bx + S, bz + S, 0), l) != 1) alone++;
                if (tried++ >= 3) continue;
                if (times(RoadNetwork.onGround(sx - S, sz - S, sx + 2 * S, sz + 2 * S, 0), l) != 1) ground++;
                SettlementIndex.Placed at = SettlementIndex.onGround(new SettlementIndex.Placed(s, 0));
                SettlementPlan plan = at == null ? null : SettlementPlanner.plan(at.s());
                if (plan == null || plan.rejected) continue;
                planned++;
                if (plan.streets.stream().anyMatch(k -> k.link() == key)) streets++;
                else System.out.println("     no street to the road: " + s.livelihood() + " at " + at.s().x() + " " + at.s().z() + ", monastery " + m.x() + " " + m.z() + " " + plan.notes);
            }
        }
        check(all + " roads: every town knows its own, " + lacks + " not; " + beyond + " begin outside the square of the town's middle", lacks == 0 && beyond > 0);
        check("each once in the town's list, " + asked + " asked, " + twice + " not", twice == 0);
        check("each once in the squares round the town, " + round + " not; beside the town's own square, " + alone + " not", round == 0 && alone == 0);
        check("once for the tiles there, " + ground + " not; streets of " + streets + " of " + planned + " towns lead to it", ground == 0 && planned > 0 && streets == planned);
    }

    private static int walkers, there, back, above, stepped, steps, walls;

    /** The height one stands at in a column that somebody comes to at {@code y}; NaN when there is no room for him. */
    static double level(LightStandCheck.Built w, int x, int z, double y) {
        for (int k = (int) Math.floor(y) + 2; k > y - 6; k--) {
            double top = top(w, x, k, z);
            if (Double.isNaN(top) || top > 1 || top(w, x, k + 1, z) == top(w, x, k + 1, z) || top(w, x, k + 2, z) == top(w, x, k + 2, z)) continue;
            return k + top;
        }
        return Double.NaN;
    }

    /** How high a block reaches for one who walks; NaN when he walks through it. */
    private static double top(LightStandCheck.Built w, int x, int y, int z) {
        var s = w.put.get(net.minecraft.core.BlockPos.asLong(x, y, z));
        if (s == null) return y < height(x, z) ? 1 : Double.NaN;
        if (s.getBlock() instanceof net.minecraft.world.level.block.DoorBlock || s.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock) return Double.NaN;
        var v = s.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO);
        return v.isEmpty() ? Double.NaN : v.max(net.minecraft.core.Direction.Axis.Y);
    }

    /** Where somebody came to: the height, the full steps up on the way (the fewest there can be), and the columns he crossed. */
    record Went(double y, int full, List<int[]> over) {
    }

    /** The way on foot from a place to another no farther off than {@code far}, as the game looks for one: up a block at most, down three, round what stands in between. Null when there is none. */
    static Went go(LightStandCheck.Built w, double x, double z, double y, double tx, double tz, int far) {
        final int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z), gx = (int) Math.floor(tx), gz = (int) Math.floor(tz), n = 2 * far + 1;
        double[] cost = new double[n * n], up = new double[n * n];
        int[] from = new int[n * n], full = new int[n * n];
        java.util.Arrays.fill(cost, Double.POSITIVE_INFINITY);
        java.util.PriorityQueue<double[]> q = new java.util.PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        int start = far * n + far;
        cost[start] = 0;
        up[start] = y;
        from[start] = -1;
        q.add(new double[]{0, start});
        while (!q.isEmpty()) {
            double[] c = q.poll();
            int k = (int) c[1], i = k / n, j = k % n, cx = x0 + j - far, cz = z0 + i - far;
            if (c[0] > cost[k]) continue;
            if (Math.abs(cx - gx) + Math.abs(cz - gz) <= 1) {
                List<int[]> over = new ArrayList<>();
                for (int a = k; a >= 0; a = from[a]) over.add(new int[]{x0 + a % n - far, z0 + a / n - far});
                return new Went(up[k], full[k], over);
            }
            for (int d = 0; d < 4; d++) {
                int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0), nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (ni < 0 || nj < 0 || ni >= n || nj >= n) continue;
                double h = level(w, x0 + nj - far, z0 + ni - far, up[k]);
                if (Double.isNaN(h) || h - up[k] > 1.01 || up[k] - h > 3) continue;
                boolean step = h - up[k] > 0.6;
                double v = c[0] + (step ? 6 : 1);
                int o = ni * n + nj;
                if (v >= cost[o]) continue;
                cost[o] = v;
                up[o] = h;
                full[o] = full[k] + (step ? 1 : 0);
                from[o] = k;
                q.add(new double[]{v, o});
            }
        }
        return null;
    }

    /** Somebody comes along the finished road from 90 blocks off, block by block to where the travellers are sent next, up to the gate; and goes home again. */
    private static void walks(RoadTile tile, long key, Monasteries.Site s, MonasteryStand b) throws ReflectiveOperationException {
        Field u = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        u.setAccessible(true);
        Entity e = (Entity) u.getType().getMethod("allocateInstance", Class.class).invoke(u.get(null), Villager.class);
        Field at = Entity.class.getDeclaredField("position");
        at.setAccessible(true);
        at.set(e, Vec3.ZERO);
        for (RoadTile.Pass p : tile.passes) {
            if (p.link().key != key || p.line == null || p.line.length() < 60) continue;
            int i = p.line.n - 1;
            while (i > 0 && p.line.length() - p.line.s[i] < 90) i--;
            walkers++;
            double x = p.line.x[i], z = p.line.z[i], x0 = x, z0 = z;
            MonasteryPlan.Gate g = b.plan.gate();
            LightStandCheck.Built w = LightStandCheck.draw(MonasteryRoadsCheck::height, g.x(), g.z(), 130, 1, (sink, cx, cz) -> {
                if (cx << 4 >= tile.x0 && cz << 4 >= tile.z0 && cx << 4 < tile.x0 + Terrain.size() && cz << 4 < tile.z0 + Terrain.size()) tile.draw(sink, cx, cz);
                MonasteryStand.draw(MonasteryStand.near(cx, cz), sink, cx, cz);
            });
            double y = level(w, (int) Math.floor(x), (int) Math.floor(z), p.line.y == null ? height((int) x, (int) z) : p.line.y[i]), low = y, high = y;
            int full = 0;
            for (boolean to : new boolean[]{true, false}) {
                Travellers.Trip t = new Travellers.Trip(e, p.link(), p.pl.shiftX(), to, "walker");
                double off = 0;
                int n = 0;
                while (n++ < 400 && Math.hypot(x - (to ? t.destX() : x0), z - (to ? t.destZ() : z0)) >= (to ? t.arriveRadius() : 14)) {
                    Vec3 q = Travellers.nextTarget(t, x, z, 10);
                    if (Math.hypot(q.x - x, q.z - z) < 0.01) break;
                    // as the game has him go there: round what stands in between
                    Went o = go(w, x, z, y, q.x, q.z, 12 + (int) Math.max(Math.abs(q.x - x), Math.abs(q.z - z)));
                    if (o == null) {
                        walls++;
                        System.out.println("     no way on from " + (int) Math.floor(x) + " " + (int) y + " " + (int) Math.floor(z) + " to " + (int) Math.floor(q.x) + " " + (int) Math.floor(q.z) + ", " + s.place() + " at " + s.x() + " " + s.z() + ", gate " + g.x() + " " + g.z());
                    }
                    if (to && o != null) full += o.full;
                    double h = o != null ? o.y : level(w, (int) Math.floor(q.x), (int) Math.floor(q.z), y);
                    if (!Double.isNaN(h)) y = h;
                    x = q.x;
                    z = q.z;
                    if (to) high = y;
                    if (o != null) for (int[] c : o.over) if (b.takes(c[0], c[1]) && Math.hypot(c[0] - g.x(), c[1] - g.z()) > 6) off++;
                }
                boolean ok = n < 400 && off == 0 && (!to || Math.hypot(x - g.x(), z - g.z()) < 8);
                if (ok && to) there++;
                if (ok && !to) back++;
                if (!ok) System.out.println("     a traveller does not get " + (to ? "to the gate" : "home") + ": " + s.place() + " at " + s.x() + " " + s.z() + ", " + n + " steps, now " + (int) x + " " + (int) z + ", gate " + g.x() + " " + g.z() + ", in walls and fields " + (int) off);
            }
            if (high - low >= 3) above++;
            if (full > 0) stepped++;
            steps += full;
            return;
        }
    }

    private static long times(List<RoadNetwork.PlacedLink> l, RoadNetwork.Link k) {
        return l.stream().filter(p -> p.l().key == k.key && p.shiftX() == 0).count();
    }

    private static boolean meets(RoadNetwork.Link l, int x, int z, int side) {
        return l.maxX >= x && l.minX < x + side && l.maxZ >= z && l.minZ < z + side;
    }

    /** The tile in which a road ends at the monastery. */
    private static RoadTile end(RoadNetwork.Link l, SettlementIndex.Placed to) {
        RoadNetwork.Link g = RoadNetwork.standing(l, false, true);
        int T = Terrain.size();
        return RoadTile.tile(Math.floorDiv((int) Math.floor(g.pbx + to.shiftX()), T) * T, Math.floorDiv((int) Math.floor(g.pbz), T) * T);
    }

    /** The link as listed (linksOf may have led its other end to where the settlement stands). */
    private static RoadNetwork.Link listed(RoadNetwork.Link l, SettlementIndex.Placed to) {
        for (RoadNetwork.Link o : MonasteryRoads.of(to.s())) if (o.key == l.key) return o;
        return l;
    }
}
