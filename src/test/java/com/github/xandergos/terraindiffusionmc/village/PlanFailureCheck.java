package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.StandInModels;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;

/**
 * What the log says when a plan is not finished: that the world was closed meanwhile is no fault and gets one quiet line; every
 * other cause is told in full, also while a world is being closed. No terrain models are needed: the ground is refused here.
 * The argument is an empty folder to be used as the game's.
 */
public final class PlanFailureCheck {
    private static int failed;

    private static void check(boolean ok, String what, String log) {
        System.err.println((ok ? "PASS " : "FAIL ") + what + (ok ? "" : ", the log says:\n" + log));
        if (!ok) failed++;
    }

    /** The game writes "[thread/INFO] ", the checks of a build write "[thread] INFO ": both count, a word in the text doesn't. */
    private static boolean level(String log, String name) {
        return log.contains("/" + name + "]") || log.contains("] " + name + " ");
    }

    private static boolean quiet(String log) {
        return log.lines().filter(l -> !l.isBlank()).count() == 1 && level(log, "INFO") && log.contains("the world is closed") && !log.contains("failed");
    }

    private static boolean full(String log, String cause) {
        return level(log, "WARN") && log.contains("failed") && log.contains(cause) && log.contains("\tat ") && log.contains("PlanFailureCheck");
    }

    public static void main(String[] args) throws Exception {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        System.setOut(new PrintStream(all, true, StandardCharsets.UTF_8));   // (before anything asks for a log)
        Path dir = Path.of(args[0]);
        StandInModels.files(dir);
        Class<?> loader = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object it = loader.getField("INSTANCE").get(null);
        Method m = loader.getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(it, dir);
        Field f = loader.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(it, dir.resolve("config"));
        MadeUpLand.use(8, 1);
        String log = plan(all, 1, false, new IllegalStateException("planted"));
        check(full(log, "IllegalStateException: planted"), "a fault while the world is open is told in full", log);
        log = plan(all, 2, false, new CancellationException("planted"));
        check(full(log, "CancellationException: planted"), "something given up while the world is open is told in full", log);
        log = plan(all, 3, true, new CancellationException("the world is closed"));
        check(quiet(log), "a world closed while somebody works ahead for it gets one quiet line", log);
        log = plan(all, 4, true, new IllegalStateException("planted"));
        check(full(log, "IllegalStateException: planted"), "a fault while the world is being closed is told in full", log);
        if (failed > 0) {
            System.err.println(failed + " FAILED");
            System.exit(1);
        }
        System.err.println("PlanFailureCheck: all passed");
        System.exit(0);   // (the thread of the terrain models would go on waiting)
    }

    /**
     * What the log says when the ground of a settlement is refused to a thread that works ahead of time; {@code close}: the world
     * is dropped just before, and the thread is not let go yet itself, as when a server stops.
     */
    private static String plan(ByteArrayOutputStream all, int n, boolean close, RuntimeException why) throws InterruptedException {
        Terrain.source = (x, z, size) -> {
            if (close) LocalTerrainProvider.dropWorld();
            why.fillInStackTrace();
            throw why;
        };
        SettlementIndex.Settlement s = new SettlementIndex.Settlement(((long) 900 + n) << 32 | 900, 460_000 + 4096 * n, 460_000, Livelihood.FARMING, SiteKind.LAND, 0, 0, 12, 1, 60, 120, n, 0, 0, Home.now().world());
        LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
        boolean[] less = new boolean[1];
        Thread t = new Thread(() -> {
            less[0] = SettlementPlanner.plan(s).less;
            b[0].close();
        }, "works ahead");
        b[0] = LocalTerrainProvider.Behind.open(t);
        all.reset();
        t.start();
        t.join(20_000);
        String log = all.toString(StandardCharsets.UTF_8);
        check(!t.isAlive() && less[0], "the plan is not kept as a whole one (" + n + ")", log);
        return log;
    }
}
