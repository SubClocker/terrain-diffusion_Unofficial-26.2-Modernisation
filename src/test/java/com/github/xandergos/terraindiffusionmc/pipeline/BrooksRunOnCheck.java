package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.PondWaysCheck;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.util.Arrays;
import java.util.Locale;

/**
 * Self-checking test of narrow brooks in blocks ({@link RiverCarver}): laid over flat land and through a pond that is dry in blocks
 * but for them, near the middle of the world and far from it, where a place is only known to a quarter or half a block, the water of
 * every brook runs on from its first block to its last, by sides or corners. Run its main, half a minute; {@code -Dfault=true} carves
 * the ponds as in worlds made with preview 39: the check has to find the breaks.
 */
public final class BrooksRunOnCheck {
    private static final int SCALE = 8, SIZE = 256 * SCALE, TILE = 512, RIM = 8;

    private BrooksRunOnCheck() {
    }

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();
        var scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, SCALE);
        WorldBrooks.set(Boolean.getBoolean("fault") ? WorldBrooks.BENDS : WorldBrooks.THROUGH_PONDS);
        int wrong = 0;
        for (int[] at : new int[][]{{0, 0}, {-488, 2183}, {1500, 3400}}) {
            for (int pond = 0; pond < 2; pond++) {
                RiverRouter.CellRivers rivers = PondWaysCheck.brooks(at[0], at[1], at[1] + 1, 31.62f, pond == 1);
                boolean[] wet = water(rivers, at[0], at[1]);
                double[] v = breaks(rivers, wet, at[0], at[1]);
                boolean good = v[0] == 0 && v[1] > 40;
                System.out.printf(Locale.ROOT, "%s brooks %s, at z %d x %d: broken %.0f times in %.1f km%n", good ? "ok   " : "WRONG", pond == 1 ? "through a pond" : "over dry land",
                        at[0] * SIZE, at[1] * SIZE, v[0], v[1]);
                if (!good) wrong++;
            }
        }
        System.out.println(wrong == 0 ? "ALL GOOD" : wrong + " WRONG");
        System.exit(wrong == 0 ? 0 : 1);
    }

    /** Which blocks of a cell have water, on flat ground a little under the brooks' level. */
    private static boolean[] water(RiverRouter.CellRivers rivers, int ci, int cj) {
        boolean[] wet = new boolean[SIZE * SIZE];
        int w = TILE + 2 * RIM;
        for (int z = 0; z < SIZE; z += TILE)
            for (int x = 0; x < SIZE; x += TILE) {
                float[] ground = new float[w * w];
                Arrays.fill(ground, 31.4f);
                RiverCarver.Result r = RiverCarver.carve(ground, w, w, ci * SIZE + z - RIM, cj * SIZE + x - RIM, SCALE, (i, j) -> i == ci && j == cj ? rivers : null);
                if (r == null) continue;
                for (int y = 0; y < TILE; y++)
                    for (int u = 0; u < TILE; u++) wet[(z + y) * SIZE + x + u] = r.water()[(y + RIM) * w + u + RIM] != RiverCarver.NO_WATER;
            }
        return wet;
    }

    /** How often a brook's water is broken along its course, and the length (km) of all of them. */
    private static double[] breaks(RiverRouter.CellRivers rivers, boolean[] wet, int ci, int cj) {
        int[] piece = new int[SIZE * SIZE], queue = new int[SIZE * SIZE];
        int pieces = 0;
        for (int p = 0; p < piece.length; p++) {
            if (!wet[p] || piece[p] != 0) continue;
            int from = 0, to = 0;
            queue[to++] = p;
            piece[p] = ++pieces;
            while (from < to) {
                int q = queue[from++], y = q / SIZE, x = q % SIZE;
                for (int n = 0; n < 9; n++) {
                    int yy = y + n / 3 - 1, xx = x + n % 3 - 1, k = yy * SIZE + xx;
                    if (yy < 0 || xx < 0 || yy >= SIZE || xx >= SIZE || !wet[k] || piece[k] != 0) continue;
                    piece[k] = pieces;
                    queue[to++] = k;
                }
            }
        }
        int breaks = 0;
        double km = 0;
        for (float[][] r : PondWaysCheck.places(rivers)) {
            int last = 0;
            for (int k = 0; k + 1 < r[0].length; k++) {
                km += Math.hypot(r[0][k + 1] - r[0][k], r[1][k + 1] - r[1][k]) * 0.03;
                for (int f = 0; f < 6; f++) {
                    int y = (int) Math.floor((r[0][k] + (double) (r[0][k + 1] - r[0][k]) * f / 6) * SCALE - ci * SIZE);
                    int x = (int) Math.floor((r[1][k] + (double) (r[1][k + 1] - r[1][k]) * f / 6) * SCALE - cj * SIZE);
                    // the water by the course here: still the piece it was?
                    int any = 0;
                    boolean same = false;
                    for (int n = 0; n < 9; n++) {
                        int yy = y + n / 3 - 1, xx = x + n % 3 - 1;
                        if (yy < 0 || xx < 0 || yy >= SIZE || xx >= SIZE) continue;
                        int q = piece[yy * SIZE + xx];
                        if (q == 0) continue;
                        any = any == 0 ? q : Math.min(any, q);
                        same |= q == last;
                    }
                    if (any == 0 || same) continue;
                    if (last != 0) breaks++;
                    last = any;
                }
            }
        }
        return new double[]{breaks, km};
    }
}
