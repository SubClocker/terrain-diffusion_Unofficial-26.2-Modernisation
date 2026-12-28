package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.Volcanism;

/**
 * The smooth maps of a {@link RockHistory} on 8 x 8 cells of {@value #CELL} m: heights of the surfaces the land was worn down to,
 * thickness of the stages on them. Between the corners of a cell they are spread in both directions. A corner's values follow
 * from its place alone, so it doesn't matter which block of cells it is read from.
 */
final class RockMaps {
    static final int CELL = 1024, N = 8, BLOCK = CELL * N;
    /** Per pile: height (m) of the surface below it, what that surface rises above or sinks below it, land height then, mud. */
    static final int BASE = 0, RELIEF = 1, GROUND = 2, MUD = 3, PILE = 4;
    static final int MOLTEN = PILE * RockCalendar.PILES, COOKED = MOLTEN + 1, BEND = MOLTEN + 2, HEIGHT = MOLTEN + 3, LAVA = MOLTEN + 4, ARC = MOLTEN + 5, SEA = MOLTEN + 6;
    /** Of the young volcanoes ({@link RockVolcano}): the surface their rock lies on, the height their flows are counted from (m), whether of an arc, whether pale. */
    static final int FOOT = MOLTEN + 7, FLOWS = MOLTEN + 8, ARCS = MOLTEN + 9, PALE = MOLTEN + 10, TOPS = MOLTEN + 11;

    final long bx, bz;
    /** Values of corner (i, k), one after the other; {@code width} of them. */
    final double[] at;
    final int width;
    /** The least height of the volcanoes' foot at its corners (m). */
    final double foot;

    RockMaps(RockHistory h, long bx, long bz) {
        this.bx = bx;
        this.bz = bz;
        width = TOPS + h.calendar.stages;
        at = new double[(N + 1) * (N + 1) * width];
        Volcanism.Field volcanoes = h.source.volcanoes();
        Volcanism.Sample s = new Volcanism.Sample();
        double low = Double.POSITIVE_INFINITY;
        for (int k = 0; k <= N; k++) {
            for (int i = 0; i <= N; i++) {
                double x = (bx * N + i) * (double) CELL, z = (bz * N + k) * (double) CELL;
                int o = (k * (N + 1) + i) * width;
                corner(h, x, z, o);
                low = Math.min(low, RockVolcano.corner(h, volcanoes, s, x, z, at[o + HEIGHT], at, o));
            }
        }
        foot = low;
    }

    /** How many metres of a pile are left below the mean height of the land, or, less than 0, how far it is worn away. */
    static double left(RockHistory h, int pile, double x, double z, double height, double pressed) {
        long s = h.seed + pile * 101;
        double p = h.period, up = Math.max(0, height - 250);
        double n = 0.8 * RockDice.noise(s ^ 0x61, x, z, 122_880, p) + 0.35 * RockDice.noise(s ^ 0x62, x, z, 30_720, p);
        // (fitted so that the shares of rock at the surface come out as on Earth's land)
        double left = pile == 2 ? 60 + 420 * n - 0.6 * up - 500 * pressed : pile == 1 ? 680 + 1000 * n - 0.75 * up : 400 + 1150 * n - 0.25 * up;
        RockSource f = h.source;
        double quiet = f.quiet(x, z), lava = f.lava(x, z), sea = f.sea(x, z);
        if (quiet > 0) left -= quiet * (pile == 2 ? 150 : pile == 1 ? 850 : 1500);
        // (young lava lies thick and hides what is below; it is what made the ground high, so its height has not worn it away)
        if (lava > 0 && pile == 2) left += lava * (900 + 0.45 * up);
        // on the sea floor there is only what has rained down since it was made
        if (sea > 0) left += sea * ((pile == 2 ? 30 + 3.5 * f.seaAge(x, z) : 0) - left);
        return left;
    }

    private void corner(RockHistory h, double x, double z, int o) {
        RockSource f = h.source;
        RockCalendar c = h.calendar;
        long s = h.seed;
        double p = h.period, height = f.height(x, z), pressed = f.pressed(x, z), once = f.pressedOnce(x, z);
        double left2 = left(h, 2, x, z, height, pressed), left1 = left(h, 1, x, z, height, pressed), left0 = left1 + left(h, 0, x, z, height, pressed);
        // Where every cover is worn off at the mean height of the land, a massif has come up: there the covers are gone from its peaks too.
        double worn = Math.max(0, -Math.max(left2, Math.max(left1, left0))), gone = 1200 * (1 - Math.exp(-worn / 60));
        double b2 = height - left2 + gone, b1 = height - left1 + gone, b0 = height - left0 + gone;
        double hills = RockDice.noise(s ^ 0x71, x, z, 7_680, p);
        for (int e = 0; e < RockCalendar.PILES; e++) {
            int q = o + e * PILE;
            at[q + BASE] = e == 0 ? b0 : e == 1 ? b1 : b2;
            at[q + RELIEF] = (e == 2 ? 45 : 70) * (e == 1 ? -hills : hills) + 25 * RockDice.noise(s ^ 0x72 + e, x, z, 3_072, p);
            // (a shelf with basins and rises; the shore wanders over it with the sea)
            at[q + GROUND] = -35 + 170 * RockDice.noise(s ^ 0x73 + e, x, z, 245_760, p) + 60 * RockDice.noise(s ^ 0x76 + e, x, z, 40_960, p);
            at[q + MUD] = 0.5 + 0.55 * RockDice.noise(s ^ 0x79 + e, x, z, 184_320, p) + 0.2 * RockDice.noise(s ^ 0x7C + e, x, z, 20_480, p);
        }
        at[o + MOLTEN] = f.molten(x, z);
        at[o + COOKED] = once * 1.15 + 0.35 * pressed + 0.12 * RockDice.noise(s ^ 0x81, x, z, 30_720, p);
        at[o + BEND] = 9_000 * RockDice.noise(s ^ 0x82, x, z, 61_440, p) + 500 * RockDice.noise(s ^ 0x83, x, z, 7_680, p);
        at[o + HEIGHT] = height;
        at[o + LAVA] = f.lava(x, z);
        at[o + ARC] = f.arc(x, z);
        at[o + SEA] = f.sea(x, z);
        // the room of a pile: up to the surface above it and what was worn off there
        fill(c, 0, o, Math.max(80, b1 - b0 + 900 + 900 * once));
        fill(c, 1, o, Math.max(80, b2 - b1 + 800 + 1300 * pressed));
        fill(c, 2, o, Math.max(80, left2 + 450));
    }

    private void fill(RockCalendar c, int pile, int o, double room) {
        double sum = 0, ground = at[o + pile * PILE + GROUND];
        for (int q = c.first[pile]; q < c.first[pile + 1]; q++) at[o + TOPS + q] = sum += c.thick(q, ground);
        for (int q = c.first[pile]; q < c.first[pile + 1]; q++) at[o + TOPS + q] *= room / sum;
    }
}
