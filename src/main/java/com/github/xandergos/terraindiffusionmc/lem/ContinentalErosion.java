package com.github.xandergos.terraindiffusionmc.lem;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * Tectonic uplift and fluvial erosion at the scale of continents (Cordonnier, Braun, Cani, Benes, Galin, Peytavie
 * and Guérin 2016, "Large Scale Terrain Generation from Tectonic Uplift and Fluvial Erosion", Computer Graphics Forum
 * 35(2)), on a longitude/latitude grid that repeats east-west (a planet), with flexural isostasy.
 *
 * <p>Each time step:
 * <ol>
 *   <li><b>Uplift</b>: the crust thickens at the given rates (m/Myr, from the plate tectonics) and loses what
 *   erosion took in the last step; the surface answers that change of load by flexural isostasy: a thin elastic
 *   plate over the mantle (point-load deflection {@code kei(r/alpha)}, Hetényi 1946; Brotchie and Silvester 1969),
 *   so a wide load sinks by {@code rho_c / rho_m} of itself (Airy), a narrow one is held up by the plate, the ground
 *   next to a growing range sinks into a foreland basin with a forebulge beyond, and the ground round an eroding
 *   range rebounds.</li>
 *   <li><b>Routing</b>: Priority-Flood + epsilon (Barnes, Lehman and Mulla 2014) from the sea; its pop order is the
 *   receivers-first stack (Braun and Willett 2013); each cell drains to its steepest lower neighbour on the filled
 *   surface (single flow direction, as Fastscape and Cordonnier et al.). Closed depressions fill with sediment to
 *   their spill level.</li>
 *   <li><b>Discharge</b>: Q = sum of upstream runoff x true cell area.</li>
 *   <li><b>Stream-power incision</b>, solved implicitly receivers first (Braun and Willett 2013, Fastscape):
 *   {@code dz/dt = U - K F(Q^m S)}, n = 1, with the smooth threshold {@code F(x) = x - x_c (1 - exp(-x/x_c))}
 *   (Shobe, Tucker and Barnhart 2017) as Tadpole solves it ({@link LandscapeEvolution#solveX}). The threshold makes
 *   low, gentle relief wear down far more slowly than steep ranges (Baldwin, Whipple and Tucker 2003), so old orogens
 *   last hundreds of Myr as low mountains.</li>
 *   <li><b>Hillslope diffusion</b>: linear, conservative, with an effective diffusivity for the grid's scale.</li>
 * </ol>
 * The ground never erodes below its given base (the lowlands the rest of the map lays out): only the relief above it
 * is computed here, and fixed cells (the sea) are the base level.
 *
 * <p>Deterministic; the per-step work runs in the calling thread except the flexure, which is parallel by rows.
 */
public final class ContinentalErosion {
    private ContinentalErosion() {
    }

    /** The grid: w columns (periodic), h rows; spacing and cell area per row. */
    public static final class Grid {
        public int w, h;
        /** North-south spacing (m). */
        public double dy;
        /** East-west spacing per row (m), and true cell area per row (m2). */
        public double[] dx, area;
    }

    /** Crustal thickening rates. */
    public interface Thickening {
        /** Mean thickening rate (m/Myr) of each cell over [t0, t1] (Myr, negative in the past), into {@code out}. */
        void rate(double t0, double t1, float[] out);

        /**
         * Change of the surface (m) over [t0, t1] that is not carried by a change of the crust's load (heat in the
         * lithosphere, dynamic topography, plume swells, the sinking of stretched lithosphere), added to {@code out};
         * none by default.
         */
        default void surface(double t0, double t1, float[] out) {
        }
    }

    public static final class Params {
        /** Erodibility K (yr^-0.5 m^-0.5 for m = 0.5, discharge in m3/yr). */
        public double k = 2.5e-6;
        public double m = 0.5;
        /** Smooth-threshold scale of Q^m S (m^1.5 yr^-0.5). */
        public double omegaC = 60;
        /** Effective hillslope diffusivity (m2/yr). */
        public double kd = 10;
        /** Erodibility of crust that is not being deformed, as a share of that of an active belt. */
        public double kQuiet = 0.08;
        /** Extra runoff (m/yr) on ground 2.5 km and more above the lowland (orographic precipitation). */
        public double oroRunoff = 0.6;
        /** Crust and mantle density ratio. */
        public double rhoRatio = 2700.0 / 3300.0;
        /**
         * Highest surface (m) thickening crust can be pushed to, and the band (m) below it over which thickening
         * fades: above it the crust spreads under its own weight as fast as the plates push (Molnar and Lyon-Caen
         * 1988; the thin viscous sheet of England and Houseman 1989), so plateaus level off near 5 km.
         */
        public double zMax = 5500, zMaxBand = 2000;
        /** Flexural parameter (km): about 90 km for an elastic thickness of 25 km. */
        public double alphaKm = 90;
        /** Grid cells per flexure cell (each way). */
        public int flexBlock = 3;
        /** Time step boundaries (Myr, increasing, negative = past). */
        public double[] times;
        public long seed;
    }

    public static final class Result {
        /** Relief above the base (m). */
        public float[] relief;
        /** Total erosion (m of rock removed) and drainage area (m2). */
        public float[] eroded, drainage;
        /** Receiver of each cell (itself for outlets). */
        public int[] receiver;
        /** Mean erosion rate (m/Myr) over the last step. */
        public float[] erosionRate;
    }

    private static final int[] DG = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final int[] DC = {-1, 0, 1, -1, 1, -1, 0, 1};

    /**
     * Runs the model.
     *
     * @param base   the ground the relief stands on (m above the sea)
     * @param fixed  base-level cells (sea, polar ice): never change
     * @param runoff effective runoff (m/yr)
     * @param kf     erodibility factor (1 = ordinary), or null
     * @param relief0 initial relief (m above base), or null for none
     */
    public static Result run(Grid g, float[] base, boolean[] fixed, float[] runoff, float[] kf, float[] relief0,
                             Thickening thick, Params p) {
        final int w = g.w, h = g.h, n = w * h;
        final double[] z = new double[n];
        for (int k = 0; k < n; k++) z[k] = base[k] + (relief0 != null && !fixed[k] ? relief0[k] : 0);
        final double[] zf = new double[n];
        final int[] rec = new int[n], stack = new int[n];
        final double[] q = new double[n], len = new double[n];
        final float[] th = new float[n];
        final double[] load = new double[n], ePrev = new double[n], eroded = new double[n], spread = new double[n];
        final int[] hash = new int[n];
        for (int k = 0; k < n; k++) hash[k] = LandscapeEvolution.mix(p.seed, k / w, k % w);
        // outlets: fixed cells next to a free one
        int nOut = 0;
        int[] outlets = new int[n];
        for (int k = 0; k < n; k++) {
            if (!fixed[k]) continue;
            for (int d = 0; d < 8; d++) {
                int nb = nb(k, d, w, h);
                if (nb >= 0 && !fixed[nb]) {
                    outlets[nOut++] = k;
                    break;
                }
            }
        }
        final Flexure flex = new Flexure(g, p.alphaKm * 1000, p.flexBlock);
        final double[] sl8 = new double[8 * h];
        for (int r = 0; r < h; r++) for (int d = 0; d < 8; d++) sl8[r * 8 + d] = stepLen(g, r, d);
        final boolean sqrtM = p.m == 0.5;
        final LandscapeEvolution.Heap heap = new LandscapeEvolution.Heap(1 << 16);
        final boolean[] seen = new boolean[n];
        double[] rate = new double[n];
        final float[] disp = new float[n];
        int ns = 0;
        for (int step = 0; step + 1 < p.times.length; step++) {
            double t0 = p.times[step], t1 = p.times[step + 1], dt = t1 - t0, dtYr = dt * 1e6;
            Arrays.fill(th, 0f);
            thick.rate(t0, t1, th);
            for (int k = 0; k < n; k++)
                if (th[k] > 0 && z[k] > p.zMax - p.zMaxBand) {
                    // (and not past it within the step: the surface rises by about (1 - rho_c / rho_m) of the thickening)
                    double room = (p.zMax - z[k]) / ((1 - p.rhoRatio) * dt);
                    th[k] = (float) Math.max(0, Math.min(th[k] * (1 - smooth01((z[k] - p.zMax + p.zMaxBand) / p.zMaxBand)), room));
                }
            // 1. uplift with flexural isostasy of the change in load (thickening minus last step's erosion)
            for (int k = 0; k < n; k++) load[k] = fixed[k] ? 0 : (th[k] - ePrev[k]) * dt;
            double[] defl = flex.deflect(load);
            Arrays.fill(disp, 0f);
            thick.surface(t0, t1, disp);
            for (int k = 0; k < n; k++) {
                if (fixed[k]) continue;
                // (what erosion took last step left the surface already; only its rebound is new)
                double z0 = z[k];
                z[k] += th[k] * dt - p.rhoRatio * defl[k] + disp[k];
                // thickening never pushes the surface past the plateau limit within a step: a narrow belt is not held
                // down by the plate as a wide one is (the cap above credits it with full Airy compensation), and the
                // crust that would stand higher spreads away (without this, the front of a thick collision wedge rose
                // as a strip one or two cells wide to 14-16 km)
                if (th[k] > 0 && z[k] > p.zMax && z[k] > z0) {
                    double zc = Math.max(z0, p.zMax);
                    // (and leaves the load with it)
                    spread[k] = (z[k] - zc) / dt;
                    z[k] = zc;
                } else spread[k] = 0;
            }
            // 2. Priority-Flood + epsilon from the outlets: pop order = receivers-first stack
            Arrays.fill(seen, false);
            heap.clear();
            for (int i = 0; i < nOut; i++) {
                int k = outlets[i];
                seen[k] = true;
                zf[k] = z[k];
                heap.push(z[k], k, hash[k]);
            }
            ns = 0;
            while (heap.size > 0) {
                int c = heap.pop();
                if (!fixed[c]) stack[ns++] = c;
                for (int d = 0; d < 8; d++) {
                    int nb = nb(c, d, w, h);
                    if (nb < 0 || seen[nb] || fixed[nb]) continue;
                    seen[nb] = true;
                    zf[nb] = Math.max(z[nb], zf[c] + 1e-3);
                    heap.push(zf[nb], nb, hash[nb]);
                }
            }
            // steepest lower neighbour on the filled surface
            for (int s = 0; s < ns; s++) {
                int k = stack[s];
                int gr = k / w;
                double best = -1, bl = 1;
                int br = k;
                for (int d = 0; d < 8; d++) {
                    int nb = nb(k, d, w, h);
                    if (nb < 0) continue;
                    double l = sl8[gr * 8 + d];
                    double sl = (zf[k] - zf[nb]) / l;
                    if (sl > best && zf[nb] < zf[k]) {
                        best = sl;
                        br = nb;
                        bl = l;
                    }
                }
                rec[k] = br;
                len[k] = bl;
            }
            // 3. discharge, donors first
            for (int s = 0; s < ns; s++) {
                int k = stack[s];
                // more rain on high ground (an orographic precipitation gradient, up to about 2.5 km above the lowland)
                double ro = Math.max(0, runoff[k]) + p.oroRunoff * smooth01((z[k] - base[k]) / 2500);
                q[k] = ro * g.area[k / w];
            }
            for (int s = ns - 1; s >= 0; s--) {
                int k = stack[s];
                int r = rec[k];
                if (r != k && !fixed[r]) q[r] += q[k];
            }
            // 4. implicit stream-power incision with the smooth threshold; depressions filled to their spill level
            for (int s = 0; s < ns; s++) {
                int k = stack[s];
                double zk = z[k];
                if (zf[k] - zk > 0.5) {
                    // a closed depression: sediment fills it
                    z[k] = zf[k];
                    rate[k] = (zk - z[k]) / dt;
                    continue;
                }
                int r = rec[k];
                double ze = z[r], drop = zk - ze;
                double zn = zk;
                if (drop > 0 && r != k) {
                    // rock is weak where the crust is being deformed now (fractured, young sediment) and strong where
                    // it has been quiet (old crystalline cores): Molnar, Anderson and Anderson 2007
                    double kk = p.k * (kf != null ? kf[k] : 1.0) * (p.kQuiet + (1 - p.kQuiet) * smooth01(th[k] / 150.0));
                    double a = (sqrtM ? Math.sqrt(q[k]) : Math.pow(q[k], p.m)) / len[k];
                    double c = dtYr * kk;
                    // far above the threshold F(x) = x - x_c: closed form; else Tadpole's Newton solve
                    double x = (drop + c * p.omegaC) / (1 / a + c);
                    if (x < 12 * p.omegaC) x = LandscapeEvolution.solveX(a, c, p.omegaC, drop);
                    zn = ze + x / a;
                }
                // never below the base (unless subsidence put it there)
                zn = Math.max(zn, Math.min(zk, base[k]));
                z[k] = zn;
                rate[k] = (zk - zn) / dt;
            }
            // 5. hillslope diffusion (explicit, conservative; the sea takes what reaches it)
            if (p.kd > 0) diffuse(g, z, fixed, base, p.kd * dtYr, rate, dt, stack, ns);
            for (int k = 0; k < n; k++) {
                if (fixed[k]) continue;
                ePrev[k] = rate[k] + spread[k];
                eroded[k] += rate[k] * dt;
            }
        }
        Result res = new Result();
        res.relief = new float[n];
        res.eroded = new float[n];
        res.drainage = new float[n];
        res.erosionRate = new float[n];
        res.receiver = rec;
        for (int k = 0; k < n; k++) {
            res.relief[k] = fixed[k] ? 0f : (float) (z[k] - base[k]);
            res.eroded[k] = (float) eroded[k];
            res.erosionRate[k] = (float) ePrev[k];
        }
        // drainage area of the last routing
        double[] a = new double[n];
        for (int s = 0; s < ns; s++) a[stack[s]] = g.area[stack[s] / w];
        for (int s = ns - 1; s >= 0; s--) {
            int k = stack[s], r = rec[k];
            if (r != k && !fixed[r]) a[r] += a[k];
        }
        for (int k = 0; k < n; k++) res.drainage[k] = (float) a[k];
        return res;
    }

    private static double smooth01(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    static int nb(int k, int d, int w, int h) {
        int gr = k / w + DG[d];
        if (gr < 0 || gr >= h) return -1;
        return gr * w + Math.floorMod(k % w + DC[d], w);
    }

    static double stepLen(Grid g, int gr, int d) {
        if (DG[d] == 0) return g.dx[gr];
        if (DC[d] == 0) return g.dy;
        int g2 = Math.max(0, Math.min(g.h - 1, gr + DG[d]));
        return Math.hypot(g.dy, 0.5 * (g.dx[gr] + g.dx[g2]));
    }

    /**
     * Linear diffusion of {@code z} by kappa (m2) in total, one explicit step whose fluxes are capped for stability
     * (where the east-west spacing is small, near the poles, the east-west flux is weaker than it should be).
     * Records the change in {@code rate}.
     */
    private static void diffuse(Grid g, double[] z, boolean[] fixed, float[] base, double kappa, double[] rate, double dt,
                                int[] cells, int nc) {
        int w = g.w, h = g.h;
        double[] dz = new double[w * h];
        for (int i = 0; i < nc; i++) {
            int k = cells[i], r = k / w, c = k % w;
            double dx = g.dx[r];
            double kx = Math.min(kappa, 0.12 * dx * dx), ky = Math.min(kappa, 0.12 * g.dy * g.dy);
            int e = r * w + (c + 1) % w, wv = r * w + (c + w - 1) % w;
            double lap = kx * (z[e] - 2 * z[k] + z[wv]) / (dx * dx);
            if (r > 0 && r + 1 < h) lap += ky * (z[k - w] - 2 * z[k] + z[k + w]) / (g.dy * g.dy);
            dz[k] = lap;
        }
        for (int i = 0; i < nc; i++) {
            int k = cells[i];
            double zn = Math.max(z[k] + dz[k], Math.min(z[k], base[k]));
            rate[k] += (z[k] - zn) / dt;
            z[k] = zn;
        }
    }

    /**
     * Flexure of a thin elastic plate under a load of crust, on a coarser grid (blocks of b x b cells): the
     * deflection under a point load is proportional to {@code -kei(r / alpha)} (Hetényi 1946), normalised so that
     * a wide uniform load sinks by exactly its own thickness (times the density ratio, applied by the caller).
     */
    static final class Flexure {
        final Grid g;
        final int b, cw, ch;
        final double[] cArea;
        /** Per coarse row: the stencil (row offsets, column offsets, weights normalised by the source's sum). */
        final int[][] sRow, sCol;
        final double[][] sW;
        /** Per coarse row: where the stencil's entries of each row offset start (index dr + rr; one past the end). */
        final int[][] sStart;
        final int rr;

        Flexure(Grid g, double alpha, int b) {
            this.g = g;
            this.b = b;
            this.cw = g.w / b;
            this.ch = (g.h + b - 1) / b;
            cArea = new double[ch];
            double[] cdx = new double[ch];
            for (int r = 0; r < ch; r++) {
                double a = 0, dx = 0;
                int m = 0;
                for (int i = r * b; i < Math.min(g.h, r * b + b); i++) {
                    a += g.area[i];
                    dx += g.dx[i];
                    m++;
                }
                cArea[r] = a * b;
                cdx[r] = dx / m * b;
            }
            double cdy = g.dy * b;
            rr = (int) Math.ceil(4.5 * alpha / cdy);
            sStart = new int[ch][2 * rr + 2];
            sRow = new int[ch][];
            sCol = new int[ch][];
            sW = new double[ch][];
            for (int r = 0; r < ch; r++) {
                java.util.List<int[]> off = new java.util.ArrayList<>();
                java.util.List<Double> wt = new java.util.ArrayList<>();
                double sum = 0;
                for (int dr = -rr; dr <= rr; dr++) {
                    int r2 = r + dr;
                    sStart[r][dr + rr] = off.size();
                    if (r2 < 0 || r2 >= ch) continue;
                    double dxm = 0.5 * (cdx[r] + cdx[r2]);
                    int rc = (int) Math.min(cw / 2, Math.ceil(4.5 * alpha / Math.max(dxm, 0.05 * cdy)));
                    rc = Math.min(rc, 40);
                    for (int dc = -rc; dc <= rc; dc++) {
                        double d = Math.hypot(dr * cdy, dc * dxm);
                        double v = -kei(d / alpha);
                        if (d > 4.5 * alpha) continue;
                        off.add(new int[]{dr, dc});
                        wt.add(v);
                        sum += v * cArea[r2];
                    }
                }
                int m = off.size();
                sStart[r][2 * rr + 1] = m;
                sRow[r] = new int[m];
                sCol[r] = new int[m];
                sW[r] = new double[m];
                for (int i = 0; i < m; i++) {
                    sRow[r][i] = off.get(i)[0];
                    sCol[r][i] = off.get(i)[1];
                    // a load of thickness L on this coarse cell: deflection L * area * kei / sum at each target
                    sW[r][i] = wt.get(i) * cArea[r] / sum;
                }
            }
        }

        /** Deflection (m, positive down) of each cell under the load (m of crust; positive = added). */
        double[] deflect(double[] load) {
            int w = g.w, h = g.h;
            double[] cl = new double[cw * ch];
            boolean any = false;
            for (int r = 0; r < h; r++) {
                int cr = r / b;
                for (int c = 0; c < w; c++) {
                    double v = load[r * w + c];
                    if (v == 0) continue;
                    any = true;
                    cl[cr * cw + Math.min(cw - 1, c / b)] += v * g.area[r] / cArea[cr];
                }
            }
            double[] out = new double[w * h];
            if (!any) return out;
            double[] cd = new double[cw * ch];
            // scatter, by target rows in parallel (each target row gathers from its sources)
            IntStream.range(0, ch).parallel().forEach(tr -> {
                for (int sr = Math.max(0, tr - rr); sr < Math.min(ch, tr + rr + 1); sr++) {
                    int dr = tr - sr;
                    int[] colO = sCol[sr];
                    double[] wt = sW[sr];
                    for (int i = sStart[sr][dr + rr], i1 = sStart[sr][dr + rr + 1]; i < i1; i++) {
                        int dc = colO[i];
                        double wv = wt[i];
                        for (int sc = 0; sc < cw; sc++) {
                            double v = cl[sr * cw + sc];
                            if (v == 0) continue;
                            cd[tr * cw + Math.floorMod(sc + dc, cw)] += v * wv;
                        }
                    }
                }
            });
            // back to the fine grid (bilinear between coarse cell centres, periodic east-west)
            for (int r = 0; r < h; r++) {
                double fy = (r + 0.5) / b - 0.5;
                int y0 = (int) Math.floor(fy);
                double ty = fy - y0;
                int ya = Math.max(0, Math.min(ch - 1, y0)), yb = Math.max(0, Math.min(ch - 1, y0 + 1));
                for (int c = 0; c < w; c++) {
                    double fx = (c + 0.5) / b - 0.5;
                    int x0 = (int) Math.floor(fx);
                    double tx = fx - x0;
                    int xa = Math.floorMod(x0, cw), xb = Math.floorMod(x0 + 1, cw);
                    out[r * w + c] = (cd[ya * cw + xa] * (1 - tx) + cd[ya * cw + xb] * tx) * (1 - ty)
                            + (cd[yb * cw + xa] * (1 - tx) + cd[yb * cw + xb] * tx) * ty;
                }
            }
            return out;
        }
    }

    /**
     * The Kelvin function kei(x) (series of Abramowitz and Stegun 9.9.12 with 9.9.10-11), for 0 &lt;= x &lt;= about 8.
     * kei(0) = -pi/4; its first zero is near 3.91 (where the plate's deflection changes sign: the forebulge beyond).
     */
    static double kei(double x) {
        if (x < 1e-9) return -Math.PI / 4;
        double y = x * x / 4;          // (x/2)^2
        double ber = 0, bei = 0, sum = 0;
        double termBer = 1;            // (x/2)^(4k) / ((2k)!)^2, signed
        double termBei = y;            // (x/2)^(4k+2) / ((2k+1)!)^2, signed
        double psi = -0.5772156649015329 + 1.0;   // psi(2) = 1 - gamma
        for (int k = 0; k < 30; k++) {
            ber += termBer;
            bei += termBei;
            sum += psi * termBei;
            // next: psi(2k+4) = psi(2k+2) + 1/(2k+2) + 1/(2k+3)
            psi += 1.0 / (2 * k + 2) + 1.0 / (2 * k + 3);
            double a = (2 * k + 1.0) * (2 * k + 2.0), c = (2 * k + 2.0) * (2 * k + 3.0);
            termBer *= -y * y / (a * a);
            termBei *= -y * y / (c * c);
            if (Math.abs(termBer) + Math.abs(termBei) < 1e-17 * (Math.abs(ber) + Math.abs(bei) + 1)) break;
        }
        return -Math.log(x / 2) * bei - Math.PI / 4 * ber + sum;
    }
}
