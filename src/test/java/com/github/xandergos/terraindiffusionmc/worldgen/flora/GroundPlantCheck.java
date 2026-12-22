package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Layer;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Species;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Self-checking test of the ground plants. Its main holds the lists of {@code ground_v1.txt} against real climates of each
 * biome ({@code ground_climates.txt} in the test resources: places on Earth that the biome rules give the biome): a listed plant
 * must be able to grow at one of them, the plants that make a place recognisable must be there, and flowers must stay as thin
 * as they are. {@link #outside} holds a finished piece of world against the ranges: every plant that stands in it, whatever
 * put it there, must be one that its biome lists and that bears the climate, wetness and salt of the spot.
 */
public final class GroundPlantCheck {
    /** Biomes at a border mingle over this many blocks. */
    private static final int EDGE = 5;

    /** The block names a ground plant can put on the ground. */
    private static Set<String> blocks(Species s) {
        Set<String> o = new HashSet<>();
        for (FloraCatalogue.Block b : s.blocks) {
            switch (b.id()) {
                case "cf:plant/bamboo" -> o.add("bamboo");
                case "cf:plant/reeds", "cf:plant/papyrus" -> o.add("sugar_cane");
                default -> o.add(b.id());
            }
        }
        return o;
    }

    private final Map<String, List<Species>> by = new HashMap<>();
    /** Faults by biome and block. */
    public final Map<String, Integer> faults = new TreeMap<>();
    public final List<String> first = new ArrayList<>();
    public int plants;
    private FloraFields window;
    private int atX, atZ;

    public GroundPlantCheck() {
        for (Species s : FloraCatalogue.get().all) {
            if (s.layer != Layer.F && s.layer != Layer.G) continue;
            for (String b : blocks(s)) by.computeIfAbsent(b, q -> new ArrayList<>()).add(s);
        }
        // flowers that no plant of ours uses must not stand anywhere
        for (String b : new String[]{"lilac", "torchflower", "closed_eyeblossom", "open_eyeblossom", "wither_rose", "cactus_flower"}) by.computeIfAbsent(b, q -> new ArrayList<>());
    }

    /**
     * Looks at one block that stands on the ground. {@code name}: block id without namespace, {@code crown:heather} for a
     * crown block. Returns false if it is a ground plant that has no business there.
     */
    public boolean outside(String name, int x, int y, int z) {
        List<Species> of = by.get(name);
        if (of == null) return false;
        plants++;
        FloraFields f = window;
        if (f == null || x >> 4 != atX || z >> 4 != atZ) {
            atX = x >> 4;
            atZ = z >> 4;
            f = window = new FloraFields(LocalTerrainProvider.getInstance(), atX << 4, atZ << 4);
        }
        if (!f.ok) return false;
        GroundCover cover = GroundCover.get();
        Set<TDBiome> near = new HashSet<>();
        for (int dz = -EDGE; dz <= EDGE; dz++) for (int dx = -EDGE; dx <= EDGE; dx++) near.add(f.biome[f.k(x + dx, z + dz)]);
        for (Species s : of) {
            boolean listed = false;
            for (TDBiome b : near) {
                float[] c = b == null ? null : cover.of(b);
                listed |= c != null && c[s.index] > 0f;
            }
            if (!listed) continue;
            for (int dz = -1; dz <= 0; dz++) for (int dx = -1; dx <= 0; dx++) if (FloraFeature.range(f, s, f.k(x + dx, z + dz)) > 0f) return false;
        }
        int k = f.k(x, z);
        faults.merge(f.biome[k] + " " + name, 1, Integer::sum);
        if (first.size() < 20) first.add(name + " at " + x + " " + y + " " + z + " in " + f.biome[k] + ", mean " + f.t[k] + " C, warmest month " + f.tMax[k] + " C, " + f.p[k] + " mm, wetness " + f.w[k]);
        return true;
    }

    /** Most flowers a biome may have, in percent of its ground; those not named here: 4.2. */
    private static final Map<String, Double> FLOWERS = Map.ofEntries(Map.entry("subalpine_meadow", 14.0), Map.entry("succulent_karoo", 11.0),
            Map.entry("lomas_fog_oasis", 7.0), Map.entry("wet_meadow", 10.0), Map.entry("forest_steppe", 7.0), Map.entry("burned_taiga", 13.0),
            Map.entry("larch_burn", 10.0), Map.entry("avalanche_track", 6.0), Map.entry("sea_cliffs", 7.0), Map.entry("chalk_cliffs", 7.0),
            Map.entry("dehesa", 7.0), Map.entry("tallgrass_prairie", 7.0), Map.entry("flint_hills_prairie", 7.0), Map.entry("oak_savanna", 5.0),
            Map.entry("redwood_rainforest", 28.0), Map.entry("old_growth_redwood_grove", 28.0), Map.entry("mountain_hemlock_parkland", 6.0));

    public static void main(String[] args) throws Exception {
        FloraCatalogue cat = FloraCatalogue.get();
        GroundCover cover = GroundCover.get();
        Map<String, List<float[]>> climates = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(GroundPlantCheck.class.getResourceAsStream("/ground_climates.txt"), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.isBlank() || l.startsWith("#")) continue;
                String[] p = l.trim().split("\\s+");
                climates.computeIfAbsent(p[0], q -> new ArrayList<>()).add(new float[]{Float.parseFloat(p[1]), Float.parseFloat(p[2]), Float.parseFloat(p[3]), Float.parseFloat(p[4]), Float.parseFloat(p[5])});
            }
        }
        int fails = 0, lines = 0, listed = 0;
        Set<Integer> used = new HashSet<>();
        for (TDBiome b : TDBiome.values()) {
            float[] c = cover.of(b);
            if (c == null) continue;
            lines++;
            List<float[]> at = climates.get(b.path);
            double flowers = 0;
            List<Species> main = new ArrayList<>();
            for (Species s : cat.all) {
                if (c[s.index] <= 0f) continue;
                listed++;
                used.add(s.index);
                if (s.flower) flowers += 100 * c[s.index];
                if (!s.classic) main.add(s);
                if (at == null) continue;
                float best = 0f;
                for (float[] v : at) for (float w : new float[]{Math.max(0.1f, FloraFields.wetBiome(b)), 0.65f}) best = Math.max(best, here(s, b, v, w));
                if (best <= 0f) {
                    fails++;
                    System.out.println("  " + s.id + " is listed for " + b.path + " but bears none of its climates");
                }
            }
            double most = FLOWERS.getOrDefault(b.path, 4.2);
            if (flowers > most) {
                fails++;
                System.out.println("  " + b.path + ": flowers on " + flowers + " percent of the ground, at most " + most);
            }
            if (at != null) {
                main.sort((p, q) -> Float.compare(c[q.index], c[p.index]));
                double sum = 0;
                for (float[] v : at) {
                    double best = 0;
                    for (Species s : main.subList(0, Math.min(3, main.size()))) best = Math.max(best, Math.min(1, 2.5 * here(s, b, v, Math.max(0.1f, FloraFields.wetBiome(b)))));
                    sum += best;
                }
                double all = 0;
                for (Species s : main.subList(0, Math.min(3, main.size()))) all += c[s.index];
                if (all > 0.25 && sum / at.size() < 0.7) {
                    fails++;
                    System.out.println("  " + b.path + ": at " + Math.round(100 - 100 * sum / at.size()) + " percent of its places none of its three main plants grows well");
                }
            }
        }
        for (Species s : cat.all) {
            if ((s.layer == Layer.F || s.layer == Layer.G) && s.cover > 0f && !used.contains(s.index)) {
                fails++;
                System.out.println("  " + s.id + " grows in no biome");
            }
        }
        System.out.println((fails == 0 ? "PASS" : "FAIL " + fails) + ": " + lines + " biomes with ground plants, " + listed + " entries, " + used.size() + " plants, climates of " + climates.size() + " biomes");
        if (fails > 0) System.exit(1);
    }

    static float here(Species s, TDBiome b, float[] v, float w) {
        return GroundCover.range(s, v[0], v[1], v[2], v[3], v[2] / (20f * Math.max(v[0], 0f) + 140f), w, FloraFields.saltBiome(b), 0f, v[4], 0f);
    }
}
