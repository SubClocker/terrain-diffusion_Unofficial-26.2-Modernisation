package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.OnnxModel;
import com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels;
import com.github.xandergos.terraindiffusionmc.pipeline.StandInModels;
import com.github.xandergos.terraindiffusionmc.weather.SnowWeather;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.weather.WeatherModel;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Self-checking test (run its main; the argument is a game folder with the terrain models' data files): the snow of a world that is closed while its thread is still at work leaves no trace in the
 * world opened next, neither among the points in use nor in what is saved with it. The thread, or a thread of world generation,
 * is held in the middle of world A, B is opened and has its own snow, A's thread goes on; B must be what it was. On terrain made
 * by {@link StandInModels}.
 */
public final class SnowpackChangeCheck {
    private static final long A = 11L, B = 777L;
    private static final long KEY = Snowpack.key(0, 0);
    /** Heights where snow lies in any climate (bands of {@link SnowNode#BAND_M}). */
    private static final int LO = 60, HI = 62;
    private static final SnowTime TIME_A = SnowTime.of(9_000_000, 9_000_000, 9_000_000), TIME_B = SnowTime.of(4_000_000, 4_000_000, 4_000_000);
    private static int fails;

    private static void ok(boolean b, String m) {
        SAY.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    private static java.io.PrintStream SAY;

    // ---------------------------------------------------------------- the snow's thread, held

    /** The saved points of a world, which hold whoever asks for one. */
    private static final class Held extends ConcurrentHashMap<Long, SnowNode.Saved> {
        final CountDownLatch there = new CountDownLatch(1), go = new CountDownLatch(1);

        @Override
        public SnowNode.Saved get(Object k) {
            there.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {   // (the thread is told to stop: it goes on to its next look at the clock)
                try {
                    go.await();
                } catch (InterruptedException f) {
                    Thread.currentThread().interrupt();
                }
            }
            return super.get(k);
        }
    }

    private static Object field(Class<?> c, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    private static void set(Class<?> c, String name, Object v) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, v);
    }

    @SuppressWarnings("unchecked")
    private static ConcurrentHashMap<Long, SnowNode> nodes() throws Exception {
        return (ConcurrentHashMap<Long, SnowNode>) field(Snowpack.class, "NODES");
    }

    private static SnowpackData data(Map<Long, SnowNode.Saved> points) throws Exception {
        Constructor<SnowpackData> c = SnowpackData.class.getDeclaredConstructor();
        c.setAccessible(true);
        SnowpackData d = c.newInstance();
        if (points != null) {
            Field f = SnowpackData.class.getDeclaredField("points");
            f.setAccessible(true);
            f.set(d, points);
        }
        return d;
    }

    /** What is saved of the points, readable. */
    private static Map<Long, String> saved(SnowpackData d) throws Exception {
        Field f = SnowpackData.class.getDeclaredField("points");
        f.setAccessible(true);
        Map<Long, String> m = new TreeMap<>();
        ((Map<?, ?>) f.get(d)).forEach((k, v) -> {
            SnowNode.Saved s = (SnowNode.Saved) v;
            m.put((Long) k, s.hour() + " " + Arrays.hashCode(s.state()));
        });
        return m;
    }

    /** One step of the snow's thread as {@code Snowpack.tick} hands it over. */
    private static Runnable step(SnowTime t) throws Exception {
        for (Method m : Snowpack.class.getDeclaredMethods()) {
            if (!m.getName().equals("pass")) continue;
            m.setAccessible(true);
            Object[] with = m.getParameterCount() == 2 ? new Object[]{t, true}   // (before the world's number went with it)
                    : new Object[]{t, true, number(), field(Snowpack.class, "data")};
            return () -> {
                try {
                    m.invoke(null, with);
                } catch (IllegalAccessException | InvocationTargetException e) {
                    throw new IllegalStateException(e);
                }
            };
        }
        throw new NoSuchMethodException("pass");
    }

    private static int number() throws Exception {
        return (int) Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches").getMethod("number").invoke(null);
    }

    // ---------------------------------------------------------------- worlds, opened and closed as the game does

    private static void close() throws Exception {
        LocalTerrainProvider.closeWorld();
        Snowpack.stop();
    }

    private static void open(long seed, SnowTime t, SnowpackData d) throws Exception {
        LocalTerrainProvider.startWorld(seed);
        set(WeatherService.class, "model", new WeatherModel(seed));
        long until = System.nanoTime() + 400_000_000_000L;
        double at = 0.5 * SnowNode.SPACING_M;
        while (SnowWeather.place(at, at) == null) {
            if (System.nanoTime() > until) throw new IllegalStateException("the climate does not come");
            Thread.sleep(50);
        }
        set(Snowpack.class, "data", d);
        set(Snowpack.class, "now", t);
        set(Snowpack.class, "on", true);
    }

    @SuppressWarnings("unchecked")
    private static void want() throws Exception {
        ((Map<Long, Integer>) field(Snowpack.class, "WANTED")).put(KEY, LO << 16 | HI);
    }

    /** B opened, with a step of its own at {@code t}. */
    private static Map<Long, String> own(SnowpackData d, SnowTime t) throws Exception {
        want();
        step(t).run();
        return saved(d);
    }

    public static void main(String[] args) {
        SAY = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);   // (Minecraft sends System.out to its log)
        try {
            game(java.nio.file.Path.of(args[0]));
            run();
        } catch (Throwable e) {
            e.printStackTrace(SAY);
            Runtime.getRuntime().halt(2);
        }
    }

    private static void game(java.nio.file.Path dir) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method m = fl.getDeclaredMethod("setGameDir", java.nio.file.Path.class);
        m.setAccessible(true);
        m.invoke(loader, dir);
        Field config = fl.getDeclaredField("configDir");
        config.setAccessible(true);
        config.set(loader, dir.resolve("config"));
    }

    private static void run() throws Exception {
        Field stand = OnnxModel.class.getDeclaredField("stand");
        stand.setAccessible(true);
        stand.set(null, new StandInModels());
        PipelineModels.load();

        SnowpackData aloneB = data(null), aloneA = data(null);
        open(B, TIME_B, aloneB);
        Map<Long, String> b = own(aloneB, TIME_B);
        close();
        open(A, TIME_B, aloneA);
        Map<Long, String> a = own(aloneA, TIME_B);
        close();
        ok(b.size() == 1 && a.size() == 1 && !a.equals(b), "the two worlds have different snow at the same place");

        for (boolean ground : new boolean[]{false, true}) {   // the snow's own thread; one of world generation
            String who = ground ? "a thread of world generation" : "the snow's thread";
            for (boolean busy : new boolean[]{false, true}) {   // B has had its first step when A's thread goes on, or not yet
                Held held = new Held();
                open(A, TIME_A, data(held));
                want();
                Runnable late = ground ? () -> Snowpack.field(0.5 * SnowNode.SPACING_M, 0.5 * SnowNode.SPACING_M, LO * SnowNode.BAND_M, (HI - 1) * SnowNode.BAND_M, true)
                        : step(TIME_A);
                Thread t = new Thread(late, "late");
                t.start();
                if (!held.there.await(60, TimeUnit.SECONDS)) throw new IllegalStateException(who + " does not come by");
                close();
                SnowpackData d = data(null);
                open(B, TIME_B, d);
                AtomicInteger atWork = (AtomicInteger) field(Snowpack.class, "BUSY");
                if (busy) own(d, TIME_B);
                atWork.set(WorldCaches.number());   // B's thread is at work
                held.go.countDown();
                t.join();
                String when = who + " of A ends " + (busy ? "after" : "before") + " B's first step: ";
                ok(busy ? saved(d).equals(b) : saved(d).isEmpty(), when + "nothing of A is saved with B");
                ok(nodes().size() == (busy ? 1 : 0), when + "no point of A is in use in B");
                ok(atWork.get() == WorldCaches.number(), when + "B's thread still counts as at work");
                ok(own(d, TIME_B).equals(b), when + "B's snow is as if A had never been");
                close();
            }
        }

        // A's thread goes from point to point while B is opened: B's points stay at B's hour
        SnowpackData da = data(null);
        open(A, TIME_A, da);
        own(da, TIME_B);
        SnowNode n = nodes().get(KEY);
        Thread t = new Thread(step(TIME_A), "late");
        SnowpackData d = data(null);
        synchronized (n) {
            t.start();
            while (t.getState() != Thread.State.BLOCKED) Thread.sleep(5);
            close();
            open(B, TIME_B, d);
            own(d, TIME_B);
        }
        t.join();
        ok(saved(d).equals(b), "the snow's thread of A at an old point: what is saved with B stays");
        SnowNode of = nodes().get(KEY);
        ok(of != null && of.view().hour() == TIME_B.hour(), "the snow's thread of A at an old point: B's snow stays at B's hour");
        close();

        SAY.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        Runtime.getRuntime().halt(fails == 0 ? 0 : 1);
    }
}
