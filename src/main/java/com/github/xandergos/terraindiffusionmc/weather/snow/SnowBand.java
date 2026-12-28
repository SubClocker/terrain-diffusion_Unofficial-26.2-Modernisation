package com.github.xandergos.terraindiffusionmc.weather.snow;

/**
 * The snow of one place at one height above the sea: six {@link Snow17} covers, for shaded, level and sunny ground in the
 * open and under trees, and the snow the tree crowns hold. All six get the same air and the same precipitation; they
 * differ in how fast they melt (sun, shelter) and in how much snow reaches the ground.
 *
 * <p>Melt factors are Anderson's for the kind of cover (Anderson 2002, Calibration of Conceptual Hydrologic Models for Use
 * in River Forecasting, table 7-1), set within their ranges against station snow depths. The sun's part of the melt goes
 * with the clear-sky radiation on a slope against that on the flat, as in distributed uses of the model (Shamir and
 * Georgakakos 2006). The crowns' snow follows Hedstrom and Pomeroy (1998) for what they catch and Roesch et al. (2001) for
 * what warmth and wind shake off.
 *
 * <p>Pure Java. One user at a time.
 */
public final class SnowBand {
    /** Kinds of ground: {@code exposure + 3 * cover}. */
    public static final int SHADE = 0, LEVEL = 1, SUNNY = 2, OPEN = 0, FOREST = 3, KINDS = 6;
    /** Steepness (degrees) of the shaded and the sunny ground, facing away from and towards the equator. */
    public static final double REF_SLOPE_DEG = 30;

    /** Greatest and least melt factor in the open and under trees (mm/degC/6 h). */
    static float mfmaxOpen = 1.4f, mfminOpen = 0.3f, mfmaxForest = 0.8f, mfminForest = 0.2f;
    /**
     * Snowfall that reaches the ground against the climate's: in the open more, for gauges (and the climate maps made from
     * them) miss snow in the wind; under trees less, for the crowns lose part of it to the air.
     */
    static float scfOpen = 1.1f, scfForest = 0.8f;
    static float nmf = 0.15f, tipm = 0.1f, plwhc = 0.05f, daygm = 0.3f, si = 250f, siForest = 150f;
    /** Mean wind function per m/s of wind at 10 m (mm/mb/6 h): 0.002 mm/mb per km of wind at 1 m (Anderson 1973). */
    static final float UADJ_PER_MS = 0.002f * 0.77f * 21.6f;
    /** Share of the open wind under trees. */
    static final float FOREST_WIND = 0.3f;
    /** Share of the melt factor that is the sun's and follows the slope's radiation. */
    static final float SUN_SHARE = 0.5f;
    /** Snow (mm) beyond which a pack is firn that flows away as ice: no cover holds more. */
    static final float WE_MAX = 2500f;
    /** Leaf area of evergreen crowns (m2/m2), for their snow capacity. */
    static final float CROWN_LAI = 4f;

    /** Height above the sea (m). */
    public final float altitude;
    final Snow17.State[] s = new Snow17.State[KINDS];
    /** Snow on the tree crowns (mm). */
    float crown;
    /** Snow that fell since the end of last summer (mm of water), whatever became of it; less than 0: not known. */
    float fallen;
    /** Rain and melt water that left the snow in the last step, per kind (mm/h). */
    final float[] melt = new float[KINDS];

    SnowBand(float altitude) {
        this.altitude = altitude;
        for (int k = 0; k < KINDS; k++) s[k] = new Snow17.State();
    }

    /** Whether any snow lies here. */
    boolean snowy() {
        for (Snow17.State st : s) if (st.we > 0f) return true;
        return crown > 0f;
    }

    /**
     * Parameters of the six kinds for steps of {@code hours}: at an effective latitude, a height (m) and a mean annual air
     * temperature there (degC), which says how warm the ground under the snow is (none of it melts over permafrost).
     */
    static Snow17.Params[] params(float latitude, float altitude, float mean, int hours) {
        Snow17.Params[] p = new Snow17.Params[KINDS];
        for (int k = 0; k < KINDS; k++) {
            boolean forest = k >= FOREST;
            Snow17.Params q = p[k] = new Snow17.Params();
            q.alat = latitude;
            q.scf = forest ? scfForest : scfOpen;
            q.mfmax = forest ? mfmaxForest : mfmaxOpen;
            q.mfmin = forest ? mfminForest : mfminOpen;
            q.nmf = nmf;
            q.tipm = tipm;
            q.plwhc = plwhc;
            q.daygm = daygm * Math.max(0f, Math.min(1f, (mean + 1f) / 6f));
            q.si = forest ? siForest : si;
            q.pxtemp = 1f;
            q.pa = Snow17.pressure(Math.max(0f, altitude));
            q.forStep(hours);
        }
        return p;
    }

    /**
     * One step.
     *
     * @param p     {@link #params} for the step's length
     * @param ta    air temperature at this height (degC)
     * @param pxi   precipitation of the step (mm)
     * @param idn   day number from 21 March of the place's own season ({@link Snow17#dayNumber})
     * @param sun   {@link #sunFactors}
     * @param wind  wind at 10 m in the open (m/s)
     * @param hours length of the step
     */
    void step(Snow17.Params[] p, float ta, float pxi, int idn, float[] sun, float wind, int hours) {
        float u = UADJ_PER_MS * wind * hours / 6f;
        for (int k = 0; k < KINDS; k++) {
            Snow17.State st = s[k];
            if (st.we == 0f && (pxi == 0f || ta > p[k].pxtemp)) {   // bare ground and no new snow: nothing to do
                st.tprev = ta;
                st.aesc = st.twe = 0f;
                melt[k] = pxi / hours;
                continue;
            }
            p[k].sUadj = k >= FOREST ? FOREST_WIND * u : u;
            Snow17.step(st, p[k], ta, pxi, idn, ta - st.tprev, sun[k % 3]);
            st.tprev = ta;
            if (st.we > WE_MAX) Snow17.adjust(st, p[k], WE_MAX);   // its density kept
            melt[k] = st.rm / hours;
        }
        float snow = ta <= p[0].pxtemp ? pxi : 0f;
        if (fallen >= 0f) fallen += snow;
        crown = crown(crown, ta, snow, FOREST_WIND * wind, hours);
    }

    /** Snow on evergreen crowns after a step with {@code snow} mm of snowfall at ta degC and {@code wind} m/s among them. */
    static float crown(float load, float ta, float snow, float wind, int hours) {
        if (snow > 0f) {
            double rho = 67.92 + 51.25 * Math.exp(Math.min(1.0, ta) / 2.59);
            double most = 5.9 * (0.27 + 46.0 / rho) * CROWN_LAI;
            if (most > load) load += (float) ((most - load) * (1.0 - Math.exp(-snow / most)));
        }
        if (load <= 0f) return 0f;
        double off = Math.max(0.0, ta + 3.0) / 1.87e5 + wind / 1.56e5;   // per second: warmth, wind
        load *= (float) Math.exp(-off * 3600.0 * hours);
        return load < 0.05f ? 0f : load;
    }

    /**
     * How much faster than level ground the shaded, level and sunny ground melts on a day of the place's own year:
     * {@code 1 + SUN_SHARE * (R - 1)}, R the day's clear-sky radiation on the slope against the flat, a quarter of it from
     * the whole sky.
     */
    static float[] sunFactors(double doy, double latitude) {
        double lat = Math.toRadians(Math.min(89, Math.max(0, latitude))), b = Math.toRadians(REF_SLOPE_DEG);
        double dec = Math.toRadians(23.44) * Math.sin(2 * Math.PI * (doy - 80) / 365.0);
        double flat = daily(lat, dec, lat, dec);
        float[] f = {1f, 1f, 1f};
        for (int e = 0; e <= 2; e += 2) {
            double r = flat < 0.02 ? 1.0 : daily(e == SUNNY ? lat - b : lat + b, dec, lat, dec) / flat;
            r = 0.25 + 0.75 * Math.max(0.0, Math.min(3.0, r));
            f[e] = (float) Math.max(0.35, Math.min(1.8, 1 + SUN_SHARE * (r - 1)));
        }
        return f;
    }

    /** Daily radiation on a slope facing the equator (or away): that of the flat at its equivalent latitude. */
    private static double daily(double lat, double dec, double siteLat, double siteDec) {
        double w = Math.min(hourAngle(lat, dec), hourAngle(siteLat, siteDec));
        return Math.max(0.0, Math.cos(lat) * Math.cos(dec) * Math.sin(w) + w * Math.sin(lat) * Math.sin(dec));
    }

    private static double hourAngle(double lat, double dec) {
        double c = -Math.tan(lat) * Math.tan(dec);
        return c <= -1 ? Math.PI : c >= 1 ? 0 : Math.acos(c);
    }
}
