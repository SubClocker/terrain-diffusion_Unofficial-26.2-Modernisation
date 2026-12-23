package com.github.xandergos.terraindiffusionmc.config;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class TerrainDiffusionConfig {
    private static final String FILE_NAME = "terrain-diffusion-mc.properties";
    private static final String RESOURCE_PATH = "/" + FILE_NAME;
    private static final Properties PROPERTIES = new Properties();
    private static final String BUILD_VARIANT = readBuildVariant();
    private static final boolean DEFAULT_OFFLOAD_MODELS = true;
    private static final boolean DEFAULT_VALIDATE_MODEL = true;
    private static final int DEFAULT_EXPLORER_PORT = 19801;
    private static final int DEFAULT_TILE_SIZE = 256;

    static {
        loadDefaults();
        Path configPath = resolveConfigPath();
        if (configPath != null) {
            loadOverrides(configPath);
        }
    }

    // Asked for at every block of a new chunk (each is part of the terrain tiles' key): looked up and parsed once. The
    // properties do not change after the block above.
    private static final int TILE_SIZE = checkedTileSize();
    private static final boolean LANDSCAPE_EVOLUTION = readBoolean("worldgen.landscape_evolution", false);
    private static final boolean BARRIER_ISLANDS = readBoolean("worldgen.barrier_islands", false);

    private TerrainDiffusionConfig() {
    }

    /** Inference device: "cpu", "gpu", or "auto" (try GPU then fall back to CPU). */
    public static String inferenceDevice() {
        String device = readString("inference.device", "gpu");
        // On the CPU build "gpu" is meaningless (no dedicated GPU provider), so treat it as "auto":
        // tries CoreML on macOS, falls back to CPU elsewhere.
        if ("cpu".equals(BUILD_VARIANT)) {
            return "auto";
        }
        return device;
    }

    /** Whether to offload inactive models from VRAM between pipeline stages. */
    public static boolean offloadModels() {
        return readBoolean("inference.offload_models", DEFAULT_OFFLOAD_MODELS);
    }

    /** TCP port for the local terrain explorer HTTP server. */
    public static int explorerPort() {
        return readInt("explorer.port", DEFAULT_EXPLORER_PORT);
    }

    /** Whether to validate SHA-256 for pre-existing local model files before use. */
    public static boolean validateModel() {
        return readBoolean("validate_model", DEFAULT_VALIDATE_MODEL);
    }

    /** Initial coarse-pixel radius for spawn land search (NxN region centered at origin). */
    public static int spawnSearchInitialSize() {
        return readInt("spawn_search.initial_size", 16);
    }

    /** Maximum coarse-pixel region size for spawn land search before giving up. */
    public static int spawnSearchMaxSize() {
        return readInt("spawn_search.max_size", 128);
    }

    /** Whether Terrain Diffusion worlds get regional weather instead of vanilla's world-wide cycle. */
    public static boolean regionalWeather() {
        return readBoolean("weather.regional", true);
    }

    /**
     * Whether Terrain Diffusion worlds with regional weather keep a snowpack (SNOW-17): snow that deepens through a storm,
     * settles and melts from the valleys up. Off: a thin layer where it snows, as vanilla.
     */
    public static boolean snowpack() {
        return readBoolean("weather.snowpack", true);
    }

    /** The most snow layers the snowpack lays on a block (1 to 8; 8 is a full block). */
    public static int snowpackMaxLayers() {
        return Math.max(1, Math.min(8, readInt("weather.snowpack.max_layers", 8)));
    }

    /**
     * Whether planet worlds run the whole-planet general circulation model (a SPEEDY-type spectral GCM on a background
     * thread) that steers and rains on the regional weather; endless worlds are unaffected.
     */
    public static boolean planetGcm() {
        return readBoolean("weather.planet_gcm", true);
    }

    /**
     * Whether new chunks of worlds made since decor version 1 get ground decorations (pebbles, rocks,
     * boulders, sticks, pinecones, shells, driftwood, bones). Worlds made before never get them.
     */
    public static boolean groundDecorations() {
        return readBoolean("worldgen.ground_decorations", true);
    }

    /**
     * Whether new chunks get forest-fire scars (stands of dead, charred trunks in fire-prone forests). Off by default.
     */
    public static boolean forestFires() {
        return readBoolean("worldgen.forest_fires", false);
    }

    /**
     * Whether the native ground gets the landscape-evolution pass (valleys graded by river incision,
     * walls cut back to the rock's critical slope; a port of Tadpole and Landlab). Off by default.
     */
    public static boolean landscapeEvolution() {
        return LANDSCAPE_EVOLUTION;
    }

    /**
     * Whether sandy coasts are reshaped by waves (smooth bays, spits, cuspate forelands; see the coastline
     * evolution pass of the pipeline). Off by default.
     */
    public static boolean coastlineEvolution() {
        return readBoolean("worldgen.coastline_evolution", false);
    }

    /**
     * Whether gentle, wave-dominated sandy coasts get barrier islands with lagoons, marsh and tidal inlets (after
     * the BRIE model; see the barrier pass of the pipeline).
     */
    public static boolean barrierIslands() {
        return BARRIER_ISLANDS;
    }

    /**
     * Whether new chunks get hoodoos (thin rock spires in dry, eroded country). Off by default.
     */
    public static boolean hoodoos() {
        return readBoolean("worldgen.hoodoos", false);
    }

    /**
     * Whether the crescentic desert dunes come from Werner's (1995) sand-slab cellular model (self-organised barchans
     * and transverse ridges, grown once on periodic templates) instead of the drawn dune shapes. Off by default.
     */
    public static boolean wernerDunes() {
        return readBoolean("worldgen.werner_dunes", DEFAULT_WERNER_DUNES);
    }

    /** Default of {@code worldgen.werner_dunes}. */
    public static final boolean DEFAULT_WERNER_DUNES = false;

    /**
     * Whether the ground between the terrain model's 30 m pixels is shaped by soil creep, running water and the beds
     * and joints of the rock (see {@code pipeline.HillRelief}; scale 3 and up) instead of drawn gullies and noise.
     */
    public static boolean hillRelief() {
        return readBoolean("worldgen.hill_relief", true);
    }

    /**
     * Whether scree and talus lie where rockfall from the cliffs lands (sources, energy-line runout, fall sorting and a
     * talus wedge at the cliff foot; see {@code pipeline.Talus}) instead of on every slope of 35-43 degrees.
     */
    public static boolean talus() {
        return readBoolean("worldgen.talus", true);
    }

    /**
     * Whether cold ground gets patterned ground: sorted circles, labyrinths, islands and stripes (Kessler and Werner
     * 2003) and ice-wedge polygons (Plug and Werner 2002) drawn in its surface blocks, from model-grown templates.
     */
    public static boolean patternedGround() {
        return readBoolean("worldgen.patterned_ground", true);
    }

    /**
     * Whether peat bogs get raised-bog domes (Ingram 1982) and their pool, hummock and string patterns (Rietkerk et
     * al. 2004, Eppinga et al. 2009, Swanson and Grigal 1988) in place of the noise pools.
     */
    public static boolean peatBogs() {
        return readBoolean("worldgen.peat_bogs", true);
    }

    /**
     * Whether rivers of 40 m^3/s and more build land at their mouths: a delta grown by the river's sand against the
     * waves and the tide of that coast ({@code pipeline.RiverDeltas}).
     */
    public static boolean riverDeltas() {
        return readBoolean("worldgen.river_deltas", true);
    }

    /**
     * (Only where {@link #riverDeltas} is off.) Whether large rivers reaching the sea grow a delta by a reduced-complexity parcel model after
     * pyDeltaRCM (Liang et al. 2015; Moodie et al. 2021): distributaries, mouth bars and lobes, bird-foot
     * in sheltered seas and lobate where waves reach. False keeps the simpler two- or three-arm delta.
     */
    public static boolean riverDeltasRcm() {
        return readBoolean("worldgen.river_deltas_rcm", true);
    }

    /**
     * Whether meandering rivers (wide, gentle, single-channel reaches) get a meander belt grown by a
     * migration model after meanderpy (Howard and Knutson 1984; Sylvester et al. 2019), with oxbow
     * lakes where loops were cut off. False keeps the previous planform. Applies to chunks generated
     * from now on (relief version 7 worlds).
     */
    public static boolean riverMeanders() {
        return readBoolean("worldgen.river_meanders", true);
    }

    /**
     * Whether worlds created from now on get the experimental, unfinished rivers v5 (terrain version
     * 5). Worlds keep the version they were created with whatever this says.
     */
    public static boolean experimentalRiversV5() {
        return readSwitch("worldgen.experimental_rivers_v5", false);
    }

    /**
     * Experimental: the relief below the terrain models' 30 m pixel comes from the models themselves, run once
     * more with one pixel per block, instead of from the rule-based fine relief (scales 4 and up; many more
     * model runs per tile). 0 = off (default); 1 = {@code on}: replaces the rule-based fine relief and the
     * drainage gullies; 2 = {@code gullies}: replaces the fine relief and keeps the drainage gullies.
     */
    public static int experimentalModelDetail() {
        String v = readString("worldgen.experimental_model_detail", "off");
        if (v == null) return 0;
        return switch (v.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "on", "true", "yes", "1" -> 1;
            case "gullies", "2" -> 2;
            default -> 0;
        };
    }

    /** Whether rooms get their own temperature (indoor temperature: insulation, heat sources, thermal mass). */
    public static boolean indoorEnabled() {
        return readBoolean("indoor.enabled", true);
    }

    /** Largest room (air blocks) the indoor temperature measures; bigger spaces count as outdoors. 256..8192. */
    public static int indoorMaxRoomBlocks() {
        return Math.max(256, Math.min(8192, readInt("indoor.max_room_blocks", 2048)));
    }

    /** Whether players and animals in a room warm it. */
    public static boolean indoorEntities() {
        return readBoolean("indoor.entities", true);
    }

    /** Whether ice, snow and wet blocks cooling a warm room are used up (melt, dry out); false: they cool forever. */
    public static boolean indoorMelting() {
        return readBoolean("indoor.melting", true);
    }

    /** Whether blue ice melts in a warm room (very slowly); false: it never does (a late-game cooler). */
    public static boolean indoorBlueIceMelts() {
        return readBoolean("indoor.blue_ice_melts", true);
    }

    /** Multiplies the energy every cooling block takes up before it melts or dries out. 0.01..100. */
    public static double indoorMeltScale() {
        double v = readDouble("indoor.melt_scale", 1.0);
        return Double.isNaN(v) ? 1.0 : Math.max(0.01, Math.min(100.0, v));
    }

    /** Whether players have a body temperature (felt temperature, clothing, core temperature; the meter above the hearts). */
    public static boolean bodyEnabled() {
        return readBoolean("body.enabled", true);
    }

    /** Physiological seconds per real second of the body (1..72): 6 makes a blizzard dangerous in minutes, not instantly. */
    public static double bodyTimeScale() {
        return clamp(readDouble("body.time_scale", 6), 1, 72);
    }

    /** Insulation of the clothes worn under armour, clo (0..1.5). */
    public static double bodyBaseClo() {
        return clamp(readDouble("body.base_clo", 0.5), 0, 1.5);
    }

    /** How far heat sources (fires, lava, furnaces) are looked for around a player, blocks (2..16). */
    public static int bodyRadius() {
        return Math.max(2, Math.min(16, readInt("body.radius", 8)));
    }

    /** Air temperature of the Nether and of the End for the body, degC. */
    public static double bodyNetherAirC() {
        return readDouble("body.nether_air_c", 38);
    }

    public static double bodyEndAirC() {
        return readDouble("body.end_air_c", 5);
    }

    /** Air temperature for the body in other dimensions (modded, or the overworld without the weather), degC. */
    public static double bodyOtherAirC() {
        return readDouble("body.other_air_c", 20);
    }

    /** What body temperature does to players (#70): penalties and damage, visuals only, or nothing. */
    public enum BodyEffectsMode { OFF, VISUAL, ON }

    /** {@code body.effects = on | visual | off} (also true/false). */
    public static BodyEffectsMode bodyEffects() {
        String v = readString("body.effects", "on");
        return switch (v) {
            case "off", "false", "none" -> BodyEffectsMode.OFF;
            case "visual", "visuals", "visual_only" -> BodyEffectsMode.VISUAL;
            default -> BodyEffectsMode.ON;
        };
    }

    /** Scales the movement/attack/mining penalties, slower healing and the hunger of the body effects (0..2). */
    public static double bodyEffectsStrength() {
        return clamp(readDouble("body.effects_strength", 1.0), 0, 2);
    }

    /** Damage at the critical stages (below 30 and above 41 degC); difficulty sets the rate. */
    public static boolean bodyDamage() {
        return readBoolean("body.damage", true);
    }

    /** Refuse sleep at severe hypothermia or heat stroke, and wake critical sleepers. */
    public static boolean bodySleepBlock() {
        return readBoolean("body.sleep_block", true);
    }

    /** {@code on/true/yes} as true, {@code off/false/no} as false, anything else the default. */
    private static boolean readSwitch(String key, boolean def) {
        String v = readString(key, def ? "on" : "off");
        if (v == null) return def;
        return switch (v.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "on", "true", "yes", "1" -> true;
            case "off", "false", "no", "0" -> false;
            default -> def;
        };
    }

    /** Wind hazards (#74): strong wind slows players walking into it and pushes them (and the boats they steer). */
    public static boolean windMovement() {
        return readSwitch("wind_hazards.movement", true);
    }

    /** Scales every wind hazard movement (0..2; 1 as designed). */
    public static double windMovementStrength() {
        return clamp(readDouble("wind_hazards.movement_strength", 1.0), 0, 2);
    }

    /** Mobs (and unridden boats) drift in storms near players. */
    public static boolean windMobs() {
        return readSwitch("wind_hazards.mobs", true);
    }

    /** Dropped items blow about in gales (off by default). */
    public static boolean windItems() {
        return readSwitch("wind_hazards.items", false);
    }

    /** Crosswind drift while gliding with an elytra. */
    public static boolean windElytra() {
        return readSwitch("wind_hazards.elytra", true);
    }

    /** How strongly river currents carry what is in them (0..2; 1: at the water's own speed, 0 off). */
    public static float riverCurrent() {
        return (float) clamp(readDouble("water.current_strength", 1.0), 0, 2);
    }

    /** How strongly breaking waves, their backwash and the current along the beach move swimmers (0..2; 0 off). */
    public static float surfPush() {
        return (float) clamp(readDouble("water.surf_push", 1.0), 0, 2);
    }

    private static double clamp(double v, double lo, double hi) {
        return Double.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
    }

    /** Region side length in blocks. Must be a positive power of 2 (128, 256, 512, ...). */
    public static int tileSize() {
        // a planet's half circumference is 2^13 * 81 * scale blocks: larger tiles would straddle its seam
        if (TILE_SIZE > 8192 && com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()) return 8192;
        return TILE_SIZE;
    }

    private static int checkedTileSize() {
        int configuredTileSize = readInt("tile_size", DEFAULT_TILE_SIZE);
        if (configuredTileSize <= 0 || !isPowerOfTwo(configuredTileSize)) {
            System.err.println("Invalid tile_size: " + configuredTileSize + ", using default " + DEFAULT_TILE_SIZE);
            return DEFAULT_TILE_SIZE;
        }
        return configuredTileSize;
    }

    private static void loadDefaults() {
        boolean loadedFromResource = false;
        try (InputStream in = TerrainDiffusionConfig.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in != null) {
                PROPERTIES.load(in);
                loadedFromResource = true;
            }
        } catch (IOException e) {
            System.err.println("Failed to load default config from resource: " + e.getMessage());
        }

        if (!loadedFromResource) {
            PROPERTIES.setProperty("inference.device", "gpu");
            PROPERTIES.setProperty("validate_model", String.valueOf(DEFAULT_VALIDATE_MODEL));
            PROPERTIES.setProperty("tile_size", String.valueOf(DEFAULT_TILE_SIZE));
        }
    }

    /** Every option and its value, in the order of their names. */
    public static java.util.SortedMap<String, String> all() {
        java.util.SortedMap<String, String> m = new java.util.TreeMap<>();
        for (String k : PROPERTIES.stringPropertyNames()) m.put(k, PROPERTIES.getProperty(k).trim());
        return m;
    }

    public static String readString(String key, String defaultValue) {
        String value = PROPERTIES.getProperty(key);
        return value != null ? value.trim().toLowerCase() : defaultValue;
    }

    private static Path resolveConfigPath() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        } catch (RuntimeException e) {
            System.err.println("Fabric Loader config directory unavailable: " + e.getMessage());
            return null;
        }
    }

    private static void loadOverrides(Path configPath) {
        try {
            Files.createDirectories(configPath.getParent());
            if (Files.exists(configPath)) {
                try (InputStream in = Files.newInputStream(configPath)) {
                    Properties overrides = new Properties();
                    overrides.load(in);
                    PROPERTIES.putAll(overrides);
                    appendMissing(configPath, overrides);
                }
            } else {
                writeConfig(configPath);
            }
        } catch (IOException e) {
            System.err.println("Failed to read config file: " + e.getMessage());
        }
    }

    /**
     * Adds to the player's file every option of the default file it lacks (with its comment and
     * default value), so the file always lists every option; values already set are never touched.
     */
    private static void appendMissing(Path configPath, Properties present) {
        java.util.List<String> lines;
        try (InputStream in = TerrainDiffusionConfig.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) return;
            lines = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1).lines().toList();
        } catch (IOException e) {
            return;
        }
        StringBuilder add = new StringBuilder();
        java.util.List<String> comment = new java.util.ArrayList<>();
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) {
                comment.clear();
            } else if (t.startsWith("#") || t.startsWith("!")) {
                comment.add(line);
            } else {
                int eq = t.indexOf('=');
                String key = (eq >= 0 ? t.substring(0, eq) : t).trim();
                if (!present.containsKey(key)) {
                    add.append(System.lineSeparator());
                    for (String c : comment) add.append(c).append(System.lineSeparator());
                    add.append(line).append(System.lineSeparator());
                }
                comment.clear();
            }
        }
        if (add.isEmpty()) return;
        try {
            Files.writeString(configPath, add, java.nio.charset.StandardCharsets.ISO_8859_1,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("Failed to add new options to config file: " + e.getMessage());
        }
    }

    private static void writeConfig(Path configPath) {
        try (InputStream defaultConfigInputStream = TerrainDiffusionConfig.class.getResourceAsStream(RESOURCE_PATH)) {
            if (defaultConfigInputStream != null) {
                Files.copy(defaultConfigInputStream, configPath);
                return;
            }
            System.err.println("Default config resource not found: " + RESOURCE_PATH);
        } catch (IOException e) {
            System.err.println("Failed to copy default config resource: " + e.getMessage());
        }
    }

    /** Sets an option for this game and in the player's file: its line is replaced, everything else stays as it is. */
    public static void set(String key, String value) {
        PROPERTIES.setProperty(key, value);
        Path path = resolveConfigPath();
        if (path == null) return;
        try {
            java.util.List<String> lines = new java.util.ArrayList<>(Files.exists(path)
                    ? Files.readAllLines(path, java.nio.charset.StandardCharsets.ISO_8859_1) : java.util.List.of());
            boolean found = false;
            for (int i = 0; i < lines.size(); i++) {
                String t = lines.get(i).trim();
                int eq = t.indexOf('=');
                if (eq > 0 && !t.startsWith("#") && !t.startsWith("!") && t.substring(0, eq).trim().equals(key)) {
                    lines.set(i, key + "=" + value);
                    found = true;
                }
            }
            if (!found) lines.add(key + "=" + value);
            Files.write(path, lines, java.nio.charset.StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            System.err.println("Failed to save option " + key + ": " + e.getMessage());
        }
    }

    public static boolean readBoolean(String key, boolean defaultValue) {
        String value = PROPERTIES.getProperty(key);
        return value != null ? Boolean.parseBoolean(value.trim()) : defaultValue;
    }

    public static double readDouble(String key, double defaultValue) {
        String value = PROPERTIES.getProperty(key);
        if (value == null) return defaultValue;
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static int readInt(String key, int defaultValue) {
        String value = PROPERTIES.getProperty(key);
        if (value == null) return defaultValue;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            System.err.println("Invalid int for " + key + ": " + value + ", using default " + defaultValue);
            return defaultValue;
        }
    }

    private static boolean isPowerOfTwo(int value) {
        return (value & (value - 1)) == 0;
    }

    private static String readBuildVariant() {
        try (InputStream in = TerrainDiffusionConfig.class.getResourceAsStream("/build-variant.properties")) {
            if (in == null) return "unknown";
            Properties props = new Properties();
            props.load(in);
            return props.getProperty("build.variant", "unknown");
        } catch (IOException e) {
            return "unknown";
        }
    }


    /**
     * Planet worlds: glacial character in cold mountain ranges (broad troughs between sharp ridges). On by default.
     */
    public static boolean glacialLandforms() {
        return readBoolean("worldgen.glacial_landforms", true);
    }

    /**
     * Glacial deposits where the reconstructed last-glacial ice was: end, lateral and recessional moraines,
     * drumlins, hummocky moraine and kettles, erratic boulders. On by default.
     */
    public static boolean glacialDeposits() {
        return readBoolean("worldgen.glacial_deposits", true);
    }

    /**
     * Planet worlds: mountain ranges, plateaus and the sea floor from simulated plate motions and the erosion of
     * what they raise, instead of placed by the coasts. Read when a planet world is created; it keeps its choice. On
     * by default.
     */
    public static boolean planetTectonics() {
        return readBoolean("worldgen.planet_tectonics", true);
    }
}
