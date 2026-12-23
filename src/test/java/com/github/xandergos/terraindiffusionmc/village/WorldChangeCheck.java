package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import net.minecraft.world.level.block.Blocks;

/**
 * Self-checking test (run its main with a game folder): work on the settlements of one world that ends after another one has
 * been opened leaves no trace there. A worker of world A is held at the last ground it reads, B is opened, the worker goes on,
 * and B's folder, its maps and its book are byte for byte those of a B opened alone; A, opened again, is what it would have been.
 * On the made-up coast of {@link CoastLightsCheck}, with hills for castles.
 */
public final class WorldChangeCheck {
    private static final int SCALE = 8, R = 16 * 256 * SCALE;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    // ---- the worker that is held

    private static volatile Thread late;
    private static volatile int steps, stop;
    private static volatile CountDownLatch held, go;

    /** Whatever reads made-up ground comes by here. */
    private static void step() {
        if (Thread.currentThread() != late || ++steps != stop) return;
        held.countDown();
        try {
            go.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void land() {
        CoastLightsCheck.crags = 70;
        CoastLightsCheck.world();
        SiteSurvey.Source survey = SiteSurvey.source;
        SiteSurvey.source = (i, j, n) -> {
            step();
            return survey.survey(i, j, n);
        };
        SiteSearch.setGround((i, j, n, c) -> {
            step();
            return CoastLightsCheck.land(i, j, n, c);
        });
        HarbourSites.setGround((i, j, n) -> {
            step();
            float[] e = new float[n * n];
            for (int k = 0; k < e.length; k++) e[k] = CoastLightsCheck.ground(8 * (i + k / n) + 4, 8 * (j + k % n) + 4);
            return e;
        });
        Terrain.source = (x, z, t) -> {
            step();
            return LightStandCheck.tile(x, z, t);
        };
        Country.source = (x, z) -> {
            step();
            return LightStandCheck.sheet(x, z);
        };
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();
    }

    // ---- a world, as the game opens and closes it

    private static SettlementBook book;

    private static void open(Path w, long seed) throws Exception {
        SettlementIndex.setForTools(SCALE, seed, 1);
        SettlementIndex.open(w.resolve("settlements"), null);
        TownMap.open(w.resolve("settlement_maps"));
        book = new SettlementBook();
        Field f = SettlementBook.class.getDeclaredField("open");
        f.setAccessible(true);
        f.set(null, book);
    }

    private static void close(Path w) throws Exception {
        book.take();   // (the server's last ticks)
        List<SettlementBook.Place> all = new ArrayList<>(places(book).values());
        all.sort(Comparator.comparingLong(SettlementBook.Place::id));
        StringBuilder s = new StringBuilder();
        for (SettlementBook.Place p : all) s.append(p).append('\n');
        Files.createDirectories(w);
        Files.writeString(w.resolve("book.txt"), s);
        SettlementIndex.close();
        SettlementBook.close();
        TownMap.open(null);
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, SettlementBook.Place> places(SettlementBook b) throws ReflectiveOperationException {
        Field f = SettlementBook.class.getDeclaredField("places");
        f.setAccessible(true);
        return (Map<Long, SettlementBook.Place>) f.get(b);
    }

    private static Map<String, String> files(Path w) throws IOException {
        Map<String, String> m = new TreeMap<>();
        try (Stream<Path> l = Files.walk(w)) {
            for (Path p : l.filter(Files::isRegularFile).toList()) m.put(w.relativize(p).toString(), HexFormat.of().formatHex(Files.readAllBytes(p)));
        }
        return m;
    }

    private static String difference(Map<String, String> a, Map<String, String> b) {
        StringBuilder s = new StringBuilder();
        for (String f : a.keySet()) if (!b.containsKey(f)) s.append(" -").append(f);
        for (String f : b.keySet()) if (!a.containsKey(f)) s.append(" +").append(f);
            else if (!a.get(f).equals(b.get(f))) s.append(" ~").append(f);
        return s.toString();
    }

    // ---- the work: every kind of thing that is kept

    private static CoastLights.Light head() {
        return CoastLights.in(0, 0, R, R).stream().filter(l -> l.kind() != CoastLights.Kind.HARBOUR && CoastLights.onGround(l) != null).findFirst().orElseThrow();
    }

    /** A port with a light that has a plan, where it stands. */
    private static SettlementIndex.Settlement port(int k) {
        return CoastLights.in(0, 0, R, R).stream().filter(l -> l.kind() == CoastLights.Kind.HARBOUR).map(l -> SettlementIndex.onGround(l.port())).filter(p -> p != null)
                .skip(k).findFirst().orElseThrow().s();
    }

    /** The next seed on whose coast there is one of everything that is asked for here. */
    private static long seed(long from) {
        for (long s = from; s < from + 60; s++) {
            SettlementIndex.setForTools(SCALE, s, 1);
            SettlementIndex.open(null, null);
            if (Castles.in(0, 0, R, R).isEmpty()) continue;
            try {
                castle();
                monastery();
                head();
                port(0);
                return s;
            } catch (java.util.NoSuchElementException e) {
                // the next one
            }
        }
        throw new IllegalStateException("no coast with everything from " + from + " on");
    }

    private interface Work {
        void run() throws Exception;
    }

    /**
     * What a player's game would ask for, each kind once, and where every settlement of the region stands: a worker that goes on
     * may ask the new world a question, and gets its true answer, which is then kept.
     */
    private static void all() {
        for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, R, R)) SettlementIndex.onGround(p);
        for (Monasteries.Monastery m : Monasteries.in(0, 0, R, R)) Monasteries.onGround(m);
        CoastLights.Light l = head();
        CoastLights.Site s = CoastLights.onGround(l);
        LightStand.near(s.x() >> 4, s.z() >> 4);
        SettlementPlanner.plan(port(0));
        for (Monasteries.Monastery m : Monasteries.in(0, 0, R, R)) Monasteries.onGround(m);
        for (Castles.Castle c : Castles.in(0, 0, R, R)) Castles.onGround(c);
        Monasteries.Site m = monastery();
        MonasteryStand.near(m.x() >> 4, m.z() >> 4);
        Castles.Site c = castle();
        CastleStand.near(c.x() >> 4, c.z() >> 4);
    }

    private static Monasteries.Site monastery() {
        return Monasteries.in(0, 0, R, R).stream().map(Monasteries::onGround).filter(s -> s != null).findFirst().orElseThrow();
    }

    private static Castles.Site castle() {
        return Castles.in(0, 0, R, R).stream().map(Castles::onGround).filter(s -> s != null).findFirst().orElseThrow();
    }

    private static final String[] KINDS = {"a region of the list", "the lights of a coast", "where a settlement stands", "where a light stands", "a light that is built", "the monasteries of a region", "where a monastery stands",
            "a monastery that is built", "the castles of a region", "where a castle stands", "a castle that is built", "the plan of a port"};

    /** One kind of it, for the worker; what it needs is made first. */
    private static Work one(int kind) {
        return switch (kind) {
            case 0 -> () -> SettlementIndex.in(0, 0, R, R);
            case 1 -> () -> CoastLights.in(0, 0, R, R);
            case 2 -> {
                SettlementIndex.Placed p = SettlementIndex.in(0, 0, R, R).getFirst();
                yield () -> SettlementIndex.onGround(p);
            }
            case 3 -> {
                CoastLights.Light l = CoastLights.in(0, 0, R, R).stream().filter(q -> q.kind() != CoastLights.Kind.HARBOUR).findFirst().orElseThrow();
                yield () -> CoastLights.onGround(l);
            }
            case 4 -> {
                CoastLights.Site s = CoastLights.onGround(head());
                yield () -> LightStand.near(s.x() >> 4, s.z() >> 4);
            }
            case 5 -> () -> Monasteries.in(0, 0, R, R);
            case 6 -> {
                Monasteries.Monastery m = Monasteries.in(0, 0, R, R).getFirst();
                yield () -> Monasteries.onGround(m);
            }
            case 7 -> {
                Monasteries.Site s = monastery();
                yield () -> MonasteryStand.near(s.x() >> 4, s.z() >> 4);
            }
            case 8 -> () -> Castles.in(0, 0, R, R);
            case 9 -> {
                Castles.Castle c = Castles.in(0, 0, R, R).getFirst();
                yield () -> Castles.onGround(c);
            }
            case 10 -> {
                Castles.Site s = castle();
                yield () -> CastleStand.near(s.x() >> 4, s.z() >> 4);
            }
            default -> {
                SettlementIndex.Settlement s = port(0);
                yield () -> SettlementPlanner.plan(s);
            }
        };
    }

    private static Thread worker(Work w, int at) {
        steps = 0;
        stop = at;
        held = new CountDownLatch(1);
        go = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try {
                w.run();
            } catch (Throwable e) {
                System.out.println("   the worker ended with " + e);
            }
        }, "late worker");
        late = t;
        t.start();
        return t;
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("worlds");
        long t0 = System.nanoTime();
        try {
            SettlementListCheck.game(Path.of(args[0]));
            SettlementListCheck.castles(true);
            SettlementListCheck.blocks();
            Field f = WorldScaleManager.class.getDeclaredField("currentScale");
            f.setAccessible(true);
            f.set(null, SCALE);
            land();
            final long A = seed(42), B = seed(A + 1);
            System.out.println("   world A has the seed " + A + ", B " + B);
            Path alone = tmp.resolve("alone");
            open(alone, B);
            all();
            close(alone);
            Map<String, String> want = files(alone);
            Path first = tmp.resolve("first");
            open(first, A);
            all();
            close(first);
            Map<String, String> wantA = files(first);
            System.out.println("   B alone: " + want.keySet());
            check("the two worlds are different ones, with lists, lights, maps and a book", want.keySet().stream().anyMatch(s -> s.contains("maps")) && want.get("book.txt").length() > 50
                    && !want.get("book.txt").equals(wantA.get("book.txt")) && difference(want, wantA).contains("~settlements"));

            for (int kind = 0; kind < KINDS.length; kind++) {
                Path x = tmp.resolve("count" + kind);
                open(x, A);
                Thread t = worker(one(kind), -1);
                t.join();
                int last = steps;
                close(x);
                for (boolean before : new boolean[]{false, true}) {   // B's own work before the worker goes on, and after it
                    Path a = tmp.resolve("a" + kind + before), b = tmp.resolve("b" + kind + before);
                    open(a, A);
                    t = worker(one(kind), last);
                    boolean at = held.await(60, TimeUnit.SECONDS);
                    close(a);
                    open(b, B);
                    if (!before) all();
                    go.countDown();
                    t.join(60_000);
                    if (before) all();
                    close(b);
                    String d = difference(want, files(b));
                    check(KINDS[kind] + ", held at step " + last + ", ended " + (before ? "before" : "after") + " B's own work: B is as if alone" + d, last > 0 && at && !t.isAlive() && d.isEmpty());
                    if (before) continue;
                    open(a, A);
                    all();
                    close(a);
                    d = difference(wantA, files(a));
                    check(KINDS[kind] + ": and A, opened again, is as if never closed" + d, d.isEmpty());
                }
            }
        } finally {
            SettlementIndex.close();
            TownMap.open(null);
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.printf("%s, %.0f s%n", bad == 0 ? "ALL PASS" : bad + " FAILED", (System.nanoTime() - t0) / 1e9);
        System.exit(bad == 0 ? 0 : 1);
    }

    private WorldChangeCheck() {
    }
}
