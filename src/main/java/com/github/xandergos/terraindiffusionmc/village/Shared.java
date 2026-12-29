package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.util.concurrent.CompletableFuture;

/**
 * Something that the first who needs it works out while the others wait. The first may be let go when the world is closed
 * ({@link LocalTerrainProvider#letGo}); who waits and is not let go himself, as he is finishing a chunk, then has to work it out
 * himself, or the chunk would lack it for good. The same where the first worked ahead of time and something was missing. While
 * somebody waits, work ahead of time no longer lets the tiles go first.
 */
final class Shared<T> extends CompletableFuture<T> {
    /** Who works it out, if ahead of time. */
    private final LocalTerrainProvider.Behind early = LocalTerrainProvider.Behind.mine();
    private volatile boolean unfinished;

    /** The first is through; nobody may find this any more if something is missing. */
    void done(T made, boolean lacks) {
        unfinished = lacks && (early != null || LocalTerrainProvider.letGo());
        complete(made);
    }

    /** Whether it is worked out ahead of time. */
    boolean early() {
        return early != null;
    }

    @Override
    public T join() {
        if (early != null && !isDone()) early.hurry();
        return super.join();
    }

    /** Whether the calling thread is to work it out itself, as something is missing only because of who was the first. Waits for him. */
    boolean again() {
        join();
        return unfinished && !LocalTerrainProvider.letGo() && (early == null || early != LocalTerrainProvider.Behind.mine());
    }
}
