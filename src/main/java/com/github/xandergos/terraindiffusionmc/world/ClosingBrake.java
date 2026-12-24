package com.github.xandergos.terraindiffusionmc.world;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.locks.LockSupport;
import java.util.function.IntSupplier;

/**
 * A brake on the saving of a world that is being closed. The game turns every chunk in memory into its stored form and hands
 * them all to the thread that writes the files, which begins to write only when it has been handed the last one. A chunk of
 * 24 sections is small in that form; at the scales with 176 sections it is some 230 KB, and a view distance of 16 has far
 * more than two thousand chunks in memory: half a gigabyte, just when the memory is full. While you play the game has such a
 * brake itself ({@code ChunkMap.saveChunksEagerly}).
 *
 * <p>What it waits for is done by the threads that pack and write chunks; none of it needs the server's thread, which waits
 * here. If they come to a stop all the same, the brake lets go for good and the game saves as it always did.
 */
public final class ClosingBrake {
    private static final Logger LOG = LoggerFactory.getLogger(ClosingBrake.class);
    /** So many chunks at most are on their way to the files. */
    public static final int CHUNKS = 64;
    /** Without a single chunk written for this long, the brake lets go. */
    public static final long PATIENCE_NANOS = 30_000_000_000L;

    private final IntSupplier underWay;
    private final long patience;
    private volatile boolean gone;

    /** @param underWay how many chunks have been handed over and not been written yet */
    public ClosingBrake(IntSupplier underWay) {
        this(underWay, PATIENCE_NANOS);
    }

    ClosingBrake(IntSupplier underWay, long patience) {
        this.underWay = underWay;
        this.patience = patience;
    }

    /** Before the next chunk is handed over, on the only thread that hands any over: waits until there is room for it. */
    public void next() {
        int last = Integer.MAX_VALUE;
        long since = System.nanoTime();
        for (int n; !gone && (n = underWay.getAsInt()) >= CHUNKS; LockSupport.parkNanos(200_000L)) {
            if (n < last) {
                last = n;
                since = System.nanoTime();
            } else if (System.nanoTime() - since > patience) {
                letGo("no chunk was written for " + patience / 1_000_000_000L + " s");
            }
        }
    }

    /** From here on it holds nobody up any more. */
    public void letGo(String why) {
        if (gone) return;
        gone = true;
        LOG.warn("Closing the world: {}. The remaining chunks are saved without waiting for one another, which takes more memory", why);
    }
}
