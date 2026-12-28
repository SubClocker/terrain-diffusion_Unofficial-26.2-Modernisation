package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * Takes down the single blocks and the fins one block wide that stand over what is beside them, and fills shafts and slots
 * one block wide: where walls are parted along beds and joints, a block now and then keeps its height while all round it
 * moved. Lidar ground in blocks of 3.75 m has 0.3 knobs and at most 0.3 shafts of two blocks to the km2 at Grand Canyon and
 * the Teton Range. Whatever is two blocks wide stays, and no more than one block in a thousand is touched.
 */
final class SingleBlocks {
    private SingleBlocks() {
    }

    /** How far (blocks) a block stands over or under what is beside it to be taken for one, and what is left of that. */
    private static final float ALONE = 1.1f, LEFT = 0.6f;
    /** Nearness to a river within which its banks lie: 45 m. */
    private static final float BANK = (float) Math.exp(-45 / WaterContext.NEAR_FOLD);

    /**
     * Mends the inner H x W blocks of {@code big} ((H + 2) x (W + 2), metres), each judged by the ground as it was, so that
     * two tiles agree on the blocks along their edge. Rivers and their banks ({@code near}, nearness to them as
     * {@link WaterContext#waterNear()}, or null: there are none; asked for once, and only if a block is to be mended), what
     * stands in water or beside it ({@code water}, its level over each block, or null) and what stands in the sea or at its
     * edge are left alone.
     */
    static void mend(float[] big, java.util.function.Supplier<float[]> near, short[] water, int H, int W, float bm) {
        int w = W + 2, n = 0;
        float[] banks = null;
        boolean asked = false;
        int[] at = new int[32];
        float[] to = new float[32];
        float alone = ALONE * bm;
        for (int r = 1; r <= H; r++) {
            for (int q = r * w + 1, end = q + W; q < end; q++) {
                float z = big[q], over = z - alone, under = z + alone;
                if (z <= 0f) continue;
                // of the four lines through a block at least three lead down (up) on both sides
                float t;
                if (count(big, q, w, over) >= 3) t = -third(-hi(big, q, 1), -hi(big, q, w), -hi(big, q, w + 1), -hi(big, q, w - 1)) + LEFT * bm;
                else if (rises(big, q, w, under) >= 3) t = third(lo(big, q, 1), lo(big, q, w), lo(big, q, w + 1), lo(big, q, w - 1)) - LEFT * bm;
                else continue;
                if (sea(big, q, w) || water != null && wet(water, q, w)) continue;
                if (!asked) banks = near.get();
                asked = true;
                if (banks != null && banks[q] > BANK) continue;
                if (n == at.length) {
                    at = java.util.Arrays.copyOf(at, 2 * n);
                    to = java.util.Arrays.copyOf(to, 2 * n);
                }
                at[n] = q;
                to[n++] = t;
            }
        }
        for (int i = 0; i < n; i++) big[at[i]] = to[i];
    }

    private static boolean sea(float[] z, int q, int w) {
        return Math.min(Math.min(lo(z, q, 1), lo(z, q, w)), Math.min(lo(z, q, w + 1), lo(z, q, w - 1))) <= 0f;
    }

    private static boolean wet(short[] water, int q, int w) {
        short none = RiverCarver.NO_WATER;
        return water[q] != none || water[q - 1] != none || water[q + 1] != none || water[q - w] != none || water[q + w] != none;
    }

    private static int count(float[] z, int q, int w, float below) {
        if (z[q - 1] > below && z[q - w] > below) return 0;   // (most ground: settled at once)
        return (hi(z, q, 1) <= below ? 1 : 0) + (hi(z, q, w) <= below ? 1 : 0) + (hi(z, q, w + 1) <= below ? 1 : 0) + (hi(z, q, w - 1) <= below ? 1 : 0);
    }

    private static int rises(float[] z, int q, int w, float above) {
        if (z[q - 1] < above && z[q - w] < above) return 0;
        return (lo(z, q, 1) >= above ? 1 : 0) + (lo(z, q, w) >= above ? 1 : 0) + (lo(z, q, w + 1) >= above ? 1 : 0) + (lo(z, q, w - 1) >= above ? 1 : 0);
    }

    /** The higher of the two blocks d before and after q. */
    private static float hi(float[] z, int q, int d) {
        return Math.max(z[q - d], z[q + d]);
    }

    private static float lo(float[] z, int q, int d) {
        return Math.min(z[q - d], z[q + d]);
    }

    /** The second lowest of four: at least three of them are as high as this. */
    private static float third(float a, float b, float c, float d) {
        float l1 = Math.min(a, b), h1 = Math.max(a, b), l2 = Math.min(c, d), h2 = Math.max(c, d);
        return Math.min(Math.max(l1, l2), Math.min(h1, h2));
    }
}
