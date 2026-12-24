package com.github.xandergos.terraindiffusionmc.weather.planet;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

/** The planet's general circulation model over a made-up planet, for the golden check. */
public final class GcmParts {
    /** The whole state and a published snapshot after some days from rest. */
    public static Object run(long seed, double day, int days) throws IOException {
        double[] lat = new Spectral(Gcm.TRUNC, Gcm.NLON, Gcm.NLAT, 6.371e6).latDeg;
        int n = Gcm.NLON * Gcm.NLAT;
        double[] mask = new double[n], phi0 = new double[n], swav = new double[n], alb0 = new double[n], tAir = new double[n],
                pr = new double[n];
        boolean[] ice = new boolean[n];
        float[][] tLand = new float[GcmBoundary.NPENT][n], tSea = new float[GcmBoundary.NPENT][n],
                seaIce = new float[GcmBoundary.NPENT][n];
        for (int r = 0; r < Gcm.NLAT; r++)
            for (int c = 0; c < Gcm.NLON; c++) {
                int j = r * Gcm.NLON + c;
                double la = Math.toRadians(lat[r]), lo = 2 * Math.PI * c / Gcm.NLON;
                double land = Math.sin(2 * lo + 1) * Math.cos(3 * la) + 0.4 * Math.sin(5 * lo - la);
                mask[j] = Math.max(0, Math.min(1, 2 * land));
                phi0[j] = 9.81 * 2500 * mask[j] * Math.max(0, Math.sin(7 * lo) * Math.cos(5 * la));
                ice[j] = mask[j] > 0.5 && Math.abs(lat[r]) > 70;
                swav[j] = 0.3 + 0.3 * Math.cos(4 * la);
                alb0[j] = ice[j] ? 0.6 : 0.2;
                tAir[j] = 28 - 50 * Math.pow(Math.sin(la), 2);
                pr[j] = 900;
                for (int p = 0; p < GcmBoundary.NPENT; p++) {
                    double season = Math.sin(la) * Math.cos(2 * Math.PI * (p * 5 - 200) / 365.0);
                    tLand[p][j] = (float) (273.15 + tAir[j] + 18 * season - 0.006 * phi0[j] / 9.81);
                    tSea[p][j] = (float) (tAir[j] + 3 * season);
                    seaIce[p][j] = Math.max(0f, Math.min(1f, -tSea[p][j] / 5));
                }
            }
        Gcm g = new Gcm(GcmBoundary.restore(Gcm.NLON, lat, mask, phi0, swav, alb0, ice, tLand, tSea, seaIce, tAir, pr), 6.371e6, 7.292e-5);
        g.initRest(day, seed);
        double[] rain = new double[n];
        for (int s = 0; s < days * Gcm.STEPS_PER_DAY; s++) {
            g.step();
            for (int j = 0; j < n; j++) rain[j] += g.precip(j);
        }
        if (!g.healthy()) throw new IllegalStateException("the model blew up");
        ByteArrayOutputStream state = new ByteArrayOutputStream();
        g.write(new DataOutputStream(state));
        return List.of(state.toByteArray(), rain, GcmSnapshot.of(g, new double[Gcm.NLAT]));
    }

    private GcmParts() {
    }
}
