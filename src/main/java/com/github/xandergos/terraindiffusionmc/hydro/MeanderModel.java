/*
 * Meander migration after the method of meanderpy (https://github.com/zsylvester/meanderpy),
 * Copyright (c) Zoltan Sylvester, licensed under the Apache License, Version 2.0
 * (http://www.apache.org/licenses/LICENSE-2.0). This file is an independent Java implementation of
 * the published model, structured like meanderpy's migrate_one_step / compute_migration_rate /
 * resample_centerline / find_cutoffs / cut_off_cutoffs, adapted to a deterministic world generator
 * (fixed reach ends, a floor and belt constraint, a recursive form of the upstream convolution).
 * Changes from meanderpy: see the class comment. References:
 *   Howard, A.D. and Knutson, T.R. (1984), Sufficient conditions for river meandering: a simulation
 *     approach, Water Resources Research 20(11), 1659-1667.
 *   Sylvester, Z., Durkin, P. and Covault, J.A. (2019), High curvatures drive river meandering,
 *     Geology 47(3), 263-266.
 */
package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Relief version 7: grows a river's meander belt from its planned course, the way a meandering
 * river's centre line migrates (Howard and Knutson 1984, as implemented in meanderpy by Sylvester
 * et al. 2019). Each step, every node of the centre line moves sideways at a rate set by the
 * curvature there and, more strongly, by the curvature upstream (an exponentially weighted
 * average over a few channel depths' worth of friction length: {@code R1 = omega R0 + gamma
 * sum(R0 G) / sum(G)}, {@code R0 = kl W curvature}, {@code G = exp(-alpha s)}), so bends grow,
 * skew downstream and migrate down the valley; the line is resampled to an even spacing, and
 * where two stretches of it come within a cutoff distance of each other the loop between is cut
 * off and left as an oxbow (a neck cutoff).
 *
 * <p>Adapted for a world generator: the ends of the reach are fixed (they join the neighbouring
 * reaches and cells exactly) and the migration tapers to nothing over a few widths from them; a
 * node may move only where {@link Floor#fits} allows (the valley floor, off the cell's edges) and
 * within a belt either side of the planned course, so meanders never climb the valley's walls;
 * each node carries its parameter {@code u} along the planned course (0 at its start, 1 at its
 * end), so water levels, discharge and the floor test follow it and stay monotone through
 * cutoffs; the run stops at a target sinuosity (a mature belt) or a step limit; the upstream
 * convolution is computed recursively (exact for a uniform alpha, O(n)), and steps are scaled so
 * no node moves more than a share of the node spacing. Everything is deterministic from the
 * seed given.
 */
public final class MeanderModel {
    private MeanderModel() {
    }

    /** Howard and Knutson's constants (meanderpy's defaults). */
    static final double OMEGA = -1.0, GAMMA = 2.5;
    /** Friction length 1/alpha = D / (2 Cf), in channel widths. Sets the meander wavelength (about 10-14 widths). */
    public static double FRICTION_W = 2.0;
    /** Node spacing, channel widths. */
    static final double SPACING_W = 0.5;
    /** Neck cutoff distance, channel widths (between centre lines). */
    public static double CUTOFF_W = 1.25;
    /** Share of the way each moved node is drawn towards the middle of its neighbours every step. */
    public static double SMOOTH = 0.1;
    /** Half window (channel widths of channel) local sinuosity is judged over. */
    static final double LOCAL_W = 15.0;
    /** Share of the reach that must reach its target sinuosity before the run stops. */
    public static double MATURE = 0.9;
    /** Lateral noise added every step, as a share of the node spacing. */
    static final double NOISE = 0.03;
    /** Stretch at the upstream end given a stronger initial perturbation, channel widths. */
    static final double INLET_W = 40.0;
    /** Steps run on after the belt matured, as a share of the steps it took to mature. */
    public static double AGE = 0.5;
    /** How far past its target sinuosity a stretch may still grow (slowing to a stop). */
    public static double OVERSHOOT = 0.3;
    /** Longest loop a neck cutoff takes off, channel widths along the channel. */
    static final double LOOP_W = 60.0;
    /** Largest move of a node in one step, as a share of the node spacing. */
    static final double CFL = 0.25;
    /** Width of the belt's soft edge (where outward moves slow to a stop), channel widths. */
    public static double SOFT_W = 3.0;
    /** Migration taper at the reach's ends, channel widths. */
    public static double TAPER_W = 4.0;

    /** Diagnostics: runs of the model and the time they took (ns). */
    public static final java.util.concurrent.atomic.LongAdder RUNS = new java.util.concurrent.atomic.LongAdder(),
            NANOS = new java.util.concurrent.atomic.LongAdder();

    static final boolean DEBUG = Boolean.getBoolean("td.meander.debug");

    /** Where the centre line may lie: u is the node's parameter along the planned course, 0 to 1. */
    public interface Floor {
        boolean fits(double x, double y, double u);
    }

    /** A cut-off loop. */
    public static final class Oxbow {
        public final double[] x, y, u;
        /** The step it was cut off at. */
        public final int step;

        Oxbow(double[] x, double[] y, double[] u, int step) {
            this.x = x;
            this.y = y;
            this.u = u;
            this.step = step;
        }
    }

    public static final class Result {
        public double[] x, y, u;
        public final List<Oxbow> oxbows = new ArrayList<>();
        public int steps;
        public double sinuosity;
    }

    /**
     * Runs the migration.
     *
     * @param px        the planned course (m), its first and last points fixed
     * @param py        the planned course (m)
     * @param width     channel width (m) at each point of the planned course
     * @param mobility  0 to 1 at each point of the planned course: how freely it migrates there
     *                  (0 on steep, braided or confined stretches)
     * @param beltW     half width of the belt about the planned course a node may lie in, channel widths
     * @param floor     where a node may lie
     * @param seed      seed for the initial perturbation
     * @param target    sinuosity (length over the planned course's length) at which the run stops
     * @param maxSteps  most steps
     */
    public static Result run(double[] px, double[] py, double[] width, double[] mobility, double beltW, Floor floor,
                             long seed, double target, int maxSteps) {
        long t0 = System.nanoTime();
        try {
            return run0(px, py, width, mobility, beltW, floor, seed, target, maxSteps);
        } finally {
            RUNS.increment();
            NANOS.add(System.nanoTime() - t0);
        }
    }

    private static Result run0(double[] px, double[] py, double[] width, double[] mobility, double beltW, Floor floor,
                               long seed, double target, int maxSteps) {
        int m = px.length;
        double[] s0 = new double[m];
        for (int k = 1; k < m; k++) s0[k] = s0[k - 1] + Math.hypot(px[k] - px[k - 1], py[k] - py[k - 1]);
        double L0 = Math.max(1e-6, s0[m - 1]);
        double[] u0 = new double[m];
        for (int k = 0; k < m; k++) u0[k] = s0[k] / L0;
        double wMed = median(width);
        double deltas = Math.max(SPACING_W * wMed, L0 / 3000.0);
        // the initial centre line: the planned course resampled, nudged a little sideways (the
        // perturbation meanders grow from), less where it may not migrate
        int n = Math.max(3, (int) Math.round(L0 / deltas) + 1);
        double[] x = new double[n], y = new double[n], u = new double[n];
        for (int k = 0; k < n; k++) {
            double t = k / (double) (n - 1);
            int a = seg(u0, t);
            double f = u0[a + 1] > u0[a] ? (t - u0[a]) / (u0[a + 1] - u0[a]) : 0.0;
            x[k] = px[a] + f * (px[a + 1] - px[a]);
            y[k] = py[a] + f * (py[a + 1] - py[a]);
            u[k] = t;
        }
        long h = seed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
        for (int k = 1; k < n - 1; k++) {
            h = mix(h + k);
            double rnd = ((h >>> 11) * 0x1.0p-53) * 2.0 - 1.0;
            double w = at(width, u0, u[k]), mob = at(mobility, u0, u[k]);
            double tx = x[k + 1] - x[k - 1], ty = y[k + 1] - y[k - 1], tl = Math.hypot(tx, ty);
            if (tl < 1e-9) continue;
            // (larger near the upstream end, where growth has had no distance to amplify it)
            double up = Math.max(0.0, 1.0 - u[k] * L0 / (INLET_W * w));
            double off = (0.05 + 0.4 * up) * w * rnd * mob;
            double nx = x[k] + off * ty / tl, ny = y[k] - off * tx / tl;
            if (floor.fits(nx, ny, u[k])) {
                x[k] = nx;
                y[k] = ny;
            }
        }
        Belt belt = new Belt(px, py, width, beltW);
        Result res = new Result();
        double[] loc = new double[0], wk = new double[0];
        double[] cur = new double[0], r0 = new double[0], r1 = new double[0], ds = new double[0], s = new double[0];
        int step = 0, matureAt = -1, mobileN = 0, maturedN = 0;
        long tried = 0, held = 0;
        double sin = 1.0;
        for (; step < maxSteps; step++) {
            n = x.length;
            if (cur.length < n) {
                cur = new double[n];
                r0 = new double[n];
                r1 = new double[n];
                ds = new double[n];
                s = new double[n];
            }
            for (int k = 1; k < n; k++) {
                ds[k] = Math.hypot(x[k] - x[k - 1], y[k] - y[k - 1]);
                s[k] = s[k - 1] + ds[k];
            }
            sin = s[n - 1] / L0;
            // local sinuosity (channel length over chord, about LOCAL_W widths of channel either
            // way): the run stops once most of the reach that may migrate has matured to the
            // target, and a stretch well past it slows, so the belt matures evenly down the reach
            // rather than only where meanders first grew
            if (loc.length < n) loc = new double[n];
            int matured = 0, mobile = 0;
            if (wk.length < n) wk = new double[n];
            for (int k = 0; k < n; k++) wk[k] = at(width, u0, u[k]);
            // (the window's ends move along with k: two pointers, back and forth as the width varies)
            int wa = 0, wb = 0;
            for (int k = 0; k < n; k++) {
                double half = LOCAL_W * wk[k];
                int a = wa, b = wb;
                while (a < k && s[k] - s[a] > half) a++;
                while (a > 0 && s[k] - s[a - 1] <= half) a--;
                if (b < k) b = k;
                while (b < n - 1 && s[b + 1] - s[k] <= half) b++;
                while (b > k && s[b] - s[k] > half) b--;
                if (a > 0 && s[k] - s[a] < half) a--;
                if (b < n - 1 && s[b] - s[k] < half) b++;
                wa = a;
                wb = b;
                double chord = Math.hypot(x[b] - x[a], y[b] - y[a]);
                loc[k] = chord > 1e-6 ? (s[b] - s[a]) / chord : 1.0;
                if (at(mobility, u0, u[k]) > 0.5 && Math.min(s[k], s[n - 1] - s[k]) > 2 * LOCAL_W * wk[k]) {
                    mobile++;
                    if (loc[k] >= target) matured++;
                }
            }
            mobileN = mobile;
            maturedN = matured;
            if (mobile == 0) break;
            // (once mature, the belt keeps migrating a while longer: loops grow on, slowing past
            // their target, and the tightest are cut off, as in a belt in equilibrium)
            if (matureAt < 0 && matured >= MATURE * mobile) matureAt = step;
            if (matureAt >= 0 && step >= matureAt + (int) (AGE * matureAt)) break;
            // curvature (1/m) by central differences, as numpy.gradient does, lightly smoothed
            for (int k = 0; k < n; k++) {
                int a = Math.max(0, k - 1), b = Math.min(n - 1, k + 1);
                double dx = (x[b] - x[a]) / (b - a), dy = (y[b] - y[a]) / (b - a);
                double ddx, ddy;
                if (k == 0 || k == n - 1) {
                    ddx = 0;
                    ddy = 0;
                } else {
                    ddx = x[k + 1] - 2 * x[k] + x[k - 1];
                    ddy = y[k + 1] - 2 * y[k] + y[k - 1];
                }
                double v = Math.pow(dx * dx + dy * dy, 1.5);
                cur[k] = v > 1e-12 ? (dx * ddy - dy * ddx) / v : 0.0;
            }
            for (int pass = 0; pass < 2; pass++) {
                double prev = cur[0];
                for (int k = 1; k < n - 1; k++) {
                    double c = 0.25 * prev + 0.5 * cur[k] + 0.25 * cur[k + 1];
                    prev = cur[k];
                    cur[k] = c;
                }
            }
            // nominal rate, then the upstream-weighted rate (recursive convolution with exp(-alpha s))
            for (int k = 0; k < n; k++) r0[k] = at(width, u0, u[k]) * cur[k];
            double num = 0.0, den = 0.0;
            for (int k = 0; k < n; k++) {
                double alpha = 1.0 / (FRICTION_W * at(width, u0, u[k]));
                double g = k == 0 ? 0.0 : Math.exp(-alpha * ds[k]);
                num = r0[k] + g * num;
                den = 1.0 + g * den;
                r1[k] = OMEGA * r0[k] + GAMMA * num / den;
            }
            double sf = Math.pow(sin, -2.0 / 3.0);
            // the step: a fast node (the 90th percentile) moves CFL of a spacing; none more
            double[] speeds = new double[n];
            int moving = 0;
            for (int k = 1; k < n - 1; k++) {
                double mob = mobility(width, mobility, u0, u[k], s[k], s[n - 1])
                        * Math.max(0.0, Math.min(1.0, (target + OVERSHOOT - loc[k]) / OVERSHOOT));
                r1[k] *= sf * mob;
                if (r1[k] != 0.0) speeds[moving++] = Math.abs(r1[k]);
            }
            if (moving == 0) break;
            Arrays.sort(speeds, 0, moving);
            double vref = speeds[Math.min(moving - 1, (int) (0.9 * moving))];
            if (vref < 1e-9) break;
            double dt = CFL * deltas / vref;
            double[] nx = x.clone(), ny = y.clone();
            for (int k = 1; k < n - 1; k++) {
                if (r1[k] == 0.0) continue;
                double tx = (x[k + 1] - x[k - 1]), ty = (y[k + 1] - y[k - 1]), tl = Math.hypot(tx, ty);
                if (tl < 1e-9) continue;
                // (with a little noise, as banks are never uniform: it keeps meanders growing
                // where the upstream end and cutoffs leave the line straight)
                long hk = mix(seed ^ ((long) step << 32) ^ k ^ Double.doubleToLongBits(u[k]));
                double jit = (((hk >>> 11) * 0x1.0p-53) * 2.0 - 1.0) * NOISE * deltas;
                double v = Math.max(-CFL * deltas, Math.min(CFL * deltas, r1[k] * dt + jit));
                double mx = v * ty / tl, my = -v * tx / tl;
                // (the belt's edge is soft: a node slows as it nears it moving outwards)
                double wq = wk[k], lim = beltW * wq;
                double d0 = belt.at(x[k], y[k]);
                double d1 = belt.at(x[k] + mx, y[k] + my);
                if (d1 > d0) {
                    double f = Math.max(0.0, Math.min(1.0, (lim - d0) / (SOFT_W * wq)));
                    mx *= f;
                    my *= f;
                }
                tried++;
                boolean moved = false;
                for (int tr = 0; tr < 2; tr++) {
                    double cx = x[k] + mx, cy = y[k] + my;
                    if (belt.at(cx, cy) <= lim && floor.fits(cx, cy, u[k])) {
                        moved = true;
                        nx[k] = cx;
                        ny[k] = cy;
                        break;
                    }
                    mx *= 0.5;
                    my *= 0.5;
                }
                if (!moved) held++;
            }
            // a little smoothing of the moved nodes damps the grid-scale noise the model would
            // otherwise amplify (meanderpy's spline resampling does some of this); meanders many
            // nodes long barely feel it
            for (int k = 1; k < n - 1; k++) {
                if (r1[k] == 0.0) continue;
                x[k] = nx[k] + SMOOTH * (0.5 * (nx[k - 1] + nx[k + 1]) - nx[k]);
                y[k] = ny[k] + SMOOTH * (0.5 * (ny[k - 1] + ny[k + 1]) - ny[k]);
                if (!floor.fits(x[k], y[k], u[k])) {
                    x[k] = nx[k];
                    y[k] = ny[k];
                }
            }
            for (int k = 1; k < n - 1; k++) {
                if (r1[k] != 0.0) {
                    nx[k] = x[k];
                    ny[k] = y[k];
                }
            }
            // kinks (a node held back by the floor or the belt while its neighbours moved) are
            // rounded off: a turn sharper than about 45 degrees at one node
            for (int k = 1; k < n - 1; k++) {
                double ax = nx[k] - nx[k - 1], ay = ny[k] - ny[k - 1], bx = nx[k + 1] - nx[k], by = ny[k + 1] - ny[k];
                double la = Math.hypot(ax, ay), lb = Math.hypot(bx, by);
                if (la < 1e-9 || lb < 1e-9 || 1.0 - (ax * bx + ay * by) / (la * lb) < 0.3) continue;
                double cx = 0.5 * (nx[k - 1] + nx[k + 1]), cy = 0.5 * (ny[k - 1] + ny[k + 1]);
                if (floor.fits(cx, cy, u[k])) {
                    nx[k] = cx;
                    ny[k] = cy;
                }
            }
            double[][] rs = resample(nx, ny, u, deltas);
            x = rs[0];
            y = rs[1];
            u = rs[2];
            // neck cutoffs
            for (int guard = 0; guard < 16; guard++) {
                int[] cut = findCutoff(x, y, u, width, u0, deltas);
                if (cut == null) break;
                int i = cut[0], j = cut[1];
                res.oxbows.add(new Oxbow(Arrays.copyOfRange(x, i, j + 1), Arrays.copyOfRange(y, i, j + 1),
                        Arrays.copyOfRange(u, i, j + 1), step));
                x = splice(x, i, j);
                y = splice(y, i, j);
                u = splice(u, i, j);
            }
        }
        res.x = x;
        res.y = y;
        res.u = u;
        res.steps = step;
        res.sinuosity = sin;
        if (DEBUG) System.out.printf(java.util.Locale.ROOT,
                "meander L0 %.0f m W %.0f m n %d steps %d matureAt %d mobile %d matured %d sin %.2f oxbows %d held %.2f%n",
                L0, wMed, x.length, step, matureAt, mobileN, maturedN, sin, res.oxbows.size(), tried > 0 ? held / (double) tried : 0.0);
        return res;
    }

    /** How freely node at u (arc s of total) migrates: its mobility, tapering to 0 at the ends. */
    private static double mobility(double[] width, double[] mobility, double[] u0, double u, double s, double total) {
        double w = at(width, u0, u);
        double e = Math.min(s, total - s) / (TAPER_W * w);
        if (e <= 0) return 0;
        double t = Math.min(1.0, e);
        return at(mobility, u0, u) * t * t * (3 - 2 * t);
    }

    /**
     * Distance (m) to the planned course, on a grid (a channel width or so a cell) filled out to a
     * little past the belt's edge, read bilinearly; farther than that reads as far.
     */
    private static final class Belt {
        final double x0, y0, cell, far;
        final int nx, ny;
        final float[] d;

        Belt(double[] px, double[] py, double[] width, double beltW) {
            int m = px.length;
            double wmax = 0, minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (int k = 0; k < m; k++) {
                wmax = Math.max(wmax, width[k]);
                minX = Math.min(minX, px[k]);
                maxX = Math.max(maxX, px[k]);
                minY = Math.min(minY, py[k]);
                maxY = Math.max(maxY, py[k]);
            }
            far = (beltW + 2.0) * wmax;
            double c = Math.max(0.5 * median(width), Math.max(maxX - minX, maxY - minY) / 1500.0);
            cell = c;
            x0 = minX - far - c;
            y0 = minY - far - c;
            nx = (int) Math.ceil((maxX - minX + 2 * far + 2 * c) / c) + 1;
            ny = (int) Math.ceil((maxY - minY + 2 * far + 2 * c) / c) + 1;
            d = new float[nx * ny];
            Arrays.fill(d, (float) far);
            int r = (int) Math.ceil(far / c) + 1;
            for (int k = 0; k + 1 < m; k++) {
                double ax = px[k], ay = py[k], dx = px[k + 1] - ax, dy = py[k + 1] - ay, l2 = dx * dx + dy * dy;
                int gx0 = (int) Math.floor((Math.min(ax, ax + dx) - x0) / c) - r, gx1 = (int) Math.ceil((Math.max(ax, ax + dx) - x0) / c) + r;
                int gy0 = (int) Math.floor((Math.min(ay, ay + dy) - y0) / c) - r, gy1 = (int) Math.ceil((Math.max(ay, ay + dy) - y0) / c) + r;
                for (int gx = Math.max(0, gx0); gx <= Math.min(nx - 1, gx1); gx++) {
                    double cx = x0 + gx * c;
                    for (int gy = Math.max(0, gy0); gy <= Math.min(ny - 1, gy1); gy++) {
                        double cy = y0 + gy * c;
                        double t = l2 > 0 ? Math.max(0, Math.min(1, ((cx - ax) * dx + (cy - ay) * dy) / l2)) : 0;
                        double ex = ax + t * dx - cx, ey = ay + t * dy - cy;
                        float dd = (float) Math.sqrt(ex * ex + ey * ey);
                        int i = gx * ny + gy;
                        if (dd < d[i]) d[i] = dd;
                    }
                }
            }
        }

        double at(double x, double y) {
            double fx = (x - x0) / cell, fy = (y - y0) / cell;
            int gx = (int) Math.floor(fx), gy = (int) Math.floor(fy);
            if (gx < 0 || gy < 0 || gx + 1 >= nx || gy + 1 >= ny) return far;
            double tx = fx - gx, ty = fy - gy;
            int i = gx * ny + gy;
            return (1 - tx) * ((1 - ty) * d[i] + ty * d[i + 1]) + tx * ((1 - ty) * d[i + ny] + ty * d[i + ny + 1]);
        }
    }

    /** Distance (m) from (cx, cy) to the planned course near parameter u (searching a few belt widths either way). */
    private static double beltDist(double[] px, double[] py, double[] s0, double[] u0, double[] width, double beltW,
                                   double cx, double cy, double u) {
        double w = at(width, u0, u), lim = beltW * w;
        double total = s0[s0.length - 1], win = 3.0 * lim + 4.0 * w;
        int a = seg(u0, Math.max(0.0, u - win / total));
        int b = seg(u0, Math.min(1.0, u + win / total)) + 1;
        double best = Double.MAX_VALUE;
        for (int k = a; k < b && k + 1 < px.length; k++) {
            double ax = px[k], ay = py[k], dx = px[k + 1] - ax, dy = py[k + 1] - ay;
            double l2 = dx * dx + dy * dy;
            double t = l2 > 0 ? Math.max(0, Math.min(1, ((cx - ax) * dx + (cy - ay) * dy) / l2)) : 0;
            double ex = ax + t * dx - cx, ey = ay + t * dy - cy;
            best = Math.min(best, ex * ex + ey * ey);
        }
        return Math.sqrt(best);
    }

    /** The first pair (i, j) of nodes far apart along the line but within the cutoff distance, or null. */
    private static int[] findCutoff(double[] x, double[] y, double[] u, double[] width, double[] u0, double deltas) {
        int n = x.length;
        double wmax = 0;
        for (double w : width) wmax = Math.max(wmax, w);
        double cell = CUTOFF_W * wmax;
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
        for (int k = 0; k < n; k++) {
            minX = Math.min(minX, x[k]);
            minY = Math.min(minY, y[k]);
        }
        java.util.HashMap<Long, int[]> grid = new java.util.HashMap<>();
        int[] next = new int[n];
        for (int k = n - 1; k >= 0; k--) {
            long key = key((int) ((x[k] - minX) / cell), (int) ((y[k] - minY) / cell));
            int[] head = grid.get(key);
            if (head == null) {
                grid.put(key, new int[]{k});
                next[k] = -1;
            } else {
                next[k] = head[0];
                head[0] = k;
            }
        }
        for (int i = 0; i < n; i++) {
            double w = at(width, u0, u[i]), cr = CUTOFF_W * w, cr2 = cr * cr;
            // (meanderpy leaves out the next cr + 20 spacings along; here a little fewer, so a
            // loop tighter than real bends ever get, or one crossing the line, is cut off too)
            int blank = (int) Math.ceil(cr / deltas) + 6;
            // (a neck cutoff takes off one loop, a few wavelengths of channel at most)
            int longest = (int) Math.ceil(LOOP_W * w / deltas);
            int gx = (int) ((x[i] - minX) / cell), gy = (int) ((y[i] - minY) / cell);
            int best = -1;
            for (int ax = -1; ax <= 1; ax++) {
                for (int ay = -1; ay <= 1; ay++) {
                    int[] head = grid.get(key(gx + ax, gy + ay));
                    if (head == null) continue;
                    for (int j = head[0]; j >= 0; j = next[j]) {
                        if (j <= i + blank || j > i + longest) continue;
                        double dx = x[j] - x[i], dy = y[j] - y[i];
                        if (dx * dx + dy * dy < cr2 && (best < 0 || j < best)) best = j;
                    }
                }
            }
            if (best > 0) return new int[]{i, best};
        }
        return null;
    }

    private static long key(int a, int b) {
        return ((long) a << 32) ^ (b & 0xffffffffL);
    }

    private static double[] splice(double[] v, int i, int j) {
        double[] o = new double[v.length - (j - i - 1)];
        System.arraycopy(v, 0, o, 0, i + 1);
        System.arraycopy(v, j, o, i + 1, v.length - j);
        return o;
    }

    /** Resamples the line at an even spacing along a Catmull-Rom curve through its nodes (no smoothing), ends kept. */
    static double[][] resample(double[] x, double[] y, double[] u, double deltas) {
        int n = x.length;
        double[] s = new double[n];
        for (int k = 1; k < n; k++) s[k] = s[k - 1] + Math.hypot(x[k] - x[k - 1], y[k] - y[k - 1]);
        int m = Math.max(2, (int) Math.round(s[n - 1] / deltas) + 1);
        double[] ox = new double[m], oy = new double[m], ou = new double[m];
        int a = 0;
        for (int k = 0; k < m; k++) {
            double t = s[n - 1] * k / (m - 1);
            while (a < n - 2 && s[a + 1] < t) a++;
            double l = s[a + 1] - s[a], f = l > 0 ? Math.max(0, Math.min(1, (t - s[a]) / l)) : 0;
            int p0 = Math.max(0, a - 1), p3 = Math.min(n - 1, a + 2);
            ox[k] = cr(x[p0], x[a], x[a + 1], x[p3], f);
            oy[k] = cr(y[p0], y[a], y[a + 1], y[p3], f);
            ou[k] = u[a] + f * (u[a + 1] - u[a]);
        }
        ox[0] = x[0];
        oy[0] = y[0];
        ou[0] = u[0];
        ox[m - 1] = x[n - 1];
        oy[m - 1] = y[n - 1];
        ou[m - 1] = u[n - 1];
        return new double[][]{ox, oy, ou};
    }

    private static double cr(double p0, double p1, double p2, double p3, double t) {
        double t2 = t * t, t3 = t2 * t;
        return 0.5 * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
    }

    /** Value of v (given at parameters u0) at parameter t, linearly. */
    static double at(double[] v, double[] u0, double t) {
        int a = seg(u0, t);
        double f = u0[a + 1] > u0[a] ? (t - u0[a]) / (u0[a + 1] - u0[a]) : 0.0;
        f = Math.max(0, Math.min(1, f));
        return v[a] + f * (v[a + 1] - v[a]);
    }

    /** The segment a of u0 (increasing) with u0[a] <= t <= u0[a + 1]. */
    static int seg(double[] u0, double t) {
        int lo = 0, hi = u0.length - 2;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (u0[mid] <= t) lo = mid;
            else hi = mid - 1;
        }
        return Math.max(0, lo);
    }

    private static double median(double[] v) {
        double[] c = v.clone();
        Arrays.sort(c);
        return c[c.length / 2];
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
