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
 * On the made-up coast of {@link CoastLightsCheck}, with hills for castles. A second argument names the kinds of work to try, as 4,7.
 */
public final class WorldChangeCheck {
    static final int SCALE = 8, R = 16 * 256 * SCALE;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    // ---- the worker that is held

    static volatile Thread late;
    static volatile int steps, stop;
    static volatile CountDownLatch held, go;

    /** What reading ground is besides, for {@link ClosingWorkCheck}. */
    static volatile Runnable read = () -> {
    };

    /** Whatever reads made-up ground comes by here. */
    private static void step() {
        if (Thread.currentThread() == late && ++steps == stop) {
            held.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        read.run();
    }

    static void land() {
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

    static void open(Path w, long seed) throws Exception {
        SettlementIndex.setForTools(SCALE, seed, 1);
        SettlementIndex.open(w.resolve("settlements"), null);
        TownMap.open(w.resolve("settlement_maps"));
        book = new SettlementBook();
        Field f = SettlementBook.class.getDeclaredField("open");
        f.setAccessible(true);
        f.set(null, book);
    }

    static void close(Path w) throws Exception {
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

    /** A tile through which a road of the first world leads, away from what is asked for. */
    private static RoadTile withRoads() {
        int T = Terrain.size();
        for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, R, R))
            for (RoadNetwork.PlacedLink l : RoadNetwork.linksOf(p.s())) {
                int k = l.l().xs.length / 2;
                RoadTile r = RoadTile.tile(Math.floorDiv((int) l.l().xs[k], T) * T, Math.floorDiv((int) l.l().zs[k], T) * T);
                if (!r.passes.isEmpty() && about.stream().allMatch(q -> Math.max(Math.abs(r.x0 - q[0]), Math.abs(r.z0 - q[1])) > q[2] + 2 * T)) return r;
            }
        throw new IllegalStateException("no road in the first world");
    }

    /** Writes a tile into a world's book, over what is there: the mod itself never does. */
    private static void write(Home h, int x, int z, RoadTile r) throws ReflectiveOperationException {
        Class<?> b = RoadBook.class, g = Class.forName(b.getName() + "$Region");
        java.lang.reflect.Method region = b.getDeclaredMethod("region", Home.class, int.class, int.class), of = g.getDeclaredMethod("of", int.class),
                bytes = b.getDeclaredMethod("bytes", RoadBook.Tile.class), keep = b.getDeclaredMethod("keep", Home.class, int.class, int.class, g), later = b.getDeclaredMethod("later", Runnable.class);
        for (var m : List.of(region, of, bytes, keep, later)) m.setAccessible(true);
        later.invoke(null, (Runnable) () -> {
            try {
                Object q = region.invoke(null, h, x, z);
                @SuppressWarnings("unchecked") Map<Long, byte[]> tiles = (Map<Long, byte[]>) of.invoke(q, 0);
                tiles.put(SettlementIndex.key(Math.floorDiv(x, Terrain.size()), Math.floorDiv(z, Terrain.size())), (byte[]) bytes.invoke(null, RoadBook.Tile.of(r)));
                keep.invoke(null, h, x, z, q);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static final String ROADS = ".*w\\.-?\\d+\\.-?\\d+\\.dat";

    /** What the roads written down in one file say, by kind and number, in the order of the file. */
    private static Map<String, String> roads(byte[] b) throws IOException {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        try (var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(b, 16, b.length - 24))) {
            for (int n = in.readInt(); n > 0; n--) {
                int kind = in.readByte();
                long id = in.readLong();
                m.put(kind == 0 ? "tile " + (id >> 32) * Terrain.size() + "," + (int) id * Terrain.size() : (kind == 1 ? "settlement " : "way ") + id, HexFormat.of().formatHex(in.readNBytes(in.readInt())));
            }
        }
        return m;
    }

    /** How many entries of roads are the same in two folders, have another value, are too many, are missing; those that differ are printed, and from which byte on other files do. */
    static int[] compare(Map<String, String> a, Map<String, String> b) {
        int[] n = new int[4];
        for (String f : new java.util.TreeSet<>(b.keySet())) {
            String u = a.getOrDefault(f, ""), v = b.get(f);
            if (f.matches(ROADS)) {
                Map<String, String> x = entries(u), y = entries(v);
                java.util.Set<String> ids = new java.util.TreeSet<>(x.keySet());
                ids.addAll(y.keySet());
                for (String id : ids) {
                    String p = x.get(id), q = y.get(id);
                    int k = p == null ? 2 : q == null ? 3 : p.equals(q) ? 0 : 1;
                    n[k]++;
                    if (k > 0) System.out.println("     " + f + ", " + id + (k == 1 ? " has another value: " : k == 2 ? " is too many: " : " is missing: ") + brief(p) + " | " + brief(q));
                }
                if (!u.equals(v) && x.equals(y)) System.out.println("     " + f + ": the same entries in another order");
            } else if (!u.equals(v)) {
                int i = 0;
                while (i < u.length() && i < v.length() && u.charAt(i) == v.charAt(i)) i++;
                System.out.println("     " + f + ": " + u.length() / 2 + " and " + v.length() / 2 + " bytes, unlike from " + i / 2);
            }
        }
        System.out.println("     entries of roads compared: " + n[0] + " the same, " + n[1] + " with another value, " + n[2] + " too many, " + n[3] + " missing");
        return n;
    }

    private static Map<String, String> entries(String file) {
        Map<String, String> m = new TreeMap<>();
        for (String e : file.split("\n")) if (!e.isEmpty()) m.put(e.substring(0, e.lastIndexOf(' ')), e.substring(e.lastIndexOf(' ') + 1));
        return m;
    }

    private static String brief(String hex) {
        return hex == null ? "-" : hex.length() / 2 + " bytes " + hex.substring(0, Math.min(40, hex.length()));
    }

    static Map<String, String> files(Path w) throws IOException {
        Map<String, String> m = new TreeMap<>();
        try (Stream<Path> l = Files.walk(w)) {
            for (Path p : l.filter(Files::isRegularFile).toList()) {
                String n = w.relativize(p).toString();
                byte[] b = Files.readAllBytes(p);
                m.put(n, n.matches(ROADS) ? roads(b).entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(java.util.stream.Collectors.joining("\n")) : HexFormat.of().formatHex(b));
            }
        }
        return m;
    }

    static String difference(Map<String, String> a, Map<String, String> b) {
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
    static SettlementIndex.Settlement port(int k) {
        return CoastLights.in(0, 0, R, R).stream().filter(l -> l.kind() == CoastLights.Kind.HARBOUR).map(l -> SettlementIndex.onGround(l.port())).filter(p -> p != null)
                .skip(k).findFirst().orElseThrow().s();
    }

    /** The next seed on whose coast there is one of everything that is asked for here. */
    static long seed(long from) {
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

    interface Work {
        void run() throws Exception;
    }

    /**
     * What a player's game would ask for, each kind once, and where every settlement of the region stands and the roads about
     * what is built in the first world: a worker that goes on may ask the new world a question, and gets its true answer,
     * which is then kept.
     */
    static void all() {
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
        int T = Terrain.size();
        for (int[] q : about)
            for (int z = Math.floorDiv(q[1] - q[2], T) * T; z < q[1] + q[2]; z += T) for (int x = Math.floorDiv(q[0] - q[2], T) * T; x < q[0] + q[2]; x += T) RoadTile.tile(x, z);
    }

    /** What is built in the first world, {x, z, half a side of the ground looked at}. */
    static List<int[]> about = List.of();

    static List<int[]> about() {
        CoastLights.Site l = CoastLights.onGround(head());
        Monasteries.Site m = monastery();
        Castles.Site c = castle();
        SettlementIndex.Settlement p = port(0);
        return List.of(new int[]{l.x(), l.z(), 112}, new int[]{m.x(), m.z(), m.radius() + LoneStand.ROUND}, new int[]{c.x(), c.z(), c.radius() + LoneStand.ROUND}, new int[]{p.x(), p.z(), p.coreRadius() + 320});
    }

    private static Monasteries.Site monastery() {
        return Monasteries.in(0, 0, R, R).stream().map(Monasteries::onGround).filter(s -> s != null).findFirst().orElseThrow();
    }

    private static Castles.Site castle() {
        return Castles.in(0, 0, R, R).stream().map(Castles::onGround).filter(s -> s != null).findFirst().orElseThrow();
    }

    private static final String PLANTED = "roads of A written into B on purpose";
    static final String[] KINDS = {"a region of the list", "the lights of a coast", "where a settlement stands", "where a light stands", "a light that is built", "the monasteries of a region", "where a monastery stands",
            "a monastery that is built", "the castles of a region", "where a castle stands", "a castle that is built", "the plan of a port", PLANTED, "the roads of a tile"};

    /** One kind of it, for the worker; what it needs is made first. */
    static Work one(int kind) {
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
                Terrain.clear();   // (its ground was read when the place was chosen; later it is made again)
                yield () -> MonasteryStand.near(s.x() >> 4, s.z() >> 4);
            }
            case 8 -> () -> Castles.in(0, 0, R, R);
            case 9 -> {
                Castles.Castle c = Castles.in(0, 0, R, R).getFirst();
                yield () -> Castles.onGround(c);
            }
            case 10 -> {
                Castles.Site s = castle();
                Terrain.clear();
                yield () -> CastleStand.near(s.x() >> 4, s.z() >> 4);
            }
            case 11 -> {
                SettlementIndex.Settlement s = port(0);
                yield () -> SettlementPlanner.plan(s);
            }
            case 13 -> {
                RoadTile r = withRoads();
                RoadTile.clear();
                Terrain.clear();
                yield () -> RoadTile.tile(r.x0, r.z0);
            }
            // (so that this check is seen to find what it looks for: an entry too many, and one with another value)
            default -> {
                RoadTile r = withRoads();
                CoastLights.Site l = CoastLights.onGround(head());
                int T = Terrain.size(), x = Math.floorDiv(l.x(), T) * T, z = Math.floorDiv(l.z(), T) * T;
                yield () -> {
                    step();
                    SettlementIndex.checkStamp();   // (the mod notes roads for a world only once its settings have been looked at)
                    RoadBook.note(Home.now(), r.x0, r.z0, r);
                    write(Home.now(), x, z, r);
                };
            }
        };
    }

    static Thread worker(Work w, int at) {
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
            SettlementIndex.setForTools(SCALE, A, 1);
            SettlementIndex.open(null, null);
            about = about();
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

            for (int kind : args.length > 1 ? java.util.Arrays.stream(args[1].split(",")).mapToInt(Integer::parseInt).toArray() : java.util.stream.IntStream.range(0, KINDS.length).toArray()) {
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
                    int[] n = compare(want, files(b));
                    if (KINDS[kind].equals(PLANTED)) {
                        check(PLANTED + ", " + (before ? "before" : "after") + " B's own work, are found, one too many and one with another value:" + d, at && !t.isAlive() && n[1] == 1 && n[2] == 1);
                        continue;
                    }
                    check(KINDS[kind] + ", held at step " + last + ", ended " + (before ? "before" : "after") + " B's own work: B is as if alone" + d, n[0] > 0 && last > 0 && at && !t.isAlive() && d.isEmpty());
                    if (before || kind == 13) continue;   // (to find a road, A has been asked for more than the one it would be compared with)
                    open(a, A);
                    all();
                    close(a);
                    d = difference(wantA, files(a));
                    compare(wantA, files(a));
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
