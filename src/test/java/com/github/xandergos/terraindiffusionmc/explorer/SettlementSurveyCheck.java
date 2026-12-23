package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.village.CoastLights;
import com.github.xandergos.terraindiffusionmc.village.CoastLightsCheck;
import com.github.xandergos.terraindiffusionmc.village.MadeUpLand;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models; only their settings are read): the
 * thread that surveys settlements for the explorer, on a made-up land. What it does for a wish, when nobody asks any more,
 * when the world closes under it, and when another world is opened while it works.
 */
public class SettlementSurveyCheck {
    private static final int SCALE = 8;
    private static final long T0 = System.nanoTime();
    private static int bad;
    private static volatile String world = "A";
    private static final AtomicInteger runs = new AtomicInteger();

    private static void check(String what, boolean ok) {
        System.out.printf("%5.1f s %s %s%n", (System.nanoTime() - T0) / 1e9, ok ? "PASS" : "FAIL", what);
        if (!ok) bad++;
    }

    private static boolean within(double seconds, BooleanSupplier what) throws InterruptedException {
        long end = System.nanoTime() + (long) (seconds * 1e9);
        while (System.nanoTime() < end) {
            if (what.getAsBoolean()) return true;
            Thread.sleep(50);
        }
        return what.getAsBoolean();
    }

    private static boolean working() {
        return Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().equals("terrain-explorer-settlements"));
    }

    private static void play(String name, long seed) {
        SettlementIndex.close();
        MadeUpLand.use(SCALE, seed);
        SettlementIndex.open(null, null);
        world = name;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> square(int a, int b, String who) {
        Map<String, Object> d = ExplorerSettlements.areas(List.of(new int[]{a, b}), 0, false, 1000, who, ExplorerSettlements.Eyes.ALL);
        return ((Map<String, Map<String, Object>>) d.get("squares")).get(a + ":" + b);
    }

    private static boolean surveyed(int a, int b, String who) {
        return !square(a, b, who).containsKey("open");
    }

    /** The places the explorer shows in a square, and those of the list itself. */
    @SuppressWarnings("unchecked")
    private static boolean right(int a, int b) {
        TreeSet<String> shown = new TreeSet<>(), listed = new TreeSet<>();
        for (Map<String, Object> m : (List<Map<String, Object>>) square(a, b, null).get("places")) shown.add((String) m.get("id"));
        int n = ExplorerSettlements.size();
        for (SettlementIndex.Placed p : SettlementIndex.in(b * n, a * n, (b + 1) * n, (a + 1) * n)) listed.add(ExplorerSettlements.id(p.s()));
        return !listed.isEmpty() && shown.equals(listed);
    }

    public static void main(String[] args) throws Exception {
        Class<?> loader = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object it = loader.getField("INSTANCE").get(null);
        java.lang.reflect.Method m = loader.getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(it, Path.of(args[0]));
        java.lang.reflect.Field f = loader.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(it, Path.of(args[0]).resolve("config"));
        f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, SCALE);
        ExplorerSettlements.worldKey = () -> {
            if (world == null) throw new IllegalStateException("no world");
            return world;
        };
        ExplorerSettlements.idleS = 2;
        com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution();   // (reads the models' settings, which takes a while the first time)
        run();
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** The answer for square (0, 0) with its roads and lights. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> coast(String who, ExplorerSettlements.Eyes eyes) {
        return ((Map<String, Map<String, Object>>) ExplorerSettlements.areas(List.of(new int[]{0, 0}), 0, true, 1000, who, eyes).get("squares")).get("0:0");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> lit(ExplorerSettlements.Eyes eyes) {
        return (List<Map<String, Object>>) coast(null, eyes).get("lights");
    }

    private static void lights() throws Exception {
        SettlementIndex.close();
        CoastLightsCheck.world();
        Path dir = java.nio.file.Files.createTempDirectory("lit");
        SettlementIndex.open(dir, null);
        world = "C";
        ExplorerSettlements.Eyes all = ExplorerSettlements.Eyes.ALL;
        check("the lights are not known at first, and the answer says so", coast("page map", all).containsKey("lights_open") && lit(all).isEmpty());
        check("they are worked out while the page asks", within(60, () -> !coast("page map", all).containsKey("lights_open")));
        int n = ExplorerSettlements.size();
        TreeSet<String> want = new TreeSet<>(), got = new TreeSet<>();
        List<CoastLights.Light> list = CoastLights.in(0, 0, n, n).stream().filter(l -> l.kind() != CoastLights.Kind.HARBOUR).toList();
        for (CoastLights.Light l : list) want.add(Long.toHexString(l.id()));
        for (Map<String, Object> m : lit(all)) got.add((String) m.get("id"));
        check(got.size() + " lights, those of the headlands and none of a port", !got.isEmpty() && got.equals(want));
        check("possible, with how far off they may stand", lit(all).stream().allMatch(m -> m.get("state").equals("possible") && m.containsKey("about") && !m.containsKey("colour")));
        int gone = 0;
        boolean right = true;
        CoastLights.Light one = null;
        for (CoastLights.Light l : list) {
            CoastLights.Site s = CoastLights.onGround(l);
            Map<String, Object> m = lit(all).stream().filter(q -> q.get("id").equals(Long.toHexString(l.id()))).findFirst().orElse(null);
            if (s == null) gone++;
            else one = l;
            right &= s == null ? m == null : m != null && m.get("state").equals("certain") && m.get("x").equals(s.x()) && m.get("z").equals(s.z()) && m.get("miles").equals(s.lamp().miles());
        }
        check("where the ground is made they stand where it has them, and " + gone + " without room are gone", right && one != null);
        check("who has discovered nothing sees none", lit(new ExplorerSettlements.Eyes(false, java.util.Set.of(), java.util.Set.of(), null)).isEmpty());
        List<Map<String, Object>> mine = lit(new ExplorerSettlements.Eyes(false, java.util.Set.of(), java.util.Set.of(one.id()), null));
        check("who has discovered one sees that one, and is not told of the port it belongs to", mine.size() == 1 && mine.get(0).get("id").equals(Long.toHexString(one.id())) && !mine.get(0).containsKey("near"));
        check("who knows the port too is told", lit(new ExplorerSettlements.Eyes(false, java.util.Set.of(one.port().s().id()), java.util.Set.of(one.id()), null)).get(0).containsKey("near"));
        String was = new com.google.gson.Gson().toJson(lit(all));
        SettlementIndex.close();
        SettlementIndex.open(dir, null);
        check("the same world closed and opened again shows the same lights", within(20, () -> !coast("page map", all).containsKey("lights_open") && new com.google.gson.Gson().toJson(lit(all)).equals(was)));
        SettlementIndex.close();
        try (java.util.stream.Stream<Path> l = java.nio.file.Files.walk(dir)) {
            for (Path p : l.sorted(java.util.Comparator.reverseOrder()).toList()) java.nio.file.Files.delete(p);
        }
    }

    private static void run() throws Exception {
        ExplorerSettlements.coarse = (i, j) -> runs.incrementAndGet();
        play("A", 42);
        check("nothing is known at first, and the answer says so", !surveyed(0, 0, "page map"));
        check("the square is surveyed while the page asks", within(20, () -> surveyed(0, 0, "page map")));
        check("with the places of the list", right(0, 0));
        check("the thread ends when nobody asks any more", within(6, () -> !working()));

        // the world closes while the terrain model runs for the thread
        CountDownLatch in = new CountDownLatch(1), out = new CountDownLatch(1);
        ExplorerSettlements.coarse = (i, j) -> {
            runs.incrementAndGet();
            in.countDown();
            out.await();
            throw new IllegalStateException("the terrain models are gone");
        };
        surveyed(4, 4, "page map");
        check("a run has begun", in.await(10, TimeUnit.SECONDS));
        world = null;
        ExplorerSettlements.close();
        SettlementIndex.close();
        int before = runs.get();
        out.countDown();
        check("a world closed under it: the thread ends", within(9, () -> !working()));   // (after a failure it rests for 5 s)
        check("and runs nothing more", runs.get() == before);
        world = "A";
        ExplorerSettlements.coarse = (i, j) -> runs.incrementAndGet();
        play("A", 42);
        check("the next world is surveyed as ever", within(20, () -> surveyed(1, 5, "page map")) && right(1, 5));

        // another world while the thread works for the old one; the page of the new one asks once
        CountDownLatch in2 = new CountDownLatch(1), out2 = new CountDownLatch(1);
        AtomicInteger old = new AtomicInteger();
        Thread[] who = new Thread[1];
        ExplorerSettlements.coarse = (i, j) -> {
            if (who[0] == null) {
                who[0] = Thread.currentThread();
                in2.countDown();
                out2.await();
            } else if (Thread.currentThread() == who[0]) old.incrementAndGet();
        };
        surveyed(-3, 7, "old page map");
        check("a run has begun for the old world", in2.await(10, TimeUnit.SECONDS));
        play("B", 77);
        surveyed(-3, 7, "new page map");
        out2.countDown();
        check("another world: a page that asked once is served", within(4.5, () -> surveyed(-3, 7, null)));
        check("with the places of the new world", right(-3, 7));
        check("and nothing more was run for the old one", old.get() == 0);
        TreeSet<String> b = new TreeSet<>();
        for (Object o : (List<?>) square(-3, 7, null).get("places")) b.add(o.toString());
        play("A", 42);
        check("back in the old world: its own places", within(20, () -> surveyed(-3, 7, "page map")) && right(-3, 7));
        TreeSet<String> a = new TreeSet<>();
        for (Object o : (List<?>) square(-3, 7, null).get("places")) a.add(o.toString());
        check("(the two worlds differ there)", !a.equals(b));
        lights();
        ExplorerSettlements.close();
    }
}
