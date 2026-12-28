package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * Self-checking test of {@link SingleBlocks} (run its main; part of the build). On a slope with a wall it plants a knob, a
 * shaft, a fin and a slot one block wide, a boulder of two by two and a corner of a wall, knobs by a river and in the sea,
 * and looks which of them are left; and two tiles that overlap must agree. {@code fault} as argument keeps the river
 * from the step, which must be found.
 */
public final class SingleBlocksCheck {
    private static final int N = 96;
    private static final float BM = 3.75f;
    private static int fails;

    public static void main(String[] args) {
        boolean fault = args.length > 0;
        float[] was = new float[N * N], near = new float[N * N];
        for (int r = 0; r < N; r++) {
            for (int c = 0; c < N; c++) {
                // a slope of 31 degrees with a wall of 60 m across it, and the sea past row 80
                was[r * N + c] = r > 80 ? -5f : 100f + 0.6f * BM * c + (c > 40 ? 60f : 0f) + 0.4f * (float) Math.sin(r * 1.7 + c * 2.3);
                near[r * N + c] = r > 60 && r < 74 ? 1f : 0f;
            }
        }
        int knob = 20 * N + 20, shaft = 20 * N + 60, bank = 66 * N + 20, stack = 85 * N + 30, fin = 30 * N + 20, boulder = 40 * N + 20, corner = 50 * N + 41, pair = 22 * N + 70, shore = 12 * N + 20;
        for (int at : new int[] {knob, bank, shore, fin - 1, fin, fin + 1, boulder, boulder + 1, boulder + N, boulder + N + 1}) was[at] += 12f;
        was[shaft] -= 15f;
        was[stack] = 20f;
        was[corner] = was[corner - 1] + 2f;   // a notch in the rim of the wall
        // two single blocks that touch at a corner, one over the other: what comes out may not hang on which is looked at first
        was[pair] += 14f;
        was[pair + N + 1] -= 9f;

        short[] water = new short[N * N];
        java.util.Arrays.fill(water, RiverCarver.NO_WATER);
        for (int r = 10; r < 15; r++) for (int c = 21; c < 28; c++) water[r * N + c] = 150;   // a lake right beside the block

        float[] now = was.clone();
        SingleBlocks.mend(now, () -> fault ? null : near, fault ? null : water, N - 2, N - 2, BM);
        is("a knob comes down to what is beside it", now[knob] < was[knob] - 6f && now[knob] > was[knob] - 12f);
        is("a shaft fills up", now[shaft] > was[shaft] + 10f && now[shaft] < was[shaft] + 15f);
        is("a knob on a river's bank stays", now[bank] == was[bank]);
        is("a knob on a lake's shore stays", now[shore] == was[shore]);
        is("a stack in the sea stays", now[stack] == was[stack]);
        is("a fin one block wide comes down", now[fin - 1] < was[fin - 1] - 6f && now[fin] < was[fin] - 6f && now[fin + 1] < was[fin + 1] - 6f);
        is("a boulder of two by two blocks stays", now[boulder] == was[boulder] && now[boulder + N + 1] == was[boulder + N + 1]);
        is("a notch in a rim stays", now[corner] == was[corner]);
        int changed = 0;
        for (int q = 0; q < N * N; q++) if (now[q] != was[q]) changed++;
        is("nothing else changes (" + changed + " blocks did)", changed == 7);

        // the same ground cut into tiles, one edge right beside the planted blocks
        for (int cut : new int[] {19, 20, 21, 59, 60, 61, 70, 71}) {
            for (int side = 0; side < 2; side++) {
                int c0 = side == 0 ? 0 : cut - 1, w = side == 0 ? cut + 1 : N - cut + 1;
                float[] part = new float[N * w], by = new float[N * w];
                short[] wet = new short[N * w];
                for (int r = 0; r < N; r++) {
                    System.arraycopy(was, r * N + c0, part, r * w, w);
                    System.arraycopy(near, r * N + c0, by, r * w, w);
                    System.arraycopy(water, r * N + c0, wet, r * w, w);
                }
                SingleBlocks.mend(part, () -> by, wet, N - 2, w - 2, BM);
                boolean same = true;
                for (int r = 1; r < N - 1; r++) for (int c = 1; c < w - 1; c++) same &= part[r * w + c] == now[r * N + c0 + c];
                is("tiles agree, cut at " + cut + (side == 0 ? ", left" : ", right"), same);
            }
        }
        System.out.println(fails == 0 ? "SingleBlocksCheck: ok" : "SingleBlocksCheck: " + fails + " faults");
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void is(String what, boolean so) {
        if (so) return;
        fails++;
        System.out.println("FAIL  " + what);
    }
}
