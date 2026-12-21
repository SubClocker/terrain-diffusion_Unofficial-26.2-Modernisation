package com.github.xandergos.terraindiffusionmc.explorer;

import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/**
 * The explorer's own small pool for the CPU work of its server-side layers and exports (weather grids, rows of
 * pixels): low-priority daemon threads, at most half the cores (and at most 4), so a render never crowds out the game
 * server or the terrain pipeline's inference thread. The pipeline is never called from here: anything that needs
 * tiles gathers them on the calling thread first, through the explorer's caches.
 */
final class ExplorerPool {
    private ExplorerPool() {}

    static final int THREADS = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));

    private static final ForkJoinPool POOL = new ForkJoinPool(THREADS, p -> {
        ForkJoinWorkerThread t = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p);
        t.setName("terrain-explorer-render-" + t.getPoolIndex());
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    }, null, false);

    /** Runs {@code row} for 0..n-1 on the pool and waits (rows in any order; the consumer must be thread-safe). */
    static void parallelRows(int n, IntConsumer row) {
        if (n <= 1 || THREADS == 1) {
            for (int r = 0; r < n; r++) row.accept(r);
            return;
        }
        if (Thread.currentThread() instanceof ForkJoinWorkerThread w && w.getPool() == POOL) {   // already on the pool: fork from here
            IntStream.range(0, n).parallel().forEach(row);
            return;
        }
        POOL.submit(() -> IntStream.range(0, n).parallel().forEach(row)).join();
    }
}
