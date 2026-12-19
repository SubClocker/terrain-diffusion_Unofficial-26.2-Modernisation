package com.github.xandergos.terraindiffusionmc.hydro;

/**
 * Physics-based meander migration after Howard & Knutson (1984), ported from the meanderpy
 * model (zsylvester/meanderpy).
 *
 * <p>A river bend migrates sideways at a rate proportional to its curvature, but the migration
 * at any point also depends on the curvature upstream: the flow reflects off the outer bank and
 * pulls the bend downstream. Howard & Knutson express this as a weighted sum of upstream
 * curvatures with an exponential kernel:
 *
 * <pre>
 *   curv(i)  = (dx*d2y - dy*d2x) / (dx^2 + dy^2)^(3/2)     geometric curvature (1/m)
 *   R0(i)    = kl * W * curv(i)                             nominal migration rate
 *   R1(i)    = omega * R0(i) + gamma * sum_j(R0(j) * exp(-alpha * s(i,j))) / sum_j(exp(-alpha * s(i,j)))
 *                                                               j upstream of i, s = distance along channel
 *   move(i)  = R1(i) * dt  perpendicular to the local channel direction
 * </pre>
 *
 * <p>Defaults from meanderpy: {@code omega = -1.0}, {@code gamma = 2.5}, {@code alpha ~ 2-3}.
 * The model is applied as a single migration step on the river centerline; the terrain carver
 * then reads the shifted centerline and deposits a point bar on the inner bend and erodes the
 * outer (cut) bank.
 */
public final class MeanderMigration {
    /** Howard-Knutson constant omega (default -1.0 in meanderpy). */
    public double omega = -1.0;
    /** Howard-Knutson constant gamma (default 2.5 in meanderpy). */
    public double gamma = 2.5;
    /** Exponential kernel decay alpha (meanderpy uses ~2-3; tuned for voxel scales). */
    public double alpha = 2.5;
    /** Migration rate constant kl (dimensionless; meanderpy uses ~0.1-1.0 per year). */
    public double kl = 0.3;
    /** Migration step size (fraction of channel width to move per application). */
    public double dt = 0.15;
    /** Minimum channel width (m) below which meander migration is skipped. */
    public double minWidth = 30.0;
    /** Maximum migration per step, in channel widths. */
    public double maxMigrationWidths = 0.5;

    /**
     * Computes the geometric curvature of a polyline centerline.
     *
     * <p>Uses central differences: first derivative dx ≈ (x[i+1]-x[i-1])/(2h), second derivative
     * d2x ≈ (x[i+1]-2x[i]+x[i-1])/h². The h factors cancel in the curvature formula except for a
     * factor of 4: κ = 4(dx·d2y - dy·d2x) / (dx² + dy²)^(3/2).
     *
     * @param x x-coordinates (e.g. columns)
     * @param y y-coordinates (e.g. rows)
     * @return curvature at each interior point (1/m); endpoints get 0
     */
    public static float[] computeCurvature(float[] x, float[] y) {
        int n = x.length;
        float[] curv = new float[n];
        for (int i = 1; i < n - 1; i++) {
            float dx = x[i + 1] - x[i - 1];
            float dy = y[i + 1] - y[i - 1];
            float d2x = x[i + 1] - 2f * x[i] + x[i - 1];
            float d2y = y[i + 1] - 2f * y[i] + y[i - 1];
            double denom = Math.pow(dx * dx + dy * dy, 1.5);
            if (denom > 1e-10) {
                curv[i] = (float) (4.0 * (dx * d2y - dy * d2x) / denom);
            }
        }
        return curv;
    }

    /**
     * Computes the Howard-Knutson migration rate at each point.
     *
     * @param curv    geometric curvature (1/m) from {@link #computeCurvature}
     * @param width   channel width at each point (m)
     * @param ds      distance between consecutive points (m)
     * @return migration rate at each point (dimensionless, to be scaled by dt)
     */
    public float[] computeMigrationRate(float[] curv, float[] width, float[] ds) {
        int n = curv.length;
        float[] R0 = new float[n];
        for (int i = 0; i < n; i++) {
            R0[i] = (float) (kl * width[i] * curv[i]);
        }
        float[] R1 = new float[n];
        int pad = Math.min(n / 4, 20); // padding at upstream end
        int pad1 = Math.max(5, pad / 10);
        for (int i = pad1; i < n - pad; i++) {
            // distance backwards along centerline from point i
            double[] si2 = new double[i + 1];
            double acc = 0;
            si2[0] = 0;
            for (int j = 1; j <= i; j++) {
                acc += ds[i - j];
                si2[j] = acc;
            }
            // convolution kernel G = exp(-alpha * s)
            double sumG = 0, sumRG = 0;
            for (int j = 0; j <= i; j++) {
                double G = Math.exp(-alpha * si2[j]);
                sumG += G;
                sumRG += R0[i - j] * G;
            }
            R1[i] = (float) (omega * R0[i] + gamma * sumRG / (sumG > 1e-10 ? sumG : 1.0));
        }
        // copy R0 to edges where the convolution wasn't computed
        for (int i = 0; i < pad1; i++) R1[i] = R0[i];
        for (int i = n - pad; i < n; i++) R1[i] = R0[i];
        return R1;
    }

    /**
     * Migrates a river centerline one step using Howard-Knutson physics.
     *
     * @param x       x-coordinates (columns), modified in place
     * @param y       y-coordinates (rows), modified in place
     * @param width   channel width at each point (m)
     * @param sampleSpacing spacing between samples in metres
     */
    public void migrate(float[] x, float[] y, float[] width, double sampleSpacing) {
        int n = x.length;
        if (n < 5) return;
        float[] ds = new float[n];
        for (int i = 1; i < n; i++) {
            ds[i] = (float) (Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]) * sampleSpacing);
        }
        float[] curv = computeCurvature(x, y);
        float[] R1 = computeMigrationRate(curv, width, ds);
        float[] nx = x.clone();
        float[] ny = y.clone();
        for (int i = 1; i < n - 1; i++) {
            if (width[i] < minWidth) continue;
            // local tangent and normal
            float tx = x[i + 1] - x[i - 1];
            float ty = y[i + 1] - y[i - 1];
            float tlen = (float) Math.hypot(tx, ty);
            if (tlen < 1e-6f) continue;
            tx /= tlen;
            ty /= tlen;
            // normal (perpendicular, pointing to the left of flow direction)
            float nx_dir = -ty;
            float ny_dir = tx;
            // migration distance: R1 * dt * width, capped
            double mig = R1[i] * dt * width[i];
            double maxMig = maxMigrationWidths * width[i];
            if (mig > maxMig) mig = maxMig;
            if (mig < -maxMig) mig = -maxMig;
            nx[i] = (float) (x[i] + mig * nx_dir / sampleSpacing);
            ny[i] = (float) (y[i] + mig * ny_dir / sampleSpacing);
        }
        System.arraycopy(nx, 0, x, 0, n);
        System.arraycopy(ny, 0, y, 0, n);
    }

    /**
     * Computes point-bar deposition and cut-bank erosion heights along a migrated centerline.
     * Returns a delta height field: positive on the inner bend (deposition), negative on the
     * outer bend (erosion).
     *
     * @param x       centerline x-coordinates after migration
     * @param y       centerline y-coordinates after migration
     * @param width   channel width (m)
     * @param sampleSpacing spacing between samples (m)
     * @param gridWidth  width of the output grid (columns)
     * @param gridHeight height of the output grid (rows)
     * @param originX    x-coordinate of grid column 0
     * @param originY    y-coordinate of grid row 0
     * @return delta heights, row-major gridHeight x gridWidth
     */
    public static float[] computePointBarDelta(float[] x, float[] y, float[] width,
                                                double sampleSpacing, int gridWidth, int gridHeight,
                                                int originX, int originY) {
        float[] delta = new float[gridWidth * gridHeight];
        int n = x.length;
        for (int i = 1; i < n - 1; i++) {
            float tx = x[i + 1] - x[i - 1];
            float ty = y[i + 1] - y[i - 1];
            float tlen = (float) Math.hypot(tx, ty);
            if (tlen < 1e-6f) continue;
            tx /= tlen;
            ty /= tlen;
            float nx_dir = -ty;
            float ny_dir = tx;
            // curvature sign determines inner/outer bank
            float dx = x[i + 1] - x[i - 1];
            float dy = y[i + 1] - y[i - 1];
            float d2x = x[i + 1] - 2f * x[i] + x[i - 1];
            float d2y = y[i + 1] - 2f * y[i] + y[i - 1];
            double denom = Math.pow(dx * dx + dy * dy, 1.5);
            float curv = denom > 1e-10 ? (float) (4.0 * (dx * d2y - dy * d2x) / denom) : 0f;
            // inner bank (point bar): opposite to curvature direction
            // outer bank (cut bank): same direction as curvature
            float barHeight = Math.min(2.0f, Math.abs(curv) * width[i] * 0.5f);
            // deposit on inner bend, erode on outer bend
            int halfW = (int) (width[i] / sampleSpacing);
            for (int off = -halfW; off <= halfW; off++) {
                int gx = (int) (x[i] + nx_dir * off) - originX;
                int gy = (int) (y[i] + ny_dir * off) - originY;
                if (gx < 0 || gx >= gridWidth || gy < 0 || gy >= gridHeight) continue;
                float t = off / (float) (halfW + 1);
                // inner bank (sign of curv * off < 0): deposition
                // outer bank (sign of curv * off > 0): erosion
                float side = curv * off;
                if (side < 0) {
                    delta[gy * gridWidth + gx] += barHeight * (1f - Math.abs(t)) * 0.3f;
                } else if (side > 0) {
                    delta[gy * gridWidth + gx] -= barHeight * (1f - Math.abs(t)) * 0.2f;
                }
            }
        }
        return delta;
    }
}
