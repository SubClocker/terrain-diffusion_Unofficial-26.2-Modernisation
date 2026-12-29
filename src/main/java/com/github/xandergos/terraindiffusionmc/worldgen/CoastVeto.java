package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.CoastStep;
import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldCoast;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveWays;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.BambooFeature;
import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;
import net.minecraft.world.level.levelgen.feature.BlockColumnFeature;
import net.minecraft.world.level.levelgen.feature.BlockPileFeature;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.FallenTreeFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.LakeFeature;
import net.minecraft.world.level.levelgen.feature.SimpleBlockFeature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.VegetationPatchFeature;
import net.minecraft.world.level.levelgen.feature.configurations.BlockColumnConfiguration;
import net.minecraft.world.level.levelgen.feature.stateproviders.SimpleStateProvider;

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

    /**
     * For what grows while the game runs: whether the terrain that decides where plants and trees may stand (shore, river,
     * slope, old burns and slides) is at hand round {@code origin}. If not, it is made in the background.
     */
    public static boolean known(ChunkGenerator generator, BlockPos origin) {
        return !SeaLevelShift.isOurs(generator) || com.github.xandergos.terraindiffusionmc.world.Loaded.terrain((origin.getX() & ~15) + 8, (origin.getZ() & ~15) + 8,
                8 + com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceField.R);
    }

    /** Whether a feature is not placed while that terrain is unknown: a tree is; its sapling stands and tries again. The rest goes by the game's own rule. */
    public static boolean waits(ConfiguredFeature<?, ?> feature) {
        return kind(feature) == 2;
    }

    /** Whether {@code feature} must not be placed at {@code origin}. */
    public static boolean vetoed(WorldGenLevel level, ChunkGenerator generator, ConfiguredFeature<?, ?> feature, BlockPos origin) {
        if (!CoastShore.on() || CoastDecorator.OWN.get() || !SeaLevelShift.isOurs(generator)) return false;
        int word = CoastShore.wordAt(origin.getX(), origin.getZ());
        int zone = CoastStep.zone(word);
        if (zone < CoastStep.FORESHORE || ReefGround.isReef(zone)) return false;
        int kind = kind(feature);
        if (kind == 0) return false;
        // on the islets of an atoll the plants of the climate stand, where the world chooses them by species
        if (zone == CoastStep.ISLET) return !com.github.xandergos.terraindiffusionmc.world.WorldFlora.enabled();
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

    /** How much room a plant or pillar keeps from what people built. */
    private static final int LOW = 0, STONE = 1, REED = 2, TREE = 3;

    /**
     * Whether what people laid out keeps a feature away from {@code at}. Trees, bamboo (as high as a house), dead trunks, cacti and
     * needles of rock are not left between houses and in fields; reeds and papyrus may grow at the water of a village, but two
     * blocks off everything that is built; all other plants only not on it. Low pedestals, tussocks and termite mounds stand on no
     * field either. Boulders may lie in a pasture, but not where one of their blocks would lie in a street, yard or field, and no
     * hollow opens there. The game asks this wherever a
     * feature is placed ({@code ConfiguredFeatureCoastMixin}); the plans that reach a chunk are made before its first one.
     */
    public static boolean settled(ConfiguredFeature<?, ?> feature, BlockPos at) {
        int x = at.getX(), z = at.getZ();
        // a blob reaches three blocks from where it is placed, a lake eight; the lakes deep in the rock do not matter
        if (feature.feature() instanceof BlockBlobFeature) return SettlementVeto.used(x, z, 3);
        if (feature.feature() instanceof LakeFeature) return !SettlementVeto.deep(at) && SettlementVeto.used(x, z, 9);
        int kind = kind(feature);
        if (kind == 0) return false;
        int room = kind == 2 ? TREE : room(feature, 0);
        return SettlementVeto.vetoed(x, z, room == TREE) || room == REED && SettlementVeto.built(x, z, 2) || room == STONE && SettlementVeto.used(x, z, 0);
    }

    /** Whether a feature that is made with the land would stand on, or a tree beside, a way into a cave. Waits for the caves. */
    public static boolean onWayIntoCave(ConfiguredFeature<?, ?> feature, BlockPos at) {
        int kind = kind(feature);
        if (kind == 0 || !CaveWays.any(at.getX(), at.getZ(), at.getX(), at.getZ())) return false;
        return kind == 2 || room(feature, 0) == TREE ? CaveWays.trunk(at.getX(), at.getZ()) : CaveWays.on(at.getX(), at.getY(), at.getZ());
    }

    private static int room(ConfiguredFeature<?, ?> cf, int depth) {
        if (cf.feature() instanceof BambooFeature) return TREE;
        int r = LOW;
        if (cf.config() instanceof BlockColumnConfiguration c) {
            int high = 0;
            boolean plant = false, reed = true;
            for (BlockColumnConfiguration.Layer l : c.layers()) {
                high += l.height().maxInclusive();
                BlockState s = l.state() instanceof SimpleStateProvider p ? p.getState(null, null, BlockPos.ZERO) : Blocks.STONE.defaultBlockState();
                plant |= s.is(Blocks.CACTUS) || s.is(BlockTags.LOGS);
                reed &= s.is(Blocks.SUGAR_CANE);
            }
            r = reed ? REED : high > (plant ? 2 : 4) ? TREE : plant ? LOW : STONE;
        }
        if (depth < 4) for (var it = cf.getSubFeatures().iterator(); it.hasNext() && r < TREE; ) r = Math.max(r, room(it.next().value(), depth + 1));
        return r;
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
