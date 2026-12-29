package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.FeatureVersions;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Self-checking test (run its main with a folder for a game, which is made if need be; {@code gradle comingCheck}), on made-up models: one tile asked for by two
 * that make things ahead of time, the tiles a player flies towards ({@link LocalTerrainProvider.Coming}) and the plan of a settlement
 * ({@link LocalTerrainProvider.Behind#last}). What the game waits for still goes first, nobody loses the tile because the other lets it go, and it is made in the
 * place of the one who needs it sooner. Written down is whose turn it is at each window of the models: X the tile both ask for, Y and Z others, v the distant view.
 */
public class ComingCheck {
    private static int bad;
    private static ThreadPoolExecutor queue;
    private static Field running;
    private static Map<?, ?> pending;
    private static int size, base;
    /** Tiles between two places: each has windows of its own (they are 8 tiles wide), and those of the coarse model are found again. */
    private static final int APART = 12;
    private static final List<Character> order = Collections.synchronizedList(new ArrayList<>());
    private static final List<Throwable> end = Collections.synchronizedList(new ArrayList<>());
    /** What happens as X's first window is about to be made. */
    private static volatile Runnable then;

    private static void check(String what, boolean ok) {
        StringBuilder b = new StringBuilder();
        for (char c : order) if (b.isEmpty() || b.charAt(b.length() - 1) != c) b.append(c);
        System.out.println((ok ? "PASS " : "FAIL ") + what + ": " + b + (end.isEmpty() ? "" : " " + end));
        for (Throwable t : List.copyOf(end)) t.printStackTrace();
        if (!ok) bad++;
    }

    private static boolean order(String pattern) {
        StringBuilder b = new StringBuilder();
        for (char c : order) b.append(c);
        return b.toString().matches(pattern);
    }

    private static Object field(String name) throws ReflectiveOperationException {
        Field f = LocalTerrainProvider.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    /** The tile this window is for. */
    private static char now() throws ReflectiveOperationException {
        Object r = running.get(null);
        for (var e : pending.entrySet()) if (e.getValue() == r) {
            var m = e.getKey().getClass().getDeclaredMethod("j1");
            m.setAccessible(true);
            return (char) ('X' + ((int) m.invoke(e.getKey()) - base) / (APART * size));
        }
        return '-';   // (let go)
    }

    private static LocalTerrainProvider.HeightmapData fetch(char c) {
        int x = base + (c - 'X') * APART * size;
        return LocalTerrainProvider.getInstance().fetchHeightmap(0, x, size, x + size);
    }

    private static void ask(char c) {
        LocalTerrainProvider.Coming.ask(base + (c - 'X') * APART * size + 5, 5);
    }

    /** Starts it and comes back when it waits for its tile. */
    private static Thread waits(Thread t) {
        t.start();
        try {
            for (int k = 0; k < 2000 && t.getState() != Thread.State.WAITING && t.getState() != Thread.State.TIMED_WAITING; k++) Thread.sleep(5);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return t;
    }

    private static Thread game(char c) {
        return new Thread(() -> {
            if (fetch(c) == null) end.add(new IllegalStateException("no " + c));
        });
    }

    private static LocalTerrainProvider.Behind behind;

    private static Thread plan() {
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        Thread t = new Thread(() -> {
            try {
                if (fetch('X') == null) end.add(new IllegalStateException("no X"));
            } catch (RuntimeException e) {
                end.add(e);
            } finally {
                b[0].close();
            }
        });
        behind = b[0] = LocalTerrainProvider.Behind.last(t);
        return t;
    }

    private static boolean over(List<Thread> all) throws InterruptedException {
        for (Thread t : all) {
            t.join(120_000);
            if (t.isAlive()) end.add(new IllegalStateException("still waits"));
        }
        return end.isEmpty();
    }

    /** New ground, nothing in the queue. */
    private static void fresh() throws InterruptedException {
        for (int k = 0; k < 6000 && (!queue.getQueue().isEmpty() || queue.getActiveCount() > 0); k++) Thread.sleep(20);
        base += 3 * APART * size;
        order.clear();
        end.clear();
    }

    public static void main(String[] a) throws Exception {
        Path game = Path.of(a[0]);
        StandInModels.files(game);
        StandInModels.use();
        BehindCheck.game(game);
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Field cs = WorldScaleManager.class.getDeclaredField("currentScale");
        cs.setAccessible(true);
        cs.set(null, 8);
        FeatureVersions.applyClassic();   // (the queue is the same; the steps of the ground that came later take most of the time)
        ContinentSize.set(ContinentSize.SUPERCONTINENT);
        WorldRivers.set(false);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.SUPERCONTINENT, 8);
        LocalTerrainProvider.startWorld(1);
        size = TerrainDiffusionConfig.tileSize();
        queue = (ThreadPoolExecutor) field("INFERENCE_EXECUTOR");
        pending = (Map<?, ?>) field("PENDING");
        running = LocalTerrainProvider.class.getDeclaredField("running");
        running.setAccessible(true);
        int view = (int) field("BACKGROUND");
        Constructor<?> job = null;
        for (Class<?> c : LocalTerrainProvider.class.getDeclaredClasses()) if (c.getSimpleName().equals("Job")) job = c.getDeclaredConstructors()[0];
        job.setAccessible(true);
        fresh();
        Runnable was = InfiniteTensor.beforeWindow;
        InfiniteTensor.beforeWindow = () -> {
            try {
                char c = now();
                Runnable r = then;
                if (c == 'X' && r != null) {
                    then = null;
                    r.run();
                }
                was.run();
                order.add(now());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        };
        List<Thread> all = new ArrayList<>();

        // the plan asks for the tile that is being made for the player: it goes on giving way to what the game waits for
        then = () -> {
            all.add(waits(plan()));
            all.add(waits(game('Y')));
        };
        ask('X');
        until(() -> then == null);
        until(() -> all.size() == 2);
        check("a tile for the player that the plan waits for gives way to the game's", over(all) && order("Y+X+"));

        // but not once somebody needs it: a chunk, before or after the plan, or who waits for the plan
        for (int who = 0; who < 4; who++) {
            fresh();
            all.clear();
            int w = who;
            then = () -> {
                if (w == 0) all.add(waits(game('X')));
                all.add(waits(plan()));
                if (w == 1) all.add(waits(game('X')));
                if (w == 2) behind.hurry();
                if (w == 3) all.add(waits(game('X')));
                all.add(waits(game('Y')));
                if (w == 3) ask('Z');   // (and the player has turned away)
            };
            ask('X');
            until(() -> then == null && all.size() >= (w == 2 ? 2 : 3));
            boolean ok = over(all);
            if (w == 3) until(() -> LocalTerrainProvider.Coming.at() == null);
            check("needed by " + new String[]{"a chunk, then the plan", "the plan, then a chunk", "the plan, and that at once", "both, and no more by the player"}[w],
                    ok && order(w == 3 ? "X+Y+Z+" : "X+Y+"));
        }

        // the player turns away: a tile the plan waits for is made all the same, any other is let go
        for (boolean plan : new boolean[]{true, false}) {
            fresh();
            all.clear();
            then = () -> {
                if (plan) all.add(waits(plan()));
                ask('Z');
            };
            ask('X');
            until(() -> then == null);
            until(() -> LocalTerrainProvider.Coming.at() == null);
            check("the player turns away " + (plan ? "from a tile the plan waits for" : "and nobody else waits"), over(all) && order(plan ? "[XZ]*X+Z*" : "Z+") && order(".*Z.*"));
        }

        // the plan has asked first, in the last place: the player's need brings the tile before the distant view
        for (boolean player : new boolean[]{true, false}) {
            fresh();
            all.clear();
            CountDownLatch in = new CountDownLatch(1), go = new CountDownLatch(1);
            queue.execute((Runnable) job.newInstance((Callable<Void>) () -> {
                in.countDown();
                go.await();
                return null;
            }, 0));
            in.await();
            all.add(waits(plan()));
            queue.execute((Runnable) job.newInstance((Callable<Void>) () -> {
                order.add('v');
                return null;
            }, view));
            if (player) ask('X');
            go.countDown();
            until(() -> order.contains('v'));
            check(player ? "a tile the plan has asked for comes before the distant view when a player flies towards it" : "else after it", over(all) && order(player ? "X+v" : "vX+"));
        }

        // the world is closed while a thread of the game waits for the tile as well, one that does not let go with the world
        fresh();
        all.clear();
        long[] after = {-1};
        then = () -> {
            all.add(waits(game('X')));
            Thread p = waits(plan());
            all.add(p);
            long t = System.nanoTime();
            LocalTerrainProvider.dropWorld();
            try {
                p.join(5000);
            } catch (InterruptedException e) {
                end.add(e);
            }
            after[0] = p.isAlive() ? 5000 : (System.nanoTime() - t) / 1_000_000;
        };
        ask('X');
        until(() -> after[0] >= 0);
        for (Thread t : all) t.join(120_000);
        boolean told = end.size() == 1 && end.get(0) instanceof CancellationException && after[0] < 1000;
        end.clear();
        check("the world is closed, but the game still waits: the plan is told after " + after[0] + " ms, the tile is made", told && order("X+"));
        LocalTerrainProvider.startWorld(1);

        // the world is closed
        fresh();
        all.clear();
        long[] at = new long[1];
        then = () -> {
            all.add(waits(plan()));
            at[0] = System.nanoTime();
            LocalTerrainProvider.dropWorld();
        };
        ask('X');
        until(() -> then == null && at[0] != 0);
        for (Thread t : all) t.join(20_000);
        double s = (System.nanoTime() - at[0]) / 1e9;
        boolean ended = end.size() == 1 && end.get(0) instanceof CancellationException && s < 5 && order.isEmpty();
        end.clear();
        check("the world is closed: the plan is told so and no window is made any more (" + Math.round(s * 1000) + " ms)", ended);
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static void until(java.util.function.BooleanSupplier b) throws InterruptedException {
        for (int k = 0; k < 6000 && !b.getAsBoolean(); k++) Thread.sleep(20);
        if (!b.getAsBoolean()) throw new IllegalStateException("nothing happens");
    }
}
