package com.github.xandergos.terraindiffusionmc.worldgen.periglacial;

import java.util.SplittableRandom;

/**
 * Thermal-contraction crack networks after Plug and Werner (2001, "Fracture networks in frozen ground",
 * J. Geophys. Res. 106(B5), 8599-8613; 2002, "Nonlinear dynamics of ice-wedge networks and resulting sensitivity
 * to severe cooling events", Nature 417, 929-933), run offline on a periodic lattice to make the ice-wedge
 * polygon template of {@link PatternedGround}.
 *
 * <p>Each winter the frozen ground is put under a uniform horizontal tension {@code s0} (cooling; the severity
 * varies from winter to winter). Cracks open one at a time, each where the tension most exceeds the local
 * strength, and run in both directions perpendicular to the largest principal tension. An open crack relieves
 * the tension near it, the component across the crack almost entirely and the component along it partly, over
 * a length {@link #RELIEF} (of the order of the crack depth): so a crack that approaches an open crack turns to
 * meet it at right angles and stops there (the T junctions of young networks), and the next crack opens far
 * from the others, which sets the polygon size. A tip stops when the tension at it falls below the propagation
 * threshold. A winter ends when the tension is below the strength everywhere.
 *
 * <p>Between winters the cracks fill with ice and become ice wedges: a wedge is weaker than the ground around
 * it, so next winter's cracks start on the wedges and their tips follow them where the stress allows. Over many
 * winters the network is re-cracked along mostly the same lines, while the deviations at junctions turn some T
 * junctions into Y junctions and make the polygons more equant, the evolution Plug and Werner describe. The
 * stored template is the cracking frequency over the last winters, i.e. how developed the wedge (and its
 * surface trough) is.
 *
 * <p>Departures from the papers: the stress field is not solved from elasticity: the relief around each crack is
 * the closed-form exponential decay of the papers' approximate model, applied from the nearest crack only;
 * the lattice is square with a continuous tip position.
 */
public final class IceWedgeModel {
    /** Relief length in cells (about the crack depth). */
    static final double RELIEF = 4.0;
    /** Share of the crack-parallel tension relieved next to a crack. */
    static final double KAPPA = 0.6;
    /** Strength of unbroken ground; propagation threshold as a share of it; wedge weakening per unit maturity. */
    static final double S0 = 1.0, PROP = 0.55, WEDGE_WEAK = 0.4;
    /** Mean winter tension and its winter-to-winter variation. */
    static final double SIGMA = 1.12, SIGMA_SD = 0.06;
    /** How strongly a tip is drawn into an old wedge next to its path. */
    static final double FOLLOW = 1.6;

    final int n;
    final SplittableRandom rnd;
    /** Ice-wedge maturity (0..1) and the wedge's direction (radians, mod pi). */
    final float[] wedge, wedgeDir;
    /** Per-cell strength heterogeneity. */
    final float[] grain;
    /** Cracking frequency (exponential average over winters). */
    final float[] freq;
    // this winter
    final float[] dist, nrmx, nrmy;
    final int[] crackId;
    int crackCount;

    public IceWedgeModel(int n, long seed) {
        this.n = n;
        this.rnd = new SplittableRandom(seed);
        wedge = new float[n * n];
        wedgeDir = new float[n * n];
        grain = new float[n * n];
        freq = new float[n * n];
        dist = new float[n * n];
        nrmx = new float[n * n];
        nrmy = new float[n * n];
        crackId = new int[n * n];
        for (int i = 0; i < grain.length; i++) grain[i] = (float) (0.12 * (rnd.nextDouble() - 0.5));
    }

    private int idx(int x, int y) {
        return Math.floorMod(y, n) * n + Math.floorMod(x, n);
    }

    /** Largest principal tension at cell c (s0 = winter tension) and its direction (x, y) into out. */
    private double principal(int c, double s0, double[] out) {
        double f = Math.exp(-dist[c] / RELIEF);
        double nx = nrmx[c], ny = nrmy[c];
        if (f < 1e-4 || (nx == 0 && ny == 0)) {
            out[0] = Double.NaN;   // isotropic: no preferred direction
            out[1] = Double.NaN;
            return s0;
        }
        // tension across the nearest crack s0(1-f), along it s0(1-kappa f): the larger is along the crack
        out[0] = -ny;
        out[1] = nx;
        return s0 * (1 - KAPPA * f);
    }

    /** Pull of the old wedges on a tip at cell c: the wedge there, or half that of the strongest neighbour. */
    private double attract(int c) {
        double a = wedge[c];
        int x = c % n, y = c / n;
        for (int k = 0; k < 8; k++) a = Math.max(a, 0.5 * wedge[idx(x + DX[k], y + DY[k])]);
        return a;
    }

    private double strength(int c) {
        return S0 * (1 + grain[c]) * (1 - WEDGE_WEAK * wedge[c]);
    }

    /** One winter of cracking. */
    void winter(double s0) {
        java.util.Arrays.fill(dist, Float.MAX_VALUE);
        java.util.Arrays.fill(nrmx, 0f);
        java.util.Arrays.fill(nrmy, 0f);
        java.util.Arrays.fill(crackId, 0);
        crackCount = 0;
        double[] pd = new double[2];
        for (int guard = 0; guard < 4000; guard++) {
            // the cell where the tension most exceeds the strength
            int best = -1;
            double bestEx = 0;
            for (int c = 0; c < n * n; c++) {
                if (crackId[c] != 0 || dist[c] < 2.5f) continue;   // a new crack opens clear of the open ones
                double ex = principal(c, s0, pd) - strength(c);
                if (ex > bestEx) {
                    bestEx = ex;
                    best = c;
                }
            }
            if (best < 0) break;
            crack(best, s0);
        }
        for (int c = 0; c < n * n; c++) {
            boolean cracked = crackId[c] != 0;
            freq[c] = 0.9f * freq[c] + (cracked ? 0.1f : 0f);
            // a wedge that stops cracking stops growing and its pull on new cracks fades
            wedge[c] *= 0.9f;
            if (cracked) {
                wedge[c] = Math.min(1f, wedge[c] + 0.3f);
                wedgeDir[c] = (float) Math.atan2(-nrmx[c], nrmy[c]);
            }
        }
    }

    /** Opens a crack at cell c and runs both tips. */
    private void crack(int c, double s0) {
        int id = ++crackCount;
        double[] pd = new double[2];
        principal(c, s0, pd);
        double hx, hy;
        if (Double.isNaN(pd[0])) {
            // no crack near: on a wedge follow it, else any direction
            double a = wedge[c] > 0 ? wedgeDir[c] : rnd.nextDouble() * Math.PI;
            hx = Math.cos(a);
            hy = Math.sin(a);
        } else {
            hx = -pd[1];   // perpendicular to the largest tension
            hy = pd[0];
        }
        double cx = c % n + 0.5, cy = c / n + 0.5;
        java.util.List<int[]> cells = new java.util.ArrayList<>();
        mark(c, id, cells);
        run(cx, cy, hx, hy, s0, id, cells);
        run(cx, cy, -hx, -hy, s0, id, cells);
        // the crack relieves the tension around it
        for (int[] cell : cells) relieve(cell[0], cell[1], cell[2], cell[3]);
    }

    private void mark(int c, int id, java.util.List<int[]> cells) {
        crackId[c] = id;
        cells.add(new int[]{c % n, c / n, 0, 0});
    }

    private void run(double px, double py, double hx, double hy, double s0, int id, java.util.List<int[]> cells) {
        double[] pd = new double[2];
        int start = cells.size();
        int last = idx((int) Math.floor(px), (int) Math.floor(py));
        for (int step = 0; step < 3 * n; step++) {
            // desired heading: perpendicular to the largest tension at the tip (keep the sense)
            double dx = hx, dy = hy;
            principal(last, s0, pd);
            if (!Double.isNaN(pd[0])) {
                double qx = -pd[1], qy = pd[0];
                if (qx * hx + qy * hy < 0) {
                    qx = -qx;
                    qy = -qy;
                }
                double f = Math.exp(-dist[last] / RELIEF);
                dx = hx + 1.5 * f * qx;
                dy = hy + 1.5 * f * qy;
            }
            // among three headings, prefer the one that follows a weak old wedge
            double bestScore = -1e9, bx = dx, by = dy;
            double len = Math.hypot(dx, dy);
            dx /= len;
            dy /= len;
            for (int k = -2; k <= 2; k++) {
                double a = k * 0.4;
                double ex = dx * Math.cos(a) - dy * Math.sin(a), ey = dx * Math.sin(a) + dy * Math.cos(a);
                int cc = idx((int) Math.floor(px + 0.8 * ex), (int) Math.floor(py + 0.8 * ey));
                int c2 = idx((int) Math.floor(px + 1.6 * ex), (int) Math.floor(py + 1.6 * ey));
                double score = Math.cos(a) + FOLLOW * (attract(cc) + 0.5 * attract(c2)) + 0.2 * (rnd.nextDouble() - 0.5);
                if (score > bestScore) {
                    bestScore = score;
                    bx = ex;
                    by = ey;
                }
            }
            hx = bx;
            hy = by;
            px += 0.8 * hx;
            py += 0.8 * hy;
            int c = idx((int) Math.floor(px), (int) Math.floor(py));
            if (c == last) continue;
            last = c;
            if (crackId[c] != 0) {
                // met an open crack (another one, or this one far behind): join and stop
                if (crackId[c] != id || cells.size() - start > 6) return;
                continue;
            }
            mark(c, id, cells);
            int[] cell = cells.get(cells.size() - 1);
            cell[2] = (int) Math.round(1000 * -hy);
            cell[3] = (int) Math.round(1000 * hx);
            // the tip stops where the tension falls below the propagation threshold
            if (principal(c, s0, pd) < PROP * strength(c)) return;
        }
    }

    /** Lowers the stored tension around a crack cell (x, y) with normal (nx, ny)/1000. */
    private void relieve(int x, int y, int nxm, int nym) {
        double nx = nxm / 1000.0, ny = nym / 1000.0;
        if (nx == 0 && ny == 0) {
            // initiation cell: take the normal of a neighbouring crack cell
            for (int k = 0; k < 8 && nx == 0 && ny == 0; k++) {
                int c = idx(x + DX[k], y + DY[k]);
                if (crackId[c] != 0 && dist[c] == 0) {
                    nx = nrmx[c];
                    ny = nrmy[c];
                }
            }
            if (nx == 0 && ny == 0) {
                nx = 1;
            }
        }
        int r = (int) Math.ceil(5 * RELIEF);
        for (int oy = -r; oy <= r; oy++) {
            for (int ox = -r; ox <= r; ox++) {
                float d = (float) Math.hypot(ox, oy);
                if (d > r) continue;
                int c = idx(x + ox, y + oy);
                if (d < dist[c]) {
                    dist[c] = d;
                    nrmx[c] = (float) nx;
                    nrmy[c] = (float) ny;
                }
            }
        }
    }

    static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
    static final int[] DY = {0, 1, 1, 1, 0, -1, -1, -1};

    /** Runs {@code winters} winters of varying severity. */
    public void run(int winters) {
        for (int w = 0; w < winters; w++) winter(SIGMA * (1 + SIGMA_SD * rnd.nextGaussian()));
    }

    /** Cracking frequency over the last winters (0..1), the wedge's development. */
    public float[] activity() {
        float[] out = new float[n * n];
        float max = 1e-6f;
        for (float v : freq) max = Math.max(max, v);
        for (int c = 0; c < out.length; c++) out[c] = Math.min(1f, freq[c] / (0.8f * max));
        return out;
    }
}
