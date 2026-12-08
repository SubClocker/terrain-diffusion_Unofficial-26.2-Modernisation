package com.github.xandergos.terraindiffusionmc.body.core;

/** A body's state: core temperature, wetness, and the skin of the last step (warm start). Pure Java. */
public final class BodyState {
    public static final double NORMAL = 37.0;
    /** The core is kept in this range (far beyond survival either way; #70 acts long before). */
    public static final double CORE_MIN = 14.0, CORE_MAX = 46.0;

    public double core = NORMAL;
    /** Wetness of skin and clothing 0..1. */
    public double wet;
    /** Mean skin temperature of the last step, degC. */
    public double skin = 33.7;

    public BodyState() {
    }

    public BodyState(double core, double wet) {
        this.core = core;
        this.wet = wet;
    }

    /** Thermal state bands, coldest first. */
    public enum Band {
        SEVERE_HYPO("severe hypothermia"), HYPO("hypothermia"), COOL("cool"), NORMAL("normal"), WARM("warm"),
        HEAT_STRESS("heat stress"), HEAT_STROKE("heat stroke");

        public final String label;

        Band(String label) {
            this.label = label;
        }
    }

    /** Upper bounds of the bands below HEAT_STROKE, degC (lower bound inclusive of the next). */
    private static final double[] EDGES = {32.0, 35.0, 36.5, 37.5, 38.5, 40.0};
    private static final double HYST = 0.1;

    /** The band of {@code core}, keeping {@code prev} within 0.1 K of its edges (null: none before). */
    public static Band band(double core, Band prev) {
        Band raw = rawBand(core);
        if (prev == null || raw == prev) return raw;
        int p = prev.ordinal();
        double lo = p == 0 ? Double.NEGATIVE_INFINITY : EDGES[p - 1];
        double hi = p >= EDGES.length ? Double.POSITIVE_INFINITY : EDGES[p];
        // the hot bands are "above": ≤ 37.5 is normal, so the edge belongs to the lower band
        if (core >= lo - HYST && core <= hi + HYST) return prev;
        return raw;
    }

    public static Band rawBand(double core) {
        if (core < 32.0) return Band.SEVERE_HYPO;
        if (core < 35.0) return Band.HYPO;
        if (core < 36.5) return Band.COOL;
        if (core <= 37.5) return Band.NORMAL;
        if (core <= 38.5) return Band.WARM;
        if (core <= 40.0) return Band.HEAT_STRESS;
        return Band.HEAT_STROKE;
    }
}
