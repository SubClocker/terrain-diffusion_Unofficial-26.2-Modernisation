package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.Volcanism;

/**
 * What a country has gone through, on the scale of tens of kilometres: the {@link RockHistory} draws its faults, folds and
 * intrusions from it. Pure functions of world metres. None of it may read a finished terrain tile, or what makes the ground could
 * not ask for the rock.
 */
public interface RockSource {
    long seed();

    /** Metres after which the world comes round again to the east; 0 if it never does. */
    double period();

    /** Mean height (m above sea level) of the land or sea floor over some 20 km. */
    double height(double x, double z);

    /** How hard the ground was pressed together lately (0..1): folds and thrusts of the last 90 million years. */
    double pressed(double x, double z);

    /** The same for the old mountains, 200 to 300 million years ago or more; mostly worn down since. */
    double pressedOnce(double x, double z);

    /** How far it is being pulled apart (0..1): normal faults. */
    double stretched(double x, double z);

    /** How much melt has come up (0..1): plutons, dykes, sills, flows. */
    double molten(double x, double z);

    /** Direction (radians, from east towards south) in which mountain belts and faults run. */
    double strike(double x, double z);

    // ---- what only plates can tell; without them nothing of it is known

    /** Direction of the old belts. */
    default double strikeOnce(double x, double z) {
        return strike(x, z);
    }

    /** Direction of faults and dykes where the ground is torn. */
    default double strikeTorn(double x, double z) {
        return strike(x, z);
    }

    /** Whether the core of a belt, or the floor of a rift, always lies to the right of its {@link #strike}. */
    default boolean sided() {
        return false;
    }

    /** Since when the ground has been pressed together, when it was pressed once, when it was torn (million years ago); NaN if unknown. */
    default double pressedSince(double x, double z) {
        return Double.NaN;
    }

    default double pressedAgo(double x, double z) {
        return Double.NaN;
    }

    default double stretchedAgo(double x, double z) {
        return Double.NaN;
    }

    /** How much of an old, quiet core of a continent this is (0..1): the oldest rock lies bare there. */
    default double quiet(double x, double z) {
        return 0;
    }

    /** How much of what was laid down lately is lava (0..1), and how much of that came up above a sinking plate. */
    default double lava(double x, double z) {
        return 0;
    }

    default double arc(double x, double z) {
        return 0;
    }

    /** How far this is sea floor of basalt and not a continent (0..1), and how old that floor is (million years). */
    default double sea(double x, double z) {
        return 0;
    }

    default double seaAge(double x, double z) {
        return 0;
    }

    /** The volcanoes of the world, whose rock lies over all other ({@link RockVolcano}); null for none. */
    default Volcanism.Field volcanoes() {
        return null;
    }

    /** Mean height of a country. */
    @FunctionalInterface
    interface Height {
        double at(double x, double z);
    }

    /**
     * A world without plates (one that comes round again after {@code period} metres, if that is not 0): high ground was pressed together, the rest is drawn from the seed. Belts of old mountains lie
     * anywhere, as on Earth.
     */
    record Seeded(long seed, double period, Height of, Volcanism.Field volcanoes) implements RockSource {
        /** One that never comes round again, with the volcanoes of such a world. */
        public Seeded(long seed, Height of) {
            this(seed, 0, of, Volcanism.endless(seed));
        }

        @Override
        public double height(double x, double z) {
            return of.at(x, z);
        }

        @Override
        public double pressed(double x, double z) {
            return ramp(500, 1700, height(x, z));
        }

        @Override
        public double pressedOnce(double x, double z) {
            return ramp(0.1, 0.45, RockDice.noise(seed ^ 0x51, x, z, 491_520, period)) * 0.95;
        }

        @Override
        public double stretched(double x, double z) {
            return ramp(0.1, 0.5, RockDice.noise(seed ^ 0x52, x, z, 368_640, period)) * (1 - pressed(x, z));
        }

        @Override
        public double molten(double x, double z) {
            double n = ramp(0.05, 0.5, RockDice.noise(seed ^ 0x53, x, z, 245_760, period));
            return Math.min(1, 0.08 + n * 0.75 + 0.35 * pressed(x, z));
        }

        @Override
        public double strike(double x, double z) {
            return Math.PI * (0.5 + 0.9 * RockDice.noise(seed ^ 0x54, x, z, period > 0 ? 995_328 : 983_040, period));
        }
    }

    /** 0 below a, 1 above b, smooth between. */
    static double ramp(double a, double b, double v) {
        double t = Math.min(1, Math.max(0, (v - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
