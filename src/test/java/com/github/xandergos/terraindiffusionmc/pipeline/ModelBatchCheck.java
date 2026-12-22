package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Random;

/**
 * Whether the models give each window the same bits in a batch of several as alone, and what a batch saves: the question to
 * answer on every device before runs are grouped differently. Run by {@code GoldenCheck}
 * with {@code batches} in place of a tape.
 */
public final class ModelBatchCheck {
    private ModelBatchCheck() {
    }

    /** Prints, per model and batch size, how many outputs differ in any bit, the largest difference, and the time per window. */
    public static void run() {
        ModelAssetManager.ensureAssetsReady();
        one("coarse", new int[]{1, 2, 4, 8}, 11, 64, 5, 1);
        one("base", new int[]{1, 2, 3, 4, 8}, 5, 64, 1, 58);
        one("decoder", new int[]{1, 2, 4}, 5, 256, 0, 0);
    }

    private static void one(String name, int[] batches, int channels, int S, int conds, int condDim) {
        OnnxModel.stand = null;
        try (OnnxModel m = new OnnxModel(ModelAssetManager.resolveAssetPath(name + "_model.onnx"), name)) {
            int max = batches[batches.length - 1], n = channels * S * S;
            Random r = new Random(3);
            float[] x = new float[max * n], label = new float[max];
            for (int k = 0; k < x.length; k++) x[k] = (float) r.nextGaussian();
            for (int b = 0; b < max; b++) label[b] = name.equals("coarse") ? 0.3f : 1.2f;
            float[][] cond = new float[conds][max * condDim];
            for (float[] c : cond) for (int k = 0; k < c.length; k++) c[k] = condDim == 1 ? -1.2f : (float) r.nextGaussian() * 0.5f;
            float[][] alone = null;
            for (int B : batches) {
                float[] xb = java.util.Arrays.copyOf(x, B * n);
                float[][] cb = new float[conds][];
                long[][] cs = new long[conds][];
                for (int c = 0; c < conds; c++) {
                    cb[c] = java.util.Arrays.copyOf(cond[c], B * condDim);
                    cs[c] = condDim == 1 ? new long[]{B} : new long[]{B, condDim};
                }
                try {
                    long t0 = System.nanoTime();
                    float[] out = m.runModel(xb, new long[]{B, channels, S, S}, java.util.Arrays.copyOf(label, B), conds == 0 ? null : cb,
                            conds == 0 ? null : cs);
                    double ms = (System.nanoTime() - t0) / 1e6;
                    float[] again = m.runModel(xb, new long[]{B, channels, S, S}, java.util.Arrays.copyOf(label, B), conds == 0 ? null : cb,
                            conds == 0 ? null : cs);
                    int on = out.length / B;
                    if (alone == null) {
                        // each window alone
                        alone = new float[max][];
                        for (int b = 0; b < max; b++) {
                            float[][] c1 = new float[conds][];
                            long[][] s1 = new long[conds][];
                            for (int c = 0; c < conds; c++) {
                                c1[c] = java.util.Arrays.copyOfRange(cond[c], b * condDim, (b + 1) * condDim);
                                s1[c] = condDim == 1 ? new long[]{1} : new long[]{1, condDim};
                            }
                            alone[b] = m.runModel(java.util.Arrays.copyOfRange(x, b * n, (b + 1) * n), new long[]{1, channels, S, S},
                                    new float[]{label[b]}, conds == 0 ? null : c1, conds == 0 ? null : s1);
                        }
                    }
                    int differ = 0, unsteady = 0;
                    double most = 0;
                    for (int b = 0; b < B; b++)
                        for (int k = 0; k < on; k++) {
                            float u = alone[b][k], v = out[b * on + k];
                            if (Float.floatToRawIntBits(u) != Float.floatToRawIntBits(v)) differ++;
                            if (Float.floatToRawIntBits(v) != Float.floatToRawIntBits(again[b * on + k])) unsteady++;
                            most = Math.max(most, Math.abs(u - v));
                        }
                    System.out.printf("BATCH %s of %d: %d of %d values differ from the window alone (most %.3g), %d differ when repeated, %.0f ms a window%n",
                            name, B, differ, out.length, most, unsteady, ms / B);
                } catch (RuntimeException e) {
                    System.out.println("BATCH " + name + " of " + B + ": not possible: " + e.getCause());
                }
            }
        }
    }
}
