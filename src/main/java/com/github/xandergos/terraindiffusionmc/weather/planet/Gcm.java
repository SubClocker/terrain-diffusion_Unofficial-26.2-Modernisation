package com.github.xandergos.terraindiffusionmc.weather.planet;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * A whole-planet general circulation model: the SPEEDY primitive-equation spectral core (Molteni 2003, following its
 * MIT re-implementation SpeedyWeather.jl v0.18) with SPEEDY v41's simplified physics ({@link SpeedyPhysics}), T30 on a
 * 96 x 48 Gaussian grid with SPEEDY's 8 sigma levels, a 40-minute semi-implicit leapfrog step (Hoskins & Simmons 1975,
 * centred, alpha = 0.5) with the Robert-Asselin-Williams filter (Williams 2009; SPEEDY rob = 0.05, wil = 0.53),
 * del^8 horizontal diffusion (2.4 h at the truncation) with SPEEDY's orographic corrections for temperature and
 * humidity, extra del^2 diffusion and a 30-day drag on the zonal-mean flow at the top level.
 *
 * <p>Prognostic variables (spectral): vorticity, divergence, absolute temperature and specific humidity (g/kg) on each
 * level, and ln(p_s / p0). Vertical discretisation after Simmons & Burridge (1981) in sigma coordinates: centred
 * vertical advection, the adiabatic term (kappa T omega/p) with their alpha and ln-pressure weights, hydrostatic
 * geopotential on half and full levels.
 *
 * <p>The surface: a prescribed sea-surface temperature and sea-ice cycle, and SPEEDY's land model (a 1 m soil slab whose
 * anomaly from the land-temperature climatology is forced by the daily net surface heat flux and damped over 40 days),
 * from a {@link GcmBoundary} built from the planet's own climate maps.
 *
 * <p>Not thread-safe: one model, one thread.
 */
public final class Gcm {
    public static final int NLEV = 8, TRUNC = 30, NLON = 96, NLAT = 48;
    /** SPEEDY's half sigma levels (kx = 8). */
    static final double[] SIGH = {0.0, 0.05, 0.14, 0.26, 0.42, 0.60, 0.77, 0.90, 1.0};
    /** Steps per model day (SPEEDY nsteps = 36: 40 minutes). */
    public static final int STEPS_PER_DAY = Integer.getInteger("gcm.spd", 36);
    static final double DT = 86400.0 / STEPS_PER_DAY;
    static final double ROB = 0.05, WIL = 0.53, ALPH = 0.5;
    static final double GAMMA = 6.0, HSCALE = 7.5, HSHUM = 2.5, REFRH1 = 0.7, THD = 2.4, THDD = 2.4, THDS = 12.0,
            TDRS = 24.0 * 30.0;
    /** Radiation every NSTRAD steps (SPEEDY). */
    static final int NSTRAD = 3;
    static final boolean NOPHYS = Boolean.getBoolean("gcm.nophys");

    final double radius, omega;
    final Spectral sp;
    final SpeedyPhysics ph;
    final int ngp, ns;
    final double[] fsg = new double[NLEV], dhs = new double[NLEV], tref = new double[NLEV];
    private final double[] sigLnpA = new double[NLEV], sigLnpB = new double[NLEV];
    private final double[] geoFull = new double[NLEV], geoHalf = new double[NLEV];
    private final double[] coriolis;    // per row
    private final double[][] matR = new double[NLEV][NLEV], matL = new double[NLEV][NLEV];
    private final double[] vecU = new double[NLEV], vecW = new double[NLEV];
    /** S^-1 per total degree l for the leapfrog (2 dt) and the first forward (dt) step: [l][k*NLEV + r]. */
    private double[][] sInv2, sInv1;
    private final double[] dmp, dmpS, dmp1, dmp1S;
    private final double[] tcorv = new double[NLEV], qcorv = new double[NLEV];
    private double[] tcorhR, tcorhI, qcorhR, qcorhI;

    // ---- prognostic state [time level][k][ns] ----
    final double[][][] vorR = new double[2][NLEV][], vorI = new double[2][NLEV][], divR = new double[2][NLEV][],
            divI = new double[2][NLEV][], tR = new double[2][NLEV][], tI = new double[2][NLEV][],
            qR = new double[2][NLEV][], qI = new double[2][NLEV][];
    final double[][] psR = new double[2][], psI = new double[2][];
    private int iOld = 0, iCur = 1;
    /** Model time in days since day 0 of year 0 (the overworld calendar's day index + fraction). */
    double days;
    long steps;
    private boolean started;
    /** Shortwave radiation and clouds (kept between their calls every NSTRAD steps) are due at the next step. */
    private boolean radPending = true;

    // ---- boundary and land model ----
    final GcmBoundary bnd;
    /** Land-temperature anomaly (K) of SPEEDY's land model, and the day's accumulated land heat flux. */
    final double[] stlAnom;
    private final double[] hflAcc;
    private int hflN;
    private long lastDay = Long.MIN_VALUE;
    /** Optional weak relaxation of the lowest two levels towards the map climatology (per second; 0 = off). */
    double nudgeRate = 0;
    /** Per-point additive temperature correction of the land-temperature climatology (K), fitted (see GcmClimate). */
    double[] stlBias;

    // ---- grid work arrays ----
    final double[][] gu, gv, gvor, gdiv, gt, gq, gphi;
    final double[] glnps, gps, gpx, gpy;
    private final double[][] phyU, phyV, phyT, phyQ;
    private final Spectral.Work wk;

    public Gcm(GcmBoundary bnd, double radius, double omega) {
        this.bnd = bnd;
        this.radius = radius;
        this.omega = omega;
        sp = new Spectral(TRUNC, NLON, NLAT, radius);
        ngp = NLON * NLAT;
        ns = sp.nspec;
        ph = new SpeedyPhysics(NLEV, SIGH, sp.latDeg, NLON);
        wk = new Spectral.Work(sp);
        for (int t = 0; t < 2; t++) {
            for (int k = 0; k < NLEV; k++) {
                vorR[t][k] = new double[ns];
                vorI[t][k] = new double[ns];
                divR[t][k] = new double[ns];
                divI[t][k] = new double[ns];
                tR[t][k] = new double[ns];
                tI[t][k] = new double[ns];
                qR[t][k] = new double[ns];
                qI[t][k] = new double[ns];
            }
            psR[t] = new double[ns];
            psI[t] = new double[ns];
        }
        gu = new double[NLEV][ngp];
        gv = new double[NLEV][ngp];
        gvor = new double[NLEV][ngp];
        gdiv = new double[NLEV][ngp];
        gt = new double[NLEV][ngp];
        gq = new double[NLEV][ngp];
        gphi = new double[NLEV][ngp];
        phyU = new double[NLEV][ngp];
        phyV = new double[NLEV][ngp];
        phyT = new double[NLEV][ngp];
        phyQ = new double[NLEV][ngp];
        glnps = new double[ngp];
        gps = new double[ngp];
        gpx = new double[ngp];
        gpy = new double[ngp];
        stlAnom = new double[ngp];
        hflAcc = new double[ngp];
        coriolis = new double[NLAT];
        for (int j = 0; j < NLAT; j++) coriolis[j] = 2 * omega * sp.mu[j];

        // vertical geometry (sigma), Simmons & Burridge coefficients
        double R = SpeedyPhysics.RD, kap = SpeedyPhysics.AKAP;
        double rgam = R * GAMMA / (1000.0 * SpeedyPhysics.GG);
        for (int k = 0; k < NLEV; k++) {
            fsg[k] = 0.5 * (SIGH[k] + SIGH[k + 1]);
            dhs[k] = SIGH[k + 1] - SIGH[k];
            tref[k] = 288.0 * Math.pow(Math.max(0.2, fsg[k]), rgam);
            geoFull[k] = R * Math.log(SIGH[k + 1] / fsg[k]);
            geoHalf[k] = k == 0 ? 0 : R * Math.log(fsg[k] / SIGH[k]);
            sigLnpA[k] = k == 0 ? 0 : Math.log(SIGH[k] / SIGH[k + 1]) / dhs[k];
            sigLnpB[k] = -(SIGH[k] <= 0 ? Math.log(2.0) : 1 - SIGH[k] / dhs[k] * Math.log(SIGH[k + 1] / SIGH[k]));
            tcorv[k] = k == 0 ? 0 : Math.pow(fsg[k], rgam);
            qcorv[k] = k < 2 ? 0 : Math.pow(fsg[k], HSCALE / HSHUM);
        }
        // implicit operators (Hoskins & Simmons 1975, as SpeedyWeather's ImplicitPrimitiveEquation)
        for (int k = 0; k < NLEV; k++) {
            for (int r = k; r < NLEV; r++) {
                // geopotential of level k from temperatures r >= k (minus sign: the R operator)
                double g = r == k ? geoFull[k] : geoFull[r] + geoHalf[r];
                matR[k][r] = -g;
            }
            vecU[k] = -R * tref[k];
            vecW[k] = -dhs[k];
        }
        for (int k = 0; k < NLEV; k++) {
            for (int r = 0; r < NLEV; r++) {
                // linear vertical advection of tref by the divergent sigma-dot (centred), as in dynTendencies
                double c = 0;
                if (k < NLEV - 1) {   // face k+1/2
                    double sd = SIGH[k + 1] * dhs[r] - (r <= k ? dhs[r] : 0);
                    c += sd * (tref[k + 1] - tref[k]);
                }
                if (k > 0) {          // face k-1/2
                    double sd = SIGH[k] * dhs[r] - (r <= k - 1 ? dhs[r] : 0);
                    c += sd * (tref[k] - tref[k - 1]);
                }
                double l = -c / (2 * dhs[k]);
                // adiabatic: kappa tref (A sum_{r<k} dsig_r D_r + B D_k)
                if (r < k) l += kap * tref[k] * sigLnpA[k] * dhs[r];
                if (r == k) l += kap * tref[k] * sigLnpB[k];
                matL[k][r] = l;
            }
        }
        sInv2 = implicitInverse(2 * DT);
        sInv1 = implicitInverse(DT);
        // horizontal diffusion (SPEEDY: del^8, 2.4 h at the truncation; del^2 12 h in the top layer)
        dmp = new double[ns];
        dmpS = new double[ns];
        dmp1 = new double[ns];
        dmp1S = new double[ns];
        double hdiff = 1.0 / (THD * 3600.0), hdifs = 1.0 / (THDS * 3600.0), rlap = 1.0 / (TRUNC * (TRUNC + 1.0));
        for (int i = 0; i < ns; i++) {
            int l = sp.degree[i];
            double elap = l * (l + 1.0) * rlap;
            dmp[i] = hdiff * elap * elap * elap * elap;
            dmpS[i] = hdifs * elap;
            dmp1[i] = 1.0 / (1.0 + dmp[i] * 2 * DT);
            dmp1S[i] = 1.0 / (1.0 + dmpS[i] * 2 * DT);
        }
        // orography: spectrally truncated (SPEEDY's phis), the raw cell means for the drag factor
        bnd.phisR = new double[ns];
        bnd.phisI = new double[ns];
        sp.analyze(bnd.phi0, bnd.phisR, bnd.phisI, wk);
        sp.zeroLast(bnd.phisR, bnd.phisI);
        bnd.phis = new double[ngp];
        sp.synth(bnd.phisR, bnd.phisI, bnd.phis, wk);
        ph.phis0 = bnd.phis;
        ph.fmask = bnd.fmask;
        ph.setOrography(bnd.phi0);
        ph.tland = new double[ngp];
        ph.tsea = new double[ngp];
        ph.swav = bnd.swav;
        ph.albL = new double[ngp];
        ph.albS = new double[ngp];
        ph.snowc = new double[ngp];
        tcorhR = new double[ns];
        tcorhI = new double[ns];
        double[] corh = new double[ngp];
        double gamlat = GAMMA / (1000.0 * SpeedyPhysics.GG);
        for (int j = 0; j < ngp; j++) corh[j] = gamlat * bnd.phis[j];
        sp.analyze(corh, tcorhR, tcorhI, wk);
        qcorhR = new double[ns];
        qcorhI = new double[ns];
    }

    private double[][] implicitInverse(double dt2) {
        double xi = ALPH * dt2;
        double[][] out = new double[sp.lmax + 1][];
        double[][] rl = new double[NLEV][NLEV];
        for (int k = 0; k < NLEV; k++)
            for (int r = 0; r < NLEV; r++) {
                double s = 0;
                for (int q = 0; q < NLEV; q++) s += matR[k][q] * matL[q][r];
                rl[k][r] = s + vecU[k] * vecW[r];
            }
        for (int l = 0; l <= sp.lmax; l++) {
            double eig = -l * (l + 1.0) / (radius * radius);
            double[][] a = new double[NLEV][2 * NLEV];
            for (int k = 0; k < NLEV; k++) {
                for (int r = 0; r < NLEV; r++) a[k][r] = (k == r ? 1 : 0) - xi * xi * eig * rl[k][r];
                a[k][NLEV + k] = 1;
            }
            // Gauss-Jordan with partial pivoting
            for (int c = 0; c < NLEV; c++) {
                int p = c;
                for (int r = c + 1; r < NLEV; r++) if (Math.abs(a[r][c]) > Math.abs(a[p][c])) p = r;
                double[] t = a[c];
                a[c] = a[p];
                a[p] = t;
                double d = a[c][c];
                for (int q = 0; q < 2 * NLEV; q++) a[c][q] /= d;
                for (int r = 0; r < NLEV; r++) {
                    if (r == c) continue;
                    double f = a[r][c];
                    if (f == 0) continue;
                    for (int q = 0; q < 2 * NLEV; q++) a[r][q] -= f * a[c][q];
                }
            }
            double[] inv = new double[NLEV * NLEV];
            for (int k = 0; k < NLEV; k++) for (int r = 0; r < NLEV; r++) inv[k * NLEV + r] = a[k][NLEV + r];
            out[l] = inv;
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Initial state
    // ------------------------------------------------------------------------------------------------------------

    /**
     * An atmosphere at rest in hydrostatic balance with the day's surface climatology (SPEEDY's initial state:
     * T from the surface with a 6 K/km lapse rate, a 216 K stratosphere, p_s from the orography, q from the
     * reference relative humidity), with a tiny seeded vorticity perturbation to break the symmetry.
     */
    public void initRest(double day, long seed) {
        days = day;
        refreshBoundary(true);
        double R = SpeedyPhysics.RD, g = SpeedyPhysics.GG;
        double rgam = R * GAMMA / (1000.0 * g);
        double[] lnps = new double[ngp];
        double[][] t = new double[NLEV][ngp], q = new double[NLEV][ngp];
        for (int j = 0; j < ngp; j++) {
            double tsfc = bnd.fmask[j] * ph.tland[j] + (1 - bnd.fmask[j]) * ph.tsea[j];
            double t0 = tsfc + GAMMA / 1000.0 * bnd.phis[j] / g;     // sea-level equivalent
            double ps = Math.pow(tsfc / t0, 1.0 / rgam);             // normalised
            lnps[j] = Math.log(ps);
            for (int k = 0; k < NLEV; k++) {
                double tk = tsfc * Math.pow(fsg[k], rgam);
                t[k][j] = Math.max(216.0, tk);
                // SPEEDY: q = refrh1 * qsat(surface) * sigma^(hscale/hshum), dry above sigma 0.14
                q[k][j] = k < 2 ? 0.0 : REFRH1 * SpeedyPhysics.qsat(tsfc, ps) * Math.pow(fsg[k], HSCALE / HSHUM);
            }
        }
        java.util.SplittableRandom rnd = new java.util.SplittableRandom(seed ^ 0x5EED6C3L);
        for (int lvl = 0; lvl < 2; lvl++) {
            sp.analyze(lnps, psR[lvl], psI[lvl], wk);
            for (int k = 0; k < NLEV; k++) {
                sp.analyze(t[k], tR[lvl][k], tI[lvl][k], wk);
                sp.analyze(q[k], qR[lvl][k], qI[lvl][k], wk);
                java.util.Arrays.fill(vorR[lvl][k], 0);
                java.util.Arrays.fill(vorI[lvl][k], 0);
                java.util.Arrays.fill(divR[lvl][k], 0);
                java.util.Arrays.fill(divI[lvl][k], 0);
            }
        }
        for (int k = 0; k < NLEV; k++)
            for (int i = 0; i < ns; i++) {
                int l = sp.degree[i];
                if (l < 3 || l > 20) continue;
                double a = 1e-7 * (rnd.nextDouble() - 0.5);
                double b = sp.order[i] == 0 ? 0 : 1e-7 * (rnd.nextDouble() - 0.5);
                vorR[0][k][i] = vorR[1][k][i] = a;
                vorI[0][k][i] = vorI[1][k][i] = b;
            }
        for (int lvl = 0; lvl < 2; lvl++) {
            sp.zeroLast(psR[lvl], psI[lvl]);
            for (int k = 0; k < NLEV; k++) {
                sp.zeroLast(tR[lvl][k], tI[lvl][k]);
                sp.zeroLast(qR[lvl][k], qI[lvl][k]);
                sp.zeroLast(vorR[lvl][k], vorI[lvl][k]);
            }
        }
        started = false;
        steps = 0;
        java.util.Arrays.fill(stlAnom, 0);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Boundary conditions (daily, SPEEDY's FORDATE)
    // ------------------------------------------------------------------------------------------------------------

    double doy() {
        double d = days % 365.0;
        return d < 0 ? d + 365.0 : d;
    }

    /** Daily boundary refresh and, at a new day, the land model's step with the last day's mean heat flux. */
    void refreshBoundary(boolean init) {
        long day = (long) Math.floor(days);
        if (!init && day == lastDay) return;
        if (!init && hflN > 0) {
            // SPEEDY land model: tanom = cdland * (tanom + rhcapl * hfluxn), daily
            double tdland = 40.0, cdland = tdland / (1.0 + tdland);
            for (int j = 0; j < ngp; j++) {
                if (bnd.fmask[j] <= 0) {
                    stlAnom[j] = 0;
                    continue;
                }
                double hcap = bnd.landIce[j] ? 5.0 * 1.93e6 : 1.0 * 2.50e6;
                double h = hflAcc[j] / hflN;
                stlAnom[j] = cdland * (stlAnom[j] + 86400.0 / hcap * h);
            }
        }
        java.util.Arrays.fill(hflAcc, 0);
        hflN = 0;
        lastDay = day;
        double doy = doy() + 0.5 - (days - Math.floor(days));   // the day's middle
        bnd.surface(doy, ph.tland, ph.tsea, ph.albL, ph.albS, ph.snowc);
        for (int j = 0; j < ngp; j++) {
            ph.tland[j] += stlAnom[j] + (stlBias == null ? 0 : stlBias[j]);
        }
        // humidity correction term for horizontal diffusion (SPEEDY set_forcing, step 4)
        double R = SpeedyPhysics.RD, gamlat = GAMMA / (1000.0 * SpeedyPhysics.GG);
        double pexp = 1.0 / (R * gamlat);
        double[] corh = new double[ngp];
        for (int j = 0; j < ngp; j++) {
            double tsfc = bnd.fmask[j] * ph.tland[j] + (1 - bnd.fmask[j]) * ph.tsea[j];
            double trf = tsfc + gamlat * bnd.phis[j];
            double psfc = Math.pow(tsfc / trf, pexp);
            double qref = SpeedyPhysics.qsat(trf, 1.0), qsfc = SpeedyPhysics.qsat(tsfc, psfc);
            corh[j] = REFRH1 * (qref - qsfc);
        }
        sp.analyze(corh, qcorhR, qcorhI, wk);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Time stepping
    // ------------------------------------------------------------------------------------------------------------

    /** One model step of 40 minutes. */
    public void step() {
        refreshBoundary(false);
        if (!started) {
            // SPEEDY's start: a forward step (old = current), then leapfrog
            stepOnce(true);
            started = true;
        } else {
            stepOnce(false);
        }
        steps++;
        days += DT / 86400.0;
    }

    private final double[][] tVorR = new double[NLEV][], tVorI = new double[NLEV][], tDivR = new double[NLEV][],
            tDivI = new double[NLEV][], tTR = new double[NLEV][], tTI = new double[NLEV][], tQR = new double[NLEV][],
            tQI = new double[NLEV][];
    private double[] tPsR, tPsI;

    private void allocTend() {
        if (tPsR != null) return;
        for (int k = 0; k < NLEV; k++) {
            tVorR[k] = new double[ns];
            tVorI[k] = new double[ns];
            tDivR[k] = new double[ns];
            tDivI[k] = new double[ns];
            tTR[k] = new double[ns];
            tTI[k] = new double[ns];
            tQR[k] = new double[ns];
            tQI[k] = new double[ns];
        }
        tPsR = new double[ns];
        tPsI = new double[ns];
    }

    private void stepOnce(boolean forward) {
        allocTend();
        int cur = iCur, old = forward ? iCur : iOld;
        // physics on the previous time level (SPEEDY: forward in time for the parametrised, mostly damping, terms;
        // leapfrog on them would be unstable), dynamics on the current one
        toGrid(old);
        if (NOPHYS) {
            for (int k = 0; k < NLEV; k++) {
                java.util.Arrays.fill(phyU[k], 0);
                java.util.Arrays.fill(phyV[k], 0);
                java.util.Arrays.fill(phyT[k], 0);
                java.util.Arrays.fill(phyQ[k], 0);
            }
        } else
            {
            ph.phypar(gu, gv, gt, gq, gphi, gps, steps % NSTRAD == 0 || radPending, doy() / 365.0, doy(), phyU, phyV, phyT, phyQ);
            radPending = false;
        }
        for (int j = 0; j < ngp; j++) hflAcc[j] += ph.hflL[j];
        hflN++;
        if (nudgeRate > 0) nudge();
        if (cur != old) toGrid(cur);
        dynTendencies(cur, old);
        implicitCorrection(cur, old, forward ? sInv1 : sInv2, forward ? DT : 2 * DT);
        diffusion(old);
        // leapfrog with the Robert-Asselin-Williams filter
        double dt2 = forward ? DT : 2 * DT, eps = forward ? 0 : ROB;
        int nw = iOld;   // the new state overwrites the old slot
        leap(psR, psI, tPsR, tPsI, old, cur, nw, dt2, eps);
        for (int k = 0; k < NLEV; k++) {
            leapK(vorR, vorI, tVorR[k], tVorI[k], k, old, cur, nw, dt2, eps);
            leapK(divR, divI, tDivR[k], tDivI[k], k, old, cur, nw, dt2, eps);
            leapK(tR, tI, tTR[k], tTI[k], k, old, cur, nw, dt2, eps);
            leapK(qR, qI, tQR[k], tQI[k], k, old, cur, nw, dt2, eps);
        }
        iOld = cur;
        iCur = nw;
    }

    private void leap(double[][] re, double[][] im, double[] tr, double[] ti, int old, int cur, int nw, double dt2,
                      double eps) {
        leapArr(re[old], re[cur], re[nw], tr, dt2, eps);
        leapArr(im[old], im[cur], im[nw], ti, dt2, eps);
    }

    private void leapK(double[][][] re, double[][][] im, double[] tr, double[] ti, int k, int old, int cur, int nw,
                       double dt2, double eps) {
        leapArr(re[old][k], re[cur][k], re[nw][k], tr, dt2, eps);
        leapArr(im[old][k], im[cur][k], im[nw][k], ti, dt2, eps);
    }

    /** fnew = fold + dt2 * tend; RAW filter on fcur and fnew (fnew may alias fold). */
    private static void leapArr(double[] fold, double[] fcur, double[] fnew, double[] tend, double dt2, double eps) {
        for (int i = 0; i < tend.length; i++) {
            double o = fold[i], c = fcur[i];
            double n = o + dt2 * tend[i];
            double d = eps * (o - 2 * c + n);
            fcur[i] = c + WIL * d;
            fnew[i] = n - (1 - WIL) * d;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Spectral -> grid
    // ------------------------------------------------------------------------------------------------------------

    private double[] negR, negI, psiR, psiI, chiR, chiI, zeros;

    void toGrid(int lvl) {
        if (zeros == null) {
            zeros = new double[ns];
            negR = new double[ns];
            negI = new double[ns];
            psiR = new double[ns];
            psiI = new double[ns];
            chiR = new double[ns];
            chiI = new double[ns];
        }
        double ia = 1.0 / radius;
        for (int k = 0; k < NLEV; k++) {
            sp.synth(vorR[lvl][k], vorI[lvl][k], gvor[k], wk);
            sp.synth(divR[lvl][k], divI[lvl][k], gdiv[k], wk);
            sp.synth(tR[lvl][k], tI[lvl][k], gt[k], wk);
            sp.synth(qR[lvl][k], qI[lvl][k], gq[k], wk);
            for (int i = 0; i < ns; i++) {
                double lp = sp.lap[i];
                double inv = lp == 0 ? 0 : 1.0 / lp;
                psiR[i] = vorR[lvl][k][i] * inv;
                psiI[i] = vorI[lvl][k][i] * inv;
                chiR[i] = divR[lvl][k][i] * inv;
                chiI[i] = divI[lvl][k][i] * inv;
                negR[i] = -psiR[i];
                negI[i] = -psiI[i];
            }
            // U = (1/a)[ i m chi P - psi H ], V = (1/a)[ i m psi P + chi H ]; u = U/cos, v = V/cos
            sp.synth(chiR, chiI, true, negR, negI, false, ia, true, gu[k], wk);
            sp.synth(psiR, psiI, true, chiR, chiI, false, ia, true, gv[k], wk);
        }
        sp.synth(psR[lvl], psI[lvl], glnps, wk);
        sp.synth(psR[lvl], psI[lvl], true, null, null, false, ia, true, gpx, wk);
        sp.synth(zeros, zeros, false, psR[lvl], psI[lvl], false, ia, true, gpy, wk);
        for (int j = 0; j < ngp; j++) gps[j] = Math.exp(glnps[j]);
        // grid geopotential (hydrostatic, from the surface up)
        for (int j = 0; j < ngp; j++) {
            double p = bnd.phis[j] + gt[NLEV - 1][j] * geoFull[NLEV - 1];
            gphi[NLEV - 1][j] = p;
            for (int k = NLEV - 2; k >= 0; k--) {
                p += gt[k + 1][j] * geoHalf[k + 1] + gt[k][j] * geoFull[k];
                gphi[k][j] = p;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Dynamics tendencies (grid and spectral)
    // ------------------------------------------------------------------------------------------------------------

    private double[][] sigdot, divAbove, uvAbove, uvgp, wa, wb, wc;
    private double[] ubar, vbar, dbar, phiSR, phiSI, keR, keI;

    private void dynTendencies(int cur, int old) {
        if (sigdot == null) {
            sigdot = new double[NLEV + 1][ngp];
            divAbove = new double[NLEV][ngp];
            uvAbove = new double[NLEV][ngp];
            uvgp = new double[NLEV][ngp];
            wa = new double[NLEV][ngp];
            wb = new double[NLEV][ngp];
            wc = new double[NLEV][ngp];
            ubar = new double[ngp];
            vbar = new double[ngp];
            dbar = new double[ngp];
            phiSR = new double[ns];
            phiSI = new double[ns];
            keR = new double[ns];
            keI = new double[ns];
        }
        final double R = SpeedyPhysics.RD, kap = SpeedyPhysics.AKAP;
        // vertical integrals, sigma-dot (Hoskins & Simmons 1975; Simmons & Burridge 1981)
        java.util.Arrays.fill(ubar, 0);
        java.util.Arrays.fill(vbar, 0);
        java.util.Arrays.fill(dbar, 0);
        for (int k = 0; k < NLEV; k++) {
            double ds = dhs[k];
            for (int j = 0; j < ngp; j++) {
                divAbove[k][j] = dbar[j];
                uvAbove[k][j] = ubar[j] * gpx[j] + vbar[j] * gpy[j];
                uvgp[k][j] = gu[k][j] * gpx[j] + gv[k][j] * gpy[j];
                ubar[j] += gu[k][j] * ds;
                vbar[j] += gv[k][j] * ds;
                dbar[j] += gdiv[k][j] * ds;
            }
        }
        // sigdot[k] at the face above level k (sigdot[0] = sigdot[NLEV] = 0)
        java.util.Arrays.fill(sigdot[0], 0);
        java.util.Arrays.fill(sigdot[NLEV], 0);
        for (int k = 0; k < NLEV - 1; k++) {
            double sh = SIGH[k + 1], ds = dhs[k];
            double[] s = sigdot[k + 1];
            for (int j = 0; j < ngp; j++) {
                double ubp = ubar[j] * gpx[j] + vbar[j] * gpy[j];
                s[j] = sh * (dbar[j] + ubp) - (divAbove[k][j] + ds * gdiv[k][j]) - (uvAbove[k][j] + ds * uvgp[k][j]);
            }
        }
        // vertical advection (centred) of u, v, T, q into the physics tendencies
        for (int k = 0; k < NLEV; k++) {
            double r2 = 1.0 / (2 * dhs[k]);
            double[] sU = sigdot[k + 1], sA = sigdot[k];
            for (int j = 0; j < ngp; j++) {
                double up = sU[j], dn = sA[j];
                phyU[k][j] -= r2 * (vadv(up, gu, k, j, true) + vadv(dn, gu, k, j, false));
                phyV[k][j] -= r2 * (vadv(up, gv, k, j, true) + vadv(dn, gv, k, j, false));
                phyT[k][j] -= r2 * (vadv(up, gt, k, j, true) + vadv(dn, gt, k, j, false));
                phyQ[k][j] -= r2 * (vadv(up, gq, k, j, true) + vadv(dn, gq, k, j, false));
            }
        }
        // spectral geopotential from the OLD temperature (linear terms at i-1 for the semi-implicit scheme)
        for (int k = 0; k < NLEV; k++) {
            double ia = 1.0 / radius;
            double tk = tref[k];
            for (int jl = 0; jl < NLAT; jl++) {
                double f = coriolis[jl], ic = 1.0 / sp.coslat[jl];
                int o = jl * NLON;
                for (int i = 0; i < NLON; i++) {
                    int j = o + i;
                    double eta = gvor[k][j] + f;
                    double tp = gt[k][j] - tk;
                    double ut = phyU[k][j] + gv[k][j] * eta - R * tp * gpx[j];
                    double vt = phyV[k][j] - gu[k][j] * eta - R * tp * gpy[j];
                    wa[k][j] = ut * ic;
                    wb[k][j] = vt * ic;
                }
            }
            sp.analyze(null, wa[k], wb[k], true, 1, tVorR[k], tVorI[k], false, wk);
            sp.analyze(null, wa[k], wb[k], false, 1, tDivR[k], tDivI[k], false, wk);
            // temperature: T'D + kappa T (Dlnp/Dt) + physics + vertical advection; flux form -div(V T')
            for (int jl = 0; jl < NLAT; jl++) {
                double ic = 1.0 / sp.coslat[jl];
                int o = jl * NLON;
                for (int i = 0; i < NLON; i++) {
                    int j = o + i;
                    double tp = gt[k][j] - tk;
                    double t = gt[k][j];
                    wc[k][j] = phyT[k][j] + tp * gdiv[k][j] + kap * t * (sigLnpA[k] * (divAbove[k][j] + uvAbove[k][j])
                            + sigLnpB[k] * (gdiv[k][j] + uvgp[k][j]) + uvgp[k][j]);
                    wa[k][j] = gu[k][j] * tp * ic;
                    wb[k][j] = gv[k][j] * tp * ic;
                }
            }
            sp.analyze(wc[k], wa[k], wb[k], false, -1, tTR[k], tTI[k], false, wk);
            // humidity: q D + physics + vertical advection; -div(V q)
            for (int jl = 0; jl < NLAT; jl++) {
                double ic = 1.0 / sp.coslat[jl];
                int o = jl * NLON;
                for (int i = 0; i < NLON; i++) {
                    int j = o + i;
                    wc[k][j] = phyQ[k][j] + gq[k][j] * gdiv[k][j];
                    wa[k][j] = gu[k][j] * gq[k][j] * ic;
                    wb[k][j] = gv[k][j] * gq[k][j] * ic;
                }
            }
            sp.analyze(wc[k], wa[k], wb[k], false, -1, tQR[k], tQI[k], false, wk);
            // kinetic energy
            for (int j = 0; j < ngp; j++) wc[k][j] = 0.5 * (gu[k][j] * gu[k][j] + gv[k][j] * gv[k][j]);
            sp.analyze(wc[k], keR, keI, wk);
            // geopotential of the old temperature + R tref lnps(old)
            geopotentialSpec(old, k, phiSR, phiSI);
            for (int i = 0; i < ns; i++) {
                double lp = sp.lap[i];
                double br = keR[i] + phiSR[i] + R * tk * psR[old][i];
                double bi = keI[i] + phiSI[i] + R * tk * psI[old][i];
                tDivR[k][i] -= lp * br;
                tDivI[k][i] -= lp * bi;
            }
            sp.zeroLast(tVorR[k], tVorI[k]);
            sp.zeroLast(tDivR[k], tDivI[k]);
            sp.zeroLast(tTR[k], tTI[k]);
            sp.zeroLast(tQR[k], tQI[k]);
        }
        // surface pressure: -(ubar, vbar).grad lnps - Dbar(old)
        for (int j = 0; j < ngp; j++) wc[0][j] = -(ubar[j] * gpx[j] + vbar[j] * gpy[j]);
        sp.analyze(wc[0], tPsR, tPsI, wk);
        for (int k = 0; k < NLEV; k++) {
            double ds = dhs[k];
            for (int i = 0; i < ns; i++) {
                tPsR[i] -= ds * divR[old][k][i];
                tPsI[i] -= ds * divI[old][k][i];
            }
        }
        tPsR[0] = 0;
        tPsI[0] = 0;
        sp.zeroLast(tPsR, tPsI);
    }

    /** sigma-dot * (X_{k+1} - X_k) at the face below k (below = true) or sigma-dot * (X_k - X_{k-1}) above. */
    private static double vadv(double sd, double[][] x, int k, int j, boolean below) {
        if (sd == 0) return 0;
        return below ? sd * (x[k + 1][j] - x[k][j]) : sd * (x[k][j] - x[k - 1][j]);
    }

    /** Spectral geopotential of level k from the spectral temperature of time level lvl (surface geopotential added). */
    private void geopotentialSpec(int lvl, int k, double[] outR, double[] outI) {
        for (int i = 0; i < ns; i++) {
            double r = bnd.phisR[i] + tR[lvl][NLEV - 1][i] * geoFull[NLEV - 1];
            double m = bnd.phisI[i] + tI[lvl][NLEV - 1][i] * geoFull[NLEV - 1];
            for (int q = NLEV - 2; q >= k; q--) {
                r += tR[lvl][q + 1][i] * geoHalf[q + 1] + tR[lvl][q][i] * geoFull[q];
                m += tI[lvl][q + 1][i] * geoHalf[q + 1] + tI[lvl][q][i] * geoFull[q];
            }
            outR[i] = r;
            outI[i] = m;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Semi-implicit correction
    // ------------------------------------------------------------------------------------------------------------

    private void implicitCorrection(int cur, int old, double[][] sInv, double dt2) {
        double xi = ALPH * dt2;
        double[] g = new double[NLEV], gt = new double[NLEV], dd = new double[NLEV];
        for (int part = 0; part < 2; part++) {
            for (int i = 0; i < ns; i++) {
                int l = sp.degree[i];
                double eig = sp.lap[i];
                double[][] dR = part == 0 ? divR[old] : divI[old], dC = part == 0 ? divR[cur] : divI[cur];
                double[][] tT = part == 0 ? tTR : tTI, tD = part == 0 ? tDivR : tDivI;
                double[] tP = part == 0 ? tPsR : tPsI;
                // move the linear temperature terms from i to i-1: G_T += L (D_old - D_cur)
                for (int k = 0; k < NLEV; k++) {
                    double s = 0;
                    for (int r = 0; r < NLEV; r++) s += matL[k][r] * (dR[r][i] - dC[r][i]);
                    gt[k] = tT[k][i] + s;
                }
                // G = G_D + xi eig (R G_T + U G_lnps)
                for (int k = 0; k < NLEV; k++) {
                    double s = 0;
                    for (int r = k; r < NLEV; r++) s += matR[k][r] * gt[r];
                    g[k] = tD[k][i] + xi * eig * (s + vecU[k] * tP[i]);
                }
                double[] si = sInv[l];
                for (int k = 0; k < NLEV; k++) {
                    double s = 0;
                    for (int r = 0; r < NLEV; r++) s += si[k * NLEV + r] * g[r];
                    dd[k] = s;
                }
                double pc = 0;
                for (int k = 0; k < NLEV; k++) {
                    tD[k][i] = dd[k];
                    double s = 0;
                    for (int r = 0; r < NLEV; r++) s += matL[k][r] * dd[r];
                    tT[k][i] = gt[k] + xi * s;
                    pc += vecW[k] * dd[k];
                }
                tP[i] += xi * pc;
            }
        }
        tPsR[0] = 0;
        tPsI[0] = 0;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Horizontal diffusion (implicit, on the old time level, SPEEDY)
    // ------------------------------------------------------------------------------------------------------------

    private void diffusion(int old) {
        for (int k = 0; k < NLEV; k++) {
            hdiff(vorR[old][k], vorI[old][k], tVorR[k], tVorI[k], dmp, dmp1, null, null, 0);
            hdiff(divR[old][k], divI[old][k], tDivR[k], tDivI[k], dmp, dmp1, null, null, 0);
            hdiff(tR[old][k], tI[old][k], tTR[k], tTI[k], dmp, dmp1, tcorhR, tcorhI, tcorv[k]);
            hdiff(qR[old][k], qI[old][k], tQR[k], tQI[k], dmp, dmp1, qcorhR, qcorhI, qcorv[k]);
        }
        // stratospheric diffusion and zonal-mean drag, top level only
        double sdrag = 1.0 / (TDRS * 3600.0);
        for (int l = 0; l <= sp.lmax; l++) {
            int i = sp.idx(0, l);
            tVorR[0][i] -= sdrag * vorR[old][0][i];
            tDivR[0][i] -= sdrag * divR[old][0][i];
        }
        hdiff(vorR[old][0], vorI[old][0], tVorR[0], tVorI[0], dmpS, dmp1S, null, null, 0);
        hdiff(divR[old][0], divI[old][0], tDivR[0], tDivI[0], dmpS, dmp1S, null, null, 0);
        hdiff(tR[old][0], tI[old][0], tTR[0], tTI[0], dmpS, dmp1S, tcorhR, tcorhI, tcorv[0]);
    }

    private static void hdiff(double[] fr, double[] fi, double[] tr, double[] ti, double[] d, double[] d1,
                              double[] cr, double[] ci, double cv) {
        for (int i = 0; i < tr.length; i++) {
            double xr = fr[i], xi = fi[i];
            if (cr != null) {
                xr += cr[i] * cv;
                xi += ci[i] * cv;
            }
            tr[i] = (tr[i] - d[i] * xr) * d1[i];
            ti[i] = (ti[i] - d[i] * xi) * d1[i];
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Optional nudging of the lowest levels towards the map climatology
    // ------------------------------------------------------------------------------------------------------------

    private void nudge() {
        double[] target = bnd.t2Target;
        if (target == null) return;
        for (int j = 0; j < ngp; j++) {
            double d = target[j] - ph.t0[j];
            phyT[NLEV - 1][j] += nudgeRate * d;
            phyT[NLEV - 2][j] += 0.5 * nudgeRate * d;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Diagnostics
    // ------------------------------------------------------------------------------------------------------------

    /** Total precipitation (mm/day) of the last physics call per grid point. */
    double precip(int j) {
        return 86.4 * (ph.precnv[j] + ph.precls[j]);
    }

    /** Relative humidity (0..1.2, over water) of level k at point j: q / q_sat(T, σ p_s) (SPEEDY's own q_sat). */
    double relHumidity(int j, int k) {
        double qs = SpeedyPhysics.qsat(gt[k][j], fsg[k] * gps[j]);
        return Math.max(0, Math.min(1.2, gq[k][j] / Math.max(1e-9, qs)));
    }

    /** Relative humidity at pressure p (Pa) at point j, linear in ln p between the levels. */
    double relHumidityAt(int j, double p) {
        double ps = gps[j] * SpeedyPhysics.P0, lp = Math.log(p);
        for (int k = 0; k < NLEV - 1; k++) {
            double p0 = fsg[k] * ps, p1 = fsg[k + 1] * ps;
            if (p <= p1 && p >= p0) {
                double w = (lp - Math.log(p0)) / (Math.log(p1) - Math.log(p0));
                return relHumidity(j, k) + w * (relHumidity(j, k + 1) - relHumidity(j, k));
            }
        }
        return relHumidity(j, p < fsg[0] * ps ? 0 : NLEV - 1);
    }

    /** Linear interpolation in ln p of a grid field [k][j] to pressure p (Pa) at point j (bottom value below ground). */
    double atPressure(double[][] f, int j, double p) {
        double ps = gps[j] * SpeedyPhysics.P0;
        double lp = Math.log(p);
        for (int k = 0; k < NLEV - 1; k++) {
            double p0 = fsg[k] * ps, p1 = fsg[k + 1] * ps;
            if (p <= p1 && p >= p0) {
                double w = (lp - Math.log(p0)) / (Math.log(p1) - Math.log(p0));
                return f[k][j] + w * (f[k + 1][j] - f[k][j]);
            }
        }
        return p < fsg[0] * ps ? f[0][j] : f[NLEV - 1][j];
    }

    /**
     * Vertical velocity omega (in units of p0 per second, negative rising) at pressure p (Pa) at point j, from the last
     * dynamics step's state (Simmons & Burridge's discrete omega/p).
     */
    double omega(int j, double p) {
        if (sigdot == null) return 0;
        double[][] om = omegaTmp;
        for (int k = 0; k < NLEV; k++) {
            double op = uvgp[k][j] + sigLnpA[k] * (divAbove[k][j] + uvAbove[k][j]) + sigLnpB[k] * (gdiv[k][j] + uvgp[k][j]);
            om[k][0] = op * fsg[k] * gps[j];
        }
        double ps = gps[j] * SpeedyPhysics.P0, lp = Math.log(p);
        for (int k = 0; k < NLEV - 1; k++) {
            double p0 = fsg[k] * ps, p1 = fsg[k + 1] * ps;
            if (p <= p1 && p >= p0) {
                double w = (lp - Math.log(p0)) / (Math.log(p1) - Math.log(p0));
                return om[k][0] + w * (om[k + 1][0] - om[k][0]);
            }
        }
        return p < fsg[0] * ps ? om[0][0] : om[NLEV - 1][0];
    }

    private final double[][] omegaTmp = new double[NLEV][1];

    /** Mean-sea-level pressure (Pa) at point j (standard 6.5 K/km reduction from the near-surface air temperature). */
    double mslp(int j) {
        double z = bnd.phis[j] / SpeedyPhysics.GG, t0 = ph.t0[j];
        double ps = gps[j] * SpeedyPhysics.P0;
        if (z <= 0) return ps;
        return ps * Math.pow(1 + 0.0065 * z / t0, SpeedyPhysics.GG / (SpeedyPhysics.RD * 0.0065));
    }

    /** Global mass (mean p_s, Pa) and dry static + latent energy (J/m^2), for conservation checks. */
    double[] globalBudget() {
        double wsum = 0, ps = 0, en = 0;
        for (int jl = 0; jl < NLAT; jl++) {
            double w = sp.w[jl];
            for (int i = 0; i < NLON; i++) {
                int j = jl * NLON + i;
                double p = gps[j] * SpeedyPhysics.P0;
                double e = 0;
                for (int k = 0; k < NLEV; k++) {
                    e += (SpeedyPhysics.CP * gt[k][j] + SpeedyPhysics.ALHC * gq[k][j]
                            + 0.5 * (gu[k][j] * gu[k][j] + gv[k][j] * gv[k][j])) * dhs[k];
                }
                ps += w * p;
                en += w * e * p / SpeedyPhysics.GG;
                wsum += w;
            }
        }
        return new double[]{ps / wsum, en / wsum};
    }

    /** Whether the state is finite (the model has not blown up). */
    boolean healthy() {
        for (double v : psR[iCur]) if (!Double.isFinite(v)) return false;
        for (int k = 0; k < NLEV; k++) for (double v : tR[iCur][k]) if (!Double.isFinite(v)) return false;
        return true;
    }

    /** Grid fields of the current state (after this the g* arrays hold it). */
    void diagnose() {
        toGrid(iCur);
    }

    // ------------------------------------------------------------------------------------------------------------
    // State I/O
    // ------------------------------------------------------------------------------------------------------------

    static final int STATE_VERSION = 1;

    void write(DataOutputStream o) throws IOException {
        o.writeInt(STATE_VERSION);
        o.writeInt(ns);
        o.writeDouble(days);
        o.writeLong(steps);
        o.writeBoolean(started);
        o.writeLong(lastDay);
        for (int t : new int[]{iOld, iCur}) {
            writeArr(o, psR[t]);
            writeArr(o, psI[t]);
            for (int k = 0; k < NLEV; k++) {
                writeArr(o, vorR[t][k]);
                writeArr(o, vorI[t][k]);
                writeArr(o, divR[t][k]);
                writeArr(o, divI[t][k]);
                writeArr(o, tR[t][k]);
                writeArr(o, tI[t][k]);
                writeArr(o, qR[t][k]);
                writeArr(o, qI[t][k]);
            }
        }
        writeArr(o, stlAnom);
        writeArr(o, hflAcc);
        o.writeInt(hflN);
    }

    void read(DataInputStream in) throws IOException {
        if (in.readInt() != STATE_VERSION) throw new IOException("GCM state version");
        if (in.readInt() != ns) throw new IOException("GCM state resolution");
        days = in.readDouble();
        steps = in.readLong();
        started = in.readBoolean();
        lastDay = in.readLong();
        iOld = 0;
        iCur = 1;
        for (int t = 0; t < 2; t++) {
            readArr(in, psR[t]);
            readArr(in, psI[t]);
            for (int k = 0; k < NLEV; k++) {
                readArr(in, vorR[t][k]);
                readArr(in, vorI[t][k]);
                readArr(in, divR[t][k]);
                readArr(in, divI[t][k]);
                readArr(in, tR[t][k]);
                readArr(in, tI[t][k]);
                readArr(in, qR[t][k]);
                readArr(in, qI[t][k]);
            }
        }
        readArr(in, stlAnom);
        readArr(in, hflAcc);
        hflN = in.readInt();
        radPending = true;
        long ld = lastDay;
        lastDay = Long.MIN_VALUE;
        refreshBoundary(true);
        lastDay = ld;
    }

    private static void writeArr(DataOutputStream o, double[] a) throws IOException {
        for (double v : a) o.writeDouble(v);
    }

    private static void readArr(DataInputStream in, double[] a) throws IOException {
        for (int i = 0; i < a.length; i++) a[i] = in.readDouble();
    }
}
