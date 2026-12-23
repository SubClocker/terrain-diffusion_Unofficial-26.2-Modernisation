package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;

import java.util.concurrent.ConcurrentHashMap;

/**
 * The effective latitude φ_eff of the climate sun (WP2 S0, D3), server side, in world metres. The world has no latitude;
 * a place's φ_eff comes from its climate (sea-level mean temperature and seasonal amplitude, {@link Seasons#phiEff}),
 * smoothed over a disc of radius {@link #RADIUS_M} (full width at half weight 680 km, so ≥ 500 km), so the sun changes
 * smoothly as a player walks or flies and never flickers.
 *
 * <p><b>Source.</b> The large-scale climate the terrain model is conditioned on ({@code WorldPipeline.conditioningClimate}):
 * deterministic per seed, defined everywhere, and free (no model run, nothing waits for the inference thread). The
 * model's own coarse climate follows it with local departures, which the 500 km smoothing averages out; S0 measures the
 * agreement (scratchpad s0.txt). Sea cells carry no climate signal (the model's climate is a land climate), so they get
 * no weight: over the sea φ_eff is the smoothed value of the land in reach, and far out at sea (no land within
 * {@link #RADIUS_M}) it relaxes to {@link #PHI_SEA}.
 *
 * <p><b>Structure.</b> Nodes of 16 × 16 coarse cells (122.9 km) hold the land-mean φ and the land fraction; the
 * smoothed field is evaluated on the coarse-cell lattice (7.68 km) with a compact C² kernel (1 − r²/R²)³ and
 * interpolated bilinearly between lattice points. Values are cached; any thread; allocation-free after warm-up.
 *
 * <p><b>Range.</b> Up to the pole ({@link SunModel#PHI_MAX}): {@link Seasons#phiEff} passes 70° only for ice-cap
 * climates (Eureka-like, sea-level mean below about −15 °C with a large seasonal swing, 75-80°; an Antarctic plateau
 * near 90°), and those then get their months of polar day and night. The config key
 * {@code weather.sun.max_latitude} (default 90; 70 restores the earlier cap) lowers it, on planets too.
 *
 * <p>Override ({@code /td-weather sun phi <deg>}): a fixed φ_eff everywhere, for tests and screenshots.
 */
public final class SunField {
    private SunField() {}

    /** Kernel radius (m): weight (1 − r²/R²)³, zero beyond. FWHM 2·0.454·R = 681 km. */
    public static final double RADIUS_M = 750_000.0;
    /** φ_eff far out at sea (degrees). */
    public static final double PHI_SEA = 45.0;
    /** Coarse cells per node side. */
    static final int NODE_CELLS = 16;

    private static final double CELL_M = HydroNetwork.CELL * (double) WorldPipelineModelConfig.nativeResolution();
    private static final double NODE_M = NODE_CELLS * CELL_M;
    private static final int NODE_REACH = (int) Math.ceil(RADIUS_M / NODE_M) + 1;
    /** Background weight: 1 % of a full-land disc's total kernel weight, at PHI_SEA. */
    private static final double W0 = 0.01 * (Math.PI * RADIUS_M * RADIUS_M / 4.0) / (NODE_M * NODE_M);

    /** Node key → {land-mean φ (deg), land fraction}. */
    private static final ConcurrentHashMap<Long, float[]> NODES = WorldCaches.kept(new ConcurrentHashMap<>());
    /** Lattice key → smoothed φ (deg). */
    private static final ConcurrentHashMap<Long, Float> LATTICE = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final int LATTICE_MAX = 400_000;

    private static volatile double override = Double.NaN;
    /** Highest |φ| (degrees) the sun may take ({@code weather.sun.max_latitude}). */
    private static volatile double maxLatitude = SunModel.PHI_MAX;
    /** Counts for /td-weather perf: nodes built, lattice points built, nanoseconds spent. */
    private static volatile long nodesBuilt, latticeBuilt, nanos;

    /** Forget everything (server stop, world switch). */
    public static void reset() {
        NODES.clear();
        LATTICE.clear();
    }

    /** The highest |φ| the sun may take (degrees, 0..90; config {@code weather.sun.max_latitude}). */
    public static void setMaxLatitude(double deg) {
        maxLatitude = Double.isNaN(deg) ? SunModel.PHI_MAX : Math.max(0.0, Math.min(SunModel.PHI_MAX, deg));
    }

    public static double maxLatitude() {
        return maxLatitude;
    }

    private static double cap(double phiDeg) {
        double m = maxLatitude;
        return SunModel.clampPhi(Math.max(-m, Math.min(m, phiDeg)));
    }

    /** A fixed φ_eff everywhere (NaN: off). */
    public static void setOverride(double phiDeg) {
        override = Double.isNaN(phiDeg) ? Double.NaN : SunModel.clampPhi(phiDeg);
    }

    public static double override() {
        return override;
    }

    /** Smoothed φ_eff (degrees, capped at the configured maximum latitude) at world metres (x, z). Any thread. */
    public static double phi(double xM, double zM) {
        double o = override;
        if (!Double.isNaN(o)) return o;
        return phiWorld(xM, zM);
    }

    /** {@link #phi} without the test override: the world's own φ_eff, for world generation (a pure function of the world). */
    public static double phiWorld(double xM, double zM) {
        double planet = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(zM);
        if (!Double.isNaN(planet)) return cap(planet);   // a planet: its true latitude
        double u = xM / CELL_M, v = zM / CELL_M;          // lattice coordinates (cell corners)
        long i0 = (long) Math.floor(u), k0 = (long) Math.floor(v);
        double fu = u - i0, fv = v - k0;
        double a = lattice(i0, k0), b = lattice(i0 + 1, k0), c = lattice(i0, k0 + 1), d = lattice(i0 + 1, k0 + 1);
        double p = (a * (1 - fu) + b * fu) * (1 - fv) + (c * (1 - fu) + d * fu) * fv;
        return cap(p);
    }

    /** {φ, dφ/dx, dφ/dz} (degrees and degrees per metre) at (x, z), by central differences over ±10 km. */
    public static double[] phiAndGradient(double xM, double zM) {
        double h = 10_000.0;
        double p = phi(xM, zM);
        double gx = (phi(xM + h, zM) - phi(xM - h, zM)) / (2 * h);
        double gz = (phi(xM, zM + h) - phi(xM, zM - h)) / (2 * h);
        return new double[]{p, gx, gz};
    }

    private static long key(long a, long b) {
        return (a << 32) ^ (b & 0xffffffffL);
    }

    /** Smoothed φ at lattice point (column ix, row iz) = world (ix·CELL_M, iz·CELL_M). */
    private static double lattice(long ix, long iz) {
        long k = key(ix, iz);
        Float f = LATTICE.get(k);
        if (f != null) return f;
        int world = WorldCaches.number();
        long t0 = System.nanoTime();
        double x = ix * CELL_M, z = iz * CELL_M;
        long nx = (long) Math.floor(x / NODE_M), nz = (long) Math.floor(z / NODE_M);
        double sw = W0, s = W0 * PHI_SEA;
        double r2max = RADIUS_M * RADIUS_M;
        boolean any = false;
        for (long j = nz - NODE_REACH; j <= nz + NODE_REACH; j++) {
            for (long i = nx - NODE_REACH; i <= nx + NODE_REACH; i++) {
                double cx = (i + 0.5) * NODE_M - x, cz = (j + 0.5) * NODE_M - z;
                double r2 = cx * cx + cz * cz;
                if (r2 >= r2max) continue;
                float[] n = node(i, j);
                if (n == null) continue;
                any = true;
                double q = 1.0 - r2 / r2max, w = q * q * q * n[1];
                sw += w;
                s += w * n[0];
            }
        }
        double val = s / sw;
        if (any) {   // nothing known yet (no pipeline): don't cache the sea default
            if (LATTICE.size() > LATTICE_MAX) LATTICE.clear();
            WorldCaches.put(LATTICE, k, (float) val, world);
            latticeBuilt++;
        }
        nanos += System.nanoTime() - t0;
        return val;
    }

    /** Node (column i, row j) of 16 × 16 coarse cells: {land-mean φ, land fraction}; null while no pipeline exists. */
    private static float[] node(long i, long j) {
        long k = key(i, j);
        float[] n = NODES.get(k);
        if (n != null) return n;
        int world = WorldCaches.number();
        int ci0 = (int) (j * NODE_CELLS), cj0 = (int) (i * NODE_CELLS);
        float[][] c = LocalTerrainProvider.conditioningClimate(ci0, cj0, ci0 + NODE_CELLS, cj0 + NODE_CELLS);
        if (c == null) return null;
        n = nodeValue(c);
        WorldCaches.put(NODES, k, n, world);
        nodesBuilt++;
        return n;
    }

    /** {land-mean φ_eff, land fraction} of a block of conditioning climate ({@code conditioningClimate} layout). */
    public static float[] nodeValue(float[][] c) {
        int m = c[0].length, land = 0;
        double sum = 0;
        for (int q = 0; q < m; q++) {
            float elev = c[0][q];
            if (!(elev > 0f)) continue;
            sum += cellPhi(elev, c[1][q], c[2][q], c[3][q]);
            land++;
        }
        return new float[]{land == 0 ? (float) PHI_SEA : (float) (sum / land), land / (float) m};
    }

    /** Unsmoothed φ_eff of one land cell (Seasons, the seasonal authority). */
    public static double cellPhi(float elevM, float tempC, float tStd, float precipMm) {
        float a = Seasons.climateAmplitude(tStd, tempC, precipMm, elevM);
        return Seasons.phiEff(Seasons.t0(tempC, elevM), a);
    }

    /** "nodes N, lattice M, X ms" for /td-weather perf. */
    public static String stats() {
        return "sun field: " + NODES.size() + " nodes (" + nodesBuilt + " built), " + LATTICE.size() + " lattice points ("
                + latticeBuilt + " built), " + String.format("%.1f", nanos / 1e6) + " ms total"
                + (Double.isNaN(override) ? "" : ", override " + override + " deg");
    }
}
