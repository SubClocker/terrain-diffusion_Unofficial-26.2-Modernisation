package com.github.xandergos.terraindiffusionmc.body.core;

/**
 * The felt temperature as one player's display shows it. It follows the true one with about half a minute's delay
 * ({@link FeltIndex#shown}), so that every turn into the wind or out of the sun does not make the number jump. The
 * delay is for changes, not for beginnings: where the player or the world has leapt (joining, a teleport, a new life,
 * another dimension, a night slept away or a clock set by command, the hour at which the simulated air takes the place
 * of the pattern it starts from), the true value is shown at once, and for a few seconds more, until the room, the wind
 * and the sun of the new place are known. Display only; the body works with the true one.
 */
public final class FeltShown {
    /** Seconds after a beginning in which the true value is shown as it is. */
    static final double BEGIN_S = 5;
    /** Blocks no body covers in one tick: further is a teleport, a pearl, a way home. */
    static final double LEAP = 10;
    /** Ticks of the day by which the clock may run ahead or behind between two updates (50 minutes of the day). */
    static final long CLOCK_LEAP = 1000;

    private double value = Double.NaN, open = BEGIN_S, x = Double.NaN, y, z;
    private long clock = Long.MIN_VALUE;
    private boolean leapt, simulated;

    /** The player's place, every tick. */
    public void at(double nx, double ny, double nz) {
        double dx = nx - x, dy = ny - y, dz = nz - z;
        if (dx * dx + dy * dy + dz * dz > LEAP * LEAP) leapt = true;   // (never at the first place: NaN)
        x = nx;
        y = ny;
        z = nz;
    }

    /** Whether the player has leapt since this was last asked; the display begins anew then. */
    public boolean leapt() {
        if (!leapt) return false;
        leapt = false;
        begin();
        return true;
    }

    /**
     * The world at an update: a clock that has leapt, or simulated air where there was none before, is a beginning.
     *
     * @param now   the overworld's clock (ticks of the day)
     * @param ticks ticks since the last update
     * @param air   whether the weather's simulation holds the air at the player's place
     */
    public void world(long now, long ticks, boolean air) {
        if (clock != Long.MIN_VALUE && clockLeapt(clock, now, ticks) || air && !simulated) begin();
        clock = now;
        simulated = air;
    }

    /** Whether a clock that stood at {@code then} has leapt when it stands at {@code now}, {@code ticks} ticks later. */
    public static boolean clockLeapt(long then, long now, long ticks) {
        return Math.abs(now - then - ticks) > CLOCK_LEAP;
    }

    /** The next values are shown at once. */
    public void begin() {
        open = BEGIN_S;
    }

    /** The value to show {@code dt} seconds after the last one, the true one being {@code felt} now. */
    public double next(double felt, double dt) {
        value = open > 0 ? felt : FeltIndex.shown(value, felt, dt);
        open -= dt;
        return value;
    }

    /** What is shown. */
    public double value() {
        return value;
    }
}
