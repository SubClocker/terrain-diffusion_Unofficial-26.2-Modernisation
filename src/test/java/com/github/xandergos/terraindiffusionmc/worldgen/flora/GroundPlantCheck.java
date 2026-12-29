package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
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
 * as they are; and the biome's own ground must carry what it lists ({@link BiomeGround}). {@link #outside} holds a finished piece of world against the ranges: every plant that stands in it, whatever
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
            Map.entry("mountain_hemlock_parkland", 6.0));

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
        BiomeGround ground = new BiomeGround();
        planted(ground);
        Set<Integer> used = new HashSet<>();
        for (TDBiome b : TDBiome.values()) {
            float[] c = cover.listed(b);
            if (c == null) continue;
            lines++;
            fails += carries(b, cover.sand(b), cover.of(b), cover.onSand(b), c, ground.of(b.path), true);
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
        // (else a wood is another one from the other side: the plant hinders the bough that reaches the ground, or the bough the plant)
        for (Species s : cat.all) for (FloraCatalogue.Block k : s.blocks) {
            if (!k.id().startsWith("crown:")) continue;
            CrownKind kind = CrownKind.of(k.id().substring(6));
            if (kind != null && kind.low()) continue;
            fails++;
            System.out.println("  " + s.id + " grows as " + k.id() + ", which does not give way to trees while land is made (CrownKind.low)");
        }
        System.out.println((fails == 0 ? "PASS" : "FAIL " + fails) + ": " + lines + " biomes with ground plants, " + listed + " entries, " + used.size() + " plants, climates of " + climates.size() + " biomes");
        if (fails > 0) System.exit(1);
    }

    private static final Set<String> SOIL = Set.of("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "moss_block", "pale_moss_block", "mud", "muddy_mangrove_roots", "farmland");
    private static final Set<String> DRY = Set.of("short_dry_grass", "tall_dry_grass", "dead_bush");

    /** Plants of the desert and the shore whose block of the game (a bush, a carpet of flowers) refuses sand: they await one of their own. */
    private static final Set<String> AWAITS = Set.of("karoo_bush", "wormwood", "brittlebush", "desert_ephemerals", "samphire", "sea_kale", "sea_rocket", "yucca_low");

    /** Whether a block of a ground plant stands on bare sand (the game's own rules, and ours for the crowns). */
    private static boolean bears(String block) {
        return block.startsWith("crown:") || block.startsWith("cf:") || DRY.contains(block) || block.equals("leaf_litter") || block.endsWith("moss_carpet");
    }

    /**
     * Holds the plants of a biome against its own ground. Bare sand of ten percent and more must be named in the list with its
     * share, and every plant must still cover what the list says: at most 2 points less, and never less than a third of it.
     * What rock and gravel take is not counted: ground without plants is right there. Returns the number of faults.
     */
    private static int carries(TDBiome b, float said, float[] soil, float[] sandy, float[] listed, Map<String, Double> ground, boolean tell) {
        double sand = ground.getOrDefault("sand", 0.0) + ground.getOrDefault("red_sand", 0.0), good = 0;
        for (Map.Entry<String, Double> e : ground.entrySet()) if (SOIL.contains(e.getKey())) good += e.getValue();
        int faults = 0;
        if (said > 0f && Math.abs(sand - said) > 0.05) {
            faults++;
            if (tell) System.out.println("  " + b.path + ": the list says " + Math.round(100 * said) + " percent of sand, its surface rule leaves " + Math.round(100 * sand));
        }
        for (Species s : FloraCatalogue.get().all) {
            float want = listed[s.index];
            if (want < 0.003f || s.classic || good + sand < 0.05 || AWAITS.contains(s.id)) continue;
            double bearing = 0, all = 0;
            for (FloraCatalogue.Block k : s.blocks) {
                all += k.weight();
                if (bears(k.id())) bearing += k.weight();
            }
            // on sand a plant is set as one of its blocks that stand there
            double onSand = (said > 0f ? sandy[s.index] : s.sandOk ? want : 0f) * (bearing > 0 ? 1 : 0);
            double got = (good * soil[s.index] + sand * onSand) / (good + sand);
            if (want - got <= 0.02 && got > want / 3) continue;
            faults++;
            if (tell) System.out.printf("  %s lists %s with %.1f percent, its own ground (%.0f percent sand) carries %.1f%n", b.path, s.id, 100 * want, 100 * sand, 100 * got);
        }
        return faults;
    }

    /** Planted faults: the pine flatwoods without the word on their sand, and with a wrong one, must be found. */
    private static void planted(BiomeGround ground) {
        TDBiome b = TDBiome.LONGLEAF_PINE_FLATWOODS;
        GroundCover cover = GroundCover.get();
        int none = carries(b, 0f, cover.listed(b), cover.listed(b), cover.listed(b), ground.of(b.path), false);
        int wrong = carries(b, 0.6f, cover.of(b), cover.onSand(b), cover.listed(b), ground.of(b.path), false);
        if (none == 0 || wrong == 0) throw new IllegalStateException("the check does not see a plant that its ground cannot carry");
    }

    static float here(Species s, TDBiome b, float[] v, float w) {
        return GroundCover.range(s, v[0], v[1], v[2], v[3], v[2] / (20f * Math.max(v[0], 0f) + 140f), w, FloraFields.saltBiome(b), 0f, v[4], 0f);
    }
}
