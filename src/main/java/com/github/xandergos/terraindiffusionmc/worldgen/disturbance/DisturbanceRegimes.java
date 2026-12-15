package com.github.xandergos.terraindiffusionmc.worldgen.disturbance;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.util.HashMap;
import java.util.Map;

/**
 * Disturbance regime of each biome (the climate reaches decoration only through the biome id of the tile).
 * Values from fire-regime and disturbance literature; FRI is the mean number of years between fires at a point.
 *
 * <ul>
 *   <li>{@code aval}: avalanche-path potential (deep wind-loaded snowpack on forested mountain slopes), 0..1</li>
 *   <li>{@code fri}: fire return interval in years (infinite: no fire that leaves a visible pattern). Regimes
 *   under {@link DisturbanceField#FRI_MIN} years are a continuous surface-fire state (open understory) rather
 *   than single fires.</li>
 *   <li>{@code sev}: probability that a fire is stand-replacing (crown fire) rather than a surface fire</li>
 *   <li>{@code profile}: fire sizes (0 large, 1 medium, 2 small: shares of area burned per size class)</li>
 *   <li>{@code wind}: windthrow susceptibility, {@code slide}: shallow-landslide susceptibility, 0..1</li>
 *   <li>{@code cohort}: configured trees of the young post-fire cohort (existing ones)</li>
 *   <li>{@code biomeGround}: the biome is itself a burn ({@code burned_taiga}, {@code larch_burn}): its ground and
 *   plants are left to the biome</li>
 * </ul>
 * Shrubland fires (chaparral, fynbos, kwongan, mallee) are left out of version 1: they leave no tree pattern and
 * are untested. {@code avalanche_track} has an explicit empty regime (it is itself a biome-sized avalanche path).
 */
public final class DisturbanceRegimes {
    public record Regime(float aval, float fri, float sev, int profile, float wind, float slide,
                         String[] cohort, String[] shrubs, boolean biomeGround, boolean wet) {
        public float rate() {
            return Float.isInfinite(fri) ? 0f : 1f / fri;
        }
    }

    static final float INF = Float.POSITIVE_INFINITY;
    private static final String[] BOREAL = {"aspen", "birch", "pine", "black_spruce"};
    private static final String[] NORTH_SHRUBS = {"shrub_willow", "shrub_dwarf_birch", "shrub_hazel"};
    private static final String[] TEMP_SHRUBS = {"shrub_hazel", "shrub_willow"};
    private static final Regime[] BY_ID = new Regime[TDBiome.count() + 1];

    static {
        Map<String, Regime> m = new HashMap<>();
        Regime boreal = new Regime(0.4f, 100, 0.9f, 0, 0.5f, 0.2f, BOREAL, NORTH_SHRUBS, false, false);
        m.put("boreal_forest", boreal);
        m.put("lichen_woodland", new Regime(0.4f, 100, 0.85f, 0, 0.5f, 0.2f, BOREAL, NORTH_SHRUBS, false, false));
        m.put("black_spruce_muskeg", new Regime(0.3f, 120, 0.9f, 0, 0.5f, 0.1f, new String[]{"black_spruce", "birch"}, NORTH_SHRUBS, false, true));
        m.put("burned_taiga", new Regime(0.3f, 60, 0.9f, 0, 0.4f, 0.2f, BOREAL, NORTH_SHRUBS, true, false));
        m.put("larch_burn", new Regime(0.3f, 60, 0.9f, 0, 0.4f, 0.2f, new String[]{"birch", "aspen"}, NORTH_SHRUBS, true, false));
        m.put("forest_tundra", new Regime(0.2f, 250, 0.9f, 0, 0.3f, 0.1f, new String[]{"black_spruce", "birch"}, NORTH_SHRUBS, false, false));
        m.put("subalpine_forest", new Regime(1.0f, 200, 0.9f, 0, 0.6f, 0.3f, new String[]{"pine", "aspen"}, NORTH_SHRUBS, false, false));
        m.put("larch_stone_pine_forest", new Regime(1.0f, 250, 0.9f, 0, 0.6f, 0.3f, new String[]{"pine", "birch"}, NORTH_SHRUBS, false, false));
        m.put("mountain_hemlock_parkland", new Regime(1.0f, 500, 0.8f, 1, 0.8f, 0.7f, new String[]{"alder", "hemlock"}, NORTH_SHRUBS, false, true));
        m.put("boreal_rainforest", new Regime(0.8f, 500, 0.8f, 1, 0.8f, 0.7f, new String[]{"alder", "hemlock", "sitka_spruce"}, NORTH_SHRUBS, false, true));
        m.put("hemiboreal_forest", new Regime(0.3f, 200, 0.5f, 1, 0.6f, 0.2f, new String[]{"birch", "aspen", "pine"}, TEMP_SHRUBS, false, false));
        m.put("silver_birch_forest", new Regime(0.3f, 200, 0.5f, 1, 0.6f, 0.2f, new String[]{"birch", "aspen"}, TEMP_SHRUBS, false, false));
        Regime treeline = new Regime(0.8f, INF, 0, 0, 0.3f, 0.2f, new String[]{"birch"}, NORTH_SHRUBS, false, false);
        for (String b : new String[]{"mountain_birch_woodland", "moth_killed_birch_woodland", "krummholz_treeline", "dwarf_mountain_pine"}) m.put(b, treeline);
        m.put("montane_conifer_forest", new Regime(0.5f, 30, 0.35f, 1, 0.4f, 0.3f, new String[]{"pine", "aspen"}, TEMP_SHRUBS, false, false));
        m.put("pinyon_juniper_woodland", new Regime(0.1f, 150, 0.8f, 2, 0.1f, 0.1f, new String[]{"pinyon", "juniper"}, new String[]{"shrub_juniper"}, false, false));
        m.put("steppe_pine_bor", new Regime(0.2f, 40, 0.3f, 1, 0.3f, 0.1f, new String[]{"pine", "birch"}, TEMP_SHRUBS, false, false));
        m.put("quaking_aspen_grove", new Regime(0.2f, 80, 0.7f, 1, 0.3f, 0.1f, new String[]{"aspen"}, TEMP_SHRUBS, false, false));
        m.put("giant_sequoia_grove", new Regime(0, 15, 0.05f, 2, 0.2f, 0, new String[]{"pine"}, TEMP_SHRUBS, false, false));
        m.put("longleaf_pine_flatwoods", new Regime(0, 4, 0.02f, 2, 0.2f, 0, new String[]{"longleaf_pine"}, new String[]{"shrub_palmetto"}, false, false));
        m.put("closed_cone_pine_forest", new Regime(0, 50, 0.95f, 0, 0.3f, 0.2f, new String[]{"pine"}, TEMP_SHRUBS, false, false));
        Regime chap = new Regime(0, INF, 0, 0, 0, 0.3f, null, null, false, false);
        for (String b : new String[]{"desert_chaparral", "chamise_chaparral", "maritime_chaparral", "montane_chaparral", "coastal_sage_scrub", "fynbos", "kwongan_heath", "mallee"}) m.put(b, chap);
        Regime oakSurface = new Regime(0, 20, 0.15f, 1, 0.2f, 0.1f, new String[]{"oak"}, TEMP_SHRUBS, false, false);
        for (String b : new String[]{"mediterranean_woodland", "blue_oak_woodland", "dehesa", "oak_savanna", "oak_barrens"}) m.put(b, oakSurface);
        m.put("eucalypt_forest", new Regime(0, 30, 0.5f, 0, 0.3f, 0.3f, new String[]{"eucalypt"}, new String[]{"shrub_protea"}, false, false));
        m.put("grassy_gum_woodland", new Regime(0, 10, 0.1f, 1, 0.3f, 0.3f, new String[]{"eucalypt"}, null, false, false));
        Regime trf = new Regime(0, INF, 0, 0, 0.75f, 1.0f, new String[]{"alder"}, TEMP_SHRUBS, false, true);
        for (String b : new String[]{"perhumid_rainforest", "valdivian_rainforest", "kauri_forest", "mossy_maple_flats", "cloud_forest", "elfin_cloud_forest"}) m.put(b, trf);
        Regime redwood = new Regime(0, 50, 0.1f, 1, 0.7f, 1.0f, new String[]{"redwood_young"}, TEMP_SHRUBS, false, true);
        m.put("redwood_rainforest", redwood);
        m.put("old_growth_redwood_grove", redwood);
        Regime tropic = new Regime(0, INF, 0, 0, 0.4f, 0.8f, new String[]{"rainforest_understory"}, new String[]{"shrub_jungle"}, false, true);
        for (String b : new String[]{"tropical_rainforest", "monsoon_forest", "semi_evergreen_forest", "bamboo_forest"}) m.put(b, tropic);
        Regime decid = new Regime(0, INF, 0, 0, 0.4f, 0.3f, new String[]{"birch"}, TEMP_SHRUBS, false, false);
        m.put("temperate_deciduous_forest", decid);
        m.put("old_growth_beech_forest", decid);
        m.put("avalanche_track", null);
        for (TDBiome b : TDBiome.values()) BY_ID[b.id()] = m.get(b.path);
    }

    private DisturbanceRegimes() {
    }

    /** Regime of a biome id from a tile, or null (no disturbance pattern). */
    public static Regime of(int biomeId) {
        return biomeId > 0 && biomeId < BY_ID.length ? BY_ID[biomeId] : null;
    }
}
