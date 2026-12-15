package com.github.xandergos.terraindiffusionmc.worldgen.soil;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.util.HashMap;
import java.util.Map;

/**
 * The zonal soil of each biome (by its base biome; group default otherwise), the nominal regolith
 * thickness where it differs from the order's, and whether the climate is humid or permafrost.
 */
public final class SoilCatalogue {
    /** One biome's soil setting. */
    public record Entry(SoilOrder order, float zoneMetres, boolean humid, boolean cold, boolean permafrost,
                        boolean mediterranean) {
    }

    private static final Map<String, SoilOrder> BY_PATH = new HashMap<>();
    private static final Map<String, Float> METRES = new HashMap<>();
    private static final Entry[] BY_ID = new Entry[maxId() + 1];

    private static int maxId() {
        int m = 0;
        for (TDBiome b : TDBiome.values()) m = Math.max(m, b.id());
        return m;
    }

    private static void put(SoilOrder o, String... paths) {
        for (String p : paths) BY_PATH.put(p, o);
    }

    static {
        put(SoilOrder.NONE, "ice_sheet", "ice_shelf", "pack_ice", "nunataks", "geothermal_fields", "basalt_plains",
                "lava_tubes", "alluvial_fan", "badlands", "slot_canyons", "karst_stone_forest", "salt_flats", "inselbergs",
                "sandy_beach", "shingle_beach", "sea_cliffs", "alpine_scree", "alpine_glacier", "salt_marsh",
                "mangrove_forest", "nipa_palm_swamp", "sandhills_prairie", "takyr_clay_pan", "blue_ice_area",
                "dry_valley", "travertine_terraces", "mossy_lava_field", "painted_hills", "slickrock_domes",
                "limestone_pavement", "gypsum_dunes", "balancing_rocks", "coastal_dune_field", "black_sand_beach",
                "chalk_cliffs", "rock_glacier", "debris_covered_glacier", "tidal_mudflats", "mesquite_coppice_dunes",
                "deepwater_swamp");
        put(SoilOrder.FERRALSOL, "tropical_rainforest", "bamboo_forest", "palm_grassland", "forest_savanna_mosaic",
                "bowal_ironstone_grassland", "wooded_savanna", "open_savanna", "baobab_savanna", "mopane_woodland",
                "dry_dipterocarp_woodland");
        put(SoilOrder.ACRISOL, "subtropical_evergreen_forest", "monsoon_forest", "longleaf_pine_flatwoods",
                "eucalypt_forest", "semi_evergreen_forest", "grassy_gum_woodland", "kauri_forest", "yatay_palm_grove");
        put(SoilOrder.VERTISOL, "flooded_savanna", "murundu_savanna", "black_clay_thornveld");
        put(SoilOrder.PODZOL, "boreal_forest", "burned_taiga", "lichen_woodland", "hemiboreal_forest", "heathland",
                "juniper_sand_heath", "kwongan_heath", "fynbos", "kerangas_heath_forest", "boreal_rainforest",
                "mountain_hemlock_parkland", "subalpine_forest", "montane_conifer_forest", "larch_stone_pine_forest",
                "dwarf_mountain_pine", "steppe_pine_bor", "oak_barrens", "moth_killed_birch_woodland",
                "mountain_birch_woodland", "silver_birch_forest", "krummholz_treeline");
        put(SoilOrder.CAMBISOL, "temperate_deciduous_forest", "old_growth_beech_forest", "perhumid_rainforest",
                "redwood_rainforest", "valdivian_rainforest", "cloud_forest", "elfin_cloud_forest", "mossy_maple_flats",
                "old_growth_redwood_grove", "giant_sequoia_grove", "quaking_aspen_grove", "oak_savanna", "dehesa",
                "gambel_oak_scrub", "subalpine_meadow", "blue_oak_woodland", "closed_cone_pine_forest",
                "mediterranean_woodland", "renosterveld", "afroalpine_moorland", "montane_savanna", "kobresia_meadow",
                "avalanche_track", "coastal_sage_scrub", "chamise_chaparral", "maritime_chaparral", "montane_chaparral");
        put(SoilOrder.CHERNOZEM, "tallgrass_prairie", "mixed_grass_prairie", "flint_hills_prairie", "forest_steppe",
                "aspen_parkland", "prairie_potholes", "mountain_forest_steppe", "espinal");
        put(SoilOrder.KASTANOZEM, "shortgrass_prairie", "cold_steppe", "warm_steppe", "shrub_steppe", "saline_steppe",
                "alpine_steppe", "thorn_savanna", "spiny_thicket", "thornveld", "pinyon_juniper_woodland");
        put(SoilOrder.CALCISOL, "hot_desert", "cold_desert", "coastal_desert", "puna_desert", "hamada",
                "lomas_fog_oasis", "succulent_karoo", "semi_desert_grassland", "desert_steppe", "chenopod_shrubland",
                "saxaul_woodland", "cactus_bajada", "gibber_plain", "desert_chaparral", "joshua_tree_woodland",
                "maritime_succulent_scrub", "mallee", "polar_desert");
        put(SoilOrder.GLEYSOL, "wet_meadow", "flooded_grassland", "freshwater_marsh", "alder_carr",
                "tussock_sedge_meadow", "reed_bed");
        put(SoilOrder.HISTOSOL, "peat_bog", "string_bog", "fen", "black_spruce_muskeg", "bofedal");
        put(SoilOrder.CRYOSOL, "high_arctic_tundra", "shrub_tundra", "forest_tundra", "wet_sedge_tundra",
                "tussock_tundra", "polygon_ground", "larch_burn", "palsa_mire", "alpine_tundra");
        put(SoilOrder.LEPTOSOL, "alpine_fellfield", "bristlecone_pine_woodland", "basalt_scabland");
        put(SoilOrder.ANDOSOL, "kipuka_forest");
        put(SoilOrder.FLUVISOL, "riparian_forest", "bottomland_hardwood_forest", "desert_palm_oasis");
        // seasonal tropics: thinner mantles than the rainforest
        for (String p : new String[]{"wooded_savanna", "open_savanna", "baobab_savanna", "mopane_woodland",
                "dry_dipterocarp_woodland", "palm_grassland", "forest_savanna_mosaic"}) METRES.put(p, 10f);
        METRES.put("polar_desert", 0.5f);

        for (TDBiome b : TDBiome.values()) {
            TDBiome base = b.base();
            SoilOrder o = BY_PATH.get(base.path);
            if (o == null) o = BY_PATH.get(b.path);
            if (o == null) o = b.ocean ? SoilOrder.NONE : switch (base.group) {
                case FOREST, MEDITERRANEAN, TEMPERATE_RAINFOREST, TRANSITIONAL -> SoilOrder.CAMBISOL;
                case PLAINS -> SoilOrder.CHERNOZEM;
                case STEPPE -> SoilOrder.KASTANOZEM;
                case DESERT -> SoilOrder.CALCISOL;
                case TUNDRA -> SoilOrder.CRYOSOL;
                case SAVANNA -> SoilOrder.FERRALSOL;
                case WETLAND -> SoilOrder.GLEYSOL;
                case POLAR, AZONAL -> SoilOrder.NONE;
            };
            float m = METRES.getOrDefault(base.path, o.zoneMetres);
            boolean humid = !o.arid && o != SoilOrder.CALCISOL && base.group != TDBiome.Group.STEPPE
                    && base.group != TDBiome.Group.DESERT;
            boolean cold = o == SoilOrder.PODZOL || o == SoilOrder.CRYOSOL || o == SoilOrder.HISTOSOL
                    || base.group == TDBiome.Group.TUNDRA;
            boolean perma = o == SoilOrder.CRYOSOL;
            BY_ID[b.id()] = new Entry(o, m, humid, cold, perma, base.group == TDBiome.Group.MEDITERRANEAN);
        }
    }

    private SoilCatalogue() {
    }

    public static Entry of(TDBiome b) {
        return b == null ? null : BY_ID[b.id()];
    }

    public static Entry of(int biomeId) {
        return biomeId >= 0 && biomeId < BY_ID.length ? BY_ID[biomeId] : null;
    }

    /** The entry of a biome by its registry path (the base biome's entry for a variant), or null. */
    public static Entry byPath(String path) {
        return BY_NAME.get(path);
    }

    private static final Map<String, Entry> BY_NAME = new HashMap<>();

    static {
        for (TDBiome b : TDBiome.values()) BY_NAME.put(b.path, BY_ID[b.id()]);
    }
}
