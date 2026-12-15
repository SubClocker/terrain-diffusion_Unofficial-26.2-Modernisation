package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * The biomes' own plant features (trees, shrubs, palms, grasses, flowers, reeds, mushrooms, moss and litter
 * carpets, fallen logs, snags...), which worlds with plants by species switch off. The list is generated with
 * the worldgen data ({@code tools/worldgen/flora_gate.py}) into {@code data/terrain-diffusion-mc/flora/classic_plants.txt}
 * and resolved once per registry to the placed feature objects, so the check is one identity lookup.
 */
public final class FloraGate {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    private static final String LIST = "/data/terrain-diffusion-mc/flora/classic_plants.txt";
    private static final List<Identifier> IDS = load();

    private static final Identifier FREEZE = Identifier.withDefaultNamespace("freeze_top_layer");

    private record Resolved(Registry<PlacedFeature> registry, Set<PlacedFeature> gated, PlacedFeature freeze) {
    }

    private static volatile Resolved resolved;

    private FloraGate() {
    }

    /** Whether {@code feature} is one of the biomes' classic plant features. */
    public static boolean isClassicPlant(WorldGenLevel level, PlacedFeature feature) {
        return resolved(level).gated.contains(feature);
    }

    /**
     * Whether {@code feature} is vanilla's {@code freeze_top_layer}, the last feature every biome of the mod
     * runs in a chunk (top layer step): the flora feature runs just before it, so snow and ice fall on the
     * plants as they would on any other, and no biome's feature list changes.
     */
    public static boolean isFreezeTopLayer(WorldGenLevel level, PlacedFeature feature) {
        return resolved(level).freeze == feature;
    }

    /** Resolves the gated features when a world with plants by species starts. */
    static void prepare(net.minecraft.core.RegistryAccess access) {
        resolve(access.lookupOrThrow(Registries.PLACED_FEATURE));
    }

    private static Resolved resolved(WorldGenLevel level) {
        Registry<PlacedFeature> reg = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE);
        Resolved r = resolved;
        if (r == null || r.registry != reg) {
            r = resolve(reg);
        }
        return r;
    }

    private static synchronized Resolved resolve(Registry<PlacedFeature> reg) {
        Resolved r = resolved;
        if (r != null && r.registry == reg) return r;
        Set<PlacedFeature> set = Collections.newSetFromMap(new IdentityHashMap<>());
        int missing = 0;
        for (Identifier id : IDS) {
            PlacedFeature pf = reg.getValue(id);
            if (pf != null) set.add(pf); else missing++;
        }
        if (missing > 0) LOG.warn("Terrain Diffusion: {} classic plant features not found in the registry", missing);
        r = new Resolved(reg, Collections.unmodifiableSet(set), reg.getValue(FREEZE));
        resolved = r;
        return r;
    }

    private static List<Identifier> load() {
        List<Identifier> out = new ArrayList<>();
        try (InputStream in = FloraGate.class.getResourceAsStream(LIST)) {
            if (in == null) {
                LOG.error("Terrain Diffusion: {} missing; biome plants stay on in flora worlds", LIST);
                return out;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) out.add(Identifier.parse(line));
            }
        } catch (Exception e) {
            LOG.error("Terrain Diffusion: could not read {}", LIST, e);
        }
        return out;
    }
}
