package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.pipeline.PlateHistory;
import com.github.xandergos.terraindiffusionmc.pipeline.Volcanism;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * What a planet's plates did to each country ({@link PlateHistory}): fold belts and thrusts where they met, faults and lava where
 * they part, old quiet cores of the continents between, basalt under the sea.
 */
public final class PlanetSource implements RockSource {
    private static final double CELL = 7680, PERIOD = WorldPlanet.PERIOD_CELLS * CELL;
    private final long seed;
    private final PlateHistory plates;
    private final Height own;
    private final PlanetMap map;
    /** Heights of cells, whoever asks first works them out: 22 bits of the row, 13 of the column, 29 of the height. */
    private final AtomicLongArray heights = new AtomicLongArray(8192);

    public PlanetSource(long seed, PlateHistory plates, PlanetMap map) {
        this(seed, plates, (x, z) -> PlateHistory.height(map, x / CELL, z / CELL), map);
    }

    /** One without young volcanoes. */
    public PlanetSource(long seed, PlateHistory plates, Height own) {
        this(seed, plates, own, null);
    }

    private PlanetSource(long seed, PlateHistory plates, Height own, PlanetMap map) {
        this.map = map;
        this.seed = seed;
        this.plates = plates;
        this.own = own;
    }

    @Override
    public long seed() {
        return seed;
    }

    @Override
    public double period() {
        return PERIOD;
    }

    @Override
    public Volcanism.Field volcanoes() {
        return map == null ? null : Volcanism.field(map);
    }

    private double cell(long c, long r) {
        long col = Math.floorMod(c, (long) WorldPlanet.PERIOD_CELLS), key = r + (1 << 21) << 42 | col << 29;
        int slot = (int) (RockDice.mix(key) & 8191);
        long v = heights.getAcquire(slot);
        if (v == 0 || (v & -1L << 29) != key) heights.setRelease(slot, v = key | (long) (1000 * (Math.max(-12_000, Math.min(12_000, own.at(col * CELL, r * CELL))) + 13_000)));
        return (v & (1L << 29) - 1) / 1000.0 - 13_000;
    }

    /** Evened out over three cells (23 km). */
    @Override
    public double height(double x, double z) {
        double fx = x / CELL, fz = z / CELL;
        long c = (long) Math.floor(fx + 0.5), r = (long) Math.floor(fz + 0.5);
        double u = fx + 0.5 - c, v = fz + 0.5 - r, sum = 0;
        for (int j = -1; j <= 1; j++) {
            double wz = j < 0 ? 0.5 * (1 - v) * (1 - v) : j > 0 ? 0.5 * v * v : 0.75 - (v - 0.5) * (v - 0.5);
            for (int i = -1; i <= 1; i++) sum += wz * (i < 0 ? 0.5 * (1 - u) * (1 - u) : i > 0 ? 0.5 * u * u : 0.75 - (u - 0.5) * (u - 0.5)) * cell(c + i, r + j);
        }
        return sum;
    }

    @Override
    public double pressed(double x, double z) {
        return plates.at(PlateHistory.PRESSED, x, z);
    }

    @Override
    public double pressedOnce(double x, double z) {
        return plates.at(PlateHistory.PRESSED_ONCE, x, z);
    }

    @Override
    public double stretched(double x, double z) {
        return plates.at(PlateHistory.TORN, x, z);
    }

    @Override
    public double molten(double x, double z) {
        return plates.at(PlateHistory.MOLTEN, x, z);
    }

    @Override
    public double strike(double x, double z) {
        return strike(PlateHistory.CORE_X, x, z);
    }

    @Override
    public double strikeOnce(double x, double z) {
        return strike(PlateHistory.OLD_X, x, z);
    }

    /** At right angles to the way to the core; where no belt is near, any way that turns slowly. */
    private double strike(int part, double x, double z) {
        double t = 2 * Math.PI * RockDice.noise(seed ^ 0x54, x, z, 995_328, PERIOD);
        double nx = plates.at(part, x, z) + 0.03 * Math.cos(t), nz = plates.at(part + 1, x, z) + 0.03 * Math.sin(t);
        return Math.atan2(-nx, nz);
    }

    /** The line of the rift, with its floor to the right; where nothing is torn, {@link #strike}. */
    @Override
    public double strikeTorn(double x, double z) {
        double other = strike(x, z), c = plates.at(PlateHistory.TORN_X, x, z) + 0.05 * Math.cos(2 * other), s = plates.at(PlateHistory.TORN_Z, x, z) + 0.05 * Math.sin(2 * other);
        double line = 0.5 * Math.atan2(s, c);
        return Math.cos(line) * plates.at(PlateHistory.CORE_Z, x, z) - Math.sin(line) * plates.at(PlateHistory.CORE_X, x, z) < 0 ? line + Math.PI : line;
    }

    @Override
    public boolean sided() {
        return true;
    }

    @Override
    public double pressedSince(double x, double z) {
        return plates.at(PlateHistory.PRESSED_SINCE, x, z);
    }

    @Override
    public double pressedAgo(double x, double z) {
        return plates.at(PlateHistory.PRESSED_AGO, x, z);
    }

    @Override
    public double stretchedAgo(double x, double z) {
        return plates.at(PlateHistory.TORN_AGO, x, z);
    }

    @Override
    public double quiet(double x, double z) {
        return plates.at(PlateHistory.QUIET, x, z);
    }

    @Override
    public double lava(double x, double z) {
        return plates.at(PlateHistory.LAVA, x, z);
    }

    @Override
    public double arc(double x, double z) {
        return plates.at(PlateHistory.ARC, x, z);
    }

    @Override
    public double sea(double x, double z) {
        return plates.at(PlateHistory.SEA, x, z);
    }

    @Override
    public double seaAge(double x, double z) {
        return plates.at(PlateHistory.SEA_AGE, x, z);
    }
}
