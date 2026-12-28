package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models; only their settings are read): the list of settlements on a made-up land. The same list in any order of asking
 * and from many threads; kept in a folder and read from there; damaged files; threads that may not wait; and ground that
 * could not be read, which must never count as "no place here".
 */
public class SettlementListCheck {
    private static final long SEED = 42;
    private static final int SCALE = 8, R = 16 * 256 * SCALE, FROM = -3, TO = 4;
    private static int bad;
    private static final AtomicInteger surveys = new AtomicInteger();
    /** Made-up values of the terrain models: a graphics card may give slightly other ones. */
    private static volatile float device = 1f;
    private static volatile boolean kept;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static float height(double row, double col) {
        return device * (float) (250 * Math.sin(row / 7) * Math.cos(col / 9) + 180 * Math.sin(row / 3.1 + col / 4.3) + 120);
    }

    private static float[][] survey(int ci0, int cj0, int n) {
        if (kept) throw new IllegalStateException("asked although kept");
        surveys.incrementAndGet();
        float[][] d = new float[6][n * n];
        for (int k = 0; k < n * n; k++) {
            int i = ci0 + k / n, j = cj0 + k % n, to = -1;
            float e = height(i, j), low = e;
            for (int q : new int[]{1, 3, 4, 6}) {
                float o = height(i + HydroNetwork.DI[q], j + HydroNetwork.DJ[q]);
                if (o < low) {
                    low = o;
                    to = q;
                }
            }
            float flow = (float) Math.pow(10, 3 * SettlementIndex.unit(SettlementIndex.mix(7, i, j)));
            d[0][k] = e;
            d[1][k] = d[2][k] = e - 20;
            d[3][k] = flow;
            d[4][k] = to;
            d[5][k] = e <= 0 ? HydroNetwork.SEA : flow > 5 ? HydroNetwork.RIVER : 0;
        }
        return d;
    }

    private static String region(int[] r) {
        StringBuilder s = new StringBuilder();
        for (SettlementIndex.Placed p : SettlementIndex.in(r[1] * R, r[0] * R, r[1] * R + R, r[0] * R + R)) s.append(text(p.s())).append('\n');
        return s.toString();
    }

    /** What a settlement is, without which of the opened worlds it was found in. */
    static String text(Object o) {
        return String.valueOf(o).replaceAll(", world=\\d+", "");
    }

    private static List<int[]> regions(int order) {
        List<int[]> l = new ArrayList<>();
        for (int i = FROM; i < TO; i++) for (int j = FROM; j < TO; j++) l.add(new int[]{i, j});
        if (order == 1) Collections.reverse(l);
        if (order > 1) Collections.shuffle(l, new Random(order));
        return l;
    }

    private static TreeMap<String, String> all(int order) {
        TreeMap<String, String> m = new TreeMap<>();
        for (int[] r : regions(order)) m.put(r[0] + " " + r[1], region(r));
        return m;
    }

    private static TreeMap<String, String> elsewhere(int order) throws InterruptedException {
        List<TreeMap<String, String>> l = new ArrayList<>();
        Thread t = new Thread(() -> l.add(all(order)));
        t.start();
        t.join();
        return l.get(0);
    }

    private static int rows(boolean sea) {
        return rows(sea, p -> new int[]{p.s().x(), p.s().z()});
    }

    private static int shown(boolean sea) {
        return rows(sea, p -> new int[]{SettlementIndex.about(p.s()).x(), SettlementIndex.about(p.s()).z()});
    }

    /** Share (%) of the towns inland, or the ports, in the fullest quarter of their cell (a port: of its fifth), across or down: near 25 where they stand anywhere. */
    private static int rows(boolean sea, java.util.function.Function<SettlementIndex.Placed, int[]> at) {
        int cell = sea ? SettlementIndex.cellBlocks() : SettlementIndex.coarseBlocks(), eighths = sea ? 40 : 8, n = 0;
        int[][] in = new int[2][8];
        for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, 4 * R, 4 * R)) {
            if (p.s().livelihood().bySea() != sea || !sea && p.s().kind() == SiteKind.LAND) continue;
            n++;
            for (int a = 0; a < 2; a++) in[a][Math.floorMod(at.apply(p)[a], cell) * eighths / cell % 8]++;
        }
        int most = 0;
        for (int[] v : in) for (int k = 0; k < 8; k++) most = Math.max(most, v[k] + v[(k + 7) & 7]);
        return n == 0 ? 100 : 100 * most / n;
    }

    private static List<Path> files(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.sorted().toList();
        }
    }

    // ground of the same shape for both searches: 30 m pixels, and one point for 8 of them
    private static float ground(double row, double col) {
        return (float) (40 * Math.sin(row / 32) + 30 * Math.cos(col / 40) + 5);
    }

    private static final SiteSearch.Ground LAND = (i, j, n, c) -> {
        float[] e = new float[n * n];
        for (int k = 0; k < e.length; k++) e[k] = ground(i + k / n, j + k % n);
        return new SiteSearch.Land(e, null);
    };
    private static final HarbourSites.Ground COAST = (i, j, n) -> {
        float[] e = new float[n * n];
        for (int k = 0; k < e.length; k++) e[k] = ground(8 * (i + k / n) + 3.5, 8 * (j + k % n) + 3.5);
        return e;
    };

    private static void failing(int times) {
        AtomicInteger left = new AtomicInteger(times);
        SiteSearch.setGround((i, j, n, c) -> {
            if (left.getAndDecrement() > 0) throw new IOException("a passing failure");
            return LAND.land(i, j, n, c);
        });
        HarbourSites.setGround((i, j, n) -> {
            if (left.getAndDecrement() > 0) throw new IOException("a passing failure");
            return COAST.fine(i, j, n);
        });
    }

    /** The loader's folders, which the config asks for. */
    static void game(Path dir) throws ReflectiveOperationException {
        Class<?> loader = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object it = loader.getField("INSTANCE").get(null);
        java.lang.reflect.Method m = loader.getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(it, dir);
        java.lang.reflect.Field f = loader.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(it, dir.resolve("config"));
        String castles = System.getProperty("castles");
        if (castles != null) castles(castles.equals("on"));
    }

    /** The game's blocks with their tags, which it binds itself only when it loads a world: without them no door is in the tag of the doors. */
    static void blocks() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        com.github.xandergos.terraindiffusionmc.village.building.WarmthCheck.tags();
        if (!net.minecraft.world.level.block.Blocks.OAK_DOOR.defaultBlockState().is(net.minecraft.tags.BlockTags.DOORS)) throw new IllegalStateException("the tags of the blocks are not bound");
    }

    /** Whether worlds have castles, whatever the default is; not saved. For checks of castles, which would find none and nothing wrong; -Dcastles=on or off for the others. */
    static void castles(boolean on) throws ReflectiveOperationException {
        java.lang.reflect.Field f = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.class.getDeclaredField("PROPERTIES");
        f.setAccessible(true);
        ((java.util.Properties) f.get(null)).setProperty("worldgen.castles", String.valueOf(on));
        if (Castles.enabled() != on) throw new IllegalStateException("the world has castles: " + Castles.enabled());
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("settlements");
        try {
            game(Path.of(args[0]));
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

    /** Where a village of 16 houses is founded on a plain with dunes, looked for from the middle of a coarse cell; {@code sand} by row and column of it. */
    private static SiteSearch.Site among(java.util.function.IntBinaryOperator sand) {
        SiteSearch.setGround((i, j, n, c) -> {
            float[] e = new float[n * n], d = new float[n * n];
            for (int k = 0; k < e.length; k++) {
                e[k] = 200;
                d[k] = sand.applyAsInt(i + k / n - 2560, j + k % n - 2560);
            }
            return new SiteSearch.Land(e, null, null, d);
        });
        return SiteSearch.best(new SiteSearch.Wish((2560 + 128) * SCALE, (2560 + 128) * SCALE, 64 * SCALE, 16, Livelihood.HERDING, 0.6f, 20f, 7, new SiteSearch.Area(), SiteKind.LAND));
    }

    /** No village in the middle of a sand sea; at its edge and between lone dunes there is one, and none on a dune. */
    private static void dunes() {
        java.util.function.IntBinaryOperator ridges = (r, c) -> Math.floorMod(c + r / 3, 20) < 8 ? 12 : 0;   // (two of five pixels, as in a field of cross ridges)
        check("no village in the middle of a sand sea", among(ridges) == null);
        SiteSearch.Site edge = among((r, c) -> c < 128 ? ridges.applyAsInt(r, c) : 0), lone = among((r, c) -> Math.floorMod(c, 24) < 5 && Math.floorMod(r, 24) < 6 ? 6 : 0), plain = among((r, c) -> 0);
        check("beside it there is one, " + (edge == null ? "none" : edge.x() / SCALE - 2560) + " pixels from its near side at 0, its edge at 128", edge != null && edge.x() / SCALE - 2560 >= 128);
        check("and one between lone dunes, " + (lone == null ? "none" : lone.buildings() + " of " + plain.buildings() + " houses"), lone != null && lone.buildings() == plain.buildings());
        int r = lone == null ? 0 : lone.z() / SCALE - 2560, c = lone == null ? 0 : lone.x() / SCALE - 2560;
        check("not on one of them", !(Math.floorMod(c, 24) < 5 && Math.floorMod(r, 24) < 6));
        SiteSearch.setGround(LAND);
    }

    /**
     * A sand sea over a town. In a world that has its place on record it stays where it is, to the block. In a new one it is
     * given up, its roads meet at the point it was listed at, and no neighbour stands elsewhere than it would without the sand.
     */
    private static void sandSea(Path dir) throws Exception {
        SettlementIndex.close();
        SiteSearch.setGround(LAND);
        SettlementIndex.open(dir, null);
        SettlementIndex.Placed town = null;
        for (SettlementIndex.Placed p : SettlementIndex.in(R / 4, R / 4, 3 * R / 4, 3 * R / 4))
            if (!p.s().livelihood().bySea() && (town == null || p.s().buildings() > town.s().buildings()) && SettlementIndex.onGround(p) != null) town = p;
        final int x = town.s().x(), z = town.s().z(), far = SettlementIndex.reach(town.s()) + 240;
        String stood = text(SettlementIndex.onGround(town)), about = text(SettlementIndex.about(town.s()));
        TreeMap<Long, String> round = new TreeMap<>();
        for (SettlementIndex.Placed p : SettlementIndex.in(x - R / 4, z - R / 4, x + R / 4, z + R / 4)) if (p.s().id() != town.s().id()) round.put(p.s().id(), text(SettlementIndex.onGround(p)));
        SettlementIndex.close();

        SiteSearch.Ground sand = (i, j, n, c) -> {
            float[] d = new float[n * n];
            for (int k = 0; k < d.length; k++) {
                int r = i + k / n, q = j + k % n;
                if (Math.max(Math.abs(q * SCALE - x), Math.abs(r * SCALE - z)) < far && Math.floorMod(q + r / 3, 20) < 8) d[k] = 12;
            }
            return new SiteSearch.Land(LAND.land(i, j, n, c).elev(), null, null, d);
        };
        SiteSearch.setGround(sand);
        SettlementIndex.open(dir, null);
        check("a town of " + town.s().buildings() + " houses with its place on record stays where it is when a sand sea lies there", stood.equals(text(SettlementIndex.onGround(town))) && about.equals(text(SettlementIndex.about(town.s()))));
        SettlementIndex.close();
        SettlementIndex.open(null, null);
        SettlementIndex.Placed now = null;
        int same = 0, moved = 0, in = 0;
        for (SettlementIndex.Placed p : SettlementIndex.in(x - R / 4, z - R / 4, x + R / 4, z + R / 4)) {
            if (p.s().id() == town.s().id()) {
                now = p;
                continue;
            }
            if (text(SettlementIndex.onGround(p)).equals(round.get(p.s().id()))) same++;
            else if (Math.max(Math.abs(p.x() - x), Math.abs(p.s().z() - z)) < far + SettlementIndex.reach(p.s()) + 240) in++;   // (the sand reaches into its own land)
            else moved++;
        }
        check("in a new world it is given up", now != null && SettlementIndex.onGround(now) == null && SettlementIndex.peek(now).decided());
        check("and its neighbours keep their places: " + same + " do, " + in + " at the edge of the sand do not, " + moved + " others do not", same > 5 && moved == 0 && same + in + moved == round.size());
        int roads = 0, meet = 0;
        for (RoadNetwork.Nb nb : RoadNetwork.neighbours(now.s())) {
            RoadNetwork.Link l = RoadNetwork.link(now.s(), nb).link();
            if (l == null) continue;
            boolean a = l.a.id() == now.s().id();
            RoadNetwork.Link g = RoadNetwork.standing(l, true, true);
            roads++;
            if (!g.joins() && Math.hypot((a ? g.pax : g.pbx - g.bShift) - x, (a ? g.paz : g.pbz) - z) < 30) meet++;
        }
        check("its " + roads + " roads still meet where it was listed", roads > 0 && meet == roads);
        SettlementIndex.close();
        SiteSearch.setGround(LAND);
    }

    private static void run(Path dir) throws Exception {
        SettlementIndex.setForTools(SCALE, SEED, 1);
        SiteClimate.setSource((i, j) -> new float[]{Math.max(1f, height(i, j) / device), (float) (11 - i / 8.0), 700f, 800f, 30f});
        SiteSurvey.source = SettlementListCheck::survey;

        TreeMap<String, String> list = all(0);
        int made = surveys.get(), places = list.values().stream().mapToInt(s -> (int) s.lines().count()).sum();
        System.out.println(places + " places in " + made + " regions");
        check("there are towns and villages", String.join("", list.values()).contains("RIVER_MOUTH") && String.join("", list.values()).contains("kind=LAND"));
        for (int o = 1; o < 4; o++) {
            SettlementIndex.clear();
            check("asked in order " + o + ": the same list", list.equals(all(o)));
        }
        SettlementIndex.clear();
        surveys.set(0);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger other = new AtomicInteger();
        for (int k = 0; k < 3; k++) for (int[] r : regions(4 + k)) pool.execute(() -> {
            if (!region(r).equals(list.get(r[0] + " " + r[1]))) other.incrementAndGet();
        });
        pool.shutdown();
        check("8 threads at once: finished, without waiting for one another for ever", pool.awaitTermination(60, TimeUnit.SECONDS));
        check("8 threads at once: the same list", other.get() == 0);
        check("8 threads at once: every region made once", surveys.get() == made);

        SettlementIndex.open(dir, Thread.currentThread());
        surveys.set(0);
        SettlementIndex.missed();
        check("the main thread is told that nothing is known yet", String.join("", all(0).values()).isEmpty() && SettlementIndex.missed());
        check("known() makes nothing", SettlementIndex.known(-R, -R, R, R).isEmpty() && surveys.get() == 0);
        check("another thread makes the list", list.equals(elsewhere(2)));
        SettlementIndex.missed();
        check("then the main thread has all of it", list.equals(all(1)) && !SettlementIndex.missed());
        SettlementIndex.close();

        kept = true;
        SettlementIndex.open(dir, null);
        check("read from the folder, nothing made", list.equals(all(3)));
        SettlementIndex.close();
        kept = false;
        device = 1.03f;
        SettlementIndex.open(dir, null);
        check("other values of the models: the kept list stays", list.equals(all(0)));
        SettlementIndex.close();
        SettlementIndex.open(null, null);
        check("(without the folder it would not)", !list.equals(all(0)));
        device = 1f;

        List<Path> files = files(dir);
        for (int k = 0; k < files.size(); k++) {
            byte[] b = Files.readAllBytes(files.get(k));
            switch (k % 4) {
                case 0 -> Files.delete(files.get(k));
                case 1 -> Files.write(files.get(k), Arrays.copyOf(b, b.length / 2));
                case 2 -> {
                    b[b.length / 3] ^= 5;
                    Files.write(files.get(k), b);
                }
                default -> Files.write(files.get(k), new byte[k % 7]);
            }
        }
        surveys.set(0);
        SettlementIndex.open(dir, null);
        check("missing and damaged files are made anew", list.equals(all(1)) && surveys.get() == files.size());
        SettlementIndex.close();

        // ground: found, none, not read
        for (Livelihood by : new Livelihood[]{Livelihood.FARMING, Livelihood.HARBOUR}) {
            failing(0);
            SettlementIndex.open(null, null);
            SettlementIndex.Placed p = SettlementIndex.in(-R, -R, R, R).stream()
                    .filter(q -> q.s().livelihood() == by && SettlementIndex.onGround(q) != null).skip(2).findFirst().orElseThrow();
            SettlementIndex.Placed right = SettlementIndex.onGround(p);
            failing(1);
            SettlementIndex.open(dir, null);
            SettlementIndex.missed();
            check(by + ": ground that fails once decides nothing", SettlementIndex.onGround(p) == null && SettlementIndex.missed() && !SettlementIndex.peek(p).decided());
            SettlementIndex.close();
            SettlementIndex.open(dir, null);
            check(by + ": and is not written", !SettlementIndex.peek(p).decided());
            check(by + ": the next time the settlement stands where it belongs", text(right).equals(text(SettlementIndex.onGround(p))));
            SettlementIndex.close();
            failing(Integer.MAX_VALUE);
            SettlementIndex.open(dir, null);
            check(by + ": its site is read from the folder", text(right).equals(text(SettlementIndex.onGround(p))));
            SettlementIndex.close();
        }
        dunes();
        sandSea(dir.resolveSibling("sand"));
        // what one place costs, and in which order they are worked out ahead of a player
        List<int[]> asked = new ArrayList<>();
        SiteSearch.setGround((i, j, n, c) -> {
            asked.add(c);
            // (a river's mouth somewhere in every square, on the shore if there is one)
            double u = SettlementIndex.unit(SettlementIndex.mix(5, c[0], c[1])), v = SettlementIndex.unit(SettlementIndex.mix(6, c[0], c[1]));
            int row = c[0] * 256 + (int) (u * 256), col = c[1] * 256 + (int) (v * 256);
            for (int k = 0; k < 256; k++) {
                int q = c[1] * 256 + Math.floorMod(col + k, 256);
                if (ground(row, q) > 0 && ground(row, q + 1) <= 0) {
                    col = q;
                    break;
                }
            }
            int s = SettlementIndex.scale();
            return new SiteSearch.Land(LAND.land(i, j, n, c).elev(), null, List.of(new SiteFeature(SiteKind.RIVER_MOUTH, col * s, row * s, 10, 0f, 1f, 0.9f)));
        });
        SettlementIndex.open(Files.createTempDirectory("sites"), null);
        SettlementIndex.in(0, 0, R, R);
        int before = -1, worked = 0;
        boolean sorted = true, one = true, near = true, circle = true;
        int mouths = 0, lost = 0;
        for (SettlementIndex.Undecided u; (u = SettlementIndex.undecidedNear(R / 2, R / 2, 3000)) != null; worked++) {
            asked.clear();
            sorted &= u.blocks() >= before;
            before = u.blocks();
            SettlementIndex.Placed q = SettlementIndex.onGround(u.place());
            one &= asked.size() == 1 || u.place().s().livelihood().bySea() && asked.size() <= 4;
            for (int[] c : asked) one &= c[2] == c[0] + 1 && c[3] == c[1] + 1;
            near &= q == null || Math.abs(q.s().x() - u.place().s().x()) <= SettlementIndex.reach(u.place().s()) && Math.abs(q.s().z() - u.place().s().z()) <= SettlementIndex.reach(u.place().s());
        }
        // whoever asks at the edge of a settlement finds it, wherever in its reach it stands
        List<SettlementIndex.Placed> some = new ArrayList<>();
        for (SiteKind k : SiteKind.values()) SettlementIndex.in(0, 0, 2 * R, R).stream().filter(p -> p.s().kind() == k).limit(k == SiteKind.RIVER_MOUTH ? 12 : 4).forEach(some::add);
        for (SettlementIndex.Placed p : some) {
            SettlementIndex.Placed q = SettlementIndex.onGround(p);
            if (q == null) continue;
            if (q.s().kind() == SiteKind.RIVER_MOUTH) mouths++;
            SettlementIndex.About a = SettlementIndex.about(p.s());
            circle &= Math.hypot(a.x() - q.s().x(), a.z() - q.s().z()) <= a.radius();
            for (int e = 0; e < 8; e++) {
                int x = (int) (q.s().x() + Math.cos(e * Math.PI / 4) * (q.s().radius() - 2)), z = (int) (q.s().z() + Math.sin(e * Math.PI / 4) * (q.s().radius() - 2));
                if (!SettlementIndex.near(x, z, 0).contains(q)) lost++;
            }
        }
        check(mouths + " towns stand at a river's mouth", mouths > 2);
        check("every settlement is found from all its edges, " + lost + " not", lost == 0);
        check("and stands inside the circle a map draws for it", circle);
        check(worked + " places within 3,000 blocks are worked out, the nearest first", worked > 3 && sorted);
        check(rows(false) + " % of the towns inland and " + rows(true) + " % of the ports would share a row or a column of a map, now " + shown(false) + " % and " + shown(true) + " %",
                shown(false) < 35 && shown(true) < 35);
        check("each from the ground of one coarse cell, a landing place from a second at most", one);
        check("and within its reach", near);
        SettlementIndex.close();
        SiteSearch.setGround((i, j, n, c) -> new SiteSearch.Land(new float[n * n], null));   // open sea
        SettlementIndex.open(dir, null);
        SettlementIndex.Placed sea = SettlementIndex.in(R, R, 2 * R, 2 * R).stream().filter(q -> q.s().livelihood() == Livelihood.FARMING).findFirst().orElseThrow();
        check("no ground is an answer", SettlementIndex.onGround(sea) == null && SettlementIndex.peek(sea).decided());
        SettlementIndex.close();
        failing(0);
        SettlementIndex.open(dir, null);
        check("and is kept", SettlementIndex.onGround(sea) == null && SettlementIndex.peek(sea).decided());

        boolean[] turned = {false};
        Thread models = new Thread(() -> turned[0] = SettlementIndex.in(90 * R, 0, 91 * R, R).isEmpty() && SettlementIndex.missed(), "terrain-diffusion-inference");
        models.start();
        models.join(5000);
        check("the thread of the terrain models is turned away and does not hang", turned[0] && !models.isAlive());
        SettlementIndex.close();
    }
}
