package com.github.xandergos.terraindiffusionmc.pipeline;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Stands in for the three diffusion models with plain arithmetic, so the whole pipeline around them runs without the model
 * files: the coarse "model" answers the smoothed conditioning hint, the latent one the coarse elevation interpolated, the
 * decoder a smooth texture. The ground is rougher than the real one but has mountains, coasts, rivers and climates, so the
 * golden check can cover many more places than a tape of real model runs could.
 */
public final class StandInModels implements OnnxModel.Stand {
    /** Height (in the decoder's units) of the texture. */
    private static final float TEX = 3f;

    /** Height (m) under which land is pressed flat towards the coast, 0 for none: the ground of a large river's lowest valley, which falls by less than a metre a kilometre. */
    public static float flat = 0f;

    public static void use() {
        OnnxModel.stand = (name, inputs) -> metered(new StandInModels(), name, inputs);
    }

    /** A game folder with empty files in place of the terrain models and round numbers for what comes with them: else the game would fetch them, two gigabytes. */
    public static void files(Path game) throws IOException {
        Path models = Files.createDirectories(game.resolve("terrain-diffusion-models")), config = Files.createDirectories(game.resolve("config")).resolve("terrain-diffusion-mc.properties");
        if (!Files.exists(config) || !Files.readString(config).contains("validate_model=false")) Files.writeString(config, "validate_model=false\n");
        for (String n : new String[]{"base_model.onnx", "coarse_model.onnx", "decoder_model.onnx"}) if (!Files.exists(models.resolve(n))) Files.createFile(models.resolve(n));
        // height, warmth, its change over the year, rain and its change: the least, the quarters and the most of all places on earth, 64 steps between them
        Path earth = models.resolve("pipeline_data.json");
        if (!Files.exists(earth)) {
            float[][] quarters = {{-8800, -4350, -1700, 330, 5800}, {-8, 10, 22, 27, 36}, {-1200, -200, 0, 200, 750}, {0, 300, 600, 1200, 6400}, {0, 35, 60, 95, 200}};
            StringBuilder b = new StringBuilder("{\"n_quantiles\": 64, \"a_temp_std\": -35, \"b_temp_std\": 1200, \"temp_std_p1\": -900, \"temp_std_p99\": 630, \"data_quantile_tables\": [");
            for (float[] q : quarters) {
                b.append(q == quarters[0] ? "[" : "], [");
                for (int k = 0; k < 64; k++) {
                    float at = k * 4f / 63f;
                    int n = Math.min(3, (int) at);
                    b.append(k == 0 ? "" : ", ").append(q[n] + (q[n + 1] - q[n]) * (at - n));
                }
            }
            Files.writeString(earth, b.append("]]}"));
        }
        Path numbers = models.resolve("world_pipeline_config.json");
        if (!Files.exists(numbers)) Files.writeString(numbers, """
                {"coarse_means": [0, 0, 0, 0, 0, 0], "coarse_stds": [1, 1, 1, 1, 1, 1], "coarse_pooling": 1, "cond_snr": [0.5, 0.5, 0.5, 0.5, 0.5],
                 "frequency_mult": [1, 1, 1, 1, 1], "latent_compression": 8, "native_resolution": 30, "residual_mean": 0, "residual_std": 1}
                """);
    }

    /** CPU time (ns) and bytes allocated by what stands in for the models, to be left out of the cost of the code around. */
    public static final AtomicLong CPU = new AtomicLong(), ALLOCATED = new AtomicLong();
    private static final com.sun.management.ThreadMXBean MX =
            (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();

    static float[] metered(OnnxModel.Stand s, String name, Object[][] inputs) {
        long c0 = MX.getCurrentThreadCpuTime(), a0 = MX.getCurrentThreadAllocatedBytes();
        try {
            return s.run(name, inputs);
        } finally {
            CPU.addAndGet(MX.getCurrentThreadCpuTime() - c0);
            ALLOCATED.addAndGet(MX.getCurrentThreadAllocatedBytes() - a0);
        }
    }

    @Override
    public float[] run(String name, Object[][] inputs) {
        float[] x = (float[]) inputs[0][1];
        long[] xShape = (long[]) inputs[0][2];
        float[] noiseLabels = (float[]) inputs[1][1];
        float[][] condInputs = new float[inputs.length - 2][];
        for (int i = 0; i < condInputs.length; i++) condInputs[i] = (float[]) inputs[2 + i][1];
        int B = (int) xShape[0], S = (int) xShape[2], n = S * S;
        switch (name) {
            case "coarse" -> {
                float[] out = new float[B * 6 * n];
                for (int b = 0; b < B; b++) coarse(x, b * 11 * n, noiseLabels[b], condInputs, b, S, out, b * 6 * n);
                return out;
            }
            case "base" -> {
                float[] out = new float[B * 5 * n];
                for (int b = 0; b < B; b++) base(x, b * 5 * n, noiseLabels[b], condInputs[0], b * 58, S, out);
                return out;
            }
            default -> {
                float[] out = new float[B * n];
                for (int b = 0; b < B; b++) decoder(x, b * 5 * n, noiseLabels[b], S, out, b * n);
                return out;
            }
        }
    }

    private static void coarse(float[] x, int x0, float label, float[][] cond, int b, int S, float[] out, int o0) {
        int n = S * S;
        float sd = EDMScheduler.SIGMA_DATA;
        float sigma = sd * (float) Math.tan(label);
        float cIn = 1f / (float) Math.sqrt(sigma * sigma + sd * sd);
        float cSkip = sd * sd / (sigma * sigma + sd * sd), cOut = sigma * sd / (float) Math.sqrt(sigma * sigma + sd * sd);
        int[] from = {0, -1, 1, 2, 3, 4};
        for (int ch = 0; ch < 6; ch++) {
            float[] target = new float[n];
            if (from[ch] >= 0) {
                double snr = 8.0 * Math.exp(cond[from[ch]][b]);
                float inv = (float) Math.sqrt(1 + snr * snr);
                int o = x0 + (6 + from[ch]) * n;
                for (int r = 0; r < S; r++)
                    for (int c = 0; c < S; c++) target[r * S + c] = mean(x, o, S, r, c, 2) * inv * sd;
            }
            for (int p = 0; p < n; p++) {
                float sample = x[x0 + ch * n + p] / cIn;
                out[o0 + ch * n + p] = (target[p] - cSkip * sample) / cOut;
            }
        }
    }

    private static void base(float[] x, int x0, float t, float[] cond, int c0, int S, float[] out) {
        int n = S * S;
        float cosT = (float) Math.cos(t), sinT = (float) Math.sin(t);
        float[] v = new float[16];
        for (int q = 0; q < 16; q++)
            v[q] = cond[c0 + q] / WorldPipeline.MP_CONCAT_SCALES[0] * WorldPipeline.COND_STDS[0] + WorldPipeline.COND_MEANS[0];
        for (int ch = 0; ch < 5; ch++)
            for (int r = 0; r < S; r++)
                for (int c = 0; c < S; c++) {
                    float target = 0f;
                    if (ch == 4) {
                        float y = 1f + (r + 0.5f) / 32f - 0.5f, xx = 1f + (c + 0.5f) / 32f - 0.5f;
                        int y0 = (int) y, q0 = (int) xx;
                        float fy = y - y0, fx = xx - q0;
                        float e = v[y0 * 4 + q0] * (1 - fy) * (1 - fx) + v[y0 * 4 + q0 + 1] * (1 - fy) * fx
                                + v[(y0 + 1) * 4 + q0] * fy * (1 - fx) + v[(y0 + 1) * 4 + q0 + 1] * fy * fx;
                        // (the elevation comes as its square root)
                        if (flat > 0f && e > 0f) e *= e * e / (e * e + flat);
                        target = (e - WorldPipeline.LOWFREQ_MEAN) / WorldPipeline.LOWFREQ_STD;
                    }
                    int k = x0 + ch * n + r * S + c;
                    out[k] = (target - cosT * x[k]) / sinT;
                }
    }

    private static void decoder(float[] x, int x0, float t, int S, float[] out, int o0) {
        float cosT = (float) Math.cos(t), sinT = (float) Math.sin(t);
        for (int r = 0; r < S; r++)
            for (int c = 0; c < S; c++) {
                float target = TEX * mean(x, x0, S, r, c, 3) / sinT;
                out[o0 + r * S + c] = (target - cosT * x[x0 + r * S + c]) / sinT;
            }
    }

    /** Mean of the pixels within {@code rad} rows and columns of (r, c) in an S x S plane. */
    private static float mean(float[] x, int o, int S, int r, int c, int rad) {
        float s = 0;
        int k = 0;
        for (int a = Math.max(0, r - rad); a <= Math.min(S - 1, r + rad); a++)
            for (int b = Math.max(0, c - rad); b <= Math.min(S - 1, c + rad); b++) {
                s += x[o + a * S + b];
                k++;
            }
        return s / k;
    }
}
