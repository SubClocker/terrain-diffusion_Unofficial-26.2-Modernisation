package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter.Reach;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;

/**
 * Self-checking test of the rapids that are kept by the stretch of a river (run its main; part of the build): the ground
 * of the tiles and the 30 m maps ask for the same stretch with blocks of different sizes, and each must get the
 * shape it would get alone, whoever asked before.
 */
public class RapidsCheck {
    /** Sizes of a block (m): a tile at scale 8 and at scale 4, the 30 m maps. */
    private static final float[] BLOCKS = {3.75f, 7.5f, 30f};

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();   // (a game folder with the models' settings)
        int fails = 0;
        for (float width : new float[] {30f, 75f, 240f}) {
            Rapids[] alone = new Rapids[BLOCKS.length];
            for (int b = 0; b < BLOCKS.length; b++) alone[b] = ask(reach(width), BLOCKS[b]);
            for (int first = 0; first < BLOCKS.length; first++) {
                Reach r = reach(width);
                for (int k = 0; k < BLOCKS.length; k++) {
                    int b = (first + k) % BLOCKS.length;
                    boolean good = same(ask(r, BLOCKS[b]), alone[b]);
                    if (!good) fails++;
                    System.out.printf("%s river %.0f m wide, blocks of %.2f m asked after %d others: %s%n", good ? "ok    " : "FAIL  ",
                            width, BLOCKS[b], k, alone[b] == null ? "no rapids" : "rapids");
                }
            }
        }
        System.exit(fails == 0 ? 0 : 1);
    }

    private static Rapids ask(Reach r, float block) {
        return Rapids.of(r, List.of(r), block);
    }

    private static boolean same(Rapids a, Rapids b) {
        return a == null || b == null ? a == b : a.sameAs(b);
    }

    /** A straight river 3 km long that falls 30 m. */
    private static Reach reach(float width) throws Exception {
        int n = 61;
        float[] i = new float[n], j = new float[n], level = new float[n], half = new float[n], along = new float[n];
        Arrays.fill(half, width / 2);
        for (int k = 0; k < n; k++) {
            along[k] = 50f * k;
            i[k] = along[k] / WorldPipelineModelConfig.nativeResolution();
            level[k] = 100f - 30f * k / (n - 1);
        }
        Constructor<Reach> c = Reach.class.getDeclaredConstructor(float[].class, float[].class, float[].class, float[].class, float[].class,
                float[].class, float[].class, boolean.class, float[].class, float[].class, float[].class, float[].class);
        c.setAccessible(true);
        return c.newInstance(i, j, level, half, new float[n], new float[n], new float[n], false, along, null, null, null);
    }
}
