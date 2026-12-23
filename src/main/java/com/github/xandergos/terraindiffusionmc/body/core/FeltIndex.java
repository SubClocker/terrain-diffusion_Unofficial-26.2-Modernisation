package com.github.xandergos.terraindiffusionmc.body.core;

/**
 * "Feels like": a display index from published formulas on the body's inputs. The operative temperature (air and
 * mean radiant: sun, shade, night sky, fires) goes through the Environment Canada / NWS 2001 wind chill below 10 degC
 * and the Steadman / BoM apparent temperature above 20 degC, blended between; then a wet-skin chill and immersion.
 * The core temperature never comes from here. Pure Java.
 */
public final class FeltIndex {
    private FeltIndex() {
    }

    /** EC/NWS 2001 wind chill (JAG/TI) of {@code t} degC in a 10 m wind of {@code vKmh} km/h. */
    public static double windChill(double t, double vKmh) {
        if (vKmh < 4.8) return t;
        double p = Math.pow(vKmh, 0.16);
        return 13.12 + 0.6215 * t - 11.37 * p + 0.3965 * t * p;
    }

    /** Steadman 1994 / BoM apparent temperature (shade) of {@code t} degC, RH {@code rh}, 10 m wind {@code ws} m/s. */
    public static double apparent(double t, double rh, double ws) {
        double eHpa = rh * Psychro.es(t) * 10;
        return t + 0.33 * eHpa - 0.70 * ws - 4.0;
    }

    /** NWS heat index (Rothfusz), for comparison only. */
    public static double heatIndexNws(double tc, double rh) {
        double t = tc * 9 / 5 + 32, r = rh * 100;
        double hi = 0.5 * (t + 61 + (t - 68) * 1.2 + r * 0.094);
        if ((hi + t) / 2 >= 80) {
            hi = -42.379 + 2.04901523 * t + 10.14333127 * r - .22475541 * t * r - .00683783 * t * t - .05481717 * r * r
                    + .00122874 * t * t * r + .00085282 * t * r * r - .00000199 * t * t * r * r;
        }
        return (hi - 32) * 5 / 9;
    }

    /** What water of {@code tw} degC feels like in air terms (water draws heat ~1.7 times faster than still air). */
    public static double water(double tw) {
        return tw < 36 ? 36 - 1.7 * (36 - tw) : tw;
    }

    /** Upper end of the 10 m wind range the Steadman / BoM fit was made over, m/s. */
    static final double WARM_WIND_CAP = 15.0;

    /**
     * Felt temperature at the body, degC.
     *
     * @param in  the body's inputs (air, radiant, wind at the body, humidity, immersion)
     * @param wet wetness 0..1
     */
    public static double felt(BodyInputs in, double wet) {
        double v = Math.max(0.1, in.v);
        double hc = BodyPhysics.hcAir(v);
        double to = (hc * in.ta + BodyPhysics.HR * in.tmrt) / (hc + BodyPhysics.HR);
        double v10Kmh = 1.5 * v * 3.6;
        double tcap = Math.min(to, 10);
        double cold = windChill(tcap, v10Kmh) + (to - tcap);
        double eHpa = in.pa() * 10;
        // The apparent-temperature fit is only valid up to ~15 m/s of 10 m wind; past that the linear wind term
        // extrapolates to absurd chills (a 22 degC gale reading near freezing), so the wind it sees is capped.
        double ws10 = Math.min(1.5 * v, WARM_WIND_CAP);
        double warm = to + 0.33 * eHpa - 0.70 * ws10 - 4.0;
        double dry;
        if (to <= 10) dry = cold;
        else if (to >= 20) dry = warm;
        else {
            double a = (to - 10) / 10;
            dry = cold + (warm - cold) * a;
        }
        double gap = Math.max(0, (Psychro.es(33) * 10 - eHpa));
        double wetTerm = -BodyPhysics.clamp01(wet) * Math.min(10, 0.35 * gap * (1 + 0.1 * v)) / (1 + Math.max(0, in.clo));
        double air = dry + wetTerm;
        double f = BodyPhysics.clamp01(in.fImm);
        return air + (water(in.tw) - air) * f;
    }

    /**
     * The mean strength of the wind on a moving body, m/s: the mean of |wind + gusts - own movement|. Somebody who goes
     * with the wind at the wind's own speed still feels the gusts and lulls around it; standing in the wind or going
     * against it, the gusts even out. The spread of the gusts is {@code spread} along the wind, 0.8 of it across and
     * 0.5 of it up and down (general knowledge about the air near the ground, no source was opened for the two shares).
     * This short form stays within 4 % of the mean counted over that spread.
     *
     * @param still  wind less own movement, without gusts, m/s
     * @param spread spread of the gusts along the wind, m/s (the place's gustiness times the wind at the body)
     */
    public static double meanWind(double still, double spread) {
        return Math.sqrt(still * still + 1.5 * spread * spread);
    }

    /** Seconds after which the shown felt temperature has made most (63 %) of the way to a new value. */
    static final double SHOWN_LAG_S = 30;

    /**
     * The felt temperature to show, degC: it follows the true one with about half a minute's delay, so that every turn
     * into the wind or out of the sun does not make the number jump. Display only; the body works with the true one.
     *
     * @param shown what was shown before, NaN: nothing yet (the true value is shown at once)
     * @param felt  the true felt temperature now
     * @param dt    seconds since the last value
     */
    public static double shown(double shown, double felt, double dt) {
        return Double.isNaN(shown) ? felt : shown + (felt - shown) * (1 - Math.exp(-dt / SHOWN_LAG_S));
    }

    /** The operative temperature at the body (air and radiant by the convective and radiative coefficients). */
    public static double operative(BodyInputs in) {
        double hc = BodyPhysics.hcAir(Math.max(0.1, in.v));
        return (hc * in.ta + BodyPhysics.HR * in.tmrt) / (hc + BodyPhysics.HR);
    }
}
