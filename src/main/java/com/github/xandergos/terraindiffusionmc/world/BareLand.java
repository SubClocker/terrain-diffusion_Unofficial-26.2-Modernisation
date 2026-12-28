package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * How high the land of an unfinished chunk is without what stands on it. Such a chunk keeps these heights on disk (see
 * {@code UnfinishedChunkHeightsMixin}); one that was stored before it did gets them back from its blocks, and the trees that
 * reach into it from decorated neighbours are no land.
 */
public final class BareLand {
    /** The two heights that only unfinished chunks have. */
    public static final Set<Heightmap.Types> HEIGHTS = Set.of(Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG);

    private BareLand() {
    }

    /** For a chunk just read from disk: works out the heights it lacks, if it still waits to be decorated. */
    public static void restore(ChunkAccess chunk) {
        if (chunk.getPersistedStatus() != ChunkStatus.CARVERS) return;
        EnumSet<Heightmap.Types> lacking = EnumSet.noneOf(Heightmap.Types.class);
        for (Heightmap.Types type : HEIGHTS) if (!chunk.hasPrimedHeightmap(type)) lacking.add(type);
        if (lacking.isEmpty()) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ(), min = chunk.getMinY();
        int section = chunk.getHighestFilledSectionIndex(), from = section < 0 ? min - 1 : (chunk.getSectionYFromSectionIndex(section) << 4) + 15;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Heightmap.Types type : lacking) {
            Heightmap heights = chunk.getOrCreateHeightmapUnprimed(type);
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    pos.set(x0 + x, 0, z0 + z);
                    int top = top(y -> chunk.getBlockState(pos.setY(y)), from, min, type);
                    if (top >= min) heights.update(x, top, z, chunk.getBlockState(pos.setY(top)));
                }
            }
        }
    }

    /** The highest block of a column that is land (or, for the surface, water), or one below {@code min}. */
    public static int top(IntFunction<BlockState> column, int from, int min, Heightmap.Types type) {
        for (int y = from; y >= min; y--) {
            BlockState s = column.apply(y);
            if (type.isOpaque().test(s) && !standsOnLand(s)) return y;
        }
        return min - 1;
    }

    /** Whether a block is part of a tree, or hangs from one, or lies loose on the ground. */
    private static boolean standsOnLand(BlockState s) {
        if (s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.getBlock() instanceof LivingWoodBlock) return true;
        if (s.is(Blocks.MANGROVE_ROOTS) || s.is(Blocks.BEE_NEST) || s.is(Blocks.MUSHROOM_STEM) || s.is(Blocks.RED_MUSHROOM_BLOCK)
                || s.is(Blocks.BROWN_MUSHROOM_BLOCK)) return true;
        return !s.blocksMotion() && s.getFluidState().isEmpty() && !s.is(Blocks.POWDER_SNOW);
    }
}
