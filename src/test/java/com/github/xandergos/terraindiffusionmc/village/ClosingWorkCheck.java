package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models; only their settings are read): the world is
 * closed while what people have built is worked out. Whoever does that for a chunk that is not begun, or ahead of time, is let
 * go; a second thread that waits for the same thing, for a chunk that is being finished, is told all there is; and nothing half
 * known is written into the world's folder. For every kind of work of {@link WorldChangeCheck}, let go at several places of it.
 * A second argument names the kinds to try, as 4,7.
 */
public final class ClosingWorkCheck {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        System.out.flush();
        if (!ok) bad++;
    }

    private static void work(WorldChangeCheck.Work w) {
        try {
            w.run();
        } catch (Exception e) {
            throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
        }
    }

    /** What the second thread was told: whether anything was left out, and what stands there. */
    private static String told(WorldChangeCheck.Work w, int kind) {
        RoadNetwork.missed();
        work(w);
        boolean less = RoadNetwork.missed();
        String s = "";
        if (kind == 11) {
            SettlementPlan p = SettlementPlanner.plan(port);
            s = " " + p.buildings.size() + " buildings, " + p.streets.size() + " streets" + (p.rejected ? ", REJECTED" : "") + (p.less ? ", LESS" : "");
            less |= RoadNetwork.missed();
        }
        return (less ? "LESS THAN THERE IS" : "all") + s;
    }

    private static SettlementIndex.Settlement port;

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("closing");
        long t0 = System.nanoTime();
        try {
            SettlementListCheck.game(Path.of(args[0]));
            SettlementListCheck.castles(true);
            SettlementListCheck.blocks();
            Field f = WorldScaleManager.class.getDeclaredField("currentScale"), world = LocalTerrainProvider.class.getDeclaredField("world");
            f.setAccessible(true);
            f.set(null, WorldChangeCheck.SCALE);
            world.setAccessible(true);
            Method submit = LocalTerrainProvider.class.getDeclaredMethod("submitToInferenceThread", Callable.class);
            submit.setAccessible(true);
            // reading ground is a question to the terrain models, as in the game: it is refused to who is let go
            WorldChangeCheck.read = () -> {
                try {
                    submit.invoke(null, (Callable<Void>) () -> null);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            };
            WorldChangeCheck.land();
            final long A = WorldChangeCheck.seed(42);
            SettlementIndex.setForTools(WorldChangeCheck.SCALE, A, 1);
            SettlementIndex.open(null, null);
            WorldChangeCheck.about = WorldChangeCheck.about();
            port = WorldChangeCheck.port(0);
            Path first = tmp.resolve("first");
            WorldChangeCheck.open(first, A);
            WorldChangeCheck.all();
            WorldChangeCheck.close(first);
            Map<String, String> want = WorldChangeCheck.files(first);
            System.out.println("   the world has the seed " + A + ", and undisturbed " + want.keySet());

            for (int kind : args.length > 1 ? Arrays.stream(args[1].split(",")).mapToInt(Integer::parseInt).toArray() : IntStream.range(0, 12).toArray()) {
                Path x = tmp.resolve("count" + kind);
                WorldChangeCheck.open(x, A);
                WorldChangeCheck.Work one = WorldChangeCheck.one(kind);
                String[] whole = new String[1];
                Thread t = WorldChangeCheck.worker(() -> whole[0] = told(one, kind), -1);
                t.join();
                int last = WorldChangeCheck.steps;
                WorldChangeCheck.close(x);
                check(WorldChangeCheck.KINDS[kind] + ": undisturbed it reads ground " + last + " times and is told " + whole[0], last > 0 && whole[0].startsWith("all"));
                for (int at : new TreeSet<>(Arrays.asList(1, (last + 2) / 3, (2 * last + 2) / 3, last))) {
                    boolean ahead = at == 1 || at == last && last < 3;   // the first of them works ahead of time, not for a chunk
                    Path a = tmp.resolve("a" + kind + "_" + at);
                    WorldChangeCheck.open(a, A);
                    WorldChangeCheck.Work w = WorldChangeCheck.one(kind);
                    LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
                    CountDownLatch begin = new CountDownLatch(1);
                    t = WorldChangeCheck.worker(() -> {
                        begin.await();
                        try {
                            if (ahead) work(w);
                            else LocalTerrainProvider.forWorld(() -> work(w));
                        } catch (LocalTerrainProvider.Unwanted | java.util.concurrent.CancellationException e) {
                            // let go
                        } finally {
                            if (b[0] != null) b[0].close();
                        }
                    }, at);
                    if (ahead) b[0] = LocalTerrainProvider.Behind.open(t);
                    begin.countDown();
                    boolean there = WorldChangeCheck.held.await(120, TimeUnit.SECONDS);
                    String[] got = new String[1];
                    Thread second = new Thread(() -> got[0] = told(w, kind), "finishes a chunk");
                    second.start();
                    second.join(300);   // (it stands behind the first now, where what they need is shared)
                    boolean waited = second.isAlive();
                    LocalTerrainProvider.Behind.drop();
                    LocalTerrainProvider.dropWorld();
                    WorldChangeCheck.go.countDown();
                    t.join(120_000);
                    second.join(120_000);
                    String how = WorldChangeCheck.KINDS[kind] + ", " + (ahead ? "made ahead of time" : "for a chunk not begun") + ", let go at step " + at + " of " + last;
                    check(how + ": the second " + (waited ? "waited and" : "did not wait and") + " was told " + got[0], there && !t.isAlive() && !second.isAlive() && whole[0].equals(got[0]));
                    // (the rest of the closing, and the next opening)
                    WorldChangeCheck.close(a);
                    world.set(null, LocalTerrainProvider.Wish.withTiles());
                    WorldChangeCheck.open(a, A);
                    WorldChangeCheck.all();
                    WorldChangeCheck.close(a);
                    Map<String, String> now = WorldChangeCheck.files(a);
                    String d = WorldChangeCheck.difference(want, now);
                    if (!d.isEmpty()) WorldChangeCheck.compare(want, now);
                    check(how + ": and opened again the world is as if never disturbed" + d, d.isEmpty());
                }
            }
        } finally {
            SettlementIndex.close();
            TownMap.open(null);
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.printf("%s, %.0f s%n", bad == 0 ? "ALL PASS" : bad + " FAILED", (System.nanoTime() - t0) / 1e9);
        System.exit(bad == 0 ? 0 : 1);
    }

    private ClosingWorkCheck() {
    }
}
