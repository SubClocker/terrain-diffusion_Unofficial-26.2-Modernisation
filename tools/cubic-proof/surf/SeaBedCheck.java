package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * SeaBed.apply on a made-up tile of a metre world with land, sea, a river whose bed lies under the sea's level, a lagoon, a dip without a way to the sea and mud laid down by a delta: the open sea gets the
 * curve, all others keep their depth to the last bit. Then each of the four is forgotten on purpose, and the check has to tell.
 */
public final class SeaBedCheck {
    static final int H = 240, W = 240, SCALE = com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.METRE, N = 12;

    /** Wrong columns: sea without the curve, land, river, lagoon, dip, delta. */
    static int[] wrong(boolean river, boolean quiet, boolean low, boolean mud) {
        com.github.xandergos.terraindiffusionmc.world.ExactPlaces.set(true);
        int R = W + 2;
        float[] g = new float[(H + 2) * R];
        short[] water = new short[g.length];
        java.util.Arrays.fill(water, RiverCarver.NO_WATER);
        byte[] lagoon = new byte[N * N];
        boolean[] dips = new boolean[N * N];
        float[] delta = new float[H * W];
        // (rows are blocks from the shore; native pixels of 30 blocks from pixel 0 on, two of them round the tile)
        for (int r = 0; r < H + 2; r++) for (int c = 0; c < R; c++) {
            int k = r * R + c;
            g[k] = r < 40 ? (40 - r) * 0.1f : -(r - 39) * 0.02f;
            if (c >= 200 && c < 220) {
                g[k] = -1.5f;
                water[k] = 0;
            }
        }
        for (int i = 0; i < N; i++) lagoon[i * N] = 1;
        for (int i = 0; i < N; i++) dips[i * N + 4] = true;
        for (int r = 0; r < H; r++) for (int c = 168; c < 190; c++) delta[r * W + c] = 1f;
        float[] was = g.clone();
        SeaBed.apply(g, river ? water : null, low ? dips : null, quiet ? lagoon : null, mud ? delta : null, N, N, 0, 0, H, W, 0, 0, SCALE);
        int[] bad = new int[6], seen = new int[6];
        for (int r = 1; r <= H; r++) for (int c = 1; c <= W; c++) {
            int k = r * R + c, x = c - 1;
            boolean same = Float.floatToRawIntBits(g[k]) == Float.floatToRawIntBits(was[k]);
            // (the lagoon lies in blocks 0 to 30, the dip from 120 to 150; from a pixel and a half beside them on it is open sea again)
            int kind = water[k] == 0 ? 2 : was[k] >= 0 ? 1 : x < 25 ? 3 : x >= 125 && x < 145 ? 4 : x >= 170 && x < 188 ? 5 : x >= 222 ? 0 : -1;
            if (kind < 0) continue;
            seen[kind]++;
            if (kind == 0 ? Math.abs(g[k] + SeaBed.depth(-was[k])) > 1e-5f : !same) bad[kind]++;
        }
        for (int s : seen) if (s < 100) throw new IllegalStateException("next to nothing was compared: " + java.util.Arrays.toString(seen));
        return bad;
    }

    public static void main(String[] a) {
        int[] now = wrong(true, true, true, true);
        System.out.println("wrong columns of the sea, the land, the river, the lagoon, the dip, the delta: " + java.util.Arrays.toString(now));
        boolean ok = java.util.Arrays.stream(now).sum() == 0;
        String[] names = {"river", "lagoon", "dip", "delta"};
        for (int f = 0; f < 4; f++) {
            int[] w = wrong(f != 0, f != 1, f != 2, f != 3);
            boolean told = w[f + 2] > 0;
            ok &= told;
            System.out.println("the " + names[f] + " forgotten on purpose: " + java.util.Arrays.toString(w) + (told ? " told" : " NOT TOLD"));
        }
        System.out.println(ok ? "PASS" : "FAILED");
        System.exit(ok ? 0 : 1);
    }
}
