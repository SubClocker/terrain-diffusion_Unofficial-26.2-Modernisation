package com.github.xandergos.terraindiffusionmc.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.BlockColumnFeature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.BlockColumnConfiguration;

/**
 * A column of blocks that stands on the ground by itself: needles of a stone forest, hoodoos, pedestals, termite mounds,
 * spatter cones, tussocks. The game's own block column begins at the height that the chunks have at the moment, so a needle
 * near a border stood on one of the next chunk if that was made first, and on the ground if not. This one begins at the ground
 * of the map, and its height and rock come from the place: the land is the same whichever way one comes.
 */
public class StandingColumnFeature extends BlockColumnFeature {
    private static final int SALT = 0x5C01;

    public StandingColumnFeature() {
        super(BlockColumnConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<BlockColumnConfiguration> ctx) {
        WorldGenLevel level = ctx.level();
        BlockPos o = ctx.origin();
        BlockPos at = o.atY(ColumnFeatureUtil.mapGround(o.getX(), o.getZ(), o.getY()));
        if (!level.getBlockState(at.below()).isSolid()) return false;   // the mouth of a cave, a hollow or a pool
        RandomSource random = RandomSource.create(Geology.hash(level.getSeed(), at.getX(), 0, at.getZ(), SALT));
        return super.place(new FeaturePlaceContext<>(ctx.topFeature(), level, ctx.chunkGenerator(), random, at, ctx.config()));
    }
}
