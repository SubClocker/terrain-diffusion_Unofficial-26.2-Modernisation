package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.function.Supplier;

/**
 * The game's searches for a structure that nobody asked for by a command: a cartographer's maps, a dolphin on its way to a
 * wreck, the map in a wreck's chest. They look through up to a hundred rings of places, and at every place of a chunk that is
 * not stored yet they ask our terrain what stands there. The server's thread waited for the terrain models at each of them.
 * While such a search runs, only places are looked at whose chunk is stored or whose terrain is at hand. Where all of it is,
 * the search finds what the game finds.
 */
public final class KnownSearch {
    /** Whoever asks whether a structure can stand in a chunk looks no farther than this many blocks from its middle. */
    private static final int REACH = 64;
    private static final ThreadLocal<Boolean> RUNNING = ThreadLocal.withInitial(() -> false);

    private KnownSearch() {
    }

    /** What {@code search} finds on known ground; in worlds that are not this mod's, what it finds. */
    public static BlockPos of(ServerLevel level, Supplier<BlockPos> search) {
        if (RUNNING.get() || !SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) return search.get();
        RUNNING.set(true);
        try {
            return search.get();
        } finally {
            RUNNING.set(false);
        }
    }

    /** Whether the search that is running on this thread passes a chunk by, because its terrain would have to be made. */
    public static boolean passesBy(int chunkX, int chunkZ) {
        int x = (chunkX << 4) + 8, z = (chunkZ << 4) + 8;
        return RUNNING.get() && !LocalTerrainProvider.atHand(x - REACH, z - REACH, x + REACH, z + REACH);
    }
}
