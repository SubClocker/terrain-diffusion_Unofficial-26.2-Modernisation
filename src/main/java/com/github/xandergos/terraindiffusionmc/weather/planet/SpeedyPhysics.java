package com.github.xandergos.terraindiffusionmc.weather.planet;

/**
 * The SPEEDY v41 simplified physics (Molteni 2003; Kucharski et al. 2006, 2013), ported line by line from the MIT
 * licensed SPEEDY routines (speedy_physics.f90: Fred Kucharski and Franco Molteni, 2022) with the parameter values of
 * SPEEDY v41 (INPHYS): mass-flux deep convection (CONVMF), large-scale condensation (LSCOND), diagnostic clouds (CLOUD),
 * two-band shortwave radiation (RADSW), four-band longwave radiation (RADLW, RADSET), bulk surface fluxes with a skin
 * energy balance (SUFLUX, SFLSET), and vertical diffusion with shallow convection (VDIFSC).
 *
 * <p>Units as in SPEEDY: temperature K, specific humidity g/kg, normalised surface pressure p_s/p0, fluxes W/m^2,
 * moisture fluxes g/(m^2 s) (86.4 g/(m^2 s) = 1 mm/day... i.e. 1 g/(m^2 s) = 86.4 mm/day), latent heat J/g.
 * Levels are kept in SPEEDY's order (1 = top .. NLEV = bottom): the loops below use the Fortran level index k and
 * read the Java arrays at [k-1], so every loop bound can be checked against the original.
 *
 * <p>Differences from the original, all deliberate: the daily-mean insolation uses the mod's declination
 * ({@link com.github.xandergos.terraindiffusionmc.weather.core.SunModel#declinationDeg}) instead of SPEEDY's Fourier
 * fit; the planet's radius and rotation are the planet's. Everything else (equations, constants, call order) is the
 * original's.
 */
final class SpeedyPhysics {
    // ---- physical constants (SPEEDY) ----
    static final double P0 = 1.0e5, GG = 9.81, CP = 1004.0, AKAP = 2.0 / 7.0, RD = AKAP * CP, ALHC = 2501.0,
            ALHS = 2801.0, SBC = 5.67e-8;

    // ---- convection (CONVMF) ----
    static final double PSMIN = 0.8, TRCNV = 6.0, RHBL = 0.9, RHIL = 0.7, ENTMAX = 0.5, SMF = 0.8;
    // ---- large-scale condensation (LSCOND) ----
    static final double TRLSC = 4.0, RHLSC = 0.9, DRHLSC = 0.1, RHBLSC = 0.95;
    // ---- clouds and radiation (RADCON) ----
    static final double SOLC = 342.0, RHCL1 = 0.30, RHCL2 = 1.00, QACL = 0.20, WPCL = 0.2, PMAXCL = 10.0,
            CLSMAX = 0.60, CLSMINL = 0.15, GSE_S0 = 0.25, GSE_S1 = 0.40, ALBCL = 0.43, ALBCLS = 0.50,
            EPSSW = 0.020, EPSLW = 0.05, EMISFC = 0.98, ABSDRY = 0.033, ABSAER = 0.033, ABSWV1 = 0.022,
            ABSWV2 = 15.0, ABSCL1 = 0.015, ABSCL2 = 0.15, ABLWIN = 0.3, ABLCO2 = 6.0, ABLWV1 = 0.7, ABLWV2 = 50.0,
            ABLCL1 = 12.0, ABLCL2 = 0.6;
    static final double ALBSEA = 0.07, ALBICE = 0.60, ALBSN = 0.60;
    // ---- surface fluxes (SFLCON) ----
    static final double FWIND0 = 0.95, FTEMP0 = 1.0, FHUM0 = 0.0, CDL = 2.4e-3, CDS = 1.0e-3, CHL = 1.2e-3,
            CHS = 0.9e-3, VGUST = 5.0, CTDAY = 1.0e-2, DTHETA = 3.0, FSTAB = 0.67, HDRAG = 2000.0, FHDRAG = 0.5,
            CLAMBDA = 7.0, CLAMBSN = 7.0;
    // ---- vertical diffusion (VDICON) ----
    static final double TRSHC = 6.0, TRVDI = 24.0, TRVDS = 6.0, REDSHC = 0.5, RHGRAD = 0.5, SEGRAD = 0.1;

    final int nlev, ngp, nlon, nlat;
    final double[] sig, sigl, sigh, dsig, grdsig, grdscp, wvi1, wvi2, clat, slat;
    /** sigh[k] for k = 0..nlev: half level below full level k (sigh[0] = 0 the top), as SPEEDY's SIGH(0:NLEV). */
    private final double[] entr;
    private final double[][] fband = new double[401][5];

    // boundary (per grid point)
    double[] phis0, fmask, forog, tland, tsea, swav, albL, albS, snowc;

    // ---- outputs, kept between calls (SPEEDY common blocks) ----
    final double[][] tau2[];   // [band 1..4][k][ij]
    final double[][] ttRsw, st4a1, st4a2;
    final double[] stratc1, stratc2, ssrd, ssr, tsr, slrd, slr, olr, precnv, precls, cbmf, cloudc, clstr, qcloud,
            gse, ustr, vstr, shf, evap, slru, hflL, hflS, ts, tskin, u0, v0, t0, q0, fsol, ozone, ozupp, zenit, stratz;
    final int[] itop, icltop, icnv;
    final double[][] rh, qsat, se;

    // ---- work space, kept so that a step makes no garbage; whoever takes one clears it ----
    private final double[] wRps, wQdif, wPsaz, wCloud, wF1, wF2;
    private final double[][] wDfse, wDfqa, wRlw, wU, wV, wT, wQ;

    private static double[] cleared(double[] a) {
        java.util.Arrays.fill(a, 0);
        return a;
    }

    private static double[][] cleared(double[][] a) {
        for (double[] row : a) java.util.Arrays.fill(row, 0);
        return a;
    }

    SpeedyPhysics(int nlev, double[] sigHalf, double[] latDeg, int nlon) {
        this.nlev = nlev;
        this.nlon = nlon;
        this.nlat = latDeg.length;
        this.ngp = nlon * nlat;
        sigh = sigHalf.clone();
        sig = new double[nlev];
        sigl = new double[nlev];
        dsig = new double[nlev];
        grdsig = new double[nlev];
        grdscp = new double[nlev];
        for (int k = 0; k < nlev; k++) {
            sig[k] = 0.5 * (sigh[k] + sigh[k + 1]);
            sigl[k] = Math.log(sig[k]);
            dsig[k] = sigh[k + 1] - sigh[k];
            grdsig[k] = GG / (dsig[k] * P0);
            grdscp[k] = grdsig[k] / CP;
        }
        wvi1 = new double[nlev];
        wvi2 = new double[nlev];
        for (int k = 0; k < nlev - 1; k++) {
            wvi1[k] = 1.0 / (sigl[k + 1] - sigl[k]);
            wvi2[k] = (Math.log(sigh[k + 1]) - sigl[k]) * wvi1[k];
        }
        wvi1[nlev - 1] = 0.0;
        wvi2[nlev - 1] = (Math.log(0.99) - sigl[nlev - 1]) * wvi1[nlev - 2];
        clat = new double[nlat];
        slat = new double[nlat];
        for (int j = 0; j < nlat; j++) {
            clat[j] = Math.cos(Math.toRadians(latDeg[j]));
            slat[j] = Math.sin(Math.toRadians(latDeg[j]));
        }
        // entrainment profile (up to sigma = 0.5), Fortran k = 2..nlev-1
        entr = new double[nlev + 1];
        double sentr = 0;
        for (int k = 2; k <= nlev - 1; k++) {
            entr[k] = Math.pow(Math.max(0.0, sig[k - 1] - 0.5), 2.0);
            sentr += entr[k];
        }
        sentr = ENTMAX / sentr;
        for (int k = 2; k <= nlev - 1; k++) entr[k] *= sentr;
        radset();
        tau2 = new double[5][nlev][ngp];
        ttRsw = new double[nlev][ngp];
        st4a1 = new double[nlev][ngp];
        st4a2 = new double[nlev][ngp];
        rh = new double[nlev][ngp];
        qsat = new double[nlev][ngp];
        se = new double[nlev][ngp];
        stratc1 = new double[ngp];
        stratc2 = new double[ngp];
        ssrd = new double[ngp];
        ssr = new double[ngp];
        tsr = new double[ngp];
        slrd = new double[ngp];
        slr = new double[ngp];
        olr = new double[ngp];
        precnv = new double[ngp];
        precls = new double[ngp];
        cbmf = new double[ngp];
        cloudc = new double[ngp];
        clstr = new double[ngp];
        qcloud = new double[ngp];
        gse = new double[ngp];
        ustr = new double[ngp];
        vstr = new double[ngp];
        shf = new double[ngp];
        evap = new double[ngp];
        slru = new double[ngp];
        hflL = new double[ngp];
        hflS = new double[ngp];
        ts = new double[ngp];
        tskin = new double[ngp];
        u0 = new double[ngp];
        v0 = new double[ngp];
        t0 = new double[ngp];
        q0 = new double[ngp];
        fsol = new double[ngp];
        ozone = new double[ngp];
        ozupp = new double[ngp];
        zenit = new double[ngp];
        stratz = new double[ngp];
        itop = new int[ngp];
        icltop = new int[ngp];
        icnv = new int[ngp];
        wRps = new double[ngp];
        wQdif = new double[ngp];
        wPsaz = new double[ngp];
        wCloud = new double[ngp];
        wF1 = new double[ngp];
        wF2 = new double[ngp];
        wDfse = new double[nlev][ngp];
        wDfqa = new double[nlev][ngp];
        wRlw = new double[nlev][ngp];
        wU = new double[nlev][ngp];
        wV = new double[nlev][ngp];
        wT = new double[nlev][ngp];
        wQ = new double[nlev][ngp];
    }

    /** Orographic factor for land drag (SFLSET). */
    void setOrography(double[] phi0) {
        forog = new double[ngp];
        double rhdrag = 1.0 / (GG * HDRAG);
        for (int j = 0; j < ngp; j++) forog[j] = 1.0 + FHDRAG * (1.0 - Math.exp(-Math.max(phi0[j], 0.0) * rhdrag));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Humidity (SHTORH)
    // ------------------------------------------------------------------------------------------------------------

    /** Saturation specific humidity (g/kg) at T (K) and normalised pressure p (= sig * ps/p0). */
    static double qsat(double t, double p) {
        final double e0 = 6.108e-3, c1 = 17.269, c2 = 21.875, t0 = 273.16, t1 = 35.86, t2 = 7.66;
        double q = t >= t0 ? e0 * Math.exp(c1 * (t - t0) / (t - t1)) : e0 * Math.exp(c2 * (t - t0) / (t - t2));
        return 622.0 * q / (p - 0.378 * q);
    }

    // ------------------------------------------------------------------------------------------------------------
    // The whole column physics (PHYPAR)
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Tendencies of u, v (m/s^2), T (K/s), q (g/kg/s) at every grid point from the state (ua, va, ta, qa [k][ij],
     * phi geopotential [k][ij], psg normalised surface pressure), written into the tendency arrays (overwritten).
     *
     * @param lradsw whether to recompute shortwave radiation and clouds this step (every NSTRAD steps)
     * @param tyear  fraction of the year (0 = 1 Jan 0h)
     */
    void phypar(double[][] ua, double[][] va, double[][] ta, double[][] qa, double[][] phi, double[] psg,
                boolean lradsw, double tyear, double doy,
                double[][] utend, double[][] vtend, double[][] ttend, double[][] qtend) {
        final int NL = nlev;
        // SPEEDY: negative humidity (spectral truncation, centred advection) is set to zero for the physics
        if (qpos == null) qpos = new double[NL][ngp];
        for (int k = 0; k < NL; k++) for (int j = 0; j < ngp; j++) qpos[k][j] = Math.max(qa[k][j], 0.0);
        qa = qpos;
        double[] rps = cleared(wRps);
        for (int j = 0; j < ngp; j++) rps[j] = 1.0 / psg[j];
        // 1. thermodynamic variables
        for (int k = 1; k <= NL; k++) {
            double[] t = ta[k - 1], q = qa[k - 1], p = phi[k - 1], s = se[k - 1], r = rh[k - 1], qs = qsat[k - 1];
            for (int j = 0; j < ngp; j++) {
                s[j] = CP * t[j] + p[j];
                qs[j] = qsat(t[j], sig[k - 1] * psg[j]);
                r[j] = q[j] / qs[j];
            }
        }
        for (int k = 0; k < NL; k++) {
            java.util.Arrays.fill(utend[k], 0);
            java.util.Arrays.fill(vtend[k], 0);
            java.util.Arrays.fill(ttend[k], 0);
            java.util.Arrays.fill(qtend[k], 0);
        }
        double[][] dfse = cleared(wDfse), dfqa = cleared(wDfqa);
        // 2. precipitation: deep convection
        convmf(psg, qa, dfse, dfqa);
        for (int k = 2; k <= NL; k++)
            for (int j = 0; j < ngp; j++) {
                ttend[k - 1][j] += dfse[k - 1][j] * rps[j] * grdscp[k - 1];
                qtend[k - 1][j] += dfqa[k - 1][j] * rps[j] * grdsig[k - 1];
            }
        for (int j = 0; j < ngp; j++) icnv[j] = NL - itop[j];
        // large-scale condensation (dfse/dfqa reused as dtlsc/dqlsc, already in K/s and g/kg/s)
        lscond(psg, qa, dfse, dfqa);
        for (int k = 2; k <= NL; k++)
            for (int j = 0; j < ngp; j++) {
                ttend[k - 1][j] += dfse[k - 1][j];
                qtend[k - 1][j] += dfqa[k - 1][j];
            }
        // 3. radiation and surface fluxes
        if (lradsw) {
            for (int j = 0; j < ngp; j++) {
                gse[j] = (se[NL - 2][j] - se[NL - 1][j]) / (phi[NL - 2][j] - phi[NL - 1][j]);
            }
            solOz(tyear, doy);
            cloud(qa);
            double[] albsfc = new double[ngp];
            for (int j = 0; j < ngp; j++) albsfc[j] = albS[j] + fmask[j] * (albL[j] - albS[j]);
            radsw(psg, qa, albsfc);
            for (int k = 1; k <= NL; k++)
                for (int j = 0; j < ngp; j++) ttRsw[k - 1][j] *= rps[j] * grdscp[k - 1];
        }
        double[][] ttRlw = cleared(wRlw);
        radlw(-1, ta, null, ttRlw);
        suflux(psg, ua, va, ta, qa, phi);
        radlw(1, ta, ts, ttRlw);
        for (int k = 1; k <= NL; k++)
            for (int j = 0; j < ngp; j++) {
                ttend[k - 1][j] += ttRsw[k - 1][j] + ttRlw[k - 1][j] * rps[j] * grdscp[k - 1];
            }
        // 4. PBL interactions with the lower troposphere: vertical diffusion and shallow convection
        double[][] ut = cleared(wU), vt = cleared(wV), tt = cleared(wT), qt = cleared(wQ);
        vdifsc(ua, va, qa, phi, ut, vt, tt, qt);
        for (int j = 0; j < ngp; j++) {
            ut[NL - 1][j] += ustr[j] * rps[j] * grdsig[NL - 1];
            vt[NL - 1][j] += vstr[j] * rps[j] * grdsig[NL - 1];
            tt[NL - 1][j] += shf[j] * rps[j] * grdscp[NL - 1];
            qt[NL - 1][j] += evap[j] * rps[j] * grdsig[NL - 1];
        }
        for (int k = 0; k < NL; k++)
            for (int j = 0; j < ngp; j++) {
                utend[k][j] += ut[k][j];
                vtend[k][j] += vt[k][j];
                ttend[k][j] += tt[k][j];
                qtend[k][j] += qt[k][j];
            }
    }

    // ------------------------------------------------------------------------------------------------------------
    // CONVMF: mass-flux convection
    // ------------------------------------------------------------------------------------------------------------

    private void convmf(double[] psa, double[][] qa, double[][] dfse, double[][] dfqa) {
        final int nlev = this.nlev, nl1 = nlev - 1, nlp = nlev + 1;
        final double fqmax = 5.0;
        double fm0 = P0 * dsig[nlev - 1] / (GG * TRCNV * 3600.0);
        double rdps = 2.0 / (1.0 - PSMIN);
        double rlhc = 1.0 / ALHC;
        double[] qdif = cleared(wQdif);
        for (int k = 0; k < nlev; k++) {
            java.util.Arrays.fill(dfse[k], 0);
            java.util.Arrays.fill(dfqa[k], 0);
        }
        java.util.Arrays.fill(cbmf, 0);
        java.util.Arrays.fill(precnv, 0);
        double[] mss = new double[nlev + 1];
        for (int j = 0; j < ngp; j++) {
            itop[j] = nlp;
            if (psa[j] <= PSMIN) continue;
            for (int k = 2; k <= nlev; k++) mss[k] = se[k - 1][j] + ALHC * qsat[k - 1][j];
            double mse0 = se[nlev - 1][j] + ALHC * qa[nlev - 1][j];
            double mse1 = se[nl1 - 1][j] + ALHC * qa[nl1 - 1][j];
            mse1 = Math.min(mse0, mse1);
            double mss0 = Math.max(mse0, mss[nlev]);
            int ktop1 = nlev, ktop2 = nlev;
            double msthr = 0;
            for (int k = nlev - 3; k >= 3; k--) {
                double mss2 = mss[k] + wvi2[k - 1] * (mss[k + 1] - mss[k]);
                if (mss0 > mss2) ktop1 = k;
                if (mse1 > mss2) {
                    ktop2 = k;
                    msthr = mss2;
                }
            }
            if (ktop1 < nlev) {
                double qthr0 = RHBL * qsat[nlev - 1][j];
                double qthr1 = RHBL * qsat[nl1 - 1][j];
                boolean lqthr = qa[nlev - 1][j] > qthr0 && qa[nl1 - 1][j] > qthr1;
                if (ktop2 < nlev) {
                    itop[j] = ktop1;
                    qdif[j] = Math.max(qa[nlev - 1][j] - qthr0, (mse0 - msthr) * rlhc);
                } else if (lqthr) {
                    itop[j] = ktop1;
                    qdif[j] = qa[nlev - 1][j] - qthr0;
                }
            }
        }
        for (int j = 0; j < ngp; j++) {
            if (itop[j] == nlp) continue;
            int k = nlev, k1 = k - 1;
            double qmax = Math.max(1.01 * qa[k - 1][j], qsat[k - 1][j]);
            double sb = se[k1 - 1][j] + wvi2[k1 - 1] * (se[k - 1][j] - se[k1 - 1][j]);
            double qb = qa[k1 - 1][j] + wvi2[k1 - 1] * (qa[k - 1][j] - qa[k1 - 1][j]);
            qb = Math.min(qb, qa[k - 1][j]);
            double fpsa = psa[j] * Math.min(1.0, (psa[j] - PSMIN) * rdps);
            double fmass = fm0 * fpsa * Math.min(fqmax, qdif[j] / (qmax - qb));
            cbmf[j] = fmass;
            double fus = fmass * se[k - 1][j];
            double fuq = fmass * qmax;
            double fds = fmass * sb;
            double fdq = fmass * qb;
            dfse[k - 1][j] = fds - fus;
            dfqa[k - 1][j] = fdq - fuq;
            for (k = nlev - 1; k >= itop[j] + 1; k--) {
                k1 = k - 1;
                dfse[k - 1][j] = fus - fds;
                dfqa[k - 1][j] = fuq - fdq;
                double enmass = entr[k] * psa[j] * cbmf[j];
                fmass += enmass;
                fus += enmass * se[k - 1][j];
                fuq += enmass * qa[k - 1][j];
                sb = se[k1 - 1][j] + wvi2[k1 - 1] * (se[k - 1][j] - se[k1 - 1][j]);
                qb = qa[k1 - 1][j] + wvi2[k1 - 1] * (qa[k - 1][j] - qa[k1 - 1][j]);
                fds = fmass * sb;
                fdq = fmass * qb;
                dfse[k - 1][j] += fds - fus;
                dfqa[k - 1][j] += fdq - fuq;
                double delq = RHIL * qsat[k - 1][j] - qa[k - 1][j];
                if (delq > 0.0) {
                    double fsq = SMF * cbmf[j] * delq;
                    dfqa[k - 1][j] += fsq;
                    dfqa[nlev - 1][j] -= fsq;
                }
            }
            k = itop[j];
            double qsatb = qsat[k - 1][j] + wvi2[k - 1] * (qsat[k][j] - qsat[k - 1][j]);
            precnv[j] = Math.max(fuq - fmass * qsatb, 0.0);
            dfse[k - 1][j] = fus - fds + ALHC * precnv[j];
            dfqa[k - 1][j] = fuq - fdq - precnv[j];
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // LSCOND: large-scale condensation
    // ------------------------------------------------------------------------------------------------------------

    private void lscond(double[] psa, double[][] qa, double[][] dtlsc, double[][] dqlsc) {
        final int nlev = this.nlev;
        final double qsmax = 10.0;
        double rtlsc = 1.0 / (TRLSC * 3600.0), tfact = ALHC / CP, prg = P0 / GG;
        java.util.Arrays.fill(precls, 0);
        java.util.Arrays.fill(dtlsc[0], 0);
        java.util.Arrays.fill(dqlsc[0], 0);
        for (int k = 2; k <= nlev; k++) {
            double sig2 = sig[k - 1] * sig[k - 1];
            double rhref = RHLSC + DRHLSC * (sig2 - 1.0);
            if (k == nlev) rhref = Math.max(rhref, RHBLSC);
            double dqmax = qsmax * sig2 * rtlsc;
            double[] dq = dqlsc[k - 1], dt = dtlsc[k - 1], q = qa[k - 1], qs = qsat[k - 1];
            for (int j = 0; j < ngp; j++) {
                double dqa = rhref * qs[j] - q[j];
                if (dqa < 0.0) {
                    itop[j] = Math.min(k, itop[j]);
                    dq[j] = dqa * rtlsc;
                    dt[j] = tfact * Math.min(-dq[j], dqmax * psa[j] * psa[j]);
                } else {
                    dq[j] = 0.0;
                    dt[j] = 0.0;
                }
            }
        }
        for (int k = 2; k <= nlev; k++) {
            double pfact = dsig[k - 1] * prg;
            for (int j = 0; j < ngp; j++) precls[j] -= pfact * dqlsc[k - 1][j];
        }
        for (int j = 0; j < ngp; j++) precls[j] *= psa[j];
    }

    // ------------------------------------------------------------------------------------------------------------
    // SOL_OZ, SOLAR: daily-mean insolation and ozone absorption
    // ------------------------------------------------------------------------------------------------------------

    private void solOz(double tyear, double doy) {
        double alpha = 4.0 * Math.asin(1.0) * (tyear + 10.0 / 365.0);
        double coz1 = Math.max(0.0, Math.cos(alpha)), coz2 = 1.8, azen = 1.0;
        int nzen = 2;
        double rzen = -Math.cos(alpha) * 23.45 * Math.asin(1.0) / 90.0;
        double czen = Math.cos(rzen), szen = Math.sin(rzen);
        double fs0 = 6.0;
        double[] topsr = solar(tyear, doy, 4.0 * SOLC);
        for (int jl = 0; jl < nlat; jl++) {
            double flat2 = 1.5 * slat[jl] * slat[jl] - 0.5;
            double fs = topsr[jl];
            double oz = 0.4 * EPSSW * (1.0 + coz1 * slat[jl] + coz2 * flat2);
            double zn = 1.0 + azen * Math.pow(1.0 - (clat[jl] * czen + slat[jl] * szen), nzen);
            double ou = fs * 0.5 * EPSSW * zn, ol = fs * oz * zn, st = Math.max(fs0 - fs, 0.0);
            for (int i = 0; i < nlon; i++) {
                int j = jl * nlon + i;
                fsol[j] = fs;
                ozupp[j] = ou;
                ozone[j] = ol;
                zenit[j] = zn;
                stratz[j] = st;
            }
        }
    }

    /**
     * Daily-average flux of solar radiation at the top (Hartmann 1994), as SPEEDY's SOLAR: the declination is the
     * mod's sun ({@link com.github.xandergos.terraindiffusionmc.weather.core.SunModel}), the Earth-Sun distance factor
     * SPEEDY's Fourier fit.
     */
    private double[] solar(double tyear, double doy, double csol) {
        double pigr = 2.0 * Math.asin(1.0);
        double alpha = 2.0 * pigr * tyear;
        double ca1 = Math.cos(alpha), sa1 = Math.sin(alpha);
        double ca2 = ca1 * ca1 - sa1 * sa1, sa2 = 2.0 * sa1 * ca1;
        double decl = Math.toRadians(com.github.xandergos.terraindiffusionmc.weather.core.SunModel.declinationDeg(doy));
        double fdis = 1.000110 + 0.034221 * ca1 + 0.001280 * sa1 + 0.000719 * ca2 + 0.000077 * sa2;
        double cdecl = Math.cos(decl), sdecl = Math.sin(decl), tdecl = sdecl / cdecl;
        double csolp = csol / pigr;
        double[] topsr = new double[nlat];
        for (int j = 0; j < nlat; j++) {
            double ch0 = Math.min(1.0, Math.max(-1.0, -tdecl * slat[j] / clat[j]));
            double h0 = Math.acos(ch0), sh0 = Math.sin(h0);
            topsr[j] = csolp * fdis * (h0 * slat[j] * sdecl + sh0 * clat[j] * cdecl);
        }
        return topsr;
    }

    // ------------------------------------------------------------------------------------------------------------
    // CLOUD
    // ------------------------------------------------------------------------------------------------------------

    private void cloud(double[][] qa) {
        final int nlev = this.nlev, nl1 = nlev - 1, nlp = nlev + 1;
        double rrcl = 1.0 / (RHCL2 - RHCL1);
        for (int j = 0; j < ngp; j++) {
            if (rh[nl1 - 1][j] > RHCL1) {
                cloudc[j] = rh[nl1 - 1][j] - RHCL1;
                icltop[j] = nl1;
            } else {
                cloudc[j] = 0.0;
                icltop[j] = nlp;
            }
        }
        for (int k = 3; k <= nlev - 2; k++)
            for (int j = 0; j < ngp; j++) {
                double drh = rh[k - 1][j] - RHCL1;
                if (drh > cloudc[j] && qa[k - 1][j] > QACL) {
                    cloudc[j] = drh;
                    icltop[j] = k;
                }
            }
        for (int j = 0; j < ngp; j++) {
            double pr1 = Math.min(PMAXCL, 86.4 * (precnv[j] + precls[j]));
            cloudc[j] = Math.min(1.0, WPCL * Math.sqrt(pr1) + Math.pow(Math.min(1.0, cloudc[j] * rrcl), 2.0));
            icltop[j] = Math.min(itop[j], icltop[j]);
            qcloud[j] = qa[nl1 - 1][j];
        }
        double clfact = 1.2, rgse = 1.0 / (GSE_S1 - GSE_S0);
        for (int j = 0; j < ngp; j++) {
            double fstab = Math.max(0.0, Math.min(1.0, rgse * (gse[j] - GSE_S0)));
            clstr[j] = fstab * Math.max(CLSMAX - clfact * cloudc[j], 0.0);
            double clstrl = Math.max(clstr[j], CLSMINL) * rh[nlev - 1][j];
            clstr[j] = clstr[j] + fmask[j] * (clstrl - clstr[j]);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // RADSW (and the LW transmissivities it initialises)
    // ------------------------------------------------------------------------------------------------------------

    private void radsw(double[] psa, double[][] qa, double[] albsfc) {
        final int nlev = this.nlev, nl1 = nlev - 1;
        double fband2 = 0.05, fband1 = 1.0 - fband2;
        double[][] t1 = tau2[1], t2 = tau2[2], t3 = tau2[3], t4 = tau2[4];
        for (int k = 0; k < nlev; k++) {
            java.util.Arrays.fill(t1[k], 0);
            java.util.Arrays.fill(t2[k], 0);
            java.util.Arrays.fill(t3[k], 0);
            java.util.Arrays.fill(t4[k], 0);
        }
        for (int j = 0; j < ngp; j++) {
            if (icltop[j] <= nlev) t3[icltop[j] - 1][j] = ALBCL * cloudc[j];
            t3[nlev - 1][j] = ALBCLS * clstr[j];
        }
        double[] psaz = cleared(wPsaz), acloud = cleared(wCloud);
        for (int j = 0; j < ngp; j++) {
            psaz[j] = psa[j] * zenit[j];
            acloud[j] = cloudc[j] * Math.min(ABSCL1 * qcloud[j], ABSCL2);
        }
        for (int j = 0; j < ngp; j++) t1[0][j] = Math.exp(-psaz[j] * dsig[0] * ABSDRY);
        for (int k = 2; k <= nl1; k++) {
            double abs1 = ABSDRY + ABSAER * sig[k - 1] * sig[k - 1];
            for (int j = 0; j < ngp; j++) {
                double deltap = psaz[j] * dsig[k - 1];
                if (k >= icltop[j]) t1[k - 1][j] = Math.exp(-deltap * (abs1 + ABSWV1 * qa[k - 1][j] + acloud[j]));
                else t1[k - 1][j] = Math.exp(-deltap * (abs1 + ABSWV1 * qa[k - 1][j]));
            }
        }
        double abs1 = ABSDRY + ABSAER * sig[nlev - 1] * sig[nlev - 1];
        for (int j = 0; j < ngp; j++) {
            double deltap = psaz[j] * dsig[nlev - 1];
            t1[nlev - 1][j] = Math.exp(-deltap * (abs1 + ABSWV1 * qa[nlev - 1][j]));
        }
        for (int k = 2; k <= nlev; k++)
            for (int j = 0; j < ngp; j++) t2[k - 1][j] = Math.exp(-psaz[j] * dsig[k - 1] * ABSWV2 * qa[k - 1][j]);
        // 3. downward flux
        double[] f1 = cleared(wF1), f2 = cleared(wF2);
        double[][] tt = ttRsw;
        for (int j = 0; j < ngp; j++) {
            tsr[j] = fsol[j];
            f1[j] = fsol[j] * fband1;
            f2[j] = fsol[j] * fband2;
        }
        for (int j = 0; j < ngp; j++) {   // k = 1
            tt[0][j] = f1[j];
            f1[j] = t1[0][j] * (f1[j] - ozupp[j] * psa[j]);
            tt[0][j] -= f1[j];
        }
        for (int j = 0; j < ngp; j++) {   // k = 2
            tt[1][j] = f1[j];
            f1[j] = t1[1][j] * (f1[j] - ozone[j] * psa[j]);
            tt[1][j] -= f1[j];
        }
        for (int k = 3; k <= nlev; k++)
            for (int j = 0; j < ngp; j++) {
                t3[k - 1][j] = f1[j] * t3[k - 1][j];
                f1[j] -= t3[k - 1][j];
                tt[k - 1][j] = f1[j];
                f1[j] = t1[k - 1][j] * f1[j];
                tt[k - 1][j] -= f1[j];
            }
        for (int k = 2; k <= nlev; k++)
            for (int j = 0; j < ngp; j++) {
                tt[k - 1][j] += f2[j];
                f2[j] = t2[k - 1][j] * f2[j];
                tt[k - 1][j] -= f2[j];
            }
        // 4. upward flux
        for (int j = 0; j < ngp; j++) {
            ssrd[j] = f1[j] + f2[j];
            f1[j] = f1[j] * albsfc[j];
            ssr[j] = ssrd[j] - f1[j];
        }
        for (int k = nlev; k >= 1; k--)
            for (int j = 0; j < ngp; j++) {
                tt[k - 1][j] += f1[j];
                f1[j] = t1[k - 1][j] * f1[j];
                tt[k - 1][j] -= f1[j];
                f1[j] += t3[k - 1][j];
            }
        for (int j = 0; j < ngp; j++) tsr[j] -= f1[j];
        // 5. longwave transmissivities
        for (int j = 0; j < ngp; j++) {
            double deltap = psa[j] * dsig[0];
            t1[0][j] = Math.exp(-deltap * ABLWIN);
            t2[0][j] = Math.exp(-deltap * ABLCO2);
            t3[0][j] = 1.0;
            t4[0][j] = 1.0;
        }
        for (int k : new int[]{2, nlev})
            for (int j = 0; j < ngp; j++) {
                double deltap = psa[j] * dsig[k - 1];
                t1[k - 1][j] = Math.exp(-deltap * ABLWIN);
                t2[k - 1][j] = Math.exp(-deltap * ABLCO2);
                t3[k - 1][j] = Math.exp(-deltap * ABLWV1 * qa[k - 1][j]);
                t4[k - 1][j] = Math.exp(-deltap * ABLWV2 * qa[k - 1][j]);
            }
        for (int j = 0; j < ngp; j++) acloud[j] = cloudc[j] * ABLCL2;
        for (int k = 3; k <= nl1; k++)
            for (int j = 0; j < ngp; j++) {
                double deltap = psa[j] * dsig[k - 1];
                double acloud1 = k < icltop[j] ? acloud[j] : ABLCL1 * cloudc[j];
                t1[k - 1][j] = Math.exp(-deltap * (ABLWIN + acloud1));
                t2[k - 1][j] = Math.exp(-deltap * ABLCO2);
                t3[k - 1][j] = Math.exp(-deltap * Math.max(ABLWV1 * qa[k - 1][j], acloud[j]));
                t4[k - 1][j] = Math.exp(-deltap * Math.max(ABLWV2 * qa[k - 1][j], acloud[j]));
            }
        double eps1 = EPSLW / (dsig[0] + dsig[1]);
        for (int j = 0; j < ngp; j++) {
            stratc1[j] = stratz[j] * psa[j];
            stratc2[j] = eps1 * psa[j];
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // RADSET, RADLW
    // ------------------------------------------------------------------------------------------------------------

    private void radset() {
        double eps1 = 1.0 - EPSLW;
        for (int jt = 200; jt <= 320; jt++) {
            fband[jt][2] = (0.148 - 3.0e-6 * (jt - 247) * (jt - 247)) * eps1;
            fband[jt][3] = (0.356 - 5.2e-6 * (jt - 282) * (jt - 282)) * eps1;
            fband[jt][4] = (0.314 + 1.0e-5 * (jt - 315) * (jt - 315)) * eps1;
            fband[jt][1] = eps1 - (fband[jt][2] + fband[jt][3] + fband[jt][4]);
        }
        for (int jb = 1; jb <= 4; jb++) {
            for (int jt = 100; jt <= 199; jt++) fband[jt][jb] = fband[200][jb];
            for (int jt = 321; jt <= 400; jt++) fband[jt][jb] = fband[320][jb];
        }
    }

    private double fb(double t, int jb) {
        int it = (int) Math.round(t);
        return fband[Math.max(100, Math.min(400, it))][jb];
    }

    private final double[][] lwflux = new double[5][];
    private double[][] qpos;

    /** imode -1: downward fluxes (slrd, dfabs); +1: upward from the surface emission slru (from SUFLUX). */
    private void radlw(int imode, double[][] ta, double[] tsfc, double[][] dfabs) {
        final int nlev = this.nlev, nl1 = nlev - 1, nband = 4;
        double refsfc = 1.0 - EMISFC;
        for (int jb = 1; jb <= 4; jb++) if (lwflux[jb] == null) lwflux[jb] = new double[ngp];
        if (imode == -1) {
            // 1. blackbody emission from atmospheric levels
            for (int k = 1; k <= nl1; k++)
                for (int j = 0; j < ngp; j++)
                    st4a1[k - 1][j] = ta[k - 1][j] + wvi2[k - 1] * (ta[k][j] - ta[k - 1][j]);
            for (int j = 0; j < ngp; j++) {
                st4a2[0][j] = 0.75 * ta[0][j] + 0.25 * st4a1[0][j];
                st4a2[1][j] = 0.50 * ta[1][j] + 0.25 * (st4a1[0][j] + st4a1[1][j]);
            }
            double anis = 1.0, anish = 0.5 * anis;
            for (int k = 3; k <= nl1; k++)
                for (int j = 0; j < ngp; j++)
                    st4a2[k - 1][j] = anish * Math.max(st4a1[k - 1][j] - st4a1[k - 2][j], 0.0);
            for (int j = 0; j < ngp; j++)
                st4a2[nlev - 1][j] = anis * Math.max(ta[nlev - 1][j] - st4a1[nl1 - 1][j], 0.0);
            for (int k = 1; k <= 2; k++)
                for (int j = 0; j < ngp; j++) {
                    double t = st4a2[k - 1][j];
                    st4a1[k - 1][j] = SBC * t * t * t * t;
                    st4a2[k - 1][j] = 0.0;
                }
            for (int k = 3; k <= nlev; k++)
                for (int j = 0; j < ngp; j++) {
                    double t = ta[k - 1][j], st3a = SBC * t * t * t;
                    st4a1[k - 1][j] = st3a * t;
                    st4a2[k - 1][j] = 4.0 * st3a * st4a2[k - 1][j];
                }
            // 2. initialisation
            java.util.Arrays.fill(slrd, 0);
            for (int k = 0; k < nlev; k++) java.util.Arrays.fill(dfabs[k], 0);
            // 3. downward
            for (int jb = 1; jb <= 2; jb++)
                for (int j = 0; j < ngp; j++) {
                    double emis = 1.0 - tau2[jb][0][j];
                    double brad = fb(ta[0][j], jb) * (st4a1[0][j] + emis * st4a2[0][j]);
                    lwflux[jb][j] = emis * brad;
                    dfabs[0][j] -= lwflux[jb][j];
                }
            for (int jb = 3; jb <= nband; jb++) java.util.Arrays.fill(lwflux[jb], 0);
            for (int jb = 1; jb <= nband; jb++)
                for (int k = 2; k <= nlev; k++)
                    for (int j = 0; j < ngp; j++) {
                        double emis = 1.0 - tau2[jb][k - 1][j];
                        double brad = fb(ta[k - 1][j], jb) * (st4a1[k - 1][j] + emis * st4a2[k - 1][j]);
                        dfabs[k - 1][j] += lwflux[jb][j];
                        lwflux[jb][j] = tau2[jb][k - 1][j] * lwflux[jb][j] + emis * brad;
                        dfabs[k - 1][j] -= lwflux[jb][j];
                    }
            for (int jb = 1; jb <= nband; jb++)
                for (int j = 0; j < ngp; j++) slrd[j] += EMISFC * lwflux[jb][j];
            double eps1 = EPSLW * EMISFC;
            for (int j = 0; j < ngp; j++) {
                double corlw = eps1 * st4a1[nlev - 1][j];
                dfabs[nlev - 1][j] -= corlw;
                slrd[j] += corlw;
            }
            return;
        }
        // upward (IMODE = 1): fsfcu = slru (blended surface emission from SUFLUX)
        for (int j = 0; j < ngp; j++) slr[j] = slru[j] - slrd[j];
        for (int jb = 1; jb <= nband; jb++)
            for (int j = 0; j < ngp; j++) lwflux[jb][j] = fb(tsfc[j], jb) * slru[j] + refsfc * lwflux[jb][j];
        for (int j = 0; j < ngp; j++) dfabs[nlev - 1][j] += EPSLW * slru[j];
        for (int jb = 1; jb <= nband; jb++)
            for (int k = nlev; k >= 2; k--)
                for (int j = 0; j < ngp; j++) {
                    double emis = 1.0 - tau2[jb][k - 1][j];
                    double brad = fb(ta[k - 1][j], jb) * (st4a1[k - 1][j] - emis * st4a2[k - 1][j]);
                    dfabs[k - 1][j] += lwflux[jb][j];
                    lwflux[jb][j] = tau2[jb][k - 1][j] * lwflux[jb][j] + emis * brad;
                    dfabs[k - 1][j] -= lwflux[jb][j];
                }
        for (int jb = 1; jb <= 2; jb++)
            for (int j = 0; j < ngp; j++) {
                double emis = 1.0 - tau2[jb][0][j];
                double brad = fb(ta[0][j], jb) * (st4a1[0][j] - emis * st4a2[0][j]);
                dfabs[0][j] += lwflux[jb][j];
                lwflux[jb][j] = tau2[jb][0][j] * lwflux[jb][j] + emis * brad;
                dfabs[0][j] -= lwflux[jb][j];
            }
        for (int j = 0; j < ngp; j++) {
            double corlw1 = dsig[0] * stratc2[j] * st4a1[0][j] + stratc1[j];
            double corlw2 = dsig[1] * stratc2[j] * st4a1[1][j];
            dfabs[0][j] -= corlw1;
            dfabs[1][j] -= corlw2;
            olr[j] = corlw1 + corlw2;
        }
        for (int jb = 1; jb <= nband; jb++) for (int j = 0; j < ngp; j++) olr[j] += lwflux[jb][j];
    }

    // ------------------------------------------------------------------------------------------------------------
    // SUFLUX: surface fluxes and skin temperature (land + sea, LFLUXLAND = true)
    // ------------------------------------------------------------------------------------------------------------

    private void suflux(double[] psa, double[][] ua, double[][] va, double[][] ta, double[][] qa, double[][] phi) {
        final int nlev = this.nlev, nl1 = nlev - 1;
        double esbc = EMISFC * SBC, esbc4 = 4.0 * esbc, ghum0 = 1.0 - FHUM0, dlambda = CLAMBSN - CLAMBDA;
        double gtemp0 = 1.0 - FTEMP0, rcp = 1.0 / CP, rdphi0 = -1.0 / (RD * 288.0 * sigl[nlev - 1]);
        double prd = P0 / RD, vg2 = VGUST * VGUST;
        double rdth = FSTAB / DTHETA, astab = 0.5;   // LSCASYM
        double chlcp = CHL * CP, chscp = CHS * CP;
        for (int j = 0; j < ngp; j++) {
            int jl = j / nlon;
            double u = ua[nlev - 1][j], v = va[nlev - 1][j], tn = ta[nlev - 1][j], tn1 = ta[nl1 - 1][j];
            // 1. extrapolation to the surface
            u0[j] = FWIND0 * u;
            v0[j] = FWIND0 * v;
            double dt1 = wvi2[nlev - 1] * (tn - tn1);
            double t11 = tn + dt1;                               // land
            double t12 = t11 + phis0[j] * dt1 * rdphi0;          // sea
            double t22 = tn + rcp * phi[nlev - 1][j];
            double t21 = t22 - rcp * phis0[j];
            if (tn > tn1) {
                t11 = FTEMP0 * t11 + gtemp0 * t21;
                t12 = FTEMP0 * t12 + gtemp0 * t22;
            } else {
                t11 = tn;
                t12 = tn;
            }
            double denvvs0 = (prd * psa[j] / (t12 + fmask[j] * (t11 - t12))) * Math.sqrt(u0[j] * u0[j] + v0[j] * v0[j] + vg2);
            // 2. land fluxes with the prescribed skin temperature
            double sqclat = Math.sqrt(clat[jl]);
            double tsk = tland[j] + CTDAY * sqclat * ssrd[j] * (1.0 - albL[j]) * psa[j];
            double dthl = tsk > t21 ? Math.min(DTHETA, tsk - t21) : Math.max(-DTHETA, astab * (tsk - t21));
            double denvvs1 = denvvs0 * (1.0 + dthl * rdth);
            double cdldv = CDL * denvvs0 * forog[j];
            double ustrL = -cdldv * u, vstrL = -cdldv * v;
            double shfL = chlcp * denvvs1 * (tsk - t11);
            double q1L = qa[nlev - 1][j];   // FHUM0 = 0
            double qsat0 = qsat(tsk, psa[j]);
            double evapL = CHL * denvvs1 * Math.max(0.0, swav[j] * qsat0 - q1L);
            // 3. land energy balance and skin temperature
            double tsk3 = tsk * tsk * tsk;
            double dslr = esbc4 * tsk3;
            double slruL = esbc * tsk3 * tsk;
            double hfl = ssrd[j] * (1.0 - albL[j]) + slrd[j] - (slruL + shfL + ALHC * evapL);
            double clamb = CLAMBDA + snowc[j] * dlambda;
            hfl -= clamb * (tsk - tland[j]);
            double qsat1 = qsat(tsk + 1.0, psa[j]);
            double dq = evapL > 0 ? swav[j] * (qsat1 - qsat0) : 0.0;
            double dhfdt = clamb + dslr + CHL * denvvs1 * (CP + ALHC * dq);
            double dtskin = hfl / dhfdt;
            tsk += dtskin;
            shfL += chlcp * denvvs1 * dtskin;
            evapL += CHL * denvvs1 * dq * dtskin;
            slruL += dslr * dtskin;
            hflL[j] = clamb * (tsk - tland[j]);
            // 4. sea fluxes
            double tse = tsea[j];
            double dths = tse > t22 ? Math.min(DTHETA, tse - t22) : Math.max(-DTHETA, astab * (tse - t22));
            double denvvs2 = denvvs0 * (1.0 + dths * rdth);
            double q1S = qa[nlev - 1][j];
            double cdsdv = CDS * denvvs2;
            double ustrS = -cdsdv * u, vstrS = -cdsdv * v;
            double shfS = chscp * denvvs2 * (tse - t12);
            double evapS = CHS * denvvs2 * (qsat(tse, psa[j]) - q1S);
            double slruS = esbc * tse * tse * tse * tse;
            hflS[j] = ssrd[j] * (1.0 - albS[j]) + slrd[j] - (slruS + shfS + ALHC * evapS);
            // weighted means
            double fm = fmask[j];
            ustr[j] = ustrS + fm * (ustrL - ustrS);
            vstr[j] = vstrS + fm * (vstrL - vstrS);
            shf[j] = shfS + fm * (shfL - shfS);
            evap[j] = evapS + fm * (evapL - evapS);
            slru[j] = slruS + fm * (slruL - slruS);
            ts[j] = tse + fm * (tland[j] - tse);
            tskin[j] = tse + fm * (tsk - tse);
            t0[j] = t12 + fm * (t11 - t12);
            q0[j] = q1S + fm * (q1L - q1S);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // VDIFSC
    // ------------------------------------------------------------------------------------------------------------

    private void vdifsc(double[][] ua, double[][] va, double[][] qa, double[][] phi,
                        double[][] utenvd, double[][] vtenvd, double[][] ttenvd, double[][] qtenvd) {
        final int nlev = this.nlev, nl1 = nlev - 1;
        // SIGH(K) of SPEEDY (half level below full level K) = sigh[K]
        double cshc = dsig[nlev - 1] / 3600.0;
        double cvdi = (sigh[nl1] - sigh[1]) / ((nl1 - 1) * 3600.0);
        double fshcq = cshc / TRSHC, fshcse = cshc / (TRSHC * CP);
        double fvdiq = cvdi / TRVDI, fvdise = cvdi / (TRVDS * CP);
        double[] rsig = new double[nlev + 1], rsig1 = new double[nlev + 1];
        for (int k = 1; k <= nl1; k++) {
            rsig[k] = 1.0 / dsig[k - 1];
            rsig1[k] = 1.0 / (1.0 - sigh[k]);
        }
        rsig[nlev] = 1.0 / dsig[nlev - 1];
        // 2. shallow convection
        double drh0 = RHGRAD * (sig[nlev - 1] - sig[nl1 - 1]);
        double fvdiq2 = fvdiq * sigh[nl1];
        for (int j = 0; j < ngp; j++) {
            double dmse = (se[nlev - 1][j] - se[nl1 - 1][j]) + ALHC * (qa[nlev - 1][j] - qsat[nl1 - 1][j]);
            double drh = rh[nlev - 1][j] - rh[nl1 - 1][j];
            double fcnv = 1.0;
            if (dmse >= 0.0) {
                if (icnv[j] > 0) fcnv = REDSHC;
                double fluxse = fcnv * fshcse * dmse;
                ttenvd[nl1 - 1][j] = fluxse * rsig[nl1];
                ttenvd[nlev - 1][j] = -fluxse * rsig[nlev];
                if (drh >= 0.0) {
                    double fluxq = fcnv * fshcq * qsat[nlev - 1][j] * drh;
                    qtenvd[nl1 - 1][j] = fluxq * rsig[nl1];
                    qtenvd[nlev - 1][j] = -fluxq * rsig[nlev];
                }
            } else if (drh >= drh0) {
                double fluxq = fvdiq2 * qsat[nl1 - 1][j] * drh;
                qtenvd[nl1 - 1][j] = fluxq * rsig[nl1];
                qtenvd[nlev - 1][j] = -fluxq * rsig[nlev];
            }
        }
        // 3. vertical diffusion of moisture above the PBL
        for (int k = 3; k <= nlev - 2; k++) {
            if (sigh[k] > 0.5) {
                double drh0k = RHGRAD * (sig[k] - sig[k - 1]);
                double fvdiq2k = fvdiq * sigh[k];
                for (int j = 0; j < ngp; j++) {
                    double drh = rh[k][j] - rh[k - 1][j];
                    if (drh >= drh0k) {
                        double fluxq = fvdiq2k * qsat[k - 1][j] * drh;
                        qtenvd[k - 1][j] += fluxq * rsig[k];
                        qtenvd[k][j] -= fluxq * rsig[k + 1];
                    }
                }
            }
        }
        // 4. damping of super-adiabatic lapse rate
        for (int k = 1; k <= nl1; k++)
            for (int j = 0; j < ngp; j++) {
                double se0 = se[k][j] + SEGRAD * (phi[k - 1][j] - phi[k][j]);
                if (se[k - 1][j] < se0) {
                    double fluxse = fvdise * (se0 - se[k - 1][j]);
                    ttenvd[k - 1][j] += fluxse * rsig[k];
                    for (int k1 = k + 1; k1 <= nlev; k1++) ttenvd[k1 - 1][j] -= fluxse * rsig1[k];
                }
            }
    }
}
