package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Axis;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Layer;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Species;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.trap;
import static com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFields.smooth;

/**
 * Self-checking test of the canopy: in a wood that is named after one tree this tree must be the great majority, in all of the
 * climates the biome rules give the biome ({@code ground_climates.txt}) and in stands that grew up in shade as in the open.
 * The lottery of {@link FloraFeature} is done here on paper; {@code -Dshow=true} prints the shares of every biome.
 */
public final class StandShareCheck {
    /** Biome, the trees it is named after or known for, and the least share they have of the canopy, in percent. */
    private static final Object[][] OF = {
            {"quaking_aspen_grove", "populus_tremula", 80}, {"aspen_parkland", "populus_tremula", 80}, {"silver_birch_forest", "betula", 80},
            {"mountain_birch_woodland", "betula", 80}, {"moth_killed_birch_woodland", "betula", 80}, {"larch_burn", "betula,larix", 85},
            {"mountain_forest_steppe", "larix", 60}, {"larch_stone_pine_forest", "larix,pinus_cembra", 80}, {"black_spruce_muskeg", "picea_mariana", 75},
            {"lichen_woodland", "picea_mariana,pinus_sylvestris", 80}, {"steppe_pine_bor", "pinus_sylvestris", 80}, {"dwarf_mountain_pine", "pinus_cembra", 80},
            {"mountain_hemlock_parkland", "tsuga,abies_lasiocarpa", 80}, {"old_growth_beech_forest", "fagus", 80}, {"oak_savanna", "quercus", 80},
            {"oak_barrens", "quercus", 80}, {"mossy_maple_flats", "acer", 75}, {"dehesa", "quercus_ilex,quercus_suber", 80}, {"blue_oak_woodland", "quercus", 70},
            {"closed_cone_pine_forest", "pinus_pinea,cupressus", 80}, {"dry_dipterocarp_woodland", "tectona", 80}, {"alder_carr", "alnus,salix", 80},
            {"longleaf_pine_flatwoods", "pinus_palustris", 75}, {"mopane_woodland", "colophospermum", 75}, {"deepwater_swamp", "taxodium", 60},
            {"peat_bog", "pinus_sylvestris,picea_mariana,betula,larix", 95}, {"valdivian_rainforest", "nothofagus", 50}, {"kwongan_heath", "eucalyptus_mallee", 80},
            {"eucalypt_forest", "eucalyptus", 80}};

    /** Shares of the trees of a canopy, by species index. */
    private static double[] shares(FloraCatalogue cat, FloraZones zones, TDBiome b, List<float[]> at) {
        double[] sum = new double[cat.all.size()];
        int z = zones.zoneOf(b), n = 0;
        float w = Math.max(0.15f, FloraFields.wetBiome(b));
        for (float[] v : at) {
            for (float light : new float[]{0.12f, 0.35f, 0.8f}) {
                double[] o = new double[sum.length];
                double total = 0;
                for (Species s : cat.all) {
                    if (s.layer != Layer.C || s.classic || zones.allow[z][s.index] <= 0f) continue;
                    float c = site(s, b, v, w) * Math.max(climate(s, v, w), zones.core[z][s.index] * FloraZones.CORE_FLOOR);
                    total += o[s.index] = s.weight * Math.pow(zones.allow[z][s.index] * c, 2.5) * s.successionWeight(light, false);
                }
                if (total <= 0) continue;
                n++;
                for (int i = 0; i < o.length; i++) sum[i] += o[i] / total;
            }
        }
        for (int i = 0; i < sum.length; i++) sum[i] /= Math.max(1, n);
        return sum;
    }

    /** The soil, as {@code FloraFeature} weighs it: wetness, salt, and for trees of the river banks a wet place or a wet climate. */
    private static float site(Species s, TDBiome b, float[] v, float w) {
        float site = trap(s.env(Axis.W), w) * trap(s.env(Axis.SAL), FloraFields.saltBiome(b));
        if (s.riparian) {
            float[] e = s.env(Axis.DRY);
            float least = e != null && !Float.isNaN(e[1]) ? e[1] : 1f;
            site *= Math.max(smooth(0.3f, 0.65f, w), smooth(least + 0.6f, least + 1.4f, dryness(v)));
        }
        return site;
    }

    /** Climate of a line of the file: mean, seasonal deviation, rain, its variation, height. */
    private static float climate(Species s, float[] v, float w) {
        float half = 1.414f * v[1];
        return trap(s.env(Axis.DRY), dryness(v) + 1.5f * s.phi * w) * trap(s.env(Axis.TMAX), v[0] + half) * trap(s.env(Axis.TMIN), v[0] - half)
                * trap(s.env(Axis.T), v[0]) * trap(s.env(Axis.P), v[2]) * trap(s.env(Axis.PCV), v[3]) * trap(s.env(Axis.TSTD), v[1]) * trap(s.env(Axis.ELEV), v[4]);
    }

    private static float dryness(float[] v) {
        return v[2] / (20f * Math.max(v[0], 0f) + 140f);
    }

    public static void main(String[] args) throws Exception {
        Map<String, List<float[]>> climates = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(StandShareCheck.class.getResourceAsStream("/ground_climates.txt"), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.isBlank() || l.startsWith("#")) continue;
                String[] p = l.trim().split("\\s+");
                climates.computeIfAbsent(p[0], q -> new ArrayList<>()).add(new float[]{Float.parseFloat(p[1]), Float.parseFloat(p[2]), Float.parseFloat(p[3]), Float.parseFloat(p[4]), Float.parseFloat(p[5])});
            }
        }
        FloraCatalogue cat = FloraCatalogue.get();
        FloraZones zones = FloraZones.get();
        Map<String, TDBiome> biomes = new HashMap<>();
        for (TDBiome b : TDBiome.values()) biomes.put(b.path, b);
        int fails = 0;
        for (Object[] of : OF) {
            List<float[]> at = climates.get((String) of[0]);
            if (at == null) {
                System.out.println("  no climates for " + of[0]);
                fails++;
                continue;
            }
            double[] share = shares(cat, zones, biomes.get((String) of[0]), at);
            double got = 0;
            for (Species s : cat.all) if (List.of(((String) of[1]).split(",")).contains(s.id)) got += 100 * share[s.index];
            boolean ok = got >= (Integer) of[2];
            if (!ok) fails++;
            System.out.printf("%s %s: %s %.0f percent of the canopy, at least %d%n", ok ? "PASS" : "FAIL", of[0], of[1], got, (Integer) of[2]);
        }
        if (Boolean.getBoolean("show")) {
            for (TDBiome b : TDBiome.values()) {
                List<float[]> at = climates.get(b.path);
                if (at == null || zones.tree[zones.zoneOf(b)] <= 0f || zones.zoneOf(b) == FloraZones.ANY) continue;
                double[] share = shares(cat, zones, b, at);
                StringBuilder o = new StringBuilder();
                cat.all.stream().filter(s -> share[s.index] > 0.02).sorted((p, q) -> Double.compare(share[q.index], share[p.index])).limit(9)
                        .forEach(s -> o.append(' ').append(s.id).append(' ').append(Math.round(100 * share[s.index])));
                System.out.println("SHOW " + b.path + ":" + o);
            }
        }
        System.out.println(fails == 0 ? "PASS" : "FAIL " + fails);
        if (fails > 0) System.exit(1);
    }
}
