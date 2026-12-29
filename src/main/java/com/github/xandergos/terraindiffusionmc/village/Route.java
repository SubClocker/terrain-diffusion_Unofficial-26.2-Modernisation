package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The line of one road or street over the finished ground: a least-cost path after Galin, Peytavie, Maréchal and
 * Guérin 2010 ("Procedural generation of roads", Computer Graphics Forum 29(2)), smoothed to a curve and graded.
 *
 * <p><b>Path.</b> As in the paper the search runs over a lattice whose nodes are joined by the segments of a mask (here the
 * 16 directions of (1,0), (2,1), (1,1)), the cost of a segment is the integral of slope, curvature and water costs, and
 * bridges are longer straight segments with a cost of their own. Curvature needs the direction of the segment before, so a
 * state is a node and a direction. Bridges only run along an axis of the block grid (a masonry arch built askew to the
 * blocks cannot look right), and the road runs straight onto and off them.
 *
 * <p><b>Curve.</b> The nodes, relaxed, are the control points of a uniform cubic B-spline, sampled about once a block.
 *
 * <p><b>Grade line.</b> The walking level is the mean of the highest line below and the lowest line above the ground that
 * keep to the road's steepest grade, which balances cut against fill; bridge heads and the two ends are fixed.
 */
final class Route {
    /** How a class of road is laid out. */
    static final class Params {
        /** The search is given up where a way would cost more than this. */
        double most = Double.POSITIVE_INFINITY;
        /** Half width of the carriageway. */
        double half = 2;
        /** Steepest grade of the design (rise per block); steeper only where the ground leaves no choice. */
        double grade = 0.16, gradeLimit = 0.5;
        double slopeCost = 6, turnCost = 5, sideCost = 1.5;
        int maxSpan = 48, maxGap = 40;
        double bridgeBase = 14, bridgeCost = 2.2, gapBase = 45, gapCost = 3.5;
        /** Deck above the water at the bridge heads. */
        double clearance = 2;
        /** Whether shallow streams are waded. */
        boolean ford;
        /** Whether the line may go through water on a deck of its own; for a road that finds no other way. */
        boolean wade;
        /** Extra cost per block off the axes of the block grid (streets, whose houses stand square to it). */
        double offAxis = 0;
        /** Deepest cut and highest fill before the grade is relaxed. */
        double maxWork = 3.5;
        /** The steepest climb a cart manages, and how deep a cut or how high a bank is dug before the way becomes steeper than that. */
        double cart = 1e9, deep;
        /** The tightest bend a wagon with its team gets round, as a radius; 0 where nobody drives. */
        double bend;
        /** How far the line may stray to either side of its shortest way on easy ground, and what draws that. */
        double wander;
        long seed;
    }

    /** Extra cost per block at a column; infinite forbids it. */
    interface Cost {
        float at(int x, int z);
    }

    /** A bridge along the line: samples i0..i1, axis (true: along x), fixed cross coordinate, water level or DRY for a gap. */
    record Span(int i0, int i1, boolean alongX, int cross, int from, int to, int water) {
        int length() {
            return Math.abs(to - from);
        }
    }

    static final int[] DX = {1, 2, 1, 1, 0, -1, -1, -2, -1, -2, -1, -1, 0, 1, 1, 2}, DZ = {0, 1, 1, 2, 1, 2, 1, 1, 0, -1, -1, -2, -1, -2, -1, -1};
    static final double[] ANGLE = new double[16];
    private static final int STEP = 4;
    /** Length of a step in each direction. */
    private static final double[] LEN = new double[16];

    static {
        for (int i = 0; i < 16; i++) {
            ANGLE[i] = Math.atan2(DZ[i], DX[i]);
            LEN[i] = STEP * Math.hypot(DX[i], DZ[i]);
        }
    }

    /** Samples about a block apart: position, distance along the line, walking level. */
    final double[] x, z, s, y;
    final int n;
    final List<Span> spans = new ArrayList<>();
    final Params p;

    private Route(double[] x, double[] z, Params p) {
        this.x = x;
        this.z = z;
        this.n = x.length;
        this.p = p;
        this.s = new double[n];
        this.y = new double[n];
        for (int i = 1; i < n; i++) s[i] = s[i - 1] + Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
    }

    /** A road that stands, as it was written down ({@link RoadBook}): samples about a block apart, half widths below zero on bridges. */
    static Route standing(double[] x, double[] z, double[] y, double[] half) {
        Route r = new Route(x, z, new Params());
        System.arraycopy(y, 0, r.y, 0, r.n);
        r.wide = new double[r.n];
        for (int i = 0, from = -1; i <= r.n; i++) {
            if (i < r.n) r.wide[i] = Math.abs(half[i]);
            if (i < r.n && half[i] < 0) from = from < 0 ? i : from;
            else if (from >= 0) {
                r.spans.add(new Span(from, i - 1, false, 0, 0, 0, 0));
                from = -1;
            }
        }
        return r;
    }

    double length() {
        return s[n - 1];
    }

    /** Half width of the way at each sample where it varies, else null. */
    double[] wide;
    /** Where the line wades (see {@link Params#wade}): the level of the water under the deck at each sample, DRY on land; else null. */
    int[] deck;

    double halfAt(int i) {
        return wide == null ? p.half : wide[i];
    }

    /** Lets the width come and go along the way, by at most {@code by} on either side; bridges and their heads keep theirs. */
    void vary(long seed, double by) {
        wide = new double[n];
        for (int i = 0; i < n; i++) {
            double u = Layout.noise(s[i], 0, 17, seed) - 0.5;
            for (Span q : spans) if (i > q.i0 - 7 && i < q.i1 + 7) u = 0;
            wide[i] = Math.max(0.9, p.half + 2 * by * u);
        }
    }

    /**
     * The sides of a country road wander a little: the width follows a noise of the place, so that it goes on evenly over
     * the edges of tiles; back to the plain width towards the ends flagged and at bridges.
     */
    void loosen(long seed, double by, boolean start, boolean end) {
        wide = new double[n];
        for (int i = 0; i < n; i++) {
            double u = Layout.noise(x[i], z[i], 23, seed) - 0.5, room = 1;
            if (start) room = Math.min(room, s[i] / 14);
            if (end) room = Math.min(room, (s[n - 1] - s[i]) / 14);
            for (Span q : spans) room = Math.min(room, Math.max(q.i0 - i, i - q.i1) / 8.0);
            wide[i] = Math.max(0.6, p.half + 2 * by * u * Math.max(0, room));
        }
        // it comes to a low deck in the deck's width: often on a bank of earth, which would be a mere wall otherwise
        if (deck != null) for (int i = 0; i < n; i++)
            for (int k = -6; k <= 6 && deck[i] != Terrain.DRY; k++) if (i + k >= 0 && i + k < n) wide[i + k] = Math.max(wide[i + k], p.half + 0.9 - 0.15 * Math.abs(k));
    }

    /** Gives tight bends more width, so that a wagon with its team gets round; not at bridges nor close to the ends. */
    void broaden() {
        double[] more = new double[n];
        boolean any = false;
        for (int i = 5; i < n - 5; i++) {
            double turn = Math.abs(Math.IEEEremainder(heading(i + 4) - heading(i - 4), 2 * Math.PI)), r = turn < 0.2 ? 99 : (s[i + 4] - s[i - 4]) / turn;
            if (r > 11) continue;
            double room = Math.min(1, Math.min(s[i], s[n - 1] - s[i]) / 14 - 0.7);
            for (Span q : spans) room = Math.min(room, Math.max(q.i0 - i, i - q.i1) / 8.0 - 0.5);
            for (int k = -5; k <= 5; k++) more[i + k] = Math.max(more[i + k], Math.max(0, room) * Math.min(1.2, (11 - r) * 0.3) * (1 - Math.abs(k) / 6.0));
            any = true;
        }
        if (!any) return;
        if (wide == null) {
            wide = new double[n];
            Arrays.fill(wide, p.half);
        }
        for (int i = 0; i < n; i++) wide[i] += more[i];
    }

    /** Widens or narrows the first blocks from a width that leads up to them to the own one. */
    void easeFrom(double half, double over) {
        if (wide == null) {
            wide = new double[n];
            Arrays.fill(wide, p.half);
        }
        for (int i = 0; i < n && s[i] < over; i++) {
            double u = s[i] / over;
            u = u * u * (3 - 2 * u);
            wide[i] = half + (wide[i] - half) * u;
        }
        for (Span q : spans) if (s[q.i0] < over) for (int i = q.i0; i <= q.i1; i++) wide[i] = Math.max(wide[i], p.half);
    }

    /** The sample nearest to a distance along the line. */
    int nearestArc(double at) {
        return Math.max(0, Math.min(n - 1, (int) Math.round(at / Math.max(1e-6, s[n - 1]) * (n - 1))));
    }

    double heading(int i) {
        int a = Math.max(0, i - 2), b = Math.min(n - 1, i + 2);
        return Math.atan2(z[b] - z[a], x[b] - x[a]);
    }

    Span spanAt(int i) {
        if (deck != null && i >= 0 && i < n && deck[i] != Terrain.DRY) {
            int a = i, b = i;
            while (a > 0 && deck[a - 1] != Terrain.DRY) a--;
            while (b < n - 1 && deck[b + 1] != Terrain.DRY) b++;
            boolean ax = Math.abs(x[b] - x[a]) >= Math.abs(z[b] - z[a]);
            return new Span(a, b, ax, (int) Math.floor(ax ? z[i] : x[i]), (int) Math.floor(ax ? x[a] : z[a]), (int) Math.floor(ax ? x[b] : z[b]), deck[i]);
        }
        for (Span sp : spans) if (i >= sp.i0 && i <= sp.i1) return sp;
        return null;
    }

    /** Whether a sample lies on a low deck over water. */
    boolean wades(int i) {
        return deck != null && deck[i] != Terrain.DRY;
    }

    /** Which samples lie on a deck over more than {@code most} blocks of water: too far for that, the road ends at the shore. */
    boolean[] lakes(double most) {
        boolean[] out = new boolean[n];
        if (deck == null) return out;
        for (int i = 0, j; i < n; i = j + 1) {
            j = i;
            if (deck[i] == Terrain.DRY) continue;
            while (j + 1 < n && deck[j + 1] != Terrain.DRY) j++;
            if (s[j] - s[i] > most) Arrays.fill(out, i, j + 1, true);
        }
        return out;
    }

    /** For each sample the one whose level the deck has that lies over its column, -1 off the bridges. */
    int[] decks() {
        int[] out = new int[n];
        Arrays.fill(out, -1);
        for (int i = 0; deck != null && i < n; i++) if (deck[i] != Terrain.DRY) out[i] = i;
        for (Span q : spans) {
            for (int i = q.i0; i <= q.i1; i++) out[i] = i;
            // the first column of a deck reaches a little way over its first sample
            for (int i = q.i0 - 1; i >= 0 && i > q.i0 - 4 && under(q, i); i--) out[i] = q.i0;
            for (int i = q.i1 + 1; i < n && i < q.i1 + 4 && under(q, i); i++) out[i] = q.i1;
        }
        return out;
    }

    private boolean under(Span q, int i) {
        int u = (int) Math.floor(q.alongX ? x[i] : z[i]);
        return u >= Math.min(q.from, q.to) && u <= Math.max(q.from, q.to);
    }

    /** Samples a..b as a line of their own, with the bridges that lie wholly inside. */
    Route part(int a, int b) {
        Route r = new Route(Arrays.copyOfRange(x, a, b + 1), Arrays.copyOfRange(z, a, b + 1), p);
        System.arraycopy(y, a, r.y, 0, b - a + 1);
        if (wide != null) r.wide = Arrays.copyOfRange(wide, a, b + 1);
        if (deck != null) r.deck = Arrays.copyOfRange(deck, a, b + 1);
        for (Span q : spans) if (q.i0 >= a && q.i1 <= b) r.spans.add(new Span(q.i0 - a, q.i1 - a, q.alongX, q.cross, q.from, q.to, q.water));
        return r;
    }

    // ================================================================================================= search

    static int nearestDir(double angle) {
        int best = 0;
        double bd = 9;
        for (int i = 0; i < 16; i++) {
            double d = Math.abs(Math.IEEEremainder(ANGLE[i] - angle, 2 * Math.PI));
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    static int turn(int a, int b) {
        int d = Math.abs(a - b) & 15;
        return d > 8 ? 16 - d : d;
    }

    /**
     * The road from (sx, sz) to (gx, gz); {@code sdir} and {@code gdir} are the headings it leaves and arrives in (NaN:
     * any). Null where no road can be built.
     */
    static Route find(Terrain t, Params p, double sx, double sz, double sdir, double gx, double gz, double gdir, Cost extra) {
        int nw = (t.w - 4) / STEP + 1, nh = (t.h - 4) / STEP + 1;
        int ox = t.x0 + 2, oz = t.z0 + 2;
        double lead = 7;
        double ax = sx, az = sz, bx = gx, bz = gz;
        if (!Double.isNaN(sdir)) {
            ax += lead * Math.cos(sdir);
            az += lead * Math.sin(sdir);
        }
        if (!Double.isNaN(gdir)) {
            bx -= lead * Math.cos(gdir);
            bz -= lead * Math.sin(gdir);
        }
        if (p.most < 4 * Math.max(t.w, t.h)) {
            // no block of a way costs less than one: what lies too far from both ends is never looked at
            double cx = (ax + bx) / 2, cz = (az + bz) / 2, r = p.most / 2 + 2 * STEP;
            int i0 = Math.max(0, (int) Math.floor((cx - r - ox) / STEP)), i1 = Math.min(nw, (int) Math.ceil((cx + r - ox) / STEP) + 1);
            int j0 = Math.max(0, (int) Math.floor((cz - r - oz) / STEP)), j1 = Math.min(nh, (int) Math.ceil((cz + r - oz) / STEP) + 1);
            if (i1 - i0 > 2 && j1 - j0 > 2) {
                ox += i0 * STEP;
                oz += j0 * STEP;
                nw = i1 - i0;
                nh = j1 - j0;
            }
        }
        int sn = node(ax, az, ox, oz, nw, nh), gn = node(bx, bz, ox, oz, nw, nh);
        List<double[]> cp = new ArrayList<>();
        if (sn != gn) {
            int[] path = search(t, p, nw, nh, ox, oz, sn, sdir, gn, gdir, extra);
            if (path == null) return null;
            for (int st : path) {
                int nd = st >> 5;
                cp.add(new double[]{ox + (nd % nw) * STEP + 0.5, oz + (nd / nw) * STEP + 0.5, (st >> 4) & 1});
            }
        }
        return build(t, p, sx, sz, sdir, gx, gz, gdir, cp);
    }

    private static int node(double x, double z, int ox, int oz, int nw, int nh) {
        int i = (int) Math.round((x - 0.5 - ox) / STEP), j = (int) Math.round((z - 0.5 - oz) / STEP);
        return Math.max(0, Math.min(nh - 1, j)) * nw + Math.max(0, Math.min(nw - 1, i));
    }

    /** What a search knows of the nodes it has come to, by a number of their own: most of the lattice it never comes near. */
    private static final class Known {
        /** The number of each node of the lattice, 0 for one not reached yet; and the node of each number. */
        final int[] number;
        int[] node = new int[256];
        private int n = 1;
        // sixteen states each: the cost of the way to it, the state before it, whether a bridge leads there, whether it is settled
        float[] cost = new float[16 * node.length];
        int[] prev = new int[cost.length];
        byte[] jump = new byte[cost.length];
        boolean[] done = new boolean[cost.length];
        /** The straight way to the goal, 0 for not asked yet. */
        double[] left = new double[node.length];
        /** For each direction out of it what the step costs but for the turn (see {@link #step}); null for not asked yet. */
        double[][] steps = new double[node.length][];
        /** The bridges that leave it along the four axes (see {@link #landing}), 0 for not asked yet. */
        byte[] land = new byte[4 * node.length];

        Known(int nodes) {
            number = new int[nodes];
        }

        int of(int nd) {
            int k = number[nd];
            if (k != 0) return k;
            if (n == node.length) {
                node = Arrays.copyOf(node, 2 * n);
                cost = Arrays.copyOf(cost, 32 * n);
                prev = Arrays.copyOf(prev, 32 * n);
                jump = Arrays.copyOf(jump, 32 * n);
                done = Arrays.copyOf(done, 32 * n);
                left = Arrays.copyOf(left, 2 * n);
                steps = Arrays.copyOf(steps, 2 * n);
                land = Arrays.copyOf(land, 8 * n);
            }
            node[n] = nd;
            Arrays.fill(cost, 16 * n, 16 * n + 16, Float.POSITIVE_INFINITY);
            return number[nd] = n++;
        }
    }

    /** States {@code node << 5 | bridge << 4 | direction} of the least-cost path. */
    private static int[] search(Terrain t, Params p, int nw, int nh, int ox, int oz, int sn, double sdir, int gn, double gdir, Cost extra) {
        float[] hs = new float[nw * nh];
        Arrays.fill(hs, Float.NaN);
        Known o = new Known(nw * nh);
        int near = (int) Math.round((p.half + 0.8) * 2);
        int gi = gn % nw, gj = gn / nw, gd = Double.isNaN(gdir) ? -1 : nearestDir(gdir);
        Heap q = new Heap(4096);
        for (int d = 0; d < 16; d++) {
            float c = 0;
            if (!Double.isNaN(sdir)) {
                int tn = turn(d, nearestDir(sdir));
                if (tn > 2) continue;
                c = (float) (tn * tn * p.turnCost);
            }
            int st = o.of(sn) * 16 + d;
            o.cost[st] = c;
            o.prev[st] = -1;
            q.push(c, st);
        }
        int end = -1;
        while (q.size > 0) {
            int st = q.pop();
            if (o.done[st]) continue;
            o.done[st] = true;
            int me = st >> 4, nd = o.node[me], d = st & 15, i = nd % nw, j = nd / nw;
            if (nd == gn && (gd < 0 || turn(d, gd) <= 2)) {
                end = st;
                break;
            }
            int x = ox + i * STEP, z = oz + j * STEP;
            float so = o.cost[st];
            boolean landed = o.jump[st] != 0;
            double[] out = o.steps[me];
            if (out == null) o.steps[me] = out = new double[32];
            for (int k = -2; k <= 2; k++) {
                if (landed && k != 0) continue;
                int e = (d + k) & 15, ni = i + DX[e], nj = j + DZ[e];
                if (ni < 0 || nj < 0 || ni >= nw || nj >= nh) continue;
                int nn2 = nj * nw + ni, there = o.number[nn2];
                if (there != 0 && o.done[there * 16 + e]) continue;
                if (out[2 * e] == 0) step(t, p, hs, nd, nn2, x, z, ox + ni * STEP, oz + nj * STEP, e, near, extra, out);
                double c = out[2 * e], ex = out[2 * e + 1], len = LEN[e];
                if (c < 0) continue;
                c += p.turnCost * k * k * (4 / len);
                if ((e & 3) != 0) c += p.offAxis * len * ((e & 1) == 0 ? 1 : 0.7);
                relax(q, o, st, o.of(nn2) * 16 + e, so + (float) (c + ex), (byte) 0, ni, nj, gi, gj, p.most);
            }
            // a bridge straight ahead
            if ((d & 3) == 0 && !landed) {
                int a = me * 4 + (d >> 2);
                if (o.land[a] == 0) o.land[a] = landing(t, p, hs, nw, nh, ox, oz, i, j, d, near, extra);
                int far = o.land[a];
                if (far > 0) {
                    int len = far * STEP, ni = i + DX[d] * far, nj = j + DZ[d] * far;
                    boolean wet = crossesWater(t, x, z, d, len);
                    double c = wet ? p.bridgeBase + p.bridgeCost * len : p.gapBase + p.gapCost * len;
                    int ns2 = o.of(nj * nw + ni) * 16 + d;
                    if (!o.done[ns2]) relax(q, o, st, ns2, so + (float) c, (byte) 1, ni, nj, gi, gj, p.most);
                }
            }
        }
        if (end < 0) return null;
        int len = 0;
        for (int c = end; c != -1; c = o.prev[c]) len++;
        int[] path = new int[len];
        for (int c = end, k = len - 1; c != -1; c = o.prev[c]) path[k--] = o.node[c >> 4] << 5 | (o.jump[c] != 0 ? 16 : 0) | (c & 15);
        return path;
    }

    /**
     * What the step from a node at (x, z) in direction e costs by its length and the lie of the ground, and by what lies on
     * it, into out[2e] and out[2e + 1]; -1 where it cannot be made. Up to five states of the node take the same step.
     */
    private static void step(Terrain t, Params p, float[] hs, int from, int to, int x, int z, int x2, int z2, int e, int near, Cost extra, double[] out) {
        double len = LEN[e], ex = 0;
        int m = len > 6 ? 4 : 2;
        out[2 * e] = -1;
        for (int a = 1; a <= m; a++) {
            int cx = x + (x2 - x) * a / m, cz = z + (z2 - z) * a / m;
            if (t.waterDistance()[t.i(cx, cz)] <= near) {
                if (!p.wade) return;
                // the shortest way over, and rather through the shallows: boats go where it is deep
                int c = t.i(cx, cz);
                ex += (t.wy[c] == Terrain.DRY ? 1.5 : 9 + 1.5 * Math.max(0, Math.min(4, t.wy[c] - t.g[c] - 4))) * len / m;
            }
            if (extra != null) {
                float c = extra.at(cx, cz);
                if (c == Float.POSITIVE_INFINITY) return;
                ex += c * len / m;
            }
        }
        float h0 = height(t, hs, from, x, z), h1 = height(t, hs, to, x2, z2);
        int mx = (x + x2) / 2, mz = (z + z2) / 2;
        double hm = t.g[t.i(mx, mz)];
        double rise = Math.max(Math.abs(h1 - h0), 0.6 * (Math.abs(hm - h0) + Math.abs(h1 - hm)));
        double g = rise / len / p.grade;
        double c = len * (1 + p.slopeCost * g * g + (g > 1.6 ? 25 * (g - 1.6) : 0));
        // side slope: ground to cut and fill on either hand
        double sx = -(z2 - z) / len, sz = (x2 - x) / len, r = p.half + 2;
        double side = Math.abs(t.ground((int) Math.round(mx + sx * r), (int) Math.round(mz + sz * r))
                - t.ground((int) Math.round(mx - sx * r), (int) Math.round(mz - sz * r))) / (2 * r);
        c += len * p.sideCost * side * side * 4;
        out[2 * e] = c;
        out[2 * e + 1] = ex;
    }

    private static void relax(Heap q, Known o, int from, int to, float c, byte j, int ni, int nj, int gi, int gj, double most) {
        if (c >= o.cost[to]) return;
        // sixteen states share a node, each reached several times
        double l = o.left[to >> 4];
        if (l == 0) o.left[to >> 4] = l = STEP * Math.hypot(ni - gi, nj - gj);
        double all = c + l;
        if (all > most) return;
        o.cost[to] = c;
        o.prev[to] = from;
        o.jump[to] = j;
        q.push((float) all, to);
    }

    private static float height(Terrain t, float[] hs, int nd, int x, int z) {
        float v = hs[nd];
        if (Float.isNaN(v)) hs[nd] = v = (float) t.mean(x, z, 2);
        return v;
    }

    private static boolean crossesWater(Terrain t, int x, int z, int d, int len) {
        for (int a = 1; a < len; a++) if (t.wet(x + DX[d] * a, z + DZ[d] * a)) return true;
        return false;
    }

    /** Length (in lattice steps) of the bridge that leaves node (i, j) along the axis direction d, or -1. */
    private static byte landing(Terrain t, Params p, float[] hs, int nw, int nh, int ox, int oz, int i, int j, int d, int near, Cost extra) {
        int x = ox + i * STEP, z = oz + j * STEP, dx = DX[d], dz = DZ[d];
        short[] dw = t.waterDistance();
        if (dw[t.i(x, z)] <= 2) return -1;
        float h0 = height(t, hs, j * nw + i, x, z);
        boolean wet = false, gap = false;
        for (int a = 1; a <= 7; a++) {
            int cx = x + dx * a, cz = z + dz * a;
            if (!t.in(cx, cz)) return -1;
            if (t.wet(cx, cz)) wet = true;
            else if (t.ground(cx, cz) < h0 - 3.5) gap = true;
        }
        if (!wet && !gap) return -1;
        int max = (wet ? p.maxSpan : p.maxGap) + 8;
        int water = 0;
        double low = h0;
        for (int a = 1; a <= max; a++) {
            int cx = x + dx * a, cz = z + dz * a;
            if (!t.in(cx, cz)) return -1;
            int c = t.i(cx, cz);
            if (t.wy[c] != Terrain.DRY) {
                if (t.sea[c]) return -1;
                if (++water > p.maxSpan) return -1;
            }
            low = Math.min(low, t.g[c]);
            if (a % STEP != 0 || a < 8) continue;
            int ni = i + dx * a / STEP, nj = j + dz * a / STEP;
            if (ni < 1 || nj < 1 || ni >= nw - 1 || nj >= nh - 1) return -1;
            if (dw[c] <= 2 || dw[t.i(cx + dx * 3, cz + dz * 3)] <= near) continue;
            float h1 = height(t, hs, nj * nw + ni, cx, cz);
            if (Math.abs(h1 - h0) > Math.max(2, 0.2 * a)) continue;
            if (water == 0 && (low > Math.min(h0, h1) - 4 || a > p.maxGap)) continue;
            if (extra != null && extra.at(cx, cz) == Float.POSITIVE_INFINITY) return -1;
            return (byte) (a / STEP);
        }
        return -1;
    }

    /** Binary heap of (key, state). */
    private static final class Heap {
        float[] k;
        int[] v;
        int size;

        Heap(int cap) {
            k = new float[cap];
            v = new int[cap];
        }

        void push(float key, int val) {
            if (size == k.length) {
                k = Arrays.copyOf(k, size * 2);
                v = Arrays.copyOf(v, size * 2);
            }
            int p = size++;
            while (p > 0) {
                int q = (p - 1) >> 1;
                if (k[q] <= key) break;
                k[p] = k[q];
                v[p] = v[q];
                p = q;
            }
            k[p] = key;
            v[p] = val;
        }

        int pop() {
            int r = v[0];
            float lk = k[--size];
            int lv = v[size], p = 0;
            while (true) {
                int c = 2 * p + 1;
                if (c >= size) break;
                if (c + 1 < size && k[c + 1] < k[c]) c++;
                if (k[c] >= lk) break;
                k[p] = k[c];
                v[p] = v[c];
                p = c;
            }
            k[p] = lk;
            v[p] = lv;
            return r;
        }
    }

    // ================================================================================================= curve

    /** A line through given points ({x, z} and, for the two ends, a heading) without a search. */
    static Route through(Terrain t, Params p, double[]... pts) {
        List<double[]> cp = new ArrayList<>();
        for (int i = 1; i < pts.length - 1; i++) cp.add(new double[]{pts[i][0], pts[i][1], 0});
        double[] a = pts[0], b = pts[pts.length - 1];
        return build(t, p, a[0], a[1], a.length > 2 ? a[2] : Double.NaN, b[0], b[1], b.length > 2 ? b[2] : Double.NaN, cp);
    }

    private static Route build(Terrain t, Params p, double sx, double sz, double sdir, double gx, double gz, double gdir, List<double[]> nodes) {
        // control points {x, z, fixed}; node i with flag 1 was reached over a bridge from node i - 1
        List<double[]> c = new ArrayList<>();
        List<double[]> br = new ArrayList<>();   // bridges {x0, z0, x1, z1}
        c.add(new double[]{sx, sz, 1});
        double dist = Math.hypot(gx - sx, gz - sz), lead = Math.min(6, dist / 3);
        if (!Double.isNaN(sdir)) c.add(new double[]{sx + lead * Math.cos(sdir), sz + lead * Math.sin(sdir), 1});
        for (int i = 0; i < nodes.size(); i++) {
            double[] q = nodes.get(i);
            if (q[2] == 1) {
                double[] a = nodes.get(i - 1);
                c.get(c.size() - 1)[2] = 1;
                if (c.size() > 1) c.get(c.size() - 2)[2] = 1;
                int m = (int) Math.round(Math.hypot(q[0] - a[0], q[1] - a[1]) / STEP);
                for (int k = 1; k <= m; k++) c.add(new double[]{a[0] + (q[0] - a[0]) * k / m, a[1] + (q[1] - a[1]) * k / m, 1});
                br.add(new double[]{a[0], a[1], q[0], q[1]});
            } else {
                // close to an end the lattice only gets in the way of the lead
                if (i == 0 && !Double.isNaN(sdir) && Math.hypot(q[0] - sx, q[1] - sz) < lead + 2 && (nodes.size() < 2 || nodes.get(1)[2] == 0)) continue;
                boolean afterBridge = i > 0 && nodes.get(i - 1)[2] == 1;
                c.add(new double[]{q[0], q[1], afterBridge ? 1 : 0});
            }
        }
        if (!Double.isNaN(gdir)) {
            double lx = gx - lead * Math.cos(gdir), lz = gz - lead * Math.sin(gdir);
            double[] last = c.get(c.size() - 1);
            if (last[2] == 0 && Math.hypot(last[0] - lx, last[1] - lz) < 3) c.remove(c.size() - 1);
            c.add(new double[]{lx, lz, 1});
        }
        c.add(new double[]{gx, gz, 1});
        relaxPoints(t, p, c);
        if (p.wander > 0) wander(t, p, c);
        if (p.bend > 0) widen(t, p, c);
        // uniform cubic B-spline, the ends met by threefold points
        List<double[]> v = new ArrayList<>();
        v.add(c.get(0));
        v.add(c.get(0));
        v.addAll(c);
        v.add(c.get(c.size() - 1));
        v.add(c.get(c.size() - 1));
        List<double[]> fine = new ArrayList<>();
        for (int i = 0; i + 3 < v.size(); i++) {
            double[] a = v.get(i), b = v.get(i + 1), e = v.get(i + 2), f = v.get(i + 3);
            int m = 8;
            for (int k = 0; k < m; k++) {
                double u = k / (double) m, u2 = u * u, u3 = u2 * u;
                double wa = (1 - 3 * u + 3 * u2 - u3) / 6, wb = (4 - 6 * u2 + 3 * u3) / 6, wc = (1 + 3 * u + 3 * u2 - 3 * u3) / 6, wd = u3 / 6;
                fine.add(new double[]{wa * a[0] + wb * b[0] + wc * e[0] + wd * f[0], wa * a[1] + wb * b[1] + wc * e[1] + wd * f[1]});
            }
        }
        fine.add(new double[]{gx, gz});
        // a sample about every block
        double total = 0;
        for (int i = 1; i < fine.size(); i++) total += Math.hypot(fine.get(i)[0] - fine.get(i - 1)[0], fine.get(i)[1] - fine.get(i - 1)[1]);
        int n = Math.max(2, (int) Math.round(total) + 1);
        double[] x = new double[n], z = new double[n];
        double step = total / (n - 1), acc = 0;
        int k = 1;
        x[0] = sx;
        z[0] = sz;
        for (int i = 1; i < fine.size() && k < n; i++) {
            double[] a = fine.get(i - 1), b = fine.get(i);
            double l = Math.hypot(b[0] - a[0], b[1] - a[1]);
            while (k < n && k * step <= acc + l + 1e-9) {
                double u = l == 0 ? 0 : (k * step - acc) / l;
                x[k] = a[0] + u * (b[0] - a[0]);
                z[k] = a[1] + u * (b[1] - a[1]);
                k++;
            }
            acc += l;
        }
        x[n - 1] = gx;
        z[n - 1] = gz;
        Route r = new Route(x, z, p);
        for (double[] b : br) r.addSpan(t, b);
        if (p.wade) r.decks(t);
        return r;
    }

    /** Finds where the line wades: wherever water lies under it or beside it. */
    void decks(Terrain t) {
        int[] d = new int[n];
        Arrays.fill(d, Terrain.DRY);
        int R = (int) Math.ceil(p.half);
        boolean any = false;
        boolean[] in = new boolean[n];   // the middle of the road itself is over water
        for (int i = 0; i < n; i++) {
            if (spanAt(i) != null) continue;
            for (int b = -R; b <= R; b++)
                for (int a = -R; a <= R; a++) {
                    int px = (int) Math.floor(x[i]) + a, pz = (int) Math.floor(z[i]) + b, c = t.near(px, pz);
                    if (t.wy[c] == Terrain.DRY) continue;
                    double far = Math.hypot(px + 0.5 - x[i], pz + 0.5 - z[i]);
                    if (far <= p.half + 0.7) d[i] = Math.max(d[i], t.wy[c]);
                    in[i] |= far <= 1.2;
                }
            any |= d[i] != Terrain.DRY;
        }
        if (!any) return;
        // a road that only follows the bank stays on the ground, a little narrower on that side
        for (int i = 0, j; i < n; i = j + 1) {
            j = i;
            if (d[i] == Terrain.DRY || in[i]) continue;
            while (j + 1 < n && d[j + 1] != Terrain.DRY && !in[j + 1]) j++;
            if (j - i > 7) Arrays.fill(d, i == 0 ? 0 : i + 2, j == n - 1 ? n : j - 1, Terrain.DRY);
        }
        // from bank to bank, and no strip of land between two of them that is too short for a road
        for (int i = 0, last = -99; i < n; i++) {
            if (d[i] == Terrain.DRY) continue;
            if (i - last > 1 && i - last < 7 && spanAt(last + 1) == null) for (int k = last + 1; k < i; k++) d[k] = Math.max(d[last], d[i]);
            last = i;
        }
        int[] o = d.clone();   // it lies one block on the bank
        for (int i = 0; i < n; i++) if (o[i] == Terrain.DRY && spanAt(i) == null) d[i] = Math.max(i > 0 ? o[i - 1] : Terrain.DRY, i < n - 1 ? o[i + 1] : Terrain.DRY);
        deck = d;
    }

    /** Takes the lattice's angles out of the line: free points move towards the middle of their neighbours, up to 3 blocks, never into water. */
    private static void relaxPoints(Terrain t, Params p, List<double[]> c) {
        int n = c.size();
        double[][] o = new double[n][];
        for (int i = 0; i < n; i++) o[i] = c.get(i).clone();
        short[] dw = t.waterDistance();
        int near = (int) Math.round((p.half + 0.8) * 2);
        for (int pass = 0; pass < 10; pass++)
            for (int i = 1; i < n - 1; i++) {
                double[] q = c.get(i);
                if (q[2] != 0) continue;
                double[] a = c.get(i - 1), b = c.get(i + 1);
                double la = Math.hypot(q[0] - a[0], q[1] - a[1]), lb = Math.hypot(b[0] - q[0], b[1] - q[1]), w = la + lb < 1e-6 ? 0.5 : la / (la + lb);
                double nx = q[0] + 0.5 * (a[0] + w * (b[0] - a[0]) - q[0]), nz = q[1] + 0.5 * (a[1] + w * (b[1] - a[1]) - q[1]);
                double d = Math.hypot(nx - o[i][0], nz - o[i][1]);
                if (d > 3) continue;
                int xi = (int) Math.floor(nx), zi = (int) Math.floor(nz);
                if (!t.in(xi, zi) || dw[t.i(xi, zi)] <= near) continue;
                // not onto worse ground: a line that follows a contour keeps to it
                if (Math.abs(t.ground(xi, zi) - t.ground((int) Math.floor(o[i][0]), (int) Math.floor(o[i][1]))) > 1) continue;
                q[0] = nx;
                q[1] = nz;
            }
    }

    /**
     * Draws bends that are too tight for a wagon out into wider ones: their points move towards the chord, up to nine blocks.
     * Where the way climbs, a hairpin is what gets it up the slope, and it may be as tight as a team can just turn.
     */
    private static void widen(Terrain t, Params p, List<double[]> c) {
        int n = c.size();
        double[][] o = new double[n][];
        for (int i = 0; i < n; i++) o[i] = c.get(i).clone();
        short[] dw = t.waterDistance();
        int near = (int) Math.round((p.half + 0.8) * 2);
        for (int pass = 0; pass < 24; pass++) {
            boolean moved = false;
            for (int i = 1; i < n - 1; i++) {
                double[] q = c.get(i), a = c.get(i - 1), b = c.get(i + 1);
                double la = Math.hypot(q[0] - a[0], q[1] - a[1]), lb = Math.hypot(b[0] - q[0], b[1] - q[1]);
                if (la < 0.5 || lb < 0.5) continue;
                double turn = Math.abs(Math.IEEEremainder(Math.atan2(b[1] - q[1], b[0] - q[0]) - Math.atan2(q[1] - a[1], q[0] - a[0]), 2 * Math.PI));
                double[] e = c.get(Math.max(0, i - 2)), f = c.get(Math.min(n - 1, i + 2));
                double rise = Math.abs(t.ground((int) Math.floor(f[0]), (int) Math.floor(f[1])) - t.ground((int) Math.floor(e[0]), (int) Math.floor(e[1]))) / Math.max(4, Math.hypot(f[0] - e[0], f[1] - e[1]));
                if (turn < 0.05 || (la + lb) / 2 / turn >= 1.5 * (rise > 1 / 12.0 ? 0.7 : 1) * p.bend) continue;
                // the point itself, and its neighbours outward, so that the bend grows longer
                for (int k = -1; k <= 1; k++) {
                    int j = i + k;
                    if (j < 1 || j >= n - 1 || c.get(j)[2] != 0) continue;
                    double[] v = c.get(j), l = c.get(j - 1), r = c.get(j + 1);
                    double nx = v[0] + (k == 0 ? 0.5 : 0.2) * ((l[0] + r[0]) / 2 - v[0]), nz = v[1] + (k == 0 ? 0.5 : 0.2) * ((l[1] + r[1]) / 2 - v[1]);
                    int xi = (int) Math.floor(nx), zi = (int) Math.floor(nz);
                    if (Math.hypot(nx - o[j][0], nz - o[j][1]) > 9 || !t.in(xi, zi) || dw[t.i(xi, zi)] <= near) continue;
                    if (Math.abs(t.ground(xi, zi) - t.ground((int) Math.floor(o[j][0]), (int) Math.floor(o[j][1]))) > 3) continue;
                    v[0] = nx;
                    v[1] = nz;
                    moved = true;
                }
            }
            if (!moved) break;
        }
    }

    /** Lets a line stray from side to side, as a street does that was trodden before it was built along; it keeps to its level. */
    private static void wander(Terrain t, Params p, List<double[]> c) {
        int n = c.size();
        double[] s = new double[n];
        for (int i = 1; i < n; i++) s[i] = s[i - 1] + Math.hypot(c.get(i)[0] - c.get(i - 1)[0], c.get(i)[1] - c.get(i - 1)[1]);
        double[][] o = new double[n][];
        for (int i = 0; i < n; i++) o[i] = c.get(i).clone();
        short[] dw = t.waterDistance();
        for (int i = 1; i < n - 1; i++) {
            if (o[i][2] != 0) continue;
            double dx = o[i + 1][0] - o[i - 1][0], dz = o[i + 1][1] - o[i - 1][1], q = Math.hypot(dx, dz), fade = Math.min(1, Math.min(s[i], s[n - 1] - s[i]) / 24);
            if (q < 1e-6) continue;
            double off = 2 * p.wander * fade * (Layout.noise(s[i], 0.5, 27, p.seed) - 0.5);
            for (int e = 0; e < 3; e++, off /= 2) {
                double x = o[i][0] - dz / q * off, z = o[i][1] + dx / q * off;
                int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
                if (!t.in(xi, zi) || dw[t.i(xi, zi)] <= (p.half + 1.8) * 2) continue;
                if (Math.abs(t.ground(xi, zi) - t.ground((int) Math.floor(o[i][0]), (int) Math.floor(o[i][1]))) > 1) continue;
                c.get(i)[0] = x;
                c.get(i)[1] = z;
                break;
            }
        }
    }

    private void addSpan(Terrain t, double[] b) {
        boolean ax = Math.abs(b[2] - b[0]) > Math.abs(b[3] - b[1]);
        int i0 = nearest(b[0], b[1]), i1 = nearest(b[2], b[3]);
        for (int i = Math.max(0, i0 - 3); i <= Math.min(n - 1, i1 + 3); i++) {
            if (ax) z[i] = b[1];
            else x[i] = b[0];
        }
        int from = (int) Math.floor(ax ? b[0] : b[1]), to = (int) Math.floor(ax ? b[2] : b[3]), cross = (int) Math.floor(ax ? b[1] : b[0]);
        int water = Terrain.DRY, sg = to > from ? 1 : -1;
        for (int u = from; u != to; u += sg) {
            int c = ax ? t.near(u, cross) : t.near(cross, u);
            if (t.wy[c] != Terrain.DRY) water = Math.max(water, t.wy[c]);
        }
        spans.add(new Span(i0, i1, ax, cross, from, to, water));
    }

    /** A stream at most two blocks deep and nine wide. */
    static boolean fordable(Terrain t, Span sp) {
        if (sp.water == Terrain.DRY) return false;
        int sg = sp.to > sp.from ? 1 : -1, wet = 0;
        for (int u = sp.from; u != sp.to; u += sg)
            for (int v = -2; v <= 2; v++) {
                int c = sp.alongX ? t.near(u, sp.cross + v) : t.near(sp.cross + v, u);
                if (t.wy[c] == Terrain.DRY) continue;
                if (t.g[c] < t.wy[c] - 2) return false;
                if (v == 0) wet++;
            }
        return wet <= 9 && (SettlementIndex.mix(sp.cross, sp.from, 0xF0) & 3) != 0;
    }

    int nearest(double px, double pz) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double d = (x[i] - px) * (x[i] - px) + (z[i] - pz) * (z[i] - pz);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    // ================================================================================================= grade line

    /** Works out the walking level; {@code y0}, {@code y1} fix the ends (NaN: the ground there). */
    void grade(Terrain t, double y0, double y1) {
        double[] h = new double[n];
        int r = Math.max(1, (int) Math.round(p.half));
        for (int i = 0; i < n; i++) {
            double hd = heading(i), nx = -Math.sin(hd), nz = Math.cos(hd), sum = 0;
            int c = 0;
            for (int k = -r; k <= r; k++) {
                int j = t.near((int) Math.floor(x[i] + nx * k), (int) Math.floor(z[i] + nz * k));
                if (t.wy[j] != Terrain.DRY) continue;
                sum += t.g[j];
                c++;
            }
            h[i] = c == 0 ? Double.NaN : sum / c;
        }
        for (int i = 0; i < n; i++) {
            if (!Double.isNaN(h[i])) continue;   // water's edge: between the banks
            int a = i - 1, b = i;
            while (b < n && Double.isNaN(h[b])) b++;
            double v = a >= 0 ? h[a] : b < n ? h[b] : t.ground((int) x[i], (int) z[i]), v1 = b < n ? h[b] : v;
            for (int k = i; k < b; k++) h[k] = v + (v1 - v) * (k - a) / (double) (b - a);
        }
        double[] pin = new double[n];
        Arrays.fill(pin, Double.NaN);
        pin[0] = Double.isNaN(y0) ? h[0] : y0;
        pin[n - 1] = Double.isNaN(y1) ? h[n - 1] : y1;
        int last = 0;
        for (Span sp : spans) {
            double a = h[sp.i0], b = h[sp.i1];
            // a head too close below a fixed end is built up, so that the road can come down to it
            a = Math.max(a, Math.min(a + 6, pin[last] - 0.75 * (sp.i0 - last - 1)));
            if (sp == spans.get(spans.size() - 1)) b = Math.max(b, Math.min(b + 6, pin[n - 1] - 0.75 * (n - 2 - sp.i1)));
            last = sp.i1;
            if (sp.water != Terrain.DRY) {
                double c = p.ford && fordable(t, sp) ? 0 : p.clearance;
                a = Math.max(a, sp.water + c);
                b = Math.max(b, sp.water + c);
            }
            double most = Math.max(1, 0.16 * sp.length());
            if (a > b + most) b = a - most;
            if (b > a + most) a = b - most;
            a = Math.round(a);
            b = Math.round(b);
            for (int i = sp.i0; i <= sp.i1; i++) {
                h[i] = a + (b - a) * (i - sp.i0) / (double) (sp.i1 - sp.i0);
                pin[i] = h[i];
            }
        }
        // before and behind a bridge the way is level for a step or two, so that nobody turns off its end into a slope
        for (Span sp : spans)
            for (int e = -1; e < 2; e += 2) {
                int at = e < 0 ? sp.i0 : sp.i1, next = at + e;
                while (next > 0 && next < n - 1 && Double.isNaN(pin[next])) next += e;
                if (next < 0 || next >= n) continue;
                int room = Math.abs(next - at), k = room < 6 ? 0 : room < 9 ? 1 : 2;
                if (Math.abs(pin[next] - pin[at]) > 0.9 * p.gradeLimit * (room - k)) continue;   // it needs the whole way to get up there
                for (; k > 0; k--) pin[at + e * k] = h[at + e * k] = pin[at];
            }
        if (deck != null) {
            double[] v = new double[n];
            for (int i = 0; i < n; i++) v[i] = deck[i] == Terrain.DRY ? Double.NEGATIVE_INFINITY : Math.max(h[i], deck[i] + p.clearance);
            for (int i = 1; i < n; i++) if (deck[i] != Terrain.DRY) v[i] = Math.max(v[i], v[i - 1] - 0.25);
            for (int i = n - 2; i >= 0; i--) if (deck[i] != Terrain.DRY) v[i] = Math.max(v[i], v[i + 1] - 0.25);
            // at an end it is as low as the bank it begins on
            for (int i = 0; i < n; i++) if (deck[i] != Terrain.DRY && i > 0 && i < n - 1) pin[i] = h[i] = Math.min(v[i], Math.min(pin[0] + 0.75 * i, pin[n - 1] + 0.75 * (n - 1 - i)));
        }
        double[] g = new double[n];   // steepest step between samples i - 1 and i
        Arrays.fill(g, p.grade);
        for (int a = 0; a < n - 1; ) {
            int b = a + 1;
            while (b < n - 1 && Double.isNaN(pin[b])) b++;
            double need = Math.abs(pin[b] - pin[a]) / Math.max(1, b - a) * 1.08;
            for (int i = a + 1; i <= b; i++) g[i] = Math.max(p.grade, need);
            a = b;
        }
        for (int round = 0; ; round++) {
            double[] lo = h.clone(), up = h.clone();
            for (int i = 1; i < n; i++) {
                lo[i] = Math.min(lo[i], lo[i - 1] + g[i]);
                up[i] = Math.max(up[i], up[i - 1] - g[i]);
            }
            for (int i = n - 2; i >= 0; i--) {
                lo[i] = Math.min(lo[i], lo[i + 1] + g[i + 1]);
                up[i] = Math.max(up[i], up[i + 1] - g[i + 1]);
            }
            for (int i = 0; i < n; i++) y[i] = Double.isNaN(pin[i]) ? (lo[i] + up[i]) / 2 : pin[i];
            cones(pin, g);
            for (int k = 0; k < 3; k++) {
                double[] c = y.clone();
                for (int i = 1; i < n - 1; i++) if (Double.isNaN(pin[i])) y[i] = (c[i - 1] + 2 * c[i] + c[i + 1]) / 4;
            }
            // relax the grade where it would take too much digging
            if (round >= 6) break;
            boolean again = false;
            double v = Math.min(p.gradeLimit, p.grade * Math.pow(1.35, round + 1));
            for (int i = 0; i < n; i++) {
                if (!Double.isNaN(pin[i]) || Math.abs(y[i] - h[i]) <= p.maxWork) continue;
                double w = Math.abs(y[i] - h[i]) > p.deep ? v : Math.min(v, p.cart);
                for (int k = Math.max(1, i - 24); k <= Math.min(n - 1, i + 24); k++)
                    if (w > g[k]) {
                        g[k] = w;
                        again = true;
                    }
            }
            if (!again) break;
        }
    }

    /** Keeps the line within reach of the fixed points at its steepest grade. */
    private void cones(double[] pin, double[] g) {
        double lo = Double.NEGATIVE_INFINITY, up = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            lo -= g[i];
            up += g[i];
            if (!Double.isNaN(pin[i])) lo = up = pin[i];
            y[i] = Math.max(lo, Math.min(up, y[i]));
        }
        lo = Double.NEGATIVE_INFINITY;
        up = Double.POSITIVE_INFINITY;
        for (int i = n - 1; i >= 0; i--) {
            if (i < n - 1) {
                lo -= g[i + 1];
                up += g[i + 1];
            }
            if (!Double.isNaN(pin[i])) lo = up = pin[i];
            y[i] = Math.max(lo, Math.min(up, y[i]));
        }
    }

    /** Level at a distance along the line, between samples. */
    double levelAt(double at) {
        if (at <= 0) return y[0];
        if (at >= s[n - 1]) return y[n - 1];
        double u = at / s[n - 1] * (n - 1);
        int i = Math.min(n - 2, (int) u);
        return y[i] + (u - i) * (y[i + 1] - y[i]);
    }
}
