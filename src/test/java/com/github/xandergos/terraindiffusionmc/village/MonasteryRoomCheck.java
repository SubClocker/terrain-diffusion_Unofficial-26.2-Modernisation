package com.github.xandergos.terraindiffusionmc.village;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Self-checking test (run its main with a game folder; a number as the second argument: how many): what the list calls a
 * monastery either stands, with a church or chapel and a house, or there is no road to it, no signpost, no name and nothing
 * on a map. On the made-up hills of {@link MonasteriesCheck}, asked in four orders: for the map, for the signposts of its
 * settlement, for the road and for the chunks.
 */
public class MonasteryRoomCheck {
    private static final int R = 16 * 256 * 8;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** What is decided about one: where, how large, where its gate is. */
    private static String told(Monasteries.Site s) {
        return s == null ? "none" : s.place() + " " + s.size() + " at " + s.x() + " " + s.z() + " " + s.gate() + " " + s.road() + " " + Arrays.hashCode(s.ground().use());
    }

    private static RoadNetwork.Link link(Monasteries.Monastery m, SettlementIndex.Placed to) {
        for (RoadNetwork.Link l : MonasteryRoads.of(to.s())) if (MonasteryRoads.monastery(l.b).id() == m.id()) return l;
        return null;
    }

    private static RoadTile tile(double x, double z) {
        int T = Terrain.size();
        return RoadTile.tile(Math.floorDiv((int) Math.floor(x), T) * T, Math.floorDiv((int) Math.floor(z), T) * T);
    }

    private static boolean runs(RoadTile t, RoadNetwork.Link l) {
        return t.passes.stream().anyMatch(p -> p.link().key == l.key);
    }

    /** Blocks from where a monastery is listed beyond which nobody asks where it stands: it may stand {@link Monasteries#reach} off, a road tile is as wide, and roads go round its fields. */
    private static final int FROM = 1400;

    /** What is drawn at the end of a road, by what it is. */
    private static int[] drawn(MonasteryStand b, Monasteries.Site s) {
        LightStandCheck.Built w = LightStandCheck.draw((x, z) -> Terrain.tile(Math.floorDiv(x, Terrain.size()) * Terrain.size(), Math.floorDiv(z, Terrain.size()) * Terrain.size()).ground(x, z), s.x(), s.z(), 80, 7, b::draw);
        int[] n = new int[3];   // water, seats, leaves
        for (var q : w.put.values()) {
            String is = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(q.getBlock()).getPath();
            if (is.equals("water") || is.equals("water_cauldron")) n[0]++;
            if (is.endsWith("_stairs") || is.endsWith("_slab")) n[1]++;
            if (is.endsWith("_leaves")) n[2]++;
        }
        return n;
    }

    /** The regions of the hills, from the middle outwards. */
    private static List<int[]> regions() {
        List<int[]> l = new ArrayList<>();
        for (int i = -6; i < 6; i++) for (int j = -6; j < 6; j++) l.add(new int[]{i, j});
        l.sort(java.util.Comparator.comparingDouble(q -> Math.hypot(q[0] + 0.5, q[1] + 0.5)));
        return l;
    }

    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(Path.of(args[0]));
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        final int most = args.length > 1 ? Integer.parseInt(args[1]) : 24;

        int towns = 0, regions = 0, stand = 0, none = 0, ground = 0, unlike = 0, first = 0, church = 0, shrunk = 0;
        int led = 0, ledStand = 0;
        long worst = 0, spent = 0, asked = System.nanoTime();
        List<Monasteries.Monastery> list = new ArrayList<>(), gone = new ArrayList<>();
        java.util.Map<Integer, Integer> sizes = new TreeMap<>();
        MonasterySearch.Room built = MonasterySearch.room;
        boolean[] at = new boolean[1];
        int[] tries = new int[2];
        long[] plans = new long[1];
        MonasterySearch.room = s -> {   // (the first place that is tried, which alone was looked at before)
            Monasteries.Site t = built.in(s);
            at[0] |= t == null;
            // the question before the place is taken has the answer of the plan
            long n = System.nanoTime();
            int r = s.radius() + LoneStand.ROUND;
            Terrain g = Terrain.box(s.x() - r, s.z() - r, 2 * r, 2 * r);
            var pal = LightStand.palette(g, s.of().near().s());
            MonasteryPlan a = MonasteryPlan.room(s, pal, g), b = MonasteryPlan.of(s, pal, g);
            tries[0]++;
            if ((a == null) != (b == null) || a != null && (a.size != b.size || !a.gate().equals(b.gate()))) tries[1]++;
            plans[0] += System.nanoTime() - n;
            return t;
        };
        for (int[] q : regions()) {
            if (list.size() >= most) break;
            regions++;
            towns += SettlementIndex.in(q[1] * R, q[0] * R, q[1] * R + R, q[0] * R + R).size();
            for (Monasteries.Monastery m : Monasteries.in(q[1] * R, q[0] * R, q[1] * R + R, q[0] * R + R)) {
                list.add(m);
                at[0] = false;
                long t = System.nanoTime();
                Monasteries.Site s = Monasteries.onGround(m);
                t = System.nanoTime() - t - plans[0];   // (what this check has worked out for itself)
                plans[0] = 0;
                spent += t;
                worst = Math.max(worst, t);
                if (MonasteryRoads.leads(m)) {
                    led++;
                    if (s != null) ledStand++;
                }
                if (at[0]) first++;
                if (s == null) {
                    none++;
                    gone.add(m);
                    continue;
                }
                stand++;
                sizes.merge(s.gate().size(), 1, Integer::sum);
                if (s.gate().size() < s.size()) shrunk++;
            }
        }
        double all = (System.nanoTime() - asked) / 1e9 / regions;
        MonasterySearch.room = built;
        // how many there are can only be told from many of them
        int[] all150 = {list.size(), stand, towns, led, ledStand};
        int gone150 = regions;
        for (int[] q : regions()) {
            if (gone150-- > 0 || most < 24) continue;   // (a short look at few does not tell)
            if (all150[0] >= 150) break;
            all150[2] += SettlementIndex.in(q[1] * R, q[0] * R, q[1] * R + R, q[0] * R + R).size();
            for (Monasteries.Monastery m : Monasteries.in(q[1] * R, q[0] * R, q[1] * R + R, q[0] * R + R)) {
                boolean on = Monasteries.onGround(m) != null, road = MonasteryRoads.leads(m);
                all150[0]++;
                if (on) all150[1]++;
                if (road) all150[3]++;
                if (road && on) all150[4]++;
            }
        }
        double one = all150[2] / (double) Math.max(1, all150[1]);
        if (most >= 24) check("of " + all150[3] + " a road leads to " + all150[4] + " stand", all150[3] == all150[4] && all150[3] > 100);
        if (most >= 24) check(all150[0] + " listed for " + all150[2] + " settlements; " + all150[1] + " stand, one to " + String.format("%.1f", one) + " settlements", all150[0] >= 150 && one >= 12 && one <= 18);
        System.out.println("     by size " + sizes + ", " + shrunk + " smaller than the pixels promised; at " + first + " the best rated place had no room, " + none + " have none anywhere");
        System.out.printf("     %.2f s to decide one, the longest %.2f s; %.1f s for a region with all in it%n", spent / 1e9 / Math.max(1, list.size()), worst / 1e9, all);

        check("the question for room has the answer of the whole plan, with its size and gate, on all but " + tries[1] + " of " + tries[0] + " places tried", tries[1] == 0 && tries[0] >= list.size() - none);

        // built as it was decided, with the roads laid
        int crossed = 0, met = 0, looked = 0;
        for (Monasteries.Monastery m : list) {
            Monasteries.Site s = Monasteries.peek(m);
            if (s == null) continue;
            MonasteryStand b = MonasteryStand.of(new Monasteries.Standing(s, 0));
            looked++;
            if (b == null) {
                ground++;
                System.out.println("     nothing is built at " + s.place() + " " + s.size() + " at " + s.x() + " " + s.z());
                continue;
            }
            MonasteryPlan.Gate g = b.plan.gate();
            if (g.x() != s.gate().x() || g.z() != s.gate().z() || b.plan.size != s.gate().size()) unlike++;
            boolean holy = false, house = false;
            for (var h : b.plan.sites) switch (h.type()) {
                case CHAPEL, CHURCH, TOWN_CHURCH, MINSTER -> holy = true;
                case HERMITAGE -> {
                    house = true;
                    holy |= h.variant() == 0;   // (cell and chapel in one)
                }
                case CLOISTER -> house = true;
                default -> { }
            }
            if (holy && house) church++;
            else System.out.println("     no church or no house at " + s.x() + " " + s.z() + ": " + b.plan.form + " " + b.plan.size);
            boolean[] road = LoneStand.roads(Terrain.box(s.x() - 100, s.z() - 100, 200, 200));
            int on = 0;
            for (var h : b.plan.sites) for (int z = h.minZ(); z < h.minZ() + h.sizeZ(); z++) for (int x = h.minX(); x < h.minX() + h.sizeX(); x++) {
                int a = x - s.x() + 100, c = z - s.z() + 100;
                if (a >= 0 && c >= 0 && a < 200 && c < 200 && road[c * 200 + a]) on++;
            }
            if (on > 0) crossed++;
            if (s.road().reached() && b.met) met++;
        }
        check("of " + looked + " with a place " + ground + " have nothing built on it", ground == 0);
        check(church + " have a church or chapel and a house", church == looked);
        check("the gate, and so the end of the road, is that of the plan; " + unlike + " have another", unlike == 0);
        check(crossed + " have a road through a house", crossed == 0);
        System.out.println("     the way from the gate comes out on the road at " + met);

        // no trace of one that does not stand
        List<Monasteries.Monastery> no = new ArrayList<>(gone);
        for (Monasteries.Monastery m : list) if (no.size() < 3 && Monasteries.peek(m) != null && MonasteryRoads.leads(m)) {
            Monasteries.none(m);
            no.add(m);
        }
        RoadNetwork.clear();
        RoadTile.clear();
        SettlementPlanner.clearCache();
        Class<?> eye = Class.forName("com.github.xandergos.terraindiffusionmc.explorer.ExplorerSettlements$Eyes");
        Method card = Class.forName("com.github.xandergos.terraindiffusionmc.explorer.ExplorerSettlements").getDeclaredMethod("json", long.class, eye);
        card.setAccessible(true);
        java.lang.reflect.Constructor<?> eyes = eye.getDeclaredConstructor(boolean.class, Set.class, Set.class, String.class);
        eyes.setAccessible(true);
        int maps = 0, roads = 0, known = 0, signs = 0;
        for (Monasteries.Monastery m : no) {
            long id = Sights.id(m);
            if (Sights.name(id) != null || Sights.seen(id, Set.of()) != null || card.invoke(null, id, eyes.newInstance(false, Set.of(), Set.of(id), null)) != null) maps++;
            SettlementIndex.Placed to = MonasteryRoads.leads(m) ? MonasteryRoads.to(m) : null;
            if (to == null) continue;
            RoadNetwork.Link l = link(m, to);
            if (RoadNetwork.linksOf(to.s()).stream().anyMatch(p -> p.l().key == l.key)) known++;
            int k = l.xs.length / 2;
            for (double[] q : new double[][]{{l.pax, l.paz}, {l.xs[k], l.zs[k]}, {l.pbx, l.pbz}}) if (runs(tile(q[0], q[1]), l)) roads++;
            SettlementIndex.Placed p = SettlementIndex.onGround(new SettlementIndex.Placed(to.s(), 0));
            if (p != null && signs(p.s()).contains(SettlementNames.of(MonasteryRoads.end(m)))) signs++;
        }
        check("of " + no.size() + " that do not stand maps name " + maps + ", their settlements know roads to " + known + ", " + roads + " stretches of road are laid, " + signs + " signposts point there", maps + known + roads + signs == 0);

        // one answer, whoever asks first; and nobody names one before it is decided
        List<Monasteries.Monastery> some = list.stream().filter(m -> MonasteryRoads.leads(m)).limit(6).toList();
        List<String> want = null;
        int early = 0, waits = 0, stretches = 0;
        String[] who = {"map", "signposts", "road", "chunks"};
        for (int o = 0; o < who.length; o++) {
            SettlementIndex.clear();
            List<String> now = new ArrayList<>();
            for (Monasteries.Monastery old : some) {
                Monasteries.Monastery m = Monasteries.in(old.x(), old.z(), old.x() + 1, old.z() + 1).get(0);
                SettlementIndex.Placed to = MonasteryRoads.to(m);
                RoadNetwork.Link l = link(m, to);
                if (Sights.name(Sights.id(m)) != null || Sights.seen(Sights.id(m), Set.of()) != null) early++;
                int k = l.xs.length / 2;
                switch (o) {
                    case 0 -> Monasteries.onGround(m);
                    case 1 -> {
                        RoadNetwork.linksOf(to.s());
                        if (Monasteries.decided(m)) waits++;
                    }
                    case 2 -> {
                        RoadTile t = tile(l.xs[k], l.zs[k]);
                        if (Math.max(Math.abs(l.xs[k] - m.x()), Math.abs(l.zs[k] - m.z())) > FROM) {
                            stretches++;
                            if (Monasteries.decided(m)) waits++;
                            if (!runs(t, l)) waits++;
                        }
                    }
                    default -> MonasteryStand.near(m.x() >> 4, m.z() >> 4);
                }
                now.add(told(Monasteries.onGround(m)));
            }
            if (want == null) want = now;
            else if (!want.equals(now)) {
                unlike++;
                System.out.println("     first asked for the " + who[o] + ": " + now + "\n     for the " + who[0] + ": " + want);
            }
        }
        check("the same for " + some.size() + " whether the map, a signpost, the road or a chunk asks first", unlike == 0 && !some.isEmpty());
        check("no name before it is decided, " + early, early == 0);
        check(stretches + " roads are laid farther than " + FROM + " blocks off without a look at the ground there, " + waits + " are not", waits == 0 && stretches > 0);

        // nor does a settlement wait for one that far away
        int plans2 = 0, asks = 0;
        for (Monasteries.Monastery old : some) {
            if (plans2 == 3) break;
            SettlementIndex.clear();
            Monasteries.Monastery m = Monasteries.in(old.x(), old.z(), old.x() + 1, old.z() + 1).get(0);
            SettlementIndex.Placed to = MonasteryRoads.to(m), on = SettlementIndex.onGround(new SettlementIndex.Placed(to.s(), 0));
            if (on == null || Math.max(Math.abs(to.x() - m.x()), Math.abs(to.s().z() - m.z())) < FROM + on.s().radius() + 200) continue;
            SettlementPlan b = SettlementPlanner.plan(on.s());
            plans2++;
            if (Monasteries.decided(m) || b.less) asks++;
        }
        check(plans2 + " settlements planned whose monastery lies farther off, " + asks + " waited for it", plans2 > 0 && asks == 0);

        // where nothing has room the road is there all the same, and something at its end
        MonasterySearch.room = s -> null;
        SettlementIndex.clear();
        int rests = 0, water = 0, seat = 0, ends = 0, trees = 0;
        for (Monasteries.Monastery old : list) {
            Monasteries.Monastery m = Monasteries.in(old.x(), old.z(), old.x() + 1, old.z() + 1).get(0);
            if (!MonasteryRoads.leads(m)) continue;
            if (rests == 8) break;
            rests++;
            Monasteries.Site s = Monasteries.onGround(m);
            MonasteryStand b = s == null || !s.rest() ? null : MonasteryStand.of(new Monasteries.Standing(s, 0));
            if (b == null) continue;
            RoadNetwork.Link l = link(m, MonasteryRoads.to(m));
            if (runs(tile(s.x(), s.z()), l)) ends++;
            int[] d = drawn(b, s);
            if (d[0] > 0) water++;
            if (d[1] > 0) seat++;
            if (d[2] > 0) trees++;
            System.out.println("     a place to rest at " + s.x() + " " + s.z() + ": water, seats, leaves " + Arrays.toString(d));
        }
        MonasterySearch.room = built;
        SettlementIndex.clear();
        check("of " + rests + " roads to monasteries without any room " + ends + " are laid to their end, with water at " + water + ", a seat at " + seat + ", a tree at " + trees, rests > 0 && ends == rests && water == rests && seat == rests);

        // a tile made before the world was closed and one after lie side by side: their roads have to be the same
        Path kept = java.nio.file.Files.createTempDirectory("monasteries");
        SettlementIndex.open(kept, null);
        SettlementIndex.clear();
        List<Monasteries.Monastery> three = some.subList(0, Math.min(3, some.size()));
        List<String> before = roads(three, false);
        SettlementIndex.close();
        SettlementIndex.open(kept, null);
        SettlementIndex.clear();
        List<String> after = roads(three, true);
        int differ = 0;
        for (int i = 0; i < before.size(); i++) if (!before.get(i).equals(after.get(i))) {
            differ++;
            System.out.println("     before: " + before.get(i) + "\n     opened again: " + after.get(i));
        }
        check(before.size() + " tiles with roads to monasteries after the world was opened again, " + differ + " with another line, height or end", differ == 0 && before.stream().anyMatch(t -> t.contains("line")));
        SettlementIndex.close();
        try (var f = java.nio.file.Files.walk(kept)) {
            f.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }

        // the server's own thread is never held up: it works nothing out, whatever it asks, before anything is known and when the list is
        SettlementIndex.open(null, Thread.currentThread());
        SettlementIndex.clear();
        int[] dared = new int[1];
        MonasterySearch.room = s -> {
            dared[0]++;
            return built.in(s);
        };
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        double slowest = 0;
        String slow = "";
        int questions = 0;
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) {
                Thread other = new Thread(() -> {
                    for (Monasteries.Monastery m : some) MonasteryRoads.leads(Monasteries.in(m.x(), m.z(), m.x() + 1, m.z() + 1).get(0));
                });
                other.start();
                other.join();
            }
            for (Monasteries.Monastery m : some) {
                SettlementIndex.Settlement town = m.near().s();
                Object[] ask = {"the list", (Runnable) () -> Monasteries.in(m.x() - 3000, m.z() - 3000, m.x() + 3000, m.z() + 3000), "where it stands", (Runnable) () -> Monasteries.onGround(m),
                        "what a chunk has", (Runnable) () -> MonasteryStand.near(m.x() >> 4, m.z() >> 4), "a settlement's roads", (Runnable) () -> RoadNetwork.linksOf(town), "whether they lead anywhere", (Runnable) () -> { for (RoadNetwork.Link l : MonasteryRoads.of(town)) MonasteryRoads.gone(l.b); },
                        "roads near a player", (Runnable) () -> RoadNetwork.linksIn(m.x() - 200, m.z() - 200, m.x() + 200, m.z() + 200, 0), "its name", (Runnable) () -> Sights.name(Sights.id(m)),
                        "what to work out ahead", (Runnable) () -> { Monasteries.undecidedNear(m.x(), m.z(), 3000); MonasteryRoads.undecidedNear(m.x(), m.z(), 1500); }};
                for (int q = 0; q < ask.length; q += 2) {
                    long n = cpu.getCurrentThreadCpuTime();
                    ((Runnable) ask[q + 1]).run();
                    double ms = (cpu.getCurrentThreadCpuTime() - n) / 1e6;
                    questions++;
                    if (ms > slowest) {
                        slowest = ms;
                        slow = (String) ask[q];
                    }
                }
            }
        }
        MonasterySearch.room = built;
        SettlementIndex.missed();
        SettlementIndex.open(null, null);
        check(String.format("%d questions of the server's own thread: %d places tried for them, the dearest took %.1f ms (%s)", questions, dared[0], slowest, slow), dared[0] == 0 && slowest < 100);
        check("plans broken off: " + LoneStand.BROKEN, LoneStand.BROKEN.get() == 0);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** The roads in the tiles at the middle and at the end of those to the monasteries, {@code last}: the last tile made first; in the same order. */
    private static List<String> roads(List<Monasteries.Monastery> list, boolean last) {
        List<double[]> at = new ArrayList<>();
        for (Monasteries.Monastery old : list) {
            Monasteries.Monastery m = Monasteries.in(old.x(), old.z(), old.x() + 1, old.z() + 1).get(0);
            RoadNetwork.Link l = link(m, MonasteryRoads.to(m));
            at.add(new double[]{l.xs[l.xs.length / 2], l.zs[l.zs.length / 2]});
            at.add(new double[]{l.pbx, l.pbz});
        }
        String[] out = new String[at.size()];
        for (int i = 0; i < out.length; i++) {
            int k = last ? out.length - 1 - i : i;
            RoadTile t = tile(at.get(k)[0], at.get(k)[1]);
            StringBuilder b = new StringBuilder(t.x0 + " " + t.z0);
            for (RoadTile.Pass p : t.passes) {
                b.append(", ").append(p.link().key).append(p.line == null ? " none" : " line " + Arrays.hashCode(p.line.x) + " " + Arrays.hashCode(p.line.z) + " " + Arrays.hashCode(p.line.y));
                if (p.line != null) b.append(" to ").append((int) p.line.x[p.line.x.length - 1]).append(" ").append((int) p.line.z[p.line.z.length - 1]);
            }
            out[k] = b.toString();
        }
        return Arrays.asList(out);
    }

    /** What a settlement's plan writes on signposts. */
    private static Set<String> signs(SettlementIndex.Settlement s) {
        Set<String> all = new java.util.TreeSet<>();
        for (RoadNetwork.PlacedLink l : RoadNetwork.linksOf(s)) all.add(SettlementNames.of(l.l().other(s)));
        return all;
    }
}
