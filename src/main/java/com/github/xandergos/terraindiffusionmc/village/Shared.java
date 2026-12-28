package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.util.concurrent.CompletableFuture;

/**
 * Something that the first who needs it works out while the others wait. The first may be let go when the world is closed
 * ({@link LocalTerrainProvider#letGo}); who waits and is not let go himself, as he is finishing a chunk, then has to work it out
 * himself, or the chunk would lack it for good.
 */
final class Shared<T> extends CompletableFuture<T> {
    private volatile boolean letGo;

    /** The first is through; nobody may find this any more if something is missing. */
    void done(T made, boolean lacks) {
        letGo = lacks && LocalTerrainProvider.letGo();
        complete(made);
    }

    /** Whether the calling thread is to work it out itself, as something is missing only because the first was let go. Waits for the first. */
    boolean again() {
        join();
        return letGo && !LocalTerrainProvider.letGo();
    }
}
