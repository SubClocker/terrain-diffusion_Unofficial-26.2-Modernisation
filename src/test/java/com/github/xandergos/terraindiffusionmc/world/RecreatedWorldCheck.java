package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.village.SettlementBook;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.sun.SunWorld;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * "Re-create" in the list of worlds: does every choice of an old world come over into the new one? A world with nothing but unusual choices is written to files, read and
 * chosen again, and what a new world would then be made with is compared, option by option. Every option of a world ({@link WorldOptions}) has to be on the list here:
 * whoever adds one is told so, until {@link RecreatedWorld} takes it over too. And the choices for a world that was then not created must be gone.
 * What only says how an old world's ground was made, as the version of its glacial valleys, stays with that world and does not come over.
 */
public final class RecreatedWorldCheck {
    /** Options that need nothing: the game rules are taken over by the game itself. */
    private static final Set<String> BY_THE_GAME = Set.of("world.body_temperature", "world.wind_hazards");
    /** What only says how an old world was made: nobody can choose it for a new one. */
    private static final Set<String> NO_CHOICE = Set.of("world.shapes");

    /** What the old world has, and what a world made now would get. */
    private record Row(Object old, Supplier<Object> now) {
    }

    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        WorldRock.set(WorldRock.forNewWorld());   // (before any world was opened it has the rock of old worlds)
        Set<com.github.xandergos.terraindiffusionmc.worldgen.TDBiome> off = Set.of(AzonalBiomeToggles.TOGGLEABLE.iterator().next());
        Map<String, Row> rows = new LinkedHashMap<>();
        WorldCaves.set(WorldCaves.forNewWorld());   // (without a world it says "the game's own", which is no choice)
        rows.put("world.month", new Row(5, WorldCalendar::pendingStartMonthOrDefault));
        rows.put("world.farming", new Row(WorldFarming.REALISTIC, WorldFarming::pendingOrDefault));
        rows.put("world.sun", new Row("vanilla", () -> RecreatedWorld.starting == null ? "default" : RecreatedWorld.starting.sun()));
        rows.put("world.dead_wood", new Row(WorldDeadwood.STANDS, WorldDeadwood::pendingOrDefault));
        rows.put("world.structures", new Row(WorldStructures.ALL, WorldStructures::pendingOrDefault));
        rows.put("world.explorer_villages", new Row(false, () -> RecreatedWorld.starting == null || RecreatedWorld.starting.allVillages()));
        rows.put("world.hot_springs", new Row(WorldSprings.MORE, WorldSprings::pendingOrDefault));
        rows.put("world.scale", new Row(5, WorldScaleSelectionState::getPendingScaleOrDefault));
        rows.put("world.continents", new Row(ContinentSize.EARTH, ContinentSize::pendingOrDefault));
        rows.put("world.planet", new Row(WorldPlanet.CURRENT, () -> WorldPlanet.peekPending() == null ? WorldPlanet.ENDLESS : WorldPlanet.peekPending()));
        rows.put("world.rivers", new Row(false, WorldRivers::pendingOrDefault));
        rows.put("world.hill_relief", new Row(!WorldSlopes.hills(), WorldSlopes::hills));
        rows.put("world.talus", new Row(!WorldSlopes.talus(), WorldSlopes::talus));
        rows.put("world.wind_grown_dunes", new Row(!WorldDunes.grown(), WorldDunes::grown));
        rows.put("world.rock", new Row(WorldRock.PROVINCES, WorldRock::version));
        rows.put("world.water_caves", new Row(!WorldCaves.on(), WorldCaves::on));
        rows.put("world.biome_borders", new Row(WorldBiomes.CLASSIC, WorldBiomes::pendingOrDefault));
        rows.put("world.flora", new Row(1, WorldFlora::pendingOrDefault));
        rows.put("world.switched_off", new Row(off, AzonalBiomeToggles::getPendingOrEmpty));

        for (WorldOptions.Entry e : WorldOptions.all()) {
            String key = e.option().key;
            if (!BY_THE_GAME.contains(key) && !NO_CHOICE.contains(key) && !rows.containsKey(key)) check(false, key + " is an option of a world: RecreatedWorld has to take it over, and this check has to look at it");
        }
        rows.keySet().forEach(key -> check(WorldOptions.get(key) != null, key + " is an option of a world"));
        rows.forEach((key, row) -> check(!row.old.equals(row.now.get()), key + ": " + row.old + " is not what a new world gets by itself (" + row.now.get() + ")"));

        WorldScaleSettingsState s = WorldScaleSettingsState.createDefault();
        s.setScale(5);
        s.setContinentSize(ContinentSize.EARTH);
        s.setPlanetVersion(WorldPlanet.CURRENT);
        s.setRivers(false);
        s.setFarming(WorldFarming.REALISTIC);
        s.setBiomeVersion(WorldBiomes.CLASSIC);
        s.setFloraVersion(1);
        s.setCalendarOffsetDays(Season.monthStartDoy(5));
        s.setDisabledBiomes(AzonalBiomeToggles.toKeys(off));
        s.setFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.STANDS);
        s.setFeatureVersion(WorldStructures.KEY, WorldStructures.ALL);
        s.setFeatureVersion(WorldSlopes.HILLS_KEY, WorldSlopes.hills() ? 0 : 1);
        s.setFeatureVersion(WorldSlopes.TALUS_KEY, WorldSlopes.talus() ? 0 : 1);
        s.setFeatureVersion(WorldDunes.KEY, WorldDunes.grown() ? 0 : 1);
        s.setFeatureVersion(WorldGlacial.KEY, WorldGlacial.TROUGHS);
        s.setFeatureVersion(WorldRock.KEY, WorldRock.PROVINCES);
        s.setFeatureVersion(WorldSprings.KEY, WorldSprings.MORE);
        s.setFeatureVersion(WorldCaves.KEY, WorldCaves.on() ? WorldCaves.GAME : WorldCaves.WATER);
        CompoundTag sun = new CompoundTag(), villages = new CompoundTag();
        sun.putString("mode", "vanilla");
        villages.putBoolean("maps_show_all", false);
        Path world = Files.createTempDirectory("recreated");
        try {
            file(world, WorldScaleSettingsState.TYPE, (CompoundTag) WorldScaleSettingsState.TYPE.codec().encodeStart(NbtOps.INSTANCE, s).getOrThrow());
            file(world, SunWorld.Settings.TYPE, sun);
            file(world, SettlementBook.TYPE, villages);
            RecreatedWorld.read(world);
        } finally {
            try (Stream<Path> all = Files.walk(world)) {
                for (Path f : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }

        // the creation screen opens, and the world is made: its land is set up, then its settings are stored
        RecreatedWorld.forget();
        RecreatedWorld.choose();
        FeatureVersions.applyNew();
        WorldScaleSettingsState made = WorldScaleSettingsState.createDefault();
        FeatureVersions.storeNew(made);
        rows.forEach((key, row) -> check(row.old.equals(row.now.get()), key + ": " + row.old + " in the old world, " + row.now.get() + " in the new one"));
        for (String key : List.of(WorldDeadwood.KEY, WorldStructures.KEY, WorldSlopes.HILLS_KEY, WorldSlopes.TALUS_KEY, WorldDunes.KEY, WorldRock.KEY, WorldCaves.KEY, WorldSprings.KEY)) {
            check(made.getFeatureVersion(key, -1) == s.getFeatureVersion(key, -2), key + " is stored with the new world as it was with the old one: " + made.getFeatureVersion(key, -1));
        }

        // its valleys are those of a new world, while the old world, opened again, keeps its own
        check(WorldGlacial.version() == WorldGlacial.COASTS && made.getFeatureVersion(WorldGlacial.KEY, -1) == WorldGlacial.COASTS,
                "a world made with troughs inland is created again without them: version " + WorldGlacial.version() + ", stored " + made.getFeatureVersion(WorldGlacial.KEY, -1));
        FeatureVersions.applySaved(s);
        check(WorldGlacial.version() == WorldGlacial.TROUGHS, "the old world itself keeps its troughs inland: version " + WorldGlacial.version());
        FeatureVersions.applySaved(made);
        check(WorldGlacial.version() == WorldGlacial.COASTS, "the new one, opened again, has none: version " + WorldGlacial.version());

        // a world from before the caves were a choice says nothing of them: the new one gets what any new world does
        WorldScaleSettingsState older = WorldScaleSettingsState.createDefault();
        RecreatedWorld.waiting = new RecreatedWorld.Choices(older, "default", true);
        FeatureVersions.applyNew();
        check(WorldCaves.on() == (WorldCaves.forNewWorld() == WorldCaves.WATER), "world.water_caves: a world without the choice is made again with the caves of a new one (" + WorldCaves.on() + ")");
        RecreatedWorld.waiting = null;

        types();

        // a world of 1 block = 1 metre: its scale is none of the numbers
        s.setScale(WorldScaleManager.METRE);
        check(s.getScale() == WorldScaleManager.METRE, "a 1:1 world keeps its scale in its settings: " + s.getScale());
        RecreatedWorld.read = new RecreatedWorld.Choices(s, "default", true);
        RecreatedWorld.choose();
        check(WorldScaleSelectionState.getPendingScaleOrDefault() == WorldScaleManager.METRE, "a 1:1 world is created again as one: " + WorldScaleSelectionState.getPendingScaleOrDefault());

        // cancelled: the next world has none of it
        RecreatedWorld.starting = null;
        RecreatedWorld.waiting = new RecreatedWorld.Choices(s, "vanilla", false);
        RecreatedWorld.forget();
        FeatureVersions.applyNew();
        FeatureVersions.storeNew(made);
        rows.forEach((key, row) -> check(!row.old.equals(row.now.get()), key + ": the choice for a world that was not created is gone (" + row.now.get() + ")"));

        // waterfalls are no choice: every new world has them, an old one what it was made with
        check(WorldFalls.version() == WorldFalls.CURRENT && made.getFeatureVersion(WorldFalls.KEY) == WorldFalls.CURRENT, "a new world has waterfalls, and says so");
        FeatureVersions.applySaved(s);
        check(WorldFalls.version() == WorldFalls.NONE, "a world from before the waterfalls has none");
        FeatureVersions.applySaved(made);
        check(WorldFalls.version() == WorldFalls.CURRENT, "one made with them keeps them");
        FeatureVersions.storeClassic(made);
        check(made.getFeatureVersion(WorldFalls.KEY) == WorldFalls.NONE, "a played world without settings gets none");
        System.out.println(failed == 0 ? "ALL CHOICES COME OVER" : failed + " WRONG");
        System.exit(failed == 0 ? 0 : 1);
    }

    /** The world type is known again by the old world's dimension; the game's own worlds, and a flat one, stay what the game takes them for. */
    private static void types() {
        var lookup = net.minecraft.data.registries.VanillaRegistries.createLookup();
        var types = lookup.lookupOrThrow(Registries.DIMENSION_TYPE);
        WorldDimensions normal = WorldPresets.createNormalWorldDimensions(lookup);
        check(type(normal).equals("minecraft:normal"), "an ordinary Minecraft world stays one: " + type(normal));
        for (String key : List.of("terrain_diffusion", "terrain_diffusion_scale_1", "terrain_diffusion_scale_5", "terrain_diffusion_scale_8", "metre")) {
            Holder<DimensionType> ours = Holder.Reference.createStandAlone(types, ResourceKey.create(Registries.DIMENSION_TYPE, Identifier.fromNamespaceAndPath("terrain-diffusion-mc", key)));
            String found = type(new WorldDimensions(Map.of(LevelStem.OVERWORLD, new LevelStem(ours, normal.get(LevelStem.OVERWORLD).orElseThrow().generator()))));
            check(found.equals("terrain-diffusion-mc:terrain_diffusion"), "a world of the dimension " + key + " is a world of Terrain Diffusion: " + found);
            found = type(new WorldDimensions(Map.of(LevelStem.OVERWORLD, new LevelStem(ours, new FlatLevelSource(FlatLevelGeneratorSettings.getDefault(
                    lookup.lookupOrThrow(Registries.BIOME), lookup.lookupOrThrow(Registries.STRUCTURE_SET), lookup.lookupOrThrow(Registries.PLACED_FEATURE)))))));
            check(found.equals("minecraft:flat"), "a flat one of the dimension " + key + " stays flat: " + found);
        }
    }

    private static String type(WorldDimensions old) {
        return RecreatedWorld.worldType(old, WorldPresets.fromSettings(old)).map(k -> k.identifier().toString()).orElse("none");
    }

    private static void file(Path world, SavedDataType<?> type, CompoundTag data) throws Exception {
        Path f = type.id().withSuffix(".dat").resolveAgainst(DimensionType.getStorageFolder(Level.OVERWORLD, world).resolve("data"));
        Files.createDirectories(f.getParent());
        CompoundTag root = new CompoundTag();
        root.put("data", data);
        NbtIo.writeCompressed(root, f);
    }
}
