package com.github.xandergos.terraindiffusionmc.far;

import java.util.HashMap;
import java.util.Map;

/** The snow of the distant ground: the model's word near by, the estimate farther out, no step between, nothing asked twice. */
public final class FarSnowCheck {
    private static int wrong;

    private static void check(boolean right, String what) {
        if (right) return;
        wrong++;
        System.out.println("  wrong: " + what);
    }

    public static void main(String[] a) {
        Map<String, Integer> asked = new HashMap<>();
        double x0 = 123_456, z0 = -987_654;
        // a snow line at 1000 m; nothing known in the east
        FarSnow s = new FarSnow((x, z, h, out) -> {
            asked.merge(x + " " + z + " " + h, 1, Integer::sum);
            out.cover = h > 1000 ? 1 : 0;
            return x < x0 + 20_000;
        }, x0, z0, 20);
        check(s.cover(x0, z0, 1500, 30) == 1, "white above the line, however warm the estimate");
        check(s.cover(x0, z0, 500, -30) == 0, "bare below it, however cold");
        check(Math.abs(s.cover(x0 - 5000, z0, 1050, 30) - 0.5) < 1e-6, "between two heights");
        check(s.cover(x0 + 25_000, z0, 1500, 30) == 0 && s.cover(x0 + 25_000, z0, 100, -30) == 1, "the estimate where the model knows nothing");
        check(s.cover(x0 - 90_000, z0, 2000, 0) == 1 && s.cover(x0 - 90_000, z0, 0, 0) == 0, "the estimate far away");
        check(s.cover(x0 - 90_000, z0, 2000, Double.NaN) == 0, "no climate, no snow");
        double most = 0, last = Double.NaN;
        for (double d = 0; d < 40_000; d += 30) {
            double c = s.cover(x0 - 0.6 * d, z0 + 0.8 * d, 1500, 5);   // (5 deg C at the sea: -4.75 up there)
            if (!Double.isNaN(last)) most = Math.max(most, Math.abs(c - last));
            last = c;
        }
        check(most < 0.02, "a step on the way out: " + most);
        for (int k = 0; k < 200_000; k++) s.cover(x0 + 29_999 * Math.cos(k), z0 + 29_999 * Math.sin(k), k % 9000, 0);
        int twice = 0;
        for (int n : asked.values()) if (n > 1) twice++;
        check(twice == 0, twice + " questions asked twice");
        float[] sea = s.seaLevel(1, new FarTile(256, 1, new float[]{1000}, null, new int[]{0}, null, new FarTile.Climate(new float[]{5}, new float[]{10})), z0, 7680);
        float[] summer = new FarSnow(com.github.xandergos.terraindiffusionmc.weather.snow.SnowSource.NONE, x0, z0, 200)
                .seaLevel(1, new FarTile(256, 1, new float[]{1000}, null, new int[]{0}, null, new FarTile.Climate(new float[]{5}, new float[]{10})), z0, 7680);
        check(sea[0] > 1.4 && sea[0] < 2.5 && summer[0] > 19 && summer[0] < 21.6, "winter and summer at the sea: " + sea[0] + ", " + summer[0]);
        System.out.printf("steepest step in 30 m %.4f, %d questions, sea level %.1f in January, %.1f in July: %s%n", most, asked.size(), sea[0], summer[0], wrong == 0 ? "PASS" : "FAIL " + wrong);
        if (wrong > 0) System.exit(1);
    }
}
