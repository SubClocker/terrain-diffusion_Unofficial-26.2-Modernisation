package com.github.xandergos.terraindiffusionmc.pipeline;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;

/**
 * Self-checking test (run its main with a folder for a game, which is made if need be; {@code gradle behindCheck}): the
 * queue of the terrain models. Work done ahead of time waits behind the game's tiles, goes first once somebody waits for
 * it, and ends when the world is closed. What may turn out not to be needed waits behind everything else.
 */
public class BehindCheck {
    private static int bad;
    private static final List<String> ran = Collections.synchronizedList(new ArrayList<>());
    private static ExecutorService queue;
    private static Constructor<?> job;
    private static Method submit;
    /** Of the thread {@link #ahead} made last. */
    private static LocalTerrainProvider.Behind behind;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static Callable<Void> note(String s) {
        return () -> {
            ran.add(s);
            return null;
        };
    }

    private static void tile(Callable<Void> c) throws Exception {
        queue.execute((Runnable) job.newInstance(c, 1));
    }

    private static int waiting() {
        return ((java.util.concurrent.ThreadPoolExecutor) queue).getQueue().size();
    }

    /** A thread working ahead of time that asks for {@code n} things one after the other; what ended it goes to {@code end}. */
    private static Thread ahead(int n, List<Throwable> end) {
        return ahead(n, end, "ahead", LocalTerrainProvider.Behind::open, () -> {
        });
    }

    private static Thread ahead(int n, List<Throwable> end, String name, java.util.function.Function<Thread, LocalTerrainProvider.Behind> place, Runnable first) {
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        Thread t = new Thread(() -> {
            try {
                first.run();
                for (int k = 0; k < n; k++) submit.invoke(null, note(name + k));
            } catch (InvocationTargetException e) {
                end.add(e.getCause());
            } catch (IllegalAccessException e) {
                end.add(e);
            } finally {
                b[0].close();
            }
        });
        behind = b[0] = place.apply(t);
        return t;
    }

    /** The queue's thread is held until the returned latch opens. */
    private static CountDownLatch hold() throws Exception {
        CountDownLatch go = new CountDownLatch(1), in = new CountDownLatch(1);
        tile(() -> {
            in.countDown();
            go.await();
            return null;
        });
        in.await();
        ran.clear();   // (now nothing of the step before is left in the queue)
        return go;
    }

    private static void until(int n) throws Exception {
        for (int k = 0; k < 500 && waiting() != n; k++) Thread.sleep(10);
    }

    /** Waits until so many things have run: what was asked for last may still be under way when its asker has ended. */
    private static void ranAll(int n) throws Exception {
        for (int k = 0; k < 500 && ran.size() < n; k++) Thread.sleep(10);
    }

    /** The loader's folders, which the config asks for. */
    static void game(java.nio.file.Path dir) throws ReflectiveOperationException {
        Class<?> loader = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object it = loader.getField("INSTANCE").get(null);
        java.lang.reflect.Method m = loader.getDeclaredMethod("setGameDir", java.nio.file.Path.class);
        m.setAccessible(true);
        m.invoke(it, dir);
        java.lang.reflect.Field f = loader.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(it, dir.resolve("config"));
    }

    private static int place(String name) throws ReflectiveOperationException {
        var f = LocalTerrainProvider.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.getInt(null);
    }

    private static void job(String name, int priority) throws Exception {
        queue.execute((Runnable) job.newInstance(note(name), priority));
    }

    /** What is made in the last place, beside something made ahead in the place before the distant view. */
    private static void last(List<Throwable> end) throws Exception {
        java.util.function.Function<Thread, LocalTerrainProvider.Behind> place = LocalTerrainProvider.Behind::last;
        Runnable none = () -> {
        };
        CountDownLatch go = hold();
        Thread t = ahead(1, end, "last", place, none), u = ahead(1, end);
        LocalTerrainProvider.Behind of = behind;
        t.start();
        until(1);
        job("view", place("BACKGROUND"));
        u.start();
        until(3);
        tile(note("tile"));
        go.countDown();
        t.join(5000);
        u.join(5000);
        ranAll(4);
        check("the last place is behind the distant view and what else is made ahead: " + ran, ran.equals(List.of("tile", "ahead0", "view", "last0")) && end.isEmpty());

        go = hold();
        t = ahead(2, end, "last", place, none);
        LocalTerrainProvider.Behind lasts = behind;
        u = ahead(1, end);
        t.start();
        until(1);
        u.start();
        until(2);
        tile(() -> {
            ran.add("tile");
            // (until the next thing is asked for; its thread may have been quick enough to come before the tile)
            for (int k = 0; k < 500 && waiting() != 2 && !ran.contains("last1"); k++) Thread.sleep(10);
            return null;
        });
        lasts.hurry();
        go.countDown();
        t.join(5000);
        u.join(5000);
        ranAll(4);
        check("somebody waits for it: all of it goes first, and nothing else that is made ahead does: " + ran, end.isEmpty()
                && (ran.equals(List.of("last0", "tile", "last1", "ahead0")) || ran.equals(List.of("last0", "last1", "tile", "ahead0"))));

        // what is made in the last place waits for the other; whoever waits for the first, before or after that, waits for both
        for (boolean before : new boolean[]{false, true}) {
            go = hold();
            u = ahead(1, end);
            of = behind;
            LocalTerrainProvider.Behind other = of;
            Thread waited = u;
            CountDownLatch waits = new CountDownLatch(1), on = new CountDownLatch(1);
            t = ahead(1, end, "last", place, () -> {
                try {
                    if (before) on.await();
                    other.hurry();
                    waits.countDown();
                    waited.join(5000);
                } catch (InterruptedException e) {
                    end.add(e);
                }
            });
            lasts = behind;
            u.start();
            until(1);
            tile(note("tile"));
            t.start();
            if (before) lasts.hurry();
            on.countDown();
            waits.await();
            if (!before) lasts.hurry();
            go.countDown();
            t.join(5000);
            u.join(5000);
            ranAll(3);
            check("one that is waited for and waits for the other itself (" + (before ? "waited for first" : "waits first") + ") brings that one forward: " + ran, ran.equals(List.of("ahead0", "tile", "last0")) && end.isEmpty()
                    || ran.equals(List.of("ahead0", "last0", "tile")) && end.isEmpty());
        }

        // two that nobody waits for: neither is brought forward by the other
        go = hold();
        u = ahead(1, end);
        LocalTerrainProvider.Behind other = behind;
        t = ahead(1, end, "last", place, other::hurry);
        u.start();
        until(1);
        tile(note("tile"));
        t.start();
        until(3);
        go.countDown();
        t.join(5000);
        u.join(5000);
        ranAll(3);
        check("one waits for the other and nobody for it: both stay behind the tiles: " + ran, ran.equals(List.of("tile", "ahead0", "last0")) && end.isEmpty());

        // it gives way to the distant view between two windows and between two pieces of ground, not to the deltas grown ahead
        int view = place("BACKGROUND");
        for (boolean piece : new boolean[]{false, true}) for (int by : new int[]{view, place("AHEAD")}) {
            Runnable before = piece ? com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor.beforePiece
                    : com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor.beforeWindow;
            List<String> kept = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch first = new CountDownLatch(1), come = new CountDownLatch(1);
            ran.clear();
            t = ahead(0, end, "", place, () -> {
                try {
                    submit.invoke(null, (Callable<Void>) () -> {
                        for (int k = 0; k < 3; k++) {
                            if (kept.contains("part" + k)) continue;
                            before.run();
                            ran.add("part" + k);
                            kept.add("part" + k);
                            first.countDown();
                            come.await();
                        }
                        return null;
                    });
                } catch (ReflectiveOperationException e) {
                    end.add(e);
                }
            });
            t.start();
            first.await();
            job(by == view ? "view" : "deltas", by);
            come.countDown();
            t.join(5000);
            until(0);
            ranAll(4);
            check("the last place, before a " + (piece ? "piece of ground: " : "window: ") + ran, end.isEmpty()
                    && (by == view ? ran.equals(List.of("part0", "view", "part1", "part2")) : ran.subList(0, 3).equals(List.of("part0", "part1", "part2"))));
        }

        go = hold();
        t = ahead(1, end, "last", place, none);
        u = ahead(1, end);
        t.start();
        u.start();
        until(2);
        LocalTerrainProvider.Behind.drop();
        t.join(5000);
        u.join(5000);
        go.countDown();
        check("world closed: both end without waiting", !t.isAlive() && !u.isAlive() && end.size() == 2 && ran.isEmpty());
        end.clear();
    }

    public static void main(String[] a) throws Exception {
        // (a step that failed leaves threads behind that wait for good: without this the program would never end)
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            e.printStackTrace();
            System.exit(1);
        });
        StandInModels.files(java.nio.file.Path.of(a[0]));
        game(java.nio.file.Path.of(a[0]));
        var f = LocalTerrainProvider.class.getDeclaredField("INFERENCE_EXECUTOR");
        f.setAccessible(true);
        queue = (ExecutorService) f.get(null);
        for (Class<?> c : LocalTerrainProvider.class.getDeclaredClasses()) if (c.getSimpleName().equals("Job")) job = c.getDeclaredConstructors()[0];
        job.setAccessible(true);
        submit = LocalTerrainProvider.class.getDeclaredMethod("submitToInferenceThread", Callable.class);
        submit.setAccessible(true);
        List<Throwable> end = Collections.synchronizedList(new ArrayList<>());

        CountDownLatch go = hold();
        Thread t = ahead(2, end);
        t.start();
        until(1);
        for (int k = 0; k < 3; k++) tile(note("tile" + k));
        go.countDown();
        t.join(5000);
        ranAll(5);
        check("tiles asked for later go first: " + ran, ran.equals(List.of("tile0", "tile1", "tile2", "ahead0", "ahead1")) && end.isEmpty());

        go = hold();
        t = ahead(2, end);
        t.start();
        until(1);
        for (int k = 0; k < 3; k++) tile(note("tile" + k));
        behind.hurry();
        go.countDown();
        t.join(5000);
        ranAll(5);
        check("needed at once: it goes first: " + ran, ran.get(0).equals("ahead0") && ran.contains("ahead1") && end.isEmpty());

        go = hold();
        t = ahead(2, end);
        t.start();
        until(1);
        LocalTerrainProvider.Behind.drop();
        t.join(5000);
        go.countDown();
        check("world closed: it ends without waiting", !t.isAlive() && end.size() == 1 && end.get(0) instanceof CancellationException && ran.isEmpty());
        end.clear();

        t = ahead(2, end);
        LocalTerrainProvider.Behind.drop();   // closed before the thread began
        t.start();
        t.join(5000);
        check("world closed before it began: nothing is asked", end.size() == 1 && end.get(0) instanceof CancellationException && ran.isEmpty());

        // deltas are grown ahead of the tiles while settlements made ahead of time ask for something: the settlements go first,
        // before the next window of a model as before the next piece of ground
        int last = place("AHEAD");
        for (boolean piece : new boolean[]{false, true}) {
            Runnable before = piece ? com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor.beforePiece
                    : com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor.beforeWindow;
            ran.clear();
            CountDownLatch grows = new CountDownLatch(1), asked = new CountDownLatch(1);
            queue.execute((Runnable) job.newInstance((Callable<Void>) () -> {
                for (int k = 0; k < 3; k++) {
                    before.run();
                    ran.add("delta" + k);
                    grows.countDown();
                    asked.await();
                }
                return null;
            }, last));
            grows.await();
            t = ahead(1, end);
            end.clear();
            t.start();
            until(1);
            asked.countDown();
            t.join(5000);
            ranAll(2);
            check("deltas grown ahead of the tiles give way to settlements made ahead before a " + (piece ? "piece of ground: " : "window: ") + ran,
                    ran.equals(List.of("delta0", "ahead0")) && end.isEmpty());
        }

        // a tile comes while something made ahead is under way: it goes in between two windows of the models
        ran.clear();
        CountDownLatch first = new CountDownLatch(1), come = new CountDownLatch(1);
        List<String> kept = Collections.synchronizedList(new ArrayList<>());
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        t = new Thread(() -> {
            try {
                submit.invoke(null, (Callable<Void>) () -> {
                    for (int k = 0; k < 3; k++) {
                        if (kept.contains("window" + k)) continue;   // (the store of the windows)
                        com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor.beforeWindow.run();
                        ran.add("window" + k);
                        kept.add("window" + k);
                        first.countDown();
                        come.await();
                    }
                    return null;
                });
            } catch (Exception e) {
                end.add(e);
            } finally {
                b[0].close();
            }
        });
        end.clear();
        b[0] = LocalTerrainProvider.Behind.open(t);
        t.start();
        first.await();
        tile(note("tile"));
        come.countDown();
        t.join(5000);
        ranAll(4);
        check("a tile that comes later goes in between two windows: " + ran, ran.equals(List.of("window0", "tile", "window1", "window2")) && end.isEmpty());
        ran.clear();

        last(end);

        go = hold();
        for (int k = 0; k < 2; k++) tile(note("tile" + k));
        Thread chunk = new Thread(() -> {
            try {
                submit.invoke(null, note("wanted"));
            } catch (Exception e) {
                end.add(e);
            }
        });
        chunk.start();
        until(3);
        go.countDown();
        chunk.join(5000);
        ranAll(3);
        check("everybody else asks as before", ran.get(0).equals("wanted"));
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
