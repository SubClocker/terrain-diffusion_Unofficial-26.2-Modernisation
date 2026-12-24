package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.village.SettlementFeature;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Chunks that are under way when the server stops. Nobody will see them for now, so closing the world does not wait for land
 * that is not made yet.
 *
 * <p>There is one rule, and it is about where a chunk may be left: only between two steps. Before a step places anything, the
 * land it needs is asked for, and before the decorations all that people have built in reach. Whoever waits for that when the
 * server stops gives the step up. The chunk is then what it was, whole, with what its neighbours have put into it, and the
 * game saves it like any other it has not finished, and goes on with it the next time somebody comes near. A step that has
 * begun to place something waits for whatever it needs and is finished, so no chunk is ever saved that lacks something.
 */
public final class LeftUndone {
    private LeftUndone() {
    }

    /** Takes the chunk to the given status, or gives a future that fails with {@link LocalTerrainProvider.Unwanted}; the chunk is as it was then. */
    public static CompletableFuture<ChunkAccess> step(ServerLevel level, ChunkStatus status, ChunkAccess chunk, Supplier<CompletableFuture<ChunkAccess>> step) {
        if (status.isAfter(ChunkStatus.FEATURES) || !SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) return step.get();
        if (LocalTerrainProvider.worldDropped() || status == ChunkStatus.FEATURES && !planned(chunk.getPos())) return CompletableFuture.failedFuture(new LocalTerrainProvider.Unwanted());
        return step.get();
    }

    /**
     * Has the land under a chunk made, before a step places anything there.
     *
     * @param more blocks to the east and south beyond the chunk that the step looks at too
     * @throws LocalTerrainProvider.Unwanted when the server stops before it is there
     */
    public static void land(ChunkPos chunk, int more) {
        int size = TerrainDiffusionConfig.tileSize(), shift = Integer.numberOfTrailingZeros(size), x = chunk.getMinBlockX(), z = chunk.getMinBlockZ();
        try {
            LocalTerrainProvider.forWorld(() -> {
                for (int tz = z >> shift; tz <= z + 15 + more >> shift; tz++)
                    for (int tx = x >> shift; tx <= x + 15 + more >> shift; tx++)
                        LocalTerrainProvider.getInstance().fetchHeightmap(tz << shift, tx << shift, (tz << shift) + size, (tx << shift) + size);
            });
        } catch (LocalTerrainProvider.Unwanted e) {
            LocalTerrainProvider.refused();   // (nothing was made without it)
            throw e;
        }
    }

    /** Works out what people have built in reach of a chunk. False when the server stopped before all of it was known. */
    private static boolean planned(ChunkPos chunk) {
        try {
            LocalTerrainProvider.forWorld(() -> SettlementFeature.before(chunk.getMinBlockX(), chunk.getMinBlockZ()));
        } catch (LocalTerrainProvider.Unwanted e) {
            // (not all of it is known)
        }
        if (!LocalTerrainProvider.worldDropped()) return true;
        SettlementIndex.missed();   // (nothing is made of it)
        return false;
    }

    /** Whether something failed only because the land for it is not wanted any more. */
    public static boolean unwanted(Throwable e) {
        for (int k = 0; e != null && k < 8; k++, e = e.getCause()) if (e instanceof LocalTerrainProvider.Unwanted) return true;
        return false;
    }
}
