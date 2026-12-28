package com.github.xandergos.terraindiffusionmc.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.VegetationPatchFeature;
import net.minecraft.world.level.levelgen.feature.configurations.VegetationPatchConfiguration;

import java.util.Set;

/**
 * A patch of another ground that lies where it lies: moss floors, cushion plants. The game's own patch draws from the numbers of
 * the chunk as often as it finds ground to change, so what a neighbour had laid there already moved every further patch of the
 * chunk to another place. This one takes its numbers from its own place, and the surface from the map and not from the crowns
 * of trees that hang over from the next chunk.
 */
public class StandingPatchFeature extends VegetationPatchFeature {
    private static final int SALT = 0x5C02, PLANT = 0x5C03;

    public StandingPatchFeature() {
        super(VegetationPatchConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<VegetationPatchConfiguration> ctx) {
        WorldGenLevel level = ctx.level();
        BlockPos o = ctx.origin();
        BlockPos at = o.atY(ColumnFeatureUtil.mapSurface(o.getX(), o.getZ(), o.getY()));
        RandomSource random = RandomSource.create(Geology.hash(level.getSeed(), at.getX(), 0, at.getZ(), SALT));
        return super.place(new FeaturePlaceContext<>(ctx.topFeature(), level, ctx.chunkGenerator(), random, at, ctx.config()));
    }

    /**
     * What grows on the patch: every column takes its chance by itself. In the game's patch one plant of a neighbour's on it
     * would move the chance of all columns after it. Where two patches overlap both may plant, whichever comes first.
     */
    @Override
    protected void distributeVegetation(FeaturePlaceContext<VegetationPatchConfiguration> ctx, WorldGenLevel level, VegetationPatchConfiguration config, RandomSource random, Set<BlockPos> surface, int xRadius, int zRadius) {
        BlockPos o = ctx.origin();
        for (BlockPos p : surface) {
            RandomSource own = RandomSource.create(Geology.hash(Geology.hash(level.getSeed(), o.getX(), 0, o.getZ(), PLANT), p.getX(), 0, p.getZ(), PLANT));
            if (own.nextFloat() < config.vegetationChance()) placeVegetation(level, config, ctx.chunkGenerator(), own, p);
        }
    }
}
