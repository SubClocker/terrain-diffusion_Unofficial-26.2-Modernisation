package com.github.xandergos.terraindiffusionmc.weather.planet;

/**
 * The GCM's state at one model time, as the regional weather reads it: winds at 850, 500 and 250 hPa and near the
 * ground (m/s, east and north), precipitation (mm/day, the model's own, before bias correction), mean-sea-level pressure
 * (hPa), total cloud cover (0-1), near-surface air temperature (degC), the 500 hPa vertical velocity omega (Pa/s,
 * negative rising) and the relative humidity of the lowest level (σ 0.95), at 500 and at 300 hPa on the GCM grid, plus the texture displacement of each grid row (world metres moved east by the
 * row's zonal-mean 850 hPa wind since the model started; see {@link GcmView#textureShift}).
 */
public record GcmSnapshot(double days, float[] u850, float[] v850, float[] u500, float[] v500, float[] u250,
                          float[] v250, float[] u0, float[] v0, float[] precip, float[] mslp, float[] cloud,
                          float[] t2, float[] omega500, float[] rhLow, float[] rh500, float[] rh300,
                          double[] rowShift) {

    /** A snapshot of the model's current grid state (the grid fields must hold it: {@link Gcm#diagnose}). */
    static GcmSnapshot of(Gcm g, double[] rowShift) {
        int n = g.ngp;
        float[] u850 = new float[n], v850 = new float[n], u500 = new float[n], v500 = new float[n], u250 = new float[n],
                v250 = new float[n], u0 = new float[n], v0 = new float[n], pr = new float[n], sl = new float[n],
                cl = new float[n], t2 = new float[n], om = new float[n], rl = new float[n], r5 = new float[n],
                r3 = new float[n];
        SpeedyPhysics p = g.ph;
        double p0 = SpeedyPhysics.P0;
        for (int j = 0; j < n; j++) {
            u850[j] = (float) g.atPressure(g.gu, j, 85000);
            v850[j] = (float) g.atPressure(g.gv, j, 85000);
            u500[j] = (float) g.atPressure(g.gu, j, 50000);
            v500[j] = (float) g.atPressure(g.gv, j, 50000);
            u250[j] = (float) g.atPressure(g.gu, j, 25000);
            v250[j] = (float) g.atPressure(g.gv, j, 25000);
            u0[j] = (float) p.u0[j];
            v0[j] = (float) p.v0[j];
            pr[j] = (float) g.precip(j);
            sl[j] = (float) (g.mslp(j) / 100.0);
            cl[j] = (float) Math.min(1.0, p.cloudc[j] + p.clstr[j] * (1 - p.cloudc[j]));
            t2[j] = (float) (p.t0[j] - 273.15);
            om[j] = (float) (g.omega(j, 50000) * p0);
            rl[j] = (float) g.relHumidity(j, Gcm.NLEV - 1);
            r5[j] = (float) g.relHumidityAt(j, 50000);
            r3[j] = (float) g.relHumidityAt(j, 30000);
        }
        return new GcmSnapshot(g.days, u850, v850, u500, v500, u250, v250, u0, v0, pr, sl, cl, t2, om, rl, r5, r3,
                rowShift.clone());
    }
}
