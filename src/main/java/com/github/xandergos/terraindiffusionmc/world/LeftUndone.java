package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chunks that may lack something because it could not be worked out while the server stopped, as the terrain models end with
 * the game. They are not saved: the world keeps what it had there, mostly nothing, and they are made anew, whole, the next
 * time somebody comes near.
 *
 * <p>Plans and roads are worked out by one thread and shared by all, so once a single chunk was told less than there is,
 * every chunk whose decoration ends after that is left out.
 *
 * <p>The chunk itself carries the mark, not its place: Distant Horizons decorates chunks of its own, which may lie where the
 * world has one that somebody has built in. Nobody has been in a marked one, as it is not finished before the players are gone.
 */
public final class LeftUndone {
    /** What every chunk has: whether it is being decorated, or is left as it is. */
    public interface Mark {
        boolean terrainDiffusionMc$undone();

        void terrainDiffusionMc$undone(boolean undone);
    }

    private record Place(ResourceKey<Level> level, long chunk) {
    }

    /** Those that were not saved. */
    private static final Set<Place> REFUSED = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<boolean[]> DECORATING = ThreadLocal.withInitial(() -> new boolean[1]);
    private static volatile boolean stopping, doubt;

    private LeftUndone() {
    }

    /** The server stops: from now on what cannot be worked out is not a matter of the next try. */
    public static void stop() {
        stopping = true;
    }

    /** This thread begins to decorate a chunk. */
    public static void begin(ChunkAccess chunk) {
        DECORATING.get()[0] = true;
        ((Mark) chunk).terrainDiffusionMc$undone(true);
    }

    /** This thread was told less than there is, or gave something up. */
    public static void toldLess() {
        if (stopping && DECORATING.get()[0]) doubt = true;
    }

    /** This thread has decorated a chunk. One where it fails on the way keeps its mark: it is half done. */
    public static void end(ChunkAccess chunk) {
        DECORATING.get()[0] = false;
        if (!doubt) ((Mark) chunk).terrainDiffusionMc$undone(false);
    }

    /** Whether a chunk must not be saved; its creatures are then not saved either ({@link #refused}). */
    public static boolean refuse(ServerLevel level, ChunkAccess chunk) {
        if (!stopping) return false;
        ChunkAccess c = chunk instanceof ImposterProtoChunk i ? i.getWrapped() : chunk;
        if (!((Mark) c).terrainDiffusionMc$undone()) return false;
        REFUSED.add(new Place(level.dimension(), chunk.getPos().pack()));
        return true;
    }

    /** Whether the chunk there was not saved. */
    public static boolean refused(ServerLevel level, ChunkPos chunk) {
        return stopping && REFUSED.contains(new Place(level.dimension(), chunk.pack()));
    }

    /** The server has stopped. */
    public static void closed() {
        if (!REFUSED.isEmpty()) LoggerFactory.getLogger(LeftUndone.class).info("{} chunks were not saved, as not everything in them could be worked out while the world was closed. They are made anew the next time", REFUSED.size());
        REFUSED.clear();
        stopping = doubt = false;
    }
}
