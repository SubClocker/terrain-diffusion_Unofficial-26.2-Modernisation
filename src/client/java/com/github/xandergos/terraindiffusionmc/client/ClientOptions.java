package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.config.ConfigOption;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import com.github.xandergos.terraindiffusionmc.weather.sun.ShaderSunMode;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.Mark.AUTOMATIC;
import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.Page.*;
import static com.github.xandergos.terraindiffusionmc.config.ConfigOption.When.AT_ONCE;

/**
 * Every option of the player's own game ({@code terrain-diffusion-mc-client.properties}), with where {@link ClientSettings}
 * keeps it. All of them count at once. A new option needs its field with getter and setter there, one line here and its
 * texts in the language file ({@code settings.<key>} and {@code .tooltip}); {@code ConfigOptionsCheck} tells what is missing.
 */
public final class ClientOptions {
    public record Entry(ConfigOption option, Supplier<String> get, Consumer<String> set) {
    }

    private static final Map<String, Entry> ALL = new LinkedHashMap<>();

    private ClientOptions() {
    }

    static {
        flag("weather_display", true, DISPLAY, ClientSettings::weatherDisplay, ClientSettings::setWeatherDisplay);
        choice("hud_position", ClientSettings.HudPosition.LEFT_OF_HOTBAR, DISPLAY, ClientSettings::hudPosition, ClientSettings::setHudPosition);
        percent("hud_scale", 100, 50, 200, 25, DISPLAY, ClientSettings::hudScale, ClientSettings::setHudScale);
        percent("hud_background", 35, 0, 100, 5, DISPLAY, ClientSettings::hudBackground, ClientSettings::setHudBackground);
        choice("wind_arrow", ClientSettings.ArrowMode.VIEW, DISPLAY, ClientSettings::arrowMode, ClientSettings::setArrowMode);
        choice("temperature_unit", ClientSettings.TemperatureUnit.CELSIUS, DISPLAY, ClientSettings::temperatureUnit, ClientSettings::setTemperatureUnit);
        choice("wind_unit", ClientSettings.WindUnit.KMH, DISPLAY, ClientSettings::windUnit, ClientSettings::setWindUnit);
        flag("hud_thermometer", true, DISPLAY, ClientSettings::hudThermometer, ClientSettings::setHudThermometer);
        flag("hud_humidity", true, DISPLAY, ClientSettings::hudHumidity, ClientSettings::setHudHumidity);
        flag("hud_gusts", true, DISPLAY, ClientSettings::hudGusts, ClientSettings::setHudGusts);
        flag("hud_feels_like", true, DISPLAY, ClientSettings::hudFeelsLike, ClientSettings::setHudFeelsLike);
        choice("body_meter", ClientSettings.BodyMeter.BAR, DISPLAY, ClientSettings::bodyMeter, ClientSettings::setBodyMeter).in("body_display");
        flag("body_label", true, DISPLAY, ClientSettings::bodyLabel, ClientSettings::setBodyLabel).in("body_display");
        choice("body_effects", ClientSettings.BodyEffects.FULL, DISPLAY, ClientSettings::bodyEffects, ClientSettings::setBodyEffects).in("body_display");
        choice("wind_vision", ClientSettings.WindVision.FULL, DISPLAY, ClientSettings::windVision, ClientSettings::setWindVision).in("body_display");
        percent("wind_vision_strength", 100, 0, 150, 10, DISPLAY, ClientSettings::windVisionStrength, ClientSettings::setWindVisionStrength).in("body_display");

        flag("calendar", true, CALENDAR, ClientSettings::calendar, ClientSettings::setCalendar);
        choice("calendar_position", ClientSettings.CalendarPosition.TOP_LEFT, CALENDAR, ClientSettings::calendarPosition, ClientSettings::setCalendarPosition);

        flag("wind_sounds", true, SOUNDS, ClientSettings::windSounds, ClientSettings::setWindSounds);
        percent("nature_volume", 100, 0, 200, 5, SOUNDS, ClientSettings::natureVolume, ClientSettings::setNatureVolume);
        percent("wind_volume", 100, 0, 200, 5, SOUNDS, ClientSettings::windVolume, ClientSettings::setWindVolume);
        flag("gust_swells", true, SOUNDS, ClientSettings::gustSwells, ClientSettings::setGustSwells);
        percent("foliage_volume", 100, 0, 200, 5, SOUNDS, ClientSettings::foliageVolume, ClientSettings::setFoliageVolume);
        percent("sand_volume", 100, 0, 200, 5, SOUNDS, ClientSettings::sandVolume, ClientSettings::setSandVolume);
        percent("thunder_volume", 100, 0, 200, 5, SOUNDS, ClientSettings::thunderVolume, ClientSettings::setThunderVolume);
        flag("ambient_sounds", true, SOUNDS, ClientSettings::ambientSounds, ClientSettings::setAmbientSounds).in("ambient");
        percent("ambient_trees", 100, 0, 200, 5, SOUNDS, ClientSettings::ambientTrees, ClientSettings::setAmbientTrees).in("ambient");
        percent("ambient_grass", 100, 0, 200, 5, SOUNDS, ClientSettings::ambientGrass, ClientSettings::setAmbientGrass).in("ambient");
        percent("ambient_sand", 100, 0, 200, 5, SOUNDS, ClientSettings::ambientSand, ClientSettings::setAmbientSand).in("ambient");
        percent("ambient_water", 100, 0, 200, 5, SOUNDS, ClientSettings::ambientWater, ClientSettings::setAmbientWater).in("ambient");
        percent("ambient_surf", 100, 0, 200, 5, SOUNDS, ClientSettings::ambientSurf, ClientSettings::setAmbientSurf).in("ambient");
        percent("ambient_area_wind", 100, 0, 200, 5, SOUNDS, ClientSettings::ambientAreaWind, ClientSettings::setAmbientAreaWind).in("ambient");
        flag("ambient_whistle", true, SOUNDS, ClientSettings::ambientWhistle, ClientSettings::setAmbientWhistle).in("ambient");
        whole("ambient_max_sources", 10, 4, 16, 1, "", SOUNDS, ClientSettings::ambientMaxSources, ClientSettings::setAmbientMaxSources).in("ambient");
        choice("ambient_overlap", ClientSettings.AmbientOverlap.AUTO, SOUNDS, ClientSettings::ambientOverlap, ClientSettings::setAmbientOverlap).in("ambient");
        flag("sound_physics", true, SOUNDS, ClientSettings::soundPhysics, ClientSettings::setSoundPhysics).in("ambient");

        flag("shader_weather", true, CLOUDS, ClientSettings::shaderWeather, ClientSettings::setShaderWeather);
        choice("cloud_quality", ClientSettings.CloudQuality.HIGH, CLOUDS, ClientSettings::cloudQuality, ClientSettings::setCloudQuality).in("clouds");
        whole("cloud_distance_km", 0, 0, 300, 10, " km", CLOUDS, ClientSettings::cloudDistanceKm, ClientSettings::setCloudDistanceKm).in("clouds");
        flag("cloud_shadows", true, CLOUDS, ClientSettings::cloudShadows, ClientSettings::setCloudShadows).in("clouds");
        flag("cloud_replace_pack", true, CLOUDS, ClientSettings::cloudReplacePack, ClientSettings::setCloudReplacePack).in("clouds");
        percent("temperature_colour", 60, 0, 100, 5, CLOUDS, ClientSettings::temperatureColour, ClientSettings::setTemperatureColour).in("colour");
        flag("heat_shimmer", true, CLOUDS, ClientSettings::heatShimmer, ClientSettings::setHeatShimmer).in("colour");
        choice("ocean_waves", ClientSettings.OceanWaves.MEDIUM, CLOUDS, ClientSettings::oceanWaves, ClientSettings::setOceanWaves).in("waves");
        flag("wave_foam", true, CLOUDS, ClientSettings::waveFoam, ClientSettings::setWaveFoam).in("waves");
        choice("surf", ClientSettings.Surf.MEDIUM, CLOUDS, ClientSettings::surf, ClientSettings::setSurf).in("waves");
        flag("waves_player_scale", true, CLOUDS, ClientSettings::wavesPlayerScale, ClientSettings::setWavesPlayerScale).in("waves");
        choice("river_wakes", ClientSettings.RiverWakes.NEAR, CLOUDS, ClientSettings::riverWakes, ClientSettings::setRiverWakes).alias("off", "false").in("waves");
        if (ClientSettings.WORLD_CURVE_OFFERED) {
            choice("world_curve", ClientSettings.WorldCurve.OFF, CLOUDS, ClientSettings::worldCurve, ClientSettings::setWorldCurve).in("horizon");
        }
        flag("far_land", true, CLOUDS, ClientSettings::farLand, ClientSettings::setFarLand).in("horizon").mark(ConfigOption.Mark.EXPERIMENTAL);
        choice("far_look", ClientSettings.FarLook.LIKE_SMOOTH_TERRAIN, CLOUDS, ClientSettings::farLook, ClientSettings::setFarLook).in("horizon").mark(ConfigOption.Mark.EXPERIMENTAL);
        flag("wind_slant", true, CLOUDS, ClientSettings::windSlant, ClientSettings::setWindSlant).in("weather_visuals");
        flag("leaf_drift", true, CLOUDS, ClientSettings::leafDrift, ClientSettings::setLeafDrift).in("weather_visuals");
        percent("leaf_release", 100, 0, 300, 25, CLOUDS, ClientSettings::leafRelease, ClientSettings::setLeafRelease).in("weather_visuals");
        percent("lightning_flash", 100, 0, 100, 5, CLOUDS, ClientSettings::lightningFlash, ClientSettings::setLightningFlash).in("lightning");
        flag("gentle_flashes", false, CLOUDS, ClientSettings::gentleFlashes, ClientSettings::setGentleFlashes).in("lightning");
        choice("shader_sun", ShaderSunMode.AUTO, CLOUDS, ClientSettings::shaderSun, ClientSettings::setShaderSun).in("packs");
        flag("auto_patch_photon", true, CLOUDS, ClientSettings::autoPatchPhoton, ClientSettings::setAutoPatchPhoton).in("packs");

        choice("colour_blend", ClientSettings.ColourBlend.WIDE, COLOURS, ClientSettings::colourBlend, ClientSettings::setColourBlend);
        choice("water_blend", ClientSettings.WaterBlend.SHORT, COLOURS, ClientSettings::waterBlend, ClientSettings::setWaterBlend);
        flag("blend_linear", true, COLOURS, ClientSettings::blendLinear, ClientSettings::setBlendLinear);

        flag("short_grass", true, FOLIAGE, ClientSettings::shortGrass, ClientSettings::setShortGrass).in("short_grass");
        percent("short_grass_density", 100, 25, 250, 25, FOLIAGE, ClientSettings::shortGrassDensity, ClientSettings::setShortGrassDensity).in("short_grass");
        percent("short_grass_height", 100, 40, 200, 10, FOLIAGE, ClientSettings::shortGrassHeight, ClientSettings::setShortGrassHeight).in("short_grass");
        flag("shaggy_leaves", true, FOLIAGE, ClientSettings::shaggyLeaves, ClientSettings::setShaggyLeaves).in("shaggy_leaves");
        percent("shaggy_leaves_density", 100, 25, 200, 25, FOLIAGE, ClientSettings::shaggyLeavesDensity, ClientSettings::setShaggyLeavesDensity).in("shaggy_leaves");
        flag("roof_snow", true, FOLIAGE, ClientSettings::roofSnow, ClientSettings::setRoofSnow).in("roof_snow");
        whole("foliage_detail_distance", 8, 2, 32, 1, " chunks", FOLIAGE, ClientSettings::foliageDetailDistance, ClientSettings::setFoliageDetailDistance).in("foliage_distance");

        choice("smooth_terrain", SmoothTerrain.Mode.OFF, FOLIAGE, ClientSettings::smoothTerrain, ClientSettings::setSmoothTerrain).in("smooth_terrain").mark(ConfigOption.Mark.EXPERIMENTAL);
        flag("smooth_leaves", true, FOLIAGE, ClientSettings::smoothLeaves, ClientSettings::setSmoothLeaves).in("smooth_terrain");
        flag("smooth_borders", true, FOLIAGE, ClientSettings::smoothBorders, ClientSettings::setSmoothBorders).in("smooth_terrain");

        choice("map_fill", ClientSettings.MapFill.NONE, MAP, ClientSettings::mapFill, ClientSettings::setMapFill).in("map");
        percent("map_opacity", 55, 10, 100, 5, MAP, ClientSettings::mapOpacity, ClientSettings::setMapOpacity).in("map");
        flag("map_wind", false, MAP, ClientSettings::mapWind, ClientSettings::setMapWind).in("map");
        flag("map_fine_detail", true, MAP, ClientSettings::mapFineDetail, ClientSettings::setMapFineDetail).in("map");
        flag("map_clouds", false, MAP, ClientSettings::mapClouds, ClientSettings::setMapClouds).in("map");
        flag("map_cloud_shadows", true, MAP, ClientSettings::mapCloudShadows, ClientSettings::setMapCloudShadows).in("map");
        flag("map_settlements", true, MAP, ClientSettings::mapSettlements, ClientSettings::setMapSettlements).in("map");
        flag("map_names", true, MAP, ClientSettings::mapNames, ClientSettings::setMapNames).in("map");
        flag("discovery_message", true, MAP, ClientSettings::discoveryMessage, ClientSettings::setDiscoveryMessage).in("discovery");

        // written by the mod itself: the world the shader packs are patched for
        add(ConfigOption.number("pack_scale", "5.0", 0.5, 60, 0, " m", ADVANCED, AT_ONCE), () -> Float.toString(ClientSettings.packScale()),
                v -> ClientSettings.setPackWorld(Float.parseFloat(v), ClientSettings.packSeaLevel())).in("automatic").mark(AUTOMATIC);
        whole("pack_sea_level", 63, -2032, 2031, 0, "", ADVANCED, ClientSettings::packSeaLevel,
                v -> ClientSettings.setPackWorld(ClientSettings.packScale(), v)).in("automatic").mark(AUTOMATIC);
    }

    private static ConfigOption flag(String key, boolean def, ConfigOption.Page page, BooleanSupplier get, Consumer<Boolean> set) {
        return add(ConfigOption.flag(key, def, page, AT_ONCE), () -> Boolean.toString(get.getAsBoolean()), v -> set.accept(Boolean.parseBoolean(v)));
    }

    private static ConfigOption percent(String key, int def, int lo, int hi, int step, ConfigOption.Page page, IntSupplier get, IntConsumer set) {
        return whole(key, def, lo, hi, step, "%", page, get, set);
    }

    private static ConfigOption whole(String key, int def, int lo, int hi, int step, String unit, ConfigOption.Page page, IntSupplier get, IntConsumer set) {
        return add(ConfigOption.whole(key, def, lo, hi, step, unit, page, AT_ONCE), () -> Integer.toString(get.getAsInt()), v -> set.accept(Integer.parseInt(v)));
    }

    private static <E extends Enum<E>> ConfigOption choice(String key, E def, ConfigOption.Page page, Supplier<E> get, Consumer<E> set) {
        String[] names = Arrays.stream(def.getDeclaringClass().getEnumConstants()).map(ClientOptions::id).toArray(String[]::new);
        return add(ConfigOption.choice(key, id(def), page, AT_ONCE, names), () -> id(get.get()),
                v -> set.accept(Enum.valueOf(def.getDeclaringClass(), v.toUpperCase(Locale.ROOT))));
    }

    private static String id(Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT);
    }

    private static ConfigOption add(ConfigOption o, Supplier<String> get, Consumer<String> set) {
        if (ALL.put(o.key, new Entry(o, get, set)) != null) throw new IllegalStateException("The option " + o.key + " is there twice");
        return o;
    }

    public static Collection<Entry> all() {
        return ALL.values();
    }

    /** The option of this name, or null. */
    public static Entry get(String key) {
        return ALL.get(key);
    }
}
