package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main with a game folder, as {@link SettlementListCheck}): the lights on a made-up coast. The
 * same in any order of asking, none where no port is near, each on dry land within its reach and found by every chunk it
 * touches, and kept with the world.
 */
public class CoastLightsCheck {
    private static final int SCALE = 8, CB = 256 * SCALE, R = 16 * CB, FROM = -1, TO = 2;
    private static int bad;
    private static volatile float device = 1f;
    private static volatile boolean broken;
    private static final List<int[]> asked = Collections.synchronizedList(new ArrayList<>());

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** Elevation (m) at a point in coarse cells from the corner of cell (0, 0). */
    private static float height(double row, double col) {
        return device * (float) (250 * Math.sin(row / 7) * Math.cos(col / 9) + 180 * Math.sin(row / 3.1 + col / 4.3) + 40);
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

    /** Height (m) of hills with steep sides inland, for a check that needs castles as well ({@link MonasteriesCheck#crags}). */
    static volatile double crags;

    // the coast of the coarse land, with capes, coves and rocks of its own
    static float ground(double row, double col) {
        float h = height(row / 256, col / 256);
        double hills = crags == 0 ? 0 : crags * Math.max(0, Math.min(1, (h - 20) / 40)) * Math.min(1, 9 * Math.max(0, Math.sin(row / 17 + 1) * Math.sin(col / 19) - 0.72));
        return (float) (Math.max(-60, Math.min(90, h)) * 0.5 + 9 * Math.sin(row / 9) * Math.cos(col / 11) + 4 + hills);
    }

    static SiteSearch.Land land(int i, int j, int n, int[] c) throws IOException {
        asked.add(c);
        if (broken) throw new IOException("a passing failure");
        float[] e = new float[n * n];
        for (int k = 0; k < e.length; k++) e[k] = ground(i + k / n + 0.5, j + k % n + 0.5);
        return new SiteSearch.Land(e, null);
    }

    private static List<int[]> regions(int order) {
        List<int[]> l = new ArrayList<>();
        for (int i = FROM; i < TO; i++) for (int j = FROM; j < TO; j++) l.add(new int[]{i, j});
        if (order > 0) Collections.shuffle(l, new Random(order));
        return l;
    }

    private static List<CoastLights.Light> lights(int order) {
        List<CoastLights.Light> l = new ArrayList<>();
        for (int[] r : regions(order)) l.addAll(CoastLights.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R));
        return l;
    }

    private static Set<String> all(int order) {
        Set<String> s = new TreeSet<>();
        for (CoastLights.Light l : lights(order)) s.add(SettlementListCheck.text(l));
        return s;
    }

    /** A light found in a world that has been closed since, as the world that is open now would find it. */
    private static CoastLights.Light here(CoastLights.Light l) {
        SettlementIndex.checkStamp();
        int w = Home.now().world();
        SettlementIndex.Settlement p = l.port().s();
        return new CoastLights.Light(l.id(), l.kind(), l.x(), l.z(), l.wealth(), new SettlementIndex.Placed(new SettlementIndex.Settlement(p.id(), p.x(), p.z(), p.livelihood(), p.kind(), p.waterX(), p.waterZ(),
                p.buildings(), p.suitability(), p.coreRadius(), p.radius(), p.seed(), p.guessX(), p.guessZ(), w), l.port().shiftX()), l.seed(), w);
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("lights");
        try {
            SettlementListCheck.game(Path.of(args[0]));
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

    /** The made-up coast, its climate and its ground, from now on. */
    public static void world() {
        SettlementIndex.setForTools(SCALE, 42, 1);
        // nobody lives in the west: the coast there is as good, but cold and empty
        SiteClimate.setSource((i, j) -> new float[]{height(i + 0.5, j + 0.5) / device, j < -4 ? -25f : 11f, 700f, 800f, 30f});
        SiteSurvey.source = CoastLightsCheck::survey;
        SiteSearch.setGround(CoastLightsCheck::land);
        HarbourSites.setGround((i, j, n) -> {
            float[] e = new float[n * n];
            for (int k = 0; k < e.length; k++) e[k] = ground(8 * (i + k / n) + 4, 8 * (j + k % n) + 4);
            return e;
        });
    }

    private static void run(Path dir) throws Exception {
        world();
        SettlementIndex.open(dir, null);
        List<CoastLights.Light> list = lights(0);
        Set<String> want = all(0);
        long heads = list.stream().filter(l -> l.kind() != CoastLights.Kind.HARBOUR).count();
        check(list.size() - heads + " lights of ports and " + heads + " on headlands", heads > 5 && list.size() - heads > 5);
        for (int o = 1; o < 4; o++) {
            SettlementIndex.open(null, null);
            check("asked in order " + o + ": the same lights", want.equals(all(o)));
        }
        SettlementIndex.open(null, null);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        Set<String> got = Collections.synchronizedSet(new TreeSet<>());
        for (int[] r : regions(7)) pool.execute(() -> CoastLights.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R).forEach(l -> got.add(SettlementListCheck.text(l))));
        pool.shutdown();
        check("6 threads at once: the same lights", pool.awaitTermination(60, TimeUnit.SECONDS) && got.equals(want));

        double km = 7.68 / CB;
        boolean two = true, apart = true, west = true;
        for (CoastLights.Light l : list) {
            if (l.kind() == CoastLights.Kind.HARBOUR) continue;
            two &= SettlementIndex.in(l.x() - 6 * CB, l.z() - 6 * CB, l.x() + 6 * CB, l.z() + 6 * CB).stream()
                    .filter(p -> p.s().livelihood().bySea() || p.s().kind() == SiteKind.HARBOUR).count() >= 2;
            for (CoastLights.Light o : list) if (o != l && o.kind() != CoastLights.Kind.HARBOUR) apart &= Math.hypot(l.x() - o.x(), l.z() - o.z()) * km >= 44.9;
            west &= l.x() > -11 * CB;
        }
        check("every light on a headland has two ports within 46 km", two);
        check("they stand 45 km apart and more", apart);
        check("the empty coast has none", west);

        // where they stand
        SettlementIndex.open(null, Thread.currentThread());
        SettlementIndex.missed();
        check("the main thread is told that nothing is known yet", CoastLights.in(0, 0, R, R).isEmpty() && SettlementIndex.missed());
        SettlementIndex.open(dir, null);
        broken = true;
        CoastLights.Light first = list.stream().filter(l -> l.kind() != CoastLights.Kind.HARBOUR).findFirst().orElseThrow();
        check("a light of a world that is closed has no place in this one", CoastLights.onGround(first) == null && SettlementIndex.missed());
        check("ground that cannot be read decides nothing", CoastLights.onGround(here(first)) == null && SettlementIndex.missed());
        broken = false;
        int stand = 0, lost = 0;
        boolean dry = true, within = true, one = true, steps = true, port = true;
        List<CoastLights.Site> sites = new ArrayList<>();
        for (CoastLights.Light old : list) {
            CoastLights.Light l = here(old);
            boolean harbour = l.kind() == CoastLights.Kind.HARBOUR;
            SettlementIndex.Placed p = harbour ? SettlementIndex.onGround(l.port()) : null;
            asked.clear();
            CoastLights.Site s = CoastLights.onGround(l);
            one &= harbour && p == null || asked.size() == 1;
            sites.add(s);
            if (s == null) continue;
            stand++;
            dry &= ground(s.z() / (double) SCALE, s.x() / (double) SCALE) > 0;
            within &= harbour ? Math.hypot(s.x() - p.x(), s.z() - p.s().z()) <= p.s().radius() - 8
                    : Math.max(Math.abs(s.x() - l.x()), Math.abs(s.z() - l.z())) <= CoastLights.reach();
            steps &= s.height() >= 4 && s.height() <= 30;
            port &= s.light().equals(l);
            for (int e = 0; e < 8; e++) {
                int x = (int) Math.round(s.x() + 9 * Math.cos(e * Math.PI / 4)), z = (int) Math.round(s.z() + 9 * Math.sin(e * Math.PI / 4));
                if (!CoastLights.near(x, z, 10).contains(s)) lost++;
            }
        }
        check(stand + " of " + list.size() + " find a place", stand > 0.7 * list.size());
        check("on dry land", dry);
        check("within their reach", within);
        check("each from the ground of one coarse cell", one);
        check("with a tower of a sensible height", steps);
        check("and know what they belong to", port);
        check("every light is found from all sides, " + lost + " not", lost == 0);
        SettlementBook book = new SettlementBook();
        java.util.UUID ann = new java.util.UUID(1, 2), bob = new java.util.UUID(3, 4);
        Set<Long> seen = new java.util.HashSet<>();
        boolean near = true, off = true;
        for (CoastLights.Site s : sites) {
            if (s == null || s.kind() == CoastLights.Kind.HARBOUR) continue;
            long id = Sights.id(s.light());
            off &= !book.sight(bob, s.x(), s.z() - 420).contains(id) && !book.sightsKnownTo(bob).contains(id);
            near &= seen.add(id) && book.sight(ann, s.x() + 350, s.z()).contains(id) && book.sightsKnownTo(ann).contains(id) && s.light().equals(Sights.light(id)) && Sights.monastery(id) == null && CoastLights.decided(s.light());
            near &= book.sight(ann, s.x() + 350, s.z()).isEmpty();
            Sights.Seen told = Sights.seen(id, Set.of()), more = Sights.seen(id, Set.of(s.light().port().s().id()));
            near &= told.x() == s.x() && told.z() == s.z() && told.lamp().equals(s.lamp()) && told.near().isEmpty() && more != null;
        }
        check("a player discovers a light from 350 blocks, not from 420", near && off && !seen.isEmpty() && book.sightsKnownTo(ann).equals(seen) && book.knownTo(ann).isEmpty());
        SettlementBook kept = SettlementBook.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, SettlementBook.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, book).getOrThrow()).getOrThrow();
        check("which is kept with the world", kept.sightsKnownTo(ann).equals(seen) && kept.sightsKnownTo(bob).isEmpty());
        long t = System.nanoTime();
        for (int k = 0; k < 20000; k++) book.sight(bob, first.x() + k % 3000, first.z() + 400);
        System.out.printf("a look at a player by the coast: %.1f us%n", (System.nanoTime() - t) / 2e7);
        boolean white = true, small = true, fires = true, far1 = true;
        Set<CoastLights.Colour> ports = new java.util.HashSet<>();
        for (CoastLights.Site s : sites) {
            if (s == null) continue;
            CoastLights.Lamp m = s.lamp();
            switch (s.kind()) {
                case HARBOUR -> {
                    small &= m.miles() >= 4 && m.miles() <= 9;
                    ports.add(m.colour());
                }
                case BEACON -> fires &= m.colour() == CoastLights.Colour.FIRE && m.flashes() == 0;
                default -> {
                    white &= m.colour() == CoastLights.Colour.WHITE && m.flashes() > 0 && m.seconds() >= 5 * m.flashes();
                    far1 &= m.miles() >= 9 && m.miles() <= 22;
                }
            }
        }
        check("lighthouses flash white and are seen from 9 to 22 nautical miles, beacons burn", white && far1 && fires);
        check("the lights of ports are red or green and seen from 4 to 9", small && ports.equals(Set.of(CoastLights.Colour.RED, CoastLights.Colour.GREEN)));

        // asked by many at once
        SettlementIndex.open(null, null);
        CoastLights.Light busy = lights(0).stream().filter(l -> l.kind() != CoastLights.Kind.HARBOUR).findFirst().orElseThrow();
        asked.clear();
        ExecutorService many = Executors.newFixedThreadPool(6);
        Set<CoastLights.Site> same = Collections.synchronizedSet(new java.util.HashSet<>());
        for (int k = 0; k < 6; k++) many.execute(() -> same.add(CoastLights.onGround(busy)));
        many.shutdown();
        check("6 threads that ask for one light look at its ground once", many.awaitTermination(60, TimeUnit.SECONDS) && same.size() == 1 && asked.size() == 1);
        SettlementIndex.open(dir, null);
        asked.clear();
        int far = 0;
        for (int k = 0; k < 400; k++) {
            int x = (int) (SettlementIndex.unit(SettlementIndex.mix(1, k, 0)) * R), z = (int) (SettlementIndex.unit(SettlementIndex.mix(2, k, 0)) * R);
            for (CoastLights.Site s : CoastLights.near(x, z, 10)) if (Math.hypot(s.x() - x, s.z() - z) > 10) far++;
        }
        check("nobody is told of a light that is not there", far == 0);

        // worked out ahead of a player
        CoastLights.Light one1 = list.stream().filter(l -> l.kind() != CoastLights.Kind.HARBOUR).findFirst().orElseThrow();
        SettlementIndex.open(null, null);
        CoastLights.Light two1 = here(one1);
        SettlementIndex.in(-R, -R, 2 * R, 2 * R);
        int rounds = 0;
        for (Runnable w; rounds < 200 && (w = CoastLights.undecidedNear(one1.x(), one1.z(), 3000)) != null; rounds++) w.run();
        asked.clear();
        check("the lights near a player are worked out ahead, in " + rounds + " steps", rounds > 1 && rounds < 200 && CoastLights.peek(two1) != null && asked.isEmpty());

        // kept with the world
        SettlementIndex.close();
        device = 1.03f;
        SettlementIndex.open(dir, null);
        check("other values of the models: the kept lights stay", want.equals(all(2)));
        broken = true;
        List<CoastLights.Site> again = new ArrayList<>();
        for (CoastLights.Light l : list) again.add(CoastLights.onGround(here(l)));
        check("and stand where they stood, without looking at the ground", SettlementListCheck.text(again).equals(SettlementListCheck.text(sites)));
        SettlementIndex.close();
        SettlementIndex.open(null, null);
        check("(without the folder they would not)", !want.equals(all(2)));
        broken = false;
    }
}
