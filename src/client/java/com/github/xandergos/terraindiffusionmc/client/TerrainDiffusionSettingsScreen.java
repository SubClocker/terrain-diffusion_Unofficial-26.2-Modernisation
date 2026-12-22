package com.github.xandergos.terraindiffusionmc.client;

import com.mojang.serialization.Codec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import com.github.xandergos.terraindiffusionmc.client.shader.ShaderPackSetup;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.weather.sun.ShaderSunMode;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/**
 * Terrain Diffusion's settings for this game, on pages like the game's own options: a first page
 * with a button for each kind (the weather display, the calendar, the wind sounds, the clouds and
 * shader packs, the biome colours, the grass and leaves, the map), each opening its page of options in a scrolling list. Opened from Mod
 * Menu (when installed) or with its key (Options, Controls, Key Binds, Terrain Diffusion). Changes
 * take effect and are saved at once.
 */
public final class TerrainDiffusionSettingsScreen extends OptionsSubScreen {
    private static final String K = "terrain-diffusion-mc.settings.";

    /** The pages: the first lists the others. */
    public enum Page { MAIN, DISPLAY, CALENDAR, SOUNDS, CLOUDS, COLOURS, FOLIAGE, MAP }

    private final Page page;

    public TerrainDiffusionSettingsScreen(Screen parent) {
        this(parent, Page.MAIN);
    }

    public TerrainDiffusionSettingsScreen(Screen parent, Page page) {
        super(parent, Minecraft.getInstance().options, Component.translatable(page == Page.MAIN
                ? K + "title" : K + "title." + page.name().toLowerCase(java.util.Locale.ROOT)));
        this.page = page;
    }

    @Override
    protected void addOptions() {
        switch (page) {
            case MAIN -> {
                for (Page p : Page.values()) {
                    if (p == Page.MAIN) continue;
                    String key = K + "page." + p.name().toLowerCase(java.util.Locale.ROOT);
                    Button b = Button.builder(Component.translatable(key),
                                    x -> Minecraft.getInstance().gui.setScreen(new TerrainDiffusionSettingsScreen(this, p)))
                            .tooltip(Tooltip.create(Component.translatable(key + ".tooltip")))
                            .build();
                    this.list.addBig(b);
                }
                // of the world rather than of the display: written to the mod's options file, read when a world opens
                this.list.addBig(toggle("snowpack", TerrainDiffusionConfig.snowpack(),
                        on -> TerrainDiffusionConfig.set("weather.snowpack", on.toString())));
            }
            case DISPLAY -> {
                this.list.addBig(toggle("weather_display", ClientSettings.weatherDisplay(), ClientSettings::setWeatherDisplay));
                this.list.addSmall(
                        choice("hud_position", ClientSettings.HudPosition.values(), ClientSettings.hudPosition(),
                                p -> p.label, ClientSettings::setHudPosition),
                        percent("hud_scale", 50, 200, 25, ClientSettings.hudScale(), ClientSettings::setHudScale),
                        percent("hud_background", 0, 100, 5, ClientSettings.hudBackground(), ClientSettings::setHudBackground),
                        choice("wind_arrow", ClientSettings.ArrowMode.values(), ClientSettings.arrowMode(),
                                m -> m.label, ClientSettings::setArrowMode),
                        choice("temperature_unit", ClientSettings.TemperatureUnit.values(), ClientSettings.temperatureUnit(),
                                u -> u.label, ClientSettings::setTemperatureUnit),
                        choice("wind_unit", ClientSettings.WindUnit.values(), ClientSettings.windUnit(),
                                u -> u.label, ClientSettings::setWindUnit),
                        toggle("hud_thermometer", ClientSettings.hudThermometer(), ClientSettings::setHudThermometer),
                        toggle("hud_humidity", ClientSettings.hudHumidity(), ClientSettings::setHudHumidity),
                        toggle("hud_gusts", ClientSettings.hudGusts(), ClientSettings::setHudGusts),
                        toggle("hud_feels_like", ClientSettings.hudFeelsLike(), ClientSettings::setHudFeelsLike),
                        choice("body_meter", ClientSettings.BodyMeter.values(), ClientSettings.bodyMeter(),
                                m -> m.label, ClientSettings::setBodyMeter),
                        choice("body_effects", ClientSettings.BodyEffects.values(), ClientSettings.bodyEffects(),
                                m -> m.label, ClientSettings::setBodyEffects),
                        toggle("body_label", ClientSettings.bodyLabel(), ClientSettings::setBodyLabel),
                        choice("wind_vision", ClientSettings.WindVision.values(), ClientSettings.windVision(),
                                m -> m.label, ClientSettings::setWindVision),
                        percent("wind_vision_strength", 0, 150, 10, ClientSettings.windVisionStrength(),
                                ClientSettings::setWindVisionStrength));
            }
            case CALENDAR -> {
                this.list.addBig(toggle("calendar", ClientSettings.calendar(), ClientSettings::setCalendar));
                this.list.addSmall(choice("calendar_position", ClientSettings.CalendarPosition.values(),
                        ClientSettings.calendarPosition(), TerrainDiffusionSettingsScreen::words,
                        ClientSettings::setCalendarPosition));
            }
            case SOUNDS -> {
                this.list.addBig(toggle("wind_sounds", ClientSettings.windSounds(), ClientSettings::setWindSounds));
                this.list.addSmall(
                        percent("wind_volume", 0, 200, 5, ClientSettings.windVolume(), ClientSettings::setWindVolume),
                        toggle("gust_swells", ClientSettings.gustSwells(), ClientSettings::setGustSwells),
                        percent("foliage_volume", 0, 200, 5, ClientSettings.foliageVolume(), ClientSettings::setFoliageVolume),
                        percent("sand_volume", 0, 200, 5, ClientSettings.sandVolume(), ClientSettings::setSandVolume),
                        percent("thunder_volume", 0, 200, 5, ClientSettings.thunderVolume(), ClientSettings::setThunderVolume));
                // positional ambient sounds (#72): placed in the world around you, driven by the weather and the land
                this.list.addHeader(Component.translatable(K + "section.ambient"));
                this.list.addBig(toggle("ambient_sounds", ClientSettings.ambientSounds(), ClientSettings::setAmbientSounds));
                this.list.addSmall(
                        percent("ambient_trees", 0, 200, 5, ClientSettings.ambientTrees(), ClientSettings::setAmbientTrees),
                        percent("ambient_grass", 0, 200, 5, ClientSettings.ambientGrass(), ClientSettings::setAmbientGrass),
                        percent("ambient_sand", 0, 200, 5, ClientSettings.ambientSand(), ClientSettings::setAmbientSand),
                        percent("ambient_water", 0, 200, 5, ClientSettings.ambientWater(), ClientSettings::setAmbientWater),
                        percent("ambient_surf", 0, 200, 5, ClientSettings.ambientSurf(), ClientSettings::setAmbientSurf),
                        percent("ambient_area_wind", 0, 200, 5, ClientSettings.ambientAreaWind(), ClientSettings::setAmbientAreaWind),
                        count("ambient_max_sources", 4, 16, ClientSettings.ambientMaxSources(), ClientSettings::setAmbientMaxSources),
                        toggle("ambient_whistle", ClientSettings.ambientWhistle(), ClientSettings::setAmbientWhistle),
                        choice("ambient_overlap", ClientSettings.AmbientOverlap.values(), ClientSettings.ambientOverlap(),
                                m -> m.label, ClientSettings::setAmbientOverlap));
            }
            case CLOUDS -> {
                this.list.addBig(toggle("shader_weather", ClientSettings.shaderWeather(), ClientSettings::setShaderWeather));
                this.list.addHeader(Component.translatable(K + "section.clouds"));
                this.list.addSmall(
                        choice("cloud_quality", ClientSettings.CloudQuality.values(), ClientSettings.cloudQuality(),
                                TerrainDiffusionSettingsScreen::words, ClientSettings::setCloudQuality),
                        cloudDistance(),
                        toggle("cloud_shadows", ClientSettings.cloudShadows(), ClientSettings::setCloudShadows),
                        toggle("cloud_replace_pack", ClientSettings.cloudReplacePack(), ClientSettings::setCloudReplacePack));
                this.list.addHeader(Component.translatable(K + "section.colour"));
                this.list.addSmall(
                        percent("temperature_colour", 0, 100, 5, ClientSettings.temperatureColour(),
                                ClientSettings::setTemperatureColour),
                        toggle("heat_shimmer", ClientSettings.heatShimmer(), ClientSettings::setHeatShimmer));
                // wind waves on the sea and lakes, in patched Photon
                this.list.addHeader(Component.translatable(K + "section.waves"));
                this.list.addSmall(
                        choice("ocean_waves", ClientSettings.OceanWaves.values(), ClientSettings.oceanWaves(),
                                TerrainDiffusionSettingsScreen::words, ClientSettings::setOceanWaves),
                        toggle("wave_foam", ClientSettings.waveFoam(), ClientSettings::setWaveFoam));
                this.list.addSmall(
                        choice("surf", ClientSettings.Surf.values(), ClientSettings.surf(),
                                TerrainDiffusionSettingsScreen::words, ClientSettings::setSurf),
                        toggle("waves_player_scale", ClientSettings.wavesPlayerScale(), ClientSettings::setWavesPlayerScale),
                        toggle("river_wakes", ClientSettings.riverWakes(), ClientSettings::setRiverWakes));
                // wind-driven rain, snow and falling leaves (#67), in vanilla rendering and in patched Photon
                this.list.addHeader(Component.translatable(K + "section.weather_visuals"));
                this.list.addSmall(
                        toggle("wind_slant", ClientSettings.windSlant(), ClientSettings::setWindSlant),
                        toggle("leaf_drift", ClientSettings.leafDrift(), ClientSettings::setLeafDrift),
                        percent("leaf_release", 0, 300, 25, ClientSettings.leafRelease(), ClientSettings::setLeafRelease));
                // photosensitivity: how bright flashes are (0: none at all), and a gentle form without flicker
                this.list.addHeader(Component.translatable(K + "section.lightning"));
                this.list.addSmall(lightningFlash(),
                        toggle("gentle_flashes", ClientSettings.gentleFlashes(), ClientSettings::setGentleFlashes));
                this.list.addHeader(Component.translatable(K + "section.packs"));
                // with the climate sun: the pack's sun, light and shadows on the real sun's path or on the pack's own
                this.list.addBig(choice("shader_sun", ShaderSunMode.values(), ClientSettings.shaderSun(),
                        m -> m.label, ClientSettings::setShaderSun));
                Button install = Button.builder(Component.translatable(K + "install_packs"),
                                b -> ShaderPackSetup.runInBackground(true))
                        .tooltip(Tooltip.create(Component.translatable(K + "install_packs.tooltip")))
                        .build();
                this.list.addSmall(toggle("auto_patch_photon", ClientSettings.autoPatchPhoton(), ClientSettings::setAutoPatchPhoton)
                        .createButton(Minecraft.getInstance().options), install);
            }
            case COLOURS -> {
                // smooth biome colours (grass, leaves, water), for every world with Terrain Diffusion's biomes
                this.list.addBig(choice("colour_blend", ClientSettings.ColourBlend.values(), ClientSettings.colourBlend(),
                        c -> c.label, ClientSettings::setColourBlend));
                this.list.addSmall(
                        choice("water_blend", ClientSettings.WaterBlend.values(), ClientSettings.waterBlend(),
                                w -> w.label, ClientSettings::setWaterBlend),
                        toggle("blend_linear", ClientSettings.blendLinear(), ClientSettings::setBlendLinear));
            }
            case FOLIAGE -> {
                this.list.addHeader(Component.translatable(K + "section.smooth_terrain"));
                this.list.addBig(choice("smooth_terrain", com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain.Mode.values(),
                        ClientSettings.smoothTerrain(), m -> K + "smooth_terrain." + m.key(), ClientSettings::setSmoothTerrain));
                this.list.addSmall(toggle("smooth_leaves", ClientSettings.smoothLeaves(), ClientSettings::setSmoothLeaves),
                        toggle("smooth_borders", ClientSettings.smoothBorders(), ClientSettings::setSmoothBorders));
                // drawn on the ground blocks and leaves themselves, in every world: nothing is placed
                this.list.addHeader(Component.translatable(K + "section.short_grass"));
                this.list.addBig(toggle("short_grass", ClientSettings.shortGrass(), ClientSettings::setShortGrass));
                this.list.addSmall(
                        percent("short_grass_density", 25, 250, 25, ClientSettings.shortGrassDensity(), ClientSettings::setShortGrassDensity),
                        percent("short_grass_height", 40, 200, 10, ClientSettings.shortGrassHeight(), ClientSettings::setShortGrassHeight));
                this.list.addHeader(Component.translatable(K + "section.shaggy_leaves"));
                this.list.addSmall(
                        toggle("shaggy_leaves", ClientSettings.shaggyLeaves(), ClientSettings::setShaggyLeaves),
                        percent("shaggy_leaves_density", 25, 200, 25, ClientSettings.shaggyLeavesDensity(),
                                ClientSettings::setShaggyLeavesDensity));
                this.list.addHeader(Component.translatable(K + "section.foliage_distance"));
                this.list.addBig(foliageDistance());
            }
            case MAP -> this.list.addSmall(
                    choice("map_fill", ClientSettings.MapFill.values(), ClientSettings.mapFill(),
                            TerrainDiffusionSettingsScreen::words, ClientSettings::setMapFill),
                    toggle("map_wind", ClientSettings.mapWind(), ClientSettings::setMapWind),
                    percent("map_opacity", 10, 100, 5, ClientSettings.mapOpacity(), ClientSettings::setMapOpacity),
                    toggle("map_fine_detail", ClientSettings.mapFineDetail(), ClientSettings::setMapFineDetail),
                    toggle("map_clouds", ClientSettings.mapClouds(), ClientSettings::setMapClouds),
                    toggle("map_cloud_shadows", ClientSettings.mapCloudShadows(), ClientSettings::setMapCloudShadows));
        }
    }

    /** How far clouds are drawn: to the horizon's haze, or 10 to 300 km. */
    private static OptionInstance<Integer> cloudDistance() {
        return new OptionInstance<>(K + "cloud_distance", tooltip("cloud_distance"),
                (caption, v) -> Options.genericValueLabel(caption, v == 0
                        ? Component.translatable(K + "cloud_distance.horizon") : Component.literal(v * 10 + " km")),
                new OptionInstance.IntRange(0, 30), Math.round(ClientSettings.cloudDistanceKm() / 10f),
                v -> ClientSettings.setCloudDistanceKm(v * 10));
    }

    /** How far short grass and shaggy leaves are drawn, 2 to 32 chunks. */
    private static OptionInstance<Integer> foliageDistance() {
        return new OptionInstance<>(K + "foliage_detail_distance", tooltip("foliage_detail_distance"),
                (caption, v) -> Options.genericValueLabel(caption, Component.translatable("options.chunks", v)),
                new OptionInstance.IntRange(2, 32), ClientSettings.foliageDetailDistance(), ClientSettings::setFoliageDetailDistance);
    }

    /** Brightness of lightning flashes, 0 (Off) to 100 % in steps of 5. */
    private static OptionInstance<Integer> lightningFlash() {
        return new OptionInstance<>(K + "lightning_flash", tooltip("lightning_flash"),
                (caption, v) -> Options.genericValueLabel(caption, v == 0
                        ? Component.translatable(K + "lightning_flash.off") : Component.literal(v * 5 + "%")),
                new OptionInstance.IntRange(0, 20), Math.round(ClientSettings.lightningFlash() / 5f),
                v -> ClientSettings.setLightningFlash(v * 5));
    }

    /** An enum constant as words: TOP_LEFT is "Top left". */
    private static String words(Enum<?> e) {
        String s = e.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** An on/off button; its tooltip is the translation of the key plus ".tooltip", if any. */
    private static OptionInstance<Boolean> toggle(String key, boolean value, Consumer<Boolean> set) {
        return OptionInstance.createBoolean(K + key, tooltip(key), value, set::accept);
    }

    /** A button cycling through the values of an enum. */
    private static <E extends Enum<E>> OptionInstance<E> choice(String key, E[] values, E value,
                                                                Function<E, String> label, Consumer<E> set) {
        Codec<E> codec = Codec.STRING.xmap(s -> Arrays.stream(values).filter(e -> e.name().equals(s)).findFirst()
                .orElse(value), Enum::name);
        return new OptionInstance<>(K + key, tooltip(key),
                (caption, e) -> Component.literal(label.apply(e)),   // the button puts the caption before it
                new OptionInstance.Enum<>(Arrays.asList(values), codec), value, set::accept);
    }

    /** A slider in percent, from lo to hi in steps of step. */
    private static OptionInstance<Integer> percent(String key, int lo, int hi, int step, int value, IntConsumer set) {
        return new OptionInstance<>(K + key, tooltip(key),
                (caption, v) -> Options.genericValueLabel(caption, Component.literal(v * step + "%")),
                new OptionInstance.IntRange(lo / step, hi / step), Math.round(value / (float) step),
                v -> set.accept(v * step));
    }

    /** A slider of whole numbers from lo to hi. */
    private static OptionInstance<Integer> count(String key, int lo, int hi, int value, IntConsumer set) {
        return new OptionInstance<>(K + key, tooltip(key),
                (caption, v) -> Options.genericValueLabel(caption, Component.literal(Integer.toString(v))),
                new OptionInstance.IntRange(lo, hi), value, set::accept);
    }

    private static <T> OptionInstance.TooltipSupplier<T> tooltip(String key) {
        String k = K + key + ".tooltip";
        return net.minecraft.locale.Language.getInstance().has(k)
                ? OptionInstance.cachedConstantTooltip(Component.translatable(k))
                : OptionInstance.noTooltip();
    }
}
