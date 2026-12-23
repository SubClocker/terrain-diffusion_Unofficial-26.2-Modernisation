package com.github.xandergos.terraindiffusionmc.world;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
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
 */
public final class LeftUndone {
    private record Place(ResourceKey<Level> level, long chunk) {
    }

    /** Those that are being decorated, and those that are left as they are. */
    private static final Set<Place> CHUNKS = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<boolean[]> DECORATING = ThreadLocal.withInitial(() -> new boolean[1]);
    private static volatile boolean stopping, doubt;

    private LeftUndone() {
    }

    /** The server stops: from now on what cannot be worked out is not a matter of the next try. */
    public static void stop() {
        stopping = true;
    }

    /** This thread begins to decorate a chunk. */
    public static void begin(ServerLevel level, ChunkPos chunk) {
        DECORATING.get()[0] = true;
        CHUNKS.add(new Place(level.dimension(), chunk.pack()));
    }

    /** This thread was told less than there is, or gave something up. */
    public static void toldLess() {
        if (stopping && DECORATING.get()[0]) doubt = true;
    }

    /** This thread has decorated a chunk. One where it fails on the way stays in the list: it is half done. */
    public static void end(ServerLevel level, ChunkPos chunk) {
        DECORATING.get()[0] = false;
        if (!doubt) CHUNKS.remove(new Place(level.dimension(), chunk.pack()));
    }

    /** Whether a chunk must not be saved, nor the creatures in it. */
    public static boolean is(ServerLevel level, ChunkPos chunk) {
        return stopping && CHUNKS.contains(new Place(level.dimension(), chunk.pack()));
    }

    /** The server has stopped. */
    public static void closed() {
        if (!CHUNKS.isEmpty()) LoggerFactory.getLogger(LeftUndone.class).info("{} chunks were not saved, as not everything in them could be worked out while the world was closed. They are made anew the next time", CHUNKS.size());
        CHUNKS.clear();
        stopping = doubt = false;
    }
}
