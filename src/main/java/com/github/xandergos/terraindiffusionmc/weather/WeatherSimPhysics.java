package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.CloudMicro;
import com.github.xandergos.terraindiffusionmc.weather.core.MoistAdiabat;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;

import static com.github.xandergos.terraindiffusionmc.weather.WeatherSim.*;

/**
 * WP2 S3-S6: the column physics of one {@link WeatherSim} cell in model time τ = 72 × game time (decision D1), replacing
 * the relaxation rules of the legacy sim when {@code weather.stage.4} is on. One instance per worker thread (scratch).
 *
 * <p>The column: a boundary-layer slab (temperature, total water, depth) under three free layers whose temperature
 * follows the air mass's reference profile ({@link MoistAdiabat.Profile}); the middle layer (≈ 2.5-6.5 km) carries
 * vapour + liquid and cloud ice, the high layer (≈ 6.5 km to the tropopause) vapour and cloud ice. Labels (PLAN §0):
 * <ul>
 *   <li><b>Simulated</b>: water in every layer (sources, sinks, transport by the layer winds in {@link WeatherSim});
 *   cloud and precipitation microphysics ({@link CloudMicro}): partial cloud and condensate, warm rain, the
 *   Bergeron-Findeisen glaciation, deposition and sublimation, ice autoconversion, riming, aggregation, sedimentation of
 *   cloud ice (fall streaks into the layer below), evaporation and sublimation of falling rain and snow (virga) with its
 *   latent cooling of the boundary layer (rain-cooled air, cold pools); the boundary layer's bulk surface exchange and
 *   depth (encroachment over a heating sea, the day's growth over land); CAPE and CIN of the boundary-layer parcel; the
 *   convective mass flux and its rain, downdraft cooling and anvil detrainment.</li>
 *   <li><b>Closure</b>: the large-scale condensation forcing inferred from {@link WeatherModel}'s climate-calibrated
 *   synoptic rain (the stand-in for the L2 core until S2: ascent with a first-baroclinic-mode profile, its condensation
 *   divided by a precipitation efficiency); the warm-advection ascent (thermodynamic method, a fraction κ of the full
 *   adiabatic balance); the large-scale moisture of the free layers relaxed to the forcing's humidity; the CAPE closure
 *   of the convection (CAPE consumed in τ_c = 1 h; Fritsch &amp; Chappell 1980, Kain &amp; Fritsch 1990) and its trigger
 *   (CIN against the boundary layer's turbulent energy, Mapes 2000, or the lifting displacement); every constant of
 *   {@link CloudMicro}.</li>
 *   <li><b>Diagnosed</b>: cloud genus by layer from stability, CAPE, inversion, moisture by level and shear (PLAN §6.8):
 *   cumulus and cumulonimbus, stratocumulus under inversions, stratus, nimbostratus, altocumulus and altostratus,
 *   cirrus and cirrostratus, lenticular clouds in stable flow over ridges, trapped lee waves (Scorer), cloud streets and
 *   open cells (−h/L); the precipitation type's energy areas (Bourgouin 2000) from the wet-bulb profile.</li>
 * </ul>
 */
final class WeatherSimPhysics {
    /** Model seconds per game second (D1). */
    static final double TAU = 72.0;
    /** Precipitation efficiency of the large-scale condensation forcing (closure, fitted to the legacy climate rain). */
    static double EPS_LS = 1.5;
    /** Fraction κ of the warm-advection ascent (closure). */
    static double KAPPA_WTA = 0.25;
    /** Large-scale relaxation time of the column's air mass and moisture (s of τ): the stand-in for L2 advection. */
    static final double TAU_LS = 2 * 86400.0, TAU_FT = 6 * 3600.0;
    /** Convective adjustment time (s of τ). */
    static final double TAU_CONV = 3600.0;
    /** Critical relative humidities (closure): boundary-layer top, middle layer, ice layers. */
    static final double RHC_BL = 0.80, RHC_MID = 0.80, RHC_ICE = 0.80;
    /**
     * Boundary-layer relative humidity of the air mass's reference moist adiabat (closure: a climatological value, so the
     * free troposphere's temperature does not jump with the day's humidity).
     */
    static final double RH_REF = 0.75;
    /** Entrainment velocity at the boundary-layer top (m/s, closure). */
    static final double W_ENTRAIN = 0.005;
    static final double LV = Thermo.LV, LS = 2.834e6, CP = Thermo.CP, G = Thermo.G;

    /** Debug budget (kg m⁻² s⁻¹ summed over cell-steps): headless harness only. */
    static final double[] BUD = new double[24];
    static boolean BUDGET = false;
    final MoistAdiabat.Profile prof = new MoistAdiabat.Profile();
    final MoistAdiabat.Parcel parcel = new MoistAdiabat.Parcel();
    private static final double[] LEVELS_T = {0, -10};
    private final double[] levels = new double[2];
    /** Whether convection (S6) runs. */
    boolean convection = true;

    private static double qsW(double tC, double p) { return Thermo.qsat(tC, p); }

    private static double qsI(double tC, double p) {
        return Thermo.qFromE(tC >= 0 ? Thermo.esatW(tC) : Thermo.esatI(tC), p);
    }

    private static float sat(double v) {
        return (float) (v < 0 ? 0 : v > 1 ? 1 : v);
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** |dq_s/dz| (kg/kg per m) of the profile at z: how much water ascent through z condenses per metre. */
    private double dqsdz(double z) {
        double t0 = prof.free(z - 250), t1 = prof.free(z + 250);
        double p0 = MoistAdiabat.pressure(z - 250), p1 = MoistAdiabat.pressure(z + 250);
        return Math.max(0, (qsW(t0, p0) - qsW(t1, p1)) / 500.0);
    }

    /**
     * One step of dtGame game seconds of the cell's column (the state st already carried from upwind).
     *
     * @param f    the tile's forcing rows
     * @param k    the cell
     * @param land land share 0..1
     * @param zg   ground (m a.s.l.; the sea surface at sea)
     * @param pClim the climate's annual precipitation (mm)
     */
    void step(float[][] f, int k, float land, float zg, float tclim, float pClim, float[] st, double dtGame) {
        final double d = TAU * dtGame;
        // ---- the large-scale weather over the cell ----
        double hum = f[F_HUM][k], heat = f[F_HEAT][k];
        double rainLs = f[F_RAIN][k];
        double cLeg = f[F_CLEG][k];
        double tl = f[F_TEQ][k] - f[F_DIUR][k] + RAIN_COOLING * rainLs;   // the air mass at the ground, the day's mean
        double u10 = f[F_WU][k] - f[F_PU][k], v10 = f[F_WV][k] - f[F_PV][k];
        double wind = Math.max(1.0, Math.hypot(u10, v10));
        double sst = surfaceTempSea(f, k, tclim);
        // the sky's cover of the last step damps the day-night swing (the forcing's was damped by the legacy cloud)
        double coverPrev = 1 - (1 - st[C]) * (1 - 0.6 * st[M]) * (1 - 0.25 * st[I]);
        double swing = f[F_DIUR][k] / Math.max(0.3, 1 - 0.7 * cLeg) * (1 - 0.7 * Math.min(1, coverPrev));
        double heatEff = heat * (1 - 0.7 * Math.min(1, coverPrev));

        // ---- boundary layer: bulk exchange with the surface, large-scale relaxation ----
        double at = st[AT];
        double q = Math.max(0.1, st[Q]) * 1e-3;
        double h = Math.max(250, st[H]);
        double tsMean = land * tl + (1 - land) * sst;
        double dts = tsMean - at;
        double ch = (land * 1.5e-3 + (1 - land) * 1.1e-3) * (dts > 0 ? 1 + Math.min(1.0, 0.3 * dts / wind) : 1 / (1 + 0.3 * -dts));
        double kx = ch * wind / h;
        at = (at + d * (kx * tsMean + tl / TAU_LS)) / (1 + d * (kx + 1 / TAU_LS));
        double pg = MoistAdiabat.pressure(zg);
        double qL = hum * qsW(tl, pg);
        double qSfc = land * qL + (1 - land) * 0.98 * qsW(sst, pg);
        double kq = kx * (qSfc > q ? 1 : 0.3);
        final double qPre0 = q;
        q = (q + d * (kq * qSfc + qL / TAU_LS)) / (1 + d * (kq + 1 / TAU_LS));
        // depth: over land the day's thermals (as the legacy target, on hours of τ); over sea the buoyancy flux deepens it
        // against subsidence (Tennekes 1973 encroachment, entrainment ratio 0.2)
        double instab = Math.max(0, tsMean - at);
        double zt = f[F_ZT][k];
        prof.set(f[F_TLS][k], RH_REF, zt);
        // the mixed layer grows at least until its dry adiabat meets the free air (encroachment, Tennekes 1973): air
        // warmer than the free troposphere at the ground cannot stay a shallow layer under it
        double tAir = at + land * swing, fz0 = prof.free(zg), gFree = (fz0 - prof.free(zg + 1500)) / 1500;
        double hEnc = tAir > fz0 ? Math.min(3000, (tAir - fz0) / Math.max(0.0015, MoistAdiabat.GAMMA_DRY - gFree)) : 0;
        double hLand = Math.min(3000, Math.max(350 + 1700 * heatEff + 120 * instab, hEnc));
        hLand = h + (hLand - h) * (1 - Math.exp(-d / (hLand > h ? 5400.0 : 10800.0)));
        double wth = ch * wind * Math.max(0, sst - at);
        double hSea = h + d * (1.4 * wth / (0.004 * h) - 3e-6 * h + (h < 400 ? (400 - h) / 21600.0 : 0));
        h = Math.max(250, Math.min(3000, land * hLand + (1 - land) * hSea));
        final double qPre = q; if (BUDGET) BUD[8] += (q - qPre0) * 1.15 * h / d;
        double tNow = at + land * swing;   // the near-ground air now (the day's swing over land)

        // ---- the column's profile ----
        prof.boundaryLayer(zg, h, tNow);
        double zTop = zg + h, tTop = tNow - MoistAdiabat.GAMMA_DRY * h, pTop = MoistAdiabat.pressure(zTop);
        double rhoBl = (pg + pTop) * 50.0 / (Thermo.RD * (0.5 * (tNow + tTop) + Thermo.T0));
        double massBl = rhoBl * h;
        double z2b = Math.min(zt - 2500, Math.max(zTop + 300, 2500)), z2t = Math.min(zt - 1200, Math.max(z2b + 1500, 6500));
        double z3b = z2t, z3t = zt;
        double z2 = 0.5 * (z2b + z2t), z3 = 0.5 * (z3b + z3t);
        double t2 = prof.free(z2), t3 = prof.free(z3);
        double p2 = MoistAdiabat.pressure(z2), p3 = MoistAdiabat.pressure(z3);
        double rho2 = p2 * 100 / (Thermo.RD * (t2 + Thermo.T0)), rho3 = p3 * 100 / (Thermo.RD * (t3 + Thermo.T0));
        double m2 = rho2 * (z2t - z2b), m3 = rho3 * (z3t - z3b);
        double qs2 = qsW(t2, p2), qsi2 = qsI(t2, p2), qsi3 = qsI(t3, p3), qsw3 = qsW(t3, p3);

        double qt2 = Math.max(0, st[QT2]) * 1e-3, qi2 = Math.max(0, st[QI2]) * 1e-3;
        double qv3 = Math.max(0, st[QV3]) * 1e-3, qi3 = Math.max(0, st[QI3]) * 1e-3;

        // ---- large-scale forcing of the water ----
        // (1) the synoptic condensation: ascent with a first-baroclinic profile sin(πσ) through the moisture lapse
        double pLs = 8.0 * rainLs * rainLs / 3600.0;   // kg m⁻² s⁻¹ of the forcing's rain
        double z1 = zTop;
        double s1 = Math.sin(Math.PI * Math.min(0.5, (z1 - zg) / Math.max(1000, zt - zg)));
        double s2 = Math.sin(Math.PI * (z2 - zg) / Math.max(1000, zt - zg));
        double s3 = Math.sin(Math.PI * Math.min(0.95, (z3 - zg) / Math.max(1000, zt - zg)));
        double dq2 = dqsdz(z2), dq3 = dqsdz(z3);
        double c1 = 0, c2 = 0, c3 = 0;
        double g1 = 0, g2 = s2 * dq2 * m2, g3 = s3 * dq3 * m3, gs = 0;
        if (pLs > 0) {
            g1 = s1 * dqsdz(z1) * massBl;
            gs = g1 + g2 + g3;
        }
        if (pLs > 0 && gs > 0) {
            double cond = pLs / EPS_LS;
            c1 = cond * g1 / gs / massBl;
            c2 = cond * g2 / gs / m2;
            c3 = cond * g3 / gs / m3;
        }
        // (2) warm-advection ascent (or cold-advection descent) of the free layers
        double wta = f[F_WTA][k];
        c2 += wta * dq2;
        c3 += wta * dq3 * qsi3 / Math.max(1e-9, qsw3);
        // (3) orographic condensation (Smith-Barstad source), shared by the low and middle layers over the moist scale height
        // SB04's source is the condensation of saturated air (its upstream air is assumed saturated). Unsaturated air
        // lifted a few hundred metres only cools towards saturation: closure, the source fades in from 60 % to 95 %
        // relative humidity of the layer; the descent's drying acts on any air, in proportion to its humidity
        double oro = f[F_ORO][k];
        double rh1 = Math.min(1, q / qsW(tTop, pTop)), rh2o = Math.min(1, qt2 / qs2);
        c1 += 0.6 * oro / massBl * (oro > 0 ? smooth(0.6, 0.95, rh1) : rh1);
        c2 += 0.4 * oro / m2 * (oro > 0 ? smooth(0.6, 0.95, rh2o) : rh2o);
        if (BUDGET) { BUD[0] += c1 * massBl; BUD[1] += c2 * m2; BUD[2] += c3 * m3; BUD[3] += oro; BUD[4] += pLs; BUD[23] += 1; }
        q = Math.max(0.05 * qsW(tTop, pTop), q + d * c1);
        qt2 = Math.max(0.03 * qs2, qt2 + d * c2);
        qv3 = Math.max(0.03 * qsi3, qv3 + d * c3);
        // (4) the free layers' moisture relaxed to the large-scale humidity
        // the free troposphere is as dry as the climate (closure): subtropical deserts and dry summers sit under dry
        // sinking air (RH 20-35 %), wet climates under moist air; the day's humidity scales it
        double dryAloft = 0.55 + 0.45 * smooth(300, 1200, Double.isNaN(pClim) ? 800 : pClim);
        double rh2t = (0.10 + 0.70 * hum) * dryAloft, rh3t = (0.10 + 0.70 * hum) * dryAloft;
        // inside the large-scale weather's rain the air aloft is rising and saturated (its condensation below is what
        // that ascent condenses once saturated): the frontal cloud sheet
        double sheet = smooth(0.1, 0.4, rainLs);
        rh2t += (1.02 - rh2t) * sheet;
        rh3t += (1.02 - rh3t) * sheet;
        // outside the large-scale weather's rain the air aloft is sinking around it and dries 4 times as fast (closure:
        // the forcing's rain areas move with the slow steering while the air crosses them at the layer winds, so air
        // leaving an ascent area descends; without this its cloud would rain on for hundreds of km downwind)
        double rft = 1 - Math.exp(-d / (TAU_FT * (0.25 - 0.17 * smooth(0.1, 0.4, rainLs) + 0.75 * smooth(0.05, 0.3, rainLs) * (1 - smooth(0.1, 0.4, rainLs)))));
        if (BUDGET) { BUD[5] += (rh2t * qs2 - qt2) * rft * m2 / d; BUD[6] += (rh3t * qsi3 - qv3) * rft * m3 / d; }
        qt2 += (rh2t * qs2 - qt2) * rft;
        qv3 += (rh3t * qsi3 - qv3) * rft;

        // (5) entrainment at the boundary-layer top mixes the free air's drier air down (closure: w_e = 5 mm/s, the
        // middle of the 3-7 mm/s measured for stratocumulus tops, Stevens 2002; the free air above the top as moist
        // relative to its saturation as the middle layer): the sink that holds the marine layer near 75-80 % humidity
        double rhFree = Math.min(1, qt2 / qs2);
        double qAbove = rhFree * qsW(prof.free(zTop + 300), MoistAdiabat.pressure(zTop + 300));
        if (qAbove < q) q += (qAbove - q) * (1 - Math.exp(-d * W_ENTRAIN / h));
        double fluxR = 0, fluxS = 0;   // precipitation flux falling out of a layer (kg m⁻² s⁻¹)
        if (BUDGET) BUD[7] += (q - qPre) * massBl / d;
        // ---- high layer: ice ----
        double qNuc = Math.min(qsw3, 1.3 * qsi3);
        double nuc = CloudMicro.condensate(qv3, qNuc, 0.85) * (1 - Math.exp(-d / 600.0));
        qi3 += nuc;
        qv3 -= nuc;
        if (qi3 > 1e-9) {
            double dep = (qv3 - qsi3) * (1 - Math.exp(-d / CloudMicro.depositionTime(qi3)));
            dep = Math.max(-qi3, dep);
            qi3 += dep;
            qv3 -= dep;
        }
        double auto3 = qi3 * (1 - Math.exp(-d * CloudMicro.iceAutoconversion(qi3, t3) / Math.max(1e-12, qi3)));
        qi3 -= auto3;
        fluxS += auto3 * m3 / d;
        if (BUDGET) { BUD[9] += auto3 * m3 / d; BUD[10] += nuc * m3 / d; }
        double sed3 = qi3 * (1 - Math.exp(-d * CloudMicro.V_ICE / (z3t - z3b)));
        qi3 -= sed3;
        qi2 += sed3 * m3 / m2;   // fall streaks into the middle layer
        if (BUDGET) BUD[11] += sed3 * m3 / d;

        // ---- middle layer: vapour + liquid, ice ----
        double ql2, a2l;
        if (t2 <= -38) {   // homogeneous freezing
            double c = CloudMicro.condensate(qt2, qsi2, RHC_ICE);
            qi2 += c;
            qt2 -= c;
            ql2 = 0;
            a2l = 0;
        } else {
            ql2 = CloudMicro.condensate(qt2, qs2, RHC_MID);
            a2l = CloudMicro.cover(qt2, qs2, RHC_MID);
        }
        if (t2 < 0 && ql2 > 0) {   // Bergeron-Findeisen: the liquid glaciates (slowly without ice to start it)
            double tg = CloudMicro.glaciationTime(t2) * (qi2 < 1e-7 && t2 > -15 ? 4 : 1);
            double x = tg <= 0 ? ql2 : ql2 * (1 - Math.exp(-d / tg));
            qi2 += x;
            qt2 -= x;
            ql2 -= x;
        }
        double qv2 = qt2 - ql2;
        if (qi2 > 1e-9 && ql2 <= 0) {
            double dep = (qv2 - qsi2) * (1 - Math.exp(-d / CloudMicro.depositionTime(qi2)));
            dep = Math.max(-qi2, dep);
            qi2 += dep;
            qt2 -= dep;
        }
        double qc0 = land > 0.5 ? CloudMicro.QC0_LAND : CloudMicro.QC0_SEA;
        double rate = CloudMicro.autoconversion(ql2, a2l, qc0);
        double auto2 = ql2 <= 0 ? 0 : ql2 * (1 - Math.exp(-d * rate / ql2));
        qt2 -= auto2;
        ql2 -= auto2;
        if (t2 < -5) fluxS += auto2 * m2 / d; else fluxR += auto2 * m2 / d;
        if (BUDGET) BUD[12] += auto2 * m2 / d;
        double auto2i = qi2 * (1 - Math.exp(-d * CloudMicro.iceAutoconversion(qi2, t2) / Math.max(1e-12, qi2)));
        qi2 -= auto2i;
        fluxS += auto2i * m2 / d;
        if (BUDGET) BUD[13] += auto2i * m2 / d;
        // collection by the rain and snow from above (seeder-feeder) and riming/aggregation
        double qr = CloudMicro.rainContent(fluxR, rho2), qsn = CloudMicro.snowContent(fluxS, rho2);
        double accL = ql2 <= 0 ? 0 : ql2 * (1 - Math.exp(-d * (CloudMicro.accretion(1, qr) + CloudMicro.snowCollection(1, qsn, true, t2))));
        qt2 -= accL;
        ql2 -= accL;
        double accI = qi2 * (1 - Math.exp(-d * CloudMicro.snowCollection(1, qsn, false, t2)));
        qi2 -= accI;
        if (t2 < 0) fluxS += (accL + accI) * m2 / d; else fluxR += (accL + accI) * m2 / d;
        // evaporation and sublimation of the falling precipitation in the clear part of the layer
        double a2i = CloudMicro.cover(qv2 + qi2, qsi2, RHC_ICE) * Math.min(1, qi2 / 2e-6);
        double a2 = Math.max(a2l, a2i);
        qv2 = qt2 - Math.max(0, ql2);
        double clr2 = 1 - a2;
        double evR = Math.min(fluxR, clr2 * m2 * CloudMicro.evaporation(CloudMicro.rainContent(fluxR, rho2), qv2, qs2, p2 * 100, rho2));
        double evS = Math.min(fluxS, clr2 * m2 * CloudMicro.SNOW_SUBL
                * CloudMicro.evaporation(CloudMicro.snowContent(fluxS, rho2), qv2, qsi2, p2 * 100, rho2));
        fluxR -= evR;
        fluxS -= evS;
        if (BUDGET) { BUD[14] += (accL + accI) * m2 / d; BUD[15] += evR + evS; }
        qt2 += (evR + evS) * d / m2;
        if (t2 > 0 && fluxS > 0) {   // a warm middle layer melts the snow
            fluxR += fluxS;
            fluxS = 0;
        }

        // ---- boundary-layer cloud (Cu, Sc, St) and drizzle; collection of its water by the rain from above ----
        double qsTop = qsW(tTop, pTop);
        double a1 = CloudMicro.cover(q, qsTop, RHC_BL);
        // a convective boundary layer without a capping inversion tops out in cumulus, not a sheet: its cloud is the
        // thermals' (closure: shallow cumulus cover rarely passes ~35 %, e.g. BOMEX/ATEX LES and Nuijens et al. 2014);
        // a sheet (Sc, St) needs the inversion to hold the moisture under it or a surface that does not stir the air
        double convBl = (land * smooth(0.05, 0.4, heatEff) + (1 - land) * smooth(0.3, 2.0, sst - at))
                * (1 - smooth(1.0, 3.0, prof.inversion()));
        double a1raw = a1;
        a1 = a1 * (1 - convBl) + Math.min(a1, 0.35) * convBl;
        // grid-mean condensate at the top (the thermals' share of the sheet's: the same in-cloud water, less cloud)
        double qlTop = CloudMicro.condensate(q, qsTop, RHC_BL) * (a1raw > 1e-6 ? a1 / a1raw : 1);
        double pgPa = pg * 100;
        double td = Math.min(tNow, Thermo.dewPointFromE(Thermo.eFromQ(q, pg)));
        double zLcl = zg + Thermo.lclHeight(tNow, td);
        // the cloud's depth in the boundary layer: an adiabatic layer from the LCL, no thicker than a stratocumulus
        // deck holds (closure, 800 m: cloud-top entrainment and drizzle thin deeper decks); its water linear in height
        double over = Math.max(100, Math.min(h, zTop - zLcl));
        double depth1 = Math.min(800, over);
        double ql1 = 0.5 * qlTop * depth1 / over;
        double drizzle = CloudMicro.autoconversionKK(ql1, a1, land > 0.5 ? CloudMicro.ND_LAND : CloudMicro.ND_SEA);
        double qr1 = CloudMicro.rainContent(fluxR, rhoBl), qs1 = CloudMicro.snowContent(fluxS, rhoBl);
        double coll = CloudMicro.accretion(ql1, qr1) + CloudMicro.snowCollection(ql1, qs1, true, tTop);
        double out1 = Math.min(ql1, (drizzle + coll) * d) * rhoBl * depth1 / d;   // kg m⁻² s⁻¹
        if (tTop < -5) fluxS += out1; else fluxR += out1;
        if (BUDGET) { BUD[16] += out1; BUD[21] += Math.min(ql1, drizzle * d) * rhoBl * depth1 / d; }
        q -= out1 * d / massBl;

        // ---- convection (S6) ----
        double cape = 0, cin = 0, zEl = Double.NaN, zLfc = Double.NaN, pConv = 0;
        double sTarget = 0;
        prof.levels(LEVELS_T, levels);
        double zFrz = levels[0], z10 = levels[1];
        if (convection) {
            MoistAdiabat.instability(prof, tNow, q, parcel);
            cape = parcel.cape;
            cin = parcel.cin;
            zEl = parcel.zEl;
            zLfc = parcel.zLfc;
            if (cape > 50 && !Double.isNaN(zEl)) {
                // trigger (closure): CIN against the boundary layer's turbulent energy (Mapes 2000), or lifting through
                // the LFC by the orographic and synoptic ascent within an hour
                double eTrig = 15 + 40 * land * heatEff + 25 * (1 - land) * smooth(0, 3, sst - at);
                double wUp = Math.max(0, f[F_WORO][k]) + Math.max(0, wta);
                double fTrig = Math.max(Math.exp(-cin / eTrig), Math.min(1, wUp * 1800 / Math.max(500, zLfc - zg)) * Math.exp(-cin / 100));
                // dry air aloft mixed into the rising plumes kills them: deep convection and its rain rise steeply with
                // the free troposphere's humidity (Bretherton, Peters &amp; Back 2004; Holloway &amp; Neelin 2009: rain
                // picks up sharply past ~60-70 % column saturation). Closure: the middle layer's RH from 50 to 80 %
                fTrig *= smooth(0.5, 0.8, qt2 / qs2);
                double depthC = Math.max(1000, zEl - zLfc);
                double tBar = 0.5 * (prof.free(zLfc) + prof.free(zEl)) + Thermo.T0;
                double dqEx = cape / (G * depthC * 0.7 / tBar * 2500.0);   // BL water above the neutral parcel (kg/kg)
                double mq = fTrig * massBl * dqEx / TAU_CONV;
                mq = Math.min(mq, 0.5 * Math.max(0, q - 1e-4) * massBl / d);
                pConv = 0.7 * mq;
                double detr = 0.3 * mq;
                q -= mq * d / massBl;
                // downdrafts: a quarter of the rain re-evaporates below cloud, cooling the layer (cold pool)
                double evd = 0.25 * pConv;
                q += evd * d / massBl;
                at -= LV / CP * evd * d / massBl;
                pConv -= evd;
                if (zEl > z3b) qi3 += detr * d / m3;   // anvil
                else if (zEl > z2b) {
                    if (t2 < -20) qi2 += detr * d / m2; else qt2 += detr * d / m2;
                }
                // a deep cell: the top above the −10 °C level (graupel, charge separation)
                if (!Double.isNaN(z10) && zEl > z10) sTarget = sat(pConv * 3600 / 5.0);
            }
        }
        // the cell's life: grows in ~20 min of τ, decays in ~40 (carried with the cloud-layer wind)
        double sc = st[S];
        sc += (sTarget - sc) * (1 - Math.exp(-d / (sTarget > sc ? 1200.0 : 2400.0)));

        // ---- precipitation below the cloud: evaporation and sublimation into the boundary layer (virga, cold air) ----
        double depthSub = Math.max(50, Math.min(h, zLcl - zg));
        double tSub = tNow - MoistAdiabat.GAMMA_DRY * 0.5 * depthSub;
        double pSub = MoistAdiabat.pressure(zg + 0.5 * depthSub);
        double qsSub = qsW(tSub, pSub), qsiSub = qsI(tSub, pSub);
        double clr1 = 1 - a1;
        double eR = Math.min(fluxR, clr1 * rhoBl * depthSub
                * CloudMicro.evaporation(CloudMicro.rainContent(fluxR, rhoBl), q, qsSub, pSub * 100, rhoBl));
        double eS = Math.min(fluxS, clr1 * rhoBl * depthSub * CloudMicro.SNOW_SUBL
                * CloudMicro.evaporation(CloudMicro.snowContent(fluxS, rhoBl), q, qsiSub, pSub * 100, rhoBl));
        fluxR -= eR;
        fluxS -= eS;
        q += (eR + eS) * d / massBl;
        at -= (LV * eR + LS * eS) / CP * d / massBl;
        double pStrat = fluxR + fluxS;
        double pTot = pStrat + pConv;
        double pmm = pTot * 3600.0;
        if (BUDGET) { BUD[17] += eR + eS; BUD[18] += pConv; BUD[19] += pStrat; BUD[20] += pmm > 0.18 ? 1 : 0; }

        // ---- precipitation type: Bourgouin (2000) energy areas of the wet-bulb profile ----
        float warmNose = 0, coldLayer = 0, snowF = 0;
        // (a freezing level 2 km above the ground melts everything: rain, nothing to work out; most cells)
        if (pmm > 0.01 && !(Double.isNaN(zFrz) || zFrz - zg > 2000)) {
            double rhBl = Math.min(1, q / Math.max(1e-9, qsW(tNow, pg)));
            double rhFt = Math.min(1, Math.max(0.05, qv2 / qs2));
            double areaCold = 0, areaWarm = 0;
            boolean inCold = true;
            double twSfc0 = Thermo.wetBulb(tNow, rhBl, pg);
            // a warm nose needs air above 0 °C over a cold surface layer: an inversion at the boundary-layer top with
            // the free air there near or above freezing. Otherwise the wet bulb falls steadily with height (~5.5 K/km)
            // and the areas follow from the surface wet bulb alone; the walk is only for the warm-nose columns
            boolean nose = tNow < 4 && prof.inversion() > 0.5 && prof.free(zTop + 100) > -1;
            if (!nose) {
                double a = twSfc0 * twSfc0 / (2 * 0.0055);
                if (twSfc0 >= 0) areaWarm = a; else areaCold = a;
            }
            // from the ground up: the surface-based cold layer, then the warm nose above it
            for (double z = zg + 125; nose && z < zg + 5000; z += 250) {
                double t = prof.temperature(z);
                double tw = Thermo.wetBulb(t, z <= zTop ? rhBl : rhFt, MoistAdiabat.pressure(z));
                if (inCold) {
                    if (tw < 0) areaCold += -tw * 250;
                    else inCold = false;
                }
                if (!inCold) {
                    if (tw > 0) areaWarm += tw * 250;
                    else break;
                }
            }
            double twSfc = twSfc0;
            if (twSfc >= 0) {   // no surface-based cold layer: the warm layer reaches the ground
                coldLayer = 0;
                warmNose = 0;
            } else {
                coldLayer = (float) areaCold;
                warmNose = (float) areaWarm;
            }
            // the share of snow at the ground: snow from aloft melts with the warm area it falls through (closure)
            double melt = Math.min(1, (twSfc >= 0 ? areaWarm + areaCold * 0 : areaWarm) / Thermo.MELT_COMPLETE);
            double snowAloft = fluxS + (zFrz > zTop || Double.isNaN(zFrz) ? 0 : pConv);
            snowF = (float) Math.max(Thermo.snowProbability(twSfc) * (twSfc < 0 && areaWarm < Thermo.MELT_PARTIAL ? 1 : 0),
                    snowAloft * (1 - melt) / Math.max(1e-12, pTot));
        }

        // ---- cloud covers and the diagnosed genus ----
        double a3 = CloudMicro.cover(qv3 + qi3, qsi3, RHC_ICE) * Math.min(1, qi3 / 2e-6);
        // sub-visible cirrus is not drawn: in-cloud optical depth below ~0.03 fades out
        double tau3 = CloudMicro.opticalDepth(0, qi3 * m3 / Math.max(0.05, a3));
        a3 *= smooth(0.01, 0.1, tau3);
        double inv = prof.inversion();
        double unstable = land * smooth(0.05, 0.4, heatEff) + (1 - land) * smooth(0.3, 2.0, sst - at);
        // shallow cumulus: thermals reaching their LCL below the boundary-layer top (Cu humilis/mediocris)
        double aCuSh = 0.35 * smooth(0, 400, zTop - zLcl) * unstable * (1 - smooth(1.5, 4, inv));
        double aDeep = sc > 0.02 ? Math.min(0.9, 0.2 + 0.7 * sc) : 0;
        double congestus = convection && cape > 300 && !Double.isNaN(zEl) && zEl - zLcl > 3000 ? smooth(0, 1, pConv * 3600) : 0;
        double low = Math.max(Math.max(a1, aCuSh), Math.max(aDeep, 0.5 * congestus));
        // low cloud form: 0 heaped .. 0.5 stratocumulus .. 1 stratus / nimbostratus (weights from the physical state)
        double baseAgl = zLcl - zg;
        double wCu = Math.max(aCuSh, congestus) + 0.5 * unstable * a1;
        double wSc = a1 * smooth(1.0, 3.0, inv) * (1 - 0.7 * unstable);
        double wSt = a1 * (1 - smooth(200, 500, baseAgl)) * (1 - unstable);
        double wNs = a1 * smooth(0.3, 2.0, pStrat * 3600) * smooth(0.5, 0.8, a2) * (1 - smooth(100, 500, cape));
        double ws = wCu + wSc + wSt + wNs;
        double form = ws < 1e-4 ? 0.3 : (0.08 * wCu + 0.5 * wSc + 0.95 * wSt + 0.92 * wNs) / ws;
        form *= 1 - sat(sc * 2.5);

        // organisation from −h/L (closures: rolls 3..25, open cells over 25 with precipitation; Weckwerth et al. 1999,
        // Atkinson &amp; Zhang 1996)
        double cd = land * 5e-3 + (1 - land) * 1.2e-3;
        double bflux = ch * wind * Math.max(0, tsMean + land * swing - tNow + (land > 0.5 ? 2 * heatEff : 0));
        double hl = 0.4 * G * h * bflux / ((tNow + Thermo.T0) * Math.pow(cd, 1.5) * Math.pow(wind, 3));
        double cuPresent = Math.max(aCuSh, a1 * unstable);
        float streets = sat(smooth(2, 5, hl) * (1 - smooth(20, 30, hl)) * smooth(3, 6, wind) * smooth(0.05, 0.2, cuPresent));
        float open = sat((1 - land) * smooth(20, 35, hl) * Math.max(smooth(0.05, 0.4, pmm), smooth(0.1, 0.3, cuPresent))
                * smooth(1, 3, sst - at));

        // mountain waves: stable flow over a ridge; trapped lee waves (Scorer 1949 two-layer criterion) in the low cloud
        double ridge = f[F_RIDGE][k], relief = Math.max(0, ridge - zg);
        double um = Math.hypot(f[F_UM][k], f[F_VM][k]), ug = Math.hypot(f[F_UG][k], f[F_VG][k]);
        double gammaLow = (prof.free(zTop + 100) - prof.free(z2b)) / Math.max(300, z2b - zTop - 100);
        double n1sq = G / (tTop + Thermo.T0) * (MoistAdiabat.GAMMA_DRY - gammaLow) + (inv > 0 ? G / (tTop + Thermo.T0) * inv / 500 : 0);
        double gammaMid = (prof.free(z2b) - prof.free(z2t)) / Math.max(500, z2t - z2b);
        double n2sq = G / (t2 + Thermo.T0) * (MoistAdiabat.GAMMA_DRY - gammaMid);
        double l1 = n1sq / Math.max(1, ug * ug), l2 = n2sq / Math.max(1, um * um), hLow = Math.max(500, z2b - zg);
        double trap = (l1 - l2) / (Math.PI * Math.PI / (4 * hLow * hLow));
        double froude = Math.sqrt(Math.max(1e-6, n1sq)) * relief / Math.max(1, ug);
        double rh2 = qv2 / qs2;
        float lens = sat(smooth(150, 800, relief) * smooth(8, 14, um) * smooth(0.6e-4, 1.2e-4, n2sq)
                * smooth(0.55, 0.75, rh2) * (1 - smooth(0.6, 0.9, a2)) * smooth(0.2, 0.6, froude) * (1 - sat(sc * 3)));
        float waves = sat(smooth(150, 600, relief) * smooth(1.0, 2.0, trap) * smooth(5, 9, ug) * smooth(0.5, 0.8, Math.max(a1, q / qsTop))
                * (1 - sat(sc * 3)));

        // genus code per layer (for statistics and maps): low 0 none 1 Cu 2 Sc 3 St 4 Ns 5 Cb 6 TCu; mid 0 none 1 Ac
        // 2 As 3 lenticular; high 0 none 1 Ci 2 Cs
        int gl = 0;
        if (sc > 0.3) gl = 5;
        else if (congestus > 0.5) gl = 6;
        else if (low > 0.1) {
            double best = Math.max(Math.max(wCu, wSc), Math.max(wSt, wNs));
            gl = best == wNs ? 4 : best == wSt ? 3 : best == wSc ? 2 : 1;
        }
        int gm = a2 > 0.1 ? (a2 > 0.6 && (qt2 - qv2 + qi2) * m2 > 0.02 ? 2 : 1) : (lens > 0.3 ? 3 : 0);
        if (lens > 0.3 && gm != 2) gm = 3;
        int gh = a3 > 0.1 ? (a3 > 0.8 && tau3 > 0.3 ? 2 : 1) : 0;   // Cs: a sheet thick enough to see (halo)

        // ---- write back ----
        st[AT] = (float) at;
        st[Q] = (float) (q * 1e3);
        st[H] = (float) h;
        st[QT2] = (float) (Math.max(0, qt2) * 1e3);
        st[QI2] = (float) (Math.max(0, qi2) * 1e3);
        st[QV3] = (float) (Math.max(0, qv3) * 1e3);
        st[QI3] = (float) (Math.max(0, qi3) * 1e3);
        st[S] = (float) sc;
        st[C] = sat(low);
        st[R] = sat(Math.sqrt(pmm / 8.0));
        st[M] = sat(Math.max(a2, 0.6 * lens));
        st[I] = sat(Math.max(a3, 0.85 * sc * (zEl > z3b ? 1 : 0)));
        st[FORM] = (float) form;
        st[STREETS] = streets;
        st[OPEN] = open;
        st[WAVES] = waves;
        st[LENS] = lens;
        st[CAPE] = (float) cape;
        st[CIN] = (float) Math.min(1000, cin);   // no free convection at all: reported as 1000
        double top = sc > 0.05 && !Double.isNaN(zEl) ? Math.min(zt + 2500, zEl + 0.5 * Math.sqrt(2 * cape) / 0.02)
                : a2 > 0.3 ? z2t : low > 0.05 ? Math.max(zTop, zLcl + 300) : Double.NaN;
        st[TOP] = (float) top;
        st[PMM] = (float) pmm;
        st[PCONV] = (float) (pConv * 3600);
        st[WNOSE] = warmNose;
        st[CLAYER] = coldLayer;
        st[SNOWF] = snowF;
        st[FRZ] = (float) (Double.isNaN(zFrz) ? zg : zFrz);
        st[RHMID] = (float) Math.min(1, rh2);
        st[INV] = (float) inv;
        st[BASE] = (float) (low > 0.05 ? Math.min(zLcl, zTop) : a2 > 0.05 ? z2b : Double.NaN);
        st[DIURN] = (float) swing;
        st[GENUS] = gl + 8 * gm + 64 * gh;
        st[LWP] = (float) (ql1 * rhoBl * depth1 + Math.max(0, qt2 - qv2) * m2);
        st[IWP] = (float) (qi2 * m2 + qi3 * m3);
    }

    /** Sea surface under the cell (°C): the climate's sea with its season and 30 % of the spells (as the legacy sim). */
    static double surfaceTempSea(float[][] f, int k, float tclim) {
        return tclim + f[F_SSEA][k] + 0.3f * (f[F_ANOM][k] - f[F_DIUR][k] - f[F_SEAS][k]);
    }
}
