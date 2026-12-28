package com.github.xandergos.terraindiffusionmc.hydro;

/**
 * What the air takes from a lake in a year: 1.25 times the potential evapotranspiration ({@link HydroNetwork#pet}), at a
 * temperature that falls less with height than the air's own.
 *
 * <p>Evaporation goes with the sunshine, which height does not take away, so at its own temperature a high lake would
 * lose far too little, and at that of the sea level too much. Four high lakes (Nam Co 0.64-0.85 m, Qinghai 0.77-0.92 m,
 * Paiku Co about 1 m, Titicaca about 1.7 m a year) ask for a temperature that falls by 3.1, 2.3, 2.7 and 0.7 K per km;
 * this takes their mean. A simplification: the lakes' losses are from the summaries of papers and from general knowledge,
 * none of them read; a balance of radiation with the thin air of the height would do without it.
 */
public final class LakeEvaporation {
    /**
     * How fast the game's temperature falls with height (its coarse channel: 6.1 K per km at the median, quartiles 4.8
     * and 6.8, on 1,074 cells of one endless world), and the one evaporation follows (K per m).
     */
    private static final double LAPSE = 0.0065, SEEN = 0.0022;

    private LakeEvaporation() {
    }

    /** Evaporation (mm/yr) of a lake at {@code height} m above the sea, where the air's yearly mean is {@code t} degC. */
    public static double at(double t, double height) {
        return at(t, height, LAPSE);
    }

    /** The same where the temperature given falls by {@code lapse} K per m of height. */
    public static double at(double t, double height, double lapse) {
        return fromSeaLevel(t + lapse * Math.max(0, height), height);
    }

    /** The same from the temperature at sea level. */
    public static double fromSeaLevel(double t, double height) {
        // (HydroNetwork.pet, written out: the map kept with a planet is known by the code that made it, and all of the rivers' code would be part of that)
        return 1.25 * Math.max(60, 350 + 45 * (t - SEEN * Math.max(0, height)));
    }
}
