package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main with a game folder, as {@link SettlementListCheck}): the monasteries of made-up hills.
 * The same in any order of asking, none where nobody lives, clear of every settlement, each on dry ground it can be built
 * on and found by every chunk it touches, and kept with the world.
 */
public class MonasteriesCheck {
    private static final int SCALE = 8, CB = 256 * SCALE, R = 16 * CB, FROM = -1, TO = 2;
    private static int bad;
    private static volatile float device = 1f;
    private static volatile boolean broken;
    /** Height (m) of the table hills with steep sides that {@link CastlesCheck} asks for. */
    public static volatile double crags;
    /** By how much (m) the sea stands higher: from 300 on the hills are islands. */
    static volatile double flood;
    private static final List<int[]> asked = Collections.synchronizedList(new ArrayList<>());

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** Elevation (m) at a point in coarse cells from the corner of cell (0, 0): hills, and a sea here and there. */
    private static float height(double row, double col) {
        return device * (float) (260 * Math.sin(row / 7) * Math.cos(col / 9) + 200 * Math.sin(row / 3.1 + col / 4.3) + 190 - flood);
    }

    private static float[][] survey(int ci0, int cj0, int n) {
        float[][] d = new float[6][n * n];
        for (int k = 0; k < n * n; k++) {
            float e = height(ci0 + k / n + 0.5, cj0 + k % n + 0.5);
            d[0][k] = e;
            d[1][k] = d[2][k] = e - 20;
            d[4][k] = -1;
            d[5][k] = e <= 0 ? HydroNetwork.SEA : 0;
        }
        return d;
    }

    /** Where the streams run: down the middle of valleys 3 km apart, which close at one end. */
    private static double stream(double row, double col) {
        return Math.abs(Math.sin(col / 32 + 0.8 * Math.sin(row / 60)));
    }

    // the coarse land, with valleys, knolls, rock steps and small islands of its own
    static float ground(double row, double col) {
        float h = height(row / 256, col / 256);
        double u = Math.sin(row / 23) * Math.sin(col / 29);
        if (h < -5) return (float) Math.max(-60, u > 0.85 ? 160 * (u - 0.85) : h);
        double knob = Math.max(0, Math.sin(row / 19 + 2) * Math.sin(col / 21 + 1) - 0.6), step = Math.min(1, Math.max(0, (Math.sin(row / 37 + col / 90) - 0.2) * 12));
        return (float) (h * 0.7 + 6 + 90 * stream(row, col) * (0.6 + 0.4 * Math.sin(row / 45)) + 10 * Math.sin(row / 11) * Math.cos(col / 13)
                + 190 * knob + 55 * step * Math.min(1, 2 * stream(row, col))
                + (crags == 0 ? 0 : crags * Math.min(1, 9 * Math.max(0, Math.sin(row / 17 + 1) * Math.sin(col / 19) - 0.72)) * Math.min(1, 2 * stream(row, col))));
    }

    private static SiteSearch.Land land(int i, int j, int n, int[] c) throws IOException {
        asked.add(c);
        if (broken) throw new IOException("a passing failure");
        float[] e = new float[n * n];
        byte[] w = new byte[n * n];
        for (int k = 0; k < e.length; k++) {
            double y = i + k / n + 0.5, x = j + k % n + 0.5;
            e[k] = ground(y, x);
            if (e[k] > 0 && stream(y, x) < 0.02) w[k] = 1;
        }
        return new SiteSearch.Land(e, w);
    }

    private static List<int[]> regions(int order) {
        List<int[]> l = new ArrayList<>();
        for (int i = FROM; i < TO; i++) for (int j = FROM; j < TO; j++) l.add(new int[]{i, j});
        if (order > 0) Collections.shuffle(l, new Random(order));
        return l;
    }

    private static List<Monasteries.Monastery> list(int order) {
        List<Monasteries.Monastery> l = new ArrayList<>();
        for (int[] r : regions(order)) l.addAll(Monasteries.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R));
        return l;
    }

    private static Set<String> all(int order) {
        Set<String> s = new TreeSet<>();
        for (Monasteries.Monastery m : list(order)) s.add(SettlementListCheck.text(m));
        return s;
    }

    /** One found in a world that has been closed since, as the world that is open now would find it. */
    private static Monasteries.Monastery here(Monasteries.Monastery m) {
        SettlementIndex.checkStamp();
        SettlementIndex.Settlement p = m.near().s();
        return new Monasteries.Monastery(m.id(), m.x(), m.z(), m.size(), m.wealth(), m.ruin(), m.shape(), m.trade(), new SettlementIndex.Placed(new SettlementIndex.Settlement(p.id(), p.x(), p.z(), p.livelihood(),
                p.kind(), p.waterX(), p.waterZ(), p.buildings(), p.suitability(), p.coreRadius(), p.radius(), p.seed(), p.guessX(), p.guessZ(), Home.now().world()), m.near().shiftX()), m.seed(), Home.now().world());
    }

    /** All that is known of a place, its ground too (arrays are not equal by what they hold). */
    private static String told(Monasteries.Site s) {
        if (s == null) return "none";
        Monasteries.Ground g = s.ground();
        return SettlementListCheck.text(s).replaceAll("\\[[SB]@[0-9a-f]+", "") + Arrays.hashCode(g.y()) + " " + Arrays.hashCode(g.use());
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("monasteries");
        try {
            SettlementListCheck.game(Path.of(args[0]));
            SettlementListCheck.blocks();
            run(tmp.resolve("list"));
            givenUp(tmp.resolve("short"));
        } finally {
            SettlementIndex.close();
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** Hills with valleys, a sea here and there, and a west where nobody but monks can live: the made-up land of other checks too, with its finished ground. */
    public static void world() throws ReflectiveOperationException {
        SettlementListCheck.blocks();
        java.lang.reflect.Field f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, SCALE);
        SettlementIndex.setForTools(SCALE, 42, 1);
        Terrain.source = (x, z, T) -> LightStandCheck.tile(MonasteryStandCheck::height, x, z, T);
        Country.source = (x, z) -> LightStandCheck.sheet(MonasteryStandCheck::height, x, z);
        Trades.rock = (x, z) -> y -> net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        // nobody lives in the west: too cold for grain, but not for monks
        SiteClimate.setSource((i, j) -> new float[]{height(i + 0.5, j + 0.5), j < -4 ? -2f : 11f, 700f, j < -4 ? 90f : 800f, 30f});
        SiteSurvey.source = MonasteriesCheck::survey;
        SiteSearch.setGround(MonasteriesCheck::land);
        HarbourSites.setGround((i, j, n) -> {
            float[] e = new float[n * n];
            for (int k = 0; k < e.length; k++) e[k] = ground(8 * (i + k / n) + 4, 8 * (j + k % n) + 4);
            return e;
        });
    }

    /** Players discover them, and what they and their maps are told. */
    private static void discovered(List<Monasteries.Monastery> list) {
        SettlementBook book = new SettlementBook();
        java.util.UUID ann = new java.util.UUID(1, 2), bob = new java.util.UUID(3, 4);
        Set<Long> seen = new TreeSet<>();
        boolean near = true, off = true, told = true, apart = true;
        for (Monasteries.Monastery m : list) {
            long id = Sights.id(m);
            apart &= Sights.monastery(id).equals(m) && Sights.light(id) == null && Sights.monastery(m.id()) == null && Sights.light(m.id()) == null;
            Monasteries.Site s = Monasteries.peek(m);
            if (s == null) {
                off &= Sights.seen(id, Set.of()) == null;
                continue;
            }
            int from = Math.max(128, s.radius() + 32);
            off &= !book.sight(bob, s.x(), s.z() - from - 10).contains(id);
            near &= book.sight(ann, s.x() + from - 10, s.z()).contains(id) && seen.add(id) && book.sight(ann, s.x(), s.z()).isEmpty();
            Sights.Seen t = Sights.seen(id, Set.of());
            told &= t.x() == s.x() && t.z() == s.z() && t.size() == s.gate().size() && t.ruin() == m.ruin() && t.lamp() == null && t.near().isEmpty();
        }
        check("a player discovers one from its fields or from 128 blocks, not from farther off", near && off && book.sightsKnownTo(ann).equals(seen) && book.knownTo(ann).isEmpty());
        check("the map is told where it stands, and not of a settlement the player does not know", told);
        check("its id is that of no settlement and no light", apart);
        long at = System.nanoTime();
        for (int k = 0; k < 20000; k++) book.sight(bob, list.get(0).x() + k % 3000, list.get(0).z() + 700);
        System.out.printf("a look at a player: %.1f us%n", (System.nanoTime() - at) / 2e7);
    }

    /**
     * What is planned while something is missing, as when the world is being closed, decides nothing: here the settlements
     * cannot be listed, so that a tile of roads is given up.
     */
    private static void givenUp(Path dir) throws Exception {
        world();
        SiteSurvey.source = (i, j, n) -> {
            if (broken) throw new IllegalStateException("(meant to fail: no more is worked out)");
            return survey(i, j, n);
        };
        SettlementIndex.open(dir, null);
        Monasteries.Site s = null;
        String want = null;
        for (Monasteries.Monastery m : list(0)) {
            s = MonasteryRoads.leads(m) ? Monasteries.onGround(m) : null;
            MonasteryStand b = s == null ? null : MonasteryStand.of(new Monasteries.Standing(s, 0));
            if (b != null && b.met) want = built(b, m);
            if (want != null) break;
        }
        if (want == null) throw new IllegalStateException("no monastery with a road to try it with");

        // opened again, the monasteries as they were written down, but nothing known of the settlements
        SettlementIndex.close();
        int gone = 0;
        try (Stream<Path> l = Files.list(dir)) {
            for (Path p : l.filter(q -> q.getFileName().toString().startsWith("r.")).toList()) {
                Files.delete(p);
                gone++;
            }
        }
        SettlementIndex.open(dir, null);
        broken = true;
        long id = s.of().id();
        Monasteries.Site t = Monasteries.onGround(listedAgain(id));
        SettlementIndex.missed();
        check("(the place is known from the world's folder, " + gone + " files of settlements are gone)", gone > 0 && told(t).equals(told(s)));
        MonasteryStand.clear();
        Count none = new Count();
        int T = Terrain.size(), r = t.radius() + LoneStand.ROUND, broke = LoneStand.BROKEN.get();
        int[] at = null;
        for (int z = Math.floorDiv(t.z() - r, T) * T; z < t.z() + r && at == null; z += T)
            for (int x = Math.floorDiv(t.x() - r, T) * T; x < t.x() + r && at == null; x += T) {
                RoadTile.tile(x, z);
                if (SettlementIndex.missed()) at = new int[]{x, z};
            }
        check("a tile of roads that is given up says so", at != null);
        if (at == null) return;
        int tx = at[0], tz = at[1];
        MonasteryStand b = MonasteryStand.of(new Monasteries.Standing(t, 0));
        check("a monastery planned with a tile of roads missing is not known yet", b == null && SettlementIndex.missed() && MonasteryStand.peek(id) == null);

        // the same where nothing found room, which would be written down for good; and for one that waits for the plan of another
        LoneStand.Kept<MonasteryStand> kept = new LoneStand.Kept<>("monastery");
        CountDownLatch in = new CountDownLatch(1), go = new CountDownLatch(1);
        boolean[] first = new boolean[1], second = new boolean[1];
        int world = Home.now().world();
        Thread one = new Thread(() -> first[0] = kept.of(1, world, 0, () -> {
            in.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            RoadTile.tile(tx, tz);
            return null;
        }, none) == null && SettlementIndex.missed());
        Thread two = new Thread(() -> second[0] = kept.of(1, world, 0, () -> null, none) == null && SettlementIndex.missed());
        one.start();
        in.await();
        two.start();
        for (int k = 0; k < 2000 && two.getState() != Thread.State.WAITING; k++) Thread.sleep(5);
        go.countDown();
        one.join();
        two.join();
        check("'no room' found with a tile of roads missing is not written down, and who waits for it is told too", first[0] && second[0] && none.n == 0);
        kept.of(2, world, 0, () -> {
            throw new IllegalStateException("(meant to fail: the ground cannot be read)");
        }, none);
        check("nor is that of a plan that fails", SettlementIndex.missed() && none.n == 0 && LoneStand.BROKEN.get() == broke + 1);

        broken = false;
        SettlementIndex.missed();
        b = MonasteryStand.of(new Monasteries.Standing(t, 0));
        check("the second question gives the monastery, and it is what it would have been", b != null && !SettlementIndex.missed() && built(b, t.of()).equals(want) && told(Monasteries.peek(t.of())).equals(told(s)));
        MonasteryStand c = kept.of(1, world, 0, () -> null, none);
        check("and 'no room' once nothing is missing, told once", c == null && !SettlementIndex.missed() && kept.of(1, world, 0, () -> null, none) == null && !SettlementIndex.missed() && none.n == 1);
        SettlementIndex.close();
    }

    /** Counts how often it is run. */
    private static final class Count implements Runnable {
        volatile int n;

        @Override
        public synchronized void run() {
            n++;
        }
    }

    private static Monasteries.Monastery listedAgain(long id) {
        return list(0).stream().filter(m -> m.id() == id).findFirst().orElseThrow();
    }

    /** What is built of one, as a number. */
    private static String built(MonasteryStand b, Monasteries.Monastery m) {
        StringBuilder w = new StringBuilder(b.plan.form + " " + b.plan.size + " " + b.plan.gate());
        for (com.github.xandergos.terraindiffusionmc.village.building.BuildingSite h : b.plan.sites) w.append(' ').append(h.type()).append(' ').append(h.minX()).append(' ').append(h.minZ()).append(' ').append(h.groundY());
        double[][] way = LoneStand.walk(MonasteryRoads.end(m));
        return w + " " + Arrays.deepToString(way);
    }

    private static void run(Path dir) throws Exception {
        world();
        SettlementIndex.open(dir, null);
        List<Monasteries.Monastery> list = list(0);
        Set<String> want = all(0);
        int towns = 0;
        for (int[] r : regions(0)) towns += SettlementIndex.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R).size();
        check(list.size() + " monasteries to " + towns + " settlements", list.size() > 10 && towns > 7 * list.size() && towns < 25 * list.size());
        for (int o = 1; o < 4; o++) {
            SettlementIndex.open(null, null);
            check("asked in order " + o + ": the same", want.equals(all(o)));
        }
        SettlementIndex.open(null, null);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        Set<String> got = Collections.synchronizedSet(new TreeSet<>());
        for (int[] r : regions(7)) pool.execute(() -> Monasteries.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R).forEach(m -> got.add(SettlementListCheck.text(m))));
        pool.shutdown();
        check("6 threads at once: the same", pool.awaitTermination(90, TimeUnit.SECONDS) && got.equals(want));

        double km = 7.68 / CB;
        boolean apart = true, one = true, other = true, lived = true;
        for (Monasteries.Monastery m : list) {
            int mi = Math.floorDiv(m.z(), CB), mj = Math.floorDiv(m.x(), CB);
            for (Monasteries.Monastery o : list) {
                if (o == m) continue;
                int di = Math.abs(mi - Math.floorDiv(o.z(), CB)), dj = Math.abs(mj - Math.floorDiv(o.x(), CB));
                apart &= Math.hypot(m.x() - o.x(), m.z() - o.z()) * km >= 10.9;
                one &= di + dj > 0;
                if (di <= 2 && dj <= 2) other &= m.shape() != o.shape() && m.trade() != o.trade();
            }
            lived &= Math.hypot(m.near().x() - m.x(), m.near().s().z() - m.z()) * km < 46;
        }
        check("they lie 11 km apart and more, never two in one square", apart && one);
        check("neighbours have other numbers", other);
        check("none is far from everybody", lived);

        // where they stand
        SettlementIndex.open(null, Thread.currentThread());
        SettlementIndex.missed();
        check("the main thread is told that nothing is known yet", Monasteries.in(0, 0, R, R).isEmpty() && SettlementIndex.missed());
        SettlementIndex.open(dir, null);
        check("one of a world that is closed has no place in this one", Monasteries.onGround(list.get(0)) == null && SettlementIndex.missed());
        list = list(0);
        broken = true;
        check("one of a world that is closed has no place in this one", Monasteries.onGround(list.get(0)) == null && SettlementIndex.missed());
        Monasteries.Monastery first = here(list.get(0));
        check("ground that cannot be read decides nothing", Monasteries.onGround(first) == null && SettlementIndex.missed());
        broken = false;
        int stand = 0, lost = 0, full = 0, ways = 0, led = 0, on = 0, boats = 0;
        boolean clear = true, dry = true, within = true, ground = true, walls = true, gate = true, living = true, belongs = true;
        List<String> sites = new ArrayList<>();
        List<Monasteries.Site> built = new ArrayList<>();
        Set<Monasteries.Place> places = new TreeSet<>();
        Set<Monasteries.Living> trades = new TreeSet<>();
        for (Monasteries.Monastery old : list) {
            Monasteries.Monastery m = here(old);
            asked.clear();
            Monasteries.Site s = Monasteries.onGround(m);
            ground &= asked.size() == 1 && asked.get(0)[2] - asked.get(0)[0] == 1;
            sites.add(told(s));
            boolean road = MonasteryRoads.leads(m);
            if (road) led++;
            if (s == null) continue;
            if (road) on++;
            if (!s.road().reached() && s.landing()) boats++;
            belongs &= road || !s.road().reached();
            if (System.getProperty("told") != null) System.out.println("     " + s.place() + " " + s.size() + "/" + m.size() + " " + s.water() + " " + s.living().stream().map(p -> p.living() + String.format(" %.2f", p.worth())).toList() + " wall " + s.wallHigh() + " drop " + s.dropDeep() + " way " + s.road().reached() + " " + s.landing());
            stand++;
            places.add(s.place());
            if (s.size() == m.size()) full++;
            if (s.road().reached()) ways++;
            belongs &= s.of().equals(m);
            within &= Math.max(Math.abs(s.x() - m.x()), Math.abs(s.z() - m.z())) <= Monasteries.reach() + s.radius();
            Monasteries.Ground g = s.ground();
            int area = 0;
            for (int k = 0; k < g.use().length; k++) {
                if (g.use()[k] == 0) continue;
                double x = g.x0() + (k % g.columns() + 0.5) * g.step(), z = g.z0() + (k / g.columns() + 0.5) * g.step();
                dry &= ground(z / SCALE, x / SCALE) > 0 && stream(z / SCALE, x / SCALE) >= 0.02;
                if (g.use()[k] == 2) area += g.step() * g.step();
            }
            walls &= g.at(s.x(), s.z()) >= 0 && g.use()[g.at(s.x(), s.z())] == 2 && area >= 0.9 * Monasteries.AREA[s.size()] && area < 1.3 * Monasteries.AREA[s.size()];
            gate &= g.at(s.road().x(), s.road().z()) >= 0 && g.use()[g.at(s.road().x(), s.road().z())] == 2;
            living &= s.living().size() <= 3 && (!s.living().isEmpty() || s.size() <= 1);
            built.add(s);
            for (Monasteries.Patch p : s.living()) {
                trades.add(p.living());
                living &= Math.hypot(p.x() - s.x(), p.z() - s.z()) + p.radius() <= s.radius() + 2 * SCALE;
            }
            for (SettlementIndex.Placed p : SettlementIndex.in(m.x() - 3 * CB, m.z() - 3 * CB, m.x() + 3 * CB, m.z() + 3 * CB)) {
                SettlementIndex.Placed q = SettlementIndex.onGround(p);
                if (q != null) clear &= Math.hypot(q.x() - s.x(), q.s().z() - s.z()) - q.s().radius() - s.radius() >= Monasteries.GAP - 2 * SCALE;
            }
            for (int e = 0; e < 8; e++) {
                int x = (int) Math.round(s.x() + (s.radius() + 7) * Math.cos(e * Math.PI / 4)), z = (int) Math.round(s.z() + (s.radius() + 7) * Math.sin(e * Math.PI / 4));
                if (Monasteries.near(x, z, 10).stream().noneMatch(o -> told(o).equals(told(s)))) lost++;
            }
        }
        check(stand + " of " + list.size() + " find a place, " + full + " at the size they want; " + on + " of the " + led + " a road leads to", on > 0.8 * led && on > 5);
        check(ways + " are reached by road, " + boats + " have a landing, no other stands", ways + boats == stand && ways > 0.8 * on);
        check("each from the ground of one coarse cell", ground);
        check("within reach, and know what they belong to", within && belongs);
        check(Monasteries.GAP + " blocks clear of the fields of every settlement where that stands", clear);
        check("on dry ground only", dry);
        check("with as much ground within the walls as their size asks for", walls);
        check("and the gate in the wall", gate);
        check("they live from something near: " + trades, living);
        check("not all in the same kind of place: " + places, places.size() >= 4);
        int alike = 0;
        for (Monasteries.Site s : built) {
            Monasteries.Site o = built.stream().filter(b -> b != s).min(Comparator.comparingDouble(b -> Math.hypot(b.x() - s.x(), b.z() - s.z()))).orElseThrow();
            if (o.place() == s.place() && !s.living().isEmpty() && !o.living().isEmpty() && o.living().get(0).living() == s.living().get(0).living()) alike++;
        }
        check(alike + " of " + built.size() + " in the same kind of place and with the same trade as the next one", alike <= built.size() / 5);
        check("every one is found from all sides, " + lost + " not", lost == 0);
        boolean maps = true;
        for (Monasteries.Site t : built) maps &= t == null || Monasteries.decided(t.of()) && t.of().equals(Monasteries.listed(t.of().id())) && Monasteries.beside(t.x() + 90, t.z(), 100, -t.radius()).contains(t.of().id())
                && !Monasteries.beside(t.x() + 130, t.z(), 100, -t.radius()).contains(t.of().id());
        check("maps find each by its id and near where it stands", maps);

        discovered(list.stream().map(MonasteriesCheck::here).toList());

        // asked by many at once
        SettlementIndex.open(null, null);
        long some = built.get(0).of().id();   // (one that finds a place)
        Monasteries.Monastery busy = list(0).stream().filter(m -> m.id() == some).findFirst().orElseThrow();
        asked.clear();
        ExecutorService many = Executors.newFixedThreadPool(6);
        Set<String> same = Collections.synchronizedSet(new TreeSet<>());
        for (int k = 0; k < 6; k++) many.execute(() -> same.add(told(Monasteries.onGround(busy))));
        many.shutdown();
        check("6 threads that ask for one look at its ground once", many.awaitTermination(60, TimeUnit.SECONDS) && same.size() == 1 && asked.size() == 1);

        // worked out ahead of a player
        SettlementIndex.open(null, null);
        int rounds = 0;
        for (Runnable r; rounds < 60 && (r = Monasteries.undecidedNear(busy.x() + 500, busy.z() - 700, 3000)) != null; rounds++) r.run();
        asked.clear();
        check("those near a player are worked out ahead, in " + rounds + " steps", rounds > 1 && rounds < 60 && Monasteries.decided(busy) && Monasteries.peek(Monasteries.listed(busy.id())) != null && asked.isEmpty());

        // kept with the world
        SettlementIndex.close();
        device = 1.03f;
        SettlementIndex.open(dir, null);
        check("other values of the models: the kept ones stay", want.equals(all(2)));
        broken = true;
        List<String> again = new ArrayList<>();
        for (Monasteries.Monastery m : list) again.add(told(Monasteries.onGround(here(m))));
        check("and stand where they stood, without looking at the ground", again.equals(sites));
        SettlementIndex.close();
        SettlementIndex.open(null, null);
        check("(without the folder they would not)", !want.equals(all(2)));
        broken = false;
    }
}
