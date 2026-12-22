package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import com.github.xandergos.terraindiffusionmc.weather.sun.ShaderSunMode;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * This game's own settings for Terrain Diffusion (the weather display and the wind sounds), kept in
 * {@code config/terrain-diffusion-mc-client.properties}.
 */
public final class ClientSettings {
    private static final Logger LOG = LoggerFactory.getLogger(ClientSettings.class);
    private static final String FILE_NAME = "terrain-diffusion-mc-client.properties";

    public enum TemperatureUnit {
        CELSIUS("°C"), FAHRENHEIT("°F");

        public final String label;

        TemperatureUnit(String label) {
            this.label = label;
        }

        public float convert(float celsius) {
            return this == CELSIUS ? celsius : celsius * 9f / 5f + 32f;
        }
    }

    public enum WindUnit {
        KMH("km/h", 3.6f), MS("m/s", 1f), MPH("mph", 2.23694f), KNOTS("knots", 1.94384f), BEAUFORT("Beaufort", 1f);

        public final String label;
        private final float perMs;

        WindUnit(String label, float perMs) {
            this.label = label;
            this.perMs = perMs;
        }

        /** A wind speed (m/s) in this unit, as shown: "14 km/h", "3.5 m/s", "Bft 4". */
        public String format(float ms) {
            if (this == BEAUFORT) return "Bft " + beaufort(ms);
            float v = ms * perMs;
            String unit = this == KNOTS ? "kn" : label;
            if (this == MS && v < 10f) return String.format(Locale.ROOT, "%.1f %s", v, unit);
            return Math.round(v) + " " + unit;
        }

        /** Beaufort number of a wind speed (m/s). */
        public static int beaufort(float ms) {
            float[] upper = {0.5f, 1.5f, 3.3f, 5.5f, 7.9f, 10.7f, 13.8f, 17.1f, 20.7f, 24.4f, 28.4f, 32.6f};
            for (int b = 0; b < upper.length; b++) if (ms < upper[b]) return b;
            return 12;
        }
    }

    /** Where the weather display sits. */
    public enum HudPosition {
        LEFT_OF_HOTBAR("Left of hotbar"), RIGHT_OF_HOTBAR("Right of hotbar"), TOP_LEFT("Top left"),
        TOP_RIGHT("Top right"), BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right");

        public final String label;

        HudPosition(String label) {
            this.label = label;
        }
    }

    public enum ArrowMode {
        VIEW("Follows view"), NORTH("North up");

        public final String label;

        ArrowMode(String label) {
            this.label = label;
        }
    }

    /** The body temperature meter above the hearts. */
    public enum BodyMeter {
        OFF("Off"), BAR("Bar"), BAR_NUMBER("Bar + number");

        public final String label;

        BodyMeter(String label) {
            this.label = label;
        }
    }

    /** Screen effects of body temperature (#70): accessibility. */
    public enum BodyEffects {
        FULL("Full"), REDUCED("Reduced"), OFF("Off");

        public final String label;

        BodyEffects(String label) {
            this.label = label;
        }
    }

    /** Wind hazard screen effects (#74): blowing rain, snow, sand and dust in unprotected eyes. */
    public enum WindVision {
        FULL("Full"), REDUCED("Reduced"), OFF("Off");

        public final String label;

        WindVision(String label) {
            this.label = label;
        }
    }

    /** How far biome colours (grass, leaves, water) blend into each other: the Gaussian sigma in blocks. */
    public enum ColourBlend {
        OFF("Off (vanilla)", 0f), SHORT("Short (8 blocks)", 8f), NATURAL("Natural (16 blocks)", 16f),
        WIDE("Wide (24 blocks)", 24f), VERY_WIDE("Very wide (32 blocks)", 32f);

        public final String label;
        public final float sigma;

        ColourBlend(String label, float sigma) {
            this.label = label;
            this.sigma = sigma;
        }
    }

    /** How far water colour blends: like the land colours, shorter (at most 12 blocks), or not at all. */
    public enum WaterBlend {
        SHORT("Short (up to 12 blocks)"), SAME("Same as land"), OFF("Off (vanilla)");

        public final String label;

        WaterBlend(String label) {
            this.label = label;
        }
    }

    private static ColourBlend colourBlend = ColourBlend.WIDE;
    private static WaterBlend waterBlend = WaterBlend.SHORT;
    private static boolean blendLinear = true;

    public static ColourBlend colourBlend() {
        return colourBlend;
    }

    public static void setColourBlend(ColourBlend v) {
        if (v == colourBlend) return;
        colourBlend = v;
        save();
        com.github.xandergos.terraindiffusionmc.client.tint.TintField.settingsChanged();
    }

    public static WaterBlend waterBlend() {
        return waterBlend;
    }

    public static void setWaterBlend(WaterBlend v) {
        if (v == waterBlend) return;
        waterBlend = v;
        save();
        com.github.xandergos.terraindiffusionmc.client.tint.TintField.settingsChanged();
    }

    public static boolean blendLinear() {
        return blendLinear;
    }

    public static void setBlendLinear(boolean on) {
        if (on == blendLinear) return;
        blendLinear = on;
        save();
        com.github.xandergos.terraindiffusionmc.client.tint.TintField.settingsChanged();
    }

    /** Smooth terrain (client/smooth): off, only drawn, or drawn and walked on. In a single player's world the last holds for all that moves there. */
    private static SmoothTerrain.Mode smoothTerrain = SmoothTerrain.Mode.OFF;
    /** With smooth terrain on: crowns of leaves drawn round too. */
    private static boolean smoothLeaves = true;
    /** With smooth terrain on: where two kinds of ground meet, one reaches over the other in teeth. */
    private static boolean smoothBorders = true;

    public static boolean smoothBorders() {
        return smoothBorders;
    }

    public static void setSmoothBorders(boolean on) {
        if (on == smoothBorders) return;
        smoothBorders = on;
        com.github.xandergos.terraindiffusionmc.client.smooth.SmoothDrawing.redraw();
    }

    public static boolean smoothLeaves() {
        return smoothLeaves;
    }

    public static void setSmoothLeaves(boolean on) {
        if (on == smoothLeaves) return;
        smoothLeaves = on;
        com.github.xandergos.terraindiffusionmc.client.smooth.SmoothDrawing.redraw();
    }

    public static SmoothTerrain.Mode smoothTerrain() {
        return smoothTerrain;
    }

    public static void setSmoothTerrain(SmoothTerrain.Mode mode) {
        if (mode == smoothTerrain) return;
        smoothTerrain = mode;
        com.github.xandergos.terraindiffusionmc.client.smooth.SmoothDrawing.mode(mode);
    }

    /** Short grass on ground blocks and shaggy leaves (client/foliage): drawn only; density and height in percent, range in chunks. */
    private static boolean shortGrass = true, shaggyLeaves = true;
    private static int shortGrassDensity = 100, shortGrassHeight = 100, shaggyLeavesDensity = 100, foliageDetailDistance = 8;

    public static boolean shortGrass() {
        return shortGrass;
    }

    public static void setShortGrass(boolean on) {
        if (on == shortGrass) return;
        shortGrass = on;
        foliageDetailChanged();
    }

    public static boolean shaggyLeaves() {
        return shaggyLeaves;
    }

    public static void setShaggyLeaves(boolean on) {
        if (on == shaggyLeaves) return;
        shaggyLeaves = on;
        foliageDetailChanged();
    }

    public static int shortGrassDensity() {
        return shortGrassDensity;
    }

    public static void setShortGrassDensity(int v) {
        v = clamp(v, 25, 250);
        if (v == shortGrassDensity) return;
        shortGrassDensity = v;
        foliageDetailChanged();
    }

    public static int shortGrassHeight() {
        return shortGrassHeight;
    }

    public static void setShortGrassHeight(int v) {
        v = clamp(v, 40, 200);
        if (v == shortGrassHeight) return;
        shortGrassHeight = v;
        foliageDetailChanged();
    }

    public static int shaggyLeavesDensity() {
        return shaggyLeavesDensity;
    }

    public static void setShaggyLeavesDensity(int v) {
        v = clamp(v, 25, 200);
        if (v == shaggyLeavesDensity) return;
        shaggyLeavesDensity = v;
        foliageDetailChanged();
    }

    /** How far short grass and shaggy leaves are drawn, in chunks (2 to 32). */
    public static int foliageDetailDistance() {
        return foliageDetailDistance;
    }

    public static void setFoliageDetailDistance(int v) {
        v = clamp(v, 2, 32);
        if (v == foliageDetailDistance) return;
        foliageDetailDistance = v;
        foliageDetailChanged();
    }

    private static void foliageDetailChanged() {
        save();
        com.github.xandergos.terraindiffusionmc.client.foliage.FoliageDetail.settingsChanged();
    }

    private static WindVision windVision = WindVision.FULL;
    private static int windVisionStrength = 100;

    /** How the positional ambient sounds give way to the AmbientSounds mod where both play (#72). */
    public enum AmbientOverlap {
        AUTO("Auto"), FULL("Full"), REDUCED("Reduced"), MINIMAL("Minimal");

        public final String label;

        AmbientOverlap(String label) {
            this.label = label;
        }
    }

    /** Positional ambient sounds (#72): on/off, loudness of each kind (percent 0..200), most at once, whistle, overlap. */
    private static boolean ambientSounds = true, ambientWhistle = true;
    private static int ambientTrees = 100, ambientGrass = 100, ambientSand = 100, ambientWater = 100, ambientSurf = 100,
            ambientAreaWind = 100, ambientMaxSources = 10;
    private static AmbientOverlap ambientOverlap = AmbientOverlap.AUTO;

    public static boolean ambientSounds() {
        return ambientSounds;
    }

    public static void setAmbientSounds(boolean on) {
        ambientSounds = on;
        save();
    }

    public static boolean ambientWhistle() {
        return ambientWhistle;
    }

    public static void setAmbientWhistle(boolean on) {
        ambientWhistle = on;
        save();
    }

    public static int ambientTrees() {
        return ambientTrees;
    }

    public static void setAmbientTrees(int v) {
        ambientTrees = clamp(v, 0, 200);
        save();
    }

    public static int ambientGrass() {
        return ambientGrass;
    }

    public static void setAmbientGrass(int v) {
        ambientGrass = clamp(v, 0, 200);
        save();
    }

    public static int ambientSand() {
        return ambientSand;
    }

    public static void setAmbientSand(int v) {
        ambientSand = clamp(v, 0, 200);
        save();
    }

    public static int ambientWater() {
        return ambientWater;
    }

    public static void setAmbientWater(int v) {
        ambientWater = clamp(v, 0, 200);
        save();
    }

    public static int ambientSurf() {
        return ambientSurf;
    }

    public static void setAmbientSurf(int v) {
        ambientSurf = clamp(v, 0, 200);
        save();
    }

    public static int ambientAreaWind() {
        return ambientAreaWind;
    }

    public static void setAmbientAreaWind(int v) {
        ambientAreaWind = clamp(v, 0, 200);
        save();
    }

    /** Most positional ambient sounds playing at once (4..16). */
    public static int ambientMaxSources() {
        return ambientMaxSources;
    }

    public static void setAmbientMaxSources(int v) {
        ambientMaxSources = clamp(v, 4, 16);
        save();
    }

    public static AmbientOverlap ambientOverlap() {
        return ambientOverlap;
    }

    public static void setAmbientOverlap(AmbientOverlap v) {
        ambientOverlap = v;
        save();
    }

    public static WindVision windVision() {
        return windVision;
    }

    public static void setWindVision(WindVision v) {
        windVision = v;
        save();
    }

    /** Strength of the wind hazard screen effects, percent (0..150). */
    public static int windVisionStrength() {
        return windVisionStrength;
    }

    public static void setWindVisionStrength(int v) {
        windVisionStrength = clamp(v, 0, 150);
        save();
    }

    private static BodyMeter bodyMeter = BodyMeter.BAR;
    private static BodyEffects bodyEffects = BodyEffects.FULL;
    private static boolean bodyLabel = true;

    public static BodyEffects bodyEffects() {
        return bodyEffects;
    }

    public static void setBodyEffects(BodyEffects e) {
        bodyEffects = e;
        save();
    }

    public static boolean bodyLabel() {
        return bodyLabel;
    }

    public static void setBodyLabel(boolean on) {
        bodyLabel = on;
        save();
    }
    /** "feels X°" after the temperature in the weather display. */
    private static boolean hudFeelsLike = true;

    public static BodyMeter bodyMeter() {
        return bodyMeter;
    }

    public static void setBodyMeter(BodyMeter m) {
        bodyMeter = m;
        save();
    }

    public static boolean hudFeelsLike() {
        return hudFeelsLike;
    }

    public static void setHudFeelsLike(boolean on) {
        hudFeelsLike = on;
        save();
    }

    private static boolean weatherDisplay = true;
    private static boolean windSounds = true;
    private static TemperatureUnit temperatureUnit = TemperatureUnit.CELSIUS;
    private static WindUnit windUnit = WindUnit.KMH;
    private static ArrowMode arrowMode = ArrowMode.VIEW;
    private static HudPosition hudPosition = HudPosition.LEFT_OF_HOTBAR;
    /** Size of the weather display, percent of the GUI scale (50 to 200). */
    private static int hudScale = 100;
    /** Opacity of the display's dark backdrop, percent (0 to 100). */
    private static int hudBackground = 35;
    private static boolean hudThermometer = true, hudHumidity = true, hudGusts = true;
    /** Loudness of the wind itself, of the leaves and grass, and of blowing sand or snow, percent (0 to 200). */
    private static int windVolume = 100, foliageVolume = 100, sandVolume = 100;
    private static boolean gustSwells = true;
    /** Brightness of lightning flashes, percent (0 off to 100); gentle: one slow pulse each, three peaks a second at most. */
    private static int lightningFlash = 100;
    private static boolean gentleFlashes;
    /** Loudness of thunder, percent (0 to 200). */
    private static int thunderVolume = 100;
    /** Whether the regional weather is sent to shader packs (Iris), and Photon packs patched to draw it. */
    private static boolean shaderWeather = true, autoPatchPhoton = true;
    /** The world scale and sea level Photon was last patched for. */
    private static float packScale = 5f;
    private static int packSeaLevel = 63;
    /** Weather layers on the map (JourneyMap): one colour fill (or none) and the wind arrows. */
    private static MapFill mapFill = MapFill.NONE;
    private static boolean mapWind;
    private static int mapOpacity = 55;
    /** Map layers use the fine micro-climate cells around the player when zoomed in far enough. */
    private static boolean mapFineDetail = true;
    /** The cloud cover on the map (a satellite picture, over any colour fill), and the clouds' shadows on it. */
    private static boolean mapClouds, mapCloudShadows = true;

    /** The colour fill of the weather on the map. */
    public enum MapFill { NONE, TEMPERATURE, PRECIPITATION }

    /**
     * How carefully the regional clouds are drawn: raymarch steps through the cloud, steps
     * towards the sun for its light, and how fine the billows are.
     */
    public enum CloudQuality {
        LOW(32, 3, 0.5f), MEDIUM(48, 4, 0.75f), HIGH(72, 6, 1f), ULTRA(112, 8, 1f);

        public final int steps, lightSteps;
        public final float detail;

        CloudQuality(int steps, int lightSteps, float detail) {
            this.steps = steps;
            this.lightSteps = lightSteps;
            this.detail = detail;
        }
    }

    /** Where the calendar stands on the screen. */
    public enum CalendarPosition { TOP_LEFT, TOP_RIGHT }

    /**
     * Wind waves on the sea and lakes in a patched Photon: from which wavelength on they are drawn, how sharp, and how
     * exactly near ones hide each other; off: Photon's own waves.
     */
    public enum OceanWaves {
        OFF(0, 0, 0), LOW(9, 1, 2), MEDIUM(10, 0, 3), HIGH(10, -0.4f, 4);

        /** Bands of wavelengths drawn, longest first; how much coarser they are read (steps of 2); steps of the parallax. */
        public final int bands, parallax;
        public final float coarser;

        OceanWaves(int bands, float coarser, int parallax) {
            this.bands = bands;
            this.coarser = coarser;
            this.parallax = parallax;
        }
    }

    private static CloudQuality cloudQuality = CloudQuality.HIGH;
    private static OceanWaves oceanWaves = OceanWaves.MEDIUM;

    /**
     * Breaking waves on beaches and rocks, drawn as their own surface near the player: how far (blocks) and how fine
     * (blocks between two sections along the shore).
     */
    public enum Surf {
        OFF(0, 1, 0), LOW(48, 2.0, 0.35f), MEDIUM(72, 1.25, 0.6f), HIGH(104, 0.8, 1);

        /** How far it is drawn (blocks), the distance between the paths it is made of (blocks), the share of the spray. */
        public final int radius;
        public final double spacing;
        public final float drops;

        Surf(int radius, double spacing, float drops) {
            this.radius = radius;
            this.spacing = spacing;
            this.drops = drops;
        }
    }

    private static Surf surf = Surf.MEDIUM;
    /** Whitecaps, wind streaks and surf on the weather's waves. */
    private static boolean waveFoam = true;
    private static boolean wavesPlayerScale = true;
    /** Waves, foam and eddies round what stands in a river. */
    private static boolean riverWakes = true;
    private static boolean cloudShadows = true;
    /** In a patched Photon, the weather's clouds replace Photon's own while the weather is on. */
    private static boolean cloudReplacePack = true;
    /** Which sun a shader pack's sun, moon and shadow uniforms describe with the climate sun. */
    private static ShaderSunMode shaderSun = ShaderSunMode.AUTO;
    /** How strongly a patched pack's colour follows the air temperature, percent (0 off to 100). */
    private static int temperatureColour = 60;
    /** Heat shimmer over hot ground far off, in a patched pack. */
    private static boolean heatShimmer = true;
    /** Rain and snow slant with the wind, sheltered spots stay dry (#67). */
    private static boolean windSlant = true;
    /** Falling leaves drift and flutter with the wind (#67). */
    private static boolean leafDrift = true;
    /** Extra leaves released in gusts and in autumn, percent (0: vanilla rate only, up to 300). */
    private static int leafRelease = 100;
    /** How far clouds are drawn (km); 0: to the haze at the horizon. */
    private static int cloudDistanceKm = 0;
    private static boolean calendar = true;
    private static CalendarPosition calendarPosition = CalendarPosition.TOP_LEFT;

    public static CloudQuality cloudQuality() {
        return cloudQuality;
    }

    public static void setCloudQuality(CloudQuality q) {
        cloudQuality = q;
        save();
    }

    public static OceanWaves oceanWaves() {
        return oceanWaves;
    }

    public static void setOceanWaves(OceanWaves w) {
        oceanWaves = w;
        save();
    }

    public static Surf surf() {
        return surf;
    }

    public static void setSurf(Surf s) {
        surf = s;
        save();
    }

    /** Waves sized to the player and blocks (1 m per block) instead of the terrain's metres per block. */
    public static boolean wavesPlayerScale() {
        return wavesPlayerScale;
    }

    public static void setWavesPlayerScale(boolean on) {
        wavesPlayerScale = on;
        save();
    }

    public static boolean waveFoam() {
        return waveFoam;
    }

    public static void setWaveFoam(boolean on) {
        waveFoam = on;
        save();
    }

    public static boolean riverWakes() {
        return riverWakes;
    }

    public static void setRiverWakes(boolean on) {
        riverWakes = on;
        save();
    }

    public static boolean cloudShadows() {
        return cloudShadows;
    }

    public static void setCloudShadows(boolean on) {
        cloudShadows = on;
        save();
    }

    /**
     * "Shader sun & shadows": with the climate sun, whether a shader pack's sun, moon, light and shadows follow the real
     * sun or the pack's own path ({@link ShaderSunMode}). Read every frame.
     */
    public static ShaderSunMode shaderSun() {
        return shaderSun;
    }

    public static void setShaderSun(ShaderSunMode m) {
        shaderSun = m;
        save();
    }

    public static boolean cloudReplacePack() {
        return cloudReplacePack;
    }

    public static void setCloudReplacePack(boolean on) {
        cloudReplacePack = on;
        save();
    }

    public static int temperatureColour() {
        return temperatureColour;
    }

    public static void setTemperatureColour(int percent) {
        temperatureColour = clamp(percent, 0, 100);
        save();
    }

    public static boolean heatShimmer() {
        return heatShimmer;
    }

    public static void setHeatShimmer(boolean on) {
        heatShimmer = on;
        save();
    }

    public static boolean windSlant() {
        return windSlant;
    }

    public static void setWindSlant(boolean on) {
        windSlant = on;
        save();
    }

    public static boolean leafDrift() {
        return leafDrift;
    }

    public static void setLeafDrift(boolean on) {
        leafDrift = on;
        save();
    }

    public static int leafRelease() {
        return leafRelease;
    }

    public static void setLeafRelease(int percent) {
        leafRelease = clamp(percent, 0, 300);
        save();
    }

    public static int cloudDistanceKm() {
        return cloudDistanceKm;
    }

    public static void setCloudDistanceKm(int km) {
        cloudDistanceKm = clamp(km, 0, 300);
        save();
    }

    public static boolean calendar() {
        return calendar;
    }

    public static void setCalendar(boolean on) {
        calendar = on;
        save();
    }

    public static CalendarPosition calendarPosition() {
        return calendarPosition;
    }

    public static void setCalendarPosition(CalendarPosition p) {
        calendarPosition = p;
        save();
    }

    private ClientSettings() {
    }

    public static boolean weatherDisplay() {
        return weatherDisplay;
    }

    /** Whether the wind is heard (its volume follows the Weather sound slider). */
    public static boolean windSounds() {
        return windSounds;
    }

    public static TemperatureUnit temperatureUnit() {
        return temperatureUnit;
    }

    public static WindUnit windUnit() {
        return windUnit;
    }

    public static ArrowMode arrowMode() {
        return arrowMode;
    }

    public static HudPosition hudPosition() {
        return hudPosition;
    }

    public static int hudScale() {
        return hudScale;
    }

    public static int hudBackground() {
        return hudBackground;
    }

    public static boolean hudThermometer() {
        return hudThermometer;
    }

    public static boolean hudHumidity() {
        return hudHumidity;
    }

    public static boolean hudGusts() {
        return hudGusts;
    }

    public static int lightningFlash() {
        return lightningFlash;
    }

    public static void setLightningFlash(int percent) {
        lightningFlash = clamp(percent, 0, 100);
        save();
    }

    public static boolean gentleFlashes() {
        return gentleFlashes;
    }

    public static void setGentleFlashes(boolean on) {
        gentleFlashes = on;
        save();
    }

    public static int thunderVolume() {
        return thunderVolume;
    }

    public static void setThunderVolume(int percent) {
        thunderVolume = clamp(percent, 0, 200);
        save();
    }

    public static int windVolume() {
        return windVolume;
    }

    public static int foliageVolume() {
        return foliageVolume;
    }

    public static int sandVolume() {
        return sandVolume;
    }

    /** Whether the onset of a gust is heard as a swell over the steady wind. */
    public static boolean gustSwells() {
        return gustSwells;
    }

    public static void setHudPosition(HudPosition p) {
        hudPosition = p;
        save();
    }

    public static void setHudScale(int percent) {
        hudScale = clamp(percent, 50, 200);
        save();
    }

    public static void setHudBackground(int percent) {
        hudBackground = clamp(percent, 0, 100);
        save();
    }

    public static void setHudThermometer(boolean on) {
        hudThermometer = on;
        save();
    }

    public static void setHudHumidity(boolean on) {
        hudHumidity = on;
        save();
    }

    public static void setHudGusts(boolean on) {
        hudGusts = on;
        save();
    }

    public static void setWindVolume(int percent) {
        windVolume = clamp(percent, 0, 200);
        save();
    }

    public static void setFoliageVolume(int percent) {
        foliageVolume = clamp(percent, 0, 200);
        save();
    }

    public static void setSandVolume(int percent) {
        sandVolume = clamp(percent, 0, 200);
        save();
    }

    public static void setGustSwells(boolean on) {
        gustSwells = on;
        save();
    }

    /** Whether shader packs get the regional weather (clouds, storms and rain shafts to the horizon). */
    public static boolean shaderWeather() {
        return shaderWeather;
    }

    public static void setShaderWeather(boolean on) {
        shaderWeather = on;
        save();
    }

    /** Whether Photon packs in the shaderpacks folder get a patched copy that draws the regional weather. */
    public static boolean autoPatchPhoton() {
        return autoPatchPhoton;
    }

    public static void setAutoPatchPhoton(boolean on) {
        autoPatchPhoton = on;
        save();
    }

    /** Metres per block of the last world played with a shader pack (Photon's cloud scale). */
    public static float packScale() {
        return packScale;
    }

    public static int packSeaLevel() {
        return packSeaLevel;
    }

    public static void setPackWorld(float metresPerBlock, int seaLevel) {
        packScale = Math.max(0.5f, Math.min(60f, metresPerBlock));
        packSeaLevel = seaLevel;
        save();
    }

    public static MapFill mapFill() {
        return mapFill;
    }

    public static void setMapFill(MapFill fill) {
        mapFill = fill;
        save();
    }

    public static boolean mapWind() {
        return mapWind;
    }

    public static void setMapWind(boolean on) {
        mapWind = on;
        save();
    }

    /** How opaque the colour fill is on the map, in percent. */
    public static int mapOpacity() {
        return mapOpacity;
    }

    public static void setMapOpacity(int percent) {
        mapOpacity = clamp(percent, 10, 100);
        save();
    }

    /** Whether the map layers show the fine cells (micro-climate) near the player when zoomed in. */
    public static boolean mapFineDetail() {
        return mapFineDetail;
    }

    public static void setMapFineDetail(boolean on) {
        mapFineDetail = on;
        save();
    }

    /** Whether the map shows the cloud cover as a satellite would see it (stacks over the colour fill). */
    public static boolean mapClouds() {
        return mapClouds;
    }

    public static void setMapClouds(boolean on) {
        mapClouds = on;
        save();
    }

    /** Whether the clouds on the map cast shadows (away from the sun). */
    public static boolean mapCloudShadows() {
        return mapCloudShadows;
    }

    public static void setMapCloudShadows(boolean on) {
        mapCloudShadows = on;
        save();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static void setWeatherDisplay(boolean on) {
        weatherDisplay = on;
        save();
    }

    public static void setWindSounds(boolean on) {
        windSounds = on;
        save();
    }

    public static void setTemperatureUnit(TemperatureUnit unit) {
        temperatureUnit = unit;
        save();
    }

    public static void setWindUnit(WindUnit unit) {
        windUnit = unit;
        save();
    }

    public static void setArrowMode(ArrowMode mode) {
        arrowMode = mode;
        save();
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    public static void load() {
        Path p = file();
        if (!Files.isRegularFile(p)) {   // first start: write every setting at its default
            save();
            return;
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(p)) {
            props.load(in);
        } catch (IOException e) {
            LOG.warn("Could not read {}", p, e);
            return;
        }
        weatherDisplay = !"false".equalsIgnoreCase(props.getProperty("weather_display", "true").trim());
        windSounds = !"false".equalsIgnoreCase(props.getProperty("wind_sounds", "true").trim());
        temperatureUnit = parse(TemperatureUnit.class, props.getProperty("temperature_unit"), TemperatureUnit.CELSIUS);
        windUnit = parse(WindUnit.class, props.getProperty("wind_unit"), WindUnit.KMH);
        arrowMode = parse(ArrowMode.class, props.getProperty("wind_arrow"), ArrowMode.VIEW);
        hudPosition = parse(HudPosition.class, props.getProperty("hud_position"), HudPosition.LEFT_OF_HOTBAR);
        hudScale = number(props, "hud_scale", 100, 50, 200);
        hudBackground = number(props, "hud_background", 35, 0, 100);
        hudThermometer = flag(props, "hud_thermometer");
        hudHumidity = flag(props, "hud_humidity");
        hudGusts = flag(props, "hud_gusts");
        bodyMeter = parse(BodyMeter.class, props.getProperty("body_meter"), BodyMeter.BAR);
        bodyEffects = parse(BodyEffects.class, props.getProperty("body_effects"), BodyEffects.FULL);
        bodyLabel = flag(props, "body_label");
        windVision = parse(WindVision.class, props.getProperty("wind_vision"), WindVision.FULL);
        windVisionStrength = number(props, "wind_vision_strength", 100, 0, 150);
        ambientSounds = flag(props, "ambient_sounds");
        ambientWhistle = flag(props, "ambient_whistle");
        ambientTrees = number(props, "ambient_trees", 100, 0, 200);
        ambientGrass = number(props, "ambient_grass", 100, 0, 200);
        ambientSand = number(props, "ambient_sand", 100, 0, 200);
        ambientWater = number(props, "ambient_water", 100, 0, 200);
        ambientSurf = number(props, "ambient_surf", 100, 0, 200);
        ambientAreaWind = number(props, "ambient_area_wind", 100, 0, 200);
        ambientMaxSources = number(props, "ambient_max_sources", 10, 4, 16);
        ambientOverlap = parse(AmbientOverlap.class, props.getProperty("ambient_overlap"), AmbientOverlap.AUTO);
        hudFeelsLike = flag(props, "hud_feels_like");
        windVolume = number(props, "wind_volume", 100, 0, 200);
        foliageVolume = number(props, "foliage_volume", 100, 0, 200);
        sandVolume = number(props, "sand_volume", 100, 0, 200);
        gustSwells = flag(props, "gust_swells");
        lightningFlash = number(props, "lightning_flash", 100, 0, 100);
        gentleFlashes = "true".equalsIgnoreCase(props.getProperty("gentle_flashes", "false").trim());
        thunderVolume = number(props, "thunder_volume", 100, 0, 200);
        shaderWeather = flag(props, "shader_weather");
        autoPatchPhoton = flag(props, "auto_patch_photon");
        mapFill = parse(MapFill.class, props.getProperty("map_fill"), MapFill.NONE);
        mapWind = "true".equalsIgnoreCase(props.getProperty("map_wind", "false").trim());
        mapOpacity = number(props, "map_opacity", 55, 10, 100);
        mapFineDetail = !"false".equalsIgnoreCase(props.getProperty("map_fine_detail", "true").trim());
        mapClouds = "true".equalsIgnoreCase(props.getProperty("map_clouds", "false").trim());
        mapCloudShadows = !"false".equalsIgnoreCase(props.getProperty("map_cloud_shadows", "true").trim());
        cloudQuality = parse(CloudQuality.class, props.getProperty("cloud_quality"), CloudQuality.HIGH);
        cloudShadows = flag(props, "cloud_shadows");
        oceanWaves = parse(OceanWaves.class, props.getProperty("ocean_waves"), OceanWaves.MEDIUM);
        surf = parse(Surf.class, props.getProperty("surf"), Surf.MEDIUM);
        waveFoam = flag(props, "wave_foam");
        riverWakes = flag(props, "river_wakes");
        wavesPlayerScale = flag(props, "waves_player_scale");
        cloudReplacePack = flag(props, "cloud_replace_pack");
        shaderSun = parse(ShaderSunMode.class, props.getProperty("shader_sun"), ShaderSunMode.AUTO);
        cloudDistanceKm = number(props, "cloud_distance_km", 0, 0, 300);
        temperatureColour = number(props, "temperature_colour", 60, 0, 100);
        heatShimmer = flag(props, "heat_shimmer");
        windSlant = flag(props, "wind_slant");
        leafDrift = flag(props, "leaf_drift");
        leafRelease = number(props, "leaf_release", 100, 0, 300);
        calendar = flag(props, "calendar");
        calendarPosition = parse(CalendarPosition.class, props.getProperty("calendar_position"), CalendarPosition.TOP_LEFT);
        colourBlend = parse(ColourBlend.class, props.getProperty("colour_blend"), ColourBlend.WIDE);
        waterBlend = parse(WaterBlend.class, props.getProperty("water_blend"), WaterBlend.SHORT);
        blendLinear = flag(props, "blend_linear");
        smoothTerrain = SmoothTerrain.Mode.of(props.getProperty("smooth_terrain", ""), SmoothTerrain.Mode.OFF);
        SmoothTerrain.mode(smoothTerrain);
        smoothLeaves = flag(props, "smooth_leaves");
        smoothBorders = flag(props, "smooth_borders");
        shortGrass = flag(props, "short_grass");
        shortGrassDensity = number(props, "short_grass_density", 100, 25, 250);
        shortGrassHeight = number(props, "short_grass_height", 100, 40, 200);
        shaggyLeaves = flag(props, "shaggy_leaves");
        shaggyLeavesDensity = number(props, "shaggy_leaves_density", 100, 25, 200);
        foliageDetailDistance = number(props, "foliage_detail_distance", 8, 2, 32);
        try {
            packScale = Math.max(0.5f, Math.min(60f, Float.parseFloat(props.getProperty("pack_scale", "5").trim())));
            packSeaLevel = Integer.parseInt(props.getProperty("pack_sea_level", "63").trim());
        } catch (NumberFormatException e) {
            packScale = 5f;
            packSeaLevel = 63;
        }
        // a file from an older version: add the settings it lacks, at their defaults
        if (!props.keySet().containsAll(snapshot().keySet())) save();
    }

    private static boolean flag(Properties props, String key) {
        return !"false".equalsIgnoreCase(props.getProperty(key, "true").trim());
    }

    private static int number(Properties props, String key, int fallback, int lo, int hi) {
        String raw = props.getProperty(key);
        if (raw == null) return fallback;
        try {
            return clamp(Integer.parseInt(raw.trim()), lo, hi);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String raw, E fallback) {
        if (raw == null) return fallback;
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** Every setting with its current value, as written to the file. */
    private static Properties snapshot() {
        Properties props = new Properties();
        props.setProperty("weather_display", Boolean.toString(weatherDisplay));
        props.setProperty("wind_sounds", Boolean.toString(windSounds));
        props.setProperty("temperature_unit", temperatureUnit.name().toLowerCase(Locale.ROOT));
        props.setProperty("wind_unit", windUnit.name().toLowerCase(Locale.ROOT));
        props.setProperty("wind_arrow", arrowMode.name().toLowerCase(Locale.ROOT));
        props.setProperty("hud_position", hudPosition.name().toLowerCase(Locale.ROOT));
        props.setProperty("hud_scale", Integer.toString(hudScale));
        props.setProperty("hud_background", Integer.toString(hudBackground));
        props.setProperty("hud_thermometer", Boolean.toString(hudThermometer));
        props.setProperty("hud_humidity", Boolean.toString(hudHumidity));
        props.setProperty("hud_gusts", Boolean.toString(hudGusts));
        props.setProperty("body_meter", bodyMeter.name().toLowerCase(Locale.ROOT));
        props.setProperty("body_effects", bodyEffects.name().toLowerCase(Locale.ROOT));
        props.setProperty("body_label", Boolean.toString(bodyLabel));
        props.setProperty("wind_vision", windVision.name().toLowerCase(Locale.ROOT));
        props.setProperty("wind_vision_strength", Integer.toString(windVisionStrength));
        props.setProperty("ambient_sounds", Boolean.toString(ambientSounds));
        props.setProperty("ambient_whistle", Boolean.toString(ambientWhistle));
        props.setProperty("ambient_trees", Integer.toString(ambientTrees));
        props.setProperty("ambient_grass", Integer.toString(ambientGrass));
        props.setProperty("ambient_sand", Integer.toString(ambientSand));
        props.setProperty("ambient_water", Integer.toString(ambientWater));
        props.setProperty("ambient_surf", Integer.toString(ambientSurf));
        props.setProperty("ambient_area_wind", Integer.toString(ambientAreaWind));
        props.setProperty("ambient_max_sources", Integer.toString(ambientMaxSources));
        props.setProperty("ambient_overlap", ambientOverlap.name().toLowerCase(Locale.ROOT));
        props.setProperty("hud_feels_like", Boolean.toString(hudFeelsLike));
        props.setProperty("wind_volume", Integer.toString(windVolume));
        props.setProperty("foliage_volume", Integer.toString(foliageVolume));
        props.setProperty("sand_volume", Integer.toString(sandVolume));
        props.setProperty("gust_swells", Boolean.toString(gustSwells));
        props.setProperty("lightning_flash", Integer.toString(lightningFlash));
        props.setProperty("gentle_flashes", Boolean.toString(gentleFlashes));
        props.setProperty("thunder_volume", Integer.toString(thunderVolume));
        props.setProperty("shader_weather", Boolean.toString(shaderWeather));
        props.setProperty("auto_patch_photon", Boolean.toString(autoPatchPhoton));
        props.setProperty("pack_scale", Float.toString(packScale));
        props.setProperty("pack_sea_level", Integer.toString(packSeaLevel));
        props.setProperty("map_fill", mapFill.name().toLowerCase(Locale.ROOT));
        props.setProperty("map_wind", Boolean.toString(mapWind));
        props.setProperty("map_opacity", Integer.toString(mapOpacity));
        props.setProperty("map_fine_detail", Boolean.toString(mapFineDetail));
        props.setProperty("map_clouds", Boolean.toString(mapClouds));
        props.setProperty("map_cloud_shadows", Boolean.toString(mapCloudShadows));
        props.setProperty("cloud_quality", cloudQuality.name().toLowerCase(Locale.ROOT));
        props.setProperty("cloud_shadows", Boolean.toString(cloudShadows));
        props.setProperty("ocean_waves", oceanWaves.name().toLowerCase(Locale.ROOT));
        props.setProperty("surf", surf.name().toLowerCase(Locale.ROOT));
        props.setProperty("wave_foam", Boolean.toString(waveFoam));
        props.setProperty("river_wakes", Boolean.toString(riverWakes));
        props.setProperty("waves_player_scale", Boolean.toString(wavesPlayerScale));
        props.setProperty("cloud_replace_pack", Boolean.toString(cloudReplacePack));
        props.setProperty("shader_sun", shaderSun.name().toLowerCase(Locale.ROOT));
        props.setProperty("cloud_distance_km", Integer.toString(cloudDistanceKm));
        props.setProperty("temperature_colour", Integer.toString(temperatureColour));
        props.setProperty("heat_shimmer", Boolean.toString(heatShimmer));
        props.setProperty("wind_slant", Boolean.toString(windSlant));
        props.setProperty("leaf_drift", Boolean.toString(leafDrift));
        props.setProperty("leaf_release", Integer.toString(leafRelease));
        props.setProperty("calendar", Boolean.toString(calendar));
        props.setProperty("calendar_position", calendarPosition.name().toLowerCase(Locale.ROOT));
        props.setProperty("colour_blend", colourBlend.name().toLowerCase(Locale.ROOT));
        props.setProperty("water_blend", waterBlend.name().toLowerCase(Locale.ROOT));
        props.setProperty("blend_linear", Boolean.toString(blendLinear));
        props.setProperty("smooth_terrain", smoothTerrain.key());
        props.setProperty("smooth_leaves", Boolean.toString(smoothLeaves));
        props.setProperty("smooth_borders", Boolean.toString(smoothBorders));
        props.setProperty("short_grass", Boolean.toString(shortGrass));
        props.setProperty("short_grass_density", Integer.toString(shortGrassDensity));
        props.setProperty("short_grass_height", Integer.toString(shortGrassHeight));
        props.setProperty("shaggy_leaves", Boolean.toString(shaggyLeaves));
        props.setProperty("shaggy_leaves_density", Integer.toString(shaggyLeavesDensity));
        props.setProperty("foliage_detail_distance", Integer.toString(foliageDetailDistance));
        return props;
    }

    private static void save() {
        Properties props = snapshot();
        Path p = file();
        try {
            Files.createDirectories(p.getParent());
            try (OutputStream out = Files.newOutputStream(p)) {
                props.store(out, "Terrain Diffusion: settings of this game (weather display, wind sounds). "
                        + "temperature_unit: celsius|fahrenheit; wind_unit: kmh|ms|mph|knots|beaufort; wind_arrow: view|north; "
                        + "hud_position: left_of_hotbar|right_of_hotbar|top_left|top_right|bottom_left|bottom_right; "
                        + "hud_scale 50-200, hud_background 0-100, *_volume 0-200 (percent); "
                        + "map_fill: none|temperature|precipitation; map_opacity 10-100 (percent); "
                        + "cloud_quality: low|medium|high|ultra; cloud_distance_km 0 (to the horizon) or 10-300; "
                        + "temperature_colour 0-100 (percent, 0 off); lightning_flash 0-100 (percent, 0 off); thunder_volume 0-200; "
                        + "calendar_position: top_left|top_right; body_meter: off|bar|bar_number; body_effects: full|reduced|off; "
                        + "wind_vision: full|reduced|off; wind_vision_strength 0-150 (percent); "
                        + "ambient_* 0-200 (percent), ambient_max_sources 4-16, ambient_overlap: auto|full|reduced|minimal; "
                        + "colour_blend: off|short|natural|wide|very_wide; water_blend: short|same|off; "
                        + "short_grass_density 25-250, short_grass_height 40-200, shaggy_leaves_density 25-200 (percent); "
                        + "foliage_detail_distance 2-32 (chunks)");
            }
        } catch (IOException e) {
            LOG.warn("Could not write {}", p, e);
        }
    }
}
