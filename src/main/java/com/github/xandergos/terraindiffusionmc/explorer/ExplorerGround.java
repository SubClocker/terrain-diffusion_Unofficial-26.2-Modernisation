package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.util.regex.Pattern;

/**
 * "Ground shade" of each biome for the explorer's physical map: the soft, slightly desaturated colour the ground cover
 * of that biome has on a printed physical atlas (dense greens for rainforest, olive for savanna and grassland, sand for
 * desert, khaki for steppe and scrub, grey-green for tundra, grey for bare rock, white for ice). Only a map colour;
 * nothing here touches the world.
 */
final class ExplorerGround {

    private ExplorerGround() {}

    private record Rule(Pattern key, int rgb) {}

    private static Rule r(String re, int rgb) {
        return new Rule(Pattern.compile(re), rgb);
    }

    /** Checked in order against the biome key; the first match wins. */
    private static final Rule[] RULES = {
            // ice and snow
            r("ice_sheet|ice_shelf|pack_ice|blue_ice|multiyear_ice|melt_pond|alpine_glacier", 0xf2f5f7),
            r("debris_covered_glacier|rock_glacier", 0xc4c2bd),
            // bare rock, scree, volcanic ground
            r("nunataks|dry_valley|fellfield|scree|avalanche", 0xbdbab3),
            r("black_sand|basalt|lava_tubes", 0x8c8984),
            r("mossy_lava|kipuka", 0x7f9470),
            r("geothermal|travertine", 0xcfc6b2),
            r("badlands|painted_hills|slot_canyon|slickrock|gibber|balancing_rocks|inselbergs", 0xcfa98a),
            r("karst|limestone_pavement|chalk_cliffs|sea_cliffs", 0xc9c7b9),
            // pale ground: salt, gypsum, sand
            r("salt_flats|gypsum", 0xf0ece2),
            r("beach|dune_field|coppice_dunes", 0xeadfc2),
            r("tidal_mudflats|takyr", 0xc9c0aa),
            r("polygon_ground|polar_desert", 0xd8d7d0),
            r("hot_desert|coastal_desert|hamada", 0xe8dabb),
            r("cold_desert|puna_desert|desert_chaparral", 0xddd1b6),
            r("desert_palm_oasis|lomas_fog_oasis|bofedal", 0xa9b98a),
            r("alluvial_fan|cactus_bajada|joshua_tree", 0xd9c9a2),
            // wetlands (darker greens)
            r("mangrove|nipa_palm|deepwater_swamp|bottomland|alder_carr|riparian", 0x5f8a62),
            r("salt_marsh|seagrass", 0x8fa585),
            r("bog|fen|muskeg|mire|marsh|reed_bed|prairie_potholes|flooded", 0x78977a),
            // tundra
            r("high_arctic", 0xc9cdbd),
            r("wet_sedge_tundra|tussock_tundra|shrub_tundra", 0xaab597),
            r("alpine_tundra|kobresia|afroalpine", 0xb7bb9c),
            r("forest_tundra|lichen_woodland|krummholz|mountain_birch|moth_killed", 0x9caa8a),
            // dense forests
            r("tropical_rainforest|kerangas|dipterocarp|cloud_forest|elfin", 0x4c8650),
            r("perhumid|redwood|valdivian|kauri|sequoia|mossy_maple|hemlock|boreal_rainforest", 0x55875a),
            r("monsoon|semi_evergreen|bamboo|subtropical_evergreen", 0x669a58),
            r("boreal_forest|taiga|subalpine_forest|montane_conifer|larch|black_spruce|stone_pine|dwarf_mountain_pine|bor$", 0x6a9062),
            r("burn", 0x8f9474),
            r("deciduous|beech|hemiboreal|silver_birch|aspen|eucalypt|longleaf|closed_cone|bristlecone", 0x79a060),
            // woodlands, savanna, scrub
            r("mediterranean_woodland|blue_oak|dehesa|pinyon|gambel|oak_barrens|grassy_gum|mopane|yatay|saxaul", 0x9aa86c),
            r("forest_savanna|wooded_savanna|montane_savanna|murundu|baobab", 0xa5b26a),
            r("thorn|spiny|espinal|thornveld|mesquite", 0xbcb67a),
            r("savanna|palm_grassland", 0xbdbf78),
            r("chaparral|sage_scrub|succulent|fynbos|mallee|renosterveld|kwongan|heath", 0xa7aa7a),
            // steppe and grassland
            r("desert_steppe|semi_desert|chenopod|saline_steppe|karoo|scabland|shrub_steppe", 0xd2c99c),
            r("steppe|shortgrass|sandhills", 0xc8c690),
            r("meadow|tussock_sedge", 0xa3bf80),
            r("prairie|parkland|flint_hills|grassland|forest_steppe", 0xb4c483),
    };

    /** Ground shade as 0xRRGGBB. */
    static int groundColor(TDBiome b) {
        return SHADE[b.ordinal()];
    }

    /** True-colour ground of a biome as 0xRRGGBB. */
    static int satColor(TDBiome b) {
        return SEEN[b.ordinal()];
    }

    private static int groundOf(TDBiome b) {
        String k = b.path;
        boolean ice = RULES[0].key.matcher(k).find();
        if (b.ocean && !ice) return 0xe2dcc4;   // a sea biome where the ground is above water: shoals and sand bars
        for (Rule rule : RULES) if (rule.key.matcher(k).find()) return rule.rgb;
        return switch (b.group) {
            case FOREST, TEMPERATE_RAINFOREST -> 0x6f9a5e;
            case MEDITERRANEAN -> 0xa7aa7a;
            case STEPPE -> 0xc8c690;
            case DESERT -> 0xe3d6b8;
            case PLAINS -> 0xb4c483;
            case TUNDRA -> 0xb3b99f;
            case SAVANNA -> 0xbdbf78;
            case WETLAND -> 0x78977a;
            case POLAR -> 0xf2f5f7;
            case AZONAL -> 0xbdbab3;
            case TRANSITIONAL -> 0xb0b88a;
        };
    }

    /**
     * True-colour ground of each ground class, as a satellite sees it (sRGB of Blue Marble and Sentinel-2 true-colour
     * composites: forests far darker and less saturated than on a map, deserts tan, bare rock grey-brown), in the same
     * order as {@link #RULES}. A bare-rock class is tinted by the bedrock province where known.
     */
    private static final int[] SAT = {
            0xe9eef3, 0x8f8b85,
            0x8a857c, 0x3e3b38, 0x4f5a3c, 0xb9ad94, 0xa86f4a, 0xb3ab9a,
            0xeeeae0, 0xd8c39a, 0x7d7564, 0x8c877c, 0xc9a777, 0xa79a80, 0x4f6a35, 0xae9a77,
            0x23361f, 0x4d5a3e, 0x3f4a30,
            0x8e8b7e, 0x6b6a4e, 0x6f6d58, 0x4a5136,
            0x1f3a1a, 0x1f3520, 0x2c4321, 0x1d2e1c, 0x4a4334, 0x34502a,
            0x4f5a33, 0x5f6236, 0x7a7346, 0x74703f, 0x6a6a45,
            0x9c8f62, 0x8f8a58, 0x5f6e3a, 0x7a7a45,
    };
    /** The bare-rock class's colour (tinted by the province). */
    static final int SAT_ROCK = 0x8a857c;

    private static int satOf(TDBiome b) {
        String k = b.path;
        if (b.ocean && !RULES[0].key.matcher(k).find()) return 0xc2b48c;   // shoals and sand bars above water
        for (int i = 0; i < RULES.length && i < SAT.length; i++) if (RULES[i].key.matcher(k).find()) return SAT[i];
        return switch (b.group) {
            case FOREST, TEMPERATE_RAINFOREST -> 0x2c4525;
            case MEDITERRANEAN -> 0x6a6a45;
            case STEPPE -> 0x8f8a58;
            case DESERT -> 0xc4a679;
            case PLAINS -> 0x7a7a45;
            case TUNDRA -> 0x6b6a4e;
            case SAVANNA -> 0x74703f;
            case WETLAND -> 0x3f4a30;
            case POLAR -> 0xe9eef3;
            case AZONAL -> SAT_ROCK;
            case TRANSITIONAL -> 0x6a6c42;
        };
    }

    /** True where the biome's surface is ice (also ice shelves and sea ice, which the physical map paints white). */
    static boolean isIce(TDBiome b) {
        return groundColor(b) == 0xf2f5f7;
    }

    /** Both colours of every biome: a tile of the coarse map asks 36,000 times, and each answer takes up to sixty searches in a name. */
    private static final int[] SHADE = new int[TDBiome.values().length], SEEN = new int[TDBiome.values().length];

    static {
        for (TDBiome b : TDBiome.values()) {
            SHADE[b.ordinal()] = groundOf(b);
            SEEN[b.ordinal()] = satOf(b);
        }
    }
}
