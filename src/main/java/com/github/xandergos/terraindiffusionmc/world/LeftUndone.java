package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.village.SettlementFeature;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveWays;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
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
        if (LocalTerrainProvider.worldDropped()) return CompletableFuture.failedFuture(new LocalTerrainProvider.Unwanted());
        // (a chunk from the world's folder passes through all steps up to where it was saved, and they do nothing: that takes no land)
        if (!chunk.getPersistedStatus().isBefore(status)) return step.get();
        if (status == ChunkStatus.FEATURES && (!planned(chunk.getPos()) || !CaveWays.ready(chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ()))) return CompletableFuture.failedFuture(new LocalTerrainProvider.Unwanted());
        return status == ChunkStatus.STRUCTURE_STARTS ? structures(chunk, step) : status == ChunkStatus.CARVERS ? caves(step) : step.get();
    }

    /** Caves are worked out before the first block of a chunk is dug. Whoever waits for that when the server stops says so ({@code worldgen.cave.CaveCarver}). */
    static CompletableFuture<ChunkAccess> caves(Supplier<CompletableFuture<ChunkAccess>> step) {
        try {
            return step.get();
        } catch (RuntimeException e) {
            if (!unwanted(e)) throw e;
            return CompletableFuture.failedFuture(new LocalTerrainProvider.Unwanted());
        }
    }

    /**
     * Where the game's own structures begin. Which land that takes is known only on the way, so it is let go in the middle, and
     * the chunk gets the beginnings back that it had before: none, or those of its last try, which would come out the same.
     */
    private static CompletableFuture<ChunkAccess> structures(ChunkAccess chunk, Supplier<CompletableFuture<ChunkAccess>> step) {
        Map<Structure, StructureStart> before = Map.copyOf(chunk.getAllStarts());
        AtomicReference<CompletableFuture<ChunkAccess>> done = new AtomicReference<>();
        LocalTerrainProvider.refused();   // (what came before this does not count)
        try {
            LocalTerrainProvider.forWorld(() -> done.set(step.get()));
            if (!LocalTerrainProvider.refused()) return done.get();
        } catch (RuntimeException e) {
            if (!LocalTerrainProvider.refused() && !unwanted(e)) throw e;
        }
        chunk.setAllStarts(before);
        return CompletableFuture.failedFuture(new LocalTerrainProvider.Unwanted());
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
