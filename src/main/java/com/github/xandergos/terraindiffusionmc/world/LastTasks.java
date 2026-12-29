package com.github.xandergos.terraindiffusionmc.world;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * What other threads have handed to the server's thread when it stops. The game runs a task while there is time left before the
 * next tick, or once it is more than three ticks old. A server that is behind never has time left; and when it stops, its ticks
 * are no longer counted, and it takes what is still waiting only if a look at all levels took less than a millisecond. A task
 * that finds no such moment is never run, and whoever waits for it waits for ever: the window hands over a task and waits for
 * it each time a world is left, so it stayed at "Saving world" although all had been saved.
 *
 * <p>So nothing is left waiting: all of it is run just before the server counts as stopped, and what slipped in after that just
 * before the last saving. From then on the game runs a task on the thread that hands it over.
 */
public final class LastTasks {
    private static final Logger LOG = LoggerFactory.getLogger(LastTasks.class);
    /** When all of it takes longer than this, the log says whose task it is. */
    static final long LONG_MILLIS = 1000;

    private LastTasks() {}

    /** All that is waiting now, before the last saving. */
    public static <T> void run(Queue<T> waiting, Function<? super T, Runnable> inner, Consumer<? super T> how) {
        run(waiting, inner, false, how, LOG::info);
    }

    /** After the last saving: only what somebody may be waiting for. The rest is thrown away, as the game itself leaves it. */
    public static <T> void runAwaited(Queue<T> waiting, Function<? super T, Runnable> inner, Consumer<? super T> how) {
        int run = run(waiting, inner, true, how, LOG::info);
        if (run > 0) LOG.warn("Closing the world: {} task(s) came in so late that they were run after the last saving, because somebody may be waiting for them; what they changed in the world is not saved", run);
    }

    /**
     * Takes out what is waiting now and runs it, in the order in which it was handed over. What is handed over meanwhile is left:
     * a task that hands itself over again each time would hold the server up for good. A task that fails holds nobody up either;
     * the world must be saved.
     *
     * @param inner what was handed over, without what the game has put around it
     * @return how many were run
     */
    static <T> int run(Queue<T> waiting, Function<? super T, Runnable> inner, boolean onlyAwaited, Consumer<? super T> how, Consumer<String> say) {
        int left = waiting.size();
        if (left == 0) return 0;
        long begun = System.nanoTime(), most = 0;
        String longest = "";
        Thread server = Thread.currentThread();
        AtomicBoolean over = new AtomicBoolean();
        // said while it is still going on: a task that never ends must show in the log, too
        CompletableFuture.delayedExecutor(LONG_MILLIS, TimeUnit.MILLISECONDS).execute(() -> {
            StackTraceElement[] at = server.getStackTrace();
            if (!over.get()) say.accept("Closing the world: a task handed to the server keeps it from being saved; the server is at " + place(at));
        });
        int run = 0;
        for (; left > 0; left--) {
            T task = waiting.poll();
            if (task == null) break;
            Runnable what = inner.apply(task);
            if (onlyAwaited && !awaited(what)) continue;
            run++;
            long t = System.nanoTime();
            try {
                how.accept(task);
            } catch (Throwable e) {   // (the game itself has written down and passed over all but the worst)
                LOG.error("A task failed while the server stops; the world is saved all the same", e);
            }
            t = System.nanoTime() - t;
            if (t > most) {
                most = t;
                longest = whose(what);
            }
        }
        over.set(true);
        long all = (System.nanoTime() - begun) / 1_000_000L;
        if (all > LONG_MILLIS) say.accept("Closing the world: " + run + " task(s) handed to the server were run first and took " + all + " ms, the longest " + most / 1_000_000L + " ms: " + longest);
        return run;
    }

    /** Whether somebody may be waiting for this task to be done ({@code BlockableEventLoop.submit} and {@code executeBlocking}). */
    static boolean awaited(Runnable task) {
        return task instanceof CompletableFuture.AsynchronousCompletionTask;
    }

    /** The class that wrote the task; Java does not tell it for one that is waited for. */
    private static String whose(Runnable task) {
        if (awaited(task)) return "one that somebody waits for";
        String name = task.getClass().getName();
        int lambda = name.indexOf("$$Lambda");
        return lambda < 0 ? name : name.substring(0, lambda);
    }

    /** The innermost place that belongs neither to Java nor to the game; the innermost of all if there is none. */
    static String place(StackTraceElement[] at) {
        for (StackTraceElement e : at) {
            String c = e.getClassName();
            if (!c.startsWith("java.") && !c.startsWith("jdk.") && !c.startsWith("sun.") && !c.startsWith("net.minecraft.") && !c.startsWith("com.mojang.") && !c.equals(LastTasks.class.getName())) return e.toString();
        }
        return at.length == 0 ? "its end" : at[0].toString();
    }
}
