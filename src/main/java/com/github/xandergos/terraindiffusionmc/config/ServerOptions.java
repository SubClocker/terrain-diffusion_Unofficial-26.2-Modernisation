package com.github.xandergos.terraindiffusionmc.config;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.Mark.*;
import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.Page.*;
import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.When.*;
import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.When.WORLD;   // (there is a page of that name too)

/**
 * Every option of {@code terrain-diffusion-mc.properties}: the world's own rules, which on a server only its operators
 * change. A new option needs one line here, its lines in the file's template (resources) and its texts in the language
 * file ({@code settings.<key>} and {@code .tooltip}); {@code ConfigOptionsCheck} tells what is missing. An option that
 * is read once and kept needs {@link ConfigOption.When#WORLD} or {@link ConfigOption.When#RESTART}, or {@code then(...)}.
 */
public final class ServerOptions {
    private static final Map<String, ConfigOption> ALL = new LinkedHashMap<>();
    // (spelled out here, so that a tool may read the options without loading the game's classes)
    private static final Runnable SUN_CHANGED = () -> com.github.xandergos.terraindiffusionmc.weather.sun.SunWorld.optionsChanged();
    private static final Runnable ROOMS_CHANGED = () -> com.github.xandergos.terraindiffusionmc.indoor.IndoorClimate.rebuild();

    private ServerOptions() {
    }

    static {
        // ---- weather & seasons ----
        add(ConfigOption.flag("weather.regional", true, WEATHER, WORLD));
        add(ConfigOption.number("weather.seasons.scale", "1.0", 0, 2, 0.05, "x", WEATHER, WORLD));
        add(ConfigOption.whole("weather.sim.radiusKm", 300, 50, 600, 10, " km", WEATHER, AT_ONCE));
        add(ConfigOption.flag("weather.snowpack", true, WEATHER, WORLD).in("snow"));
        add(ConfigOption.whole("weather.snowpack.max_layers", 8, 1, 8, 1, "", WEATHER, AT_ONCE).in("snow"));
        add(ConfigOption.choice("weather.lightning", "scheduled", WEATHER, AT_ONCE, "scheduled", "vanilla").in("lightning"));
        add(ConfigOption.number("weather.lightning.rate", "1.0", 0, 10, 0.25, "x", WEATHER, AT_ONCE).in("lightning"));

        // ---- sun & climate ----
        add(ConfigOption.choice("weather.sun", "climate", SUN, AT_ONCE, "climate", "vanilla").then(SUN_CHANGED));
        add(ConfigOption.number("weather.sun.max_latitude", "90", 0, 90, 1, "°", SUN, AT_ONCE).then(SUN_CHANGED));
        add(ConfigOption.flag("weather.planet_gcm", true, SUN, WORLD).in("planet"));

        // ---- land & rivers ----
        add(ConfigOption.flag("worldgen.river_meanders", true, LAND, WORLD).in("rivers").mark(SEAMS));
        add(ConfigOption.flag("worldgen.river_deltas", true, LAND, WORLD).in("rivers").mark(SEAMS));
        add(ConfigOption.flag("worldgen.river_deltas_rcm", true, LAND, WORLD).in("rivers").mark(SEAMS));
        add(ConfigOption.flag("worldgen.landscape_evolution", false, LAND, WORLD).in("valleys").mark(SEAMS));
        add(ConfigOption.number("worldgen.landscape_evolution.strength", "1.0", 0, 4, 0.1, "x", LAND, WORLD).in("valleys").mark(SEAMS));
        add(ConfigOption.number("worldgen.landscape_evolution.hillslopes", "1.0", 0, 1, 0.05, "x", LAND, WORLD).in("valleys").mark(SEAMS));
        add(ConfigOption.flag("worldgen.hill_relief", true, LAND, NEW_WORLD).in("hills"));
        add(ConfigOption.flag("worldgen.talus", true, LAND, NEW_WORLD).in("hills"));
        add(ConfigOption.flag("worldgen.rock_history", true, LAND, NEW_WORLD).in("hills"));
        add(ConfigOption.flag("worldgen.water_caves", true, LAND, NEW_WORLD).in("hills"));
        add(ConfigOption.flag("worldgen.ground_decorations", true, LAND, NEW_CHUNKS).in("hills"));
        add(ConfigOption.flag("worldgen.wind_grown_dunes", true, LAND, NEW_WORLD).in("desert"));
        add(ConfigOption.flag("worldgen.hoodoos", false, LAND, NEW_CHUNKS).in("desert").mark(SEAMS));
        add(ConfigOption.flag("worldgen.true_sea_depth", true, LAND, NEW_WORLD).in("coast"));
        add(ConfigOption.flag("worldgen.reefs", true, LAND, NEW_WORLD).in("coast"));
        add(ConfigOption.flag("worldgen.coastline_evolution", false, LAND, WORLD).in("coast").mark(SEAMS));
        add(ConfigOption.flag("worldgen.barrier_islands", false, LAND, WORLD).in("coast").mark(SEAMS));
        add(ConfigOption.flag("worldgen.glacial_deposits", true, LAND, WORLD).in("cold").mark(SEAMS));
        add(ConfigOption.flag("worldgen.patterned_ground", true, LAND, NEW_CHUNKS).in("cold"));
        add(ConfigOption.flag("worldgen.peat_bogs", true, LAND, NEW_CHUNKS).in("cold").mark(SEAMS));
        add(ConfigOption.flag("worldgen.glacial_landforms", true, LAND, WORLD).in("planet").mark(SEAMS));
        add(ConfigOption.flag("worldgen.planet_tectonics", true, LAND, NEW_WORLD).in("planet"));
        add(ConfigOption.flag("worldgen.tall_worlds", true, LAND, RESTART).in("planet").mark(EXPERIMENTAL));

        // (beside the player's own setting: that one counts in single player)
        add(ConfigOption.choice("terrain.smooth", "off", FOLIAGE, RESTART, "off", "solid").alias("off", "drawn").in("smooth_terrain").mark(EXPERIMENTAL));

        // ---- trees & plants ----
        add(ConfigOption.number("trees.growth_speed", "1.0", 0, 100, 0, "x", TREES, AT_ONCE).in("living"));
        add(ConfigOption.flag("trees.seeding", true, TREES, AT_ONCE).in("living"));
        add(ConfigOption.flag("trees.felling", true, TREES, AT_ONCE).in("living"));
        add(ConfigOption.flag("trees.falling_animation", true, TREES, AT_ONCE).in("living"));
        add(ConfigOption.number("trees.cut_time", "1.0", 0.05, 10, 0, "x", TREES, AT_ONCE).in("living"));
        add(ConfigOption.flag("worldgen.forest_fires", false, TREES, NEW_CHUNKS).in("forests"));

        // ---- villages & roads ----
        add(ConfigOption.flag("worldgen.villages", true, VILLAGES, NEW_CHUNKS).mark(SEAMS));
        add(ConfigOption.number("worldgen.village_rarity", "1.0", 0.05, 20, 0, "x", VILLAGES, WORLD).otherwise("1.0").mark(SEAMS));
        add(ConfigOption.flag("worldgen.village_roads", true, VILLAGES, NEW_CHUNKS).mark(SEAMS));
        add(ConfigOption.flag("worldgen.castles", false, VILLAGES, NEW_CHUNKS).mark(SEAMS));
        add(ConfigOption.flag("worldgen.pillager_castles", true, VILLAGES, NEW_CHUNKS).mark(SEAMS));
        add(ConfigOption.flag("worldgen.travellers", true, VILLAGES, AT_ONCE));

        // ---- survival ----
        add(ConfigOption.flag("body.enabled", true, SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.choice("body.effects", "on", SURVIVAL, AT_ONCE, "on", "visual", "off").in("body")
                .alias("off", "false", "none").alias("visual", "visuals", "visual_only"));
        add(ConfigOption.number("body.effects_strength", "1.0", 0, 2, 0.05, "x", SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.flag("body.damage", true, SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.flag("body.sleep_block", true, SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.number("body.time_scale", "6", 1, 72, 1, "x", SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.number("body.base_clo", "0.5", 0, 1.5, 0.05, " clo", SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.whole("body.radius", 8, 2, 16, 1, " blocks", SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.number("body.nether_air_c", "38", -100, 200, 0, " °C", SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.number("body.end_air_c", "5", -100, 200, 0, " °C", SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.number("body.other_air_c", "20", -100, 200, 0, " °C", SURVIVAL, AT_ONCE).in("body"));
        add(ConfigOption.flag("indoor.enabled", true, SURVIVAL, AT_ONCE).in("indoor"));
        add(ConfigOption.flag("indoor.entities", true, SURVIVAL, AT_ONCE).in("indoor"));
        add(ConfigOption.flag("indoor.melting", true, SURVIVAL, AT_ONCE).in("indoor"));
        add(ConfigOption.flag("indoor.blue_ice_melts", true, SURVIVAL, AT_ONCE).in("indoor").then(ROOMS_CHANGED));
        add(ConfigOption.number("indoor.melt_scale", "1.0", 0.01, 100, 0, "x", SURVIVAL, AT_ONCE).in("indoor").then(ROOMS_CHANGED));
        add(ConfigOption.whole("indoor.max_room_blocks", 2048, 256, 8192, 0, " blocks", SURVIVAL, AT_ONCE).in("indoor").then(ROOMS_CHANGED));
        add(ConfigOption.onOff("wind_hazards.movement", true, SURVIVAL, AT_ONCE).in("wind"));
        add(ConfigOption.number("wind_hazards.movement_strength", "1.0", 0, 2, 0.05, "x", SURVIVAL, AT_ONCE).in("wind"));
        add(ConfigOption.onOff("wind_hazards.mobs", true, SURVIVAL, AT_ONCE).in("wind"));
        add(ConfigOption.onOff("wind_hazards.items", false, SURVIVAL, AT_ONCE).in("wind"));
        add(ConfigOption.onOff("wind_hazards.elytra", true, SURVIVAL, AT_ONCE).in("wind"));
        add(ConfigOption.number("water.current_strength", "1.0", 0, 2, 0.05, "x", SURVIVAL, AT_ONCE).in("water"));
        add(ConfigOption.number("water.surf_push", "1.0", 0, 2, 0.05, "x", SURVIVAL, AT_ONCE).in("water"));

        // ---- map & explorer (the rest of the page is the player's own) ----
        add(ConfigOption.whole("explorer.port", 19801, 1, 65535, 0, "", MAP, WORLD).in("explorer"));

        // ---- generation speed & models ----
        add(ConfigOption.choice("inference.device", "gpu", SPEED, RESTART, "gpu", "auto", "cpu").otherwise("auto"));
        add(ConfigOption.flag("inference.offload_models", false, SPEED, RESTART));
        add(ConfigOption.whole("spawn_search.initial_size", 16, 2, 4096, 0, "", SPEED, NEW_WORLD).in("spawn"));
        add(ConfigOption.whole("spawn_search.max_size", 128, 2, 4096, 0, "", SPEED, NEW_WORLD).in("spawn"));

        // ---- advanced ----
        add(ConfigOption.flag("validate_model", true, ADVANCED, RESTART).in("careful").mark(DANGEROUS));
        add(ConfigOption.choice("tile_size", "256", ADVANCED, RESTART,
                "16", "32", "64", "128", "256", "512", "1024", "2048", "4096", "8192", "16384").in("careful").mark(DANGEROUS));
        add(ConfigOption.choice("worldgen.experimental_model_detail", "off", ADVANCED, WORLD, "off", "on", "gullies")
                .alias("on", "true", "yes", "1").alias("gullies", "2").in("experimental").mark(EXPERIMENTAL, SEAMS));
        add(ConfigOption.flag("worldgen.experimental_rivers_v5", false, ADVANCED, RESTART)
                .alias("true", "on", "yes", "1").in("experimental").mark(EXPERIMENTAL));
        add(ConfigOption.onOff("weather.stage.4", false, ADVANCED, WORLD).in("experimental").mark(EXPERIMENTAL));
        add(ConfigOption.onOff("weather.stage.5", false, ADVANCED, WORLD).in("experimental").mark(EXPERIMENTAL));
        add(ConfigOption.onOff("weather.stage.6", false, ADVANCED, WORLD).in("experimental").mark(EXPERIMENTAL));
        add(ConfigOption.choice("weather.micro", "off", ADVANCED, AT_ONCE, "off", "diagnostic").in("experimental").mark(EXPERIMENTAL));
        add(ConfigOption.choice("weather.physics", "legacy", ADVANCED, WORLD, "legacy", "physical").in("experimental").mark(EXPERIMENTAL));
        add(ConfigOption.onOff("weather.stage.1", true, ADVANCED, AT_ONCE).in("weather_parts"));
        add(ConfigOption.onOff("weather.stage.3", true, ADVANCED, WORLD).in("weather_parts"));
        add(ConfigOption.flag("weather.debug.perf", false, ADVANCED, AT_ONCE).in("debug"));
        add(ConfigOption.choice("weather.calibration", "offline", ADVANCED, AT_ONCE, "offline", "off").in("unused").mark(UNUSED));
        add(ConfigOption.choice("weather.fine", "off", ADVANCED, AT_ONCE, "off").in("unused").mark(UNUSED));
    }

    private static void add(ConfigOption o) {
        if (ALL.put(o.key, o) != null) throw new IllegalStateException("The option " + o.key + " is there twice");
        // what readBoolean makes of a word that is neither true nor false
        if (o.kind == ConfigOption.Kind.FLAG) o.otherwise("false");
    }

    public static Collection<ConfigOption> all() {
        return ALL.values();
    }

    /** The option of this name, or null. */
    public static ConfigOption get(String key) {
        return ALL.get(key);
    }

    /** Whether a change of it makes the ground another one: what is kept of the land is dropped when the world opens. */
    static boolean shapesLand(ConfigOption o) {
        return o.when == WORLD && o.is(SEAMS);
    }
}
