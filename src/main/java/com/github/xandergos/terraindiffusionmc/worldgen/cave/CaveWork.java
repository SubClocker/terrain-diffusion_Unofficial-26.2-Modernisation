package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/**
 * Work that is done once for each key, on one thread of its own, ahead of time or when somebody needs it. Who needs it waits,
 * whichever thread he is, and never does it himself; who comes while it is being done joins that work. What somebody waits for
 * goes before what is made ahead.
 *
 * <p>The work may wait for terrain tiles, as the thread that makes them never waits for this one. It may not ask for other work
 * of the same kind: there is only one thread, which would wait for itself. That is refused.
 *
 * <p>Work that fails is forgotten before those who wait are told, so the next one to ask begins anew. Work that was let go
 * ({@link #clear}, when another world is opened) is begun anew by those who still wait for it.
 */
final class CaveWork<K, V> {
    /** Does the work for one key. */
    interface Maker<K, V> {
        V make(K key) throws Exception;
    }

    private final class Job implements Comparable<Job> {
        final K key;
        final CompletableFuture<V> result = new CompletableFuture<>();
        boolean needed;
        long order, used;

        Job(K key) {
            this.key = key;
        }

        @Override
        public int compareTo(Job o) {
            return needed != o.needed ? needed ? -1 : 1 : Long.compare(order, o.order);
        }
    }

    /** How often somebody who waits looks whether his work is still in hand and still needed. */
    private final long lookMillis;
    private final String name;
    private final int most;
    private final Maker<K, V> maker;
    private final Map<K, Job> jobs = new HashMap<>();
    private final PriorityQueue<Job> queue = new PriorityQueue<>();
    private Job running;
    private Thread thread;
    private long clock;

    /** For checks: a rule left out. 0 none, 1 the asker works it out himself, 2 the work is not handed in, 3 what failed is kept, 4 the thread may wait for itself, 5 no one looks after lost work, 6 who waits does not notice that nobody needs it. */
    int without;

    /** @param most how many results are kept */
    CaveWork(String name, int most, long lookMillis, Maker<K, V> maker) {
        this.name = name;
        this.most = most;
        this.lookMillis = lookMillis;
        this.maker = maker;
    }

    /** Has a key worked out when there is nothing more urgent. Never waits. */
    void ahead(K key) {
        hand(key, false);
    }

    /** The result if it is there, else null. Never waits and hands in nothing. */
    V known(K key) {
        synchronized (jobs) {
            Job j = jobs.get(key);
            if (j == null || !j.result.isDone() || j.result.isCompletedExceptionally()) return null;
            j.used = ++clock;
            return j.result.join();
        }
    }

    /** The result for a key; waits for it if it is not there yet, also when another world is opened meanwhile. */
    V get(K key) {
        return get(key, () -> true);
    }

    /** As {@link #get(Object)}, but null soon after {@code wanted} says that nobody needs it any more, if it is not there by then. */
    V get(K key, BooleanSupplier wanted) {
        if (without != 4 && Thread.currentThread() == thread) throw new IllegalStateException(name + ": " + key + " asked for by the thread that would have to make it");
        if (without == 1) try {
            return maker.make(key);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        while (true) {
            Job j = hand(key, true);
            try {
                while (true) {
                    try {
                        return j.result.get(lookMillis, TimeUnit.MILLISECONDS);
                    } catch (TimeoutException e) {
                        if (without != 6 && !wanted.getAsBoolean()) return null;
                        lookAfter(j);
                    }
                }
            } catch (CancellationException e) {
                if (!wanted.getAsBoolean()) return null;
                // (let go: once more, for the world that is open now)
            } catch (ExecutionException e) {
                if (!wanted.getAsBoolean()) return null;
                throw new IllegalStateException(name + ": " + key + " failed", e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(name + ": " + key + " no longer waited for", e);
            }
        }
    }

    /** Forgets everything. What is under way is of no use to anybody any more. */
    void clear() {
        Job[] all;
        synchronized (jobs) {
            all = jobs.values().toArray(new CaveWork.Job[0]);
            jobs.clear();
            queue.clear();
        }
        for (Job j : all) j.result.cancel(false);   // (no effect on those that are done)
    }

    private Job hand(K key, boolean needed) {
        synchronized (jobs) {
            Job j = jobs.get(key);
            if (j == null) {
                j = new Job(key);
                j.needed = needed;
                j.order = ++clock;
                jobs.put(key, j);
                if (without != 2) queue(j);
            } else if (needed && !j.needed && queue.remove(j)) {
                j.needed = true;
                queue(j);
            }
            j.used = ++clock;
            return j;
        }
    }

    private void queue(Job j) {
        queue.add(j);
        if (thread == null) {
            thread = new Thread(this::run, name);
            thread.setDaemon(true);
            thread.start();
        }
        jobs.notifyAll();
    }

    /** Somebody has waited for a while: work that is neither waiting for its turn nor under way was lost and is handed in again. */
    private void lookAfter(Job j) {
        if (without == 5) return;
        synchronized (jobs) {
            if (jobs.get(j.key) == j && !j.result.isDone() && j != running && !queue.contains(j)) queue(j);
        }
    }

    private void run() {
        while (true) {
            Job j;
            synchronized (jobs) {
                running = null;
                while (queue.isEmpty()) {
                    try {
                        jobs.wait();
                    } catch (InterruptedException e) {
                        // (nobody has reason to: goes on)
                    }
                }
                j = running = queue.poll();
            }
            try {
                V v = maker.make(j.key);
                synchronized (jobs) {
                    j.result.complete(v);
                    drop();
                }
            } catch (Throwable e) {
                synchronized (jobs) {
                    if (without != 3) jobs.remove(j.key, j);
                }
                j.result.completeExceptionally(e);
            }
        }
    }

    /** Lets go of the results that nobody asked for the longest while. */
    private void drop() {
        int done = 0;
        for (Job j : jobs.values()) if (j.result.isDone()) done++;
        for (; done > most; done--) {
            Job oldest = null;
            for (Iterator<Job> i = jobs.values().iterator(); i.hasNext(); ) {
                Job j = i.next();
                if (j.result.isDone() && (oldest == null || j.used < oldest.used)) oldest = j;
            }
            jobs.remove(oldest.key);
        }
    }
}
