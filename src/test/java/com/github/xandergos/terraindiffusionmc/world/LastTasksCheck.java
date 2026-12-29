package com.github.xandergos.terraindiffusionmc.world;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicIntegerArray;

/** {@link LastTasks}: in order, each once, on the thread that empties the queue; and neither a failing nor an endless task holds it up. */
public final class LastTasksCheck {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) failed++;
    }

    private static final List<String> SAID = Collections.synchronizedList(new ArrayList<>());

    private static int run(Queue<Runnable> q, boolean onlyAwaited) {
        return LastTasks.run(q, t -> t, onlyAwaited, Runnable::run, SAID::add);
    }

    /** A task of its own class that takes its time. */
    private static final class SlowOne implements Runnable {
        @Override
        public void run() {
            try {
                Thread.sleep(LastTasks.LONG_MILLIS + 1000);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Queue<Runnable> q = new ConcurrentLinkedQueue<>();
        List<Integer> seen = new ArrayList<>();
        List<Integer> wanted = new ArrayList<>();
        Thread here = Thread.currentThread();
        boolean[] elsewhere = {false};
        for (int i = 0; i < 1000; i++) {
            int n = i;
            wanted.add(n);
            q.add(() -> {
                seen.add(n);
                elsewhere[0] |= Thread.currentThread() != here;
                if (n == 300) throw new IllegalStateException("on purpose, for the check");
                if (n == 600) throw new StackOverflowError("on purpose, for the check");
            });
        }
        check(run(q, false) == 1000 && seen.equals(wanted) && q.isEmpty() && !elsewhere[0], "1,000 tasks run in their order, each once, two of them failing");
        check(run(q, false) == 0, "nothing waiting, nothing run");

        int[] again = {0};
        q.add(new Runnable() {
            @Override
            public void run() {
                again[0]++;
                q.add(this);
            }
        });
        check(run(q, false) == 1 && again[0] == 1 && q.size() == 1, "a task that hands itself over again is run once and waits");
        q.clear();

        AtomicBoolean plain = new AtomicBoolean();
        q.add(() -> plain.set(true));
        CompletableFuture<Void> waitedFor = CompletableFuture.supplyAsync(() -> null, q::add), also = CompletableFuture.runAsync(() -> { }, q::add);
        check(run(q, true) == 2 && waitedFor.isDone() && also.isDone() && !plain.get() && q.isEmpty(), "at the end only what somebody may wait for is run");

        // four threads hand over while the queue is emptied again and again: nothing is lost, nothing comes twice, and each thread's own come in order
        int each = 50_000;
        AtomicIntegerArray times = new AtomicIntegerArray(4 * each);
        int[] last = {-1, -1, -1, -1};
        boolean[] mixed = {false};
        Thread[] givers = new Thread[4];
        for (int g = 0; g < 4; g++) {
            int who = g;
            givers[g] = new Thread(() -> {
                for (int i = 0; i < each; i++) {
                    int n = i;
                    q.add(() -> {
                        times.incrementAndGet(who * each + n);
                        mixed[0] |= n <= last[who];
                        last[who] = n;
                    });
                }
            });
            givers[g].start();
        }
        int run = 0;
        for (boolean on = true; on; ) {
            on = false;
            for (Thread g : givers) on |= g.isAlive();
            run += run(q, false);
        }
        int wrong = 0;
        for (int i = 0; i < times.length(); i++) if (times.get(i) != 1) wrong++;
        check(run == 4 * each && wrong == 0 && !mixed[0], "200,000 tasks from four threads while the queue is emptied: " + run + " run, " + wrong + " not exactly once");
        check(SAID.isEmpty(), "nothing is said about any of these");

        // a task that takes its time: named while it runs and afterwards; written as a class, as a lambda, and one that somebody waits for
        q.add(() -> { });
        q.add(new SlowOne());
        run(q, false);
        String all = String.join(" | ", SAID);
        check(SAID.size() == 2 && SAID.get(0).contains("LastTasksCheck$SlowOne.run") && SAID.get(1).contains("2 task(s)") && SAID.get(1).endsWith("LastTasksCheck$SlowOne"), "a slow task is named while it runs and afterwards: " + all);
        SAID.clear();
        q.add(() -> new SlowOne().run());
        run(q, false);
        check(SAID.size() == 2 && SAID.get(1).endsWith("world.LastTasksCheck"), "a slow lambda is named by the class it stands in: " + String.join(" | ", SAID));
        SAID.clear();
        CompletableFuture.runAsync(new SlowOne(), q::add);
        run(q, true);
        check(SAID.size() == 2 && SAID.get(0).contains("LastTasksCheck$SlowOne.run"), "a slow one that somebody waits for is named by its place: " + String.join(" | ", SAID));
        if (failed > 0) {
            System.out.println(failed + " FAILED");
            System.exit(1);
        }
        System.out.println("LastTasksCheck: all passed");
    }
}
