package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Arrays;

/**
 * Self-checking test of the scree of worlds made up to preview 38 (run its main; part of the build): {@link TalusBefore} must
 * give what preview 38 gave, or what such a world generates later would not meet what it has. Lays scree on ground made up
 * by a formula - cliffs, valleys, a lake shore, the sea - at three scales and compares counts and weighted sums with those of preview 38's
 * own classes. {@code print} as argument prints the numbers instead.
 */
public final class TalusBeforeCheck {
    private static final int SIZE = 128;
    /** Per scale and tile: columns per zone (0 to 5), sums of loose blocks and of the rise of the cliff, and sums of the raised ground, plain and weighted. */
    private static final double[][] PREVIEW_38 = {
            {12013, 901, 288, 485, 797, 1900, 1674, 247356, 16068.762, 8023.541, 16068.762, 8023.541, 15953.202, 7965.298},
            {15402, 112, 0, 1, 4, 865, 113, 27540, 1582.743, 795.409, 1582.743, 795.409, 1582.743, 795.409},
            {11916, 879, 272, 563, 1000, 1754, 1714, 258536, 16437.450, 8219.449, 16437.450, 8219.449, 16285.460, 8144.182},
            {12608, 649, 309, 401, 634, 1783, 1359, 156740, 9975.070, 4986.276, 9975.070, 4986.276, 9725.059, 4861.224},
            {13238, 563, 237, 396, 770, 1180, 1196, 117248, 7396.694, 3699.001, 7396.694, 3699.001, 7388.438, 3694.888},
            {14467, 318, 177, 187, 385, 850, 682, 52580, 3906.313, 1959.298, 3906.313, 1959.299, 3906.313, 1959.299},
            {10529, 899, 403, 685, 1732, 2136, 4198, 235348, 15527.258, 7758.442, 15527.258, 7758.442, 15526.170, 7757.883},
            {16384, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            {12156, 752, 321, 536, 871, 1748, 2978, 161080, 11292.035, 5644.385, 11292.035, 5644.385, 8802.330, 4402.937},
    };

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();   // (a game folder with the models' settings)
        boolean print = args.length > 0;
        int fails = 0, k = 0;
        for (int scale : new int[] {2, 4, 8}) {
            for (int[] at : new int[][] {{0, 0}, {-3 * SIZE, 5 * SIZE}, {9 * SIZE, 2 * SIZE}}) {
                double[] now = tile(scale, at[0], at[1]);
                if (print) {
                    System.out.println("            {" + Arrays.toString(now).replaceAll("[\\[\\]]", "") + "},");
                    continue;
                }
                double[] then = PREVIEW_38[k++];
                boolean good = now.length == then.length;
                // (the last digits of exp, log and tan may differ from processor to processor)
                for (int i = 0; good && i < now.length; i++) good = Math.abs(now[i] - then[i]) <= 1e-6 * Math.abs(then[i]) + (i < 8 ? 1 : 2e-3);
                if (!good) fails++;
                System.out.printf("%s scale %d, tile at %d, %d%n", good ? "ok    " : "FAIL  ", scale, at[0], at[1]);
                if (!good) System.out.println("  now  " + Arrays.toString(now) + "\n  then " + Arrays.toString(then));
            }
        }
        System.exit(fails == 0 ? 0 : 1);
    }

    /** Height (m) of the ground at world metres: cliffs of 40 to 200 m between steps of gentle ground, falling to the sea. */
    private static double ground(double x, double z) {
        double wander = 160 * Math.sin(z / 410) + 90 * Math.sin(x / 270 + z / 530), u = (x + wander) / 700;
        double step = Math.floor(u), f = u - step, cliff = 1 / (1 + Math.exp(-(f - 0.5) * 26));
        double high = 60 + 50 * Math.sin(2.1 * step) + 45 * Math.sin(z / 900);
        return 25 + 110 * Math.sin(x / 2300) + (Math.floorMod((long) step, 2) == 0 ? cliff : 1 - cliff) * (high + 60) + 12 * Math.sin(x / 95) * Math.sin(z / 120);
    }

    private static double[] tile(int scale, int z0, int x0) {
        float res = WorldPipelineModelConfig.nativeResolution();
        int pad = TalusBefore.nativePad() + 1, oi = Math.floorDiv(z0 - 1, scale) - pad, oj = Math.floorDiv(x0 - 1, scale) - pad;
        int n = (SIZE + 2) / scale + 3 + 2 * pad;
        float[] e = new float[n * n];
        for (int q = 0; q < e.length; q++) e[q] = (float) ground((oj + q % n + 0.5) * res, (oi + q / n + 0.5) * res);
        TalusBefore.Tile t = TalusBefore.compute(e, n, n, oi, oj, scale, z0, x0, SIZE, SIZE);
        double[] out = new double[14];
        for (short v : t.cls) {
            out[TalusBefore.zone(v)]++;
            out[6] += TalusBefore.looseBlocks(v);
            out[7] += TalusBefore.sourceRise(v);
        }
        int m = SIZE + 2;
        float[] big = new float[m * m], near = new float[m * m];
        short[] water = new short[m * m];
        for (int q = 0; q < big.length; q++) {
            int r = q / m, c = q % m;
            big[q] = (float) ground((x0 + c - 0.5) * res / scale, (z0 + r - 0.5) * res / scale);
            double lake = Math.hypot(r - 20, c - 90);
            water[q] = lake < 12 ? (short) big[q] : RiverCarver.NO_WATER;
            near[q] = (float) Math.exp(-Math.max(0, lake - 12) * res / scale / WaterContext.NEAR_FOLD);
        }
        float[] dry = big.clone();
        TalusBefore.applyRaise(dry, t, null, null, SIZE, SIZE);
        float[] wet = big.clone();
        TalusBefore.applyRaise(wet, t, water, near, SIZE, SIZE);
        for (int q = 0; q < big.length; q++) {
            double weight = (q * 2654435761L & 0xFFFFFF) / (double) 0x1000000;
            out[8] += t.raise[q];
            out[9] += weight * t.raise[q];
            out[10] += dry[q] - big[q];
            out[11] += weight * (dry[q] - big[q]);
            out[12] += wet[q] - big[q];
            out[13] += weight * (wet[q] - big[q]);
        }
        return out;
    }
}
