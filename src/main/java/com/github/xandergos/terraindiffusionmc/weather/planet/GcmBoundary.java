package com.github.xandergos.terraindiffusionmc.weather.planet;

import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.weather.SeaSurface;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.stream.IntStream;

/**
 * The GCM's lower boundary, built from the planet's own large-scale climate map ({@link PlanetMap#trueClimate}) on the
 * GCM's Gaussian grid: land fraction, mean orography, the land-temperature and sea-surface climatologies through the
 * year (the mod's own seasonal cycles: {@link Seasons#tempOffset} on land, {@link SeaSurface} at sea, half a year
 * apart in the south), sea ice, snow cover, the bare-land albedo and the soil-water availability.
 *
 * <p>SPEEDY reads all of these from observed climatologies. The planet has none, so the last three are priors from the
 * map's own climate, stated here so they can be checked: <ul>
 * <li>snow cover: 1 when the day's land temperature is below -3 degC, 0 above +2 degC, linear between; permanent ice
 * sheets (annual mean below -12 degC) are snow-covered all year;</li>
 * <li>bare-land albedo: 0.13 (forest) to 0.33 (desert) from the humidity index P/PET (Seasons#humidityIndex);</li>
 * <li>soil-water availability (SPEEDY's SWAV, 0 at the wilting point, 1 at field capacity) from the same index;</li>
 * <li>the sea's surface temperature and ice are those of {@link SeaSurface} under the map's sea-level air (SPEEDY: ice
 * albedo 0.6).</li></ul>
 */
public final class GcmBoundary {
    /** Pentads in the seasonal tables. */
    static final int NPENT = 73;
    final int nlon, nlat, ngp;
    final double[] latDeg;
    /** Land fraction, mean orography geopotential (m^2/s^2), soil-water availability, bare-land albedo. */
    final double[] fmask, phi0, swav, alb0;
    final boolean[] landIce;
    /** Spectrally truncated orography (set by the model). */
    double[] phis, phisR, phisI;
    /** Land temperature at the GCM's orography height (K), the sea's surface (degC, water and ice) and share of ice, per pentad. */
    final float[][] tLand, tSea, seaIce;
    /** Annual-mean map near-surface air temperature (degC, at the GCM's orography) and precipitation (mm/yr). */
    final double[] tAirAnn, precipAnn;
    /** Near-surface air temperature the optional nudging relaxes to (K), refreshed with the surface. */
    double[] t2Target;

    private GcmBoundary(int nlon, double[] latDeg) {
        this.nlon = nlon;
        this.nlat = latDeg.length;
        this.latDeg = latDeg;
        ngp = nlon * nlat;
        fmask = new double[ngp];
        phi0 = new double[ngp];
        swav = new double[ngp];
        alb0 = new double[ngp];
        landIce = new boolean[ngp];
        tLand = new float[NPENT][ngp];
        tSea = new float[NPENT][ngp];
        seaIce = new float[NPENT][ngp];
        tAirAnn = new double[ngp];
        precipAnn = new double[ngp];
        t2Target = new double[ngp];
    }

    /** A boundary from its stored fields (the cache written at world creation). */
    static GcmBoundary restore(int nlon, double[] latDeg, double[] fmask, double[] phi0, double[] swav, double[] alb0,
                               boolean[] landIce, float[][] tLand, float[][] tSea, float[][] seaIce, double[] tAirAnn, double[] precipAnn) {
        GcmBoundary b = new GcmBoundary(nlon, latDeg);
        System.arraycopy(fmask, 0, b.fmask, 0, b.ngp);
        System.arraycopy(phi0, 0, b.phi0, 0, b.ngp);
        System.arraycopy(swav, 0, b.swav, 0, b.ngp);
        System.arraycopy(alb0, 0, b.alb0, 0, b.ngp);
        System.arraycopy(landIce, 0, b.landIce, 0, b.ngp);
        System.arraycopy(tAirAnn, 0, b.tAirAnn, 0, b.ngp);
        System.arraycopy(precipAnn, 0, b.precipAnn, 0, b.ngp);
        for (int k = 0; k < NPENT; k++) {
            System.arraycopy(tLand[k], 0, b.tLand[k], 0, b.ngp);
            System.arraycopy(tSea[k], 0, b.tSea[k], 0, b.ngp);
            System.arraycopy(seaIce[k], 0, b.seaIce[k], 0, b.ngp);
        }
        return b;
    }

    static double sm(double x, double a, double b) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /**
     * The boundary from a planet map: each GCM cell averages {@code sub x sub} samples of the map (plain means for the
     * land fraction and orography, land samples for the land climate, sea samples for the sea).
     */
    public static GcmBoundary fromPlanet(PlanetMap pm, int nlon, double[] latDeg, int sub) {
        GcmBoundary b = new GcmBoundary(nlon, latDeg);
        int nlat = latDeg.length, nc = WorldPlanet.PERIOD_CELLS;
        double g = SpeedyPhysics.GG;
        IntStream.range(0, nlat).parallel().forEach(jl -> {
            double latN = jl == 0 ? 90 : 0.5 * (latDeg[jl - 1] + latDeg[jl]);
            double latS = jl == nlat - 1 ? -90 : 0.5 * (latDeg[jl] + latDeg[jl + 1]);
            double[] sLat = new double[sub];
            for (int s = 0; s < sub; s++) sLat[s] = latN + (latS - latN) * (s + 0.5) / sub;
            int n = sub * sub;
            float[] el = new float[n], ta = new float[n], sd = new float[n], pr = new float[n];
            double[] wS = new double[n];
            for (int i = 0; i < nlon; i++) {
                int j = jl * nlon + i;
                int q = 0;
                for (int sa = 0; sa < sub; sa++) {
                    double row = WorldPlanet.rowOfLatitude(sLat[sa]);
                    for (int sb = 0; sb < sub; sb++) {
                        double lon = 360.0 * (i - 0.5 + (sb + 0.5) / sub) / nlon;
                        double col = lon / 360.0 * nc;
                        int ci = (int) Math.floor(row), cj = (int) Math.floor(col);
                        float[][] v = pm.trueClimate(ci, cj, ci + 1, cj + 1);
                        el[q] = v[0][0];
                        ta[q] = v[1][0];
                        sd[q] = v[2][0];
                        pr[q] = v[3][0];
                        wS[q] = WorldPlanet.southWeight(sLat[sa]);
                        q++;
                    }
                }
                b.fill(j, el, ta, sd, pr, wS, g);
            }
        });
        return b;
    }

    /** One cell from its samples (elevation m, temperature at the ground degC, BIO4 x100, precipitation mm). */
    private void fill(int j, float[] el, float[] ta, float[] sd, float[] pr, double[] wS, double g) {
        int n = el.length, nLand = 0;
        double zMean = 0, pMean = 0;
        for (int q = 0; q < n; q++) {
            if (el[q] > 0) nLand++;
            zMean += Math.max(0f, el[q]);
            pMean += pr[q];
        }
        zMean /= n;
        pMean /= n;
        double fl = (double) nLand / n;
        // SPEEDY treats a cell under a third land as sea for the land model's purposes; keep the fraction for fluxes
        fmask[j] = fl < 0.1 ? 0 : fl > 0.9 ? 1 : fl;
        phi0[j] = g * zMean;
        precipAnn[j] = pMean;
        // land climate at the cell's mean orography (the map's own lapse rate from each sample's ground)
        double[] land = new double[NPENT], sea = new double[NPENT], ice = new double[NPENT];
        double tLandAnn = 0, tSeaAnn = 0, hiSum = 0;
        int nl = 0, ns = 0;
        for (int q = 0; q < n; q++) {
            float t = ta[q], p = pr[q], e = Math.max(0f, el[q]);
            if (!Float.isFinite(t)) continue;
            if (el[q] > 0) {
                double lapse = Math.max(-9.8, Math.min(-4.0, -6.5 + 0.0015 * p)) / 1000.0;
                double tz = t + lapse * (zMean - e);
                float ac = Seasons.climateAmplitude(sd[q], t, p, e);
                for (int k = 0; k < NPENT; k++) {
                    double doy = 5.0 * k + 2.5;
                    double off = (1 - wS[q]) * Seasons.tempOffset(doy, ac) + wS[q] * Seasons.tempOffset((doy + 182.5) % 365, ac);
                    land[k] += tz + off;
                }
                tLandAnn += tz;
                hiSum += Seasons.humidityIndex(p, t);
                nl++;
            } else {
                float air = Seasons.climateAmplitude(sd[q], t, p, 0);
                for (int k = 0; k < NPENT; k++) {
                    double doy = 5.0 * k + 2.5, south = (doy + 182.5) % 365;
                    sea[k] += (1 - wS[q]) * SeaSurface.surface(doy, t, air) + wS[q] * SeaSurface.surface(south, t, air);
                    ice[k] += (1 - wS[q]) * SeaSurface.ice(doy, t, air) + wS[q] * SeaSurface.ice(south, t, air);
                }
                tSeaAnn += t;
                ns++;
            }
        }
        if (nl == 0) {   // no land sample: a sea cell; a land climate for completeness (the sea's, lapsed)
            for (int k = 0; k < NPENT; k++) land[k] = (ns > 0 ? sea[k] / ns : 0) - 0.0065 * zMean;
            tLandAnn = (ns > 0 ? tSeaAnn / ns : 0) - 0.0065 * zMean;
            hiSum = 1;
            nl = 1;
        } else {
            for (int k = 0; k < NPENT; k++) land[k] /= nl;
            tLandAnn /= nl;
        }
        if (ns == 0) {   // all land: a sea climate for completeness (the land's at sea level)
            for (int k = 0; k < NPENT; k++) sea[k] = land[k] + 0.0065 * zMean;
            tSeaAnn = tLandAnn + 0.0065 * zMean;
        } else {
            for (int k = 0; k < NPENT; k++) {
                sea[k] /= ns;
                ice[k] /= ns;
            }
            tSeaAnn /= ns;
        }
        for (int k = 0; k < NPENT; k++) {
            tLand[k][j] = (float) (land[k] + 273.15);
            tSea[k][j] = (float) sea[k];
            seaIce[k][j] = (float) ice[k];
        }
        double hi = hiSum / nl;
        alb0[j] = 0.13 + 0.20 * (1 - sm(hi, 0.12, 0.65));
        swav[j] = Math.max(0.03, Math.min(1.0, (hi - 0.08) / 0.9));
        landIce[j] = fmask[j] > 0 && tLandAnn < -12;
        tAirAnn[j] = fmask[j] * tLandAnn + (1 - fmask[j]) * tSeaAnn;
    }

    /** The surface fields of day-of-year {@code doy} (0..365): land temperature K, SST K, albedos, snow cover. */
    void surface(double doy, double[] tland, double[] tsea, double[] albL, double[] albS, double[] snowc) {
        double x = (doy - 2.5) / 5.0;
        int k0 = (int) Math.floor(x);
        double f = x - k0;
        k0 = Math.floorMod(k0, NPENT);
        int k1 = (k0 + 1) % NPENT;
        for (int j = 0; j < ngp; j++) {
            double tl = tLand[k0][j] * (1 - f) + tLand[k1][j] * f;
            double ts = tSea[k0][j] * (1 - f) + tSea[k1][j] * f;   // degC
            double sice = seaIce[k0][j] * (1 - f) + seaIce[k1][j] * f;
            tsea[j] = 273.15 + ts;
            albS[j] = SpeedyPhysics.ALBSEA + sice * (SpeedyPhysics.ALBICE - SpeedyPhysics.ALBSEA);
            tland[j] = tl;
            double sn = landIce[j] ? 1.0 : Math.max(0, Math.min(1, (-(tl - 273.15) + 2.0) / 5.0));
            snowc[j] = sn;
            albL[j] = alb0[j] + sn * (SpeedyPhysics.ALBSN - alb0[j]);
            t2Target[j] = fmask[j] * tl + (1 - fmask[j]) * tsea[j];
        }
    }
}
