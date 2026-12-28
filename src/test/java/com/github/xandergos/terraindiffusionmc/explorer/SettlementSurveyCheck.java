package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.village.Castles;
import com.github.xandergos.terraindiffusionmc.village.CoastLights;
import com.github.xandergos.terraindiffusionmc.village.CoastLightsCheck;
import com.github.xandergos.terraindiffusionmc.village.MadeUpLand;
import com.github.xandergos.terraindiffusionmc.village.Monasteries;
import com.github.xandergos.terraindiffusionmc.village.RoadNetwork;
import com.github.xandergos.terraindiffusionmc.village.MonasteriesCheck;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.village.Sights;
import com.github.xandergos.terraindiffusionmc.village.TownMap;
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
 * when the world closes under it, and when another world is opened while it works; then lights, monasteries and castles.
 * A second argument runs one part only: survey, lights, monasteries, castles or without (a world without castles).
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
        String part = args.length > 1 ? args[1] : "";
        if (part.isEmpty() || part.equals("survey")) run();
        else ExplorerSettlements.coarse = (i, j) -> runs.incrementAndGet();
        if (part.isEmpty() || part.equals("lights")) lights();
        if (part.isEmpty() || part.equals("monasteries")) monasteries();
        if (part.isEmpty() || part.equals("castles")) castles();
        if (part.isEmpty() || part.equals("without")) without();
        ExplorerSettlements.close();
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
        return (List<Map<String, Object>>) coast(null, eyes).get("sights");
    }

    private static void lights() throws Exception {
        SettlementIndex.close();
        CoastLightsCheck.world();
        Path dir = java.nio.file.Files.createTempDirectory("lit");
        SettlementIndex.open(dir, null);
        world = "C";
        ExplorerSettlements.Eyes all = ExplorerSettlements.Eyes.ALL;
        check("the lights are not known at first, and the answer says so", coast("page map", all).containsKey("sights_open") && lit(all).isEmpty());
        check("they are worked out while the page asks", within(60, () -> !coast("page map", all).containsKey("sights_open")));
        int n = ExplorerSettlements.size();
        TreeSet<String> want = new TreeSet<>(), got = new TreeSet<>();
        Monasteries.in(0, 0, n, n).forEach(m -> want.add(Long.toHexString(Sights.id(m))));
        Castles.in(0, 0, n, n).forEach(c -> want.add(Long.toHexString(Sights.id(c))));
        int houses = want.size();
        List<CoastLights.Light> list = CoastLights.in(0, 0, n, n).stream().filter(l -> l.kind() != CoastLights.Kind.HARBOUR).toList();
        for (CoastLights.Light l : list) want.add(Long.toHexString(l.id()));
        for (Map<String, Object> m : lit(all)) got.add((String) m.get("id"));
        check(list.size() + " lights, those of the headlands and none of a port, and " + houses + " monasteries and castles", !list.isEmpty() && got.equals(want));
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

    private static Map<String, Object> look(ExplorerSettlements.What what, String who, ExplorerSettlements.Eyes eyes) {
        int n = ExplorerSettlements.size();
        return ExplorerSettlements.search(n / 2.0, n / 2.0, 0.7 * n, 0, null, what, false, 60, 2000, who, eyes);
    }

    @SuppressWarnings("unchecked")
    private static void monasteries() throws Exception {
        SettlementIndex.close();
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        world = "M";
        ExplorerSettlements.Eyes all = ExplorerSettlements.Eyes.ALL;
        check("a search for monasteries has them worked out", within(90, () -> look(ExplorerSettlements.What.MONASTERY, "page search", all).get("open").equals(0)));
        int n = ExplorerSettlements.size();
        List<Monasteries.Monastery> list = Monasteries.in(0, 0, n, n);
        List<Map<String, Object>> found = (List<Map<String, Object>>) look(ExplorerSettlements.What.MONASTERY, null, all).get("places");
        check(found.size() + " monasteries found, the nearest first", found.size() >= list.size() && found.stream().allMatch(m -> m.get("what").equals("monastery") && m.get("state").equals("possible"))
                && java.util.stream.IntStream.range(1, found.size()).allMatch(k -> (long) found.get(k).get("away") >= (long) found.get(k - 1).get("away")));
        List<Map<String, Object>> large = (List<Map<String, Object>>) ExplorerSettlements.search(n / 2.0, n / 2.0, 0.7 * n, 20, null, ExplorerSettlements.What.MONASTERY, true, 60, 2000, null, all).get("places");
        List<String> order = List.of("abbey", "monastery", "hermitage");
        check("the largest first, and none is left out for having few houses " + large.stream().map(m -> m.get("kind")).toList(), large.size() == found.size()
                && large.stream().map(m -> m.get("kind")).distinct().count() > 1 && java.util.stream.IntStream.range(1, large.size()).allMatch(k -> order.indexOf(large.get(k - 1).get("kind")) <= order.indexOf(large.get(k).get("kind"))));
        TownMap.Raster bare = new TownMap.Raster(0, 0, 0, 0, new byte[0]);
        TownMap map = new TownMap(1, 1, 0, 0, bare, bare, java.util.stream.Stream.of("CLOISTER", "CHURCH", "HERMITAGE", "CHAPEL", "BARN", "WELL", "SHED").map(t -> new TownMap.Building(t, 0, 0, 1, 1, 0)).toList());
        List<Object> not = ((List<Map<String, Object>>) ExplorerSettlements.plan("1", map, 0, 0, false).get("types")).stream().filter(t -> Boolean.FALSE.equals(t.get("counts"))).map(t -> t.get("use")).toList();
        check("in a monastery all houses count, wells and sheds don't " + not, not.equals(List.of("small", "small")));
        check("and no light among them", ((List<Map<String, Object>>) look(ExplorerSettlements.What.LIGHT, null, all).get("places")).stream().allMatch(m -> m.get("what").equals("light")));
        Monasteries.Monastery one = null;
        boolean right = !list.isEmpty();
        for (Monasteries.Monastery m : list) {
            Monasteries.Site s = Monasteries.onGround(m);
            Map<String, Object> o = lit(all).stream().filter(q -> q.get("id").equals(Long.toHexString(Sights.id(m)))).findFirst().orElse(null);
            if (s != null) one = m;
            right &= s == null ? o == null : o != null && o.get("state").equals("certain") && o.get("x").equals(s.x()) && o.get("z").equals(s.z()) && o.containsKey("ruin") == m.ruin();
        }
        check("where the ground is made they stand where it has them", right && one != null);
        long id = Sights.id(one);
        ExplorerSettlements.Eyes mine = new ExplorerSettlements.Eyes(false, java.util.Set.of(), java.util.Set.of(id), null), none = new ExplorerSettlements.Eyes(false, java.util.Set.of(), java.util.Set.of(), null);
        List<Map<String, Object>> my = (List<Map<String, Object>>) look(ExplorerSettlements.What.MONASTERY, null, mine).get("places");
        check("a player finds the one discovered only, without the settlement near it", my.size() == 1 && my.get(0).get("id").equals(Long.toHexString(id)) && !my.get(0).containsKey("near")
                && look(ExplorerSettlements.What.MONASTERY, null, none).get("found").equals(0) && look(ExplorerSettlements.What.LIGHT, null, mine).get("found").equals(0));
        double[] box = {0, 0, n / (double) SCALE, n / (double) SCALE};
        ExplorerSettlements.Picture p = ExplorerSettlements.picture(box, 0, false, true, all, () -> false);
        check("a picture has the same as the map, " + (p == null ? "none" : p.sights().size() + ", not known: " + p.dark()), p != null && p.dark() == 0 && p.sights().stream().map(m -> m.get("id") + " " + m.get("x") + " " + m.get("z")).toList().equals(lit(all).stream().map(m -> m.get("id") + " " + m.get("x") + " " + m.get("z")).toList()));
        check("and that of a player only the discovered one", ExplorerSettlements.picture(box, 0, false, true, mine, () -> false).sights().size() == 1 && ExplorerSettlements.picture(box, 0, false, true, none, () -> false).sights().isEmpty());
        check("without them where they are switched off", ExplorerSettlements.picture(box, 0, false, false, all, () -> false).sights().isEmpty());
    }

    @SuppressWarnings("unchecked")
    private static List<String> ways(ExplorerSettlements.Eyes eyes, String what) {
        return ((List<Map<String, Object>>) coast(null, eyes).get("roads")).stream().filter(r -> what.equals(r.get("what"))).map(r -> r.get("from") + " " + r.get("to")).sorted().toList();
    }

    /** Castles, and the roads to them and to the monasteries. */
    /** The land of {@link #castles}, with castles switched off. */
    private static void without() throws Exception {
        java.lang.reflect.Field f = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.class.getDeclaredField("PROPERTIES");
        f.setAccessible(true);
        ((java.util.Properties) f.get(null)).setProperty("worldgen.castles", "false");   // (not saved)
        SettlementIndex.close();
        MonasteriesCheck.crags = 70;
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        world = "N";
        ExplorerSettlements.Eyes all = ExplorerSettlements.Eyes.ALL;
        check("without castles the map is made as ever", within(120, () -> !coast("page map", all).containsKey("sights_open") && !coast("page map", all).containsKey("roads_open")));
        List<Map<String, Object>> l = lit(all);
        long monks = l.stream().filter(m -> m.get("what").equals("monastery")).count(), keeps = l.stream().filter(m -> m.get("what").equals("castle")).count();
        check("it shows " + monks + " monasteries and no castle, nor a road to one", monks > 0 && keeps == 0 && ways(all, "castle").isEmpty());
        check("the page is told that there are none", Boolean.FALSE.equals(ExplorerSettlements.areas(List.of(new int[]{0, 0}), 0, true, 1000, null, all).get("castles")));
        check("a search for castles ends and finds none", within(60, () -> look(ExplorerSettlements.What.CASTLE, "page search", all).get("open").equals(0)) && ((List<?>) look(ExplorerSettlements.What.CASTLE, null, all).get("places")).isEmpty());
        ((java.util.Properties) f.get(null)).setProperty("worldgen.castles", "true");
        check("and told nothing where there are some", !ExplorerSettlements.areas(List.of(new int[]{0, 0}), 0, true, 1000, null, all).containsKey("castles"));
    }

    @SuppressWarnings("unchecked")
    private static void castles() throws Exception {
        java.lang.reflect.Field f = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.class.getDeclaredField("PROPERTIES");
        f.setAccessible(true);
        ((java.util.Properties) f.get(null)).setProperty("worldgen.castles", "true");   // (not saved; they are off by default)
        SettlementIndex.close();
        MonasteriesCheck.crags = 70;
        MonasteriesCheck.world();
        SettlementIndex.open(null, null);
        world = "K";
        ExplorerSettlements.Eyes all = ExplorerSettlements.Eyes.ALL;
        check("a search for castles has them worked out", within(120, () -> look(ExplorerSettlements.What.CASTLE, "page search", all).get("open").equals(0)));
        int n = ExplorerSettlements.size();
        List<Castles.Castle> list = Castles.in(0, 0, n, n);
        List<Map<String, Object>> found = (List<Map<String, Object>>) look(ExplorerSettlements.What.CASTLE, null, all).get("places");
        check(found.size() + " castles found, and nothing else", !list.isEmpty() && found.size() >= list.size() && found.stream().allMatch(m -> m.get("what").equals("castle") && m.get("state").equals("possible") && m.containsKey("about")));
        check("the roads of the square are worked out", within(120, () -> !coast("page map", all).containsKey("roads_open")));
        java.lang.reflect.Method decide = Class.forName("com.github.xandergos.terraindiffusionmc.village.CastleRoads").getDeclaredMethod("decide", SettlementIndex.Settlement.class);
        decide.setAccessible(true);
        boolean right = true;
        TreeSet<String> want = new TreeSet<>();
        Castles.Castle one = null;
        for (Castles.Castle c : list) {
            Castles.Site s = Castles.onGround(c);
            Map<String, Object> o = lit(all).stream().filter(q -> q.get("id").equals(Long.toHexString(Sights.id(c)))).findFirst().orElse(null);
            right &= s == null ? o == null : o != null && o.get("state").equals("certain") && o.get("x").equals(s.x()) && o.get("z").equals(s.z()) && o.containsKey("ruin") == (c.holder() == Castles.Holder.NOBODY)
                    && o.containsKey("pillagers") == (c.holder() == Castles.Holder.PILLAGERS) && (c.holder() == Castles.Holder.TOWN || !o.containsKey("near"));
            if (s == null || c.town().s().id() != c.id()) continue;
            decide.invoke(null, c.town().s());
            if (RoadNetwork.toCastle(c.town().s()) == null) continue;
            want.add(ExplorerSettlements.id(c.town().s()) + " " + Long.toHexString(Sights.id(c)));
            one = c;
        }
        check("where the ground is made they stand where it has them, and the map says whose they are", right);
        check(want.size() + " roads to castles on the map", one != null && ways(all, "castle").equals(List.copyOf(want)));
        TreeSet<String> monks = new TreeSet<>();
        Monasteries.Monastery house = null;
        SettlementIndex.Settlement from = null;
        for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, n, n)) for (RoadNetwork.Link l : RoadNetwork.toMonasteries(p.s())) {
            monks.add(ExplorerSettlements.id(l.a) + " " + Long.toHexString(Sights.id(l.b)));
            house = Sights.monastery(Sights.id(l.b));
            from = l.a;
        }
        check(monks.size() + " roads to monasteries on the map", house != null && ways(all, "monastery").equals(List.copyOf(monks)));
        java.util.Set<Long> towns = java.util.Set.of(one.town().s().id(), from.id()), both = java.util.Set.of(Sights.id(one), Sights.id(house));
        ExplorerSettlements.Eyes mine = new ExplorerSettlements.Eyes(false, towns, both, null), half = new ExplorerSettlements.Eyes(false, towns, java.util.Set.of(), null);
        check("the roads of what a player knows are worked out", within(60, () -> !coast("page map", mine).containsKey("roads_open")));
        check("who knows both ends sees the road, who knows only the town does not", ways(mine, "castle").size() == 1 && ways(mine, "monastery").size() == 1 && ways(half, "castle").isEmpty() && ways(half, "monastery").isEmpty());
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
    }
}
