package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * What becomes of the reef round a hotspot volcano: a rule, not a simulation. The volcano is worn down and sinks (the plate cools, the
 * swell fades, its neighbours press on it); a reef begins once the volcano sinks no faster than coral can follow in the
 * warmth of the water, and only while its summit still stands above the sea. Chosen numbers: a reef rises at most 10 mm a year, with
 * all of it in water that has 26 degrees or more in the coldest month and nothing of it at 18; it grows only while the sea
 * stands high in the ice ages, a tenth of the time, and loses 0.05 mm a year in the rest; land is worn down over 6 million years.
 * Of eight real islands seven come out with the right kind of reef, and their age alone would do as well.
 */
final class ReefRule {
    /** Share of the last 800,000 years with the sea less than 10 m under today's ({@link SeaLevels}), as the rule was tested. */
    private static final double HIGH_SEA = 0.100875;
    /** Times in a volcano's life that are looked at. */
    private static final int STEPS = 4000;

    enum Kind { NONE, FRINGING_OR_BARRIER, ATOLL, DROWNED }

    /**
     * @param ring  radius (km) of the volcano where its shore stood when the reef began, @param sunk depth (m) it has sunk since then
     * @param under depth (m) it has sunk since its summit went under the sea, @param sinks today (mm a year)
     * @param floor height (m) of its foot over the sea today
     */
    record Fate(Kind kind, double ring, double sunk, double under, double sinks, double floor) {
    }

    private ReefRule() {
    }

    /** How fast (mm a year) a reef can rise in the long run in water of this coldest month. */
    static double rise(double coldest) {
        return 10 * Math.max(0, Math.min(1, (coldest - 18) / 8)) * HIGH_SEA - .05 * (1 - HIGH_SEA);
    }

    /** @param coldestThen, coldestNow the coldest month (degrees) where it was born and where it is */
    static Fate of(PlanetSeaFloor.Life v, double coldestThen, double coldestNow) {
        double[] down = new double[STEPS + 1];
        double start = PlanetSeaFloor.depthOfAge(v.plateAtBirth());
        for (int i = 0; i <= STEPS; i++) {
            double t = v.age() * i / STEPS;
            down[i] = PlanetSeaFloor.depthOfAge(v.plateAtBirth() + t) - start + v.swell() * (1 - Math.exp(-t / 18)) + v.pressed() * (1 - Math.exp(-t / 1.5));
        }
        double wear = Math.exp(-v.age() / STEPS / 6), h = v.birth(), rate = 0, atBegin = Math.max(0, v.birth());
        int begin = 0, under = -1;
        boolean fast = false;
        for (int i = 0; i < STEPS; i++) {
            rate = (down[i + 1] - down[i]) / (v.age() / STEPS) / 1000;
            fast = rate > rise(coldestThen + (coldestNow - coldestThen) * (i + 1) / STEPS);
            if (under < 0) {
                h -= down[i + 1] - down[i];
                if (h > 0) h *= wear;
                else under = i;
            }
            if (fast) {
                begin = i + 1;
                atBegin = Math.max(0, h);
            }
        }
        double end = down[STEPS], floor = v.birth() - v.height() - end;
        if (fast) return new Fate(under < 0 ? Kind.NONE : Kind.DROWNED, 0, 0, under < 0 ? 0 : end - down[under], rate, floor);
        if (under >= 0 && begin > under) return new Fate(Kind.DROWNED, 0, 0, end - down[under], rate, floor);
        double stood = v.height() - v.birth() + down[begin];   // from the volcano's foot to the sea then
        double ring = v.radius() * Math.pow(1 - Math.pow(stood / (atBegin + stood), 1 / 1.8), 1 / 1.5);
        return new Fate(under < 0 ? Kind.FRINGING_OR_BARRIER : Kind.ATOLL, ring, end - down[begin], under < 0 ? 0 : end - down[under], rate, floor);
    }
}
