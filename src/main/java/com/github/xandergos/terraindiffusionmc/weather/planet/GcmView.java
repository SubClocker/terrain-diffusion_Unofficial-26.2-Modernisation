package com.github.xandergos.terraindiffusionmc.weather.planet;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * What the regional weather reads from the planet's GCM at one moment: the two published snapshots around it, blended
 * linearly in time, each read with a bicubic (Catmull-Rom) interpolation from the T30 Gaussian grid, at world metres.
 * Positions past a pole are read at their canonical place, with the wind turned round (the mirrored copy of the
 * planet runs the other way).
 *
 * <p>World coordinates: x east, z south, both in world metres. The planet's x covers the whole circumference at every
 * latitude, so an eastward ground speed u moves u / cos(latitude) world metres; the regional weather runs on the mod's
 * clock, 72 model seconds per game second (WP2 D1), so its steering (world metres per game second) is
 * 72 (u / cos(lat), -v).
 */
public final class GcmView {
    /** Model seconds per game second (WP2 D1). */
    public static final double TIME_LAPSE = 72.0;
    /** The east-west stretch of the world's x is capped here (cos(lat) >= 1/4, 75.5 degrees). */
    static final double MAX_STRETCH = 4.0;

    final GcmSnapshot a, b;
    final double w;
    final double[] latDeg;
    final int nlon, nlat;
    final float[] climPrecip;

    GcmView(GcmSnapshot a, GcmSnapshot b, double w, double[] latDeg, int nlon, float[] climPrecip) {
        this.a = a;
        this.b = b;
        this.w = w;
        this.latDeg = latDeg;
        this.nlon = nlon;
        this.nlat = latDeg.length;
        this.climPrecip = climPrecip;
    }

    /** Model time (days of the calendar) this view is for. */
    public double days() {
        return a.days() + w * (b.days() - a.days());
    }

    /** Grid position {fractional column, fractional row, latitude, sign (+1, or -1 past a pole)} of world metres. */
    double[] locate(double xM, double zM) {
        double mpb = WorldPlanet.metresPerBlock();
        double[] c = WorldPlanet.canonical(xM / mpb, zM / mpb);
        double lat = WorldPlanet.latitudeDeg(c[1]);
        double lon = 360.0 * WorldPlanet.wrap(c[0], WorldPlanet.periodBlocks()) / WorldPlanet.periodBlocks();
        double fi = lon / 360.0 * nlon;
        return new double[]{fi, rowOf(lat), lat, c[2] > 0.5 ? -1 : 1};
    }

    /** Fractional Gaussian row of a latitude (rows north to south; clamped at the outermost rows). */
    double rowOf(double lat) {
        if (lat >= latDeg[0]) return 0;
        if (lat <= latDeg[nlat - 1]) return nlat - 1;
        int lo = 0, hi = nlat - 1;
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (latDeg[m] >= lat) lo = m;
            else hi = m;
        }
        return lo + (latDeg[lo] - lat) / (latDeg[lo] - latDeg[hi]);
    }

    private static double cr(double p0, double p1, double p2, double p3, double t) {
        return p1 + 0.5 * t * (p2 - p0 + t * (2 * p0 - 5 * p1 + 4 * p2 - p3 + t * (3 * (p1 - p2) + p3 - p0)));
    }

    /** Bicubic Catmull-Rom of grid field f at (fi, fr): periodic in longitude, clamped in latitude. */
    double sample(float[] f, double fi, double fr) {
        int i1 = (int) Math.floor(fi), j1 = (int) Math.floor(fr);
        double tx = fi - i1, ty = fr - j1;
        double[] col = new double[4];
        for (int q = 0; q < 4; q++) {
            int j = Math.max(0, Math.min(nlat - 1, j1 - 1 + q));
            int o = j * nlon;
            col[q] = cr(f[o + Math.floorMod(i1 - 1, nlon)], f[o + Math.floorMod(i1, nlon)],
                    f[o + Math.floorMod(i1 + 1, nlon)], f[o + Math.floorMod(i1 + 2, nlon)], tx);
        }
        return cr(col[0], col[1], col[2], col[3], ty);
    }

    private double both(java.util.function.Function<GcmSnapshot, float[]> field, double fi, double fr) {
        double va = sample(field.apply(a), fi, fr);
        if (w <= 0 || a == b) return va;
        return va + w * (sample(field.apply(b), fi, fr) - va);
    }

    /** East-west world metres per ground metre at a latitude (capped). */
    static double stretch(double lat) {
        return Math.min(MAX_STRETCH, 1.0 / Math.max(1e-6, Math.cos(Math.toRadians(lat))));
    }

    /** The 850 hPa wind as the regional weather's steering (world metres per game second: x east, z south). */
    public double[] steering(double xM, double zM) {
        double[] g = locate(xM, zM);
        double u = both(GcmSnapshot::u850, g[0], g[1]), v = both(GcmSnapshot::v850, g[0], g[1]);
        double s = g[3] * TIME_LAPSE;
        return new double[]{s * u * stretch(g[2]), -s * v};
    }

    /** A pressure level's wind (hPa 850, 500 or 250; m/s, ground units: east, north) at world metres. */
    public double[] wind(double xM, double zM, int hPa) {
        double[] g = locate(xM, zM);
        java.util.function.Function<GcmSnapshot, float[]> fu, fv;
        switch (hPa) {
            case 500 -> {
                fu = GcmSnapshot::u500;
                fv = GcmSnapshot::v500;
            }
            case 250 -> {
                fu = GcmSnapshot::u250;
                fv = GcmSnapshot::v250;
            }
            case 0 -> {
                fu = GcmSnapshot::u0;
                fv = GcmSnapshot::v0;
            }
            default -> {
                fu = GcmSnapshot::u850;
                fv = GcmSnapshot::v850;
            }
        }
        return new double[]{g[3] * both(fu, g[0], g[1]), g[3] * both(fv, g[0], g[1])};
    }

    /** The near-surface wind (m/s; x east, z south: world axes, ground speed). */
    public double[] surfaceWind(double xM, double zM) {
        double[] u = wind(xM, zM, 0);
        return new double[]{u[0], -u[1]};
    }

    /** The GCM's own precipitation (mm/day) at world metres. */
    public double precipRaw(double xM, double zM) {
        double[] g = locate(xM, zM);
        return Math.max(0, both(GcmSnapshot::precip, g[0], g[1]));
    }

    /**
     * Precipitation (mm/day) bias-corrected to the place's own climate: the GCM's rate times the ratio of the place's
     * mean (the climate map's annual precipitation, mm) to the GCM's own climatological mean there (from its spin-up),
     * the ratio held to 1/4..4. Without a climatology the GCM's rate as it is.
     */
    public double precip(double xM, double zM, float localAnnualMm) {
        double[] g = locate(xM, zM);
        double p = Math.max(0, both(GcmSnapshot::precip, g[0], g[1]));
        if (climPrecip == null || Float.isNaN(localAnnualMm)) return p;
        double c = Math.max(0.05, sample(climPrecip, g[0], g[1]));
        double ratio = Math.max(0.25, Math.min(4.0, localAnnualMm / 365.0 / c));
        return p * ratio;
    }

    /** Relative humidity (0..1) of the GCM's lowest level (σ 0.95), at 500 and at 300 hPa, at world metres. */
    public double[] relHumidity(double xM, double zM) {
        double[] g = locate(xM, zM);
        return new double[]{clamp01(both(GcmSnapshot::rhLow, g[0], g[1])), clamp01(both(GcmSnapshot::rh500, g[0], g[1])),
                clamp01(both(GcmSnapshot::rh300, g[0], g[1]))};
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    /** Large-scale vertical velocity at 500 hPa (Pa/s, negative rising). */
    public double omega500(double xM, double zM) {
        double[] g = locate(xM, zM);
        return both(GcmSnapshot::omega500, g[0], g[1]);
    }

    /** Mean-sea-level pressure (hPa), total cloud cover, near-surface air temperature (degC) at world metres. */
    public double[] surface(double xM, double zM) {
        double[] g = locate(xM, zM);
        return new double[]{both(GcmSnapshot::mslp, g[0], g[1]), Math.max(0, Math.min(1, both(GcmSnapshot::cloud, g[0], g[1]))),
                both(GcmSnapshot::t2, g[0], g[1])};
    }

    /**
     * How far (world metres, east) the sub-grid weather textures have been carried at world z: the integral of the
     * zonal-mean 850 hPa wind of the latitude (stretched as the steering is), so the textures drift east in the
     * westerlies and west in the trades and the polar easterlies, and do not shear apart within a latitude.
     */
    public double textureShift(double zM) {
        double mpb = WorldPlanet.metresPerBlock();
        double[] c = WorldPlanet.canonical(0, zM / mpb);
        double fr = rowOf(WorldPlanet.latitudeDeg(c[1]));
        int j0 = (int) Math.floor(fr), j1 = Math.min(nlat - 1, j0 + 1);
        double t = fr - j0;
        double sa = a.rowShift()[j0] + t * (a.rowShift()[j1] - a.rowShift()[j0]);
        double sb = b.rowShift()[j0] + t * (b.rowShift()[j1] - b.rowShift()[j0]);
        double s = sa + w * (sb - sa);
        return c[2] > 0.5 ? -s : s;
    }
}
