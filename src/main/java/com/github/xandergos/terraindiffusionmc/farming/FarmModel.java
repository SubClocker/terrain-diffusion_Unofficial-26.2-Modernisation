package com.github.xandergos.terraindiffusionmc.farming;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Soil quality and crop climate as plain arithmetic: the crop table, the soil table and the growth multiplier. No
 * Minecraft types, so the formulas can be checked outside the game; {@link FarmClimate} gathers the inputs at a block
 * (server thread, cached) and calls this.
 *
 * <p>The growth multiplier {@code m} scales the chance of vanilla's growth roll on each random tick: 1 is vanilla, 0.5
 * half as fast, 2 twice as fast. Average soil (score 0.5) in a perfect climate gives a little more than vanilla.
 *
 * <ul>
 *   <li>Gentle: {@code m = clamp(soilMul·(0.6 + 0.6c), 0.5, 1.5)}, soilMul 0.85..1.15; light frost (down to
 *   {@value #GENTLE_FROST_PAUSE} degC) slows crops to {@value #GENTLE_FROST_M}, only a hard frost pauses them.</li>
 *   <li>Realistic: {@code m = clamp(soilMul·(0.1 + 1.3c), 0.1, 2.0)}, soilMul 0.7..1.3; frost pauses, hard frost sets
 *   growing (not ripe) crops back, heat stresses cool crops.</li>
 * </ul>
 * {@code c} (0..1) is the climate quality: the crop's thermal response to the day's mean temperature (a trapezoid on its
 * cardinal temperatures) times its water supply, times a heat-stress factor on hot afternoons.
 */
public final class FarmModel {
    private FarmModel() {
    }

    // ------------------------------------------------------------------
    // Crops
    // ------------------------------------------------------------------

    /**
     * The crops and their cardinal temperatures for the day's mean (degC): growth starts above {@code base}, is full
     * from {@code optLow} to {@code optHigh} and stops at {@code max}. {@code kill}: the air temperature at and below
     * which a hard frost sets the crop back a stage (Realistic). {@code heat}: the air temperature from which heat
     * stresses it. {@code need}: how much water it needs (0..1). Common agronomy values (Porter and Gawith 1999 for
     * wheat; FAO Ecocrop; extension vegetable tables; ICCO for cocoa).
     */
    public enum Crop {
        WHEAT("wheat", 0, 15, 23, 34, -12, 32, 0.4f),
        POTATO("potato", 5, 14, 21, 29, -2, 30, 0.7f),
        CARROT("carrot", 4, 16, 24, 31, -6, 31, 0.6f),
        BEETROOT("beetroot", 4, 16, 25, 32, -4, 32, 0.5f),
        MELON("melon", 12, 24, 32, 40, 0, 40, 0.5f),
        PUMPKIN("pumpkin", 10, 20, 28, 36, -1, 35, 0.6f),
        /** Needs humid air too; chilling below about 4 degC damages it. Essentially tropical. */
        COCOA("cocoa", 16, 22, 30, 36, 0, 38, 0.9f),
        /** A boreal and temperate shrub: dormant in frost, never killed by it. */
        SWEET_BERRY("sweet_berry", 3, 12, 22, 30, -40, 31, 0.5f),
        TORCHFLOWER("torchflower", 6, 18, 26, 34, -3, 34, 0.5f),
        PITCHER("pitcher", 8, 18, 28, 36, -3, 36, 0.6f),
        /** Any other crop (other mods' crops and stems): a mid-season crop. */
        GENERIC("generic", 5, 15, 25, 33, -3, 33, 0.5f);

        /** Suffix of the language key {@code terrain-diffusion-mc.crop.<key>}. */
        public final String key;
        public final float base, optLow, optHigh, max, kill, heat, need;

        Crop(String key, float base, float optLow, float optHigh, float max, float kill, float heat, float need) {
            this.key = key;
            this.base = base;
            this.optLow = optLow;
            this.optHigh = optHigh;
            this.max = max;
            this.kill = kill;
            this.heat = heat;
            this.need = need;
        }

        /** Thermal response 0..1 to the day's mean temperature: a trapezoid on the cardinal temperatures. */
        public float thermal(float tMean) {
            if (tMean <= base || tMean >= max) return 0f;
            if (tMean < optLow) return (tMean - base) / (optLow - base);
            if (tMean <= optHigh) return 1f;
            return (max - tMean) / (max - optHigh);
        }

        private static final Crop[] VALUES = values();

        public static Crop byOrdinal(int i) {
            return i >= 0 && i < VALUES.length ? VALUES[i] : null;
        }
    }

    /**
     * Where the crop stands: in the open, under a roof only (a shed: milder frost, shade on hot afternoons), or in a
     * closed, lit room (a greenhouse: every crop's ideal temperature, humid and watered), or in a room whose own
     * temperature the indoor temperature knows (its air, not an ideal: a cold barn is cold, a heated or sunny glasshouse
     * warm; watered, frost below 0 degC as in a shed).
     */
    public enum Shelter { OPEN, SHED, GREENHOUSE, INDOOR }

    /** What the HUD says about a crop, worst first. */
    public enum Verdict {
        HARD_FROST("hard_frost"), FROST("frost"), FROST_SLOW("frost_slow"), FROST_RISK("frost_risk"), TOO_HOT("too_hot"), TOO_COLD("too_cold"), TOO_DRY("too_dry"),
        GOOD("good"), FAIR("fair"), SLOW("slow");

        /** Suffix of the language key {@code terrain-diffusion-mc.crop.verdict.<key>}. */
        public final String key;

        Verdict(String key) {
            this.key = key;
        }

        private static final Verdict[] VALUES = values();

        public static Verdict byOrdinal(int i) {
            return i >= 0 && i < VALUES.length ? VALUES[i] : null;
        }
    }

    /**
     * The conditions at a crop.
     *
     * @param tMean      the day's mean air temperature (degC): drives growth
     * @param tAir       the air temperature now (degC, with the day-night swing): frost and heat
     * @param rh         relative humidity (0..1)
     * @param onFarmland whether the crop stands on farmland
     * @param hydrated   farmland moisture above 0 (irrigation or rain)
     * @param hi         the climate's annual P/PET (crops off farmland)
     * @param recentRain rain over the last minutes (0..1, crops off farmland)
     * @param shelter    the shelter over the crop
     */
    public record Conditions(float tMean, float tAir, float rh, boolean onFarmland, boolean hydrated, float hi,
                             float recentRain, Shelter shelter) {
    }

    /**
     * The verdict on a crop.
     *
     * @param m        growth multiplier on vanilla's chance (0: paused)
     * @param verdict  for the HUD
     * @param pause    frost pauses growth now (m = 0)
     * @param damage   a hard frost may set the crop back a stage now (Realistic)
     * @param climate  climate quality c (0..1; 1 when the climate part is off)
     * @param thermal  thermal response (0..1)
     * @param water    water supply (0..1)
     * @param heat     heat stress now
     */
    public record Result(float m, Verdict verdict, boolean pause, boolean damage, float climate, float thermal,
                         float water, boolean heat) {
    }

    /**
     * Greenhouse temperatures: the air under glass is held between these (degC), narrowed to each crop's ideal range
     * ({@link #greenhouseLow}, {@link #greenhouseHigh}), so every crop grows at its best in a greenhouse.
     */
    public static final float GREENHOUSE_LOW = 18f, GREENHOUSE_HIGH = 24f;
    /** Greenhouse air is at least this humid (0..1): enough for cocoa. */
    public static final float GREENHOUSE_RH = 0.75f;
    /** Gentle: frost down to this air temperature (degC) slows crops to {@link #GENTLE_FROST_M}; colder pauses them. */
    public static final float GENTLE_FROST_PAUSE = -8f, GENTLE_FROST_M = 0.25f;
    /** Chance per random tick that a hard frost sets a crop back a stage (Realistic). */
    public static final float FROST_DAMAGE_CHANCE = 0.15f;

    /** Soil multiplier: average soil (0.5) gives exactly 1; poor soil slows crops, it does not cripple them. */
    public static float soilMultiplier(boolean realistic, float soil) {
        return realistic ? 0.70f + 0.60f * soil : 0.85f + 0.30f * soil;
    }

    /**
     * The soil score as the crop feels it: cocoa grows on a log, not in soil (always average); sweet berries are a wild
     * shrub of acid podzols and heaths, so soil matters to them half as much.
     */
    public static float cropSoil(Crop crop, float soil) {
        if (crop == Crop.COCOA) return 0.5f;
        if (crop == Crop.SWEET_BERRY) return 0.5f * (soil + 0.5f);
        return soil;
    }

    /** Lowest greenhouse temperature for a crop: its ideal minimum, within 18..24 degC. */
    public static float greenhouseLow(Crop crop) {
        return clamp(crop.optLow, GREENHOUSE_LOW, GREENHOUSE_HIGH);
    }

    /** Highest greenhouse temperature for a crop: its ideal maximum, at most 24 degC (never below the lowest). */
    public static float greenhouseHigh(Crop crop) {
        return Math.max(greenhouseLow(crop), Math.min(GREENHOUSE_HIGH, crop.optHigh));
    }

    /** Saturation vapour pressure (kPa) over water at t degC (Magnus). */
    static float es(float t) {
        return (float) (0.6112 * Math.exp(17.62 * t / (243.12 + t)));
    }

    /**
     * The growth verdict for a crop.
     *
     * @param realistic Realistic (else Gentle)
     * @param climateOn whether the climate part applies (off when a seasons mod owns crop climate); soil always does
     */
    public static Result evaluate(boolean realistic, boolean climateOn, Crop crop, float soil, Conditions k) {
        float soilMul = soilMultiplier(realistic, cropSoil(crop, soil));
        if (!climateOn) {
            float m = clamp(soilMul, realistic ? 0.1f : 0.5f, realistic ? 2f : 1.5f);
            return new Result(m, verdictOfM(m), false, false, 1f, 1f, 1f, false);
        }
        float tMean = k.tMean(), tAir = k.tAir(), rh = k.rh();
        Shelter sh = k.shelter();
        boolean greenhouse = sh == Shelter.GREENHOUSE;
        if (greenhouse) {
            float lo = greenhouseLow(crop), hi = greenhouseHigh(crop);
            tMean = clamp(tMean, lo, hi);
            tAir = clamp(tAir, lo, hi);
            rh = Math.max(rh, GREENHOUSE_RH);
        } else if (sh == Shelter.SHED) {
            // a roof only softens the cold (less radiative frost) and shades hot afternoons; it never adds heat
            if (tAir < 5f) tAir = Math.min(tAir + 3f, 5f);
            else if (tAir > 25f) tAir = Math.max(25f, tAir - 1.5f);
            if (tMean < crop.optLow) tMean = Math.min(tMean + 1f, crop.optLow);
        }
        boolean frost = tAir <= 0f && !greenhouse;
        boolean pause = frost && (realistic || tAir <= GENTLE_FROST_PAUSE);
        boolean damage = realistic && !greenhouse && tAir <= crop.kill
                && (sh == Shelter.OPEN || tAir <= -6f);
        float t = crop.thermal(tMean);

        // water: wet farmland is watered (irrigation or rain); the air's drying power (VPD) stresses it
        float vpd = es(tAir) * (1f - clamp(rh, 0f, 1f));
        float stress = clamp((vpd - 1.5f) / 2.5f, 0f, 1f);
        float w;
        if (k.onFarmland()) {
            // vanilla already slows crops on dry farmland a lot: only a little more here
            w = k.hydrated() ? 1f - 0.3f * crop.need * stress : 1f - crop.need * (0.2f + 0.3f * stress);
        } else {
            float hi = Float.isNaN(k.hi()) ? 1f : k.hi();
            float soilMoist = greenhouse || sh == Shelter.INDOOR ? 1f   // a greenhouse is watered by its gardener
                    : clamp(0.25f + 0.5f * Math.min(hi, 1.5f) / 1.5f + 0.5f * k.recentRain(), 0f, 1f);
            w = 1f - crop.need * (1f - soilMoist) * (0.6f + 0.4f * stress);
        }
        if (crop == Crop.COCOA) w *= smooth(rh, 0.45f, 0.70f);
        w = Math.max(w, realistic ? 0.15f : 0.7f);

        boolean heat = tAir >= crop.heat && !greenhouse;
        float c = t * w * (heat ? (realistic ? 0.3f : 0.7f) : 1f);
        float m = realistic ? clamp(soilMul * (0.1f + 1.3f * c), 0.1f, 2.0f)
                : clamp(soilMul * (0.6f + 0.6f * c), 0.5f, 1.5f);
        if (pause) m = 0f;
        else if (frost) m = Math.min(m, GENTLE_FROST_M);

        Verdict v;
        if (damage) v = Verdict.HARD_FROST;
        else if (pause) v = Verdict.FROST;
        else if (frost) v = Verdict.FROST_SLOW;
        else if (!greenhouse && (tMean <= 5f || tAir <= 2f) && crop != Crop.SWEET_BERRY
                && tMean < crop.optLow) v = Verdict.FROST_RISK;
        else if (heat || (tMean > crop.optHigh && t < 0.6f)) v = Verdict.TOO_HOT;
        else if (tMean < crop.optLow && t < 0.6f) v = Verdict.TOO_COLD;
        else if (w < 0.75f) v = Verdict.TOO_DRY;
        else v = verdictOfM(m);
        return new Result(m, v, pause, damage, c, t, w, heat);
    }

    private static Verdict verdictOfM(float m) {
        return m >= 1.1f ? Verdict.GOOD : m >= 0.8f ? Verdict.FAIR : Verdict.SLOW;
    }

    // ------------------------------------------------------------------
    // Soil
    // ------------------------------------------------------------------

    /** The five soil classes shown to the player. */
    public enum SoilClass {
        VERY_POOR("very_poor"), POOR("poor"), AVERAGE("average"), FERTILE("fertile"), RICH("rich");

        /** Suffix of the language key {@code terrain-diffusion-mc.soil.<key>}. */
        public final String key;

        SoilClass(String key) {
            this.key = key;
        }

        private static final SoilClass[] VALUES = values();

        public static SoilClass byOrdinal(int i) {
            return i >= 0 && i < VALUES.length ? VALUES[i] : null;
        }
    }

    public static SoilClass soilClass(float score) {
        if (score < 0.2f) return SoilClass.VERY_POOR;
        if (score < 0.4f) return SoilClass.POOR;
        if (score < 0.6f) return SoilClass.AVERAGE;
        if (score < 0.8f) return SoilClass.FERTILE;
        return SoilClass.RICH;
    }

    /** Fresh water beside a field: none, a floodplain, a delta, or an oasis in a dry land. */
    public enum Water { NONE, FLOODPLAIN, DELTA, OASIS }

    /** Soil flags, for the HUD and {@code /td-farming}. */
    public static final int FLAG_FLOODPLAIN = 1, FLAG_DELTA = 2, FLAG_OASIS = 4, FLAG_PERMAFROST = 8, FLAG_SALINE = 16;

    /** Saline biomes: their soil stays poor (at most 0.25) whatever water is near. */
    public static final Set<String> SALINE = Set.of("salt_flats", "saline_steppe", "takyr_clay_pan", "salt_marsh",
            "tidal_mudflats", "gypsum_dunes", "mangrove_forest", "nipa_palm_swamp");

    private static final Map<String, Float> GROUP_BASE = Map.ofEntries(
            Map.entry("MEDITERRANEAN", 0.45f), Map.entry("TEMPERATE_RAINFOREST", 0.40f), Map.entry("STEPPE", 0.70f),
            Map.entry("DESERT", 0.15f), Map.entry("FOREST", 0.45f), Map.entry("PLAINS", 0.70f),
            Map.entry("TUNDRA", 0.10f), Map.entry("SAVANNA", 0.40f), Map.entry("WETLAND", 0.55f),
            Map.entry("POLAR", 0.0f), Map.entry("AZONAL", 0.35f), Map.entry("TRANSITIONAL", 0.40f));

    /** Soil base (0..1) of the mod's biomes by path: the agronomy of the soils each stands for. */
    private static final Map<String, Float> BIOME_BASE = new HashMap<>();

    private static void base(float v, String... paths) {
        for (String p : paths) BIOME_BASE.put(p, v);
    }

    static {
        // rich: black earths (mollisols, chernozem) and fresh alluvium
        base(0.95f, "tallgrass_prairie");
        base(0.90f, "prairie_potholes", "riparian_forest");
        base(0.85f, "mixed_grass_prairie", "bottomland_hardwood_forest");
        base(0.80f, "flooded_grassland", "cold_steppe");
        // fertile
        base(0.75f, "aspen_parkland", "desert_palm_oasis");
        base(0.70f, "shortgrass_prairie", "wet_meadow", "freshwater_marsh", "reed_bed", "oak_savanna");
        base(0.65f, "fen");
        base(0.60f, "shrub_steppe", "flooded_savanna", "alluvial_fan", "basalt_plains", "kipuka_forest", "alder_carr",
                "quaking_aspen_grove");
        // average
        base(0.55f, "temperate_deciduous_forest", "old_growth_beech_forest", "deepwater_swamp", "renosterveld",
                "blue_oak_woodland", "warm_steppe", "palm_grassland", "tussock_sedge_meadow");
        base(0.50f, "mossy_maple_flats", "redwood_rainforest", "old_growth_redwood_grove", "flint_hills_prairie",
                "grassy_gum_woodland", "montane_savanna", "mediterranean_woodland", "geothermal_fields");
        base(0.45f, "monsoon_forest", "bamboo_forest", "hemiboreal_forest", "silver_birch_forest", "giant_sequoia_grove",
                "dehesa", "valdivian_rainforest", "coastal_sage_scrub");
        base(0.40f, "subtropical_evergreen_forest", "perhumid_rainforest", "open_savanna", "wooded_savanna",
                "mopane_woodland", "afroalpine_moorland", "gambel_oak_scrub", "maritime_chaparral", "subalpine_meadow",
                "chalk_cliffs", "lava_tubes");
        // poor
        base(0.35f, "chamise_chaparral", "montane_chaparral", "closed_cone_pine_forest", "thorn_savanna",
                "baobab_savanna", "murundu_savanna", "cloud_forest", "montane_conifer_forest", "alpine_steppe",
                "kobresia_meadow", "oak_barrens", "bofedal", "eucalypt_forest", "mossy_lava_field");
        base(0.30f, "burned_taiga", "boreal_rainforest", "desert_chaparral", "maritime_succulent_scrub",
                "sandhills_prairie", "basalt_scabland", "pinyon_juniper_woodland", "subalpine_forest",
                "larch_stone_pine_forest", "nipa_palm_swamp", "lomas_fog_oasis", "karst_stone_forest",
                "travertine_terraces", "cactus_bajada");
        base(0.25f, "mallee", "kauri_forest", "mountain_hemlock_parkland", "longleaf_pine_flatwoods", "spiny_thicket",
                "mangrove_forest", "succulent_karoo", "saline_steppe", "sea_cliffs", "avalanche_track");
        base(0.20f, "tropical_rainforest", "boreal_forest", "forest_tundra", "heathland", "peat_bog", "fynbos",
                "elfin_cloud_forest", "salt_marsh", "inselbergs", "balancing_rocks", "black_sand_beach",
                "joshua_tree_woodland");
        // very poor
        base(0.15f, "cold_desert", "takyr_clay_pan", "tidal_mudflats", "shrub_tundra", "alpine_tundra",
                "juniper_sand_heath", "kwongan_heath", "bristlecone_pine_woodland", "string_bog");
        base(0.10f, "hot_desert", "coastal_desert", "puna_desert", "lichen_woodland", "black_spruce_muskeg",
                "wet_sedge_tundra", "tussock_tundra", "palsa_mire", "painted_hills", "badlands", "limestone_pavement");
        base(0.05f, "kerangas_heath_forest", "hamada", "high_arctic_tundra", "alpine_fellfield", "slot_canyons",
                "slickrock_domes", "sandy_beach", "shingle_beach", "coastal_dune_field", "alpine_scree");
        base(0.02f, "gypsum_dunes", "rock_glacier", "nunataks");
        base(0.0f, "ice_sheet", "ice_shelf", "pack_ice", "blue_ice_area", "melt_pond_ice_shelf",
                "ridged_multiyear_ice", "polar_desert", "polygon_ground", "dry_valley", "alpine_glacier",
                "debris_covered_glacier", "salt_flats");
        // transitional biomes 163-184: chernozem of the forest-steppe is among the richest soils;
        // vertisols and alluvial terraces fertile; laterite crusts, gibber and gravel pavements poor
        base(0.90f, "forest_steppe");
        base(0.60f, "espinal");
        base(0.55f, "mountain_forest_steppe", "black_clay_thornveld");
        base(0.50f, "thornveld");
        base(0.45f, "larch_burn");
        base(0.40f, "forest_savanna_mosaic");
        base(0.35f, "semi_evergreen_forest", "yatay_palm_grove");
        base(0.30f, "semi_desert_grassland", "moth_killed_birch_woodland", "steppe_pine_bor");
        base(0.25f, "mountain_birch_woodland");
        base(0.20f, "chenopod_shrubland", "desert_steppe", "dry_dipterocarp_woodland");
        base(0.15f, "mesquite_coppice_dunes");
        base(0.10f, "krummholz_treeline", "saxaul_woodland");
        base(0.05f, "dwarf_mountain_pine", "gibber_plain", "bowal_ironstone_grassland");
    }

    /**
     * Soil base of one of the mod's biomes.
     *
     * @param path  the biome's path
     * @param group its group's name ({@code TDBiome.Group}); used for anything not listed
     * @param ocean whether it is a sea biome
     */
    public static float soilBase(String path, String group, boolean ocean) {
        Float v = BIOME_BASE.get(path);
        if (v != null) return v;
        if (ocean) return 0.30f;
        return GROUP_BASE.getOrDefault(group, 0.40f);
    }

    /** Whether a biome path is listed in the soil table (for checks). */
    public static boolean listed(String path) {
        return BIOME_BASE.containsKey(path);
    }

    /**
     * Soil base of a biome not of this mod (vanilla or another mod's), from the annual climate: about 0.15 in deserts,
     * 0.75 in temperate sub-humid climates, 0.4 in the wet tropics and at most 0.15 in the cold.
     *
     * @param tAnn annual mean temperature (degC)
     * @param hi   annual P/PET
     */
    public static float soilBaseFromClimate(float tAnn, float hi) {
        if (Float.isNaN(tAnn) || Float.isNaN(hi)) return 0.5f;
        float base = 0.15f + 0.6f * smooth(hi, 0.25f, 0.6f) * (1f - smooth(hi, 1.6f, 3.0f) * smooth(tAnn, 20f, 25f) * 0.6f)
                - 0.6f * smooth(-tAnn, -2f, 5f);
        return clamp(base, 0f, 1f);
    }

    /** Geology: volcanic ash and loess are fertile, granite and sandstone sandy and acid. */
    public static float provinceModifier(String province) {
        if (province == null) return 0f;
        return switch (province.toUpperCase(Locale.ROOT)) {
            case "VOLCANIC" -> 0.15f;
            case "SOFT_SEDIMENT" -> 0.10f;
            case "LIMESTONE" -> 0.05f;
            case "SANDSTONE", "GRANITE" -> -0.10f;
            default -> 0f;
        };
    }

    /**
     * What fresh water beside a field means for its soil.
     *
     * @param waterNear fresh water within 12 blocks, at most 3 blocks below the field
     * @param lowland   the field is at most 4 blocks above sea level
     * @param path      the biome's path (null: not one of the mod's)
     * @param group     its group (null: not one of the mod's)
     * @param base      the biome's soil base
     * @param hi        annual P/PET (NaN: unknown)
     */
    public static Water water(boolean waterNear, boolean lowland, String path, String group, float base, float hi) {
        if (!waterNear) return Water.NONE;
        if ("DESERT".equals(group) || (base < 0.2f && !Float.isNaN(hi) && hi < 0.3f)) return Water.OASIS;
        if (lowland && ("WETLAND".equals(group) || "reed_bed".equals(path) || "freshwater_marsh".equals(path)
                || "salt_marsh".equals(path))) return Water.DELTA;
        return Water.FLOODPLAIN;
    }

    public static float waterModifier(Water w) {
        return switch (w) {
            case NONE -> 0f;
            case FLOODPLAIN -> 0.25f;
            case DELTA -> 0.30f;
            case OASIS -> 0.40f;
        };
    }

    /** Thin rocky soil on slopes (rise over run): none to 0.25, -0.15 at 0.6, -0.30 from 0.8. */
    public static float slopeModifier(float slope) {
        if (Float.isNaN(slope) || slope <= 0.25f) return 0f;
        if (slope <= 0.6f) return -0.15f * (slope - 0.25f) / 0.35f;
        if (slope >= 0.8f) return -0.30f;
        return -0.15f - 0.15f * (slope - 0.6f) / 0.2f;
    }

    /**
     * The soil score (0..1) of a place.
     *
     * @param base       the biome's soil base
     * @param province   the geological province's name (null: none)
     * @param volcanic   volcanic intensity (-1..1; geothermal above 0.55)
     * @param water      fresh water beside the field
     * @param slope      the ground's slope (rise over run; NaN: unknown)
     * @param permafrost annual mean at the place at or below -2 degC
     * @param saline     a saline biome
     * @param bonus      the bone-meal bonus (0..0.24)
     */
    public static float soilScore(float base, String province, float volcanic, Water water, float slope,
                                  boolean permafrost, boolean saline, float bonus) {
        float geo = provinceModifier(province) + (volcanic > 0.55f ? 0.05f : 0f);
        if (base <= 0.1f) geo *= 0.5f;   // a polar desert does not become average soil
        float s = clamp(base + geo + waterModifier(water) + slopeModifier(slope) + bonus, 0f, 1f);
        if (permafrost) s = Math.min(s, 0.15f);
        if (saline) s = Math.min(s, 0.25f);
        return s;
    }

    // ------------------------------------------------------------------
    // Apples
    // ------------------------------------------------------------------

    /**
     * How apple trees fruit in a climate (oak and dark oak leaves' apple drops are multiplied by this): they need a
     * winter chill, a warm (not scorching) summer long enough to ripen the fruit, and winters that do not kill them.
     *
     * @param tAnn annual mean temperature at the place (degC)
     * @param amp  seasonal half-range (K): coldest month tAnn - amp, warmest tAnn + amp
     */
    public static float appleFactor(boolean realistic, float tAnn, float amp) {
        float q = appleQuality(tAnn, amp);
        return realistic ? 0.1f + 1.9f * q : 0.5f + q;
    }

    /** Apple climate quality 0..1. */
    public static float appleQuality(float tAnn, float amp) {
        float tc = tAnn - amp, tw = tAnn + amp;
        float chill = 1f - smooth(tc, 4f, 13f);
        float summer = smooth(tw, 10f, 16f) * (1f - smooth(tw, 28f, 34f));
        float hardy = smooth(tc, -30f, -22f);
        float season = smooth(tAnn, -3f, 5f);   // the boreal summer is too short to ripen most apples
        return clamp(chill * summer * hardy * season, 0f, 1f);
    }

    // ------------------------------------------------------------------

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    /** Smoothstep from 0 at {@code a} to 1 at {@code b}. */
    static float smooth(float x, float a, float b) {
        float t = clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }
}
