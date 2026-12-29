package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;

/**
 * Whether a new world of 1 block = 1 metre begins where its first month is mild, over made-up planets: for each of the twelve months,
 * with land on one side of the equator only, with the mild land all desert, on a planet of ice. The month's mean is counted here day
 * by day. With {@code -Dplanets=seed,seed...} also over real maps ({@code -Dkept=folder}: those kept there), whose lines are for reading.
 */
public final class SpawnClimateCheck {
    private static int failed, compared;

    public static void main(String[] args) {
        WorldPlanet.set(WorldPlanet.CURRENT, ContinentSize.EARTH, WorldScaleManager.METRE);
        SpawnClimate.Planet earth = made(-90, 90, 0, 900), north = made(35, 90, 0, 900), ice = made(-90, 90, -45, 900), dry = made(-90, 90, 0, 100);
        // of land that is desert everywhere but north of 52 degrees
        SpawnClimate.Planet far = new SpawnClimate.Planet() {
            public boolean inland(int row, int col) {
                return true;
            }

            public float[] climate(int row, int col) {
                return (WorldPlanet.latitudeOfRow(row) > 52 ? earth : dry).climate(row, col);
            }
        };
        int cold = 0, belowMild = 0;
        for (int month = 0; month < 12; month++) {
            Season.setOffsetDays(Season.monthStartDoy(month));
            double doy = SpawnClimate.startMonth();
            must(Season.monthOfDoy((int) doy) == month, "month " + month + " is looked at as itself");
            int[] at = SpawnClimate.find(earth, doy);
            float t = at == null ? Float.NaN : mean(earth, at[0], at[1], month);
            must(at != null && t >= SpawnClimate.MILD - 0.5 && t <= SpawnClimate.WARM + 0.5, Season.monthName(month) + ": " + place(at) + " with " + t + " degrees");
            // the old choice, 45 degrees north whatever the month
            if (mean(earth, (int) Math.round(WorldPlanet.rowOfLatitude(45)), 0, month) < 0) cold++;
            int[] n = SpawnClimate.find(north, doy);
            boolean any = false;
            for (double lat = 35; lat <= 60; lat += 0.5) any |= mean(north, (int) Math.round(WorldPlanet.rowOfLatitude(lat)), 0, month) >= 0.5;
            float tn = n == null ? Float.NaN : mean(north, n[0], n[1], month);
            must(any ? n != null && tn >= -0.5 : n == null || tn >= -0.5, Season.monthName(month) + ", land in the north only: " + place(n) + " with " + tn + " degrees");
            if (tn < SpawnClimate.MILD) belowMild++;
            must(SpawnClimate.find(ice, doy) == null, Season.monthName(month) + ": a planet of ice has none");
            must(SpawnClimate.find(dry, doy) == null, Season.monthName(month) + ": a planet of deserts has none");
            int[] f = SpawnClimate.find(far, doy);
            must(f == null || WorldPlanet.latitudeOfRow(f[0]) > 51.9 && mean(far, f[0], f[1], month) >= -0.5, Season.monthName(month) + ", desert south of 52 degrees: " + place(f));
        }
        must(cold >= 3 && cold <= 5, "planted: without the search " + cold + " months begin in the frost");
        must(belowMild >= 1, "where nothing is mild a place without frost is taken (" + belowMild + " months)");
        Season.setOffsetDays(Season.monthStartDoy(6));
        int[] july = SpawnClimate.find(far, SpawnClimate.startMonth());
        Season.setOffsetDays(0);
        int[] january = SpawnClimate.find(far, SpawnClimate.startMonth());
        must(july != null && january == null, "a start in July lies farther north than one in January could: " + place(july) + ", " + place(january));
        // higher up it is colder: what is mild in the lowland is not on a mountain
        Season.setOffsetDays(Season.monthStartDoy(3));
        int[] a = SpawnClimate.find(earth, SpawnClimate.startMonth());
        float low = SpawnClimate.month(earth, a[0], a[1], 200, SpawnClimate.startMonth()), high = SpawnClimate.month(earth, a[0], a[1], 3200, SpawnClimate.startMonth());
        must(low - high > 12 && low - high < 25, "3,000 m up it is " + (low - high) + " degrees colder");
        real();
        Season.setOffsetDays(0);
        System.out.println(failed == 0 && compared > 0 ? "PASS" : "FAIL: " + failed);
        if (failed > 0 || compared == 0) System.exit(1);
    }

    /** Land between two latitudes, 200 m high, a climate by latitude alone. */
    private static SpawnClimate.Planet made(double from, double to, float colder, float rain) {
        return new SpawnClimate.Planet() {
            public boolean inland(int row, int col) {
                double lat = WorldPlanet.latitudeOfRow(row);
                return lat >= from && lat <= to;
            }

            public float[] climate(int row, int col) {
                float a = (float) Math.abs(WorldPlanet.latitudeOfRow(row));
                return new float[]{200, 28 - 0.45f * a + colder, 100 * (0.5f + 0.17f * a), rain};
            }
        };
    }

    /** The mean of a month in a cell, day by day. */
    private static float mean(SpawnClimate.Planet planet, int row, int col, int month) {
        float[] c = planet.climate(row, col);
        float swing = Seasons.climateAmplitude(c[2], c[1], c[3], c[0]);
        double south = WorldPlanet.southWeight(WorldPlanet.latitudeOfRow(row)), sum = 0;
        for (int d = 0; d < Season.monthLength(month); d++) {
            double day = Season.monthStartDoy(month) + d + 0.5;
            sum += (1 - south) * Seasons.tempOffset(day, swing) + south * Seasons.tempOffset((day + 182.5) % 365, swing);
        }
        return c[1] + (float) (sum / Season.monthLength(month));
    }

    private static void real() {
        String seeds = System.getProperty("planets");
        if (seeds == null) return;
        for (String s : seeds.split(",")) {
            long t = System.nanoTime();
            String kept = System.getProperty("kept");
            if (kept != null) KeptPlanet.open(java.nio.file.Path.of(kept, s), Long.parseLong(s));
            PlanetMap map = kept == null ? new PlanetMap(Long.parseLong(s), ContinentSize.EARTH, WorldTectonics.PLATES) : KeptPlanet.of(Long.parseLong(s), ContinentSize.EARTH, WorldTectonics.PLATES, false).map();
            SpawnClimate.Planet p = SpawnClimate.of(map);
            int[] old = map.temperateLandCell();
            System.out.printf("%s (map made in %d s), looked for so far at %s%n", s, (System.nanoTime() - t) / 1_000_000_000L, place(old));
            int frost = 0, frostOld = 0;
            for (int month = 0; month < 12; month++) {
                Season.setOffsetDays(Season.monthStartDoy(month));
                long b = System.nanoTime();
                int[] at = SpawnClimate.find(p, SpawnClimate.startMonth());
                double ms = (System.nanoTime() - b) / 1e6;
                float was = old == null ? Float.NaN : mean(p, old[0], old[1], month), is = at == null ? Float.NaN : mean(p, at[0], at[1], month);
                float[] c = at == null ? new float[4] : p.climate(at[0], at[1]);
                if (was < 0) frostOld++;
                if (!(is >= 0)) frost++;
                System.out.printf("  %-9s so far %6.1f, now %5.1f at %s, year %.1f, %.0f mm, %.0f m; found in %.0f ms%n", Season.monthName(month), was, is, place(at), c[1], c[3], c[0], ms);
            }
            System.out.printf("  frost in the first month: so far in %d of 12, now in %d%n", frostOld, frost);
            must(frost == 0, s + ": no first month with frost");
        }
    }

    private static String place(int[] at) {
        return at == null ? "none" : String.format("(%d, %d), latitude %.1f", at[0], at[1], WorldPlanet.latitudeOfRow(at[0]));
    }

    private static void must(boolean ok, String what) {
        compared++;
        if (!ok) failed++;
        System.out.println((ok ? "ok    " : "FAULT ") + what);
    }
}
