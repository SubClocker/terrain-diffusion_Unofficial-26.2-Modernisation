package com.github.xandergos.terraindiffusionmc.village;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main with a game folder, as {@link SettlementListCheck}): the castles of the made-up hills of
 * {@link MonasteriesCheck}. Few, the same in any order of asking, each on a height it is worth holding, near the town that
 * runs it or far from all, clear of every other settlement, monastery and light, and kept with the world.
 */
public class CastlesCheck {
    private static final int SCALE = 8, CB = 256 * SCALE, R = 16 * CB, FROM = -1, TO = 2;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static List<int[]> regions(int order) {
        List<int[]> l = new ArrayList<>();
        for (int i = FROM; i < TO; i++) for (int j = FROM; j < TO; j++) l.add(new int[]{i, j});
        if (order > 0) Collections.shuffle(l, new Random(order));
        return l;
    }

    private static List<Castles.Castle> list(int order) {
        List<Castles.Castle> l = new ArrayList<>();
        for (int[] r : regions(order)) l.addAll(Castles.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R));
        return l;
    }

    private static Set<String> all(int order) {
        Set<String> s = new TreeSet<>();
        for (Castles.Castle c : list(order)) s.add(SettlementListCheck.text(c));
        return s;
    }

    /** All that is known of a place, its ground too (arrays are not equal by what they hold). */
    private static String told(Castles.Site s) {
        if (s == null) return "none";
        return SettlementListCheck.text(s).replaceAll("\\[[SB]@[0-9a-f]+", "") + Arrays.hashCode(s.ground().y()) + " " + Arrays.hashCode(s.ground().use());
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("castles");
        try {
            SettlementListCheck.game(Path.of(args[0]));
            SettlementListCheck.castles(true);
            run(tmp.resolve("list"));
        } finally {
            SettlementIndex.close();
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** Players discover them, and what they and their maps are told; the roads end at what a map knows. */
    private static void discovered(List<Castles.Site> built) {
        SettlementBook book = new SettlementBook();
        java.util.UUID ann = new java.util.UUID(1, 2), bob = new java.util.UUID(3, 4);
        boolean apart = true, near = true, off = true, told = true, ends = true;
        int roads = 0, houses = 0;
        for (Castles.Site s : built) {
            Castles.Castle c = s.of();
            long id = Sights.id(c);
            apart &= c.equals(Sights.castle(id)) && Sights.light(id) == null && Sights.monastery(id) == null && Sights.castle(c.id()) == null && Sights.castle(c.id() ^ 1L << 61) == null;
            off &= !book.sight(bob, s.x() + 266, s.z()).contains(id);
            near &= book.sight(ann, s.x() - 250, s.z()).contains(id) && !book.sight(ann, s.x(), s.z()).contains(id);
            Sights.Seen t = Sights.seen(id, Set.of());
            told &= t.kind() == (c.holder() == Castles.Holder.PILLAGERS ? Sights.Kind.PILLAGER_CASTLE : Sights.Kind.CASTLE) && t.x() == s.x() && t.z() == s.z() && t.size() == s.size()
                    && t.ruin() == (c.holder() == Castles.Holder.NOBODY) && t.lamp() == null && t.near().isEmpty() && (Sights.nearest(id) == c.town().s().id()) == (c.holder() == Castles.Holder.TOWN);
            if (!c.ofTown()) continue;
            CastleRoads.decide(c.town().s());
            RoadNetwork.Link l = RoadNetwork.toCastle(c.town().s());
            if (l != null && ++roads > 0) ends &= RoadNetwork.lone(l.b) && Sights.id(l.b) == id;
            for (RoadNetwork.Link q : RoadNetwork.toMonasteries(c.town().s())) {
                houses++;
                ends &= RoadNetwork.lone(q.b) && Sights.monastery(Sights.id(q.b)) != null && Sights.castle(Sights.id(q.b)) == null;
            }
        }
        check("a player discovers one from 256 blocks, not from farther off", near && off && !book.sightsKnownTo(ann).isEmpty() && book.knownTo(ann).isEmpty());
        check("the map is told where it stands, how large and whose it is, and of no town the player does not know", told);
        check("its id is that of no light, no monastery and no settlement", apart);
        check(roads + " roads to castles and " + houses + " to monasteries end at what a map finds by its id", ends && roads > 0);
    }

    private static void run(Path dir) throws Exception {
        MonasteriesCheck.crags = 70;
        MonasteriesCheck.world();
        SettlementIndex.open(dir, null);
        List<Castles.Castle> list = list(0);
        Set<String> want = all(0);
        int all = 0, towns = 0;
        for (int[] r : regions(0))
            for (SettlementIndex.Placed p : SettlementIndex.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R)) {
                all++;
                if (p.s().buildings() >= Castles.LEAST) towns++;
            }
        Map<String, Integer> kinds = new TreeMap<>();
        for (Castles.Castle c : list) kinds.merge((c.ofTown() ? "" : "FAR ") + c.holder() + " " + c.size(), 1, Integer::sum);
        long own = list.stream().filter(Castles.Castle::ofTown).count();
        check(list.size() + " castles to " + all + " settlements, " + towns + " of them towns: " + kinds, own > 5 && own < towns / 4 && list.size() < all / 8);
        for (int o = 1; o < 4; o++) {
            SettlementIndex.open(null, null);
            check("asked in order " + o + ": the same", want.equals(all(o)));
        }
        SettlementIndex.open(null, null);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        Set<String> got = Collections.synchronizedSet(new TreeSet<>());
        for (int[] r : regions(7)) pool.execute(() -> Castles.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R).forEach(m -> got.add(SettlementListCheck.text(m))));
        pool.shutdown();
        check("6 threads at once: the same", pool.awaitTermination(120, TimeUnit.SECONDS) && got.equals(want));
        double km = 7.68 / CB;
        boolean apart = true, alone = true;
        for (Castles.Castle c : list) {
            for (Castles.Castle o : list) apart &= o == c || Math.hypot(c.x() - o.x(), c.z() - o.z()) * km >= (c.ofTown() && o.ofTown() ? 15 : 26);
            if (c.ofTown()) alone &= c.town().s().buildings() >= Castles.LEAST && c.x() == c.town().x() && c.z() == c.town().s().z();
            else for (SettlementIndex.Placed p : SettlementIndex.in(c.x() - 2 * CB, c.z() - 2 * CB, c.x() + 2 * CB, c.z() + 2 * CB)) alone &= SettlementIndex.toFields(p, c.x(), c.z()) * km >= 6.5;
        }
        check("two of towns lie 15 km apart and more, others 26", apart);
        check("each belongs to a town, or lies far from all", alone);

        // where they stand
        SettlementIndex.open(null, Thread.currentThread());
        SettlementIndex.missed();
        check("the main thread is told that nothing is known yet", Castles.in(0, 0, R, R).isEmpty() && SettlementIndex.missed());
        SettlementIndex.open(dir, null);
        check("one of a world that is closed has no place in this one", Castles.onGround(list.get(0)) == null && SettlementIndex.missed());
        list = list(0);
        int stand = 0, ways = 0, sees = 0, sides = 0, lost = 0, others = 0, cut = 0;
        boolean near = true, dry = true, room = true, level = true, high = true, free = true;
        Map<String, Integer> places = new TreeMap<>(), sizes = new TreeMap<>();
        List<String> sites = new ArrayList<>();
        List<Castles.Site> built = new ArrayList<>();
        long spent = 0, worst = 0;
        for (Castles.Castle c : list) {
            if (c.ofTown()) SettlementIndex.onGround(c.town());
            long t = System.nanoTime();
            Castles.Site s = Castles.onGround(c);
            t = System.nanoTime() - t;
            spent += t;
            worst = Math.max(worst, t);
            sites.add(told(s));
            if (s == null) continue;
            built.add(s);
            stand++;
            places.merge(s.place() + " over " + s.watch(), 1, Integer::sum);
            sizes.merge(s.size() + " of " + c.size() + " may " + s.most(), 1, Integer::sum);
            if (s.road().reached()) ways++;
            if (System.getProperty("told") != null) System.out.println("     " + s.place() + " " + s.watch() + " " + c.holder() + " at " + s.x() + " " + s.z() + " size " + s.size() + " may " + s.most() + " over " + s.over() + " " + s.water() + " road " + s.road() + " " + s.settlement() + " from the next settlement");
            Monasteries.Ground g = s.ground();
            int area = 0, lo = 9999, hi = -9999;
            for (int k = 0; k < g.use().length; k++) {
                if (g.use()[k] != 2) continue;
                double x = g.x0() + (k % g.columns() + 0.5) * g.step(), z = g.z0() + (k / g.columns() + 0.5) * g.step();
                dry &= MonasteriesCheck.ground(Math.floor(z / SCALE) + 0.5, Math.floor(x / SCALE) + 0.5) > 0 &&   // (its pixel: the made-up shore is a cliff)
                        Math.hypot(x - s.x(), z - s.z()) < s.radius() + 8;
                area += g.step() * g.step();
                lo = Math.min(lo, g.y()[k]);
                hi = Math.max(hi, g.y()[k]);
            }
            room &= g.at(s.x(), s.z()) >= 0 && g.use()[g.at(s.x(), s.z())] == 2 && area >= 0.85 * Castles.AREA[s.most()] && area < 1.4 * Castles.AREA[s.most()] && s.size() <= s.most() && s.size() <= c.size();
            level &= hi - lo <= Castles.FALL[s.most()] + 3;
            // it stands above the land round it, seen on the ground itself
            double sum = 0;
            int low = 0;
            for (int a = 0; a < 64; a++) {
                double most = 0;
                for (int r = 8; r <= 160; r += 8) {
                    double e = Math.max(0, MonasteriesCheck.ground((s.z() + r * Math.sin(a * Math.PI / 32)) / SCALE, (s.x() + r * Math.cos(a * Math.PI / 32)) / SCALE));
                    if (r > 24) sum += e;
                    most = Math.max(most, MonasteriesCheck.ground(s.z() / (double) SCALE, s.x() / (double) SCALE) - e);
                }
                if (most >= 25) low++;
            }
            double over = MonasteriesCheck.ground(s.z() / (double) SCALE, s.x() / (double) SCALE) - sum / (64 * 17);
            high &= s.place() == Castles.Place.WATER || over > 12;
            if (low >= 32 || s.place() == Castles.Place.WATER) sides++;
            if (Math.hypot(s.watchX() - s.x(), s.watchZ() - s.z()) * km < 3.1) sees++;
            if (c.ofTown()) {
                SettlementIndex.Placed p = SettlementIndex.onGround(c.town());
                double d = Math.hypot(p.x() - s.x(), p.s().z() - s.z());
                near &= d >= 0.75 * p.s().coreRadius() + Castles.walls(s.size()) && d <= p.s().coreRadius() + CastleSearch.far() + 2 * SCALE;
            } else near &= s.settlement() * km > 6;
            for (SettlementIndex.Placed p : SettlementIndex.in(s.x() - 2 * CB, s.z() - 2 * CB, s.x() + 2 * CB, s.z() + 2 * CB)) {
                SettlementIndex.Placed q = p.s().id() == c.town().s().id() ? null : SettlementIndex.onGround(p);
                if (q != null) free &= Math.hypot(q.x() - s.x(), q.s().z() - s.z()) > q.s().radius() + Castles.walls(s.size());
            }
            for (RoadNetwork.PlacedLink l : RoadNetwork.linksIn(s.x() - s.radius(), s.z() - s.radius(), s.x() + s.radius(), s.z() + s.radius(), 0))
                for (int q = 1; q < l.l().xs.length; q++) {
                    double dx = l.l().xs[q] - l.l().xs[q - 1], dz = l.l().zs[q] - l.l().zs[q - 1];
                    for (double f = 0; f < 1; f += 2 / Math.max(2, Math.hypot(dx, dz))) {
                        int at = g.at((int) Math.floor(l.l().xs[q - 1] + l.shiftX() + f * dx), (int) Math.floor(l.l().zs[q - 1] + f * dz));
                        if (at >= 0 && g.use()[at] == 2) cut++;
                    }
                }
            others += Monasteries.near(s.x(), s.z(), 20).size() + CoastLights.near(s.x(), s.z(), 20).size();
            for (int e = 0; e < 8; e++) {
                int x = (int) Math.round(s.x() + (s.radius() + 7) * Math.cos(e * Math.PI / 4)), z = (int) Math.round(s.z() + (s.radius() + 7) * Math.sin(e * Math.PI / 4));
                if (Castles.near(x, z, 10).stream().noneMatch(o -> told(o).equals(told(s)))) lost++;
            }
        }
        System.out.printf("     %.2f s to find one, %.2f s the longest%n", spent / 1e9 / Math.max(1, list.size()), worst / 1e9);
        check(stand + " of " + list.size() + " find a place worth it: " + places + ", sizes " + sizes, stand > 0.4 * list.size());
        check(ways + " can be come to on a road", ways >= 0.7 * stand);
        check("in sight of the town that runs it, outside its houses, or far from all", near);
        check("clear of the fields of all other settlements", free);
        check("on dry ground within its radius", dry);
        check("with as much ground within the walls as its largest size asks for", room);
        check("which does not fall more than such walls can follow", level);
        check("above the land round it", high);
        check("the ground falls 25 m and more on half of all sides at " + sides + " of " + stand, sides >= 0.8 * stand);
        check("what it watches lies within 3 km at " + sees, sees == stand);
        check("no road runs through the walls, " + cut, cut == 0);
        check("no monastery and no light where it stands, " + others, others == 0);
        check("every one is found from all sides, " + lost + " not", lost == 0);
        boolean maps = true;
        for (Castles.Site s : built) maps &= Castles.decided(s.of()) && s.of().equals(Castles.listed(s.of().id())) && told(Castles.peek(s.of())).equals(told(s)) && Castles.beside(s.x() + 90, s.z(), 100).contains(s.of().id()) && !Castles.beside(s.x() + 130, s.z(), 100).contains(s.of().id());
        check("maps find each by its id and near where it stands", maps);
        discovered(built);
        boolean asks = true;
        for (Castles.Site s : built) if (s.of().ofTown()) asks &= told(s).equals(told(Castles.ofTown(SettlementIndex.onGround(s.of().town()).s())));
        check("and a town finds its own", asks);

        // other order on the ground, and kept with the world
        SettlementIndex.open(null, null);
        List<Integer> turn = new ArrayList<>();
        for (int k = 0; k < list.size(); k++) turn.add(k);
        Collections.shuffle(turn, new Random(5));
        boolean same = true;
        list(3);
        list = list(0);
        for (int k : turn) same &= told(Castles.onGround(list.get(k))).equals(sites.get(k));
        check("looked for in another order they stand where they stood", same);

        // what a thread was not told some time before hinders nothing later, and is not forgotten
        int[] roads = new int[2];
        boolean stale = true, kept = true;
        for (int pass = 0; pass < 2; pass++) {
            SettlementIndex.open(null, null);
            list = list(0);
            RoadNetwork.missed();
            for (int k = 0; k < Math.min(10, list.size()); k++) {
                Castles.Castle c = list.get(k);
                if (pass == 1) SettlementIndex.miss();
                if (k % 2 == 0) {
                    stale &= told(Castles.onGround(c)).equals(sites.get(k));
                    kept &= SettlementIndex.missed() == (pass == 1);
                } else if (c.ofTown()) {
                    if (pass == 1) RoadNetwork.misses();   // (the roads have counted it already)
                    CastleRoads.decide(c.town().s());
                    if (RoadNetwork.toCastle(c.town().s()) != null) roads[pass]++;
                }
            }
        }
        check("what was left out before keeps no castle and no road to one from being decided (" + roads[1] + " of " + roads[0] + " roads), and is told to who asks", stale && kept && roads[0] == roads[1]);
        SettlementIndex.close();
        SiteSearch.setGround((i, j, n, c) -> null);
        SettlementIndex.open(dir, null);
        List<String> again = new ArrayList<>();
        for (Castles.Castle c : list(0)) again.add(told(Castles.onGround(c)));
        check("kept with the world, they need no ground to be looked at again", want.equals(all(2)) && again.equals(sites));
    }
}
