package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds the passages of one region: water that sinks takes the easiest way through soluble rock to where it comes out.
 *
 * <p>The method is that of stochastic karst simulation (Borghi, Renard and Jenni 2012, from its published abstract): the travel
 * time to the outlet is worked out by fast marching through a field of how readily water passes, each inlet follows it back, and
 * the inlets come in generations, each of which finds the passages of the ones before and prefers them. That is done once for
 * the level of today's water and once for every older, higher level, in the slab of rock under that level; between the levels
 * water only falls. Over all that, water also runs down on top of the beds that do not dissolve ({@link CaveContacts}), to
 * springs of its own on the hillsides or into the levels below. Speeds, chances and sizes are fitted by eye, not measured.
 */
final class CaveSolver {
    private static final int DEEP = CavePlan.DEEP, STEP = CavePlan.STEP;
    private static final int GRID = CavePlan.GRID, GENERATIONS = 4;
    /** How much quicker water goes through a passage than through sound limestone. */
    private static final double PASSAGE = 25;
    /** Share of the inlets that are open to the sky in flat land. How slowly it goes through cracks in rock that does not dissolve, more quickly along a fault; and the least speed in rock that does. */
    private static final double WELLS = 0.15, CRACK = 0.003, ALONG_FAULT = 8, DISSOLVES = 0.05;

    private final CavePlan plan;
    private final int region, g, x0, z0;
    private final double water;
    private final long seed;
    private final CaveRock.Point p = new CaveRock.Point();
    private final short[] roof;
    private final double[] joints;
    private final int mostLevels;

    private Level[] levels;

    // the passages as nodes: each has one way on
    private double[] nx = new double[512], ny = new double[512], nz = new double[512], lift = new double[512], pool = new double[512];
    private int[] to = new int[512], flow = new int[512], of = new int[512];
    private Kind[] kind = new Kind[512];
    /** For a side passage how far (0 to 1) along it a node lies, 1 its blind end; 0 for all others. */
    private float[] side = new float[512];
    /** How many nodes there are, and how many of them were there before side passages and bends: rooms lie at those. */
    private int nodes, main;
    private final List<Mark> marks = new ArrayList<>();
    /** For checks: passages come apart where they meet when they wander. */
    boolean torn;
    /** For checks: other widths than {@link #SLIM}. */
    double slim = SLIM;

    /** One level: a slab of rock whose highest cells have their middle at {@code z}. */
    private final class Level {
        final double top;
        final double[] speed = new double[g * g * DEEP];
        final FastMarch march = new FastMarch(g, DEEP, g, GRID, STEP);
        /** Node in a cell, or -1. */
        final int[] node = new int[speed.length];
        /** The net a cell belongs to, -1 none; the nets' outlets: cell, kind of end, and for a drain the level it leads to. */
        final int[] net = new int[speed.length];
        final List<int[]> outlets = new ArrayList<>();
        final List<End> ends = new ArrayList<>();

        Level(double top) {
            this.top = top;
            Arrays.fill(node, -1);
            Arrays.fill(net, -1);
        }

        double y(int c) {
            return top - (DEEP - 1 - c / (g * g)) * STEP;
        }
    }

    CaveSolver(CavePlan plan, int region) {
        this.plan = plan;
        this.region = region;
        this.g = plan.grid;
        this.x0 = region % plan.n * g;
        this.z0 = region / plan.n * g;
        this.water = plan.water[region];
        this.seed = plan.seed(region);
        this.mostLevels = 2 + (int) Math.round(4 * plan.amount);
        this.roof = plan.roofs(region);
        this.joints = plan.rock.joints(plan.ground.originX() + (x0 + g / 2) * GRID * plan.mpb, plan.ground.originZ() + (z0 + g / 2) * GRID * plan.mpb);
    }

    CaveNet solve() {
        double[] tops = passages();
        main = nodes;
        wander();
        sides();
        bends();
        if (tops.length > 0) falls();
        return finish(tops);
    }

    /** For checks: x, y and z of the places of all passages before they wander and after it, and the place each leads to. */
    double[][] strayed() {
        passages();
        double[][] out = {Arrays.copyOf(nx, nodes), Arrays.copyOf(ny, nodes), Arrays.copyOf(nz, nodes), null, null, null, new double[nodes]};
        wander();
        out[3] = Arrays.copyOf(nx, nodes);
        out[4] = Arrays.copyOf(ny, nodes);
        out[5] = Arrays.copyOf(nz, nodes);
        for (int i = 0; i < nodes; i++) out[6][i] = to[i];
        return out;
    }

    /** The passages on all levels, as straight as they were found. */
    private double[] passages() {
        double[] tops = plan.hops[region] < 0 ? new double[0] : heights();
        levels = new Level[tops.length];
        for (int k = 0; k < tops.length; k++) {
            levels[k] = new Level(tops[k]);
            speeds(levels[k], k);
            outlets(k);
        }
        contacts();
        for (int k = tops.length - 1; k >= 0; k--) passages(k);
        if (tops.length > 0) cutOpen();
        return tops;
    }

    // ------------------------------------------------------------------
    // Levels
    // ------------------------------------------------------------------

    private double x(int cx) {
        return (x0 + cx + 0.5) * GRID;
    }

    private double z(int cz) {
        return (z0 + cz + 0.5) * GRID;
    }

    private boolean soluble(double x, double y, double z) {
        return plan.dissolves(x, y, z) >= CavePlan.SOLUBLE;
    }

    /** The level of the water, and above it those heights where most of the region is soluble rock, well apart. */
    private double[] heights() {
        double high = Double.NEGATIVE_INFINITY;
        for (double r : roof) high = Math.max(high, r);
        double low = water + 20;
        int rows = Math.max(0, (int) ((high - low) / STEP));
        int[] much = new int[rows];
        for (int cz = 1; cz < g - 1; cz += 2)
            for (int cx = 1; cx < g - 1; cx += 2)
                for (int j = 0; j < rows; j++) {
                    double y = low + j * STEP;
                    if (y > roof[cz * g + cx]) break;
                    if (soluble(x(cx), y, z(cz))) much[j]++;
                }
        double[] out = new double[mostLevels];
        out[0] = plan.top[region];
        int n = 1, least = Math.max(4, (g - 2) * (g - 2) / 4 / 16);
        while (n < mostLevels) {
            int best = -1;
            for (int j = 0; j < rows; j++) {
                double y = low + j * STEP, gap = Math.max(20, 0.1 * (y - water));
                boolean clear = much[j] >= least && (best < 0 || much[j] > much[best]);
                for (int k = 0; k < n && clear; k++) clear = Math.abs(y - out[k]) >= gap;
                if (clear) best = j;
            }
            if (best < 0) break;
            // not all on the same step of the measure
            out[n++] = low + best * STEP + Math.floor(3 * CavePlan.unit(seed + 77 * n));
        }
        Arrays.sort(out, 0, n);
        return Arrays.copyOf(out, n);
    }

    /**
     * How readily water passes the cells of a slab: 0 near the ground, and in rock that does not dissolve nearly 0 at the level of
     * the water, so that all of a region drains somewhere, and 0 above it, where such rock holds the water up.
     */
    private void speeds(Level l, int k) {
        double mpb = plan.mpb;
        for (int q = 0; q < DEEP; q++)
            for (int cz = 1; cz < g - 1; cz++)
                for (int cx = 1; cx < g - 1; cx++) {
                    int c = (q * g + cz) * g + cx;
                    double y = l.y(c);
                    if (y > roof[cz * g + cx]) continue;
                    double mx = plan.ground.originX() + x(cx) * mpb, mz = plan.ground.originZ() + z(cz) * mpb;
                    plan.rock.at(mx, y * mpb, mz, p);
                    double luck = Math.exp(1.1 * (CavePlan.unit(seed + c * 17L + k * 1_000_003L) - 0.5));
                    if (p.dissolves < CavePlan.SOLUBLE) {
                        if (k == 0) l.speed[c] = luck * (p.faultDistance < 14 * mpb ? CRACK * ALONG_FAULT : CRACK);
                        continue;
                    }
                    double v = 0.15 + 0.85 * p.dissolves;
                    if (p.above < 5 * mpb) v *= 2.5;
                    if (p.faultDistance < 14 * mpb) v *= 3;
                    for (int s = 0; s + 2 < joints.length; s += 3) {
                        // the wide joints of a set: a few of many, some tens of blocks apart
                        double apart = 44 + 20 * s / 3.0, u = (x(cx) * joints[s] + z(cz) * joints[s + 1]) / apart;
                        double off = Math.abs(u - Math.rint(u)) * apart;
                        if (off < 9 && CavePlan.unit(seed + 131 * (long) Math.rint(u) + s) < 0.6) v *= 2;
                    }
                    // under the water less comes along the deeper it is
                    v *= Math.pow(0.86, (l.top - y) / STEP);
                    l.speed[c] = v * luck;
                }
    }

    // ------------------------------------------------------------------
    // Outlets
    // ------------------------------------------------------------------

    /** Where the water of a level comes out: at the spring or a gate, for older levels at the valley side of their time, else down to a lower level. */
    private void outlets(int k) {
        Level l = levels[k];
        if (k == 0) {
            int c = plan.root[region], cell = open(l, c % g, c / g);
            if (cell < 0) cell = open(l, c % g, c / g, 0);
            int at = -1;
            for (int i = 0; i < plan.gates.size(); i++) if (plan.gates.get(i).drain() && plan.gates.get(i).from() == region) at = i;
            reach(l, cell, at < 0 ? End.SPRING : End.GATE, at);
            return;
        }
        // old springs on the hillsides, those nearest to the spring of today first
        double sx = x(plan.root[region] % g), sz = z(plan.root[region] / g);
        List<double[]> places = new ArrayList<>();
        for (int cz = 2; cz < g - 2; cz++)
            for (int cx = 2; cx < g - 2; cx++) {
                int c = open(l, cx, cz);
                if (c < 0 || CavePlan.valley(roof, g, cx, cz) > l.top - 2) continue;
                places.add(new double[]{Math.hypot(x(cx) - sx, z(cz) - sz) * (0.7 + 0.6 * CavePlan.unit(seed + c * 31L + k)), c});
            }
        places.sort((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        int found = 0, tries = 0;
        for (double[] p : places) {
            int c = (int) p[1];
            if (l.net[c] >= 0) continue;
            if (found == 6 || tries++ == 60) break;
            double[] in = place(k, c), out = hillside(in[0], in[1], in[2], 56);
            if (out == null) continue;
            hills.add(out);
            reach(l, c, End.OLD_SPRING, hills.size() - 1);
            found++;
        }
        // the rest finds its way down to a level below it
        for (found = 0; found < 8; found++) {
            int best = -1, down = -1;
            double near = Double.POSITIVE_INFINITY;
            for (int cz = 1; cz < g - 1; cz++)
                for (int cx = 1; cx < g - 1; cx++) {
                    int c = open(l, cx, cz);
                    if (c < 0 || l.net[c] >= 0) continue;
                    double d = CavePlan.unit(seed + c * 37L + k);
                    if (d >= near) continue;
                    int j = below(k, cx, cz, l.y(c));
                    if (j < 0) continue;
                    near = d;
                    best = c;
                    down = j;
                }
            if (best < 0) break;
            reach(l, best, End.DRAIN, down);
        }
    }

    /** Places on hillsides that passages come out at: {x, z}. */
    private final List<double[]> hills = new ArrayList<>();
    /** How far (blocks) an old spring lies under the passage that leads to it. */
    private static final double FALL = CavePlan.FALL;

    private double[] hillside(double x, double y, double z, double far) {
        return plan.hillside(region, x, y, z, far);
    }

    /** Mouths where a hillside has cut a passage open since the water left it, and the one over a spring on a hillside. */
    private void cutOpen() {
        List<double[]> have = new ArrayList<>();
        for (Mark m : marks) if (m.end() == End.OLD_SPRING) have.add(new double[]{m.x(), m.y(), m.z()});
        if (plan.onHill[region]) {
            int c = plan.root[region];
            double y = water + 3;
            double[] out = hillside(x(c % g), y, z(c / g), 64);
            if (out != null) mouth(out, y, levels[0].node[levels[0].outlets.get(0)[0]], 0, Double.NaN, have);
        }
        int most = (int) Math.round(8 * plan.amount);
        for (int k = levels.length - 1; k >= 1 && most > 0; k--) {
            Level l = levels[k];
            for (int c = 0; c < l.node.length && most > 0; c++) {
                int n = l.node[c], cx = c % g, cz = c / g % g;
                if (n < 0 || cx < 2 || cz < 2 || cx >= g - 2 || cz >= g - 2 || CavePlan.valley(roof, g, cx, cz) > l.top - 2) continue;
                boolean apart = CavePlan.unit(seed + c * 0x2F0B4C47L + k) < 0.5;
                for (double[] h : have) apart &= Math.hypot(Math.hypot(h[0] - nx[n], h[2] - nz[n]), 4 * (h[1] - ny[n])) > 150;
                double[] out = apart ? hillside(nx[n], ny[n], nz[n], 40) : null;
                if (out == null) continue;
                mouth(out, ny[n], n, k, l.top, have);
                most--;
            }
        }
    }

    /** A mouth at height y on a hillside that leads to node {@code n}. */
    private void mouth(double[] out, double y, int n, int k, double lift, List<double[]> have) {
        int a = node(out[0], y, out[1], Kind.MOUTH, k, lift);
        to[a] = n;
        marks.add(new Mark(End.MOUTH, k, out[0], y, out[1], a));
        have.add(new double[]{out[0], y, out[1]});
    }

    /** Highest cell of rock that dissolves in a grid column of a slab, -1 none. */
    private int open(Level l, int cx, int cz) {
        return open(l, cx, cz, DISSOLVES);
    }

    private int open(Level l, int cx, int cz, double least) {
        for (int q = DEEP - 1; q >= 0; q--) if (l.speed[(q * g + cz) * g + cx] > least) return (q * g + cz) * g + cx;
        return -1;
    }

    /** The level under k that a shaft from (cx, y, cz) falls to through soluble rock all the way, -1 none. */
    private int below(int k, int cx, int cz, double y) {
        for (int j = k - 1; j >= 0; j--) {
            Level l = levels[j];
            int c = open(l, cx, cz);
            if (c < 0 || l.net[c] < 0) continue;
            return y - l.y(c) >= 12 && column(x(cx), z(cz), l.y(c), y) ? j : -1;
        }
        return -1;
    }

    private boolean column(double x, double z, double low, double high) {
        for (double y = high; y > low; y -= STEP) if (!soluble(x, y, z)) return false;
        return true;
    }

    /** Marks the cells from which water comes to {@code start}. */
    private void reach(Level l, int start, End end, int extra) {
        if (start < 0 || !(l.speed[start] > 0) || l.net[start] >= 0) return;
        int id = l.outlets.size();
        int[] stack = new int[l.speed.length];
        int n = 0;
        stack[n++] = start;
        l.net[start] = id;
        while (n > 0) {
            int c = stack[--n], cx = c % g, cz = c / g % g, q = c / (g * g);
            for (int d = 0; d < 6; d++) {
                int px = cx + (d == 0 ? 1 : d == 1 ? -1 : 0), pz = cz + (d == 2 ? 1 : d == 3 ? -1 : 0), pq = q + (d == 4 ? 1 : d == 5 ? -1 : 0);
                if (px < 0 || pz < 0 || pq < 0 || px >= g || pz >= g || pq >= DEEP) continue;
                int o = (pq * g + pz) * g + px;
                if (!(l.speed[o] > 0) || l.net[o] >= 0) continue;
                l.net[o] = id;
                stack[n++] = o;
            }
        }
        l.outlets.add(new int[]{start, extra});
        l.ends.add(end);
    }

    /** The open cell of a slab at or next to a place, -1 none within four cells. */
    private int cell(Level l, double x, double z) {
        int cx = (int) Math.floor(x / GRID) - x0, cz = (int) Math.floor(z / GRID) - z0;
        int best = -1;
        double near = Double.POSITIVE_INFINITY;
        for (int dz = -4; dz <= 4; dz++)
            for (int dx = -4; dx <= 4; dx++) {
                int px = cx + dx, pz = cz + dz;
                if (px < 1 || pz < 1 || px >= g - 1 || pz >= g - 1) continue;
                int c = open(l, px, pz);
                if (c < 0) continue;
                int deep = DEEP - 1 - c / (g * g);
                if (dx * dx + dz * dz + deep * deep >= near) continue;
                near = dx * dx + dz * dz + deep * deep;
                best = c;
            }
        return best;
    }

    /** The open cell just inside a gate. */
    private int inner(Level l, CavePlan.Gate gate) {
        double[] in = gate.end(region);
        return cell(l, in[0], in[1]);
    }

    /** The cell of level k that takes on what comes in by a gate, -1 if a higher level does or none. */
    private int into(CavePlan.Gate gate, int k) {
        for (int j = level(gate.y()); j > 0 && j >= k; j--) {
            int c = inner(levels[j], gate);
            if (c >= 0 && levels[j].net[c] >= 0) return j == k ? c : -1;
        }
        if (k > 0) return -1;
        // at the level of the water the plan has seen to it that there is one
        double[] in = gate.end(region);
        int p = plan.joined(region, in[0], in[1]), c = open(levels[0], p % g, p / g);
        return c >= 0 ? c : open(levels[0], p % g, p / g, 0);
    }

    // ------------------------------------------------------------------
    // Passages
    // ------------------------------------------------------------------

    private int node(double x, double y, double z, Kind k, int level, double lift) {
        if (nodes == to.length) {
            int m = 2 * nodes;
            nx = Arrays.copyOf(nx, m);
            ny = Arrays.copyOf(ny, m);
            nz = Arrays.copyOf(nz, m);
            this.lift = Arrays.copyOf(this.lift, m);
            pool = Arrays.copyOf(pool, m);
            to = Arrays.copyOf(to, m);
            flow = Arrays.copyOf(flow, m);
            of = Arrays.copyOf(of, m);
            kind = Arrays.copyOf(kind, m);
            side = Arrays.copyOf(side, m);
        }
        nx[nodes] = x;
        ny[nodes] = y;
        nz[nodes] = z;
        this.lift[nodes] = lift;
        pool[nodes] = Double.NaN;
        to[nodes] = Integer.MIN_VALUE;
        of[nodes] = level;
        kind[nodes] = k;
        return nodes++;
    }

    /** The node in a cell of a slab, made if there is none: somewhere in its middle, not on a grid. */
    private int inCell(int k, int c) {
        Level l = levels[k];
        if (l.node[c] >= 0) return l.node[c];
        double[] p = place(k, c);
        return l.node[c] = node(p[0], p[1], p[2], Kind.TUBE, k, l.top);
    }

    /** Where in a cell of a slab a passage runs. */
    private double[] place(int k, int c) {
        Level l = levels[k];
        long h = CavePlan.mix(seed + c * 0x9E3779B9L + k * 0x7F4A7C15L);
        double x = x(c % g) + 11 * (CavePlan.unit(h) - 0.5), y = Math.min(l.y(c) + 1.6 * (CavePlan.unit(h + 2) - 0.5), l.top), z = z(c / g % g) + 11 * (CavePlan.unit(h + 1) - 0.5);
        return soluble(x, y, z) ? new double[]{x, y, z} : new double[]{x(c % g), l.y(c), z(c / g % g)};
    }

    /** Leads node a on to node b; where the way crosses rock that does not dissolve only a crack goes through. */
    private void join(int a, int b) {
        to[a] = b;
        if (kind[a] == Kind.GATE) return;
        for (int i = 0; i <= 4; i++) {
            double t = i / 4.0;
            if (soluble(nx[a] + t * (nx[b] - nx[a]), ny[a] + t * (ny[b] - ny[a]), nz[a] + t * (nz[b] - nz[a]))) continue;
            kind[a] = Kind.CLEFT;
            return;
        }
    }

    private void passages(int k) {
        Level l = levels[k];
        for (int id = 0; id < l.outlets.size(); id++) {
            int root = l.outlets.get(id)[0];
            int r = inCell(k, root);
            End e = l.ends.get(id);
            if (e == End.DRAIN) fall(r, l.outlets.get(id)[1]);
            else if (e == End.GATE) gate(r, plan.gates.get(l.outlets.get(id)[1]));
            else if (e == End.OLD_SPRING) {
                double[] h = hills.get(l.outlets.get(id)[1]);
                int o = node(h[0], Math.max(plan.ground.top(h[0], h[1]), ny[r] - FALL), h[1], Kind.MOUTH, k, l.top);
                kind[r] = Kind.MOUTH;
                to[r] = o;
                out(o, e, k);
            } else out(r, e, k);

            List<int[]> in = inlets(k, id);
            double[] v = new double[l.speed.length];
            for (int c = 0; c < v.length; c++) if (l.net[c] == id) v[c] = l.speed[c];
            for (int gen = 0; gen < GENERATIONS; gen++) {
                boolean any = false;
                for (int[] i : in) any |= i[2] == gen;
                if (!any) continue;
                for (int c = 0; c < v.length; c++) if (l.net[c] == id && l.node[c] >= 0) v[c] = l.speed[c] * PASSAGE;
                l.march.run(v, root);
                for (int[] i : in) {
                    if (i[2] != gen) continue;
                    int c = i[0], first = inCell(k, c);
                    int at = first;
                    while (to[at] == Integer.MIN_VALUE) {
                        c = l.march.back(c);
                        if (c < 0) throw new IllegalStateException("a passage with no way on");
                        int o = inCell(k, c);
                        join(at, o);
                        at = o;
                    }
                    if (i[1] >= 0) join(i[1], first);   // what fell into it
                }
            }
            loops(k, id);
        }
    }

    /** Ends of the passages of a net: {cell, node that falls into it or -1, generation}. */
    private List<int[]> inlets(int k, int id) {
        Level l = levels[k];
        List<int[]> in = new ArrayList<>();
        // from the levels above
        for (int j = 0; j < waiting.size(); j++) {
            int[] w = waiting.get(j);
            if (w[1] == k && l.net[w[2]] == id) in.add(new int[]{w[2], w[0], 0});
        }
        // gates that lead in, or a dry way across the edge
        for (int i = 0; i < plan.gates.size(); i++) {
            CavePlan.Gate q = plan.gates.get(i);
            if (q.from() != region && q.to() != region || q.drain() && q.from() == region) continue;
            int c = into(q, k);
            if (c < 0 || l.net[c] != id) continue;
            double[] s = q.end(region);
            int first = inCell(k, c);   // (apart: making a node can put the arrays elsewhere)
            int a = node(q.x(), q.y(), q.z(), Kind.GATE, k, Double.NaN), b = node(s[0], q.y(), s[1], Kind.CANYON, k, ny[first] > q.y() ? l.top : Double.NaN);
            to[a] = b;
            marks.add(new Mark(End.GATE, k, q.x(), q.y(), q.z(), a));
            in.add(new int[]{c, way(b, x(c % g), l.y(c), z(c / g % g), k), 0});
        }
        // where water sinks from the ground, or seeps in at the end of a narrow cleft
        final int S = 6;   // one try in every square of so many cells
        for (int sz = 0; sz < g; sz += S)
            for (int sx = 0; sx < g; sx += S) {
                long h = CavePlan.mix(seed + (sz * 4096L + sx) * 0x5851F42DL + k * 97L);
                int cx = sx + (int) (S * CavePlan.unit(h)), cz = sz + (int) (S * CavePlan.unit(h + 1));
                if (cx >= g - 1 || cz >= g - 1) continue;
                int c = open(l, cx, cz);
                if (c < 0 || l.net[c] != id || CavePlan.unit(h + 2) > 0.62 * plan.amount) continue;
                int gen = 1 + (int) ((GENERATIONS - 1) * CavePlan.unit(h + 3));
                double ground = plan.ground.top(x(cx), z(cz)), y = l.y(c);
                // (in flat land most of them would only be more wells; no water of a river may fall in)
                boolean sink = ground - y < 150 && ground > water + 2 && !plan.damp(x(cx), z(cz)) && (!plan.sunk[region] || CavePlan.unit(h + 4) < WELLS) && column(x(cx), z(cz), y, ground - 1);
                for (int j = k + 1; j < levels.length && sink; j++) sink = levels[j].top > ground;   // else the level above takes it
                if (sink) {
                    int a = node(x(cx), ground - 1, z(cz), Kind.SHAFT, k, Double.NaN);
                    marks.add(new Mark(End.SINK, k, x(cx), ground - 1, z(cz), a));
                    in.add(new int[]{c, way(a, x(cx), y, z(cz), k), gen});
                } else {
                    in.add(new int[]{c, -1, gen});
                    chokes.add(new int[]{k, c});
                }
            }
        return in;
    }

    // ------------------------------------------------------------------
    // Water on top of beds
    // ------------------------------------------------------------------

    /** Passages along the feet of soluble beds, from where water sinks to springs on hillsides, or down through the bed below. */
    private void contacts() {
        CaveContacts b = plan.contacts(region);
        if (b.count == 0) return;
        int[] beds = Arrays.stream(b.layer, 0, b.count).distinct().sorted().toArray(), node = new int[b.count];
        Arrays.fill(node, -1);
        stood = b.height.clone();
        boolean[] passed = new boolean[b.count], begun = new boolean[b.count];
        double[] out = new double[b.count];
        for (int i = 0; i < b.count; i++) out[i] = b.mouth[i] != null ? 0 : Double.POSITIVE_INFINITY;
        int[][] fall = new int[b.count][];
        streams(b, out, node, beds, fall, passed);
        // down into the passages of a level, for the lowest beds
        for (int i = 0; i < b.count; i++) {
            if (b.below[i] >= 0 || !b.broken(i) || out[i] < Double.POSITIVE_INFINITY) continue;
            int c = b.column[i], cx = c % g, cz = c / g;
            for (int k = levels.length - 1; k >= 0 && fall[i] == null; k--) {
                int e = open(levels[k], cx, cz);
                if (e < 0 || levels[k].net[e] < 0 || levels[k].y(e) > b.under[i] - 2 || !column(x(cx), z(cz), levels[k].y(e), b.under[i] - 1)) continue;
                fall[i] = new int[]{k, e};
                out[i] = 60 + 0.5 * (b.height[i] - b.under[i]);
            }
        }
        // where water comes in: at the edge of what lies on the bed first, then anywhere, open shafts where the bed is bare
        final int S = 6;
        List<int[]> in = new ArrayList<>();
        for (int sz = 0; sz < g; sz += S)
            for (int sx = 0; sx < g; sx += S) {
                long h = CavePlan.mix(seed + (sz * 4096L + sx) * 0x2F0B4C47L);
                int edge = -1;
                for (int k = 0; k < S * S; k++) {
                    int cx = sx + k % S, cz = sz + k / S, c = cz * g + cx;
                    if (cx < 2 || cz < 2 || cx >= g - 2 || cz >= g - 2 || !b.bare[c] || b.first[c] == b.first[c + 1]) continue;
                    boolean up = false;
                    for (int d = 0; d < 4; d++) {
                        int o = c + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? g : -g);
                        up |= !b.bare[o] && roof[o] > roof[c] + 1;
                    }
                    if (up && (edge < 0 || CavePlan.unit(h + 50 + k) < 0.4)) edge = c;
                }
                int cx = sx + (int) (S * CavePlan.unit(h)), cz = sz + (int) (S * CavePlan.unit(h + 1));
                if (edge >= 0 && CavePlan.unit(h + 2) < 0.7 * plan.amount) in.add(new int[]{b.first[edge + 1] - 1, 0});
                if (cx < 1 || cz < 1 || cx >= g - 1 || cz >= g - 1) continue;
                for (int i = b.first[cz * g + cx]; i < b.first[cz * g + cx + 1]; i++)
                    if (CavePlan.unit(h + 7L * i) < 0.62 * plan.amount) in.add(new int[]{i, 1 + (int) ((GENERATIONS - 1) * CavePlan.unit(h + 7L * i + 1))});
            }
        for (int gen = 0; gen < GENERATIONS; gen++) {
            b.ways(out, passed, PASSAGE);
            for (int[] q : in) {
                int i = q[0];
                if (q[1] != gen || begun[i] || b.cost[i] == Double.POSITIVE_INFINITY) continue;
                begun[i] = true;
                boolean end = node[i] < 0;
                lead(b, i, node, beds, fall);
                for (int j = i; j >= 0; j = b.on[j]) passed[j] = true;
                int c = b.column[i], level = of[node[i]];
                double top = plan.ground.top(b.x(c), b.z(c));
                if (top - ny[node[i]] < 150 && !plan.damp(b.x(c), b.z(c)) && column(b.x(c), b.z(c), b.height[i] + 1, top - 1)) {
                    int a = node(b.x(c), top - 1, b.z(c), Kind.SHAFT, level, Double.NaN);
                    marks.add(new Mark(End.SINK, level, b.x(c), top - 1, b.z(c), a));
                    join(way(a, b.x(c), ny[node[i]], b.z(c), level), node[i]);
                } else if (end && to[node[i]] >= 0) marks.add(new Mark(End.CHOKE, level, nx[node[i]], ny[node[i]], nz[node[i]], node[i]));
            }
        }
    }

    /**
     * What comes over the edge from the next regions, and what goes there: the first on ways that end at springs of this region, whatever
     * else is found later; the second leaves here, so its contacts are ways out as well.
     */
    private void streams(CaveContacts b, double[] out, int[] node, int[] beds, int[][] fall, boolean[] passed) {
        List<CavePlan.Stream> all = new ArrayList<>(plan.streams(region, 0));
        all.addAll(plan.streams(region, 1));
        if (region % plan.n > 0) all.addAll(plan.streams(region - 1, 0));
        if (region >= plan.n) all.addAll(plan.streams(region - plan.n, 1));
        boolean in = false;
        for (CavePlan.Stream s : all) in |= s.gate().to() == region;
        if (in) b.ways(out, passed, 1);
        for (CavePlan.Stream s : all) {
            CavePlan.Gate q = s.gate();
            int i = q.to() == region ? s.in() : s.out(), level = CaveNet.BEDS + Arrays.binarySearch(beds, b.layer[i]);
            if (q.to() == region) {
                lead(b, i, node, beds, fall);
                for (int j = i; j >= 0; j = b.on[j]) passed[j] = true;
                int a = node(q.x(), q.y(), q.z(), Kind.GATE, level, Double.NaN);
                to[a] = node[i];
                marks.add(new Mark(End.GATE, level, q.x(), q.y(), q.z(), a));
            } else {
                double[] p = b.over(i);
                node[i] = node(p[0], p[1], p[2], Kind.GATE, level, Double.NaN);
                int a = node(q.x(), q.y(), q.z(), Kind.GATE, level, Double.NaN);
                to[node[i]] = a;
                out(a, End.GATE, level);
                out[i] = 30;
            }
        }
    }

    /** How high water stands at each contact that has a passage. */
    private double[] stood;

    /** Makes the passage from a contact on to a way out, as far as there is none yet, and fills its dips. */
    private void lead(CaveContacts b, int i, int[] node, int[] beds, int[][] fall) {
        int n = 0;
        for (int at = i; at >= 0 && node[at] < 0; at = b.on[at]) n++;
        int[] made = new int[n];
        for (int at = i, k = 0; k < n; at = b.on[at]) made[k++] = at;
        passage(b, i, node, beds, fall);
        // (by the passages there are, which may go on another way than the quickest one from here)
        for (int k = n - 1; k >= 0; k--) {
            int c = made[k], o = b.on[c];
            if (o < 0 || b.column[o] == b.column[c] || stood[o] <= b.height[c]) continue;
            stood[c] = stood[o];
            pool[node[c]] = Math.floor(stood[c] + 0.5);
        }
    }

    private void passage(CaveContacts b, int i, int[] node, int[] beds, int[][] fall) {
        int before = -1;
        for (int at = i; at >= 0; at = b.on[at]) {
            boolean made = node[at] >= 0;
            if (!made) {
                double[] p = b.over(at);
                int level = CaveNet.BEDS + Arrays.binarySearch(beds, b.layer[at]);
                boolean dammed = b.stands[at] > b.height[at];
                node[at] = node(p[0], p[1], p[2], Kind.STREAM, level, dammed ? b.stands[at] + CaveContacts.OVER : Double.NaN);
            }
            if (before >= 0) {
                int a = node[before], o = node[at];
                if (b.column[before] == b.column[at]) join(way(crack(a, b.under[before]), nx[o], ny[o], nz[o], of[o]), o);
                else join(a, o);
            }
            if (made) return;
            before = at;
        }
        int a = node[before], level = of[a];
        if (b.mouth[before] != null) {
            double[] h = b.mouth[before];
            int o = node(h[0], Math.max(plan.ground.top(h[0], h[1]), ny[a] - FALL), h[1], Kind.MOUTH, level, Double.NaN);
            kind[a] = Kind.MOUTH;
            to[a] = o;
            out(o, End.CONTACT, level);
            return;
        }
        int k = fall[before][0], c = fall[before][1];
        marks.add(new Mark(End.DRAIN, level, nx[a], ny[a], nz[a], a));
        waiting.add(new int[]{way(crack(a, b.under[before]), x(c % g), levels[k].y(c), z(c / g % g), k), k, c});
    }

    /** From a node down through a bed that does not dissolve to just under its lower face; slanting, along a joint. */
    private int crack(int from, double face) {
        double jx = joints.length >= 2 ? -joints[1] : 1, jz = joints.length >= 2 ? joints[0] : 0, sign = 1, x = nx[from], z = nz[from];
        int at = from;
        while (ny[at] > face - 1) {
            double drop = Math.min(8, ny[at] - face + 1.01), run = sign > 0 ? drop / 1.5 : 0;
            int b = node(x + jx * run, ny[at] - drop, z + jz * run, Kind.CLEFT, of[from], Double.NaN);
            to[at] = b;
            kind[at] = Kind.CLEFT;
            at = b;
            sign = -sign;
        }
        return at;
    }

    /** Blind ends to be marked: level, cell. */
    private final List<int[]> chokes = new ArrayList<>();
    /** Water on its way down: last node over a level, that level, the cell it falls into. */
    private final List<int[]> waiting = new ArrayList<>();

    /** The level a passage that comes in at height y leads to: the highest that is not above it. */
    private int level(double y) {
        int k = 0;
        for (int j = 1; j < levels.length; j++) if (levels[j].top <= y + STEP) k = j;
        return k;
    }

    /** From node {@code from} down to the level below it. */
    private void fall(int from, int down) {
        Level l = levels[down];
        int cx = (int) Math.floor(nx[from] / GRID) - x0, cz = (int) Math.floor(nz[from] / GRID) - z0, c = open(l, cx, cz);
        marks.add(new Mark(End.DRAIN, of[from], nx[from], ny[from], nz[from], from));
        kind[from] = Kind.SHAFT;
        waiting.add(new int[]{way(from, x(cx), l.y(c), z(cz), down), down, c});
    }

    /**
     * A way down from a node to just over (x, low, z): drops of some blocks with ledges between them, and slanting canyons back
     * and forth along a joint where the rock allows it, so that one can climb it. Always down.
     *
     * @return its last node, whose way on is still open
     */
    private int way(int from, double x, double low, double z, int level) {
        long h = CavePlan.mix(seed + from * 0x2545F491L);
        double jx = joints.length >= 2 ? -joints[1] : 1, jz = joints.length >= 2 ? joints[0] : 0;
        boolean walk = CavePlan.unit(h) < 0.65;
        int at = from;
        double sign = CavePlan.unit(h + 1) < 0.5 ? -1 : 1;
        for (int i = 0; ny[at] - low > 7 && i < 400; i++) {
            double u = CavePlan.unit(h + 10 + i), drop = Math.min(ny[at] - low - 3, walk ? 6 + 5 * u : 7 + 9 * u), run = walk ? 1.5 * drop : 3 + 3 * u;
            sign = -sign;
            double px = x + sign * jx * run / 2, pz = z + sign * jz * run / 2, py = ny[at] - drop;
            if (!soluble(px, py, pz) || !soluble((px + nx[at]) / 2, py + drop / 2, (pz + nz[at]) / 2)) {
                px = x;
                pz = z;
            }
            int b = node(px, py, pz, walk ? Kind.CANYON : Kind.SHAFT, level, Double.NaN);
            join(at, b);
            at = b;
        }
        return at;
    }

    private void out(int node, End end, int k) {
        to[node] = -1 - marks.size();
        marks.add(new Mark(end, k, nx[node], ny[node], nz[node], -1));
    }

    /** The way out of a region without a spring: up to the sill of its gate, which the water stands to, and across. */
    private void gate(int root, CavePlan.Gate q) {
        double[] s = q.end(region);
        double high = q.sunk() ? water : q.y();
        int a = node(s[0], q.y(), s[1], Kind.GATE, 0, high), b = node(q.x(), q.y(), q.z(), Kind.GATE, 0, high);
        lift[root] = high;
        join(root, a);
        to[a] = b;
        out(b, End.GATE, 0);
    }

    /** Ways round: here and there a passage goes on along a joint to the next one. */
    private void loops(int k, int id) {
        Level l = levels[k];
        int before = nodes;
        for (int c = 0; c < l.node.length; c++) {
            if (l.net[c] != id || l.node[c] < 0 || l.node[c] >= before) continue;
            long h = CavePlan.mix(seed + c * 0x41C64E6DL + k);
            if (CavePlan.unit(h) > 0.12 * plan.amount) continue;
            int d = (int) (4 * CavePlan.unit(h + 1)), dx = d == 0 ? 1 : d == 1 ? -1 : 0, dz = d == 2 ? 1 : d == 3 ? -1 : 0;
            int o = c, far = 0;
            while (far < 7) {
                int px = o % g + dx, pz = o / g % g + dz;
                if (px < 1 || pz < 1 || px >= g - 1 || pz >= g - 1) break;
                int e = o + dz * g + dx;
                if (!(l.speed[e] > DISSOLVES)) break;
                o = e;
                far++;
                if (l.node[o] >= 0) break;
            }
            if (far < 2 || l.node[o] < 0) continue;
            int first = l.node[c], at = node(nx[first], ny[first], nz[first], Kind.TUBE, k, l.top);
            for (int e = c + dz * g + dx; ; e += dz * g + dx) {
                int b = inCell(k, e);
                join(at, b);
                at = b;
                if (e == o) break;
            }
        }
    }

    // ------------------------------------------------------------------
    // Side passages and bends
    // ------------------------------------------------------------------

    /*
     * Side passages, bends and wandering. These numbers are fitted, all of them by the same measures: winding and the spread of lengths of the
     * largest cave of nine regions lie within those of 31 surveyed caves (Collon and others 2017), winding near their median, and what else
     * is measured there (directions, crossings, loops, lengths, dead ends) stays within theirs.
     */
    /** Chance of a side passage where a passage crosses a wide joint (the mean; each joint has its own), and along the small joints elsewhere. */
    private static final double AT_WIDE = 1, ELSEWHERE = 0.3;
    /** How unlike their lengths are: the shortest by a chance to the power of minus this. */
    private static final double UNLIKE = 1.2;
    /** Share of the rock broken enough for side passages, and how far (blocks) it stays alike. */
    private static final double BROKEN = 0.35, ALIKE = 150;
    /** How closely a passage keeps to the joints at most, the least share of that, and how far (radians) single joints lie off the direction of their set. */
    private static final double KEEP = 0.9, LEAST = 0.5, SCATTER = 0.35;
    /** How far (blocks) passages stray to a side at most, over some 200 blocks and over some 80; the size of the hills of that noise. */
    private static final double STRAY = 20, WAVER = 10, LONG = 80, SHORT = 32;
    private static final double SIDE = 7, SIDES = 110;

    /**
     * Side passages that end blind. Where a passage crosses a wide joint, water once came in along it; when the main way took all the
     * water they were left, small as they were. They go along the joints, on top of a bed also up the bed, many together where the
     * rock is broken and none for a long way elsewhere. The passages they lead to stay as they are: no water comes from them.
     */
    private void sides() {
        int before = nodes;
        double[] across = across();
        java.util.Map<Integer, List<Integer>> near = new java.util.HashMap<>();
        for (int i = 0; i < before; i++) near.computeIfAbsent(square(nx[i], nz[i]), q -> new ArrayList<>()).add(i);
        int[] from = new int[before];
        Arrays.fill(from, -1);
        for (int i = 0; i < before; i++) if (to[i] >= 0) from[to[i]] = i;
        for (int i = 0; i < before; i++) {
            if (kind[i] != Kind.TUBE && kind[i] != Kind.STREAM || to[i] < 0) continue;
            if (CavePlan.unit(CavePlan.mix(seed + of[i] * 677L + (long) Math.floor(nx[i] / ALIKE) * 0x1F123BB5L + (long) Math.floor(nz[i] / ALIKE) * 0x2B5C1A63L)) > BROKEN) continue;
            for (int s = 0; s < 2; s++) {
                double jx = across[2 * s], jz = across[2 * s + 1];
                double apart = 44 + 20 * s, u = (nx[i] * jx + nz[i] * jz) / apart;
                long line = CavePlan.mix(seed + 131 * (long) Math.rint(u) + s * 7919L + 5);
                boolean wide = s * 3 + 2 < joints.length && Math.abs(u - Math.rint(u)) * apart < 9 && CavePlan.unit(seed + 131 * (long) Math.rint(u) + 3 * s) < 0.6;
                // (some joints let much water through, others none)
                double chance = plan.amount * (wide ? AT_WIDE * 2 * CavePlan.unit(line) : ELSEWHERE);
                for (int sign = -1; sign <= 1; sign += 2) {
                    long h = CavePlan.mix(seed + i * 0x4F1BBCDDL + s * 2 + sign);
                    if (CavePlan.unit(h) >= chance) continue;
                    double a = SCATTER * (2 * CavePlan.unit(h + 3) - 1), c = Math.cos(a), e = Math.sin(a), dx = -jz * sign, dz = jx * sign, ox = -across[3 - 2 * s], oz = across[2 - 2 * s];
                    side(i, from[i], c * dx - e * dz, e * dx + c * dz, c * ox - e * oz, e * ox + c * oz, h, near);
                }
            }
        }
    }

    /** Across the joints of two sets; where the rock has only one, or two that lie nearly alike, the other way is across the first. */
    private double[] across() {
        if (joints.length < 2) return new double[]{1, 0, 0, 1};
        boolean two = joints.length >= 5 && Math.abs(joints[0] * joints[4] - joints[1] * joints[3]) >= 0.7;
        return two ? new double[]{joints[0], joints[1], joints[3], joints[4]} : new double[]{joints[0], joints[1], -joints[1], joints[0]};
    }

    private int square(double x, double z) {
        return ((int) Math.floor(z / GRID) - z0) * g + (int) Math.floor(x / GRID) - x0;
    }

    /** One side passage from node i along (dx, dz), now and then a step along the other joints (ox, oz), as far as the rock allows. */
    private void side(int i, int from, double dx, double dz, double ox, double oz, long h, java.util.Map<Integer, List<Integer>> near) {
        for (int o : new int[]{to[i], from}) {
            if (o < 0) continue;
            double ex = nx[o] - nx[i], ez = nz[o] - nz[i], l = Math.hypot(ex, ez);
            if (l > 0 && (ex * dx + ez * dz) / l > 0.75) return;
        }
        double whole = Math.min(SIDES, SIDE * Math.pow(Math.max(1e-6, CavePlan.unit(h + 1)), -UNLIKE));
        boolean bed = kind[i] == Kind.STREAM;
        int last = i, first = nodes;
        double x = nx[i], y = ny[i], z = nz[i], way = CavePlan.unit(h + 2) < 0.5 ? -1 : 1, gone = 0, had = 0;
        for (int k = 0; gone < whole - 1; k++) {
            boolean step = k % 2 == 1;
            // (to this side or that, but never back beside itself)
            if (step && CavePlan.unit(h + 60 + k) < 0.5 && -way * (ox * dx + oz * dz) > -0.3) way = -way;
            // short steps across, longer runs along the joint: never the same length time and again
            double u = CavePlan.unit(h + 20 + k), run = step ? 3 + 2.5 * u : Math.max(6 + 12 * u * u, 1.6 * had);
            if (k == 0) run = Math.min(run, Math.max(4, 0.6 * whole));
            else if (k == 1) run = Math.min(run, Math.max(3, whole - gone));
            had = run;
            gone += run;
            double turn = 0.3 * (CavePlan.unit(h + 80 + k) - 0.5), c = Math.cos(turn), e = Math.sin(turn), wx = step ? way * ox : dx, wz = step ? way * oz : dz;
            double px = x + run * (c * wx - e * wz), pz = z + run * (e * wx + c * wz);
            double py = bed ? onBed(px, y, pz) : Math.min(levels[of[i]].top, y + 0.8 * (CavePlan.unit(h + 40 + k) - 0.3));
            if (bed && !(py >= y) || !free(px, py, pz) || !through(x, y, z, px, py, pz) || bed && plan.dissolves(px, py - 2 * CaveContacts.OVER, pz) >= CavePlan.SOLUBLE || meets(px, py, pz, i, near)) break;
            int a = node(px, py, pz, kind[i], of[i], bed ? Double.NaN : lift[i]);
            pool[a] = pool[i];
            to[a] = last;
            last = a;
            x = px;
            y = py;
            z = pz;
        }
        for (int a = first; a < nodes; a++) {
            side[a] = (a - first + 1f) / (nodes - first);
            near.computeIfAbsent(square(nx[a], nz[a]), q -> new ArrayList<>()).add(a);
        }
        if (nodes > first) marks.add(new Mark(End.CHOKE, of[i], nx[last], ny[last], nz[last], last));
    }

    /** Height of a passage on top of the bed about (x, y, z), NaN if it lies elsewhere there. */
    private double onBed(double x, double y, double z) {
        double lo = y - CaveContacts.OVER - 3, hi = y - CaveContacts.OVER + 4;
        if (soluble(x, lo, z) || !soluble(x, hi, z)) return Double.NaN;
        while (hi - lo > 0.25) {
            double m = 0.5 * (lo + hi);
            if (soluble(x, m, z)) hi = m;
            else lo = m;
        }
        return hi + CaveContacts.OVER;
    }

    /** Whether a passage may be here: away from the edge of the region, under enough rock, in rock that dissolves. */
    private boolean free(double x, double y, double z) {
        int cx = (int) Math.floor(x / GRID) - x0, cz = (int) Math.floor(z / GRID) - z0;
        return cx >= 1 && cz >= 1 && cx < g - 1 && cz < g - 1 && y <= roof[cz * g + cx] && soluble(x, y, z);
    }

    private boolean through(double ax, double ay, double az, double bx, double by, double bz) {
        for (int k = 1; k < 4; k++) if (!free(ax + k / 4.0 * (bx - ax), ay + k / 4.0 * (by - ay), az + k / 4.0 * (bz - az))) return false;
        return true;
    }

    /** Whether a place comes close to another passage than the one at node i. */
    private boolean meets(double x, double y, double z, int i, java.util.Map<Integer, List<Integer>> near) {
        int c = square(x, z);
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++)
                for (int n : near.getOrDefault(c + dz * g + dx, List.of())) {
                    int o = to[n];
                    if (n == i || o < 0 || o == i) continue;
                    double ex = nx[o] - nx[n], ey = ny[o] - ny[n], ez = nz[o] - nz[n], l = ex * ex + ez * ez;
                    double t = l == 0 ? 0 : Math.max(0, Math.min(1, ((x - nx[n]) * ex + (z - nz[n]) * ez) / l));
                    if (Math.hypot(nx[n] + t * ex - x, nz[n] + t * ez - z) < 7 && Math.abs(ny[n] + t * ey - y) < 7) return true;
                }
        return false;
    }

    /**
     * Bends: water goes a way along one set of joints, then along the other, seldom straight across. How closely a passage keeps to
     * them differs from place to place. On top of a bed a passage stays on it.
     */
    private void bends() {
        if (joints.length < 2) return;
        double[] across = across();
        double det = across[1] * -across[2] + across[0] * across[3];
        int before = nodes, n = 0;
        // from the outlets up, so that a passage comes to a place in the direction in which it goes on there, if it can
        int[] order = new int[before];
        boolean[] seen = new boolean[before];
        for (int i = 0; i < before; i++) {
            int from = n;
            for (int k = i; k >= 0 && !seen[k]; k = to[k]) {
                seen[k] = true;
                order[n++] = k;
            }
            for (int a = from, b = n - 1; a < b; a++, b--) {
                int q = order[a];
                order[a] = order[b];
                order[b] = q;
            }
        }
        double[] sx = new double[before], sz = new double[before];   // the way each piece sets out
        for (int i : order) {
            int o = to[i];
            if (o < 0) continue;
            sx[i] = nx[o] - nx[i];
            sz[i] = nz[o] - nz[i];
            if (kind[i] != Kind.TUBE && kind[i] != Kind.STREAM || side[i] > 0 || kind[o] != kind[i]) continue;
            double dx = nx[o] - nx[i], dz = nz[o] - nz[i], l = Math.hypot(dx, dz);
            if (l < 9) continue;
            double a = SCATTER * (2 * CavePlan.unit(seed + i * 0x2545F491L + 3) - 1), c = Math.cos(a), e = Math.sin(a);
            double ax = -c * across[1] - e * across[0], az = -e * across[1] + c * across[0], bx = -c * across[3] - e * across[2], bz = -e * across[3] + c * across[2];
            double s = (dx * bz - dz * bx) / det, t = (ax * dz - az * dx) / det;
            double keep = KEEP * (LEAST + (1 - LEAST) * CavePlan.unit(CavePlan.mix(seed + of[i] * 911L + (long) Math.floor(nx[i] / 160) * 0x2545F491L + (long) Math.floor(nz[i] / 160) * 0x4F1BBCDDL)));
            // either joint first: the way whose last leg turns least from the way on, else the other
            double[][] ways = {aside(s * ax - dx / 2, s * az - dz / 2, l, keep), aside(t * bx - dx / 2, t * bz - dz / 2, l, keep)};
            double[] fits = new double[2];
            for (int w = 0; w < 2; w++) {
                double ex = dx / 2 - ways[w][0], ez = dz / 2 - ways[w][1], on = Math.hypot(ex, ez) * Math.hypot(sx[o], sz[o]);
                fits[w] = on == 0 ? 0 : (ex * sx[o] + ez * sz[o]) / on;
            }
            int w = Math.abs(fits[0] - fits[1]) > 1e-9 ? fits[0] > fits[1] ? 0 : 1 : CavePlan.unit(seed + i * 0x5DEECE66DL + 9) < 0.5 ? 0 : 1;
            if (!bend(i, o, ways[w][0], ways[w][1])) {
                w = 1 - w;
                if (!bend(i, o, ways[w][0], ways[w][1])) continue;
            }
            sx[i] = dx / 2 + ways[w][0];
            sz[i] = dz / 2 + ways[w][1];
        }
    }

    /** How far aside of the middle of a way of length l its bend lies: no further than two joints at a right angle would lead; over 1.4 times the way the water breaks through. */
    private static double[] aside(double ex, double ez, double l, double keep) {
        double off = Math.hypot(ex, ez);
        if (off > l / 2) keep *= l / 2 / off;
        return new double[]{keep * ex, keep * ez};
    }

    /** Leads the way from node i to node o past a place that lies (ex, ez) aside of its middle. */
    private boolean bend(int i, int o, double ex, double ez) {
        double px = (nx[i] + nx[o]) / 2 + ex, pz = (nz[i] + nz[o]) / 2 + ez, py = (ny[i] + ny[o]) / 2;
        if (kind[i] == Kind.STREAM) {
            py = Math.max(ny[o], Math.min(ny[i], onBed(px, py, pz)));
            if (!(py == py) || plan.dissolves(px, py - 2 * CaveContacts.OVER, pz) >= CavePlan.SOLUBLE) return false;
        }
        if (!free(px, py, pz) || !through(nx[i], ny[i], nz[i], px, py, pz) || !through(px, py, pz, nx[o], ny[o], nz[o])) return false;
        int m = node(px, py, pz, kind[i], of[i], lift[i]);
        pool[m] = pool[i] == pool[i] ? pool[i] : pool[o];
        to[i] = m;
        to[m] = o;
        return true;
    }

    // ------------------------------------------------------------------
    // Caves that fall
    // ------------------------------------------------------------------

    /** For checks: without them. */
    boolean flat;

    /** Adds the caves that fall from high ground: past all there is already, down to the water. */
    private void falls() {
        if (flat) return;
        java.util.Map<Integer, List<Integer>> near = new java.util.HashMap<>();
        int before = nodes;
        for (int i = 0; i < before; i++) if (to[i] >= 0) near.computeIfAbsent(square(nx[i], nz[i]), q -> new ArrayList<>()).add(i);
        double[] across = across();
        CaveFalls f = new CaveFalls(plan, region, new double[]{-across[1], across[0], -across[3], across[2]}, new CaveFalls.Rock() {
            @Override
            public boolean soluble(double x, double y, double z) {
                return CaveSolver.this.soluble(x, y, z);
            }

            @Override
            public boolean under(double x, double y, double z) {
                int cx = (int) Math.floor(x / GRID) - x0, cz = (int) Math.floor(z / GRID) - z0;
                return cx >= 1 && cz >= 1 && cx < g - 1 && cz < g - 1 && y <= roof[cz * g + cx];
            }

            @Override
            public boolean fault(double x, double y, double z) {
                plan.dissolves(x, y, z);
                return plan.fault() < 8 * plan.mpb;
            }

            @Override
            public int joints(double x, double z) {
                int n = 0;
                for (int s = 0; s + 2 < joints.length; s += 3) {
                    double apart = 44 + 20 * s / 3.0, u = (x * joints[s] + z * joints[s + 1]) / apart;
                    if (Math.abs(u - Math.rint(u)) * apart < 9 && CavePlan.unit(seed + 131 * (long) Math.rint(u) + s) < 0.6) n++;
                }
                return n;
            }

            @Override
            public boolean taken(double x, double y, double z) {
                int c = square(x, z);
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++)
                        for (int n : near.getOrDefault(c + dz * g + dx, List.of()))
                            if (CaveFalls.near(nx[n], ny[n], nz[n], nx[to[n]], ny[to[n]], nz[to[n]], x, y, z)) return true;
                return false;
            }
        });
        f.find();
        for (CaveFalls.Place p : f.places) {
            boolean deep = p.by == CaveFalls.SUMP;
            int n = node(p.x, p.y, p.z, deep ? Kind.TUBE : p.by == CaveFalls.SHAFT ? Kind.SHAFT : p.by == CaveFalls.CRACK ? Kind.CLEFT : Kind.CANYON, 0, deep ? water : Double.NaN);
            if (p.small) side[n] = SMALL;
            if (p.half > 0) sizes.put(n, p);
            if (p.to < 0) out(n, End.SUMP, 0);
        }
        for (int i = 0; i < f.places.size(); i++) if (f.places.get(i).to >= 0) fallsTo(before + i, before + f.places.get(i).to);
        for (int s : f.sinks) marks.add(new Mark(End.SINK, 0, nx[before + s], ny[before + s], nz[before + s], before + s));
    }

    /** Leads a place on; what goes through rock that does not dissolve is narrow. */
    private void fallsTo(int a, int b) {
        if (kind[a] == Kind.SHAFT) to[a] = b;
        else join(a, b);
    }

    /** What {@link #side} says of a way in, round a shaft or winding down that is to be no larger than one can walk in. */
    private static final float SMALL = 0.01f;
    /** The places of caves that fall, which bring their sizes with them, by their nodes. */
    private final java.util.Map<Integer, CaveFalls.Place> sizes = new java.util.HashMap<>();

    /**
     * Passages wander: no bed and no joint is the same all the way, so a whole passage strays from the easiest line and comes back, over 50
     * to 200 blocks. What lies over each other strays alike. Ends, shafts and all that is fixed to the ground or to a neighbour stay.
     */
    private void wander() {
        boolean[] stays = new boolean[nodes];
        int[] last = new int[nodes], before = new int[nodes];   // the nodes from which one comes to a node, as a chain
        Arrays.fill(last, -1);
        Arrays.fill(before, -1);
        for (int i = 0; i < nodes; i++) {
            int o = to[i];
            boolean runs = kind[i] == Kind.TUBE || kind[i] == Kind.STREAM;
            stays[i] |= !runs || o < 0 || pool[i] == pool[i];   // (nor where water stands in a dip: it is as deep as the dip there)
            if (o < 0) continue;
            stays[o] |= !runs || kind[o] != kind[i];
            before[i] = last[o];
            last[o] = i;
        }
        for (Mark m : marks) if (m.next() >= 0) stays[m.next()] = true;
        // passages meet where places lie together: those move together or not at all, or a way round would come apart
        int[] same = new int[nodes];
        java.util.Map<List<Double>, Integer> at = new java.util.HashMap<>();
        for (int i = 0; i < nodes; i++) {
            Integer other = torn ? null : at.put(List.of(nx[i], ny[i], nz[i]), i);
            same[i] = other == null ? -1 : other;
        }
        boolean[] done = new boolean[nodes];
        for (int i = nodes - 1; i >= 0; i--) {   // (from the last of those that lie together, which leads to the others)
            if (done[i]) continue;
            boolean may = true;
            for (int a = i; a >= 0; a = same[a]) {
                done[a] = true;
                may &= !stays[a] && last[a] >= 0 && kind[a] == kind[i];
            }
            if (!may) continue;
            double dx = STRAY * noise(nx[i], nz[i], LONG, 1) + WAVER * noise(nx[i], nz[i], SHORT, 2), dz = STRAY * noise(nx[i], nz[i], LONG, 3) + WAVER * noise(nx[i], nz[i], SHORT, 4);
            for (double much = 1; much > 0.2; much /= 2) if (moved(i, nx[i] + much * dx, nz[i] + much * dz, same, last, before)) break;
        }
    }

    /** Moves the places that lie together with node i aside if they and all ways from and to them may be there. */
    private boolean moved(int i, double x, double z, int[] same, int[] last, int[] before) {
        double y = kind[i] == Kind.STREAM ? onBed(x, ny[i], z) : ny[i];
        if (!(y == y) || !free(x, y, z) || kind[i] == Kind.STREAM && plan.dissolves(x, y - 2 * CaveContacts.OVER, z) >= CavePlan.SOLUBLE) return false;
        for (int n = i; n >= 0; n = same[n]) {
            int o = to[n];
            if (kind[n] == Kind.STREAM && y < ny[o] || !through(x, y, z, nx[o], ny[o], nz[o])) return false;
            for (int a = last[n]; a >= 0; a = before[a]) if (kind[n] == Kind.STREAM && ny[a] < y || !through(nx[a], ny[a], nz[a], x, y, z)) return false;
        }
        for (int n = i; n >= 0; n = same[n]) {
            nx[n] = x;
            ny[n] = y;
            nz[n] = z;
        }
        return true;
    }

    /** Smooth noise from -1 to 1 with hills {@code size} blocks apart. */
    private double noise(double x, double z, double size, int which) {
        double u = x / size, v = z / size, a = Math.floor(u), b = Math.floor(v), s = u - a, t = v - b;
        s = s * s * s * (s * (6 * s - 15) + 10);
        t = t * t * t * (t * (6 * t - 15) + 10);
        double low = corner(a, b, which) * (1 - s) + corner(a + 1, b, which) * s, high = corner(a, b + 1, which) * (1 - s) + corner(a + 1, b + 1, which) * s;
        return low * (1 - t) + high * t;
    }

    private double corner(double a, double b, int which) {
        return 2 * CavePlan.unit(CavePlan.mix(seed + which * 0x632BE5ABL + (long) a * 0x1B873593L + (long) b * 0x2F0B4C47L)) - 1;
    }

    // ------------------------------------------------------------------
    // Sizes
    // ------------------------------------------------------------------

    private CaveNet finish(double[] tops) {
        for (int[] q : chokes) {
            int n = levels[q[0]].node[q[1]];
            if (n >= 0 && to[n] >= 0) marks.add(new Mark(End.CHOKE, q[0], nx[n], ny[n], nz[n], n));
        }
        // how many ends drain through each node
        int[] in = new int[nodes];
        for (int i = 0; i < nodes; i++) if (to[i] >= 0 && side[i] == 0) in[to[i]]++;
        int[] queue = new int[nodes];
        int n = 0;
        int blind = 0;   // (no water comes from side passages)
        for (int i = 0; i < nodes; i++) if (side[i] > 0) blind++;
        for (int i = 0; i < nodes; i++) if (in[i] == 0 && side[i] == 0) queue[n++] = i;
        int[] left = in.clone();
        for (int i = 0; i < n; i++) {
            int a = queue[i];
            flow[a] = Math.max(1, flow[a]);
            if (to[a] < 0) continue;
            flow[to[a]] += flow[a];
            if (--left[to[a]] == 0) queue[n++] = to[a];
        }
        if (n + blind < nodes) throw new IllegalStateException("water going round");

        List<Piece> pieces = new ArrayList<>();
        int[] piece = new int[nodes];
        Arrays.fill(piece, -1);
        int m = 0;
        for (int i = 0; i < nodes; i++) if (to[i] >= 0) piece[i] = m++;
        int[] next = new int[m];
        for (int i = 0; i < nodes; i++) {
            int b = to[i];
            if (b == Integer.MIN_VALUE) throw new IllegalStateException("a passage that ends in rock");
            if (b < 0) continue;
            next[piece[i]] = to[b] < 0 ? to[b] : piece[b];
            pieces.add(piece(i, b));
        }
        // rooms: where passages meet under a weak roof, and rarely elsewhere
        for (int i = 0; i < main; i++) {
            boolean stream = kind[i] == Kind.STREAM;
            if (kind[i] != Kind.TUBE && !stream || to[i] < 0) continue;
            double u = CavePlan.unit(seed + i * 0x369DEA0FL);
            if (u > (in[i] > 1 ? 0.22 : 0.025)) continue;
            double size = 5 + 8 * CavePlan.unit(seed + i * 0x369DEA0FL + 1) * Math.min(1, 0.4 + Math.sqrt(flow[i]) / 6);
            int cx = Math.max(0, Math.min(g - 1, (int) Math.floor(nx[i] / GRID) - x0)), cz = Math.max(0, Math.min(g - 1, (int) Math.floor(nz[i] / GRID) - z0));
            if (cx < 2 || cz < 2 || cx >= g - 2 || cz >= g - 2) continue;
            double up = Math.min(size * 0.55, roof[cz * g + cx] + 4 - ny[i]);
            if (up < 3 || !soluble(nx[i], ny[i] + up, nz[i])) continue;
            double y = stream ? ny[i] + 0.45 * up : ny[i];   // (what fell lies on the bed)
            pieces.add(new Piece(Kind.ROOM, of[i], nx[i], y, nz[i], nx[i], y, nz[i], size, up, 0, stream ? Double.NaN : tops[of[i]], pool[i]));
        }
        hall(pieces, tops);
        int[] all = Arrays.copyOf(next, pieces.size());
        for (int i = m; i < all.length; i++) all[i] = i;   // (a room is no way on)
        List<Mark> out = new ArrayList<>();
        for (Mark q : marks) out.add(new Mark(q.end(), q.level(), q.x(), q.y(), q.z(), q.next() < 0 ? -1 : to[q.next()] < 0 ? -1 : piece[q.next()]));
        return new CaveNet(water, tops, pieces, all, out);
    }

    /** One great hall in a region, where most water came through under a thick enough roof of sound rock; as in nature, not in every one. */
    private void hall(List<Piece> pieces, double[] tops) {
        if (CavePlan.unit(seed + 0x3A8F05C5L) > 0.3 + 0.7 * plan.amount) return;
        double size = 14 + 8 * CavePlan.unit(seed + 0x3A8F05C6L), up = 0.65 * size, most = 0;
        int at = -1;
        for (int i = 0; i < main; i++) {
            boolean stream = kind[i] == Kind.STREAM;
            if (to[i] < 0 || !stream && (kind[i] != Kind.TUBE || of[i] == 0) || pool[i] == pool[i]) continue;
            double much = Math.sqrt(flow[i]) * (0.5 + CavePlan.unit(seed + i * 0x369DEA0FL + 2));
            if (much <= most || !sound(nx[i], ny[i], nz[i], size, stream ? 1.45 * up : up)) continue;
            most = much;
            at = i;
        }
        if (at < 0) return;
        boolean stream = kind[at] == Kind.STREAM;
        double y = stream ? ny[at] + 0.45 * up : ny[at];
        pieces.add(new Piece(Kind.ROOM, of[at], nx[at], y, nz[at], nx[at], y, nz[at], size, up, 0, stream ? Double.NaN : tops[of[at]], Double.NaN));
    }

    /** Whether a room so wide and so high has its roof in rock that dissolves, with enough rock over it, away from the region's edge. */
    private boolean sound(double x, double y, double z, double wide, double up) {
        if (!soluble(x, y + up, z)) return false;
        for (int d = 0; d < 8; d++) {
            double a = d * Math.PI / 4, px = x + wide * StrictMath.cos(a), pz = z + wide * StrictMath.sin(a);
            int cx = (int) Math.floor(px / GRID) - x0, cz = (int) Math.floor(pz / GRID) - z0;
            if (cx < 1 || cz < 1 || cx >= g - 1 || cz >= g - 1 || roof[cz * g + cx] + 4 < y + up) return false;
            if (!soluble(x + 0.7 * (px - x), y + 0.6 * up, z + 0.7 * (pz - z))) return false;
        }
        return true;
    }

    /** How wide and high tubes and streams are against what their water makes of them: they got longer by straying and winding, and should take no more rock for it. Fitted. */
    private static final double SLIM = 0.945;

    private Piece piece(int a, int b) {
        long h = seed + a * 0x5DEECE66DL;
        double wide = 1.5 + 0.55 * Math.sqrt(flow[a]) + 0.8 * CavePlan.unit(h);
        Kind k = kind[a];
        double half, high, slot = 0;
        CaveFalls.Place falls = sizes.get(a);
        if (falls != null) return new Piece(k, of[a], nx[a], ny[a], nz[a], nx[b], ny[b], nz[b], falls.half, falls.high, 0, lift[a], pool[a]);
        if (side[a] > 0) {   // (as wide as one can walk, lower towards the end)
            half = 1.3 + 0.7 * CavePlan.unit(h) - 0.2 * side[a];
            high = 1.5 + 0.7 * CavePlan.unit(h + 1) - 0.3 * side[a];
            return new Piece(k, of[a], nx[a], ny[a], nz[a], nx[b], ny[b], nz[b], half, high, 0, lift[a], pool[a]);
        }
        switch (k) {
            case SHAFT -> {
                half = 1.5 + 1.2 * CavePlan.unit(h);
                high = half;
            }
            case CANYON -> {
                half = 1.1 + 0.8 * CavePlan.unit(h);
                high = 2.2 + 2.3 * CavePlan.unit(h + 1);
            }
            case CLEFT -> {
                half = 0.9;
                high = 1.6;
            }
            case MOUTH -> {
                half = Math.min(5, 2.2 + 0.35 * Math.sqrt(flow[a]) + CavePlan.unit(h));
                high = 2.6 + 1.6 * CavePlan.unit(h + 1);
            }
            case STREAM -> {
                half = slim * Math.min(6, wide + 0.3);
                high = slim * Math.min(4.5, 1.9 + 0.3 * Math.sqrt(flow[a]) + 0.8 * CavePlan.unit(h + 1));
            }
            case GATE -> {
                half = 1.8;
                high = 1.8;
            }
            default -> {
                half = slim * Math.min(5, wide);
                high = Math.min(slim * 3.6, half * (0.62 + 0.35 * CavePlan.unit(h + 1)));
                high = Math.max(1.5, high);
                // an older level: the stream went on cutting before it left
                if (of[a] > 0) slot = Math.max(0, 1.4 * Math.sqrt(flow[a]) * (CavePlan.unit(seed + of[a]) + 0.2) - 1);
                slot = Math.min(slot, 8);
            }
        }
        return new Piece(k, of[a], nx[a], ny[a], nz[a], nx[b], ny[b], nz[b], half, high, slot, lift[a], pool[a] == pool[a] ? pool[a] : pool[b]);
    }
}
