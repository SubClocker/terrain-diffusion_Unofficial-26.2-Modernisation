package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.golden.Digest;
import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * A planet has two climates: the one its ground was made and carved with ({@link PlanetMap#reliefCorrection}), and its own
 * year, which everything that lives on the ground reads ({@link PlanetMap#yearShift}). A step that shapes the ground must
 * never read the second, or hills, dunes and shores move whenever the year is improved, and new chunks no longer fit
 * the old ones. Two checks:
 *
 * <p><b>Who asks</b> (no arguments, a second, part of every build): finds in the compiled classes every method around the
 * ground that asks for the living climate. Each must be named in {@link #LIVING} with what it does with it. A new one
 * fails: use {@link WorldPipeline#getRelief}, {@link WorldPipeline#getReliefClimateBase} or
 * {@link WorldPipeline#reliefClimate} when it shapes the ground, else name it there.
 *
 * <p><b>The ground itself</b> (minutes, stand-in terrain models): makes tiles three times, with the planet's own year,
 * with the year the ground was made with, and with a year 12 K off. The climate must differ, and not one bit of the
 * ground, the rivers, their beds, the talus or the dunes may.
 *
 * <pre>
 * java -Xmx1g -cp (test classes, main classes, resources, Minecraft and libraries) \
 *     com.github.xandergos.terraindiffusionmc.pipeline.ReliefClimateCheck [GAMEDIR SEED:X,Z ...]
 * </pre>
 * Places in blocks at scale 8, poleward of 30 degrees (nearer the equator the two climates are one). A seed with a
 * {@code ~} before it is an endless world, where the year has no effect at all. Exit code 0 when all is well.
 */
public final class ReliefClimateCheck {
    private static final String ROOT = "com/github/xandergos/terraindiffusionmc/";
    /** Packages whose code shapes the ground, or could. */
    private static final String[] AROUND = {"pipeline/", "hydro/", "lem/", "worldgen/"};

    /** What hands out the living climate. */
    private static final Set<String> SOURCES = Set.of(
            "pipeline/WorldPipeline.get", "pipeline/WorldPipeline.getClimateBase", "pipeline/WorldPipeline.getClimateCoarse",
            "pipeline/WorldPipeline.conditioningClimate", "pipeline/PlanetMap.trueClimate", "pipeline/PlanetMap.yearShift",
            "pipeline/PlanetMap.correction", "pipeline/PlanetMap.yT", "pipeline/PlanetMap.yS",
            "pipeline/LocalTerrainProvider.getPipelineData", "pipeline/LocalTerrainProvider.getPipelineClimateBase",
            "pipeline/LocalTerrainProvider.conditioningClimate", "pipeline/LocalTerrainProvider.peekClimate");

    /** Who may ask for it, and what for: nothing here may change a height, a river or a shore's shape. */
    private static final Map<String, String> LIVING = Map.ofEntries(
            Map.entry("pipeline/PlanetMap.seasons", "works the planet's own year out"),
            Map.entry("pipeline/PlanetMap.yearShift", "hands it out"),
            Map.entry("pipeline/PlanetMap.correction", "hands it out"),
            Map.entry("pipeline/PlanetMap.trueClimate", "hands it out: weather, circulation, villages, the explorer's globe"),
            Map.entry("pipeline/WorldPipeline.computeClimate", "hands it out, or the climate of the relief when asked for that"),
            Map.entry("pipeline/WorldPipeline.coarseClimate", "hands it out, or the climate of the relief when asked for that"),
            Map.entry("pipeline/WorldPipeline.conditioningClimate", "hands it out"),
            Map.entry("pipeline/LocalTerrainProvider.conditioningClimate", "hands it out: weather, sun, villages"),
            Map.entry("pipeline/LocalTerrainProvider.peekClimate", "hands it out: weather, snow"),
            Map.entry("pipeline/LocalTerrainProvider.getPipelineData", "hands it out: the explorer"),
            Map.entry("pipeline/LocalTerrainProvider.getPipelineClimateBase", "hands it out: the explorer"),
            Map.entry("pipeline/LocalTerrainProvider.getPipelineDetail", "temperature and biomes of the explorer's map"),
            Map.entry("pipeline/LocalTerrainProvider.classifyNative", "biomes"),
            Map.entry("pipeline/LocalTerrainProvider.classifyEcotones", "biomes"),
            Map.entry("pipeline/LocalTerrainProvider.handleUpsampled", "biomes, plants, what grows on a shore; the steps that carve get WorldPipeline.reliefClimate"),
            Map.entry("pipeline/SpawnClimate$1.climate", "where a new 1:1 world begins: in a month its player can stand; the ground there is not touched"),
            Map.entry("pipeline/LocalTerrainProvider.springSquare", "how warm a hot spring is, and with it its rim; laid on finished tiles"),
            Map.entry("pipeline/SpringField$1.yearAtSea", "the same"),
            Map.entry("pipeline/SeaIceField.coarse", "sea ice and polynyas"));

    private static int bad;

    private static void fail(String what) {
        System.out.println("FAIL  " + what);
        bad++;
    }

    public static void main(String[] a) throws Exception {
        whoAsks();
        if (a.length > 1) ground(a);
        System.out.println(bad == 0 ? "PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    // -------------------------------------------------------------------------
    // who asks

    private static void whoAsks() throws Exception {
        Map<String, Set<String>> asked = new TreeMap<>();
        int classes = 0;
        URI home = WorldPipeline.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        try (FileSystem jar = home.getPath().endsWith(".jar") ? FileSystems.newFileSystem(Path.of(home), (ClassLoader) null) : null) {
            Path root = (jar == null ? Path.of(home) : jar.getPath("/")).resolve(ROOT);
            for (String p : AROUND) {
                Path dir = root.resolve(p);
                if (!Files.isDirectory(dir)) continue;
                try (Stream<Path> files = Files.walk(dir)) {
                    for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".class"))::iterator) {
                        scan(ClassFile.of().parse(Files.readAllBytes(f)), asked);
                        classes++;
                    }
                }
            }
        }
        // a scan that finds nothing has not looked
        if (classes < 100 || asked.size() < LIVING.size() / 2) fail("only " + classes + " classes and " + asked.size() + " methods found");
        for (var e : asked.entrySet()) {
            if (!LIVING.containsKey(e.getKey())) {
                fail(e.getKey() + " asks " + e.getValue() + " for the climate of what lives on the ground. If it shapes the "
                        + "ground, take WorldPipeline.getRelief, getReliefClimateBase or reliefClimate; if not, name it in "
                        + "ReliefClimateCheck.LIVING.");
            }
        }
        for (String k : LIVING.keySet()) if (!asked.containsKey(k)) fail(k + " no longer asks for the living climate: take it off the list");
        System.out.println(classes + " classes, " + asked.size() + " methods ask for the climate of what lives on the ground");
    }

    private static void scan(ClassModel c, Map<String, Set<String>> asked) {
        String cls = c.thisClass().asInternalName();
        if (!cls.startsWith(ROOT)) return;
        String own = cls.substring(ROOT.length());
        for (MethodModel m : c.methods()) {
            if (m.code().isEmpty()) continue;
            // the body of a lambda belongs to the method it is written in
            String name = m.methodName().stringValue();
            if (name.startsWith("lambda$")) name = name.substring(7, name.lastIndexOf('$'));
            CodeElement last = null;
            for (CodeElement e : m.code().get()) {
                if (!(e instanceof Instruction)) continue;
                List<String> to = new ArrayList<>();
                if (e instanceof InvokeInstruction i) {
                    String t = i.owner().asInternalName() + "." + i.name().stringValue();
                    // the elevation alone: get(..., false)
                    boolean none = t.endsWith("/WorldPipeline.get") && last instanceof ConstantInstruction k && Integer.valueOf(0).equals(k.constantValue());
                    if (!none) to.add(t);
                } else if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD) {
                    to.add(f.owner().asInternalName() + "." + f.name().stringValue());
                } else if (e instanceof InvokeDynamicInstruction d) {
                    for (var x : d.bootstrapArgs()) {
                        if (x instanceof DirectMethodHandleDesc h) {
                            to.add(h.owner().descriptorString().substring(1).replace(";", "") + "." + h.methodName());
                        }
                    }
                }
                for (String t : to) {
                    if (!t.startsWith(ROOT)) continue;
                    String s = t.substring(ROOT.length());
                    if (SOURCES.contains(s)) {
                        asked.computeIfAbsent(own + "." + name, k -> new TreeSet<>()).add(s.substring(s.lastIndexOf('/') + 1));
                    }
                }
                last = e;
            }
        }
    }

    // -------------------------------------------------------------------------
    // the ground itself

    private static final class Tile {
        final Map<String, Object> ground = new LinkedHashMap<>();
        short[][] biomes;
        float t, sd;
    }

    private static float[] fine;

    private static void ground(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Path gameDir = Path.of(a[0]);
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method sgd = fl.getDeclaredMethod("setGameDir", Path.class);
        sgd.setAccessible(true);
        sgd.invoke(loader, gameDir);
        set(fl, "configDir", loader, gameDir.resolve("config"));
        StandInModels.use();
        PipelineModels.load();
        set(LocalTerrainProvider.class, "floatSink", null, (java.util.function.BiConsumer<int[], float[]>) (at, h) -> fine = h.clone());

        Map<String, List<int[]>> worlds = new LinkedHashMap<>();
        for (int k = 1; k < a.length; k++) {
            String[] s = a[k].split("[:,]");
            worlds.computeIfAbsent(s[0], x -> new ArrayList<>()).add(new int[]{Integer.parseInt(s[1]), Integer.parseInt(s[2])});
        }
        for (var w : worlds.entrySet()) world(w.getKey(), w.getValue());
    }

    private static void world(String name, List<int[]> places) throws Exception {
        boolean planet = !name.startsWith("~");
        long seed = Long.parseLong(name.replace("~", ""));
        ContinentSize size = planet ? ContinentSize.EARTH : ContinentSize.DEFAULT;
        set(WorldScaleManager.class, "currentScale", null, 8);
        ContinentSize.set(size);
        WorldPlanet.set(planet ? WorldPlanet.CURRENT : WorldPlanet.ENDLESS, size, 8);
        WorldTectonics.set(planet ? WorldTectonics.forNewWorld() : WorldTectonics.PLACED);
        LocalTerrainProvider.init(seed);
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        PlanetMap pm = p.planet();
        List<Tile> own = tiles(p, places);
        if (pm == null) {
            again(p, seed);
            compare(seed, places, own, tiles(p, places), "made again", false);
            return;
        }
        for (int k = 0; k < pm.yT.length; k++) {
            pm.yT[k] = pm.gT[k];
            pm.yS[k] = pm.gS[k];
        }
        again(p, seed);
        List<Tile> told = tiles(p, places);
        compare(seed, places, told, own, "with the planet's own year", true);
        for (int k = 0; k < pm.yT.length; k++) {
            pm.yT[k] = pm.gT[k] + (pm.gT[k] > 5 ? -12 : 12);
            pm.yS[k] = 0.5f * pm.gS[k];
        }
        again(p, seed);
        compare(seed, places, told, tiles(p, places), "with a year 12 K off", true);
    }

    private static List<Tile> tiles(WorldPipeline p, List<int[]> places) throws Exception {
        List<Tile> out = new ArrayList<>();
        for (int[] at : places) {
            int z0 = Math.floorDiv(at[1], 256) * 256, x0 = Math.floorDiv(at[0], 256) * 256;
            Tile t = new Tile();
            fine = null;
            LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + 256, x0 + 256);
            t.biomes = d.biomeIds;
            t.ground.put("fine height", fine);
            // everything but what lives there: biomes, plants, and whether a shore zone is a marsh, a mangrove or bare
            for (Field f : LocalTerrainProvider.HeightmapData.class.getFields()) {
                if (Modifier.isStatic(f.getModifiers()) || Set.of("biomeIds", "flora", "shore").contains(f.getName())) continue;
                t.ground.put(f.getName(), f.get(d));
            }
            int i = z0 / 8 + 16, j = x0 / 8 + 16;
            float[] c = LocalTerrainProvider.getPipelineClimateBase(i, j, i + 1, j + 1);
            t.t = c[0];
            t.sd = c[1];
            out.add(t);
        }
        return out;
    }

    private static void compare(long seed, List<int[]> places, List<Tile> was, List<Tile> now, String how, boolean moves) {
        for (int k = 0; k < was.size(); k++) {
            Tile a = was.get(k), b = now.get(k);
            String at = String.format(java.util.Locale.ROOT, "%d x %d z %d %s: mean %.1f -> %.1f degC, SD %.1f -> %.1f K", seed,
                    places.get(k)[0], places.get(k)[1], how, a.t, b.t, a.sd / 100, b.sd / 100);
            int living = 0, all = 0;
            for (int r = 0; r < a.biomes.length; r++) for (int c = 0; c < a.biomes[r].length; c++, all++) if (a.biomes[r][c] != b.biomes[r][c]) living++;
            StringBuilder wrong = new StringBuilder();
            for (String f : a.ground.keySet()) {
                if (!Digest.of(a.ground.get(f)).equals(Digest.of(b.ground.get(f)))) wrong.append(' ').append(f).append(difference(a.ground.get(f), b.ground.get(f)));
            }
            if (a.ground.get("fine height") == null) wrong.append(" no fine height seen");
            boolean differs = a.t != b.t || a.sd != b.sd;
            if (differs != moves) fail(at + ": the climate " + (moves ? "did not move, so this place shows nothing" : "moved"));
            if (!moves && living > 0) fail(at + ": " + living + " columns of another biome");
            if (wrong.length() > 0) fail(at + ": the GROUND MOVED:" + wrong);
            else System.out.printf(java.util.Locale.ROOT, "ok    %s; %.0f m of relief, biome changed on %.0f %% of the tile, ground the same bit for bit (%s, biomes %s)%n", at,
                    range(a.ground.get("fine height")), 100.0 * living / all, Digest.of(a.ground), Digest.of((Object) b.biomes));
        }
    }

    private static float range(Object fine) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float v : (float[]) fine) {
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        return hi - lo;
    }

    private static String difference(Object a, Object b) {
        double most = 0;
        int n = 0, all = 0;
        if (a instanceof float[] x && b instanceof float[] y && x.length == y.length) {
            all = x.length;
            for (int k = 0; k < all; k++) if (x[k] != y[k]) {
                n++;
                most = Math.max(most, Math.abs(x[k] - y[k]));
            }
        } else if (a instanceof short[][] x && b instanceof short[][] y && x.length == y.length) {
            for (int r = 0; r < x.length; r++) for (int c = 0; c < x[r].length; c++, all++) if (x[r][c] != y[r][c]) {
                n++;
                most = Math.max(most, Math.abs(x[r][c] - y[r][c]));
            }
        }
        return all == 0 ? "" : String.format(java.util.Locale.ROOT, " (%d of %d columns, by up to %.3g)", n, all, most);
    }

    /** Drops everything worked out so far but the planet's map, as for a world just opened. */
    private static void again(WorldPipeline p, long seed) throws Exception {
        LocalTerrainProvider.withHydro(h -> {
            try {
                Field ts = WorldPipeline.class.getDeclaredField("tileStore"), dc = WorldPipeline.class.getDeclaredField("detailCondCache");
                ts.setAccessible(true);
                dc.setAccessible(true);
                ((com.github.xandergos.terraindiffusionmc.infinitetensor.MemoryTileStore) ts.get(p)).clearAllCaches();
                ((Map<?, ?>) dc.get(p)).clear();
                WorldCaches.empty();
                HydroNetwork net = new HydroNetwork(p::getHydroCoarse, seed);
                set(WorldPipeline.class, "hydro", p, net);
                set(WorldPipeline.class, "rivers", p, new RiverRouter(net, p::getLowfreqElevation, p::getFineElevation, seed));
                // every map a step of the pipeline keeps its blocks in, those of steps yet to come too
                URI home = WorldPipeline.class.getProtectionDomain().getCodeSource().getLocation().toURI();
                for (String dir : new String[]{"pipeline", "hydro"}) {
                    try (Stream<Path> files = Files.list(Path.of(home).resolve(ROOT + dir))) {
                        for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".class"))::iterator) clear(dir, f);
                    }
                }
            } catch (ReflectiveOperationException | IOException | java.net.URISyntaxException e) {
                throw new IllegalStateException(e);
            }
            return null;
        });
        LocalTerrainProvider.clearCache();
    }

    private static void clear(String dir, Path f) throws ReflectiveOperationException {
        String n = f.getFileName().toString();
        Class<?> c = Class.forName(ROOT.replace('/', '.') + dir + "." + n.substring(0, n.length() - 6));
        for (Field x : c.getDeclaredFields()) {
            if (!Modifier.isStatic(x.getModifiers()) || !Map.class.isAssignableFrom(x.getType())) continue;
            x.setAccessible(true);
            Object m = x.get(null);
            if (m == null) continue;
            synchronized (m) {
                try {
                    ((Map<?, ?>) m).clear();
                } catch (UnsupportedOperationException e) {
                    // a table, not a cache
                }
            }
        }
    }

    private static void set(Class<?> c, String field, Object of, Object value) throws ReflectiveOperationException {
        Field f = c.getDeclaredField(field);
        f.setAccessible(true);
        f.set(of, value);
    }

    private ReliefClimateCheck() {
    }
}
