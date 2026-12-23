package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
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

    /** Whether every chunk within {@code reach} blocks of a block is finished: for whoever looks around a place. */
    public static boolean around(ServerLevel level, BlockPos pos, int reach) {
        for (int cz = pos.getZ() - reach >> 4; cz <= pos.getZ() + reach >> 4; cz++)
            for (int cx = pos.getX() - reach >> 4; cx <= pos.getX() + reach >> 4; cx++)
                if (level.getChunkSource().getChunkNow(cx, cz) == null) return false;
        return true;
    }

    /**
     * Whether every chunk with a block column from (x0, z0) to (x1, z1) is finished, for what the game itself does near its
     * players: in worlds that are not this mod's the answer is always yes, so that nothing changes there.
     */
    public static boolean land(ServerLevel level, int x0, int z0, int x1, int z1) {
        for (int x = x0 >> 4; x <= x1 >> 4; x++)
            for (int z = z0 >> 4; z <= z1 >> 4; z++)
                if (!at(level, x << 4, z << 4)) return !SeaLevelShift.isOurs(level.getChunkSource().getGenerator());
        return true;
    }

    /** As {@link #land}, for what lies within {@code by} blocks of a place. */
    public static boolean landAround(ServerLevel level, BlockPos pos, int by) {
        return land(level, pos.getX() - by, pos.getZ() - by, pos.getX() + by, pos.getZ() + by);
    }

    /**
     * Whether the terrain tiles within {@code reach} blocks of column (x, z) are at hand. Tiles are kept only while the game
     * runs: in a world that is opened again the land is there, but not the tiles it was made from, and whoever asks for one
     * waits until the terrain models have made it anew. The server's thread asks here first. What is missing is made in the
     * background, so that a later question finds it. From any thread; never waits.
     */
    public static boolean terrain(int x, int z, int reach) {
        if (LocalTerrainProvider.atHand(x - reach, z - reach, x + reach, z + reach)) return true;
        LocalTerrainProvider.requestTiles(x - reach, z - reach, x + reach, z + reach);
        return false;
    }
}
