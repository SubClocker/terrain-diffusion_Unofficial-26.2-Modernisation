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

    /** The regions of the hills, from the middle outwards. */
    private static List<int[]> regions() {
        List<int[]> l = new ArrayList<>();
        for (int i = -4; i < 4; i++) for (int j = -4; j < 4; j++) l.add(new int[]{i, j});
        l.sort(java.util.Comparator.comparingDouble(q -> Math.hypot(q[0] + 0.5, q[1] + 0.5)));
        return l;
    }

    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(Path.of(args[0]));
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        final int most = args.length > 1 ? Integer.parseInt(args[1]) : 24;

        int towns = 0, regions = 0, stand = 0, none = 0, ground = 0, unlike = 0, first = 0, church = 0, shrunk = 0;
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
        check(list.size() + " listed for " + towns + " settlements; " + stand + " stand, one to " + String.format("%.1f", towns / (double) Math.max(1, stand)) + " settlements", stand > 0.8 * list.size() && towns < 16 * stand);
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
        int early = 0;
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
                    case 1 -> MonasteryRoads.decide(to.s());
                    case 2 -> {
                        RoadTile t = tile(l.xs[k], l.zs[k]);
                        if (!Monasteries.decided(m) && runs(t, l)) early++;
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
        check("no road and no name before it is decided, " + early, early == 0);
        check("plans broken off: " + LoneStand.BROKEN, LoneStand.BROKEN.get() == 0);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** What a settlement's plan writes on signposts. */
    private static Set<String> signs(SettlementIndex.Settlement s) {
        Set<String> all = new java.util.TreeSet<>();
        for (RoadNetwork.PlacedLink l : RoadNetwork.linksOf(s)) all.add(SettlementNames.of(l.l().other(s)));
        return all;
    }
}
