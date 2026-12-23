package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;

/** A made-up land for checks of who reads the list of settlements: hills, sea and rivers without the terrain models. */
public final class MadeUpLand {
    private MadeUpLand() {
    }

    /** The list is made on this land from now on; another seed is another world. */
    public static void use(int scale, long seed) {
        SettlementIndex.setForTools(scale, seed, 1);
        SiteClimate.setSource((i, j) -> new float[]{Math.max(1f, height(i, j)), (float) (11 - i / 8.0), 700f, 800f, 30f});
        SiteSurvey.source = MadeUpLand::survey;
    }

    private static float height(double row, double col) {
        return (float) (250 * Math.sin(row / 7) * Math.cos(col / 9) + 180 * Math.sin(row / 3.1 + col / 4.3) + 120);
    }

    private static float[][] survey(int ci0, int cj0, int n) {
        float[][] d = new float[6][n * n];
        for (int k = 0; k < n * n; k++) {
            int i = ci0 + k / n, j = cj0 + k % n, to = -1;
            float e = height(i, j), low = e;
            for (int q : new int[]{1, 3, 4, 6}) {
                float o = height(i + HydroNetwork.DI[q], j + HydroNetwork.DJ[q]);
                if (o < low) {
                    low = o;
                    to = q;
                }
            }
            float flow = (float) Math.pow(10, 3 * SettlementIndex.unit(SettlementIndex.mix(7, i, j)));
            d[0][k] = e;
            d[1][k] = d[2][k] = e - 20;
            d[3][k] = flow;
            d[4][k] = to;
            d[5][k] = e <= 0 ? HydroNetwork.SEA : flow > 5 ? HydroNetwork.RIVER : 0;
        }
        return d;
    }
}
