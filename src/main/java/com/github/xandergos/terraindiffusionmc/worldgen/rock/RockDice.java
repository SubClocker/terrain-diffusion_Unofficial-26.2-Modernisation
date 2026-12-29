package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/** Chance for the {@link RockHistory}: numbers drawn from (seed, cell), and smooth noise, in doubles throughout. */
final class RockDice {
    private long state;

    RockDice(long state) {
        this.state = state;
    }

    /** The dice of a cell of a lattice. */
    static RockDice of(long seed, long what, long cx, long cz) {
        return new RockDice(mix(mix(mix(seed ^ what * 0x9E3779B97F4A7C15L) + cx) + cz * 0xD1B54A32D192ED03L));
    }

    static long mix(long h) {
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return h ^ h >>> 31;
    }

    static double unit(long hash) {
        return (hash >>> 11) * 0x1.0p-53;
    }

    /** 0 .. 1. */
    double next() {
        state += 0x9E3779B97F4A7C15L;
        return unit(mix(state));
    }

    double between(double a, double b) {
        return a + (b - a) * next();
    }

    long bits() {
        state += 0x9E3779B97F4A7C15L;
        return mix(state);
    }

    /** Bell curve, mean 0, spread 1. */
    double bell() {
        return Math.sqrt(-2 * Math.log(1 - next())) * Math.cos(2 * Math.PI * next());
    }

    /** Smooth wave of period 1 between -1 and 1, 0 and rising at 0; two parabolas, slope at most 8. */
    static double wave(double t) {
        t -= Math.floor(t);
        return t < 0.5 ? 16 * t * (0.5 - t) : -16 * (t - 0.5) * (1 - t);
    }

    static double waveSlope(double t) {
        t -= Math.floor(t);
        return t < 0.5 ? 8 - 32 * t : 32 * t - 24;
    }

    /**
     * Noise of about -1 .. 1 with hills {@code size} metres apart. {@code period} (m) is the way after which the world comes
     * round again to the east, 0 if it does not; {@code size} has to go into it.
     */
    static double noise(long seed, double x, double z, double size, double period) {
        double fx = x / size, fz = z / size;
        long ix = (long) Math.floor(fx), iz = (long) Math.floor(fz);
        fx -= ix;
        fz -= iz;
        long n = period > 0 ? Math.round(period / size) : 0;
        long a = n > 0 ? Math.floorMod(ix, n) : ix, b = n > 0 ? Math.floorMod(ix + 1, n) : ix + 1;
        double u = fx * fx * fx * (fx * (fx * 6 - 15) + 10), v = fz * fz * fz * (fz * (fz * 6 - 15) + 10);
        double n00 = slope(seed, a, iz, fx, fz), n10 = slope(seed, b, iz, fx - 1, fz), n01 = slope(seed, a, iz + 1, fx, fz - 1),
                n11 = slope(seed, b, iz + 1, fx - 1, fz - 1);
        double p = n00 + u * (n10 - n00), q = n01 + u * (n11 - n01);
        return 1.5 * (p + v * (q - p));
    }

    private static double slope(long seed, long ix, long iz, double fx, double fz) {
        long h = mix(mix(seed + ix) + iz * 0xD1B54A32D192ED03L);
        // (a gradient of length 1 on average, any direction)
        double gx = (h & 0xFFFFF) * 0x1.0p-19 - 1, gz = (h >>> 20 & 0xFFFFF) * 0x1.0p-19 - 1;
        return 1.3 * (gx * fx + gz * fz);
    }
}
