package com.github.xandergos.terraindiffusionmc.weather;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Random;

/**
 * The table E[r₀²] of {@link WeatherModel}, which is made without a power function where the rain level is 1 anyway, is
 * bit for bit the one of the plain formula: for the samples of six seeds, both fields, all 201 rain fractions. Needs no
 * game. Prints both times.
 */
public final class MeanR2Check {
    private MeanR2Check() {
    }

    public static void main(String[] args) throws Exception {
        Method table = WeatherModel.class.getDeclaredMethod("meanR2", float[].class, float[].class, float[].class);
        Method moisture = WeatherModel.class.getDeclaredMethod("moisture", float.class, float.class, float.class, float.class, float.class, float.class);
        Method texture = WeatherModel.class.getDeclaredMethod("texture", float.class, float.class, float.class);
        for (Method m : new Method[]{table, moisture, texture}) m.setAccessible(true);
        int n = 60_000, differ = 0, all = 0;
        long plain = 0, now = 0;
        for (long seed : new long[]{1, 42, -7, 4940325895194806924L, 3997601788640906987L, Long.MIN_VALUE}) {
            WeatherModel w = new WeatherModel(seed);
            Random r = new Random(seed);
            for (int field = 0; field < 2; field++) {
                float[] v = new float[n], q = new float[201], a = new float[201], b = new float[201];
                for (int i = 0; i < n; i++) {
                    float x = r.nextFloat() * 1000f, z = r.nextFloat() * 1000f, t = r.nextFloat() * 1000f;
                    v[i] = (float) (field == 0 ? moisture.invoke(w, x, z, t, x * 7.3f, z * 7.3f, t * 3.1f) : texture.invoke(w, x, z, t));
                }
                Arrays.sort(v);
                for (int k = 0; k <= 200; k++) q[k] = v[Math.min(n - 1, (int) ((long) k * n / 200))];
                long t0 = System.nanoTime();
                formula(v, q, a);
                long t1 = System.nanoTime();
                table.invoke(null, v, q, b);
                plain += t1 - t0;
                now += System.nanoTime() - t1;
                for (int k = 0; k <= 200; k++, all++) if (Float.floatToRawIntBits(a[k]) != Float.floatToRawIntBits(b[k])) differ++;
            }
        }
        System.out.printf("MeanR2Check %s: %d of %d values differ; a table took %d ms by the formula, %d ms now%n", differ == 0 ? "PASS" : "FAIL",
                differ, all, plain / 12_000_000, now / 12_000_000);
        System.exit(differ == 0 ? 0 : 1);
    }

    /** As it is written in the comment of the table. */
    private static void formula(float[] v, float[] q, float[] out) {
        for (int k = 0; k <= 200; k++) {
            double s = 0;
            for (float m : v) {
                if (m >= q[k]) break;
                s += Math.pow(Math.min(1.0, (q[k] - m) / 0.10), 1.6);
            }
            out[k] = (float) Math.max(1e-6, s / v.length);
        }
    }
}
