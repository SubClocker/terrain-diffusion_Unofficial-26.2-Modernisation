/*
 * SNOW-17, the snow accumulation and ablation model of the US National Weather Service, translated to Java from the
 * Fortran of NOAA-OWP/snow17 (https://github.com/NOAA-OWP/snow17), files PACK19.f, MELT19.f, AESC19.f, ROUT19.f,
 * ZERO19.f, ADJC19.f, SNDEPTH.f, SNOWPACK.f, SNEW.f, SNOWT.f and the set-up lines of EXSNOW19.f.
 * Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0). Written by Eric Anderson
 * (NWS Hydrologic Research Laboratory, 1980), with the snow depth by Victor Koren (1995, 2000) and the wrapper by
 * Qingyun Duan (1995, 2001) and Andy Wood (2016).
 * Changes from the Fortran: the common blocks are fields of State and Params; the observation updates (UPDT19, AECO19),
 * the user-given melt factor curve (LMFV), the rain-snow elevation curve (LAEC) and the forecast factors, all switched
 * off by EXSNOW19, are left out; one precipitation interval per step (NDT = 1), as EXSNOW19 calls it; ADJC19 sums the
 * lagged water it means to sum (the Fortran's edited loop adds the element after the last).
 * References:
 *   Anderson, E.A. (1973), National Weather Service River Forecast System: Snow Accumulation and Ablation Model,
 *     NOAA Technical Memorandum NWS HYDRO-17.
 *   Anderson, E.A. (1976), A point energy and mass balance model of a snow cover, NOAA Technical Report NWS 19.
 *   Anderson, E.A. (2006), Snow Accumulation and Ablation Model - SNOW-17, NWSRFS User's Manual II.2-SNOW-17.
 */
package com.github.xandergos.terraindiffusionmc.weather.snow;

import java.util.Arrays;

/**
 * SNOW-17 (Anderson 1973, 2006): one snow cover stepped with air temperature and precipitation alone. Its state is the
 * ice of the pack, the heat it lacks to melt, the water it holds and passes on, how much ground it covers (an areal
 * depletion curve) and its depth. Arithmetic in single precision and in the Fortran's order, so results agree with it to
 * rounding. Pure Java, no shared state: safe from any thread as long as each {@link State} has one user at a time.
 */
public final class Snow17 {
    private Snow17() {}

    /** Model parameters, melt factors and rates per 6 hours as in the Fortran's parameter files; {@link #forStep} scales them. */
    public static final class Params {
        /** Latitude (degrees): from 54 on the melt factor follows the Alaskan curve. */
        public float alat = 45f;
        /** Snow correction factor (gauge undercatch against losses). */
        public float scf = 1f;
        /** Greatest and least non-rain melt factor (mm/degC/6 h; 21 June and 21 December). */
        public float mfmax = 1.05f, mfmin = 0.6f;
        /** Mean wind function during rain on snow (mm/mb/6 h). */
        public float uadj = 0.04f;
        /** Areal water equivalent above which the ground is always wholly covered (mm). */
        public float si = 500f;
        /** Greatest negative melt factor (mm/degC/6 h) and weight of the antecedent temperature index (per 6 h). */
        public float nmf = 0.15f, tipm = 0.1f;
        /** Base temperature of the non-rain melt (degC), and the temperature that divides rain from snow (degC). */
        public float mbase = 0f, pxtemp = 1f;
        /** Liquid water the pack holds (share of its ice), and melt at the ground (mm/day). */
        public float plwhc = 0.04f, daygm = 0.3f;
        /** Areal depletion curve: cover at 0, 0.1, ..., 1 of the index water equivalent. */
        public float[] adc = {0.05f, 0.09f, 0.16f, 0.31f, 0.54f, 0.74f, 0.84f, 0.89f, 0.93f, 0.97f, 1f};
        /** Surface pressure (mb), {@link #pressure}. */
        public float pa = 1013f;

        // scaled to the step (EXSNOW19)
        int idt, nexlag;
        float sMfmax, sMfmin, sNmf, sUadj, sTipm, pgm;

        /** Scales the parameters to a step of {@code idt} hours. */
        public Params forStep(int idt) {
            this.idt = idt;
            nexlag = 5 / idt + 2;
            sMfmax = (mfmax * idt) / 6.0f;
            sMfmin = (mfmin * idt) / 6.0f;
            sNmf = (nmf * idt) / 6.0f;
            sUadj = (uadj * idt) / 6.0f;
            pgm = (daygm * idt) / 24.0f;
            sTipm = 1.0f - pow(1.0f - tipm, idt / 6.0f);
            return this;
        }
    }

    /** Carryover of one snow cover (the Fortran's CS array). */
    public static final class State {
        /** Ice (mm), heat deficit (mm of refreezing water), liquid water held (mm), antecedent temperature index (degC). */
        public float we, neghs, liqw, tindex;
        /** Greatest water equivalent since accumulation began (mm); the depletion curve's new-snow line. */
        public float accmax, sb, sbaesc, sbws;
        /** Water in transit (mm) and the adjusted depletion index (mm). */
        public float storge, aeadj;
        /** Water in the lag queue (mm). */
        public final float[] exlag = new float[7];
        /** Snow depth (cm) and mean snow temperature (degC). */
        public float sndpt, sntmp;
        /** Air temperature of the step before (degC). */
        public float tprev;

        // results of the last step
        /** Areal cover (0..1), total water equivalent (mm), snowfall (mm) and outflow of rain and melt (mm) of the step. */
        public float aesc, twe, sfall, rm;
        /** The part of {@link #rm} that left the snow cover (mm; the rest is rain on bare ground). */
        public float packro;

        /** Copies the carryover and results. */
        public void set(State s) {
            we = s.we;
            neghs = s.neghs;
            liqw = s.liqw;
            tindex = s.tindex;
            accmax = s.accmax;
            sb = s.sb;
            sbaesc = s.sbaesc;
            sbws = s.sbws;
            storge = s.storge;
            aeadj = s.aeadj;
            System.arraycopy(s.exlag, 0, exlag, 0, 7);
            sndpt = s.sndpt;
            sntmp = s.sntmp;
            tprev = s.tprev;
            aesc = s.aesc;
            twe = s.twe;
            sfall = s.sfall;
            rm = s.rm;
            packro = s.packro;
        }

        /** ZERO19: no snow. */
        public void zero() {
            we = neghs = liqw = tindex = accmax = sb = sbaesc = sbws = storge = aeadj = sndpt = sntmp = 0f;
            Arrays.fill(exlag, 0f);
        }

        /** Snow density (g/cm3), 0.1 without snow. */
        public float density() {
            return sndpt > 0f ? 0.1f * we / sndpt : 0.1f;
        }
    }

    private static float exp(float x) {
        return (float) Math.exp(x);
    }

    private static float pow(float a, float b) {
        return (float) Math.pow(a, b);
    }

    /** Surface pressure (mb) at an elevation (m), Anderson (2006). */
    public static float pressure(float elevation) {
        float e = elevation / 100.0f;
        return 33.86f * (29.9f - (0.335f * e) + (0.00022f * pow(e, 2.4f)));
    }

    /** Day number from 21 March (IDN) of a day of the year (0 = 1 January) in a year of 365 days. */
    public static int dayNumber(double doy) {
        int kda = (int) Math.floor(doy) + 1;
        return kda >= 80 ? kda - 80 : 365 - (80 - kda);
    }

    /** Snowfall below this (mm/h) does not leave the depletion curve (EXSNOW19's HSNOF, set but unused there: SNOF = 0). */
    private static final float SNOF = 0f;
    /** Snowfall (mm/h) that resets the temperature index, rain (mm/h) that uses the rain-on-snow equation. */
    private static final float SNEW_MMH = 1.5f, RMIN = 0.25f;
    /** Stefan/Boltzmann constant, mm/(((degK/100)^4) h). */
    private static final float SBC = .0612f;

    /**
     * PACK19: one step of {@code p.idt} hours.
     *
     * @param ta  air temperature (degC)
     * @param pxi precipitation of the step (mm)
     * @param idn day number from 21 March ({@link #dayNumber})
     */
    public static void step(State s, Params p, float ta, float pxi, int idn) {
        step(s, p, ta, pxi, idn, ta - s.tprev, 1f);
        s.tprev = ta;
    }

    /**
     * As {@link #step(State, Params, float, float, int)} with the change of the air temperature given, and a factor on the
     * non-rain melt (the Fortran's MFC, 1 in EXSNOW19).
     */
    public static void step(State s, Params p, float ta, float pxi, int idn, float dta, float mfc) {
        final int idt = p.idt, nexlag = p.nexlag;
        float ds = s.sndpt <= 0.0f ? 0.1f : 0.1f * s.we / s.sndpt;
        final float fitpx = idt, gm = p.pgm;
        final float sfnew = SNEW_MMH * fitpx, rfmin = RMIN * fitpx, sbci = SBC * fitpx;
        float sxfall = 0f, sxmelt = 0f, sxgslos = 0f, sxrfrz = 0f;
        float aesc, robg, packro, gmro = 0f, melt = 0f, rain = 0f;

        s.sfall = 0f;
        body:
        {
            gone:
            {
                bare:
                {
                    if (pxi == 0.0f && s.we == 0.0f) break bare;
                    float sfall = 0f, cnhspx = 0f, rainm = 0f;
                    if (pxi != 0.0f) {
                        // form of precipitation, by temperature
                        float fracs = ta > p.pxtemp ? 0f : 1f, fracr = 1f - fracs;
                        if (fracs != 0f) {
                            float ts = ta;
                            if (ts > 0f) ts = 0f;
                            sfall = pxi * fracs * p.scf;
                            if (s.we + s.liqw < s.sbws) {
                                if (sfall >= SNOF) s.sbws = s.we + s.liqw + 0.75f * sfall;
                            } else {
                                s.sbws = s.sbws + 0.75f * sfall;
                                if (sfall >= SNOF && s.sb > s.we + s.liqw) s.sb = s.we + s.liqw;
                            }
                            s.we = s.we + sfall;
                            // three times the depletion's start: a new accumulation period
                            if (s.we + s.liqw >= 3.0f * s.sb) {
                                s.accmax = s.we + s.liqw;
                                s.aeadj = 0f;
                            }
                            cnhspx = -ts * sfall / 160.0f;
                            if (sfall > sfnew) s.tindex = ts;
                        }
                        // rain and the melt it brings
                        rain = pxi * fracr;
                        if (s.we == 0.0f) break bare;
                        float tr = ta;
                        if (tr < 0f) tr = 0f;
                        rainm = 0.0125f * rain * tr;
                    }
                    // melt at the ground
                    if (!(s.we > gm)) {
                        gmro = s.we + s.liqw;
                        melt = 0f;
                        robg = rain;
                        rain = 0f;
                        break gone;
                    }
                    float gmwlos = (gm / s.we) * s.liqw, gmslos = gm;

                    // surface energy exchange under full cover without rain (MELT19)
                    float diff = p.sMfmax - p.sMfmin, dayn = idn, mf;
                    if (p.alat < 54.0f) {
                        mf = ((float) Math.sin(dayn * 2.0f * 3.1416f / 366.0f) * diff * 0.5f) + (p.sMfmax + p.sMfmin) * 0.5f;
                    } else {
                        float x;
                        if (idn >= 275) x = (dayn - 275.0f) / (458.0f - 275.0f);
                        else if (idn >= 92) x = (275.0f - dayn) / (275.0f - 92.0f);
                        else x = (91.0f + dayn) / 183.0f;
                        float xx = ((float) Math.sin(dayn * 2.0f * 3.1416f / 366.0f) * 0.5f) + 0.5f;
                        float adjmf = x <= 0.48f ? 0f : x >= 0.70f ? 1f : (x - 0.48f) / (0.70f - 0.48f);
                        mf = (xx * adjmf) * diff + p.sMfmin;
                    }
                    float ratio = mf / p.sMfmax;
                    float tmx = ta - p.mbase;
                    if (tmx < 0f) tmx = 0f;
                    float tsur = ta;
                    if (tsur > 0f) tsur = 0f;
                    float tnmx = s.tindex - tsur;
                    float nmrate = ratio * p.sNmf;
                    float cnhs = nmrate * tnmx;
                    s.tindex = s.tindex + p.sTipm * (ta - s.tindex);
                    if (s.tindex > 0f) s.tindex = 0f;
                    float pmelt = tmx <= 0f ? 0f : mf * tmx;

                    if (!(rain > rfmin)) {
                        melt = pmelt;
                        melt = melt * mfc;
                        melt = melt + rainm;
                    } else {
                        // rain on snow: long-wave, latent and sensible heat at 90 % relative humidity
                        float ea = 2.7489E8f * exp(-4278.63f / (ta + 242.792f));
                        ea = 0.90f * ea;
                        float tak = (ta + 273f) * 0.01f;
                        float tak4 = tak * tak * tak * tak;
                        float qn = sbci * (tak4 - 55.55f);
                        float qe = 8.5f * (ea - 6.11f) * p.sUadj;
                        float qh = 7.5f * 0.000646f * p.pa * p.sUadj * ta;
                        melt = qn + qe + qh + rainm;
                        if (melt < 0f) melt = 0f;
                    }

                    aesc = aesc19(s, p);
                    if (aesc != 1.0f) {
                        melt = melt * aesc;
                        cnhs = cnhs * aesc;
                        gmwlos = gmwlos * aesc;
                        gmslos = gmslos * aesc;
                        robg = (1.0f - aesc) * rain;
                        rain = rain - robg;
                    } else {
                        robg = 0f;
                    }
                    if (cnhs + s.neghs < 0f) cnhs = -1.0f * s.neghs;
                    sxfall = sxfall + sfall;
                    s.sfall = sfall;
                    sxmelt = sxmelt + melt;
                    sxgslos = sxgslos + gmslos;

                    s.we = s.we - gmslos;
                    s.liqw = s.liqw - gmwlos;
                    gmro = gmslos + gmwlos;
                    if (melt > 0f) {
                        if (!(melt < s.we)) {
                            melt = s.we + s.liqw;
                            break gone;
                        }
                        s.we = s.we - melt;
                    }

                    // heat and water balance of the snow cover
                    float water = melt + rain, heat = cnhs + cnhspx, liqwmx = p.plwhc * s.we, excess;
                    s.neghs = s.neghs + heat;
                    if (s.neghs < 0f) s.neghs = 0f;
                    if (s.neghs > 0.33f * s.we) s.neghs = 0.33f * s.we;
                    if (!(water + s.liqw < liqwmx + s.neghs + p.plwhc * s.neghs)) {
                        excess = water + s.liqw - liqwmx - s.neghs - p.plwhc * s.neghs;
                        s.liqw = liqwmx + p.plwhc * s.neghs;
                        s.we = s.we + s.neghs;
                        s.neghs = 0f;
                    } else if (!(water < s.neghs)) {
                        s.liqw = s.liqw + water - s.neghs;
                        s.we = s.we + s.neghs;
                        sxrfrz = sxrfrz + s.neghs;
                        s.neghs = 0f;
                        excess = 0f;
                    } else {
                        s.we = s.we + water;
                        s.neghs = s.neghs - water;
                        excess = 0f;
                        sxrfrz = sxrfrz + water;
                    }
                    if (s.neghs == 0f) s.tindex = 0f;
                    packro = rout19(s, idt, excess, aesc, nexlag);
                    packro = packro + gmro;
                    break body;
                }
                // no snow cover and no new snowfall
                robg = pxi;
                packro = 0f;
                aesc = 0f;
                break body;
            }
            // the snow is gone
            float tex = 0f;
            for (int n = 0; n < nexlag; n++) tex = tex + s.exlag[n];
            packro = gmro + melt + tex + s.storge + rain;
            s.zero();
            aesc = 0f;
        }

        s.rm = packro + robg;
        s.packro = packro;
        float tex = 0f;
        for (int n = 0; n < nexlag; n++) tex = tex + s.exlag[n];
        if (s.we > 0f) {
            float sliq = s.liqw + tex + s.storge;
            sxfall = sxfall - sxmelt;
            if (sxfall < 0f) sxfall = 0f;
            sndepth(s, sliq, sxfall, sxgslos, sxrfrz, ta, dta, idt, ds);
        } else {
            s.sndpt = 0f;
            s.sntmp = 0f;
        }
        s.twe = s.we + s.liqw + tex + s.storge;
        if (s.twe != 0f) aesc = aesc19(s, p);
        s.aesc = aesc;
    }

    /** AESC19: the areal extent of the snow cover from the areal depletion curve. */
    private static float aesc19(State s, Params p) {
        float twe = s.we + s.liqw, aesc;
        if (twe > s.accmax) s.accmax = twe;
        if (twe >= s.aeadj) s.aeadj = 0f;
        float ai = s.accmax;
        if (s.accmax > p.si) ai = p.si;
        if (s.aeadj > 0f) ai = s.aeadj;
        if (twe >= ai) {
            s.sb = twe;
            s.sbws = twe;
            aesc = 1f;
        } else if (twe <= s.sb) {
            float r = (twe / ai) * 10.0f + 1.0f;
            int n = (int) r;
            r = r - n;
            aesc = p.adc[n - 1] + (p.adc[n] - p.adc[n - 1]) * r;
            if (aesc > 1f) aesc = 1f;
            s.sb = twe + SNOF;
            s.sbws = twe;
            s.sbaesc = aesc;
        } else if (twe >= s.sbws) {
            aesc = 1f;
        } else {
            aesc = s.sbaesc + ((1.0f - s.sbaesc) * ((twe - s.sb) / (s.sbws - s.sb)));
        }
        if (aesc < 0.05f) aesc = 0.05f;
        if (aesc > 1f) aesc = 1f;
        return aesc;
    }

    /** ROUT19: lags and attenuates excess water on its way through the snow; the pack's outflow (mm). */
    private static float rout19(State s, int it, float excess, float aesc, int nexlag) {
        final float[] exlag = s.exlag;
        float fit = it, packro = 0f, cl = 0.03f * fit / 6.0f;
        if (excess != 0f) {
            if (excess < 0.1f || s.we < 1.0f) {
                exlag[0] = exlag[0] + excess;
            } else {
                int n = (int) (pow(excess * 4.0f, 0.3f) + 0.5f);
                if (n == 0) n = 1;
                float fn = n;
                for (int i = 1; i <= n; i++) {
                    float fi = i;
                    float term = cl * s.we * fn / (excess * (fi - 0.5f));
                    if (term > 150.0f) term = 150.0f;
                    float flag = 5.33f * (1.0f - exp(-term));
                    int l2 = (int) ((flag + fit) / fit + 1.0f), l1 = l2 - 1;
                    float endl1 = l1 * it;
                    float por2 = (flag + fit - endl1) / fit, por1 = 1.0f - por2;
                    exlag[l2 - 1] = exlag[l2 - 1] + por2 * excess / fn;
                    exlag[l1 - 1] = exlag[l1 - 1] + por1 * excess / fn;
                }
            }
        }
        if (s.storge + exlag[0] != 0f) {
            if (!(s.storge + exlag[0] >= 0.1f)) {
                packro = s.storge + exlag[0];
                s.storge = 0f;
            } else {
                float el = exlag[0] / fit, els = el / (25.4f * aesc), wes = s.we / (25.4f * aesc);
                float term = 500.0f * els / pow(wes, 1.3f);
                if (term > 150.0f) term = 150.0f;
                float r1 = 1.0f / (5.0f * exp(-term) + 1.0f);
                for (int i = 1; i <= it; i++) {
                    float os = (s.storge + el) * r1;
                    packro = packro + os;
                    s.storge = s.storge + el - os;
                }
                if (!(s.storge > 0.001f)) {
                    packro = packro + s.storge;
                    s.storge = 0f;
                }
            }
        }
        for (int i = 1; i < nexlag; i++) exlag[i - 1] = exlag[i];
        exlag[nexlag - 1] = 0f;
        return packro;
    }

    // ------------------------------------------------------------------
    // Snow depth (Koren)
    // ------------------------------------------------------------------

    /** SNDEPTH: new snow, the settling of the old snow and ground melt; moves sndpt and sntmp. */
    private static void sndepth(State s, float sliq, float dfall, float sgslos, float srfrz, float ta, float dta,
                                float dt, float ds) {
        float dhc = 0f, sdn = 0f, tsnew = ta;
        if (dfall > 0f) {
            // SNEW: density of new snow by temperature (Gottlib 1980)
            float px = 0.1f * dfall;
            sdn = ta <= -15f ? 0.05f : 0.05f + 0.0017f * pow(ta + 15f, 1.5f);
            dhc = px / sdn;
            tsnew = snowt(dhc, sdn, dfall, 0f, dta, tsnew, 0f);
            float dsx = density(dfall, dt, sdn, 0f, tsnew);
            dhc = depth(dfall, dhc, dsx, 0f, 0f);
            sdn = dsx;
        }
        float sh = s.sndpt;
        if (sh > 0.0001f) {
            float shn = dhc + sh;
            float dsn = (sdn * dhc + ds * sh) / shn;
            float tsnow = snowt(shn, dsn, s.we, sliq, dta, s.sntmp, dhc);
            float dsx = density(s.we, dt, ds, sliq, tsnow);
            sh = depth(s.we, sh, dsx, dfall, srfrz);
            ds = dsx;
            if (sgslos > 0f) sh = sh - 0.1f * sgslos / ds;
            if (sh < 0f) sh = 0f;
            s.sntmp = (tsnow * sh + tsnew * dhc) / (sh + dhc);
            sh = sh + dhc;
        } else {
            sh = dhc;
            ds = sdn;
            if (sgslos > 0f) sh = sh - 0.1f * sgslos / ds;
            if (sh < 0f) sh = 0f;
            s.sntmp = tsnew;
        }
        s.sndpt = sh;
    }

    /** SNOWPACK, first part: the density after compaction and metamorphism over dts hours (Anderson 1976, eq. 3.29-3.31). */
    private static float density(float w, float dts, float ds, float sliq, float tsnow) {
        final float c1 = 0.01f, c2 = 21.0f, c3 = 0.01f, c4 = 0.04f, rds = 0.20f, c5 = 2f, cx = 46f;
        float wx = w * 0.1f, dsc = 1f;
        if (wx > 1E-2f) {
            double b = dts * c1 * exp(0.08f * tsnow - c2 * ds);
            dsc = (float) ((Math.exp(b * wx) - 1.0) / (b * wx));
        }
        float a = c3;
        if (sliq > 0f) a = a * c5;
        float c = c4 * tsnow;
        if (ds > rds) c = c - cx * (ds - rds);
        float dsm = exp(a * dts * exp(c));
        float dsx = ds * dsc * dsm;
        if (dsx > 0.45f) dsx = 0.45f;
        if (dsx < 0.05f) dsx = ds;
        return dsx;
    }

    /** SNOWPACK, second part: the depth (cm) at the new density. */
    private static float depth(float w, float hc, float ds, float dfall, float srfrz) {
        float wx = w * 0.1f, dwx = wx - 0.1f * (dfall + srfrz);
        if (dwx > 0f) return dwx / ds;
        return wx > 0f ? wx / ds : 0f;
    }

    /** SNOWT: the mean snow temperature (degC) after a change dta of the air's. */
    private static float snowt(float sh, float ds, float we, float sliq, float dta, float tsnow, float dhc) {
        final float cice = 2.1E06f, ch2o = 4.2E06f, cair = 1E03f, wavel = 43200f;
        float shx = 0.01f * sh, dhcx = 0.01f * dhc, stot = we + sliq, dst = 0.1f * stot / sh;
        float sl = 0.0442f * exp(5.181f * dst), fl = sliq / stot;
        float sc = cice * ds + cair * (1f - ds - fl) + ch2o * fl;
        float alp = (float) Math.sqrt(3.14f * sc / (wavel * sl));
        if (dhc > 0f) {
            tsnow = tsnow + dta * ((exp(-alp * dhcx) - exp(-alp * shx)) / (alp * (shx - dhcx)));
        } else {
            tsnow = tsnow + dta * ((1f - exp(-alp * shx)) / (alp * shx));
        }
        return tsnow > 0f ? 0f : tsnow;
    }

    // ------------------------------------------------------------------
    // Updating
    // ------------------------------------------------------------------

    /** Before a step of another length than the last: the water in the lag queue, counted in steps, joins that in transit. */
    static void changeStep(State s) {
        for (int n = 0; n < s.exlag.length; n++) {
            s.storge += s.exlag[n];
            s.exlag[n] = 0f;
        }
    }

    /**
     * ADJC19: moves the carryover to another total water equivalent (mm), keeping density, water share and place on the
     * depletion curve. Used where a neighbour's winter is carried over to a place that has no history yet.
     */
    public static void adjust(State s, Params p, float twe) {
        if (twe < 1.0f || !(s.we > 0f)) {
            if (twe < 1.0f) s.zero();
            return;
        }
        float oldwe = s.we + s.liqw, ai = s.accmax;
        if (s.accmax > p.si) ai = p.si;
        if (s.aeadj > 0f) ai = s.aeadj;
        float oldai = ai, tex = 0f;
        for (int n = 0; n < p.nexlag; n++) tex = tex + s.exlag[n];
        float freew = s.storge + tex, qual = 1.0f + (s.liqw / s.we);
        s.we = (twe - freew) / qual;
        if (!(s.we > 0f)) {
            s.zero();
            return;
        }
        s.sndpt = s.sndpt * s.we / (oldwe - s.liqw);
        s.liqw = (qual - 1.0f) * s.we;
        float swe = s.we + s.liqw;
        if (oldwe > 0.8f * s.accmax) s.accmax = swe * (s.accmax / oldwe);
        else if (swe > s.accmax) s.accmax = swe;
        if (swe >= s.aeadj) s.aeadj = 0f;
        ai = s.accmax;
        if (s.accmax > p.si) ai = p.si;
        if (s.aeadj > 0f) ai = s.aeadj;
        if (swe >= ai) {
            s.sb = swe;
            s.sbws = swe;
        } else {
            float r;
            if (oldwe < oldai && oldwe > s.sb) {
                r = swe / oldwe;
                s.sb = s.sb * r;
                s.sbws = s.sbws * r;
                if (s.sbws < s.sb + 0.75f * SNOF) s.sbws = s.sb + 0.75f * SNOF;
                r = (s.sb / ai) * 10.0f + 1.0f;
            } else {
                s.sb = swe + SNOF;
                s.sbws = swe;
                r = (swe / ai) * 10.0f + 1.0f;
            }
            int n = Math.min(10, (int) r);
            r = r - n;
            s.sbaesc = p.adc[n - 1] + (p.adc[n] - p.adc[n - 1]) * r;
            if (s.sbaesc > 1f) s.sbaesc = 1f;
        }
        s.twe = s.we + s.liqw + tex + s.storge;
        s.aesc = aesc19(s, p);
    }
}
