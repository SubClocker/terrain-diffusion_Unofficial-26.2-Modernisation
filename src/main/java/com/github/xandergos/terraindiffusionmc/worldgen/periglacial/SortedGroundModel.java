package com.github.xandergos.terraindiffusionmc.worldgen.periglacial;

import java.util.SplittableRandom;

/**
 * Kessler and Werner's (2003) model of sorted patterned ground ("Self-organization of sorted patterned
 * ground", Science 299, 380-383), run offline on a small periodic domain to make the templates that
 * {@link PatternedGround} samples.
 *
 * <p>The model is a set of stones (particles in the plane, one stone diameter = one length unit) moving over
 * a continuum of fine soil. Each step picks one stone at random and applies the paper's two feedbacks:
 * <ol>
 *   <li><b>lateral sorting</b>: freezing fronts tilt at stone-soil borders and push stones towards the
 *   stone-rich side, so the stone moves up the local stone-concentration gradient, by a distance
 *   proportional to that gradient ({@link #A_LS});</li>
 *   <li><b>stone-domain squeezing</b>: soil domains heave and squeeze the stone domains between them, which
 *   lengthen along their own axis; the stone moves along the long axis of the local stone domain (the major
 *   axis of the stones' second moment within {@link #R_SQ}), away from the domain's centre, by a distance
 *   proportional to the local soil concentration and to how elongated the domain already is (the
 *   {@code squeeze} constant, the "confinement" of the paper);</li>
 *   <li>stone domains cannot be packed beyond one stone per unit area: where they are full the stone
 *   avalanches outward, down the concentration gradient, instead (the piles "avalanche at the top").</li>
 * </ol>
 * On a hillslope every stone also creeps downslope by frost creep, faster where the ground is soil-rich
 * (fine soil heaves more than stones), the differential motion that draws domains out into stripes along the
 * fall line; Kessler and Werner (2003) obtained stripes once the slope exceeded a few degrees.
 * A small random jitter stands for the irregularity of individual heave events.
 *
 * <p>The pattern selected depends, as in the paper's phase diagram, on the stone concentration (the fraction
 * of the area the stones would cover; high: soil circles inside connected stone borders, middle: labyrinths,
 * low: stone islands), on the confinement and on the slope (stripes). The paper's supplementary rules are not
 * reproduced line by line (they were not available when this was written): the neighbourhood radii and rate
 * constants here were chosen so that the regimes appear; the length unit is calibrated to real metres in
 * {@link PatternTemplates} from the emergent wavelength.
 */
public final class SortedGroundModel {
    /** Radius of the packing (avalanche) test, of the sorting gradient and of the squeezing axis. */
    static final double R_C = 2.0, R_LS = 3.0, R_SQ = 5.0;
    /** Rate constants: sorting, avalanche step, frost creep, jitter. */
    static final double A_LS = 1.2, A_AV = 0.6, A_CREEP = 0.9, JITTER = 0.08;
    /** Largest move of one stone in one step. */
    static final double MAX_STEP = 0.8;
    /** Bias of the squeezing axis towards the fall line, per unit gradient. */
    static final double B_SLOPE = 14.0;

    final int L;
    final int n;
    final double[] x, y;
    final double squeeze, tanSlope;
    final SplittableRandom rnd;
    // cell list (cell size >= R_SQ), doubly linked
    final int nc;
    final double cs;
    final int[] head, next, prev, cellOf;

    /**
     * @param L        side of the periodic domain in stone diameters
     * @param phi      stone concentration (stones per unit area, 0..1)
     * @param squeeze  squeezing (confinement) rate constant
     * @param slopeDeg hillslope gradient; the fall line is +y
     */
    public SortedGroundModel(int L, double phi, double squeeze, double slopeDeg, long seed) {
        this.L = L;
        this.n = (int) Math.round(phi * L * L);
        this.squeeze = squeeze;
        this.tanSlope = Math.tan(Math.toRadians(slopeDeg));
        this.rnd = new SplittableRandom(seed);
        this.nc = Math.max(3, (int) Math.floor(L / R_SQ));
        this.cs = L / (double) nc;
        x = new double[n];
        y = new double[n];
        head = new int[nc * nc];
        java.util.Arrays.fill(head, -1);
        next = new int[n];
        prev = new int[n];
        cellOf = new int[n];
        for (int i = 0; i < n; i++) {
            x[i] = rnd.nextDouble() * L;
            y[i] = rnd.nextDouble() * L;
            insert(i);
        }
    }

    private int cellIndex(double px, double py) {
        int cx = Math.min(nc - 1, (int) (px / cs)), cy = Math.min(nc - 1, (int) (py / cs));
        return cy * nc + cx;
    }

    private void insert(int i) {
        int c = cellIndex(x[i], y[i]);
        cellOf[i] = c;
        prev[i] = -1;
        next[i] = head[c];
        if (head[c] >= 0) prev[head[c]] = i;
        head[c] = i;
    }

    private void remove(int i) {
        int c = cellOf[i];
        if (prev[i] >= 0) next[prev[i]] = next[i];
        else head[c] = next[i];
        if (next[i] >= 0) prev[next[i]] = prev[i];
    }

    private double wrap(double d) {
        if (d > 0.5 * L) return d - L;
        if (d < -0.5 * L) return d + L;
        return d;
    }

    private double wrapPos(double p) {
        p %= L;
        if (p < 0) p += L;
        if (p >= L) p -= L;
        return p;
    }

    // scratch for one neighbourhood
    private double[] ndx = new double[256], ndy = new double[256], nr2 = new double[256];
    private int nn;

    /** Gathers the stones within R_SQ of (px, py), excluding {@code self}. */
    private void gather(double px, double py, int self) {
        nn = 0;
        int cx = Math.min(nc - 1, (int) (px / cs)), cy = Math.min(nc - 1, (int) (py / cs));
        double r2max = R_SQ * R_SQ;
        for (int oy = -1; oy <= 1; oy++) {
            int yy = Math.floorMod(cy + oy, nc);
            for (int ox = -1; ox <= 1; ox++) {
                int xx = Math.floorMod(cx + ox, nc);
                for (int j = head[yy * nc + xx]; j >= 0; j = next[j]) {
                    if (j == self) continue;
                    double dx = wrap(x[j] - px), dy = wrap(y[j] - py);
                    double r2 = dx * dx + dy * dy;
                    if (r2 >= r2max) continue;
                    if (nn == ndx.length) {
                        ndx = java.util.Arrays.copyOf(ndx, nn * 2);
                        ndy = java.util.Arrays.copyOf(ndy, nn * 2);
                        nr2 = java.util.Arrays.copyOf(nr2, nn * 2);
                    }
                    ndx[nn] = dx;
                    ndy[nn] = dy;
                    nr2[nn] = r2;
                    nn++;
                }
            }
        }
    }

    /** One step: a stone picked at random is sorted, squeezed (or avalanches), creeps and jitters. */
    void step() {
        int i = rnd.nextInt(n);
        double px = x[i], py = y[i];
        gather(px, py, i);
        double rc2 = R_C * R_C, rls2 = R_LS * R_LS;
        int nC = 1, nSq = 1;
        double cxs = 0, cys = 0;           // centroid offsets within R_C
        double sx = 0, sy = 0;             // sorting sums within R_LS
        double mx = 0, my = 0;             // squeezing moments within R_SQ
        double mxx = 0, myy = 0, mxy = 0;
        for (int k = 0; k < nn; k++) {
            double dx = ndx[k], dy = ndy[k], r2 = nr2[k];
            if (r2 < rc2) {
                nC++;
                cxs += dx;
                cys += dy;
            }
            if (r2 < rls2) {
                sx += dx;
                sy += dy;
            }
            nSq++;
            mx += dx;
            my += dy;
            mxx += dx * dx;
            myy += dy * dy;
            mxy += dx * dy;
        }
        double cLocal = nC / (Math.PI * rc2);
        double soil = Math.max(0.0, 1.0 - nSq / (Math.PI * R_SQ * R_SQ));
        double ddx, ddy;
        if (cLocal > 1.0) {
            // full: avalanche outward, away from the centre of the local pile
            double len = Math.hypot(cxs, cys);
            double ux, uy;
            if (len < 1e-9) {
                double a = rnd.nextDouble() * 2 * Math.PI;
                ux = Math.cos(a);
                uy = Math.sin(a);
            } else {
                ux = -cxs / len;
                uy = -cys / len;
            }
            ddx = A_AV * ux;
            ddy = A_AV * uy;
        } else {
            // lateral sorting: up the stone-concentration gradient
            double norm = A_LS / (Math.PI * rls2);
            ddx = norm * sx;
            ddy = norm * sy;
            // squeezing: along the stone domain's long axis, away from its centre
            int m = nSq;   // the stone itself sits at the origin
            double cx = mx / m, cy = my / m;
            double vxx = mxx / m - cx * cx, vyy = myy / m - cy * cy, vxy = mxy / m - cx * cy;
            // on a hillslope the heaving soil domains push downslope as well as sideways: the domains are drawn
            // out along the fall line (the axis is biased towards +y in proportion to the gradient)
            vyy += B_SLOPE * tanSlope * (vxx + vyy);
            double tr = vxx + vyy, det = vxx * vyy - vxy * vxy;
            double disc = Math.sqrt(Math.max(0.0, 0.25 * tr * tr - det));
            double l1 = 0.5 * tr + disc, l2 = 0.5 * tr - disc;
            if (l1 > 1e-9) {
                double ex, ey;
                if (Math.abs(vxy) > 1e-12) {
                    ex = l1 - vyy;
                    ey = vxy;
                } else if (vxx >= vyy) {
                    ex = 1;
                    ey = 0;
                } else {
                    ex = 0;
                    ey = 1;
                }
                double el = Math.hypot(ex, ey);
                ex /= el;
                ey /= el;
                double aniso = (l1 - l2) / (l1 + l2);
                double side = -(cx * ex + cy * ey);   // the stone's position along the axis, relative to the centre
                double mag = squeeze * soil * aniso * Math.min(1.0, Math.abs(side));
                ddx += Math.signum(side) * mag * ex;
                ddy += Math.signum(side) * mag * ey;
            }
        }
        // frost creep down the fall line (+y), faster in soil-rich ground
        ddy += A_CREEP * tanSlope * soil;
        ddx += JITTER * (rnd.nextDouble() * 2 - 1);
        ddy += JITTER * (rnd.nextDouble() * 2 - 1);
        double len = Math.hypot(ddx, ddy);
        if (len > MAX_STEP) {
            ddx *= MAX_STEP / len;
            ddy *= MAX_STEP / len;
        }
        remove(i);
        x[i] = wrapPos(px + ddx);
        y[i] = wrapPos(py + ddy);
        insert(i);
    }

    /** Runs {@code iterations} x n steps. */
    public void run(double iterations) {
        long steps = (long) (iterations * n);
        for (long s = 0; s < steps; s++) step();
    }

    /**
     * Stone concentration on a {@code res x res} periodic grid (cells of L/res), smoothed with a Gaussian of
     * {@code sigma} length units, clamped to 0..1.
     */
    public float[] concentration(int res, double sigma) {
        float[] g = new float[res * res];
        double h = L / (double) res;
        for (int i = 0; i < n; i++) {
            int cx = Math.min(res - 1, (int) (x[i] / h)), cy = Math.min(res - 1, (int) (y[i] / h));
            g[cy * res + cx] += 1f;
        }
        float area = (float) (h * h);
        for (int c = 0; c < g.length; c++) g[c] /= area;
        float[] out = blur(g, res, sigma / h);
        for (int c = 0; c < out.length; c++) out[c] = Math.min(1f, out[c]);
        return out;
    }

    /** Separable periodic Gaussian blur ({@code s} in cells). */
    static float[] blur(float[] g, int res, double s) {
        if (s <= 0) return g.clone();
        int r = (int) Math.ceil(3 * s);
        float[] k = new float[2 * r + 1];
        float sum = 0;
        for (int i = -r; i <= r; i++) sum += k[i + r] = (float) Math.exp(-0.5 * i * i / (s * s));
        for (int i = 0; i < k.length; i++) k[i] /= sum;
        float[] t = new float[g.length], o = new float[g.length];
        for (int yy = 0; yy < res; yy++)
            for (int xx = 0; xx < res; xx++) {
                float v = 0;
                for (int i = -r; i <= r; i++) v += k[i + r] * g[yy * res + Math.floorMod(xx + i, res)];
                t[yy * res + xx] = v;
            }
        for (int yy = 0; yy < res; yy++)
            for (int xx = 0; xx < res; xx++) {
                float v = 0;
                for (int i = -r; i <= r; i++) v += k[i + r] * t[Math.floorMod(yy + i, res) * res + xx];
                o[yy * res + xx] = v;
            }
        return o;
    }
}
