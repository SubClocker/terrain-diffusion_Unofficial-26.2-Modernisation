package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * Which part of a planet a new world of 1 block = 1 metre begins in: where the month it starts in is mild. Who begins has no
 * clothes against the frost and no fire. Asks only the map of the planet, which is there before any land is made.
 */
final class SpawnClimate {
    /** The start month's mean (degrees) somebody should begin with, and the least it may be. */
    static final float MILD = 5, WARM = 25, LEAST = 0;
    /** So far from the middle (degrees) it is all the same. */
    private static final float SAME = 4;
    /** {@link Seasons#humidityIndex}: neither desert and steppe nor rainforest. */
    private static final float DRY = 0.6f, WET = 1.8f;
    /**
     * Not in the mountains (m); up to {@link #HILLS} it is all the same; not so low that it may be sea or swamp in the end; and the
     * ice begins far from here (degrees).
     */
    private static final float HIGH = 700, HILLS = 300, LOW = 60;
    private static final int FARTHEST = 60;
    /** Not where the map's two ends meet (degrees of longitude). */
    private static final int ROUND = 120;
    /**
     * What counts how much: a degree of latitude away from 40 to 50 degrees, one away from longitude 0, one of warmth more than
     * {@link #SAME} away from the middle, one the whole year is below {@link #MILD}, 100 m over {@link #HILLS}.
     */
    private static final double BY_LATITUDE = 1, BY_LONGITUDE = 0.02, BY_WARMTH = 2, BY_YEAR = 1, BY_HEIGHT = 1;
    /** From one place looked at to the next: columns, and degrees of latitude. */
    private static final int COLUMNS = 16;
    private static final double LATITUDES = 1;

    /** What is known of a planet before its land is made. */
    interface Planet {
        /** Whether the coarse cell and those around it are land. */
        boolean inland(int row, int col);

        /** Of a coarse cell: {height m, yearly mean degrees there, BIO4 x100, rain mm a year}. */
        float[] climate(int row, int col);
    }

    private SpawnClimate() {
    }

    static Planet of(PlanetMap map) {
        return new Planet() {
            @Override
            public boolean inland(int row, int col) {
                for (int r = -4; r <= 4; r += 4) for (int c = -4; c <= 4; c += 4) if (!map.hintLand(col + c, row + r)) return false;
                return true;
            }

            @Override
            public float[] climate(int row, int col) {
                float[][] c = map.trueClimate(row, col, row + 1, col + 1);
                return new float[]{c[0][0], c[1][0], c[2][0], c[3][0]};
            }
        };
    }

    /** The mean temperature (degrees) of the month the world starts in, at {@code metres} above the sea in a coarse cell. */
    static float month(Planet planet, int row, int col, double metres, double doy) {
        float[] c = planet.climate(row, col);
        float lapse = Math.max(-9.8f, Math.min(-4.0f, -6.5f + 0.0015f * c[3])) / 1000f;
        float mean = c[1] + lapse * (float) (Math.max(0, metres) - Math.max(0, c[0]));
        float swing = Seasons.climateAmplitude(c[2], mean, c[3], (float) metres);
        float south = (float) WorldPlanet.southWeight(WorldPlanet.latitudeOfRow(row));
        return mean + (1 - south) * Seasons.tempOffset(doy, swing) + south * Seasons.tempOffset((doy + 182.5) % 365, swing);
    }

    /** The middle of the month the world starts in, as a day of the year. */
    static double startMonth() {
        return Season.dayOfYearOfDay(Season.offsetDays()) + 15;
    }

    /**
     * A coarse cell {row, column} of land, neither desert nor rainforest nor mountains nor shore, where the start month is mild: above all
     * between 11 and 19 degrees, then rather at a latitude of 40 to 50 degrees, on either side of the equator, rather low, rather near longitude 0,
     * and rather not where the winter is long. If there is none, one where that month has no frost in the mean; null if there is none
     * of these either.
     */
    static int[] find(Planet planet, double doy) {
        int[] best = null, second = null;
        double cost = Double.MAX_VALUE, costSecond = Double.MAX_VALUE;
        for (int c = 0; c <= WorldPlanet.PERIOD_CELLS * ROUND / 360; c += COLUMNS) {
            double away = BY_LONGITUDE * 360 * c / WorldPlanet.PERIOD_CELLS;
            if (away >= cost) break;
            for (int col = -c; col <= c; col += Math.max(1, 2 * c)) {
                for (double lat = -FARTHEST; lat <= FARTHEST; lat += LATITUDES) {
                    double all = away + BY_LATITUDE * Math.max(0, Math.abs(Math.abs(lat) - 45) - 5);
                    if (all >= cost) continue;
                    int row = (int) Math.round(WorldPlanet.rowOfLatitude(lat));
                    if (!planet.inland(row, col)) continue;
                    float[] w = planet.climate(row, col);
                    float moist = Seasons.humidityIndex(w[3], w[1]);
                    if (w[0] > HIGH || w[0] < LOW || moist < DRY || moist > WET) continue;
                    float t = month(planet, row, col, w[0], doy);
                    all += BY_WARMTH * Math.max(0, Math.abs(t - (MILD + WARM) / 2) - SAME) + BY_YEAR * Math.max(0, MILD - w[1]) + BY_HEIGHT * Math.max(0, w[0] - HILLS) / 100;
                    if (t >= MILD && t <= WARM && all < cost) {
                        cost = all;
                        best = new int[]{row, col};
                    } else if (t >= LEAST && !(t >= MILD && t <= WARM) && all < costSecond) {
                        costSecond = all;
                        second = new int[]{row, col};
                    }
                }
            }
        }
        return best != null ? best : second;
    }
}
