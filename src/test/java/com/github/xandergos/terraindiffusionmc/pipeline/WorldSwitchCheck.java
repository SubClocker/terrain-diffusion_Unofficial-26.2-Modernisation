package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.golden.Digest;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.*;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Worlds opened one after the other in one game: is each as if it were the first? Works out parts of the ground (heights
 * with ice and coasts, ice shelves, rivers, steps in rivers, a tile, rocks, mires) at the same few places of a world and of
 * worlds that differ from it in one setting each. {@code fresh} does it for each world with the mod's classes loaded anew,
 * so that nothing is left of the one before; {@code switch} opens them one after the other with the same classes, as a game
 * does, and compares; it also names every table of the mod that was written to meanwhile. {@code keys} only
 * opens them (a second each) and sees that no two have the key by which the explorer keeps its tiles. The diffusion models are stood in for by arithmetic ({@link StandInModels}).
 *
 * <pre>
 * java -Xmx560m -cp (test classes, main classes, resources, Minecraft and libraries) \
 *     com.github.xandergos.terraindiffusionmc.pipeline.WorldSwitchCheck GAMEDIR SUMS fresh|switch|keys WORLD...|all|endless
 * </pre>
 * GAMEDIR needs the folder terrain-diffusion-models with the model files and an empty folder config. SUMS is a folder: one
 * file of checksums per world, and the places. {@code keys} makes what it needs in both ({@code gradle worldKeysCheck}). {@code all}: every world but the ones with plates, which need 1.5 GB; {@code endless}: without the planet too, whose map takes half a minute of a processor each time. Exit code 0 when all agree.
 */
public final class WorldSwitchCheck {
    /** How a world differs from the first one: options of the file, and what is set after everything else. */
    private record World(long seed, ContinentSize size, boolean planet, int scale, Map<String, String> options, Runnable then) {
    }

    private static final long SEED = 12345L;
    private static final Map<String, World> WORLDS = new LinkedHashMap<>();

    private static void add(String name, long seed, ContinentSize size, boolean planet, int scale, Map<String, String> options, Runnable then) {
        WORLDS.put(name, new World(seed, size, planet, scale, options, then));
    }

    private static void option(String key, String value) {
        add(key, SEED, ContinentSize.SUPERCONTINENT, false, 8, Map.of("worldgen." + key, value), () -> { });
    }

    private static void setting(String name, Runnable then) {
        add(name, SEED, ContinentSize.SUPERCONTINENT, false, 8, Map.of(), then);
    }

    /** (Not when the class loads: the options' file is not known by then.) */
    private static void worlds() {
        setting("first", () -> { });
        add("other_seed", 777L, ContinentSize.SUPERCONTINENT, false, 8, Map.of(), () -> { });
        add("earth", SEED, ContinentSize.EARTH, false, 8, Map.of(), () -> { });
        add("scale_4", SEED, ContinentSize.SUPERCONTINENT, false, 4, Map.of(), () -> { });
        add("metre", SEED, ContinentSize.SUPERCONTINENT, false, WorldScaleManager.METRE, Map.of(), () -> { });   // 1 block = 1 metre
        add("planet", SEED, ContinentSize.SUPERCONTINENT, true, 8, Map.of(), () -> WorldTectonics.set(WorldTectonics.PLACED));
        add("planet_plates", SEED, ContinentSize.SUPERCONTINENT, true, 8, Map.of(), () -> WorldTectonics.set(WorldTectonics.PLATES));
        add("planet_large_relief", SEED, ContinentSize.SUPERCONTINENT, true, 8, Map.of(), () -> WorldTectonics.set(WorldTectonics.MARGINS));
        add("frozen", 4242L, ContinentSize.SUPERCONTINENT, false, 8, Map.of(), () -> cold = true);
        setting("no_rivers", () -> WorldRivers.set(false));
        setting("older_terrain", () -> WorldTerrain.set(WorldTerrain.NATURAL_RIVERS));
        setting("older_relief", () -> WorldRelief.set(WorldRelief.CHANNELS));
        setting("no_troughs", () -> WorldGlacial.set(WorldGlacial.CLASSIC));
        setting("troughs_inland", () -> WorldGlacial.set(WorldGlacial.TROUGHS));
        setting("older_shapes", () -> WorldShapes.set(WorldShapes.BEFORE));
        setting("closed_seas", () -> WorldSeaIce.set(WorldSeaIce.CLASSIC));
        setting("no_beaches", () -> WorldCoast.set(WorldCoast.CLASSIC));
        setting("no_falls", () -> WorldFalls.set(WorldFalls.NONE));
        setting("older_brooks", () -> WorldBrooks.set(WorldBrooks.SWINGING));
        setting("older_mouths", () -> WorldDeltas.set(WorldDeltas.BY_MOUTH));
        setting("older_sea_floor", () -> WorldSeaDepth.set(WorldSeaDepth.ROOT));
        add("planet_no_atolls", SEED, ContinentSize.SUPERCONTINENT, true, 8, Map.of(), () -> {
            WorldTectonics.set(WorldTectonics.PLATES);
            WorldReefs.set(WorldReefs.NONE);
        });
        setting("brooks_of_39", () -> WorldBrooks.set(WorldBrooks.BENDS));
        setting("mouths_of_39", () -> WorldDeltas.set(WorldDeltas.ALL));
        setting("rock_by_region", () -> WorldRock.set(WorldRock.PROVINCES));
        setting("brooks_of_39b", () -> WorldBrooks.set(WorldBrooks.THROUGH_PONDS));
        setting("mouths_of_39b", () -> WorldDeltas.set(WorldDeltas.BENDS));
        setting("sills_in_steep_water", () -> WorldBrooks.set(WorldBrooks.MOUTHS));
        setting("no_springs", () -> WorldSprings.set(WorldSprings.NONE));
        setting("biomes_off", () -> AzonalBiomeToggles.setDisabled(AzonalBiomeToggles.TOGGLEABLE));
        option("coastline_evolution", "true");
        option("river_meanders", TerrainDiffusionConfig.riverMeanders() ? "false" : "true");
        option("river_deltas", TerrainDiffusionConfig.riverDeltas() ? "false" : "true");
        option("river_deltas_rcm", TerrainDiffusionConfig.riverDeltasRcm() ? "false" : "true");
        option("glacial_deposits", TerrainDiffusionConfig.glacialDeposits() ? "false" : "true");
        option("hill_relief", "false");
        option("talus", "false");
        option("wind_grown_dunes", "false");
        // many at once: a chain of worlds then takes minutes; the ones above tell which it is
        add("options_a", SEED, ContinentSize.SUPERCONTINENT, false, 8, turned("coastline_evolution", "glacial_deposits", "talus"),
                () -> WorldRivers.set(false));
        add("options_b", SEED, ContinentSize.SUPERCONTINENT, false, 8, turned("river_meanders", "river_deltas", "river_deltas_rcm", "hill_relief", "wind_grown_dunes"),
                () -> { });
        setting("older", () -> {
            WorldTerrain.set(WorldTerrain.NATURAL_RIVERS);
            WorldRelief.set(WorldRelief.CHANNELS);
            WorldSeaIce.set(WorldSeaIce.CLASSIC);
            WorldCoast.set(WorldCoast.CLASSIC);
            WorldFalls.set(WorldFalls.NONE);
            WorldBrooks.set(WorldBrooks.SWINGING);
            WorldDeltas.set(WorldDeltas.BY_MOUTH);
            WorldSeaDepth.set(WorldSeaDepth.ROOT);
            WorldReefs.set(WorldReefs.NONE);
        });
    }

    /** These options, each the other way round than the options' file has it. */
    private static Map<String, String> turned(String... keys) {
        Map<String, String> out = new HashMap<>();
        for (String k : keys) out.put("worldgen." + k, Boolean.parseBoolean(TerrainDiffusionConfig.all().get("worldgen." + k)) ? "false" : "true");
        return out;
    }

    // ---------------------------------------------------------------- opening a world, as the game does

    private static Map<String, String> asWas = Map.of();

    /** The options file as it was before the last world. */
    private static void putBack() {
        asWas.forEach(TerrainDiffusionConfig::set);
        asWas = Map.of();
    }

    /** Whether the models answer {@value #COLDER} degC colder: what stands in for them makes no ice sheets by itself. */
    private static volatile boolean cold;
    private static final float COLDER = 25f;

    /** For their keys alone the worlds are not closed between each other: that makes the terrain ready once more each time. */
    private static boolean onlyKeys;

    private static void models() {
        OnnxModel.stand = (name, inputs) -> {
            float[] out = new StandInModels().run(name, inputs);
            if (!cold || !name.equals("coarse")) return out;
            float[] labels = (float[]) inputs[1][1];
            int n = out.length / labels.length / 6;
            float sd = EDMScheduler.SIGMA_DATA;
            for (int b = 0; b < labels.length; b++) {
                float sigma = sd * (float) Math.tan(labels[b]), cOut = sigma * sd / (float) Math.sqrt(sigma * sigma + sd * sd);
                for (int k = 0; k < n; k++) out[(b * 6 + 2) * n + k] -= COLDER / WorldPipeline.MODEL_STDS[2] * sd / cOut;
            }
            return out;
        };
    }

    private static void open(String name) throws Exception {
        World w = WORLDS.get(name);
        putBack();
        Method clear = Class.forName(EXPLORER).getDeclaredMethod("clear");   // as when the explorer's server stops, just before the world does
        clear.setAccessible(true);
        clear.invoke(null);
        try {
            if (!onlyKeys) LocalTerrainProvider.class.getMethod("closeWorld").invoke(null);   // the last world's server stops
        } catch (NoSuchMethodException e) {
            // (before it existed)
        }
        cold = false;
        Map<String, String> was = new HashMap<>();
        for (var e : w.options.entrySet()) {
            was.put(e.getKey(), TerrainDiffusionConfig.all().getOrDefault(e.getKey(), "false"));
            TerrainDiffusionConfig.set(e.getKey(), e.getValue());
        }
        asWas = was;
        try {
            TerrainDiffusionConfig.class.getMethod("worldOpens").invoke(null);   // from here on they count
        } catch (NoSuchMethodException e) {
            LocalTerrainProvider.clearCache();   // before it existed they counted at once, and the mod did this when a server started
        }
        Field cs = WorldScaleManager.class.getDeclaredField("currentScale");
        cs.setAccessible(true);
        cs.set(null, w.scale);
        ExactPlaces.set(w.scale == WorldScaleManager.METRE);
        AzonalBiomeToggles.setDisabled(Set.of());
        WorldRivers.set(true);
        WorldTerrain.set(WorldTerrain.CURRENT);
        WorldRelief.set(WorldRelief.CURRENT);
        WorldBiomes.set(WorldBiomes.CURRENT);
        WorldGround.set(WorldGround.CURRENT);
        WorldCoast.set(WorldCoast.CURRENT);
        WorldSeaIce.set(WorldSeaIce.CURRENT);
        WorldDesert.set(WorldDesert.CURRENT);
        WorldFalls.set(WorldFalls.CURRENT);
        FeatureVersions.applyNew();
        ContinentSize.set(w.size);
        WorldPlanet.set(w.planet ? WorldPlanet.V1 : WorldPlanet.ENDLESS, w.size, w.scale);
        w.then.run();
        Method start;
        try {
            start = LocalTerrainProvider.class.getMethod("startWorld", long.class);
        } catch (NoSuchMethodException e) {   // (before it existed)
            start = LocalTerrainProvider.class.getMethod("init", long.class);
        }
        start.invoke(null, w.seed);
    }

    // ---------------------------------------------------------------- what is worked out

    private interface Part {
        Object run() throws Exception;
    }

    private static WorldPipeline pipeline() throws Exception {
        Field pf = LocalTerrainProvider.class.getDeclaredField("pipeline");
        pf.setAccessible(true);
        return (WorldPipeline) pf.get(LocalTerrainProvider.getInstance());
    }

    /**
     * The places looked at in every world: in the frozen one a coarse cell with an ice shelf ("ice i j"); on the first world
     * windows of native ground (two in cold hills, one on a coast, one inland) as "ground i j", a coarse cell with a
     * river as "cell i j" and "rapids i j", and the middle of its longest river as "river i j". A few places close together, never many far apart: the
     * caches hold little, and what has gone from them shows no fault.
     */
    private static List<String> places() throws Exception {
        List<String> out = new ArrayList<>() {
            @Override
            public boolean add(String place) {
                say("  " + place);
                return super.add(place);
            }
        };
        Random r = new Random(7);
        open("frozen");
        String ice = null;
        for (int n = 0; ice == null; n++) {
            if (n == 60) throw new IllegalStateException("no ice shelf in the frozen world");
            int bi = r.nextInt(300) - 150, bj = r.nextInt(600) - 300;
            WorldPipeline p = pipeline();
            ice = LocalTerrainProvider.withHydro(h -> {
                float[] d = p.getCoarseSlice(bi, bj, bi + 32, bj + 32).data;
                for (int k = 0; k < 1024; k++) {
                    float w = d[6 * 1024 + k] > 1e-6f ? d[6 * 1024 + k] : 1f, v = d[k] / w, t = d[2 * 1024 + k] / w;
                    int ci = bi + k / 32, cj = bj + k % 32;
                    if (v < -4 && v * v < -SeaIceField.MAX_DEPTH_M && t < SeaIceField.SHELF_T_START - 1
                            && SeaIceField.iceShelfAt((cj + 0.5) * CELL_M, (ci + 0.5) * CELL_M, t)) return "ice " + ci + " " + cj;
                }
                return null;
            });
        }
        out.add(ice);
        out.add(ice.replace("ice", "explorer"));
        open("first");
        for (int k = 0; k < 4; k++) {
            int ci, cj;
            float[] c;
            do {
                ci = r.nextInt(300) - 150;
                cj = r.nextInt(600) - 300;
                c = coarse(ci, cj);
            } while (k < 2 ? c[0] < 300 || c[1] > -3 : k == 2 ? Math.abs(c[0]) > 60 : c[0] < 200 || c[1] < 8);
            out.add("ground " + ci * 256 + " " + cj * 256);
        }
        // outwards from the last window, so that the search stays within a few basins
        String[] last = out.get(out.size() - 1).split(" ");
        int oi = Integer.parseInt(last[1]) / 256, oj = Integer.parseInt(last[2]) / 256;
        for (int d = 0; ; d++) {
            if (d > 60) throw new IllegalStateException("no river in this world");
            for (int a = -d; a <= d; a++) for (int b = -d; b <= d; b += Math.abs(a) == d ? 1 : 2 * d) {
                int qi = oi + a, qj = oj + b;
                float[] c = coarse(qi, qj);
                if (c[0] < 50 || c[1] < 2) continue;
                RiverRouter.Reach best = null;
                for (RiverRouter.Reach x : LocalTerrainProvider.getRiverCells(qi, qj, qi + 1, qj + 1)[0].reaches) if (best == null || x.n > best.n) best = x;
                if (best == null || best.n < 40) continue;
                out.add("cell " + qi + " " + qj);
                out.add("rapids " + qi + " " + qj);
                out.add("river " + Math.round(best.i[best.n / 2]) + " " + Math.round(best.j[best.n / 2]));
                return out;
            }
        }
    }

    /** Width (m) of a coarse cell. */
    private static final double CELL_M = 30.0 * 256;

    private static Map<String, String> parts(String world, List<String> places) throws Exception {
        Map<String, String> sums = new LinkedHashMap<>();
        World w = WORLDS.get(world);
        WorldPipeline p = pipeline();
        for (String l : places) {
            String[] f = l.split(" ");
            int i = Integer.parseInt(f[1]), j = Integer.parseInt(f[2]);
            switch (f[0]) {
                case "ground" -> put(sums, "ground-" + sums.size(), () -> LocalTerrainProvider.getPipelineData(i, j, i + 64, j + 64, true));
                case "ice" -> {
                    put(sums, "ice-shelves", () -> LocalTerrainProvider.withHydro(h -> field(i, j, SeaIceField::distanceKm)));
                    put(sums, "lee-coasts", () -> LocalTerrainProvider.withHydro(h -> field(i, j, PolynyaField::leeKm)));
                    put(sums, "tile-of-ice", () -> tile(i * 256 + 128, j * 256 + 128, w.scale));
                }
                case "cell" -> put(sums, "rivers", () -> LocalTerrainProvider.getRiverCells(i, j, i + 1, j + 1));
                case "rapids" -> put(sums, "rapids", () -> LocalTerrainProvider.withHydro(h -> {
                    List<Object> out = new ArrayList<>();
                    List<RiverRouter.Reach> all = p.rivers().cell(i, j).reaches;
                    for (RiverRouter.Reach q : all) out.add(rapids(q, all, 30f / WorldScaleManager.getCurrentScale()));
                    return out;
                }));
                case "explorer" -> {
                    // what the explorer's page shows of the cell: biomes with their sea ice, and the ground
                    put(sums, "explorer-biomes-" + sums.size(), () -> explorer("biomeTile", i, j));
                    put(sums, "explorer-ground-" + sums.size(), () -> explorer("baseTile", i, j));
                }
                default -> put(sums, "tile", () -> tile(i, j, w.scale));
            }
        }
        // the kinds of rock on the lattice the layers of rock are chosen by
        put(sums, "rocks", () -> {
            Method m = Class.forName("com.github.xandergos.terraindiffusionmc.worldgen.StrataStyle").getDeclaredMethod("latticeProvince", int.class, int.class);
            m.setAccessible(true);
            int[] out = new int[6400];
            for (int k = 0; k < out.length; k++) out[k] = ((Enum<?>) m.invoke(null, (k % 80 - 40) * 29, (k / 80 - 40) * 23)).ordinal();
            return out;
        });
        // mires of made-up ground that is bog where the world has bogs
        put(sums, "mires", () -> {
            Class<?> t = Class.forName("com.github.xandergos.terraindiffusionmc.worldgen.periglacial.ColdTerrain");
            Object ground = java.lang.reflect.Proxy.newProxyInstance(t.getClassLoader(), new Class<?>[]{t}, (q, m, a) -> switch (m.getName()) {
                case "heightM" -> 100f;
                case "water", "climate" -> false;
                case "biome" -> AzonalBiomeToggles.enabled(TDBiome.PEAT_BOG) ? TDBiome.PEAT_BOG : null;
                case "metresPerBlock" -> 30.0 / w.scale;
                case "seed" -> w.seed;
                default -> null;
            });
            Method m = Class.forName("com.github.xandergos.terraindiffusionmc.worldgen.wetland.PeatBog").getDeclaredMethod("region", t, int.class, int.class);
            m.setAccessible(true);
            Object region = m.invoke(null, ground, 3, 3);
            Field type = region.getClass().getDeclaredField("type");
            type.setAccessible(true);
            return type.get(region);
        });
        return sums;
    }

    private static Object explorer(String tile, int i, int j) throws Exception {
        Method m = Class.forName(EXPLORER).getDeclaredMethod(tile, int.class, int.class, int.class);
        m.setAccessible(true);
        return m.invoke(null, 0, i, j);
    }

    private static final String EXPLORER = "com.github.xandergos.terraindiffusionmc.explorer.ExplorerTiles", KEPT = "terrain-diffusion.explorer.cache";

    /** The explorer keeps its tiles in a new folder from here on. */
    private static void explorerFolder() throws Exception {
        System.setProperty("terrain-diffusion.explorer.build", "check");
        System.setProperty(KEPT, Files.createTempDirectory(Path.of(System.getProperty("worldswitch.game")), "explorer").toString());
    }

    private static void explorerFolderGone() throws Exception {
        Path d = Path.of(System.getProperty(KEPT));
        try (var all = Files.walk(d)) {
            for (Path f : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
        }
    }

    /** The game's own tile over a native pixel: heights, water, biomes and all. */
    private static Object tile(int i, int j, int scale) {
        int x = Math.floorDiv(j * scale, 128) * 128, z = Math.floorDiv(i * scale, 128) * 128;
        return LocalTerrainProvider.getInstance().fetchHeightmap(z, x, z + 128, x + 128);
    }

    private interface Field2 {
        float at(double mx, double mz);
    }

    /** 32 x 32 coarse cells round cell (i, j): few enough to stay in the caches. */
    private static float[] field(int i, int j, Field2 f) {
        float[] d = new float[1024];
        for (int k = 0; k < d.length; k++) d[k] = f.at((j + k % 32 - 16 + 0.3) * CELL_M, (i + k / 32 - 16 + 0.3) * CELL_M);
        return d;
    }

    private static Object rapids(RiverRouter.Reach q, List<RiverRouter.Reach> all, float bm) {
        Rapids x = Rapids.of(q, all, bm);
        if (x == null) return "none";
        try {
            List<Object> out = new ArrayList<>();
            for (String f : new String[]{"lanes", "rows", "ds", "to", "share", "pile"}) {
                Field g = Rapids.class.getDeclaredField(f);
                g.setAccessible(true);
                out.add(g.get(x));
            }
            return out;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Height (m) and mean temperature (deg C) of a coarse cell. */
    private static float[] coarse(int ci, int cj) throws Exception {
        WorldPipeline p = pipeline();
        return LocalTerrainProvider.withHydro(h -> {
            float[] d = p.getCoarseSlice(ci, cj, ci + 1, cj + 1).data;
            float w = d[6] > 1e-6f ? d[6] : 1f, v = d[0] / w;
            return new float[]{Math.signum(v) * v * v, d[2] / w};
        });
    }

    private static final boolean TIMES = Boolean.getBoolean("worldswitch.times");

    private static void put(Map<String, String> sums, String name, Part part) throws Exception {
        long t0 = System.nanoTime();
        try {
            sums.put(name, Digest.of(part.run()));
            if (TIMES) say(String.format("    %-12s %6d ms", name, (System.nanoTime() - t0) / 1_000_000));
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception x ? x : e;
        }
    }

    // ----------------------------------------------------------------

    /** The mod's classes loaded anew: none of their static fields has anything of an earlier world. */
    private static final class Anew extends URLClassLoader {
        Anew() throws Exception {
            super(urls(), WorldSwitchCheck.class.getClassLoader());
        }

        private static URL[] urls() throws Exception {
            List<URL> l = new ArrayList<>();
            for (String f : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) l.add(Path.of(f).toUri().toURL());
            return l.toArray(new URL[0]);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("com.github.xandergos.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                return c != null ? c : findClass(name);
            }
        }
    }

    /** One world worked out with classes of its own (called by name, from the other classes). */
    public static void fresh(String name, String sums) throws Exception {
        worlds();
        models();
        PipelineModels.load();
        Path at = Path.of(sums, "places.txt");
        if (!Files.exists(at)) {
            Files.write(at, places());
            return;
        }
        explorerFolder();
        open(name);
        StringBuilder b = new StringBuilder();
        try {
            parts(name, Files.readAllLines(at)).forEach((k, v) -> b.append(k).append(' ').append(v).append('\n'));
            Files.writeString(Path.of(sums, name), b);
        } finally {
            putBack();
            explorerFolderGone();
            // (its thread would keep these classes, and all they hold)
            Field f = LocalTerrainProvider.class.getDeclaredField("INFERENCE_EXECUTOR");
            f.setAccessible(true);
            ((java.util.concurrent.ExecutorService) f.get(null)).shutdown();
        }
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Path gameDir = Path.of(a[0]), sums = Path.of(a[1]);
        if (a[2].equals("keys")) StandInModels.files(gameDir);
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method sgd = fl.getDeclaredMethod("setGameDir", Path.class);
        sgd.setAccessible(true);
        sgd.invoke(loader, gameDir);
        Field cfd = fl.getDeclaredField("configDir");
        cfd.setAccessible(true);
        cfd.set(loader, gameDir.resolve("config"));
        System.setProperty("worldswitch.game", gameDir.toString());
        worlds();
        Files.createDirectories(sums);
        List<String> to = new ArrayList<>(List.of(a).subList(3, a.length));
        for (String every : List.of("all", "endless")) if (to.remove(every)) {
            for (String w : WORLDS.keySet()) if (!to.contains(w) && !w.startsWith("planet_") && (every.equals("all") || !w.equals("planet"))) to.add(w);
        }
        if (a[2].equals("fresh")) {
            if (!Files.exists(sums.resolve("places.txt"))) to.add(0, "first");
            for (String name : to) {
                long t0 = System.nanoTime();
                // in a thread of its own: what the classes keep by thread would keep them and all they hold
                Throwable[] failed = {null};
                Thread t = new Thread(() -> {
                    try (Anew classes = new Anew()) {
                        classes.loadClass(WorldSwitchCheck.class.getName()).getMethod("fresh", String.class, String.class).invoke(null, name, a[1]);
                    } catch (Throwable e) {
                        failed[0] = e;
                    }
                });
                t.start();
                t.join();
                if (failed[0] != null) throw new IllegalStateException(name, failed[0]);
                String by = "";
                if (!name.equals("first") && Files.exists(sums.resolve("first")) && Files.exists(sums.resolve(name))) {
                    Map<String, String> one = read(sums, "first"), two = read(sums, name);
                    by = ", not as in the first world: " + two.keySet().stream().filter(k -> !two.get(k).equals(one.get(k))).toList();
                }
                say(String.format("%s: %d s%s", name, (System.nanoTime() - t0) / 1_000_000_000, by));
            }
            Runtime.getRuntime().halt(0);
        }
        models();
        PipelineModels.load();
        if (onlyKeys = a[2].equals("keys")) {
            int same = keys(to);
            putBack();
            say(same == 0 ? "ALL " + to.size() + " WORLDS HAVE A KEY OF THEIR OWN" : same + " WORLDS SHARE A KEY WITH ANOTHER");
            Runtime.getRuntime().halt(same == 0 ? 0 : 1);
        }
        List<String> places = Files.readAllLines(sums.resolve("places.txt"));
        int bad = 0;
        explorerFolder();
        Map<Field, Long> tables = tables();
        try {
            for (int k = 0; k < to.size(); k++) {
                // "explorer:NAME": the seed of that world shown by the explorer, with the settings of the world that was open
                boolean shown = to.get(k).startsWith("explorer:");
                String name = to.get(k).substring(to.get(k).indexOf(':') + 1), before = k == 0 ? "" : to.get(k - 1).substring(to.get(k - 1).indexOf(':') + 1);
                if (shown) LocalTerrainProvider.changeSeedFromExplorer(WORLDS.get(name).seed);
                else open(name);
                bad += tell(k == 0 ? name : (shown ? "explorer on " : "") + name + " after " + before, read(sums, name), parts(name, places),
                        k == 0 ? Map.of() : read(sums, before));
                for (var e : tables.entrySet()) {
                    long now = state(e.getKey().get(null), 0);
                    if (now == e.getValue()) continue;
                    e.setValue(now);
                    if (written.add(e.getKey())) say("      written to: " + e.getKey().getDeclaringClass().getName().substring(38) + "." + e.getKey().getName());
                }
            }
        } finally {
            putBack();
            explorerFolderGone();
        }
        say(bad == 0 ? "ALL AS IF OPENED FIRST" : bad + " PARTS ARE NOT THE WORLD'S OWN");
        Runtime.getRuntime().halt(bad == 0 ? 0 : 1);
    }

    /**
     * How many of these worlds would be shown another one's tiles: the explorer keeps its tiles on disk by a key made of
     * the seed and the settings, so a setting that changes the ground has to be in it (see laterOptions in LocalTerrainProvider).
     */
    private static int keys(List<String> names) throws Exception {
        Method key = Class.forName(EXPLORER).getDeclaredMethod("worldKey");
        key.setAccessible(true);
        Map<String, String> of = new HashMap<>();
        int same = 0;
        for (String name : names) {
            open(name);
            String k = (String) key.invoke(null), other = of.putIfAbsent(k, name);
            if (other == null) continue;
            same++;
            say("  " + name + " has the key of " + other + ": " + k);
        }
        return same;
    }

    private static final Set<Field> written = new HashSet<>();

    /**
     * The final static fields that look like tables (arrays, and objects of the mod with fields of their own), each with a
     * sum of what is in it: one that is written to while worlds are worked out is no table, and somebody has to say what it is.
     */
    private static Map<Field, Long> tables() throws Exception {
        Map<Field, Long> all = new LinkedHashMap<>();
        for (String n : WorldCachesCheck.names()) {
            try {
                for (Field f : Class.forName(n).getDeclaredFields()) {
                    Class<?> t = f.getType();
                    int m = f.getModifiers();
                    if (!java.lang.reflect.Modifier.isStatic(m) || !java.lang.reflect.Modifier.isFinal(m) || f.isSynthetic()
                            || !t.isArray() && (!WorldCachesCheck.ours(t.getName()) || t.isEnum())) continue;
                    f.setAccessible(true);
                    all.put(f, state(f.get(null), 0));
                }
            } catch (LinkageError e) {
                // (does not load without the game: nothing of it is used here either)
            }
        }
        say("  " + all.size() + " tables watched");
        return all;
    }

    private static long state(Object o, int depth) throws IllegalAccessException {
        if (o == null) return 0;
        long h = 17;
        if (o instanceof Object[] all) {
            for (Object x : all) h = h * 31 + state(x, depth);
            return h;
        }
        if (o.getClass().isArray()) {
            for (int k = 0, n = java.lang.reflect.Array.getLength(o); k < n; k++) h = h * 31 + java.lang.reflect.Array.get(o, k).hashCode();
            return h;
        }
        h = System.identityHashCode(o);
        if (depth < 2 && !(o instanceof Enum) && WorldCachesCheck.ours(o.getClass().getName())) for (Field f : o.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            Object v = f.get(o);
            h = h * 31 + (f.getType().isPrimitive() ? v.hashCode() : state(v, depth + 1));
        }
        return h;
    }

    /** (Minecraft sends System.out to its log.) */
    private static void say(String line) {
        OUT.println(line);
    }

    private static final java.io.PrintStream OUT = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);

    private static int tell(String what, Map<String, String> fresh, Map<String, String> now, Map<String, String> before) {
        List<String> wrong = new ArrayList<>(), differ = new ArrayList<>();
        for (var e : fresh.entrySet()) {
            if (!e.getValue().equals(now.get(e.getKey()))) wrong.add(e.getKey());
            if (!e.getValue().equals(before.get(e.getKey()))) differ.add(e.getKey());
        }
        say((!wrong.isEmpty() ? "WRONG " : differ.isEmpty() && !before.isEmpty() ? "BLIND " : "ok    ") + what + (before.isEmpty() ? "" : " (should differ in " + differ + ")")
                + (wrong.isEmpty() ? "" : ": not as in a fresh game " + wrong));
        return wrong.size();
    }

    private static Map<String, String> read(Path sums, String name) throws Exception {
        Map<String, String> m = new LinkedHashMap<>();
        for (String l : Files.readAllLines(sums.resolve(name))) m.put(l.substring(0, l.indexOf(' ')), l.substring(l.indexOf(' ') + 1));
        return m;
    }
}
