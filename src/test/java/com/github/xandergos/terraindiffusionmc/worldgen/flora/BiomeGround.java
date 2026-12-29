package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * The block on top of a biome's level dry ground, worked out from the surface rule of the noise settings: which share of its
 * columns is grass, sand, podzol and so on. Slopes, scree, shores and the shapes of deserts are left out: they have rules of
 * their own. The ground noises are drawn at random with the spread they have in finished land.
 */
final class BiomeGround {
    private static final double SPREAD = 0.38;
    private static final int COLUMNS = 2000;
    private final JsonObject rule;

    BiomeGround() throws Exception {
        try (InputStreamReader r = new InputStreamReader(BiomeGround.class.getResourceAsStream("/data/terrain-diffusion-mc/worldgen/noise_settings/terrain_diffusion_scale_8.json"), StandardCharsets.UTF_8)) {
            rule = JsonParser.parseReader(r).getAsJsonObject().getAsJsonObject("surface_rule");
        }
    }

    /** Block name without namespace to its share; "" for ground that the wrapped rules of the biome leave to the rock below. */
    Map<String, Double> of(String biome) {
        Random random = new Random(5);
        Map<String, Double> o = new TreeMap<>();
        for (int i = 0; i < COLUMNS; i++) {
            String b = run(rule, biome, random, new HashMap<>());
            o.merge(b == null ? "" : b, 1.0 / COLUMNS, Double::sum);
        }
        return o;
    }

    /** The block on top of one column where the ground noises have these values (by their names; what is missing is asked of the map itself). */
    String at(String biome, Map<String, Double> noise) {
        return run(rule, biome, null, noise);
    }

    private static String run(JsonObject r, String biome, Random random, Map<String, Double> noise) {
        String type = r.get("type").getAsString();
        switch (type.substring(type.indexOf(':') + 1)) {
            case "sequence" -> {
                for (JsonElement e : r.getAsJsonArray("sequence")) {
                    String b = run(e.getAsJsonObject(), biome, random, noise);
                    if (b != null) return b;
                }
                return null;
            }
            case "condition" -> {
                return holds(r.getAsJsonObject("if_true"), biome, random, noise) ? run(r.getAsJsonObject("then_run"), biome, random, noise) : null;
            }
            case "block" -> {
                String n = r.getAsJsonObject("result_state").get("Name").getAsString();
                return n.substring(n.indexOf(':') + 1);
            }
            case "soil" -> {
                return run(r.getAsJsonObject("then_run"), biome, random, noise);
            }
            default -> {
                return null;
            }
        }
    }

    private static boolean holds(JsonObject c, String biome, Random random, Map<String, Double> noise) {
        String type = c.get("type").getAsString();
        switch (type.substring(type.indexOf(':') + 1)) {
            case "biome" -> {
                JsonElement of = c.get("biome_is");
                JsonArray all = of.isJsonArray() ? of.getAsJsonArray() : new JsonArray();
                if (!of.isJsonArray()) all.add(of);
                for (JsonElement e : all) if (e.getAsString().endsWith(":" + biome)) return true;
                return false;
            }
            case "noise_threshold" -> {
                double v = noise.computeIfAbsent(c.get("noise").getAsString(), k -> random.nextGaussian() * SPREAD);
                return v >= c.get("min_threshold").getAsDouble() && v <= c.get("max_threshold").getAsDouble();
            }
            case "stone_depth" -> {
                return c.get("surface_type").getAsString().equals("floor");
            }
            case "not" -> {
                return !holds(c.getAsJsonObject("invert"), biome, random, noise);
            }
            case "water", "above_preliminary_surface", "y_above" -> {
                return true;
            }
            default -> {
                return false;
            }
        }
    }
}
