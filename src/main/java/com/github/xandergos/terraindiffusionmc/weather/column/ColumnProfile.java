package com.github.xandergos.terraindiffusionmc.weather.column;

import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;

/**
 * WP2 S1: the diagnostic vertical profile of a column (PLAN §12 S1, plan_1 §S1.1), from one cell of a {@link ColumnView}:
 * <ol>
 *   <li>the boundary layer as the column simulates it: by day the well-mixed layer (θ_m, q_m) to h; by night the stable
 *   layer (quadratic θ deficit and the well-mixed cooling of a fog, humidity q_s) to h_s, then the residual layer
 *   (θ_res with its stratification g_res, q_res) to h_res;</li>
 *   <li>the free troposphere: θ_ft(z) = θ(T_ref) + offset + γ z (still the legacy air mass in S1; L2 replaces it in S2),
 *   relaxed toward the moist adiabat of the mixed-layer parcel where it rains convectively;</li>
 *   <li>an isothermal stratosphere at T_strat(φ_eff): the tropopause is where the troposphere's temperature meets it, and
 *   it is then checked by the WMO rule (lapse rate ≤ 2 K/km over 2 km).</li>
 * </ol>
 * Pressure by the hypsometric equation on the virtual temperature (50 m levels). Parcel diagnostics: exact LCL (Romps),
 * pseudo-adiabatic ascent (RK4), CAPE and CIN on the virtual temperature, LFC, EL, freezing level, precipitable water.
 */
public final class ColumnProfile {
    public static final double DZ = 50.0, TOP = 20000.0;
    public final int n = (int) (TOP / DZ) + 1;
    public final double[] z = new double[n], p = new double[n], t = new double[n], td = new double[n], q = new double[n],
            theta = new double[n], thetaE = new double[n], parcelT = new double[n];
    public double groundM, lclAgl, lclHpa, lclT, lfcAgl = Double.NaN, elAgl = Double.NaN, cape, cin, freezingAgl = Double.NaN,
            tropoAgl = Double.NaN, tropoWmoAgl = Double.NaN, pwMm, blTopAgl, blKind; // blKind: 1 mixed, 0 stable
    public double tStratK;

    /** Stratosphere temperature (K) under the climate's effective latitude: 192 K at the equator to 227 K at 70°. */
    public static double tStrat(double phiDeg) { return 192.0 + 0.5 * Math.min(70, Math.abs(phiDeg)); }   // |φ|: signed on planets

    /** The tropopause height above ground (m) in closed form: free-tropospheric lapse g/c_p − 0.9 γ meeting T_strat. */
    public static double tropopauseAgl(float[] c) {
        double pg = Thermo.pressure(Math.max(-400, c[ColumnView.GROUND]));
        double tft = (Thermo.theta(c[ColumnView.TREF] + Thermo.T0, pg) + c[ColumnView.OFF]) * Math.pow(pg / 1000.0, Thermo.KAPPA);
        double lapse = Thermo.G / Thermo.CP - 0.9 * c[ColumnView.GAMMA];
        return Math.max(4000, (tft - tStrat(c[ColumnView.PHI])) / lapse);
    }

    /** Builds the profile of cell fields c (a {@link ColumnView} cell). */
    public static ColumnProfile of(float[] c) {
        ColumnProfile pr = new ColumnProfile();
        pr.build(c);
        return pr;
    }

    private void build(float[] c) {
        groundM = c[ColumnView.GROUND];
        double pg = Thermo.pressure(Math.max(-400, groundM));
        double tRef = c[ColumnView.TREF];
        double thG = Thermo.theta(tRef + Thermo.T0, pg) + c[ColumnView.OFF];
        double gamma = c[ColumnView.GAMMA];
        boolean day = c[ColumnView.DAY] > 0.5;
        double h = c[ColumnView.BL], hRes = c[ColumnView.H_RES], hS = c[ColumnView.HS];
        double qAir = Thermo.qFromRh(c[ColumnView.RH_AIR], tRef, pg), rhFt = c[ColumnView.RH_FT];
        tStratK = tStrat(c[ColumnView.PHI]);
        blKind = day ? 1 : 0;
        blTopAgl = day ? h : hS;
        // θ and q by height above ground
        double pz = pg, tPrev = Double.NaN;
        for (int i = 0; i < n; i++) {
            double zz = i * DZ;
            z[i] = zz;
            double th, qq;
            double ft = thG + gamma * zz;
            if (day && zz <= h) { th = c[ColumnView.THM]; qq = c[ColumnView.QM]; }
            else if (!day && zz < hS && hS > 0) {
                double top = hRes > 0 && hS <= hRes ? thRes(c, hS) : thG + gamma * hS;
                double dT = 3 * c[ColumnView.QDEF] / Math.max(10, hS), r = 1 - zz / hS;
                th = top - dT * r * r - c[ColumnView.DMIX];
                qq = c[ColumnView.QS];
            } else if (hRes > 0 && zz < hRes) { th = thRes(c, zz); qq = c[ColumnView.QRES]; }
            else { th = ft; qq = Double.NaN; }
            theta[i] = th;
            q[i] = qq;
        }
        // temperatures, the stratosphere, pressure and the free-tropospheric humidity
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                double tv0 = Thermo.virtualT(t[i - 1], Double.isNaN(q[i - 1]) ? 0 : q[i - 1], 0);
                double tGuess = theta[i] * Math.pow(pz / 1000.0, Thermo.KAPPA);
                pz = Thermo.pressureHypso(pz, DZ, 0.5 * (tv0 + tGuess));
            }
            p[i] = pz;
            double tk = theta[i] * Math.pow(pz / 1000.0, Thermo.KAPPA);
            t[i] = Math.max(tk, tStratK);
            if (t[i] == tStratK && Double.isNaN(tropoAgl) && i > 0) tropoAgl = z[i];
            theta[i] = Thermo.theta(t[i], pz);
            if (Double.isNaN(q[i])) {
                double rh = pz > 700 ? 0.5 * (c[ColumnView.RH_AIR] + rhFt) : pz > 400 ? rhFt : 0.7 * rhFt;
                if (t[i] <= tStratK + 0.01) rh = 0.05;
                q[i] = Thermo.qFromRh(rh, t[i] - Thermo.T0, pz);
            }
            q[i] = Math.min(q[i], Thermo.qsat(t[i] - Thermo.T0, pz));
            td[i] = Thermo.dewPointFromE(Thermo.eFromQ(Math.max(1e-7, q[i]), pz)) + Thermo.T0;
            thetaE[i] = Thermo.thetaEBolton(t[i], Math.min(td[i], t[i]), pz);
        }
        // mixed-layer parcel: θ and q averaged over the lowest 500 m (or the mixed layer by day)
        double depth = day ? Math.max(DZ, Math.min(h, 1000)) : 500, sTh = 0, sQ = 0;
        int m = 0;
        for (int i = 0; i < n && z[i] <= depth; i++) { sTh += theta[i]; sQ += q[i]; m++; }
        double pth = sTh / m, pq = sQ / m;
        double pt0 = pth * Math.pow(pg / 1000.0, Thermo.KAPPA);
        double rh0 = Thermo.eFromQ(pq, pg) * 100.0 / Thermo.rompsEsatL(pt0);
        double[] l = new double[3];
        Thermo.lclRomps(pg * 100, pt0, Math.min(1, rh0), l);
        lclAgl = l[0];
        lclT = l[1];
        lclHpa = l[2] / 100.0;
        // convective adjustment toward the parcel's moist adiabat where it rains (closure until S5's Betts-Miller)
        double conv = Math.max(0, Math.min(1, c[ColumnView.RAIN] / 3.0)) * Math.max(0, Math.min(1, c[ColumnView.LOW]));
        // parcel ascent, CAPE and CIN on the virtual temperature
        boolean above = false;
        double negBelow = 0;
        for (int i = 0; i < n; i++) {
            double tp;
            if (z[i] <= lclAgl) tp = pth * Math.pow(p[i] / 1000.0, Thermo.KAPPA);             // dry adiabat
            else if (i == 0 || z[i - 1] <= lclAgl) tp = Thermo.pseudoAdiabatT(lclT, lclHpa, p[i]);
            else tp = Thermo.pseudoAdiabatT(parcelT[i - 1], p[i - 1], p[i]);
            parcelT[i] = tp;
            if (conv > 0 && z[i] > lclAgl && t[i] > tStratK + 0.5 && tp > t[i]) {
                t[i] += conv * (tp - t[i]);
                theta[i] = Thermo.theta(t[i], p[i]);
                thetaE[i] = Thermo.thetaEBolton(t[i], Math.min(td[i], t[i]), p[i]);
            }
        }
        for (int i = 1; i < n; i++) {
            double qp = z[i] <= lclAgl ? pq : Thermo.qsat(parcelT[i] - Thermo.T0, p[i]);
            double tvp = Thermo.virtualT(parcelT[i], qp, 0), tve = Thermo.virtualT(t[i], q[i], 0);
            double dl = Math.log(p[i - 1] / p[i]);
            double b = Thermo.RD * (tvp - tve) * dl;
            if (tvp > tve && z[i] > lclAgl) {
                if (!above) { above = true; lfcAgl = z[i]; cin = negBelow; }
                cape += b;
                elAgl = z[i];
            } else if (!above) negBelow += Math.min(0, b);
            else if (t[i] <= tStratK + 0.01) break;
        }
        if (!above) cin = 0;
        // freezing level, precipitable water, WMO tropopause
        for (int i = 1; i < n; i++) {
            if (t[i - 1] >= Thermo.T0 && t[i] < Thermo.T0) { freezingAgl = z[i]; break; }
        }
        if (t[0] < Thermo.T0) freezingAgl = 0;
        for (int i = 1; i < n; i++) pwMm += 0.5 * (q[i] + q[i - 1]) * (p[i - 1] - p[i]) * 100.0 / Thermo.G;
        for (int i = 1; i < n - 40; i++) {
            if (p[i] > 500) continue;
            double lapse = -(t[i + 1] - t[i]) / DZ * 1000;
            if (lapse > 2) continue;
            boolean ok = true;
            for (int j = i + 1; j <= i + 40; j++) if (-(t[j] - t[i]) / (z[j] - z[i]) * 1000 > 2) { ok = false; break; }
            if (ok) { tropoWmoAgl = z[i]; break; }
        }
    }

    /** θ of the residual layer at z: its mean at mid-depth with its stratification (as ColumnPhysics.thetaRes). */
    static double thRes(float[] c, double z) {
        return c[ColumnView.THRES] + c[ColumnView.G_RES] * (z - 0.5 * c[ColumnView.H_RES]);
    }

    /** Index of the level nearest pressure p (hPa), −1 if outside. */
    public int levelAt(double pHpa) {
        if (pHpa > p[0] || pHpa < p[n - 1]) return -1;
        for (int i = 1; i < n; i++) if (p[i] <= pHpa) return (p[i - 1] - pHpa < pHpa - p[i]) ? i - 1 : i;
        return -1;
    }

    /** Index of the level nearest height zAgl (m above ground). */
    public int levelAtHeight(double zAgl) { return (int) Math.max(0, Math.min(n - 1, Math.round(zAgl / DZ))); }
}
