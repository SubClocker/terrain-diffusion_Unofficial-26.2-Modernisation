package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * The sea's surface through the year: how warm the water is, how much of it lies under ice and how cold that ice is.
 * One place for everybody who asks (the weather, the planet's circulation, the biomes that freeze over, freezing water),
 * so that a mild shore never lies on a frozen sea. All of it follows from the climate of the air over the sea, which on
 * planets already holds the warm and cold streams ({@code SeaStreams}).
 * <p>
 * The numbers are fitted to ERA5 1990-2019. With the air's own half-range the ice of both hemispheres has the right size
 * at its largest (within 2 million km2 of 14 and 16) and at its smallest (within 2.5 of 4.5 and 2.4).
 */
public final class SeaSurface {
    /** Sea water freezes at this temperature (degC). */
    public static final float FREEZES = -1.8f;
    /** The water's half-range as a share of that of the air over it. */
    private static final float WATER_SWING = 0.85f;
    /** Day of the year of the coldest water: 3 March (warmest early September), some 40 days after the land. */
    private static final float COLDEST_DOY = 62f;
    /** How cold it has to be for ice ({@link #cold}, degC below zero): the first floes, a closed cover. */
    private static final float ICE_FROM = 1.0f, ICE_FULL = 6.2f;
    /** A sea counts as frozen from this share of ice on (as on ice charts). */
    public static final float ICE_EDGE = 0.15f;

    private SeaSurface() {
    }

    /** The half-range (K) of the air over a sea where the climate knows it (planets), NaN elsewhere: see {@link #swing}. */
    public static float airSwing(float ownHalfRange) {
        return WorldPlanet.active() ? ownHalfRange : Float.NaN;
    }

    /**
     * Half-range (K) of the water's daily mean over the year. In endless worlds the climate's seasonality is that of a
     * land and means nothing over the sea; there it comes from the sea's warmth alone: 0.7 K in the tropics, about 4 K at
     * 18 degC, at most 5.5 K.
     *
     * @param t   the air's yearly mean over the sea (degC), NaN: 15
     * @param air the air's half-range over the year (K), NaN where unknown
     */
    static float swing(float t, float air) {
        if (!Float.isNaN(air)) return WATER_SWING * air;
        return Math.max(0.7f, Math.min(5.5f, 0.45f * (27f - (Float.isNaN(t) ? 15f : t))));
    }

    private static float season(double doy) {
        return (float) Season.annualShape(doy, COLDEST_DOY);
    }

    /** Temperature (degC) of open water on a day of the year (NaN: the year's mean). */
    public static float water(double doy, float t, float air) {
        return Math.max(FREEZES, calm(doy, t, air));
    }

    /** What the water would have if it could not freeze. */
    private static float calm(double doy, float t, float air) {
        return Double.isNaN(doy) ? t : t + swing(t, air) * Seasons.scale() * season(doy);
    }

    /**
     * How cold a sea is as its ice sees it (degC): the yearly mean and half of the winter's departure from it (the water
     * gives its warmth off slowly), 0.7 of the summer's.
     */
    private static float cold(double doy, float t, float air) {
        if (Double.isNaN(air)) return calm(doy, t, air);
        float s = Double.isNaN(doy) ? 0f : season(doy);
        return t + air * Seasons.scale() * s * (s < 0 ? 0.5f : 0.7f);
    }

    /** Share (0..1) of the sea under ice on a day of the year. */
    public static float ice(double doy, float t, float air) {
        float full = Float.isNaN(air) ? 5f : ICE_FULL;
        float x = Math.max(0f, Math.min(1f, (-cold(doy, t, air) - ICE_FROM) / (full - ICE_FROM)));
        return x * x * (3f - 2f * x);
    }

    /**
     * Temperature (degC) of the surface the air feels: open water, and ice, whose top follows the air.
     *
     * @param doy day of the year of the place's own hemisphere (0 = 1 Jan in the north), NaN: no seasons
     */
    public static float surface(double doy, float t, float air) {
        float ice = ice(doy, t, air), water = water(doy, t, air);
        if (ice <= 0f) return water;
        float top = Float.isNaN(air) ? calm(doy, t, air) : t + Seasons.tempOffset(doy, air);
        return (1f - ice) * water + ice * Math.min(water, top);
    }

    /**
     * Whether a sea freezes over in winter ({@link #ICE_EDGE} of it on its coldest day): on planets where the mean of the
     * yearly mean and the coldest month of the air over it is below -2.25 degC. Against the winter ice of ERA5: 35.7
     * million km2 for 36.5, 93 % of the two together in common. A sea with cold winters freezes at a higher yearly mean,
     * as the Sea of Okhotsk and the Gulf of Bothnia do. In endless worlds the yearly mean decides: below -1 degC (89 %
     * in common).
     */
    public static boolean freezesOver(float t, float coldestMonth) {
        return WorldPlanet.active() ? 0.5f * (t + coldestMonth) < -2.25f : t < -1f;
    }
}
