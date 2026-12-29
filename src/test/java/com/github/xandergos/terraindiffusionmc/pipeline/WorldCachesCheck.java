package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.village.Livelihood;
import com.github.xandergos.terraindiffusionmc.village.RoadNetwork;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlanner;
import com.github.xandergos.terraindiffusionmc.village.SiteKind;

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
    private static final String[] PACKAGES = {"pipeline", "hydro", "lem", "infinitetensor", "worldgen", "world", "village", "explorer", "weather",
            "farming", "trees", "indoor", "body"};

    /** Field, reason. */
    private static final Map<String, String> EXCEPTIONS = new HashMap<>();

    private static void not(String why, String... fields) {
        for (String f : fields) EXCEPTIONS.put(f, why);
    }

    static {
        not("kept by thread; compares LocalTerrainProvider.cacheStamp(), which has the world's number in it",
                "worldgen.CliffRelief.COLUMNS", "worldgen.CliffRelief.NODES", "worldgen.Landforms.CELLS",
                "worldgen.Landforms.COLUMNS", "worldgen.TDSurfaceRules.SHARED_COLUMN", "worldgen.RockToday.COLUMNS", "worldgen.HistoryBlocks.DESK",
                "worldgen.soil.SoilInputs.TILES",
                "worldgen.soil.SoilLattice.CACHE", "worldgen.periglacial.TileTerrain.INSTANCE", "world.RiverCurtain.LAST",
                "world.RiverWater.LAST", "world.RiverWater.LAST_CHANNEL", "world.RiverWater.LAST_PEEK",
                "world.RiverWater.LAST_ENTITY", "world.RiverWater.LAST_ICE", "world.TerrainDiffusionDensityFunction.COLUMNS");
        not("kept by thread; compares WorldCaches.number()",
                "worldgen.StrataStyle.PROV_CACHE", "worldgen.rock.RockCountry.DESK");
        not("kept by thread for the columns of one pass over one chunk, and compares the pass",
                "worldgen.TalusSurfaceRule.SLOT", "worldgen.soil.SoilRuleSource.SLOT");
        not("kept by thread for one chunk, and begun anew for each by SettlementFeature before anything asks it",
                "village.Laid.HERE");
        not("room to work in, or a flag for the time of one call: written before it is read",
                "pipeline.BarrierIslands.LAST_ZONE", "pipeline.BiomeClassifier.COARSE", "pipeline.Volcanism.TL",
                "pipeline.LocalTerrainProvider.WISH", "pipeline.LocalTerrainProvider.RUNNING", "pipeline.LocalTerrainProvider.REFUSED", "worldgen.CoastDecorator.OWN",
                "worldgen.disturbance.DisturbanceHooks.LOG", "worldgen.disturbance.DisturbanceHooks.EXEMPT",
                "worldgen.flora.FloraFeature.GROWING", "worldgen.WallColumn.DESK", "world.RiverIce.FLOW", "world.RiverWater.FLOW", "world.RiverWater.LIP",
                "village.KeptTrees.PLAN", "village.KeptTrees.OTHERS", "explorer.ExplorerWeather$Today.SCRATCH",
                "trees.LivingTreePlacer.SCRATCH", "trees.TreeFelling.QUIET", "trees.TreeFelling.CUT", "trees.TreeSeeds.TREE",
                "weather.ClientWeather.DEW_OUT", "weather.ClientWeather.POINT", "weather.ClientWeather.DIAG", "weather.ClientWeather.UVI",
                "weather.LegacyRegionalView.DRIVER_SCRATCH", "weather.WeatherNet.SCRATCH", "weather.WindHazards.SCRATCH",
                "weather.WorldHooks.jobAir", "world.KnownSearch.RUNNING", "weather.core.AirModel.SCRATCH", "weather.core.LocalWindKernel.SCRATCH",
                "weather.sun.LocalSun.CONTEXT");
        not("the last answer for one block in one tick, and compares both",
                "farming.FarmGrowth.last", "weather.sun.LocalSun.TICK_CACHE");
        not("noise of a seed (and of the metres per block) alone, and compares them",
                "pipeline.DesertDunes.noises", "pipeline.GaussianNoisePatch.TILES", "worldgen.GroundDecorFeature.patches",
                "worldgen.periglacial.PatternedGround.shared", "worldgen.wetland.PeatBog.sampler");
        not("the same in every world: made of a file of the mod, of constants, or of the game's own lists of blocks and biomes",
                "worldgen.cave.CaveCarver.STATES",
                "world.SeaDepth.TABLES",   // (by scale, of the depths alone; the world's own rule is asked before the table)
                "hydro.KeptDeltas.code", "pipeline.ModelAssetManager.HASHES", "pipeline.SyntheticMapFactory.cachedDataQuantiles",
                "pipeline.WernerDunes.templates", "worldgen.CliffRelief.HARDNESS", "worldgen.SeaWater.BY_KEY",
                "worldgen.soil.SoilCatalogue.BY_PATH", "worldgen.soil.SoilCatalogue.METRES",
                "worldgen.soil.SoilCatalogue.BY_NAME", "worldgen.soil.SoilCatalogue.BY_ID", "worldgen.TDBiome.BY_ID",
                "pipeline.BiomeClassifier.VARIANT_OF", "worldgen.disturbance.DisturbanceField$Window.CHANNELS",
                "worldgen.disturbance.DisturbanceRegimes.BY_ID", "worldgen.decor.DecorBlocks$Rock.BY_ID",
                "worldgen.decor.DecorBlocks.ROCKS", "worldgen.decor.DecorBlocks.STICKS", "worldgen.decor.DecorBlocks.ALL",
                "worldgen.decor.DecorBlocks.ITEMS", "worldgen.decor.DecorBlocks.PINECONE", "worldgen.decor.DecorBlocks.SEASHELL",
                "worldgen.decor.DecorBlocks.DRIFTWOOD", "worldgen.decor.DecorBlocks.BONES",
                "worldgen.periglacial.PatternTemplates.templates",
                "worldgen.flora.FloraCatalogue.instance", "worldgen.flora.FloraFeature.BLOCKS",
                "worldgen.flora.FloraFeature.BY_FORM", "worldgen.flora.FloraGate.IDS", "worldgen.flora.FloraZones.instance",
                "worldgen.flora.GroundCover.instance", "village.building.BuildingCatalogue.DESIGNS",
                "village.building.Kit.CACHE", "village.building.Reach.FACTS", "village.Monasteries.AROUND", "world.PlanetWrap.PRELOAD",
                "world.PlanetWrap.CROSSING",
                "village.Paving.LAID", "village.building.Stonework.TABLES", "world.WorldOptions.ALL",
                "body.ClothingTable.tables", "explorer.ExplorerLayers.BY_ID", "farming.FarmClimate.BY_PATH", "farming.FarmClimate.crops",
                "farming.FarmModel.BIOME_BASE", "indoor.InsulationTable.props", "indoor.InsulationTable.classOf",
                "indoor.InsulationTable.sources", "indoor.InsulationTable.closesCache", "trees.FallingTree.TYPE",
                "trees.LivingTreePlacer.LEAVES", "trees.TreeSeeds.ITEMS", "trees.TreeSeeds.STAND_IN", "trees.block.LivingBlocks.crown",
                "trees.block.LivingBlocks.seedling", "trees.block.LivingWood.ALL", "trees.block.LivingWood.BY_ID",
                "trees.block.PalmTrunkBlock.SHAPES", "trees.block.WoodShapes.BRANCH", "trees.block.WoodShapes.TRUNK",
                "trees.core.BranchMesh.COS", "trees.core.BranchMesh.SIN", "trees.core.TreeForm.forms", "trees.core.TreeForm.byIndex",
                "trees.core.Wood.DISC", "weather.core.WeatherPerf.NAMES",
                "weather.snow.SnowRules.HIDES");
        not("stands for: there is nothing here; empty, and stays so",
                "village.Homestead.NONE", "village.Land.NONE", "village.LightStand.NONE", "village.LoneBridges.NONE", "village.Monasteries.NO_SITE",
                "village.Overlay$Baked.NONE", "village.RoadTile.EMPTY", "village.Trades$Marks.NONE", "body.HeatSources$Result.NONE",
                "explorer.ExplorerSettlements$Eyes.ALL", "worldgen.cave.CaveWays.NOTHING");
        not("set by a check alone, never in the game",
                "worldgen.cave.CaveWays.left", "worldgen.cave.CaveWays.planted");
        not("holds nothing: weak on both sides, an entry goes with the last chunk section that is of it",
                "world.SharedContents.BY_VALUE");
        not("a rule and nothing else; only a check sets another, to plant a fault",
                "trees.LivingTreePlacer.feet");
        not("says itself which world it is of; another one at every change of world",
                "village.Home.now", "village.SettlementIndex.MAKING");
        not("compared with the world that is open, and emptied, before anything of them is used",
                "village.SettlementAhead.home", "village.SettlementAhead.WANTED", "village.SettlementAhead.DONE");
        not("of the world that is open: set when it is opened, and taken away when it is closed",
                "explorer.ExplorerCourses.world", "explorer.ExplorerCourses.folder", "explorer.ExplorerCourses.EARLY",
                "village.SettlementBook.open", "explorer.MapNames.open", "village.SettlementIndex.main", "village.TownMap.dir", "village.TownMap.DAMAGED",
                "pipeline.KeptPlanet.place", "hydro.KeptDeltas.place", "world.KeptMouths.open", "pipeline.LocalTerrainProvider.world",
                "pipeline.StartProgress.stage");
        not("a method, handed over when the mod starts",
                "world.KeptMouths.things");
        not("compares the server, and does not keep it; the wish is there only during the search",
                "world.Opening.stopped", "world.Opening.gaveUp", "world.Opening.wish");
        not("writes files, each into the folder of the world it was made for",
                "village.SettlementStore.WAITING", "village.SettlementStore.saver", "village.TownMap.saver", "pipeline.KeptPlanet.writer");
        not("a thread that ends when a world is closed, or another opened; what it still has to do names the world it is for",
                "village.RoadBook.worker");
        not("kept by thread; only counts how often something was left out",
                "village.RoadNetwork.MISSES", "village.SettlementIndex.MISSED");
        not("made of a world's registry, and compares it (or asks about its entries only)",
                "worldgen.disturbance.DisturbanceFeature.features", "worldgen.disturbance.DisturbanceFeature.featuresFor",
                "worldgen.flora.FloraFeature.resolved", "worldgen.flora.FloraGate.resolved",
                "worldgen.TDBiomeMembership.BIOMES", "worldgen.TDBiomeMembership.SEA_ICE", "worldgen.TDBiomeMembership.OPEN_SEA");
        not("whom to tell of finished cells: set once by the map's side, and holds nothing of a world itself",
                "hydro.FinishedRivers.listener");
        not("a setting of the world, set when it is opened",
                "world.AzonalBiomeToggles.disabled", "world.ContinentSize.current", "world.WorldFarming.current",
                "world.WorldPlanet.size", "world.WorldScaleManager.preparedContinents",
                "pipeline.LocalTerrainProvider.instanceContinents");
        not("the models and the pipeline, which is told of every change of world",
                "pipeline.LocalTerrainProvider.INSTANCE", "pipeline.OnnxModel.gpuSlotHolder",
                "pipeline.OnnxModel.activeGpuSession", "pipeline.PipelineModels.INSTANCE",
                "pipeline.PipelineModels.loadDone", "pipeline.PipelineModels.loadFailure",
                "infinitetensor.InfiniteTensor.beforeWindow", "infinitetensor.InfiniteTensor.beforePiece");
        not("what is being made at this moment: each takes itself out when it is done",
                "pipeline.LocalTerrainProvider.CLIMATE_REQUESTS", "pipeline.LocalTerrainProvider.TILE_REQUESTS",
                "pipeline.LocalTerrainProvider.running", "pipeline.LocalTerrainProvider$Behind.current", "pipeline.LocalTerrainProvider$Behind.last",
                "pipeline.LocalTerrainProvider.aheadRuns");
        not("about players and creatures, put away as they leave or as the server stops",
                "world.PlanetWrap.LAST_WRAP", "world.RiverFlowSync.SENT", "world.RiverFlowSync.LAST",
                "world.RiverFlowSync.REMOTE", "village.Travellers.TRIPS", "village.Travellers.TO_REMOVE",
                "village.Travellers.OWN", "village.Travellers.LEFT", "body.BodyService.RUNTIME");
        not("only which pipeline the blocks beside it are of; they are emptied",
                "pipeline.PolynyaField.owner", "pipeline.SeaIceField.owner");
        not("emptied when the server stops, and only its thread puts anything in",
                "farming.FarmClimate.CLIMATE", "farming.FarmClimate.SOIL", "farming.FarmClimate.SHELTER", "farming.FarmClimate.WAITING",
                "farming.FarmClimate.TD_BIOMES", "farming.FarmClimate.NOT_TD", "farming.FarmInfoService.LAST",
                "indoor.IndoorClimate.BY_CELL", "indoor.IndoorClimate.ROOMS", "indoor.IndoorClimate.OUTDOOR",
                "indoor.IndoorClimate.GHOSTS", "indoor.IndoorClimate.PLAYERS", "indoor.IndoorClimate.lastOutdoors",
                "indoor.IndoorClimate.MELT_QUEUED", "trees.LivingTrees.WATCH", "trees.LivingTrees.clock", "trees.TreeLife.ready",
                "trees.TreeLife.around", "trees.TreeLife.spreading", "weather.AirCache.NEARS", "weather.AirCache.FULL",
                "weather.AirCache.LITE", "weather.AirCache.SECTION", "weather.LightningService.LAST_SENT",
                "weather.LightningService.STRUCK", "weather.LightningService.BOLTS", "weather.LightningService.BUSY",
                "weather.WeatherGridService.RADIUS", "weather.WeatherGridService.BUSY", "weather.WeatherGridService.FRESH",
                "weather.WeatherGridService.SENT", "weather.WeatherGridService.SENT_FAR", "weather.WeatherGridService.PAGES",
                "weather.WeatherNet.HAD_CELLS", "weather.WindHazards.zones", "weather.WindHazards.TESTS",
                "weather.WorldHooks.QUEUE", "weather.WorldHooks.QUEUED", "weather.snow.SnowBlocks.CHUNKS",
                "weather.snow.SnowBlocks.ROUND");
        not("of the weather that runs: made when a world is opened, ended when it is closed",
                "weather.WeatherService.model", "weather.WeatherService.sim", "weather.WeatherService.serverThread",
                "weather.WeatherService.override", "weather.WeatherService.weatherClock", "weather.WeatherService.SERVER",
                "weather.ColumnEngine.view", "weather.ColumnEngine.grid", "weather.ColumnEngine.executor",
                "weather.MicroEngine.INSTANCE", "weather.WeatherRuntime.regional", "weather.WeatherRuntime.micro",
                "weather.WeatherRuntime.climate", "weather.WeatherRuntime.driver", "weather.WeatherRuntime.time",
                "weather.WeatherRuntime.regionalEngine", "weather.WeatherRuntime.microEngine", "weather.WeatherGridService.STEP",
                "weather.planet.GcmService.INSTANCE", "weather.snow.Snowpack.now", "weather.snow.Snowpack.level",
                "weather.snow.Snowpack.data", "weather.snow.Snowpack.worker", "weather.sun.SunWorld.server",
                "weather.GlobalWeatherField$Holder.field");
        not("compares the pipeline it was read from",
                "weather.LandWind.last");
        not("the explorer's: its key names the world with its settings, or the world's number",
                "explorer.ExplorerFeatures.cached", "explorer.ExplorerFrontierStats.CACHE", "explorer.ExplorerPlanet.cached",
                "explorer.ExplorerRaster$PlanetGrid.cached", "explorer.ExplorerRender.planetWeather",
                "explorer.ExplorerCourses.kept", "explorer.ExplorerRivers.atlas", "explorer.ExplorerRivers.SEARCHES", "explorer.ExplorerRivers.guess",
                "explorer.ExplorerRivers.largest", "explorer.ExplorerRivers.view", "explorer.ExplorerServer.detailCache",
                "explorer.ExplorerSettlements.AREAS", "explorer.ExplorerSettlements.LONE", "explorer.ExplorerSettlements.WISHES",
                "explorer.ExplorerSettlements.spot", "explorer.ExplorerTiles.CACHE", "explorer.ExplorerTiles.PENDING",
                "explorer.ExplorerTiles.settingsKey", "explorer.ExplorerVegetation$Planet.cached");
        not("the explorer's lists out of the world's folder: compares the folder, and is let go when the server stops",
                "explorer.ExplorerNames.loadedFrom", "explorer.ExplorerNames.NAMES", "explorer.ExplorerWaypoints.loadedFrom",
                "explorer.ExplorerWaypoints.LIST", "explorer.ExplorerFiles.DAMAGED", "explorer.ExplorerTileStore.openDir");
        not("the explorer's server and its work, stopped with the game's server",
                "explorer.ExplorerExport.JOBS", "explorer.ExplorerRivers.TASKS", "explorer.ExplorerRivers.worker",
                "explorer.ExplorerServer.SERVER", "explorer.ExplorerServer.GAME_SERVER", "explorer.ExplorerServer.KEYS",
                "explorer.ExplorerServer.HEAVY_POOL", "explorer.ExplorerSettlements.surveyor", "explorer.ExplorerWants.CURRENT",
                "explorer.ExplorerWants.OPEN", "explorer.ExplorerWants.EARLY");
        not("by the number of a creature, and written anew by the message that comes before it",
                "trees.FallingTree.RECEIVED");
        not("winds of a seed alone, and compares it",
                "explorer.ExplorerTiles.windBase", "explorer.ExplorerWeather.model");
        not("for the client, which lets go of it when it leaves a world",
                "weather.ClientWeather.latest2", "weather.ClientWeather.clientThread");
        not("chosen on the screen that makes a world, and taken from there by the world that opens next",
                "world.AzonalBiomeToggles.PENDING", "world.ContinentSize.PENDING", "world.WorldBiomes.PENDING",
                "world.RecreatedWorld.read", "world.RecreatedWorld.waiting", "world.RecreatedWorld.starting",
                "world.WorldCalendar.PENDING_START_MONTH", "world.WorldDeadwood.PENDING", "world.WorldFarming.PENDING",
                "world.WorldFlora.PENDING", "world.WorldPlanet.PENDING", "world.WorldRivers.PENDING",
                "world.WorldScaleSelectionState.PENDING_SCALE", "world.WorldSprings.PENDING", "world.WorldStructures.PENDING");
        not("another part of the program that is asked, set once",
                "explorer.ExplorerSettlements.worldKey", "explorer.ExplorerSettlements.coarse",
                "explorer.MapFrontiersBridge.serverApi", "weather.WeatherRuntime.client", "weather.WindHazards.CLIENT_WIND");
        not("for tests, tools and measuring only",
                "pipeline.GroundDetail.lastDebug", "pipeline.LocalTerrainProvider.floatSink", "pipeline.OnnxModel.stand",
                "pipeline.SeaIceField.testSource", "hydro.DeltaRCM.debugH", "worldgen.flora.FloraFeature.FORMT",
                "worldgen.flora.FloraFeature.WHY", "worldgen.flora.FloraFeature.TAB", "village.SiteClimate.source",
                "village.Travellers.anchor", "pipeline.OnnxModel.SPEED", "village.Country.source", "village.Terrain.source",
                "village.HarbourLight.source", "village.MonasterySearch.room", "village.HarbourSites.ground", "village.SiteSearch.ground", "village.SiteSurvey.source",
                "village.Place.source", "village.PlanStreets.force", "village.SettlementPlanner.size", "village.SettlementPlanner.beyond",
                "village.Trades.rock", "explorer.MapFrontiersBridge.testStore");
        not("this list itself",
                "pipeline.WorldCaches.MAPS", "pipeline.WorldCaches.OTHERS");
    }

    public static void main(String[] a) throws Exception {
        java.io.PrintStream out = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);   // (Minecraft sends System.out to its log)
        game();
        List<String> bad = new ArrayList<>();
        TreeSet<String> used = new TreeSet<>();
        int seen = 0, emptied = 0;
        List<String> closed = new ArrayList<>(), full = new ArrayList<>(), stores = new ArrayList<>();
        long most = 0;
        List<String> names = names();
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
                if (WorldCaches.knows(c, f.getName(), v)) {
                    emptied++;
                    if (v instanceof ByteStore<?, ?> b) {
                        stores.add(name + " " + (b.most() >> 20));
                        most += b.most();
                    }
                } else if (v == null || !fixed(v)) bad.add(name + ": " + f.getType().getSimpleName());
                else (v instanceof Object[] ? full : closed).add(name);
            }
        }
        for (String e : EXCEPTIONS.keySet()) if (!used.contains(e)) bad.add(e + ": in the list of exceptions, but there is no such field");
        late(bad);
        village(bad);
        out.println(names.size() + " classes, " + seen + " static fields that can hold something: " + emptied + " emptied at a change of world, "
                + used.size() + " that need not be, " + closed.size() + " that nothing can be added to, " + full.size() + " full tables");
        out.println("  of the emptied, those of a fixed size in MB: " + stores + ", " + (most >> 20) + " in all");
        if (Boolean.getBoolean("worldcaches.all")) {
            out.println("  nothing can be added to: " + closed);
            out.println("  full tables: " + full);
        }
        if (!bad.isEmpty()) {
            bad.forEach(b -> out.println("  " + b));
            out.println(bad.size() + " static fields may keep something of the world before: make the map with WorldCaches.kept, tell "
                    + "WorldCaches.also how to empty it, or name it with a reason in WorldCachesCheck");
            System.exit(1);
        }
    }

    /**
     * The game's lists of blocks, a folder for the mod's settings, and the few numbers of the terrain models that classes ask
     * for as they load (the shape of the real file; no model is there, and none is run).
     */
    public static void game() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Path dir = Files.createTempDirectory("worldcaches");
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        java.lang.reflect.Method m = fl.getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(loader, dir);
        Field config = fl.getDeclaredField("configDir");
        config.setAccessible(true);
        config.set(loader, Files.createDirectories(dir.resolve("config")));
        Files.writeString(Files.createDirectories(dir.resolve("terrain-diffusion-models")).resolve("world_pipeline_config.json"), """
                {"coarse_means": [0, 0, 0, 0, 0, 0], "coarse_stds": [1, 1, 1, 1, 1, 1], "cond_snr": [1, 1, 1, 1, 1], "frequency_mult": [1, 1, 1, 1, 1],
                "coarse_pooling": 1, "latent_compression": 8, "native_resolution": 30, "residual_std": 1}""");
        Field ready = ModelAssetManager.class.getDeclaredField("READY");   // (else it would fetch the models)
        ready.setAccessible(true);
        ((java.util.concurrent.atomic.AtomicBoolean) ready.get(null)).set(true);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try (Stream<Path> all = Files.walk(dir)) {
                for (Path f : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(f);
            } catch (java.io.IOException e) {
                e.printStackTrace();
            }
        }));
    }

    /** The classes that make land, water, plants and villages. */
    static List<String> names() throws Exception {
        Path at = Path.of(LocalTerrainProvider.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (Stream<Path> all = Files.walk(at.resolve(ROOT.replace('.', '/')))) {
            return all.filter(p -> p.toString().endsWith(".class")).map(p -> at.relativize(p).toString().replace('/', '.').replace('\\', '.'))
                    .map(n -> n.substring(0, n.length() - 6)).filter(WorldCachesCheck::ours).sorted().toList();
        }
    }

    static boolean ours(String name) {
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
                || java.lang.ref.Reference.class.isAssignableFrom(t) || t == java.util.concurrent.atomic.AtomicReference.class
                || com.google.common.cache.Cache.class.isAssignableFrom(t);
    }

    /** What cannot be added to (Map.of and the like), and arrays that are full from the start: tables, not caches. */
    private static boolean fixed(Object v) {
        if (v instanceof Object[] all) return !java.util.Arrays.asList(all).contains(null);
        String n = v.getClass().getName();
        return n.startsWith("java.util.ImmutableCollections") || n.startsWith("java.util.Collections$Unmodifiable")
                || n.startsWith("java.util.Collections$Empty") || n.startsWith("com.google.common.collect.Regular") || v instanceof java.util.EnumMap;
    }

    /** A worker that still holds a village of a closed world finds nothing more, and leaves nothing for the next world. */
    private static void village(List<String> bad) throws Exception {
        SettlementIndex.Settlement old = village(5, 0);
        WorldCaches.empty();
        if (!RoadNetwork.neighbours(old).isEmpty()) bad.add("a village of a closed world has neighbours");
        SettlementIndex.Settlement now = village(6, 900);
        if (RoadNetwork.link(old, new RoadNetwork.Nb(now, 0, false)).known()) bad.add("a road is led to a village of a closed world");
        if (RoadNetwork.link(now, new RoadNetwork.Nb(old, 0, false)).known()) bad.add("a road is led from a village to one of a closed world");
        if (!SettlementPlanner.plan(old).rejected || SettlementPlanner.peek(old.id()) != null) bad.add("a village of a closed world is planned");
        for (String f : new String[]{"NBS", "LINES", "LINKS", "STANDING"}) {
            Field m = RoadNetwork.class.getDeclaredField(f);
            m.setAccessible(true);
            if (!((Map<?, ?>) m.get(null)).isEmpty()) bad.add("RoadNetwork." + f + " keeps something of a closed world");
        }
    }

    /** A village of the world that is open. */
    private static SettlementIndex.Settlement village(long id, int x) throws Exception {
        java.lang.reflect.Method now = Class.forName(ROOT + "village.Home").getDeclaredMethod("now");
        now.setAccessible(true);
        Object home = now.invoke(null);
        java.lang.reflect.Method world = home.getClass().getDeclaredMethod("world");
        world.setAccessible(true);
        return new SettlementIndex.Settlement(id, x, 0, Livelihood.FARMING, SiteKind.LAND, x, 0, 12, 1f, 60, 140, 9L, x, 0, (int) world.invoke(home));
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
        // a store of so many bytes: never more than that, of all things the ones asked for last, and nothing after a change of world
        ByteStore<Integer, float[]> store = WorldCaches.kept(new ByteStore<>(100_000, a -> 4L * a.length));
        for (int i = 0; i < 100; i++) {
            store.put(i, new float[i == 60 ? 5_000 : 1_000]);
            store.get(0);
            if (store.bytes() > store.most()) bad.add("ByteStore holds more than it may, after entry " + i);
        }
        if (store.size() != 24 || !store.containsKey(0) || store.containsKey(50) || !store.containsKey(99)) bad.add("ByteStore keeps " + store.keySet());
        WorldCaches.empty();
        if (!store.isEmpty() || store.bytes() != 0) bad.add("ByteStore: something is left after a change of world");
    }
}
