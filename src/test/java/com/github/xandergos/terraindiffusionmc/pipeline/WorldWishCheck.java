package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.Unwanted;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.Wish;
import com.github.xandergos.terraindiffusionmc.world.*;
import net.minecraft.world.level.ChunkPos;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Self-checking test (run its main with a game folder that holds the settings of the terrain models): land that is not
 * wanted any more because the server stops ({@link LocalTerrainProvider#dropWorld}) is not made to its end, but somebody
 * who needs it still gets it, whole and the same. The models are stood in for by arithmetic ({@link StandInModels}).
 */
public final class WorldWishCheck {
    private static final long SEED = 4711L;
    private static final AtomicInteger RUNS = new AtomicInteger();
    private static volatile int ms;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        System.out.flush();
        if (!ok) bad++;
    }

    private static void folders(Path dir) throws ReflectiveOperationException {
        Class<?> loader = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object it = loader.getField("INSTANCE").get(null);
        Method m = loader.getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(it, dir);
        Field f = loader.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(it, dir.resolve("config"));
    }

    /** A world without rivers at scale 2, as if opened for the first time. */
    private static void open(long seed) throws ReflectiveOperationException {
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, 2);
        WorldRivers.set(false);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.current(), 2);
        LocalTerrainProvider.closeWorld();
        LocalTerrainProvider.startWorld(seed);
    }

    /** The heights and the biomes of tile (i, j). */
    private static int tile(int i, int j) {
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(i * 256, j * 256, i * 256 + 256, j * 256 + 256);
        return Arrays.deepHashCode(d.heightmap) * 31 + Arrays.deepHashCode(d.biomeIds);
    }

    /** What a step of a chunk in the tile's middle does: it asks for the land, and works with it then. */
    private static int step(int i, int j) {
        LeftUndone.land(new ChunkPos(j * 16 + 7, i * 16 + 7), 1);
        return tile(i, j);
    }

    /** What the call ends with: its number, or the exception. */
    private static Object end(Future<Integer> f) throws InterruptedException {
        try {
            return f.get(300, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (TimeoutException e) {
            return "NOTHING IN FIVE MINUTES";
        }
    }

    /** Waits until so many runs of the models were made since {@code from}. */
    private static void runs(int from, int n) throws InterruptedException {
        while (RUNS.get() - from < n) Thread.sleep(1);
    }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        folders(Path.of(args[0]));
        StandInModels.use();
        OnnxModel.Stand arithmetic = OnnxModel.stand;
        OnnxModel.stand = (name, in) -> {
            RUNS.incrementAndGet();
            if (ms > 0) try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return arithmetic.run(name, in);
        };
        ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "asks");
            t.setDaemon(true);
            return t;
        });

        open(SEED);
        int from = RUNS.get();
        int right = tile(0, 0), whole = RUNS.get() - from;
        System.out.println("a whole tile takes " + whole + " runs of the models");

        // nobody else wants it: it ends at the next window, and what was made of it is kept
        open(SEED);
        ms = 2;
        from = RUNS.get();
        Future<Integer> a = pool.submit(() -> step(0, 0));
        runs(from, whole / 2);
        LocalTerrainProvider.dropWorld();
        Object e = end(a);
        int until = RUNS.get() - from;
        ms = 0;
        check("a chunk's request ends when the server stops: " + e, e instanceof Unwanted);
        check("  after " + until + " of " + whole + " runs", until < whole * 0.7);
        try {
            step(0, 0);
            check("  and is not begun again", false);
        } catch (Unwanted u) {
            check("  and is not begun again", RUNS.get() - from <= until + 25);
        }
        int got = tile(0, 0), all = RUNS.get() - from;
        check("who needs it still gets it, the same: " + (got == right), got == right);
        check("  and the windows made before are used: " + all + " runs in all", all < whole + 60);

        // what a chunk asks for before it is begun: every tile it looks at, and no other
        for (int[] c : new int[][]{{7, 7, 1, 1}, {15, 7, 1, 2}, {15, 7, 0, 1}, {15, 15, 1, 4}, {-1, -1, 1, 4}, {16, 0, 1, 1}}) {
            open(SEED);
            LeftUndone.land(new ChunkPos(c[0], c[1]), c[2]);
            int there = 0;
            for (int z = -1; z < 3; z++) for (int x = -1; x < 3; x++) if (LocalTerrainProvider.peekTile(x * 256, z * 256) != null) there++;
            boolean own = true;
            for (int z : new int[]{0, 15 + c[2]}) for (int x : new int[]{0, 15 + c[2]}) own &= LocalTerrainProvider.peekTile((c[0] << 4) + x, (c[1] << 4) + z) != null;
            check("chunk " + c[0] + ", " + c[1] + " with " + c[2] + " more asks for " + there + " tiles", there == c[3] && own);
        }

        // whoever catches a refusal on the way is still told of it
        open(SEED);
        LocalTerrainProvider.refused();
        LocalTerrainProvider.dropWorld();
        boolean caught = false;
        try {
            LocalTerrainProvider.forWorld(() -> tile(5, 5));
        } catch (Unwanted u) {
            caught = true;
        }
        check("a refusal is remembered until it is asked for", caught && LocalTerrainProvider.refused() && !LocalTerrainProvider.refused());
        try {
            LeftUndone.land(new ChunkPos(80, 80), 1);
            caught = false;
        } catch (Unwanted u) {
            // (nothing is made of it)
        }
        check("  but not where a chunk is given up as a whole", caught && !LocalTerrainProvider.refused());

        // two wait for the same tile
        open(SEED);
        ms = 1;
        from = RUNS.get();
        a = pool.submit(() -> step(0, 0));
        runs(from, 40);
        Future<Integer> b = pool.submit(() -> tile(0, 0));
        runs(from, 80);
        LocalTerrainProvider.dropWorld();
        Object x = end(b);
        check("a tile one of two still needs is made to its end: " + x, Integer.valueOf(right).equals(x));
        check("  in one go: " + (RUNS.get() - from) + " runs", RUNS.get() - from <= whole + 25);
        end(a);

        // the explorer's wish does not hold for whole tiles, with a world or without
        open(SEED);
        from = RUNS.get();
        Wish explorer = new Wish();
        a = pool.submit(() -> LocalTerrainProvider.forWish(explorer, () -> tile(0, 0)));
        runs(from, 40);
        explorer.drop();
        LocalTerrainProvider.dropWorld();
        x = end(a);
        check("a tile the explorer asked for is made to its end: " + x, Integer.valueOf(right).equals(x));

        // the next world has a wish of its own
        ms = 0;
        open(SEED);
        check("after the next world was opened chunks get their land again", !LocalTerrainProvider.worldDropped() && step(0, 0) == right);

        // many at once
        Random rnd = new Random(1);
        int refused = 0, wrong = 0, need = 0;
        Map<Long, Integer> known = new HashMap<>();
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) known.put(i * 10L + j, tile(i, j));
        for (int round = 0; round < 12; round++) {
            open(SEED);
            List<Future<Integer>> f = new ArrayList<>();
            List<int[]> what = new ArrayList<>();
            CountDownLatch go = new CountDownLatch(1);
            for (int k = 0; k < 24; k++) {
                int[] w = {rnd.nextInt(3), rnd.nextInt(3), rnd.nextInt(3), rnd.nextInt(400)};
                what.add(w);
                f.add(pool.submit(() -> {
                    go.await();
                    Thread.sleep(w[3]);
                    return w[2] == 0 ? tile(w[0], w[1]) : step(w[0], w[1]);
                }));
            }
            go.countDown();
            Thread.sleep(rnd.nextInt(400));
            LocalTerrainProvider.dropWorld();
            for (int k = 0; k < 24; k++) {
                Object r = end(f.get(k));
                int[] w = what.get(k);
                if (w[2] == 0) need++;
                if (r instanceof Unwanted && w[2] != 0) refused++;
                else if (!known.get(w[0] * 10L + w[1]).equals(r)) {
                    wrong++;
                    System.out.println("  wrong: " + Arrays.toString(w) + " " + r);
                }
            }
        }
        check("many threads at once: " + need + " that need their tile and " + (288 - need) + " chunks, " + refused + " of them refused, " + wrong + " wrong", wrong == 0 && refused > 0);

        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
