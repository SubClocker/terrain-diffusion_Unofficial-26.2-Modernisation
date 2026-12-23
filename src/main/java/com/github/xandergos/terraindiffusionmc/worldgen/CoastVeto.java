package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.CoastStep;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldCoast;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.BambooFeature;
import net.minecraft.world.level.levelgen.feature.BlockColumnFeature;
import net.minecraft.world.level.levelgen.feature.BlockPileFeature;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.FallenTreeFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.SimpleBlockFeature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.VegetationPatchFeature;

/**
 * Keeps the biomes' own plants off the shore zones of coast version 1, decided where a feature is placed
 * (so it does not depend on the order chunks are decorated in): no trees from the beach to the grey dune and
 * on part of the scrub behind, and no other vegetation or ground decoration on the beach, the foredune and
 * the shingle, which {@link CoastDecorator} plants by zone instead. Underwater features (seagrass, kelp,
 * disks) and everything off the shore are left alone. Classic worlds: never.
 */
public final class CoastVeto {
    private CoastVeto() {
    }

    /** Whether {@code feature} must not be placed at {@code origin}. */
    public static boolean vetoed(WorldGenLevel level, ChunkGenerator generator, ConfiguredFeature<?, ?> feature, BlockPos origin) {
        if (!WorldCoast.beaches() || CoastDecorator.OWN.get() || !SeaLevelShift.isOurs(generator)) return false;
        int word = CoastShore.wordAt(origin.getX(), origin.getZ());
        int zone = CoastStep.zone(word);
        if (zone < CoastStep.FORESHORE) return false;
        int kind = kind(feature);
        if (kind == 0) return false;
        if (origin.getY() < CoastShore.topAt(origin.getX(), origin.getZ()) - 3) return false;   // underground
        boolean shingle = zone >= CoastStep.SHINGLE_FACE;
        if (kind == 2) {   // trees: none up to the grey dune, thinned in the scrub (the woodland edge)
            if (zone <= CoastStep.GREY_DUNE || shingle) return true;
            return CoastShore.hash01(origin.getX(), origin.getZ(), 601) < 0.6f;
        }
        return zone <= CoastStep.DUNE_LEE || shingle;
    }

    /** 0 not vegetation, 1 vegetation or ground decoration, 2 a tree (the feature or any it may place). */
    public static int kind(ConfiguredFeature<?, ?> feature) {
        return kind(feature, 0);
    }

    /** Whether a feature sets canes, cacti or reeds, which stand higher than a man, itself or through one it may place. */
    public static boolean tall(ConfiguredFeature<?, ?> feature) {
        return tall(feature, 0);
    }

    private static boolean tall(ConfiguredFeature<?, ?> cf, int depth) {
        if (cf.feature() instanceof BambooFeature || cf.feature() instanceof BlockColumnFeature) return true;
        if (depth < 4) for (var it = cf.getSubFeatures().iterator(); it.hasNext(); ) if (tall(it.next().value(), depth + 1)) return true;
        return false;
    }

    private static int kind(ConfiguredFeature<?, ?> cf, int depth) {
        Feature<?> f = cf.feature();
        if (f instanceof TreeFeature || f instanceof PalmFeature || f instanceof CypressFeature) return 2;
        int k = f instanceof SimpleBlockFeature || f instanceof BlockColumnFeature || f instanceof VegetationPatchFeature
                || f instanceof FallenTreeFeature || f instanceof BambooFeature || f instanceof BlockPileFeature
                || f instanceof GroundDecorFeature ? 1 : 0;
        if (depth < 4) {
            for (var it = cf.getSubFeatures().iterator(); it.hasNext() && k < 2; ) k = Math.max(k, kind(it.next().value(), depth + 1));
        }
        return k;
    }
}
