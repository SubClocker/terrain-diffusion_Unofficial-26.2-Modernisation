package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.infinitetensor.InfiniteTensor;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.FeatureVersions;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Self-checking test (run its main with a folder for a game, which is made if need be; {@code gradle climateBehindCheck}), on made-up models: the weather asks for
 * climate far away, and as its first window is about to be made a player's tile is asked for. In a 1:1 world not one more window of the weather's may come before that
 * tile, and the climate has to be there in the end all the same. Told to be an ordinary world, the same has to be found out of order: else the check sees nothing.
 */
public class ClimateBehindCheck {
    public static void main(String[] a) throws Exception {
        Path game = Path.of(a[0]);
        StandInModels.files(game);
        StandInModels.use();
        BehindCheck.game(game);
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        boolean good = run(true, 1), sees = !run(false, 2);
        System.out.println((good ? "PASS " : "FAIL ") + "in a 1:1 world the weather's climate comes after the player's land");
        System.out.println((sees ? "PASS " : "FAIL ") + "an ordinary world, where it goes first, is told apart");
        System.exit(good && sees ? 0 : 1);
    }

    private static boolean run(boolean exact, long seed) throws Exception {
        Field cs = WorldScaleManager.class.getDeclaredField("currentScale");
        cs.setAccessible(true);
        cs.set(null, 8);
        ExactPlaces.set(exact);
        FeatureVersions.applyNew();
        ContinentSize.set(ContinentSize.SUPERCONTINENT);
        WorldRivers.set(true);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.SUPERCONTINENT, 8);
        LocalTerrainProvider.startWorld(seed);
        LocalTerrainProvider.getInstance().fetchHeightmap(0, 0, 128, 128);
        Field f = LocalTerrainProvider.class.getDeclaredField("running"), q = LocalTerrainProvider.class.getDeclaredField("INFERENCE_EXECUTOR");
        f.setAccessible(true);
        q.setAccessible(true);
        ThreadPoolExecutor queue = (ThreadPoolExecutor) q.get(null);
        List<Character> order = Collections.synchronizedList(new ArrayList<>());
        Runnable was = InfiniteTensor.beforeWindow;
        Thread[] player = new Thread[1];
        InfiniteTensor.beforeWindow = () -> {
            try {
                boolean tile = f.get(null).getClass().getSimpleName().equals("Tile");
                if (!tile && player[0] == null) {
                    (player[0] = new Thread(() -> LocalTerrainProvider.getInstance().fetchHeightmap(40_000, 40_000, 40_128, 40_128))).start();
                    // (his tile itself: the deltas' look ahead may stand in the queue already, and nothing gives way to that)
                    for (int k = 0; !(queue.getQueue().peek() instanceof Runnable r && r.getClass().getSimpleName().equals("Tile")); k++) {
                        if (k == 12_000) throw new IllegalStateException("the player's tile never came into the queue");
                        Thread.sleep(5);
                    }
                }
                was.run();
                order.add(tile ? 'T' : 'w');
            } catch (InterruptedException | IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        };
        try {
            int far = 300;   // (coarse cells: 2,300 km from the land made so far)
            for (int k = 0; k < 30_000 && LocalTerrainProvider.peekClimate(far, far) == null; k++) {
                LocalTerrainProvider.requestClimate(far, far);
                Thread.sleep(20);
            }
            if (player[0] != null) player[0].join(60_000);
        } finally {
            InfiniteTensor.beforeWindow = was;
        }
        StringBuilder b = new StringBuilder();
        for (char c : order) b.append(c);
        boolean there = LocalTerrainProvider.peekClimate(300, 300) != null, tiles = b.indexOf("T") >= 0, weather = b.indexOf("w") >= 0, behind = b.toString().matches("T+w+");
        System.out.println((exact ? "1:1" : "ordinary") + ": T a window for the player's tile, w one for the weather: " + b + (there ? "" : "; the climate never came"));
        if (!there || !tiles || !weather) throw new IllegalStateException("nothing to compare");
        return behind;
    }
}
