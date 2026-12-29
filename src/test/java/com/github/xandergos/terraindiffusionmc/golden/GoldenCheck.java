package com.github.xandergos.terraindiffusionmc.golden;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.ModelBatchCheck;
import com.github.xandergos.terraindiffusionmc.pipeline.ModelTape;
import com.github.xandergos.terraindiffusionmc.pipeline.OnnxModel;
import com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels;
import com.github.xandergos.terraindiffusionmc.pipeline.StandInModels;
import com.github.xandergos.terraindiffusionmc.weather.WeatherParts;
import com.github.xandergos.terraindiffusionmc.weather.planet.GcmParts;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.FeatureVersions;
import com.github.xandergos.terraindiffusionmc.world.WorldFalls;
import com.github.xandergos.terraindiffusionmc.world.WorldFeatures;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Golden check: does the code still make the same world, bit for bit? Works out native windows, finished game tiles,
 * explorer tiles, planet maps, rivers and drainage at fixed places of two worlds, what chunks are filled with, the
 * regional weather and the planet's circulation after some steps, and compares a checksum of each with a file written by
 * an earlier build. Every checksum covers every field of the result ({@link Digest}). It also prints what each part cost
 * (CPU time and memory allocated by the inference thread and the caller), so a speed-up is measured by the run that
 * proves it harmless.
 *
 * <p>The three diffusion models are played back from a tape ({@link ModelTape}) recorded once on this machine: the check
 * needs no GPU, does not load the models, takes minutes instead of an hour, and fails if the code asks for other model runs
 * than before.
 *
 * <pre>
 * java -Xmx2g -cp (test classes, main classes, resources, Minecraft and libraries) \
 *     com.github.xandergos.terraindiffusionmc.golden.GoldenCheck GAMEDIR TAPE SUMS [record] [only=TEXT] [passes=N] [old] [FEATURE=N ...]
 * </pre>
 * With {@code batches} for TAPE it only tests whether runs may be grouped differently ({@link ModelBatchCheck}). With
 * {@code standin} for TAPE simple arithmetic takes the models' place ({@link StandInModels}): many more places and
 * worlds are then covered, on made-up ground. GAMEDIR holds {@code config} and {@code terrain-diffusion-models}. With {@code record} missing model runs are made for
 * real and added to TAPE. SUMS is written when it does not exist, else compared. {@code only} keeps the parts in whose name
 * the regular expression is found; {@code passes} repeats everything with all caches dropped, every other time in the opposite order: the
 * sums must not change, whatever was made before.
 *
 * <p>The worlds are new ones: every feature that a world keeps a version of ({@link FeatureVersions} and the holders beside it) stands at today's. With
 * {@code old} they are worlds made before those of {@link FeatureVersions}, and {@code brooks=2} sets one feature alone: so a build that has raised a version
 * is held against the one before it. The versions are printed first and kept beside the sums, and sums with other versions, or with none, are not compared.
 * Exit code 0 when all agree, 2 when there was nothing to compare with. See the wiki page Performance.
 */
public final class GoldenCheck {
    private record Part(String name, World world, Body body) {
    }

    private record World(String name, long seed, ContinentSize size, boolean planet) {
    }

    private interface Body {
        Object run() throws Exception;
    }

    private static final World ENDLESS = new World("endless", 4940325895194806924L, ContinentSize.DEFAULT, false);
    private static final World EARTH = new World("earth", 3997601788640906987L, ContinentSize.EARTH, true);
    private static World open;
    private static int openScale;

    private static final List<Part> PARTS = new ArrayList<>();

    /** Finished game tiles at a block position of scale 8, and the tiles of other scales over the same ground. */
    private static void ground(World w, String place, int x8, int z8, int[] scales) {
        for (int s : scales) {
            int x = Math.floorDiv(Math.floorDiv(x8, 8) * s, 256) * 256, z = Math.floorDiv(Math.floorDiv(z8, 8) * s, 256) * 256;
            // two neighbours: the second finds most of the first one's work in the caches
            for (int k = 0; k < 2; k++) {
                int xk = x + 256 * k;
                PARTS.add(new Part(w.name + "/" + place + "/tile-s" + s + (k == 0 ? "" : "-next"), w, () -> {
                    open(w, s);
                    LocalTerrainProvider.clearCache();
                    return LocalTerrainProvider.getInstance().fetchHeightmap(z, xk, z + 256, xk + 256);
                }));
            }
        }
    }

    /** A walk across 5 x 5 tiles of scale 8, row by row, as a player loads them: mostly what a tile costs once its area is known. */
    private static void walk(World w, String place, int x8, int z8) {
        int x = Math.floorDiv(x8, 256) * 256, z = Math.floorDiv(z8, 256) * 256;
        PARTS.add(new Part(w.name + "/" + place + "/walk", w, () -> {
            open(w, 8);
            LocalTerrainProvider.clearCache();
            List<String> sums = new ArrayList<>();
            for (int k = 0; k < 25; k++) {
                int xk = x + 256 * (k % 5), zk = z + 256 * (k / 5);
                sums.add(Digest.of(LocalTerrainProvider.getInstance().fetchHeightmap(zk, xk, zk + 256, xk + 256)));
            }
            return sums;
        }));
    }

    /** Explorer tile (its private maker, past its own cache) around a block position of scale 8. */
    private static void explorer(World w, String place, int x8, int z8, int level) {
        int tj = Math.floorDiv(Math.floorDiv(x8, 8), 256 << level), ti = Math.floorDiv(Math.floorDiv(z8, 8), 256 << level);
        PARTS.add(new Part(w.name + "/" + place + "/explorer-ground-" + level, w, () -> explorerTile(w, "computeBase", level, ti, tj)));
        PARTS.add(new Part(w.name + "/" + place + "/explorer-biomes-" + level, w, () -> explorerTile(w, "computeBiomes", level, ti, tj)));
        PARTS.add(new Part(w.name + "/" + place + "/native-" + level, w, () -> {
            open(w, 8);
            int n = 256 << level;
            return LocalTerrainProvider.getPipelineDetail(ti * n, tj * n, ti * n + n, tj * n + n, true, true, true);
        }));
    }

    private static Object explorerTile(World w, String method, int level, int ti, int tj) throws Exception {
        open(w, 8);
        Method m = Class.forName("com.github.xandergos.terraindiffusionmc.explorer.ExplorerTiles")
                .getDeclaredMethod(method, int.class, int.class, int.class);
        m.setAccessible(true);
        try {
            return m.invoke(null, level, ti, tj);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception x ? x : e;
        }
    }

    /** What the chunks at a block position are filled with; {@code steep}: on ground made steep for it. */
    private static void chunks(World w, String place, int x8, int z8, boolean steep) {
        PARTS.add(new Part(w.name + "/" + place + "/chunks", w, () -> {
            open(w, 8);
            LocalTerrainProvider.clearCache();
            if (steep) ChunkParts.steepen(x8 >> 4, z8 >> 4);
            return ChunkParts.run(x8 >> 4, z8 >> 4, 3);
        }));
    }

    private static void network(World w, String place, int x8, int z8) {
        int cj = Math.floorDiv(Math.floorDiv(x8, 8), 256), ci = Math.floorDiv(Math.floorDiv(z8, 8), 256);
        PARTS.add(new Part(w.name + "/" + place + "/drainage", w, () -> {
            open(w, 8);
            return LocalTerrainProvider.getHydroCells(ci - 8, cj - 8, ci + 9, cj + 9);
        }));
        PARTS.add(new Part(w.name + "/" + place + "/rivers", w, () -> {
            open(w, 8);
            return LocalTerrainProvider.getRiverCells(ci, cj, ci + 2, cj + 2);
        }));
    }

    static {
        network(ENDLESS, "alps", 435338, 263306);
        ground(ENDLESS, "alps", 435338, 263306, new int[]{8, 2, 1, 6});
        chunks(ENDLESS, "alps", 435338, 263306, false);
        explorer(ENDLESS, "alps", 435338, 263306, 0);
        walk(ENDLESS, "alps", 435338, 263306);
        network(ENDLESS, "lake", 105760, 282504);
        ground(ENDLESS, "lake", 105760, 282504, new int[]{8, 4});
        explorer(ENDLESS, "lake", 105760, 282504, 0);
        ground(ENDLESS, "desert", 69260, 348620, new int[]{8, 3});
        explorer(ENDLESS, "desert", 69260, 348620, 0);
        PARTS.add(new Part("earth/planet-map", EARTH, () -> {
            open(EARTH, 8);
            return List.of(LocalTerrainProvider.conditioningClimate(-700, -200, -400, 100),
                    LocalTerrainProvider.conditioningClimate(-100, -400, 200, 0));
        }));
        network(EARTH, "range", 795648, -70656);
        ground(EARTH, "range", 795648, -70656, new int[]{8, 2});
        chunks(EARTH, "range", 795648, -70656, false);
        explorer(EARTH, "range", 795648, -70656, 0);
        walk(EARTH, "range", 795648, -70656);
        ground(EARTH, "north", 3886080, -1833984, new int[]{8, 5});
        explorer(EARTH, "north", 3886080, -1833984, 0);
        // rivers so wide that their course is eased: rare in the world, so laid on made-up ground
        PARTS.add(new Part("endless/wide-river/courses", ENDLESS, () -> {
            open(ENDLESS, 8);
            return com.github.xandergos.terraindiffusionmc.hydro.WideRiver.courses();
        }));
        PARTS.add(new Part("weather/regional", ENDLESS, () -> WeatherParts.run(7, 60, 30, false)));
        PARTS.add(new Part("weather/regional-summer", ENDLESS, () -> WeatherParts.run(8, 24, 200, false)));
        PARTS.add(new Part("weather/regional-physical", ENDLESS, () -> WeatherParts.run(7, 12, 120, true)));
        PARTS.add(new Part("weather/planet-circulation", ENDLESS, () -> GcmParts.run(9, 100, 25)));
    }

    /** Many more places, for the stand-in models: every scale, more seeds and continent sizes, coasts, poles and the seam. */
    private static void wide() {
        java.util.Random r = new java.util.Random(5);
        ContinentSize[] sizes = ContinentSize.values();
        for (int k = 0; k < 24; k++) {
            ContinentSize size = sizes[k % sizes.length];
            boolean planet = WorldPlanet.supports(size) && k % 3 != 0;
            World w = new World("wide" + k + (planet ? "-planet-" : "-") + size.id, r.nextLong(), size, planet);
            int x = r.nextInt(6_000_000) - 3_000_000, z = r.nextInt(6_000_000) - 3_000_000;
            network(w, "a", x, z);
            ground(w, "a", x, z, new int[]{8, 1 + k % 8});
            explorer(w, "a", x, z, k % 6 == 0 ? 1 : 0);
        }
        // the poles and the seam of a planet
        int pole = WorldPlanet.POLE_PX * 8, half = WorldPlanet.PERIOD_PX * 4;
        ground(EARTH, "pole", 500_000, pole - 100, new int[]{8});
        ground(EARTH, "over-pole", 500_000, pole + 300, new int[]{8});
        ground(EARTH, "south-ice", 500_000, -pole + 60_000, new int[]{8, 2});
        ground(EARTH, "seam", half - 100, 400_000, new int[]{8});
        // chunks: cliffs, and where a planet's ground is blended with that of another place
        chunks(ENDLESS, "steep", 435338 + 3000, 263306, true);
        chunks(EARTH, "steep", 795648 + 3000, -70656, true);
        chunks(EARTH, "seam", half - 24, 400_000, true);
        chunks(EARTH, "pole", 500_000, pole - 24, true);
    }

    // -------------------------------------------------------------------------

    /** Worlds made before the features of {@link FeatureVersions} instead of new ones; and single features that are asked for. */
    private static boolean old;
    private static final Map<String, Integer> asked = new TreeMap<>();

    /** The settings of a world: what a new one gets, or an old one. */
    private static void settings(World w, int scale) throws Exception {
        Field cs = WorldScaleManager.class.getDeclaredField("currentScale");
        cs.setAccessible(true);
        cs.set(null, scale);
        ContinentSize.set(w.size);
        if (old) FeatureVersions.applyClassic();
        else FeatureVersions.applyNew();
        WorldFalls.set(old ? WorldFalls.NONE : WorldFalls.CURRENT);   // (for builds in which FeatureVersions leaves them out)
        WorldPlanet.set(w.planet ? WorldPlanet.V1 : WorldPlanet.ENDLESS, w.size, scale);
        if (!w.planet) WorldTectonics.set(WorldTectonics.PLACED);
        for (var e : asked.entrySet()) {
            Class<?> c = WorldFeatures.all().get(e.getKey());
            if (c == null) throw new IllegalArgumentException("no feature " + e.getKey() + "; there are " + WorldFeatures.all().keySet());
            c.getMethod("set", int.class).invoke(null, e.getValue());
        }
    }

    /** What differs between two lists of versions. A feature one of the builds has not heard of counts as 0 there, as in a world without it. */
    private static String others(String then, Map<String, Integer> now) {
        Map<String, Integer> was = new TreeMap<>();
        for (String p : then.split(",")) was.put(p.substring(0, p.indexOf('=')), Integer.parseInt(p.substring(p.indexOf('=') + 1)));
        java.util.Set<String> names = new java.util.TreeSet<>(was.keySet());
        names.addAll(now.keySet());
        StringBuilder b = new StringBuilder();
        for (String n : names) {
            int x = was.getOrDefault(n, 0), y = now.getOrDefault(n, 0);
            if (x != y) b.append(' ').append(n).append(' ').append(x).append(" there, ").append(y).append(" here;");
        }
        return b.toString();
    }

    private static void open(World w, int scale) throws Exception {
        if (w == open && scale == openScale) return;
        settings(w, scale);
        LocalTerrainProvider.init(w.seed);
        open = w;
        openScale = scale;
    }

    /** Drops everything worked out so far, as for a world just opened. */
    private static void forget() throws Exception {
        LocalTerrainProvider.clearCache();
        // another seed and back: the pipeline's own caches
        if (open != null) {
            World was = open;
            int scale = openScale;
            open = null;
            open(new World("none", 1L, ContinentSize.DEFAULT, false), scale);
            open(was, scale);
        }
        // and all that the steps of the terrain keep
        Method m = com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches.class.getDeclaredMethod("empty");
        m.setAccessible(true);
        m.invoke(null);
    }

    /** CPU time (ns) and bytes allocated so far by the inference thread and this one, without what stands in for the models. */
    private static long[] spent() throws Exception {
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long[] inf = LocalTerrainProvider.withHydro(h -> new long[]{mx.getCurrentThreadCpuTime(), mx.getCurrentThreadAllocatedBytes()});
        return new long[]{inf[0] + mx.getCurrentThreadCpuTime() - StandInModels.CPU.get(),
                inf[1] + mx.getCurrentThreadAllocatedBytes() - StandInModels.ALLOCATED.get()};
    }

    public static void main(String[] a) throws Exception {
        boolean record = false;
        String only = "";
        int passes = 1;
        for (int k = Math.min(3, a.length); k < a.length; k++) {
            if (a[k].equals("record")) record = true;
            else if (a[k].startsWith("only=")) only = a[k].substring(5);
            else if (a[k].startsWith("passes=")) passes = Integer.parseInt(a[k].substring(7));
            else if (a[k].equals("old")) old = true;
            else asked.put(a[k].substring(0, a[k].indexOf('=')), Integer.parseInt(a[k].substring(a[k].indexOf('=') + 1)));
        }
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Path gameDir = Path.of(a[0]);
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method sgd = fl.getDeclaredMethod("setGameDir", Path.class);
        sgd.setAccessible(true);
        sgd.invoke(loader, gameDir);
        Field cfd = fl.getDeclaredField("configDir");
        cfd.setAccessible(true);
        cfd.set(loader, gameDir.resolve("config"));

        if (a[1].equals("batches")) {
            ModelBatchCheck.run();
            return;
        }
        boolean standIn = a[1].equals("standin");
        if (standIn) {
            StandInModels.use();
            wide();
        }
        ModelTape tape = standIn ? null : ModelTape.open(Path.of(a[1]), record);
        PipelineModels.load();
        List<Part> parts = new ArrayList<>();
        java.util.regex.Pattern wanted = java.util.regex.Pattern.compile(only);
        for (Part p : PARTS) if (wanted.matcher(p.name).find()) parts.add(p);

        // the versions of the features, by kind of world, and those of the sums to compare with
        Path file = Path.of(a[2]);
        Map<String, String> golden = new TreeMap<>(), versions = new TreeMap<>();
        if (Files.exists(file)) for (String l : Files.readAllLines(file)) golden.put(l.substring(0, l.indexOf(' ')), l.substring(l.indexOf(' ') + 1));
        boolean compare = !golden.isEmpty(), other = false;
        for (Part p : parts) {
            String kind = p.world.planet ? "#planet" : "#endless";
            if (versions.containsKey(kind)) continue;
            settings(p.world, 8);
            Map<String, Integer> now = WorldFeatures.versions();
            versions.put(kind, WorldFeatures.line(now));
            WorldFeatures.print(kind.substring(1));
            String then = golden.get(kind), differs = then == null ? "" : others(then, now);
            if (compare && then == null && golden.keySet().stream().noneMatch(k -> k.startsWith("#"))) differs = " none are written there;";
            if (differs.isEmpty()) continue;
            other = true;
            System.out.println("OTHER VERSIONS in " + file + ", " + kind.substring(1) + ":" + differs);
        }
        if (other) {
            System.out.println("NOT COMPARED: sums of worlds with other features say nothing about the code");
            System.exit(2);
        }

        Map<String, String> sums = new TreeMap<>();
        Map<String, List<double[]>> costs = new LinkedHashMap<>();
        int bad = 0;
        for (int pass = 0; pass < passes; pass++) {
            List<Part> order = new ArrayList<>(parts);
            if (pass % 2 == 1) Collections.reverse(order);
            if (pass > 0) forget();
            for (Part p : order) {
                open(p.world, 8);
                long r0 = OnnxModel.totalRuns(), m0 = tape == null ? 0 : tape.misses.get();
                long[] s0 = spent();
                long t0 = System.nanoTime();
                Object result = p.body.run();
                long t1 = System.nanoTime();
                long[] s1 = spent();
                String sum = Digest.of(result);
                double[] cost = {(s1[0] - s0[0]) / 1e6, (s1[1] - s0[1]) / 1e6, OnnxModel.totalRuns() - r0};
                costs.computeIfAbsent(p.name, k -> new ArrayList<>()).add(cost);
                System.out.printf("pass %d %-36s %s  cpu %8.1f ms  alloc %8.1f MB  runs %5.0f (%d new)  wall %d ms%n", pass, p.name, sum,
                        cost[0], cost[1], cost[2], tape == null ? 0 : tape.misses.get() - m0, (t1 - t0) / 1_000_000);
                String before = sums.putIfAbsent(p.name, sum);
                if (before != null && !before.equals(sum)) {
                    System.out.println("NOT REPEATABLE " + p.name + ": " + before + ", then " + sum);
                    bad++;
                }
            }
            if (tape != null) System.out.printf("pass %d model runs asked for: %016x%n", pass, tape.asked.getAndSet(0));
        }

        if (compare) {
            int same = 0;
            for (var e : sums.entrySet()) {
                String g = golden.get(e.getKey());
                if (g == null) System.out.println("NEW  " + e.getKey());
                else if (g.equals(e.getValue())) same++;
                else {
                    System.out.println("DIFFERS " + e.getKey() + ": " + g + " before, " + e.getValue() + " now");
                    bad++;
                }
            }
            System.out.println(same + " of " + sums.size() + " parts the same as in " + file);
        } else {
            StringBuilder b = new StringBuilder();
            for (var e : versions.entrySet()) b.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
            for (var e : sums.entrySet()) b.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
            Files.writeString(file, b);
            System.out.println("wrote " + file);
        }
        double cpu = 0, alloc = 0;
        for (List<double[]> c : costs.values()) {
            c.sort((x, y) -> Double.compare(x[0], y[0]));
            cpu += c.get(0)[0];
            alloc += c.get(0)[1];
        }
        System.out.printf("least CPU of each part, summed: %.0f ms; allocated %.0f MB%n", cpu, alloc);
        System.out.println(bad == 0 ? "PASS" : "FAIL " + bad);
        System.exit(bad == 0 ? 0 : 1);
    }

    private GoldenCheck() {
    }
}
