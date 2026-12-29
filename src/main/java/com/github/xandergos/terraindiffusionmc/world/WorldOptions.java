package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.body.BodyService;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption;
import com.github.xandergos.terraindiffusionmc.village.SettlementBook;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.WindHazards;
import com.github.xandergos.terraindiffusionmc.weather.sun.SunWorld;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRule;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.IntStream;

import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.Page.WORLD;
import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.When.*;

/**
 * What belongs to one world and is saved with it: the choices of the world creation screen ({@code
 * client.WorldScaleSettingsScreen}), which mostly cannot change any more, and what a command or a game rule changes
 * later. The settings screen shows them on their own page while a world is open. One line here makes a new one; its texts
 * are {@code settings.world.<key>} and {@code .tooltip}, the names of its values those of the creation screen.
 */
public final class WorldOptions {
    /** How one option is read from a world and, if it can still change, written. Both on the server's thread. */
    public record Entry(ConfigOption option, Function<MinecraftServer, String> get, BiConsumer<MinecraftServer, String> set) {
        /** Whether it was decided for good when the world was created. */
        public boolean fixed() {
            return set == null;
        }
    }

    private static final String NAMES = "terrain-diffusion-mc.world_settings.";
    private static final Map<String, Entry> ALL = new LinkedHashMap<>();

    private WorldOptions() {
    }

    static {
        // ---- may change ----
        String[] months = IntStream.range(0, 12).mapToObj(m -> Season.monthName(m).toLowerCase(Locale.ROOT)).toArray(String[]::new);
        add(ConfigOption.choice("world.month", months[0], WORLD, AT_ONCE, months).mark(ConfigOption.Mark.NO_DEFAULT).in("world_open"),
                s -> months[Season.month(s.overworld().getOverworldClockTime())],
                (s, v) -> WorldCalendar.setDate(s, java.util.List.of(months).indexOf(v), 1));
        add(ConfigOption.choice("world.farming", "gentle", WORLD, AT_ONCE, "off", "gentle", "realistic").names(NAMES + "farming").in("world_open"),
                s -> state(s).getFarming().id,
                (s, v) -> {
                    state(s).setFarming(WorldFarming.byId(v));
                    WorldFarming.set(WorldFarming.byId(v));
                });
        add(ConfigOption.choice("world.sun", "default", WORLD, AT_ONCE, "default", "climate", "vanilla").in("world_open"),
                SunWorld::mode, SunWorld::setMode);
        add(ConfigOption.flag("world.body_temperature", true, WORLD, AT_ONCE).in("world_open"),
                s -> rule(s, BodyService.RULE), (s, v) -> setRule(s, BodyService.RULE, v));
        add(ConfigOption.flag("world.wind_hazards", true, WORLD, AT_ONCE).in("world_open"),
                s -> rule(s, WindHazards.RULE), (s, v) -> setRule(s, WindHazards.RULE, v));
        String[] wood = {"before", "none", "few", "stands"};   // by version
        add(ConfigOption.choice("world.dead_wood", "few", WORLD, NEW_CHUNKS, "none", "few", "stands").alias("before", "before").names(NAMES + "dead_wood").in("world_open"),
                s -> wood[Math.clamp(state(s).getFeatureVersion(WorldDeadwood.KEY, WorldDeadwood.BEFORE), 0, 3)],
                (s, v) -> {
                    int version = java.util.List.of(wood).indexOf(v);
                    state(s).setFeatureVersion(WorldDeadwood.KEY, version);
                    WorldDeadwood.set(version);
                });
        add(ConfigOption.choice("world.structures", "realistic", WORLD, ConfigOption.When.WORLD, "realistic", "all").names(NAMES + "structures").in("world_open"),
                s -> state(s).getFeatureVersion(WorldStructures.KEY, WorldStructures.DEFAULT) == WorldStructures.ALL ? "all" : "realistic",
                (s, v) -> state(s).setFeatureVersion(WorldStructures.KEY, v.equals("all") ? WorldStructures.ALL : WorldStructures.REALISTIC));
        add(ConfigOption.choice("world.explorer_villages", "all", WORLD, AT_ONCE, "all", "discovered").in("world_open"),
                s -> SettlementBook.get() == null || SettlementBook.get().showAll() ? "all" : "discovered",
                (s, v) -> {
                    if (SettlementBook.get() != null) SettlementBook.get().setShowAll(v.equals("all"));
                });

        // ---- decided when the world was created ----
        add(ConfigOption.whole("world.scale", WorldScaleManager.DEFAULT_SCALE, 1, WorldScaleManager.METRE, 1, "", WORLD, NEW_WORLD).in("world_fixed"),
                s -> Integer.toString(state(s).getScale()), null);
        add(ConfigOption.choice("world.continents", "default", WORLD, NEW_WORLD,
                        "archipelago", "default", "continental", "supercontinent", "earth").names(NAMES + "continents").in("world_fixed"),
                s -> state(s).getContinentSize().id, null);
        add(ConfigOption.flag("world.planet", false, WORLD, NEW_WORLD).in("world_fixed"),
                s -> Boolean.toString(state(s).getPlanetVersion() != WorldPlanet.ENDLESS), null);
        add(ConfigOption.flag("world.rivers", true, WORLD, NEW_WORLD).in("world_fixed"),
                s -> Boolean.toString(state(s).hasRivers()), null);
        add(ConfigOption.flag("world.hill_relief", true, WORLD, NEW_WORLD).in("world_fixed"),
                s -> Boolean.toString(state(s).getFeatureVersion(WorldSlopes.HILLS_KEY, 1) > 0), null);
        add(ConfigOption.flag("world.talus", true, WORLD, NEW_WORLD).in("world_fixed"),
                s -> Boolean.toString(state(s).getFeatureVersion(WorldSlopes.TALUS_KEY, 1) > 0), null);
        add(ConfigOption.flag("world.water_caves", true, WORLD, NEW_WORLD).in("world_fixed"),
                s -> Boolean.toString(state(s).getFeatureVersion(WorldCaves.KEY, WorldCaves.GAME) > 0), null);
        add(ConfigOption.choice("world.shapes", "measured", WORLD, NEW_WORLD, "measured", "before").in("world_fixed"),
                s -> state(s).getFeatureVersion(WorldShapes.KEY, WorldShapes.BEFORE) >= WorldShapes.MEASURED ? "measured" : "before", null);
        add(ConfigOption.choice("world.rock", "history", WORLD, NEW_WORLD, "history", "provinces").in("world_fixed"),
                s -> state(s).getFeatureVersion(WorldRock.KEY, WorldRock.PROVINCES) >= WorldRock.HISTORY ? "history" : "provinces", null);
        add(ConfigOption.flag("world.wind_grown_dunes", true, WORLD, NEW_WORLD).in("world_fixed"),
                s -> Boolean.toString(state(s).getFeatureVersion(WorldDunes.KEY, 0) > 0), null);
        add(ConfigOption.choice("world.biome_borders", "natural", WORLD, NEW_WORLD, "natural", "classic").names(NAMES + "biome_borders").in("world_fixed"),
                s -> state(s).getBiomeVersion() == WorldBiomes.CLASSIC ? "classic" : "natural", null);
        String[] springs = {"none", "earth", "more"};   // by version
        add(ConfigOption.choice("world.hot_springs", "earth", WORLD, NEW_WORLD, "earth", "more", "none").names(NAMES + "hot_springs").in("world_fixed"),
                s -> springs[Math.clamp(state(s).getFeatureVersion(WorldSprings.KEY, WorldSprings.NONE), 0, 2)], null);
        String[] plants = {"classic", "species", "living"};   // by version
        add(ConfigOption.choice("world.flora", "living", WORLD, NEW_WORLD, "living", "species", "classic").names(NAMES + "flora").in("world_fixed"),
                s -> plants[Math.clamp(state(s).getFloraVersion(), 0, 2)], null);
        add(ConfigOption.text("world.switched_off", "", WORLD, NEW_WORLD).in("world_fixed"),
                s -> String.join(", ", state(s).getDisabledBiomes()).replace('_', ' '), null);
    }

    private static void add(ConfigOption o, Function<MinecraftServer, String> get, BiConsumer<MinecraftServer, String> set) {
        if (ALL.put(o.key, new Entry(o, get, set)) != null) throw new IllegalStateException("The option " + o.key + " is there twice");
    }

    public static Collection<Entry> all() {
        return ALL.values();
    }

    /** The option of this name, or null. */
    public static Entry get(String key) {
        return ALL.get(key);
    }

    /** Whether the open world is one of ours: only those have the settings. */
    public static boolean here(MinecraftServer server) {
        return server.overworld() != null && SeaLevelShift.isOurs(server.overworld().getChunkSource().getGenerator());
    }

    private static WorldScaleSettingsState state(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(WorldScaleSettingsState.TYPE);
    }

    private static String rule(MinecraftServer server, GameRule<Boolean> rule) {
        return Boolean.toString(server.overworld().getGameRules().get(rule));
    }

    private static void setRule(MinecraftServer server, GameRule<Boolean> rule, String value) {
        server.overworld().getGameRules().set(rule, Boolean.parseBoolean(value), server);
    }
}
