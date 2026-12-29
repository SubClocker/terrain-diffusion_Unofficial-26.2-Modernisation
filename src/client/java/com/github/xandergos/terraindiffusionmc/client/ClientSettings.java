package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.config.OptionsFile;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import com.github.xandergos.terraindiffusionmc.weather.sun.ShaderSunMode;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * This game's own settings for Terrain Diffusion (the weather display and the wind sounds), kept in
 * {@code config/terrain-diffusion-mc-client.properties}.
 */
public final class ClientSettings {
    private static final Logger LOG = LoggerFactory.getLogger(ClientSettings.class);
    private static final String FILE_NAME = "terrain-diffusion-mc-client.properties";
    /** While the file is read: a setter then neither writes it nor has anything drawn anew. */
    private static boolean loading;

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
        LEFT_OF_HOTBAR, RIGHT_OF_HOTBAR, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT
    }

    public enum ArrowMode {
        VIEW, NORTH
    }

    /** The body temperature meter above the hearts. */
    public enum BodyMeter {
        OFF, BAR, BAR_NUMBER
    }

    /** Screen effects of body temperature (#70): accessibility. */
    public enum BodyEffects {
        FULL, REDUCED, OFF
    }

    /** Wind hazard screen effects (#74): blowing rain, snow, sand and dust in unprotected eyes. */
    public enum WindVision {
        FULL, REDUCED, OFF
    }

    /** How far biome colours (grass, leaves, water) blend into each other: the Gaussian sigma in blocks. */
    public enum ColourBlend {
        OFF(0f), SHORT(8f), NATURAL(16f), WIDE(24f), VERY_WIDE(32f);

        public final float sigma;

        ColourBlend(float sigma) {
            this.sigma = sigma;
        }
    }

    /** How far water colour blends: like the land colours, shorter (at most 12 blocks), or not at all. */
    public enum WaterBlend {
        SHORT, SAME, OFF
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
        colourBlendChanged();
    }

    public static WaterBlend waterBlend() {
        return waterBlend;
    }

    public static void setWaterBlend(WaterBlend v) {
        if (v == waterBlend) return;
        waterBlend = v;
        colourBlendChanged();
    }

    public static boolean blendLinear() {
        return blendLinear;
    }

    public static void setBlendLinear(boolean on) {
        if (on == blendLinear) return;
        blendLinear = on;
        colourBlendChanged();
    }

    private static void colourBlendChanged() {
        save();
        if (!loading) com.github.xandergos.terraindiffusionmc.client.tint.TintField.settingsChanged();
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
        save();
        if (!loading) com.github.xandergos.terraindiffusionmc.client.smooth.SmoothDrawing.redraw();
    }

    public static boolean smoothLeaves() {
        return smoothLeaves;
    }

    public static void setSmoothLeaves(boolean on) {
        if (on == smoothLeaves) return;
        smoothLeaves = on;
        save();
        if (!loading) com.github.xandergos.terraindiffusionmc.client.smooth.SmoothDrawing.redraw();
    }

    public static SmoothTerrain.Mode smoothTerrain() {
        return smoothTerrain;
    }

    public static void setSmoothTerrain(SmoothTerrain.Mode mode) {
        if (loading) SmoothTerrain.mode(mode);   // (what the server's option says is not for this game)
        if (loading) smoothTerrain = mode;
        if (mode == smoothTerrain) return;
        smoothTerrain = mode;
        save();
        com.github.xandergos.terraindiffusionmc.client.smooth.SmoothDrawing.mode(mode);
    }

    /** Short grass on ground blocks and shaggy leaves (client/foliage): drawn only; density and height in percent, range in chunks. */
    private static boolean shortGrass = true, shaggyLeaves = true, roofSnow = true;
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

    /** Snow drawn on roofs and paths (client/foliage/SnowCapModel). */
    public static boolean roofSnow() {
        return roofSnow;
    }

    public static void setRoofSnow(boolean on) {
        if (on == roofSnow) return;
        roofSnow = on;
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
        if (!loading) com.github.xandergos.terraindiffusionmc.client.foliage.FoliageDetail.settingsChanged();
    }

    private static WindVision windVision = WindVision.FULL;
    private static int windVisionStrength = 100;

    /** How the positional ambient sounds give way to the AmbientSounds mod where both play (#72). */
    public enum AmbientOverlap {
        AUTO, FULL, REDUCED, MINIMAL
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
    private static int windVolume = 100, foliageVolume = 100, sandVolume = 100, natureVolume = 100;
    private static boolean gustSwells = true;
    private static boolean soundPhysics = true;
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
    /** The settlements the player has discovered, on JourneyMap's maps. */
    private static boolean mapSettlements = true;
    private static boolean mapNames = true;
    /** Whether a line above the hotbar names a settlement the player has just discovered. */
    private static boolean discoveryMessage = true;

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

    /** How the drawn ground sinks below the horizon with distance: not at all, as on the Earth, or more than that. */
    public enum WorldCurve { OFF, REAL, STRONGER }

    /**
     * Whether World Curvature is offered. False: it is not on the settings page, a value in the file is left there unread
     * and counts as Off, and the shaders of Voxy and Distant Horizons stay as they are. After a change, write the wiki's
     * page of all settings again (ConfigOptionsCheck with the argument wiki).
     */
    public static final boolean WORLD_CURVE_OFFERED = false;

    private static WorldCurve worldCurve = WorldCurve.OFF;

    /** How the land beyond the chunks looks in worlds of 1 block = 1 metre: as the ground near the player does (Smooth Terrain), as blocks, or smooth. */
    public enum FarLook { LIKE_SMOOTH_TERRAIN, BLOCKS, SMOOTH }

    private static FarLook farLook = FarLook.LIKE_SMOOTH_TERRAIN;
    /** Whitecaps, wind streaks and surf on the weather's waves. */
    private static boolean waveFoam = true;
    private static boolean wavesPlayerScale = true;
    /** Waves, foam and eddies round what stands in a river, in a patched Photon: up to how far from the eye (blocks) they are drawn. */
    public enum RiverWakes {
        OFF(0), NEAR(28), MEDIUM(37.5f), FAR(56);

        /** They fade out over the last fifth of the way. */
        public final float reach;

        RiverWakes(float reach) {
            this.reach = reach;
        }
    }

    private static RiverWakes riverWakes = RiverWakes.NEAR;
    private static boolean cloudShadows = true;
    /** In a patched Photon, the weather's clouds replace Photon's own while the weather is on. */
    private static boolean cloudReplacePack = true;
    /** Which sun a shader pack's sun, moon and shadow uniforms describe with the climate sun. */
    private static ShaderSunMode shaderSun = ShaderSunMode.AUTO;
    /** How strongly a patched pack's colour follows the air temperature, percent (0 off to 100). */
    private static int temperatureColour = 60;
    /** Heat shimmer over hot ground far off, in a patched pack. */
    private static boolean heatShimmer = true;
    private static boolean farLand = true;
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

    public static WorldCurve worldCurve() {
        return worldCurve;
    }

    public static void setWorldCurve(WorldCurve c) {
        worldCurve = c;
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

    public static RiverWakes riverWakes() {
        return riverWakes;
    }

    public static void setRiverWakes(RiverWakes r) {
        riverWakes = r;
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

    /** The mod's own land beyond the chunks, in worlds of 1 block = 1 metre. */
    public static boolean farLand() {
        return farLand;
    }

    public static void setFarLand(boolean on) {
        farLand = on;
    }

    public static FarLook farLook() {
        return farLook;
    }

    public static void setFarLook(FarLook look) {
        farLook = look;
    }

    /** Whether that land is drawn as blocks now. */
    public static boolean farBlocks() {
        return farLook == FarLook.BLOCKS || farLook == FarLook.LIKE_SMOOTH_TERRAIN && SmoothTerrain.mode() == SmoothTerrain.Mode.OFF;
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

    /** Loudness of wind and running water together, percent (0..200): on top of the volumes of each kind. */
    public static int natureVolume() {
        return natureVolume;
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

    public static void setNatureVolume(int percent) {
        natureVolume = clamp(percent, 0, 200);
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

    /** Whether the mod Sound Physics Remastered, where it is installed, works on this mod's sounds. */
    public static boolean soundPhysics() {
        return soundPhysics;
    }

    public static void setSoundPhysics(boolean on) {
        soundPhysics = on;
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

    /** Whether the map shows the settlements the player has discovered. */
    public static boolean mapNames() {
        return mapNames;
    }

    public static void setMapNames(boolean on) {
        mapNames = on;
        save();
        if (!loading) com.github.xandergos.terraindiffusionmc.client.map.KnownNames.redraw();
    }

    public static boolean mapSettlements() {
        return mapSettlements;
    }

    public static void setMapSettlements(boolean on) {
        mapSettlements = on;
        save();
        if (!loading) com.github.xandergos.terraindiffusionmc.client.map.KnownSettlements.redraw();
    }

    /** Whether a line above the hotbar names a settlement the player has just discovered. */
    public static boolean discoveryMessage() {
        return discoveryMessage;
    }

    public static void setDiscoveryMessage(boolean on) {
        discoveryMessage = on;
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
        String given = System.getProperty("terrain-diffusion.config");   // for tools: the folder
        return (given != null ? Path.of(given) : FabricLoader.getInstance().getConfigDir()).resolve(FILE_NAME);
    }

    /** Reads the file; a first start writes it, a later one adds the settings that are new. */
    public static void load() {
        Path p = file();
        try {
            if (!Files.isRegularFile(p)) {
                OptionsFile.replace(p, "# Terrain Diffusion: the settings of this game. They are changed in the game too: Mod Menu, or the key of" + System.lineSeparator()
                        + "# \"Open Terrain Diffusion settings\" (Options, Controls, Key Binds)." + System.lineSeparator());
            }
            read(OptionsFile.read(p));
        } catch (IOException e) {
            LOG.warn("Could not read {}", p, e);
            return;
        }
        save();   // (what is missing)
    }

    /** Takes over what a file says; what it lacks, or what is no value, becomes the default. */
    static void read(Properties file) {
        loading = true;
        try {
            for (ClientOptions.Entry e : ClientOptions.all()) e.set().accept(e.option().clean(file.getProperty(e.option().key)));
        } finally {
            loading = false;
        }
    }

    /** Every setting with its current value, as written to the file. */
    static Map<String, String> snapshot() {
        Map<String, String> values = new LinkedHashMap<>();
        for (ClientOptions.Entry e : ClientOptions.all()) values.put(e.option().key, e.get().get());
        return values;
    }

    /** Writes what the file lacks and what it says otherwise. */
    private static void save() {
        if (loading) return;
        try {
            Properties old = OptionsFile.read(file());
            Map<String, String> values = snapshot();
            values.entrySet().removeIf(e -> old.containsKey(e.getKey())
                    && ClientOptions.get(e.getKey()).option().same(old.getProperty(e.getKey()), e.getValue()));
            OptionsFile.write(file(), values, key -> List.of("# " + ClientOptions.get(key).option().allowed()));
        } catch (IOException e) {
            LOG.warn("Could not write {}", file(), e);
        }
    }
}
