package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.village.RoadNetwork;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlanner;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Nothing worked out for one world may be there in the next one opened in the same game ({@link WorldCaches}). Looks
 * through the static fields of the classes that make land, water, plants and villages for everything that can hold
 * something: maps, collections, things kept by thread, references, and fields that are set later. Fails on one that is not
 * emptied by {@link WorldCaches} and not in the list of exceptions below, each with its reason. Also shows that emptying
 * works, for work that ends late too. Part of the build; a few seconds.
 */
public final class WorldCachesCheck {
    private static final String ROOT = "com.github.xandergos.terraindiffusionmc.";
    private static final String[] PACKAGES = {"pipeline", "hydro", "lem", "infinitetensor", "worldgen", "world", "village"};

    /** Field, reason. */
    private static final Map<String, String> EXCEPTIONS = new HashMap<>();

    private static void not(String why, String... fields) {
        for (String f : fields) EXCEPTIONS.put(f, why);
    }

    static {
        not("kept by thread; compares LocalTerrainProvider.cacheStamp(), which has the world's number in it",
                "worldgen.CliffRelief.COLUMNS", "worldgen.CliffRelief.NODES", "worldgen.Landforms.CELLS",
                "worldgen.Landforms.COLUMNS", "worldgen.TDSurfaceRules.SHARED_COLUMN", "worldgen.soil.SoilInputs.TILES",
                "worldgen.soil.SoilLattice.CACHE", "worldgen.periglacial.TileTerrain.INSTANCE", "world.RiverCurtain.LAST",
                "world.RiverWater.LAST", "world.RiverWater.LAST_CHANNEL", "world.RiverWater.LAST_PEEK",
                "world.RiverWater.LAST_ENTITY", "world.RiverWater.LAST_ICE", "world.TerrainDiffusionDensityFunction.COLUMNS");
        not("kept by thread; compares WorldCaches.number()",
                "worldgen.StrataStyle.PROV_CACHE");
        not("kept by thread for the columns of one pass over one chunk, and compares the pass",
                "worldgen.TalusSurfaceRule.SLOT", "worldgen.soil.SoilRuleSource.SLOT");
        not("room to work in, or a flag for the time of one call: written before it is read",
                "pipeline.BarrierIslands.LAST_ZONE", "pipeline.BiomeClassifier.COARSE", "pipeline.Volcanism.TL",
                "pipeline.LocalTerrainProvider.WISH", "pipeline.LocalTerrainProvider.RUNNING", "worldgen.CoastDecorator.OWN",
                "worldgen.disturbance.DisturbanceHooks.LOG", "worldgen.disturbance.DisturbanceHooks.EXEMPT",
                "worldgen.flora.FloraFeature.GROWING", "world.RiverIce.FLOW", "world.RiverWater.FLOW", "world.RiverWater.LIP");
        not("noise of a seed (and of the metres per block) alone, and compares them",
                "pipeline.DesertDunes.noises", "pipeline.GaussianNoisePatch.TILES", "worldgen.GroundDecorFeature.patches",
                "worldgen.periglacial.PatternedGround.shared", "worldgen.wetland.PeatBog.sampler");
        not("the same in every world: made of a file of the mod, of constants, or of the game's own lists of blocks and biomes",
                "pipeline.ModelAssetManager.HASHES", "pipeline.SyntheticMapFactory.cachedDataQuantiles",
                "pipeline.WernerDunes.templates", "worldgen.CliffRelief.HARDNESS", "worldgen.SeaWater.BY_KEY",
                "worldgen.soil.SoilCatalogue.BY_PATH", "worldgen.soil.SoilCatalogue.METRES",
                "worldgen.soil.SoilCatalogue.BY_NAME", "worldgen.decor.DecorBlocks$Rock.BY_ID",
                "worldgen.decor.DecorBlocks.ROCKS", "worldgen.decor.DecorBlocks.STICKS", "worldgen.decor.DecorBlocks.ALL",
                "worldgen.decor.DecorBlocks.ITEMS", "worldgen.periglacial.PatternTemplates.templates",
                "worldgen.flora.FloraCatalogue.instance", "worldgen.flora.FloraFeature.BLOCKS",
                "worldgen.flora.FloraFeature.BY_FORM", "worldgen.flora.FloraGate.IDS", "worldgen.flora.FloraZones.instance",
                "worldgen.flora.GroundCover.instance", "village.building.BuildingCatalogue.DESIGNS",
                "village.building.Kit.CACHE", "world.PlanetWrap.PRELOAD", "world.PlanetWrap.CROSSING");
        not("made of a world's registry, and compares it (or asks about its entries only)",
                "worldgen.disturbance.DisturbanceFeature.features", "worldgen.disturbance.DisturbanceFeature.featuresFor",
                "worldgen.flora.FloraFeature.resolved", "worldgen.flora.FloraGate.resolved",
                "worldgen.TDBiomeMembership.BIOMES", "worldgen.TDBiomeMembership.SEA_ICE");
        not("a setting of the world, set when it is opened",
                "world.AzonalBiomeToggles.disabled", "world.ContinentSize.current", "world.WorldFarming.current",
                "world.WorldPlanet.size", "world.WorldScaleManager.preparedContinents",
                "pipeline.LocalTerrainProvider.instanceContinents");
        not("the models and the pipeline, which is told of every change of world",
                "pipeline.LocalTerrainProvider.INSTANCE", "pipeline.OnnxModel.gpuSlotHolder",
                "pipeline.OnnxModel.activeGpuSession", "pipeline.PipelineModels.INSTANCE",
                "pipeline.PipelineModels.loadDone", "pipeline.PipelineModels.loadFailure",
                "infinitetensor.InfiniteTensor.beforeWindow");
        not("what is being made at this moment: each takes itself out when it is done",
                "pipeline.LocalTerrainProvider.CLIMATE_REQUESTS", "pipeline.LocalTerrainProvider.TILE_REQUESTS");
        not("about players and creatures, put away as they leave or as the server stops",
                "world.PlanetWrap.LAST_WRAP", "world.RiverFlowSync.SENT", "world.RiverFlowSync.LAST",
                "world.RiverFlowSync.REMOTE", "village.Travellers.TRIPS", "village.Travellers.TO_REMOVE",
                "village.Travellers.OWN");
        not("only which pipeline the blocks beside it are of; they are emptied",
                "pipeline.PolynyaField.owner", "pipeline.SeaIceField.owner");
        not("for tests, tools and measuring only",
                "pipeline.GroundDetail.lastDebug", "pipeline.LocalTerrainProvider.floatSink", "pipeline.OnnxModel.stand",
                "pipeline.SeaIceField.testSource", "hydro.DeltaRCM.debugH", "worldgen.flora.FloraFeature.FORMT",
                "worldgen.flora.FloraFeature.WHY", "worldgen.flora.FloraFeature.TAB", "village.SiteClimate.source",
                "village.Travellers.anchor");
        not("this list itself",
                "pipeline.WorldCaches.MAPS", "pipeline.WorldCaches.OTHERS");
    }

    public static void main(String[] a) throws Exception {
        List<String> bad = new ArrayList<>();
        TreeSet<String> used = new TreeSet<>();
        int seen = 0, emptied = 0;
        Path at = Path.of(WorldCaches.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> names;
        try (Stream<Path> all = Files.walk(at.resolve(ROOT.replace('.', '/')))) {
            names = all.filter(p -> p.toString().endsWith(".class")).map(p -> at.relativize(p).toString().replace('/', '.').replace('\\', '.'))
                    .map(n -> n.substring(0, n.length() - 6)).filter(WorldCachesCheck::ours).sorted().toList();
        }
        for (String n : names) {
            Class<?> c = Class.forName(n, false, WorldCachesCheck.class.getClassLoader());
            for (Field f : c.getDeclaredFields()) {
                if (!canHold(f)) continue;
                String name = n.substring(ROOT.length()) + "." + f.getName();
                seen++;
                if (EXCEPTIONS.containsKey(name)) {
                    used.add(name);
                    continue;
                }
                Object v;
                try {
                    f.setAccessible(true);
                    v = f.get(null);
                } catch (Throwable e) {   // (the class needs the game to load)
                    bad.add(name + ": not to be looked at without the game (" + e + ")");
                    continue;
                }
                if (WorldCaches.knows(c, f.getName(), v)) emptied++;
                else if (v == null || !fixed(v)) bad.add(name + ": " + f.getType().getSimpleName());
            }
        }
        for (String e : EXCEPTIONS.keySet()) if (!used.contains(e)) bad.add(e + ": in the list of exceptions, but there is no such field");
        late(bad);
        village(bad);
        System.out.println(names.size() + " classes, " + seen + " static fields that can hold something: " + emptied + " emptied at a change of world, "
                + used.size() + " that need not be");
        if (!bad.isEmpty()) {
            bad.forEach(b -> System.out.println("  " + b));
            System.out.println(bad.size() + " static fields may keep something of the world before: make the map with WorldCaches.kept, tell "
                    + "WorldCaches.also how to empty it, or name it with a reason in WorldCachesCheck");
            System.exit(1);
        }
    }

    private static boolean ours(String name) {
        for (String p : PACKAGES) if (name.startsWith(ROOT + p + ".")) return true;
        return false;
    }

    /** A static field that may hold something that was worked out: a container, or a reference that is set later. */
    private static boolean canHold(Field f) {
        Class<?> t = f.getType();
        if (!Modifier.isStatic(f.getModifiers()) || f.isSynthetic() || t.isPrimitive() || t == String.class) return false;
        return !Modifier.isFinal(f.getModifiers()) || container(t) || t.isArray() && !t.getComponentType().isPrimitive()
                || ours(t.getName()) && !t.isEnum() && Stream.of(t.getDeclaredFields()).anyMatch(g -> !Modifier.isStatic(g.getModifiers()) && container(g.getType()));
    }

    private static boolean container(Class<?> t) {
        return Map.class.isAssignableFrom(t) || Collection.class.isAssignableFrom(t) || ThreadLocal.class.isAssignableFrom(t)
                || java.lang.ref.Reference.class.isAssignableFrom(t);
    }

    /** What cannot be added to (Map.of and the like), and arrays that are full from the start: tables, not caches. */
    private static boolean fixed(Object v) {
        if (v instanceof Object[] all) return !java.util.Arrays.asList(all).contains(null);
        String n = v.getClass().getName();
        return n.startsWith("java.util.ImmutableCollections") || n.startsWith("java.util.Collections$Unmodifiable")
                || n.startsWith("java.util.Collections$Empty") || n.startsWith("com.google.common.collect.Regular") || v instanceof java.util.EnumMap;
    }

    /** A worker that still holds a village of a closed world finds nothing more, and leaves nothing for the next world. */
    private static void village(List<String> bad) {
        SettlementIndex.Settlement old = new SettlementIndex.Settlement(5, 0, 0, 12, 1f, 60, 140, 9L, WorldCaches.number());
        WorldCaches.empty();
        if (!RoadNetwork.neighbours(old).isEmpty()) bad.add("a village of a closed world has neighbours");
        SettlementIndex.Settlement now = new SettlementIndex.Settlement(6, 900, 0, 12, 1f, 60, 140, 8L, WorldCaches.number());
        if (RoadNetwork.link(old, new RoadNetwork.Nb(now, 0, false)) != null) bad.add("a road is led to a village of a closed world");
        if (RoadNetwork.link(now, new RoadNetwork.Nb(old, 0, false)) != null) bad.add("a road is led from a village to one of a closed world");
        if (!SettlementPlanner.plan(old).rejected || SettlementPlanner.peek(old.id()) != null) bad.add("a village of a closed world is planned");
        try {
            for (String f : new String[]{"NBS", "LINKS"}) {
                Field m = RoadNetwork.class.getDeclaredField(f);
                m.setAccessible(true);
                if (!((Map<?, ?>) m.get(null)).isEmpty()) bad.add("RoadNetwork." + f + " keeps something of a closed world");
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Work that began before a change of world puts nothing in after it. */
    private static void late(List<String> bad) {
        Map<Integer, String> m = WorldCaches.kept(new HashMap<>());
        int before = WorldCaches.number();
        WorldCaches.put(m, 1, "of the first world", before);
        if (m.size() != 1) bad.add("WorldCaches.put keeps nothing");
        WorldCaches.empty();
        if (!m.isEmpty()) bad.add("WorldCaches.empty leaves a map as it was");
        WorldCaches.put(m, 2, "late", before);
        if (!"late".equals(WorldCaches.putIfAbsent(m, 3, "late", before))) bad.add("WorldCaches.putIfAbsent does not return what was made");
        if (!m.isEmpty()) bad.add("work of the last world is kept in the next one");
        WorldCaches.put(m, 2, "of the second world", WorldCaches.number());
        if (m.size() != 1) bad.add("WorldCaches.put keeps nothing after a change of world");
    }
}
