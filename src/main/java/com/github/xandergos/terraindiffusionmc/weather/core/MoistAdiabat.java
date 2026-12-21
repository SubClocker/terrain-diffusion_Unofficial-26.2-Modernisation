package com.github.xandergos.terraindiffusionmc.weather.core;

/**
 * WP2 S4/S6: the saturated pseudo-adiabats as a table, the free-troposphere reference profile of an air mass and the
 * convective instability (CAPE, CIN, LFC, EL) of a boundary-layer parcel against it. Pure Java, no allocation on the hot
 * path (the table is built once, with StrictMath through {@link Thermo#pseudoAdiabatT}).
 *
 * <p>Labels (PLAN §0):
 * <ul>
 *   <li><b>Closure</b>: the reference profile of the free troposphere. Above the boundary layer the air follows the
 *   moist adiabat of the air mass's own near-surface air (convective quasi-equilibrium: Arakawa &amp; Schubert 1974,
 *   Emanuel, Neelin &amp; Bretherton 1994), but never a lapse rate steeper than the ICAO standard 6.5 K/km (cold, stable air
 *   masses are not moist-adiabatic: there the standard lapse rate stands in). Isothermal above the tropopause.</li>
 *   <li><b>Simulated</b> (from that profile and the parcel): CAPE and CIN by integrating the parcel buoyancy
 *   g·(T_p − T_e)/T_e over height (the parcel dry-adiabatic below its LCL, on the pseudo-adiabat of its θe above it,
 *   θe after Bolton 1980; Espy's LCL), the levels of free convection and of neutral buoyancy.</li>
 * </ul>
 * Heights are metres above sea level and pressures the ICAO standard atmosphere's ({@link Thermo#pressure}).
 */
public final class MoistAdiabat {
    private MoistAdiabat() {}

    /** Table range: θe 200..420 K every 1 K, z −500..20000 m every 250 m. */
    static final double TE0 = 200.0, TE1 = 420.0, DTE = 1.0, Z0 = -500.0, DZ = 250.0;
    static final int NTE = (int) Math.round((TE1 - TE0) / DTE) + 1, NZ = (int) Math.round((20000.0 - Z0) / DZ) + 1;
    /** Temperature (K) on the pseudo-adiabat of θe at height z: [iTe * NZ + iz]. */
    private static final float[] TMA = new float[NTE * NZ];
    /** Standard pressure (hPa) at the table heights. */
    private static final float[] PZ = new float[NZ];
    /** ICAO standard lapse rate (K/m), the steepest the reference profile takes. */
    public static final double GAMMA_STD = 0.0065, GAMMA_DRY = Thermo.G / Thermo.CP;

    static {
        for (int j = 0; j < NZ; j++) PZ[j] = (float) Thermo.pressure(Z0 + j * DZ);
        for (int i = 0; i < NTE; i++) {
            double te = TE0 + i * DTE;
            // the saturated temperature at 1000 hPa with this θe (bisection: θe rises with T)
            double lo = 150, hi = 345;
            for (int it = 0; it < 60; it++) {
                double mid = 0.5 * (lo + hi);
                if (Thermo.thetaEBolton(mid, mid, 1000.0) < te) lo = mid; else hi = mid;
            }
            double t1000 = 0.5 * (lo + hi);
            // integrate from 1000 hPa down to the lowest level, then up level by level
            int j1000 = 0;
            while (j1000 + 1 < NZ && PZ[j1000 + 1] >= 1000.0) j1000++;
            double t = t1000, p = 1000.0;
            for (int j = j1000; j >= 0; j--) {
                t = Thermo.pseudoAdiabatT(t, p, PZ[j]);
                p = PZ[j];
                TMA[i * NZ + j] = (float) t;
            }
            t = t1000;
            p = 1000.0;
            for (int j = j1000 + 1; j < NZ; j++) {
                t = Thermo.pseudoAdiabatT(t, p, PZ[j]);
                p = PZ[j];
                TMA[i * NZ + j] = (float) Math.max(t, 120.0);
            }
        }
    }

    /** Temperature (K) on the saturated pseudo-adiabat with equivalent potential temperature θe (K) at height z (m). */
    public static double tMoist(double thetaE, double zM) {
        double u = (Math.max(TE0, Math.min(TE1 - 1e-6, thetaE)) - TE0) / DTE;
        double v = (Math.max(Z0, Math.min(Z0 + (NZ - 1) * DZ - 1e-6, zM)) - Z0) / DZ;
        int i = (int) u, j = (int) v;
        double fu = u - i, fv = v - j;
        int a = i * NZ + j, b = a + NZ;
        double t0 = TMA[a] + (TMA[a + 1] - TMA[a]) * fv, t1 = TMA[b] + (TMA[b + 1] - TMA[b]) * fv;
        return t0 + (t1 - t0) * fu;
    }

    /** Standard pressure (hPa) at z (table interpolation, for the hot path). */
    public static double pressure(double zM) {
        double v = (Math.max(Z0, Math.min(Z0 + (NZ - 1) * DZ - 1e-6, zM)) - Z0) / DZ;
        int j = (int) v;
        return PZ[j] + (PZ[j + 1] - PZ[j]) * (v - j);
    }

    /** θe (K) of air at tC (°C) with specific humidity q (kg/kg) at p (hPa), Bolton (1980). */
    public static double thetaE(double tC, double q, double pHpa) {
        double e = Thermo.eFromQ(Math.max(1e-7, q), pHpa);
        double td = Math.min(tC, Thermo.dewPointFromE(e));
        return Thermo.thetaEBolton(tC + Thermo.T0, td + Thermo.T0, pHpa);
    }

    // ------------------------------------------------------------------
    // The air mass's reference profile of the free troposphere
    // ------------------------------------------------------------------

    /** The reference profile of one column: fill with {@link #set}, read with {@link #temperature}. Mutable scratch. */
    public static final class Profile {
        /** Sea-level air-mass temperature (°C), the reference parcel's LCL (m a.s.l.) and θe (K), the tropopause (m). */
        public double tSl, zLclRef, thetaERef, zTrop;
        /** Boundary layer: ground (m a.s.l.), depth (m), its near-ground temperature now (°C). Below the BL top the air is mixed. */
        public double groundM, blDepthM, tBlC;

        /**
         * @param tSlC   sea-level air-mass temperature (°C), the day's mean
         * @param rhRef  the air mass's relative humidity near the surface (0..1)
         * @param zTropM tropopause (m a.s.l.)
         */
        public void set(double tSlC, double rhRef, double zTropM) {
            tSl = tSlC;
            zTrop = zTropM;
            double td = Thermo.dewPoint(tSlC, Math.max(0.05, Math.min(1.0, rhRef)));
            zLclRef = Thermo.lclHeight(tSlC, td);
            thetaERef = Thermo.thetaEBolton(tSlC + Thermo.T0, td + Thermo.T0, 1013.25);
        }

        /** Sets the boundary layer this profile sits on (mixed, dry adiabatic from tBlC at the ground up to its top). */
        public void boundaryLayer(double groundM, double blDepthM, double tBlC) {
            this.groundM = groundM;
            this.blDepthM = blDepthM;
            this.tBlC = tBlC;
        }

        /** The free troposphere's temperature (°C) at z (m a.s.l.), ignoring the boundary layer. */
        public double free(double zM) {
            double z = Math.min(zM, zTrop);
            double line = tSl - GAMMA_STD * z;
            double ref = z < zLclRef ? tSl - GAMMA_DRY * z : tMoist(thetaERef, z) - Thermo.T0;
            return Math.max(line, ref);
        }

        /** The column's temperature (°C) at z: the mixed boundary layer below its top, the free troposphere above. */
        public double temperature(double zM) {
            if (zM <= groundM + blDepthM) {
                double ml = tBlC - GAMMA_DRY * (zM - groundM);
                // a mixed layer never stands warmer than the free air above can hold it (a capping inversion or none)
                return ml;
            }
            return free(zM);
        }

        /** The temperature jump (K) at the boundary-layer top: free air minus the mixed layer's top (positive = capped). */
        public double inversion() {
            double top = groundM + blDepthM;
            return free(top) - (tBlC - GAMMA_DRY * blDepthM);
        }

        /**
         * Heights (m a.s.l.) where the column first reaches each of the temperatures tC (°C, descending) going up, in one
         * walk of 1 km steps (the profile is nearly linear over a km); NaN for any never reached below the tropopause + 2 km.
         */
        public void levels(double[] tC, double[] out) {
            java.util.Arrays.fill(out, Double.NaN);
            int next = 0;
            double z = groundM, prev = temperature(z);
            while (next < tC.length && prev <= tC[next]) out[next++] = z;
            for (int k = 1; k <= 30 && next < tC.length; k++) {
                double zn = groundM + k * 1000.0;
                double t = temperature(zn);
                while (next < tC.length && t <= tC[next]) {
                    out[next] = zn - 1000.0 * (tC[next] - t) / (prev - t);
                    next++;
                }
                prev = t;
                if (zn > zTrop + 2000) break;
            }
        }

        /** Height (m a.s.l.) where the column first reaches tC (°C) going up (the freezing level for 0); NaN if never. */
        public double levelOf(double tC) {
            double z = groundM;
            double prev = temperature(z);
            if (prev <= tC) return z;
            for (int k = 1; k <= 80; k++) {
                double zn = groundM + k * 250.0;
                double t = temperature(zn);
                if (t <= tC) return zn - 250.0 * (tC - t) / (prev - t);
                prev = t;
                if (zn > zTrop + 2000) break;
            }
            return Double.NaN;
        }
    }

    // ------------------------------------------------------------------
    // Instability of the boundary-layer parcel
    // ------------------------------------------------------------------

    /** Results of {@link #instability}: CAPE, CIN (J/kg, CIN ≥ 0), LCL, LFC, EL (m a.s.l.; NaN when none), parcel θe. */
    public static final class Parcel {
        public double cape, cin, zLcl, zLfc, zEl, thetaE;
    }

    /** Heights above the LCL (m) at which {@link #instability} first looks for any buoyancy. */
    private static final double[] PROBES = {500, 1500, 3000, 6000, 1e9};

    /** Integration step (m) of {@link #instability}. */
    static final double STEP = 400.0;

    /**
     * The surface parcel of the boundary layer (its near-ground temperature tC and specific humidity q at the ground)
     * lifted through the column p: CAPE, CIN, LCL, LFC, EL.
     */
    public static void instability(Profile p, double tC, double q, Parcel out) {
        double zg = p.groundM;
        double pg = pressure(zg);
        double td = Math.min(tC, Thermo.dewPointFromE(Thermo.eFromQ(Math.max(1e-7, q), pg)));
        double zl = zg + Thermo.lclHeight(tC, td);
        double te = Thermo.thetaEBolton(tC + Thermo.T0, td + Thermo.T0, pg);
        out.zLcl = zl;
        out.thetaE = te;
        double cape = 0, cin = 0, lfc = Double.NaN, el = Double.NaN;
        double top = p.zTrop + 1500;
        // most columns are stable through: a parcel colder than its surroundings 1.5, 3 and 6 km above its LCL and at
        // the tropopause has no free convection worth integrating (no CAPE; its CIN reported as "none", 1000)
        boolean any = false;
        for (double dz : PROBES) {
            double z = Math.min(zl + dz, p.zTrop);
            if (tMoist(te, z) - Thermo.T0 > p.temperature(z)) {
                any = true;
                break;
            }
        }
        if (!any) {
            out.cape = 0;
            out.cin = 1000;
            out.zLfc = Double.NaN;
            out.zEl = Double.NaN;
            return;
        }
        boolean free = false;
        double neg = 0;   // negative area met since the last buoyant level (once free)
        for (double z = zg + 0.5 * STEP; z < top; z += STEP) {
            double tp = z < zl ? tC - GAMMA_DRY * (z - zg) : tMoist(te, z) - Thermo.T0;
            double tEnv = p.temperature(z);
            double b = Thermo.G * (tp - tEnv) / (tEnv + Thermo.T0);
            if (b > 0) {
                if (!free && z >= zl) {
                    free = true;
                    lfc = z - 0.5 * STEP;
                }
                if (free) {
                    cape += b * STEP;
                    el = z + 0.5 * STEP;
                    neg = 0;
                }   // (buoyant below its LCL: a superadiabatic surface layer, counted neither way)
            } else if (!free) {
                cin -= b * STEP;
            } else {
                // a stable layer inside the cloud: crossed while the parcel's kinetic energy lasts, else the top
                neg -= b * STEP;
                if (neg >= cape) break;
            }
        }
        if (!free) {
            out.cape = 0;
            out.cin = cin;
            out.zLfc = Double.NaN;
            out.zEl = Double.NaN;
            return;
        }
        out.cape = Math.max(0, cape);
        out.cin = cin;
        out.zLfc = lfc;
        out.zEl = el;
    }
}
