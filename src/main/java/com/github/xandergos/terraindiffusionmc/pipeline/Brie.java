package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * BRIE, the Barrier-Inlet-Environment model of J. H. Nienhuis and J. Lorenzo-Trueba (2019, "Simulating barrier
 * island response to sea level rise with the barrier island and inlet environment (BRIE) model v1.0", Geoscientific
 * Model Development 12, 4013-4030), ported to Java line by line from the Python version of the model
 * (github.com/UNC-CECL/brie, {@code brie/brie.py}; MIT licence, copyright 2023 Katherine Anarde), which is itself a
 * translation of the original MATLAB code by Jaap Nienhuis.
 *
 * <p>The model is one-dimensional along the shore: {@link #ny} sections of {@link #dy} metres, each with the
 * position of the shoreface toe {@code x_t}, the ocean shoreline {@code x_s} and the back-barrier shoreline
 * {@code x_b} (metres landward from a fixed line), and the barrier height {@code h_b}. It couples
 * <ul>
 *   <li>the barrier model of Lorenzo-Trueba and Ashton (2014): overwash moves sand from the shoreface to the
 *   back of the barrier when the barrier is narrower than {@code w_b_crit} or lower than {@code h_b_crit}, and
 *   the shoreface relaxes towards its equilibrium slope (Ortiz and Ashton 2016);</li>
 *   <li>alongshore sediment transport after Ashton and Murray (2006), as an implicit shoreline diffusion with a
 *   diffusivity averaged over the wave climate;</li>
 *   <li>tidal inlets: a storm opens a breach every 10 years at the narrowest barrier section at least
 *   {@code Jmin / 2} from other inlets; an inlet stays open only while its cross-section is stable (Escoffier,
 *   with the explicit relation of the BRIE paper between tidal prism, basin geometry and inlet area); open
 *   inlets migrate with the alongshore drift and build flood-tidal deltas that are welded to the back of the
 *   barrier (Nienhuis and Ashton 2016).</li>
 * </ul>
 *
 * <p>Every equation, constant and default parameter is the original's; on the same initial shoreline and wave
 * angles it reproduces the Python model to 1e-7 m after 300 years, inlets included. Differences, all outside the
 * physics: the random generator (only used for the initial shoreline jitter and the wave angles when no angle
 * series is given), the periodic tridiagonal solve (Sherman-Morrison instead of a sparse LU; same system), and an
 * open inlet whose basin has filled up completely (zero cross-section) is closed, where the original stops with an
 * index error. The world
 * generator uses the static relations of this class ({@link #shorefaceDepth}, {@link #shorefaceSlopeEq},
 * {@link #inletEquilibrium}); the time-stepping model itself is used to check them and to measure the inlet
 * spacing the 2-D barrier pass reproduces (see {@link BarrierIslands}).
 */
public final class Brie {
    public static final double G = 9.81, RHO_W = 1025.0, SECONDS_PER_YEAR = 3600.0 * 24.0 * 365.0;
    /** Relative density of sand, suspended transport efficiency, shoreface friction factor. */
    public static final double R = 1.65, E_S = 0.01, C_S = 0.01;
    /** Inlet aspect ratio (sqrt of depth/width), equilibrium inlet velocity (m/s). */
    public static final double INLET_ASP = Math.sqrt(0.005), U_E = 1.0;
    public static final int INLET_MAX = 100;

    // ---- parameters (BRIE defaults) ----
    public double waveHeight = 1.0, wavePeriod = 10, waveAsym = 0.8, waveHigh = 0.2;
    public double slr = 2e-3, z = 10.0, wBCrit = 200.0, hBCrit = 2.0, qowMax = 20;
    public double a0 = 0.5, omega0 = 1.4e-4, marshCover = 0.5, bbDepth = 3.0, manN = 0.05, grainSize = 2e-4;
    public double sBackground = 1e-3, dy = 100.0, dt = 0.05, jMin = 10000.0;
    public int ny = 1000;

    // ---- dependent ----
    double k, vdMax, ws, dSf, z0, kSf, sSfEq, uEStar;
    int waveClimL;
    double[] angleArray, coastQs, coastDiff;

    // ---- state ----
    public double[] xT, xS, xB, hB, inletY, basinWidth;
    /** Open inlets: the cells of each (first cell first), in the model's list order. */
    public List<int[]> inletIdx = new ArrayList<>();
    int newInlet = -1;
    public int timeIndex = 1;
    public boolean drown;
    /** Per step: inlet cross-sections (m^2) of the open inlets, the last time they were computed. */
    public double[] lastAiEq = new double[0];
    /** Wave angles (degrees) per time index, or null to draw them from the wave climate. */
    public int[] waveAngles;
    private SplittableRandom rng;
    private double[] invCdfX, invCdfF;

    public Brie() {
    }

    /** Sets the dependent variables and the initial state; {@code xs} null draws the shoreline jitter. */
    public Brie init(double[] xs, long seed) {
        rng = new SplittableRandom(seed);
        k = alongshoreK();
        vdMax = wBCrit * hBCrit;
        ws = settlingVelocity(grainSize);
        z0 = 2 * waveHeight / 0.78;
        dSf = shorefaceDepth(waveHeight);
        kSf = shorefaceResponseRate(waveHeight, wavePeriod, grainSize);
        sSfEq = shorefaceSlopeEq(waveHeight, wavePeriod, grainSize);
        xT = new double[ny];
        xS = new double[ny];
        xB = new double[ny];
        hB = new double[ny];
        inletY = new double[ny];
        for (int i = 0; i < ny; i++) {
            xT[i] = (z - dSf) / sBackground;
            xS[i] = (xs != null ? xs[i] : rng.nextDouble() + dSf / sSfEq + xT[i]);
            if (xs != null) xS[i] = xs[i];
            xB[i] = dSf / sSfEq + wBCrit + xT[i];
            hB[i] = 2;
        }
        waveClimL = 180;
        angleArray = new double[waveClimL];
        double step = 180.0 / (waveClimL - 1);
        for (int i = 0; i < waveClimL; i++) angleArray[i] = Math.toRadians(-90.0 + i * step);
        // wave climate pdf (Ashton and Murray 2006 quartiles), "next" interpolation, times the bin width
        double[] fx = {-Math.PI / 2, -Math.PI / 4, 0, Math.PI / 4, Math.PI / 2};
        double[] f = {0, waveAsym * waveHigh, waveAsym * (1 - waveHigh), (1 - waveAsym) * (1 - waveHigh), (1 - waveAsym) * waveHigh};
        for (int i = 0; i < 5; i++) f[i] *= 4.0 / Math.PI;
        double[] pdf = new double[waveClimL];
        for (int i = 0; i < waveClimL; i++) {
            double a = angleArray[i];
            double v = 0;
            if (a >= fx[0] && a <= fx[4]) {
                int q = 0;
                while (q < 4 && fx[q] < a) q++;
                v = f[q];
            }
            pdf[i] = v * Math.toRadians(step);
        }
        invCdfX = new double[5];
        invCdfF = fx.clone();
        double c = 0;
        for (int i = 0; i < 5; i++) {
            c += f[i] * Math.PI / 4.0;
            invCdfX[i] = c;
        }
        coastQs = new double[waveClimL];
        double[] diff = new double[waveClimL];
        for (int i = 0; i < waveClimL; i++) {
            double a = angleArray[i];
            coastQs[i] = Math.pow(waveHeight, 2.4) * Math.pow(wavePeriod, 0.2) * 3600 * 365 * 24 * k
                    * Math.pow(Math.cos(a), 1.2) * Math.sin(a);
            diff[i] = -(k / (hBCrit + dSf) * Math.pow(waveHeight, 2.4) * Math.pow(wavePeriod, 0.2)) * 365 * 24 * 3600
                    * Math.pow(Math.cos(a), 0.2) * (1.2 * Math.pow(Math.sin(a), 2) - Math.pow(Math.cos(a), 2));
        }
        // numpy convolve "full", sliced to "same"
        int nf = 2 * waveClimL - 1, npad = waveClimL - 1, first = npad - npad / 2;
        double[] conv = new double[nf];
        for (int i = 0; i < waveClimL; i++)
            for (int j = 0; j < waveClimL; j++) conv[i + j] += pdf[i] * diff[j];
        coastDiff = Arrays.copyOfRange(conv, first, first + waveClimL);
        uEStar = U_E / Math.sqrt(G * a0);
        return this;
    }

    // ------------------------------------------------------------------ static relations

    /** Alongshore transport constant of Nienhuis, Ashton and Giosan (2015), as BRIE computes it. */
    public static double alongshoreK() {
        double rho = 1050.0, n = 1.0, gb = 0.78;
        return 5.3e-6 * rho * Math.pow(G, 1.5) * Math.pow(1 / (2 * n), 1.2) * Math.pow(Math.sqrt(G * gb) / (2 * Math.PI), 0.2);
    }

    /** Settling velocity (m/s), Church and Ferguson (2004). */
    public static double settlingVelocity(double d) {
        return R * G * d * d / ((18 * 1e-6) + Math.sqrt(0.75 * R * G * d * d * d));
    }

    /** Depth of the shoreface toe (m), Hallermeier (1983). */
    public static double shorefaceDepth(double h) {
        return 8.9 * h;
    }

    /** Equilibrium shoreface slope (Ortiz and Ashton 2016). */
    public static double shorefaceSlopeEq(double h, double t, double d) {
        double w = settlingVelocity(d), dsf = shorefaceDepth(h);
        return 3 * w / 4 / Math.sqrt(dsf * G) * (5 + 3 * t * t * G / 4 / (Math.PI * Math.PI) / dsf);
    }

    /** Shoreface response rate (m^3/m/yr), Lorenzo-Trueba and Ashton (2014), Ortiz and Ashton (2016). */
    public static double shorefaceResponseRate(double h, double t, double d) {
        double w = settlingVelocity(d), phi = 16 * E_S * C_S / (15 * Math.PI * R * G);
        double z0 = 2 * h / 0.78, dsf = shorefaceDepth(h);
        return SECONDS_PER_YEAR / (dsf - z0) * (Math.pow(G, 15.0 / 4) * Math.pow(h, 5) * phi * Math.pow(t, 2.5)
                / (1024 * Math.pow(Math.PI, 2.5) * w * w) * (4.0 / 11 * (1 / Math.pow(z0, 11.0 / 4) - 1 / Math.pow(dsf, 11.0 / 4))));
    }

    /** Inlet velocity for a non-dimensional area {@code aStar} (BRIE, explicit relation). */
    public static double u(double a0, double aStar, double gam, double ahStar) {
        double s = Math.sqrt(aStar);
        double d = aStar - ahStar;
        return Math.sqrt(G * a0) * Math.sqrt(gam / 2.0 * s * ((-gam * s * d * d) + Math.sqrt(gam * gam * aStar * d * d * d * d + 4)));
    }

    /** Equilibrium non-dimensional inlet area as a function of the back-barrier configuration (BRIE). */
    public static double aStarEq(double ah, double gam, double ue) {
        double g2 = gam * gam, u2 = ue * ue, u4 = u2 * u2, u6 = u4 * u2, u8 = u4 * u4, u10 = u8 * u2;
        double inner = -(4 * Math.pow(ah, 4) * g2 * g2 * u4 - 4 * Math.pow(ah, 3) * g2 * u8 - 8 * ah * ah * g2 * g2 * u2
                + 36 * ah * g2 * u6 + 4 * g2 * g2 - 27 * u10) / (g2 * g2 * u6);
        // csqrt: principal square root (imaginary for a negative argument)
        double sr, si;
        if (inner >= 0) { sr = Math.sqrt(inner); si = 0; } else { sr = 0; si = Math.sqrt(-inner); }
        double k3 = 3 * Math.sqrt(3) * g2 * u2;
        double br = (18 * ah * g2 - 27 * u4 - 2 * ah * ah * ah * g2 * u2 + k3 * sr) / (g2 * u2);
        double bi = (k3 * si) / (g2 * u2);
        // principal cube root of (br + i bi)
        double mod = Math.cbrt(Math.hypot(br, bi)), arg = Math.atan2(bi, br) / 3;
        double cr = mod * Math.cos(arg), ci = mod * Math.sin(arg);
        double term1 = Math.pow(2, 2.0 / 3) * cr / 6;
        // (2^(1/3) (ah^2 u^2 + 3)) / (3 u^2 c): real part of a real number over a complex one
        double num = Math.pow(2, 1.0 / 3) * (ah * ah * u2 + 3);
        double dr = 3 * u2 * cr, di = 3 * u2 * ci;
        double term2 = num * dr / (dr * dr + di * di);
        return (2 * ah) / 3 + term1 + term2;
    }

    /** Sediment distribution fraction of an inlet as a function of its momentum balance {@code I}. */
    public static double inletFraction(double a, double b, double c, double d, double i) {
        return a + (b / (1 + c * Math.pow(i, d)));
    }

    /**
     * The equilibrium of one inlet (BRIE's Escoffier closure): {@code {u_eq, ai_eq}} for barrier width {@code w}
     * (m), back-barrier depth {@code db} (m), basin length alongshore {@code basinLength} and basin width across
     * {@code basinWidth} (m), tide amplitude {@code a0} (m), tidal frequency {@code omega} (rad/s), marsh cover
     * and lagoon Manning's n. The inlet stays open when {@code u_eq >= U_E - 0.05}.
     */
    public static double[] inletEquilibrium(double w, double db, double basinLength, double basinWidth, double a0,
                                            double omega, double marsh, double manN) {
        double ahStar = omega * w / Math.sqrt(G * a0);
        double cd = G * manN * manN / Math.cbrt(db);
        double gam = Math.max(1e-3, INLET_ASP * Math.pow(omega * omega * (1 - marsh) * (1 - marsh)
                * basinLength * basinLength * basinWidth * basinWidth * a0 / G, 0.25) / ((8.0 / 3 / Math.PI) * cd * w));
        double ueStar = U_E / Math.sqrt(G * a0);
        double aStar = aStarEq(ahStar, gam, ueStar);
        double ueq = u(a0, aStar, gam, ahStar);
        double ai = omega * (1 - marsh) * basinLength * basinWidth * Math.sqrt(a0 / G) * aStar;
        return new double[]{ueq, ai};
    }

    /** Largest flood-tidal delta (m^3) of an inlet of cross-section {@code ai} (Johnson 2006, as BRIE). */
    public static double floodDeltaMax(double ai, double omega) {
        return 1e4 * Math.pow(U_E * ai / 2 / omega, 0.37);
    }

    // ------------------------------------------------------------------ time stepping

    private int nextWaveAngle() {
        if (waveAngles != null) return waveAngles[timeIndex - 1];
        double q = rng.nextDouble();
        // inverse of the piecewise-linear cdf
        double a = Double.NaN;
        if (q >= invCdfX[0] && q <= invCdfX[4]) {
            for (int i = 0; i < 4; i++)
                if (q <= invCdfX[i + 1] && invCdfX[i + 1] > invCdfX[i]) {
                    a = invCdfF[i] + (invCdfF[i + 1] - invCdfF[i]) * (q - invCdfX[i]) / (invCdfX[i + 1] - invCdfX[i]);
                    break;
                }
        }
        return (int) Math.toDegrees(a);
    }

    private static double pmod(double a, double b) {
        double r = a % b;
        return r < 0 ? r + b : r;
    }

    private int wrap(long i) {
        return (int) Math.floorMod(i, (long) ny);
    }

    /** One time step of the model (BRIE {@code update}). */
    public void update() {
        timeIndex++;
        z += dt * slr;
        double[] w = new double[ny], db = new double[ny], ssf = new double[ny];
        int wneg = 0;
        boolean wDeep = false;
        for (int i = 0; i < ny; i++) {
            w[i] = xB[i] - xS[i];
            db[i] = Math.min(bbDepth, z - sBackground * xB[i]);
            ssf[i] = dSf / (xS[i] - xT[i]);
            if (w[i] < -10) wneg++;
            if (w[i] < -1000) wDeep = true;
        }
        if (wneg > ny / 2.0 || wDeep) drown = true;

        double[] xTdt = new double[ny], xSdt = new double[ny], xBdt = new double[ny], hBdt = new double[ny];
        for (int i = 0; i < ny; i++) {
            double vdB = Math.max(0, (wBCrit - w[i]) * (hB[i] + db[i]));
            double vdH = Math.max(0, (hBCrit - hB[i]) * w[i]);
            double vd = vdB + vdH;
            double qowB = dt * qowMax * vdB / Math.max(vd, vdMax);
            double qowH = dt * qowMax * vdH / Math.max(vd, vdMax);
            double qow = qowB + qowH;
            double qsf = dt * kSf * (sSfEq - ssf[i]);
            double ff = (z - sBackground * xB[i] - db[i]) / (z - sBackground * xB[i] + hB[i]);
            xTdt[i] = (4 * qsf * (hB[i] + dSf) / (dSf * (2 * hB[i] + dSf))) + (2 * dt * slr / ssf[i]);
            xSdt[i] = 2 * qow / ((2 * hB[i]) + dSf) / (1 - ff) - (4 * qsf * (hB[i] + dSf) / (((2 * hB[i]) + dSf) * ((2 * hB[i]) + dSf)));
            xBdt[i] = qowB / (hB[i] + db[i]);
            hBdt[i] = (qowH / w[i]) - (dt * slr);
        }

        // alongshore transport into inlets
        double[] theta = new double[ny];
        for (int i = 0; i < ny; i++) theta[i] = 180 * Math.atan2(xS[(i + 1) % ny] - xS[i], dy) / Math.PI;
        int waveAng = nextWaveAngle();
        double[] qs = new double[ny];
        for (int i = 0; i < ny; i++) {
            double idx = Math.min(waveClimL, Math.max(1, Math.rint(waveClimL - waveAng - (waveClimL / 180.0 * theta[i]) + 1)));
            qs[i] = dt * coastQs[(int) idx - 1];
        }

        double[] xBfld = new double[ny];
        double[] barrierVolume = new double[ny];
        for (int i = 0; i < ny; i++) barrierVolume[i] = w[i] * (hB[i] + 2) * Math.signum(Math.min(w[i], hB[i]));
        if (!inletIdx.isEmpty()) {
            for (int[] c : inletIdx) for (int x : c) barrierVolume[x] = Double.POSITIVE_INFINITY;
            List<Integer> dr = new ArrayList<>();
            for (int i = 0; i < ny; i++) if (barrierVolume[i] < 0) dr.add(i);
            inletIdx.add(dr.stream().mapToInt(Integer::intValue).toArray());
        }
        // storm: a new inlet every 10 years
        double tNow = dt + (timeIndex - 1) * ((dt + dt) - dt);
        if (pmod(tNow, 10) < (dt / 2) && inletIdx.size() < INLET_MAX) {
            double[] basinLength = new double[ny];
            int[] all = flatten(inletIdx);
            if (all.length == 0) Arrays.fill(basinLength, jMin);
            else {
                for (int i = 0; i < ny; i++) {
                    double m = Double.POSITIVE_INFINITY;
                    for (int c : all)
                        for (int s = -1; s <= 1; s++) {
                            double v = Math.min(jMin, 2 * dy * Math.abs((i + 1) - (s * ny + c + 1)));
                            m = Math.min(m, v);
                        }
                    basinLength[i] = m;
                }
            }
            basinWidth = new double[ny];
            for (int i = 0; i < ny; i++) basinWidth[i] = Math.max(0, z / sBackground - xB[i]);
            int best = -1;
            double bv = Double.POSITIVE_INFINITY;
            for (int i = 0; i < ny; i++)
                if (basinLength[i] > (jMin - 1) && (best < 0 || barrierVolume[i] < bv)) {
                    best = i;
                    bv = barrierVolume[i];
                }
            if (best >= 0) newInlet = best;
            inletIdx.add(newInlet >= 0 ? new int[]{newInlet} : new int[0]);
        }
        // duplicates and neighbours: keep the first cell of every run
        List<Integer> firsts = new ArrayList<>();
        if (!inletIdx.isEmpty()) {
            int[] mat = flatten(inletIdx);
            if (mat.length > 0) {
                Integer[] order = new Integer[mat.length];
                for (int i = 0; i < mat.length; i++) order[i] = i;
                Arrays.sort(order, (a, b) -> Integer.compare(mat[a], mat[b])); // stable, as numpy's argsort here
                boolean[] drop = new boolean[mat.length];
                for (int q = 0; q < mat.length; q++) {
                    double prev = q == 0 ? mat[order[mat.length - 1]] - ny : mat[order[q - 1]];
                    if (mat[order[q]] - prev <= 1) drop[order[q]] = true;
                }
                for (int i = 0; i < mat.length; i++) if (!drop[i]) firsts.add(mat[i]);
            }
        }
        inletIdx = new ArrayList<>();
        double[] aiEq = new double[0], wiEq = new double[0], diEq = new double[0];
        int[] wiCell = new int[0];
        if (!firsts.isEmpty()) {
            int n = firsts.size();
            int[] idx = firsts.stream().mapToInt(Integer::intValue).toArray();
            Integer[] ord = new Integer[n];
            for (int i = 0; i < n; i++) ord[i] = i;
            Arrays.sort(ord, (a, b) -> Integer.compare(idx[a], idx[b]));
            int[] sorted = new int[n];
            for (int i = 0; i < n; i++) sorted[i] = idx[ord[i]];
            double[] dist = new double[n + 1];
            for (int i = 0; i <= n; i++) {
                double a = i == 0 ? sorted[n - 1] - ny : sorted[i - 1];
                double b = i == n ? sorted[0] + ny : sorted[i];
                dist[i] = b - a;
            }
            double[] bl = new double[n];
            for (int i = 0; i < n; i++) bl[i] = Math.min(jMin, dy * 0.5 * (dist[i] + dist[i + 1]));
            double[] ueq = new double[n], ai = new double[n];
            boolean[] close = new boolean[n];
            for (int j = 0; j < n; j++) {
                int c = idx[j];
                // as the original: basin_length[argsort] (sorted-order values picked by the sort permutation)
                double[] r = inletEquilibrium(w[c], db[c], bl[ord[j]], basinWidth[c], a0, omega0, marshCover, manN);
                ueq[j] = r[0];
                ai[j] = r[1];
                close[j] = (ueq[j] < (U_E - 0.05) || Double.isNaN(ueq[j])) && w[c] > 0;
                // the original fails (index error) on an open inlet whose basin has no width left (no
                // cross-section, no cells): the port closes it
                if (!(ai[j] > 0)) close[j] = true;
            }
            List<Integer> keep = new ArrayList<>();
            for (int j = 0; j < n; j++) if (!close[j]) keep.add(j);
            aiEq = new double[keep.size()];
            wiEq = new double[keep.size()];
            diEq = new double[keep.size()];
            wiCell = new int[keep.size()];
            for (int q = 0; q < keep.size(); q++) {
                int j = keep.get(q);
                inletIdx.add(new int[]{idx[j]});
                aiEq[q] = ai[j];
                wiEq[q] = Math.sqrt(aiEq[q]) / INLET_ASP;
                diEq[q] = aiEq[q] / wiEq[q];
                wiCell[q] = (int) Math.ceil(wiEq[q] / dy);
            }
        }
        lastAiEq = aiEq;
        for (int j = 0; j < inletIdx.size(); j++) {
            int first = inletIdx.get(j)[0];
            if (newInlet >= 0 && first == newInlet) {
                for (int q = 0; q < wiCell[j]; q++) {
                    int c = wrap((long) newInlet + q);
                    xBfld[c] += ((hB[newInlet] + diEq[j]) * w[newInlet]) / db[newInlet];
                }
            }
            double qsIn = qs[first];
            int[] cells = new int[wiCell[j]];
            for (int q = 0; q < cells.length; q++) cells[q] = wrap((long) first + q);
            int nex = wrap((long) cells[cells.length - 1] + 1), prv = wrap((long) cells[0] - 1);
            double mt = RHO_W * U_E * U_E * aiEq[j];
            double mw = RHO_W / 16 * G * waveHeight * waveHeight * wiEq[j];
            double ii = mt / mw * wiEq[j] / w[cells[0]];
            for (int c : cells) hB[c] = 0;
            double abPrv = w[prv] * (hB[cells[0]] + diEq[j]);
            double abNex = w[nex] * (hB[nex] + diEq[j]);
            double vfld = (xB[cells[0]] - xS[cells[0]] + wBCrit) * wiEq[j] * db[cells[0]];
            double vfldMax = floodDeltaMax(aiEq[j], omega0);
            if (vfld > vfldMax) ii = 0.1;
            double delta = inletFraction(0, 1, 3, -3, ii);
            double beta = inletFraction(0, 1, 10, 3, ii);
            double betaR = inletFraction(0, 0.9, 0.9, -3, ii);
            double alpha = 1 - beta - delta, alphaR = alpha * 0.6;
            double deltaR = vfld > vfldMax ? 0 : ((abNex * alpha) - (abPrv * betaR)) / abPrv;
            double fld = Math.abs(qsIn) * (delta + deltaR);
            double sink = Math.abs(qsIn) * (1 - beta - betaR);
            int[] temp = new int[cells.length + 2];
            temp[0] = prv;
            System.arraycopy(cells, 0, temp, 1, cells.length);
            temp[temp.length - 1] = nex;
            int[] uniq = Arrays.stream(temp).distinct().toArray(); // numpy fancy += adds once per index
            for (int c : uniq) xBfld[c] += fld / (temp.length * dy) / (hB[c] + db[c]);
            double migrUp = qsIn * (alphaR + alpha) / abPrv;
            inletY[cells[0]] += migrUp / dy;
            double migrInt = Math.floor(inletY[cells[0]]);
            double migrRes = pmod(inletY[cells[0]], 1);
            inletY[cells[0]] = 0;
            for (int q = 0; q < cells.length; q++) cells[q] = wrap((long) (cells[q] + migrInt));
            inletIdx.set(j, cells);
            inletY[cells[0]] = migrRes;
            for (int c : uniq) xSdt[c] += sink / (hB[c] + dSf) / temp.length / dy;
        }
        newInlet = -1;

        // implicit alongshore diffusion of the shoreline (periodic)
        double[] r = new double[ny];
        for (int i = 0; i < ny; i++) {
            int ix = (int) Math.max(1, Math.min(waveClimL, Math.rint(90 - theta[i])));
            r[i] = Math.max(0, coastDiff[Math.min(ix, waveClimL - 1)] * dt / 2 / dy / dy);
        }
        double[] rhs = new double[ny];
        for (int i = 0; i < ny; i++)
            rhs[i] = xS[i] + r[i] * (xS[(i + 1) % ny] - 2 * xS[i] + xS[(i - 1 + ny) % ny]) + xSdt[i];
        xS = solveCyclic(r, rhs);
        for (int i = 0; i < ny; i++) {
            xT[i] += xTdt[i];
            xB[i] += xBdt[i] + xBfld[i];
            hB[i] += hBdt[i];
        }
    }

    private static int[] flatten(List<int[]> l) {
        int n = 0;
        for (int[] a : l) n += a.length;
        int[] o = new int[n];
        int k = 0;
        for (int[] a : l) for (int v : a) o[k++] = v;
        return o;
    }

    /** Solves -r_i x_{i-1} + (1 + 2 r_i) x_i - r_i x_{i+1} = b_i on a ring (Sherman-Morrison). */
    static double[] solveCyclic(double[] r, double[] b) {
        int n = b.length;
        double[] a = new double[n], d = new double[n], c = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = -r[i];
            d[i] = 1 + 2 * r[i];
            c[i] = -r[i];
        }
        double alpha = c[n - 1], beta = a[0]; // A[n-1][0], A[0][n-1]
        double gamma = -d[0];
        double[] dd = d.clone();
        dd[0] = d[0] - gamma;
        dd[n - 1] = d[n - 1] - alpha * beta / gamma;
        double[] x = thomas(a, dd, c, b);
        double[] u = new double[n];
        u[0] = gamma;
        u[n - 1] = alpha;
        double[] zz = thomas(a, dd, c, u);
        double fact = (x[0] + beta * x[n - 1] / gamma) / (1 + zz[0] + beta * zz[n - 1] / gamma);
        for (int i = 0; i < n; i++) x[i] -= fact * zz[i];
        return x;
    }

    private static double[] thomas(double[] a, double[] d, double[] c, double[] b) {
        int n = b.length;
        double[] cp = new double[n], bp = new double[n], x = new double[n];
        cp[0] = c[0] / d[0];
        bp[0] = b[0] / d[0];
        for (int i = 1; i < n; i++) {
            double m = d[i] - a[i] * cp[i - 1];
            cp[i] = c[i] / m;
            bp[i] = (b[i] - a[i] * bp[i - 1]) / m;
        }
        x[n - 1] = bp[n - 1];
        for (int i = n - 2; i >= 0; i--) x[i] = bp[i] - cp[i] * x[i + 1];
        return x;
    }
}
