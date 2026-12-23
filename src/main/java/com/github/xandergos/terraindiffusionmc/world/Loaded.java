package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Whether the land at a place is there to be asked about, without waiting for it.
 *
 * <p>On a server {@code hasChunk} and {@code isLoaded} only say that a chunk is wanted. A height or a block asked of a
 * chunk that is wanted but not finished holds the server's thread until it has been made, which takes seconds where the
 * terrain models have to run first: the whole game stands still meanwhile.
 */
public final class Loaded {
    private Loaded() {
    }

    /** True once the chunk of block column (x, z) is finished. For the server's thread; false on any other. */
    public static boolean at(ServerLevel level, int x, int z) {
        return level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null;
    }

    /** As {@link #at(ServerLevel, int, int)}, for a block. */
    public static boolean at(ServerLevel level, BlockPos pos) {
        return at(level, pos.getX(), pos.getZ());
    }
}
