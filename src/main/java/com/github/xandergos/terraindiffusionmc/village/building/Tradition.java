package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

/**
 * The building tradition of a settlement, chosen by climate. Most come from the ring of the Black Sea, which holds
 * one for nearly every temperate climate; climates that have nothing of the kind there keep a real tradition of
 * their own. One settlement builds in one tradition; wealth, age, plot and trade make its houses differ.
 */
public enum Tradition {
    /** Wet, mild, wooded hills (Rize, Trabzon, Adjara): lattice-infill upper floor on whitewashed stone, granaries on posts. */
    WET_HILLS,
    /** Warm coast (Nessebar, Sozopol, Sinop): rubble ground floor with courses of brick, dark weatherboard above, jetties, dense. */
    COAST,
    /** Inland with drier summers (Safranbolu, Amasya, Kastamonu): plastered or brick-filled timber frame, bays, courtyards. */
    INLAND,
    /** High pastures and snowy mountains (yayla, Svaneti): log and board on stone, shingle roofs, stone tower houses. */
    HIGHLAND,
    /** Northern steppe (Ukraine, Dobruja, Danube delta): long whitewashed clay houses, reed-like hipped roofs, blue trim. */
    STEPPE,
    /** Taiga, subarctic lowland and cold coasts: log and stave houses, deep eaves, small windows, storehouse on posts, turf or board roofs. */
    BOREAL,
    /** Hot and dry: mud-brick courtyard houses, parapets, roof terraces, few outer openings. */
    DESERT,
    /** Seasonally dry tropics: walled compounds of earthen houses, some round, with thatch-like roofs. */
    SAVANNA,
    /** Wet tropics: timber and bamboo houses on stilts, verandas, steep wide roofs. */
    TROPICS,
    /** Cold, treeless coasts (Iceland, Greenland, the Faroes, Finnmark): turf farms with rows of boarded gables, painted wooden harbour houses, boat and drying sheds. */
    NORTH_COAST;

    /**
     * @param tAnn      annual mean temperature (degC)
     * @param warmMonth mean of the warmest month (degC)
     * @param hi        moisture index P/PET
     * @param coast     the settlement stands on the sea
     */
    public static Tradition of(TDBiome biome, float tAnn, float warmMonth, float hi, boolean coast) {
        TDBiome.Group g = biome == null ? TDBiome.Group.PLAINS : biome.base().group;
        String path = biome == null ? "" : biome.path;
        float coldMonth = 2f * tAnn - warmMonth;
        if (g == TDBiome.Group.SAVANNA && !path.contains("afroalpine")) return SAVANNA;
        if (tAnn > 20.5f) return hi > 0.85f ? TROPICS : hi > 0.35f ? SAVANNA : DESERT;
        if (hi < 0.32f && tAnn > 12f || g == TDBiome.Group.DESERT && tAnn > 8f) return DESERT;
        boolean mountain = path.contains("alpine") || path.contains("montane") || path.contains("mountain")
                || path.contains("larch_stone_pine") || path.contains("krummholz") || path.contains("kobresia")
                || path.contains("puna") || path.contains("bofedal");
        if (mountain && tAnn < 8.5f) return HIGHLAND;
        boolean grass = g == TDBiome.Group.STEPPE || path.contains("steppe") || path.contains("prairie") || path.contains("reed");
        boolean taiga = path.contains("boreal") || path.contains("taiga") || path.contains("muskeg") || path.contains("lichen_woodland")
                || path.contains("birch_woodland") || path.contains("palsa") || path.contains("string_bog") || g == TDBiome.Group.TUNDRA;
        // the far north and cold wet coasts (cool summers): log and stave; dry cold grassland stays steppe
        boolean bare = g == TDBiome.Group.TUNDRA || g != TDBiome.Group.FOREST && !path.contains("boreal") && !path.contains("taiga") && !path.contains("woodland") && warmMonth < 13f;
        if (coast && bare && tAnn < 7f) return NORTH_COAST;
        if (taiga && tAnn < 7f || warmMonth < 11f) return BOREAL;
        if (!grass && (tAnn < 3.2f || tAnn < 7f && warmMonth < 15f)) return BOREAL;
        if (grass && tAnn < 14f && !(coast && tAnn > 11f)) return STEPPE;
        if (coast && coldMonth > -3f && tAnn > 8f) return COAST;
        if (hi > 1.15f && coldMonth > -4f) return WET_HILLS;
        if (hi < 0.55f && tAnn < 11f) return STEPPE;
        return INLAND;
    }

    /** Tradition of a plain palette without a climate behind it (tests, older callers). */
    static Tradition ofPalette(String wood, String stone, boolean arid, boolean cold) {
        if (arid && (stone.equals("mud_bricks") || stone.equals("sandstone"))) return wood.equals("acacia") && stone.equals("mud_bricks") ? SAVANNA : DESERT;
        if (wood.equals("jungle") || wood.equals("mangrove") || wood.equals("bamboo")) return TROPICS;
        if (arid) return STEPPE;
        if (cold) return BOREAL;
        return INLAND;
    }
}
