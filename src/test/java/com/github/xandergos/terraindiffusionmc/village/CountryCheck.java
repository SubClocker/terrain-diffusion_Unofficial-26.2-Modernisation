package com.github.xandergos.terraindiffusionmc.village;

import java.lang.reflect.Field;
import java.util.Arrays;

/**
 * Self-checking test (run its main): a walk over the country costs the same wherever in the world the same ground lies, and
 * holds no more of it there than near the middle of the world.
 */
public final class CountryCheck {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** A walk over made-up hills with a river and a lake that lie round (mx, mz), wherever that is; the ways, and the size of what it has for the ground. */
    private static float[] costs(int mx, int mz, double reach, int[] held) throws ReflectiveOperationException {
        Country.clear();
        Country.source = (x0, z0) -> {
            Country.Sheet s = new Country.Sheet();
            for (int k = 0; k < s.g.length; k++) {
                int x = x0 + k % Country.K * Country.C - mx, z = z0 + k / Country.K * Country.C - mz;
                s.g[k] = (float) (12 * Math.sin(x / 90.0) * Math.cos(z / 130.0) + 0.02 * x);
                s.steep[k] = Math.abs(x + z) % 97 / 97f;
                s.water[k] = Math.hypot(x - 200, z + 150) < 60 ? Country.OPEN : Math.abs(x + 80 - z / 3) < 9 ? Country.RIVER : Country.DRY;
            }
            return s;
        };
        Country.Walk w = new Country.Walk(mx, mz, reach);
        w.start(mx, mz, 0, 0);
        w.run(4 * reach, Double.NaN, Double.NaN);
        float[] out = Arrays.copyOf(w.cost, w.cost.length + 1);
        for (int i = 0; i < w.cost.length; i++) out[w.cost.length] += w.steep(i);   // (reads every cell, the last ones too)
        Field f = Country.Walk.class.getDeclaredField("sheets");
        f.setAccessible(true);
        held[0] = ((Object[]) f.get(w)).length;
        return out;
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        try {
            for (double reach : new double[]{40, 333, 900}) {
                int[] held = new int[1];
                float[] want = costs(0, 0, reach, held);
                int far = 0;
                for (float c : want) if (c < 1e9) far++;
                check("reach " + (int) reach + ": the walk leads somewhere: " + far + " of " + want.length + " cells", far > want.length / 4);
                boolean same = true;
                int most = held[0];
                // in every place of a sheet, and from one end of a planet to the other
                for (int k = 0; k < 64; k++) {
                    same &= Arrays.equals(want, costs(8 * k, -8 * (63 - k), reach, held));
                    most = Math.max(most, held[0]);
                }
                for (int[] at : new int[][]{{4_147_024, -1_059_760}, {-5_300_000, 2_600_000}, {5_300_000, -2_600_000}, {69_760, -1_450_416}}) {
                    same &= Arrays.equals(want, costs(at[0], at[1], reach, held));
                    most = Math.max(most, held[0]);
                }
                check("   and costs the same everywhere", same);
                check("   room for " + most + " sheets at most", most <= (reach / Country.SHEET * 2 + 3) * (reach / Country.SHEET * 2 + 3));
            }
        } finally {
            Country.source = Country.WORLD;
            Country.clear();
        }
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
