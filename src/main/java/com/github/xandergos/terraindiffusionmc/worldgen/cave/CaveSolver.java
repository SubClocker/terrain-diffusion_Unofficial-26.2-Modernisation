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
 * water only falls. Speeds, chances and sizes are fitted by eye, not measured.
 */
final class CaveSolver {
    private static final int DEEP = CavePlan.DEEP, STEP = CavePlan.STEP;
    private static final int GRID = CavePlan.GRID, GENERATIONS = 4;
    /** How much quicker water goes through a passage than through sound limestone. */
    private static final double PASSAGE = 25;
    /** How slowly it goes through cracks in rock that does not dissolve, more quickly along a fault; and the least speed in rock that does. */
    private static final double CRACK = 0.003, ALONG_FAULT = 8, DISSOLVES = 0.05;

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
    private double[] nx = new double[512], ny = new double[512], nz = new double[512], lift = new double[512];
    private int[] to = new int[512], flow = new int[512], of = new int[512];
    private Kind[] kind = new Kind[512];
    private int nodes;
    private final List<Mark> marks = new ArrayList<>();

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
        this.seed = CavePlan.mix(plan.seed + 0x632BE59BD9B4E019L * (region + 1));
        this.mostLevels = 2 + (int) Math.round(4 * plan.amount);
        this.roof = plan.roofs(region);
        this.joints = plan.rock.joints(plan.ground.originX() + (x0 + g / 2) * GRID * plan.mpb, plan.ground.originZ() + (z0 + g / 2) * GRID * plan.mpb);
    }

    CaveNet solve() {
        if (plan.hops[region] < 0) return new CaveNet(Double.NaN, new double[0], List.of(), new int[0], List.of());
        double[] tops = heights();
        levels = new Level[tops.length];
        for (int k = 0; k < tops.length; k++) {
            levels[k] = new Level(tops[k]);
            speeds(levels[k], k);
            outlets(k);
        }
        for (int k = tops.length - 1; k >= 0; k--) passages(k);
        cutOpen();
        return finish(tops);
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
        out[0] = water;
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
    private static final double FALL = 0.4;
    private static final double[][] COMPASS = new double[16][];

    static {
        for (int d = 0; d < 16; d++) COMPASS[d] = new double[]{StrictMath.cos(d * Math.PI / 8), StrictMath.sin(d * Math.PI / 8)};
    }

    /** Where a level way out from (x, y, z) through soluble rock first meets the open air, at most {@code far} blocks away: {x, z}, or null. */
    private double[] hillside(double x, double y, double z, double far) {
        double[] best = null;
        double low = Math.max(1, water + 1);
        for (double[] d : COMPASS)
            for (double s = 2; s < far; s++) {
                double px = x + s * d[0], pz = z + s * d[1];
                if (px < x0 * GRID + 12 || pz < z0 * GRID + 12 || px > (x0 + g) * GRID - 12 || pz > (z0 + g) * GRID - 12) break;
                double top = plan.ground.top(px, pz);
                if (top <= y - 1) {
                    if (top >= low) {
                        far = s;
                        best = new double[]{px, pz};
                    }
                    break;
                }
                if (!soluble(px, y, pz) || !soluble(px, y - FALL, pz)) break;
            }
        return best;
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
            to = Arrays.copyOf(to, m);
            flow = Arrays.copyOf(flow, m);
            of = Arrays.copyOf(of, m);
            kind = Arrays.copyOf(kind, m);
        }
        nx[nodes] = x;
        ny[nodes] = y;
        nz[nodes] = z;
        this.lift[nodes] = lift;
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
                boolean sink = ground - y < 150 && column(x(cx), z(cz), y, ground - 1);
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
        int a = node(s[0], q.y(), s[1], Kind.GATE, 0, q.y()), b = node(q.x(), q.y(), q.z(), Kind.GATE, 0, q.y());
        lift[root] = q.y();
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
    // Sizes
    // ------------------------------------------------------------------

    private CaveNet finish(double[] tops) {
        for (int[] q : chokes) {
            int n = levels[q[0]].node[q[1]];
            if (n >= 0 && to[n] >= 0) marks.add(new Mark(End.CHOKE, q[0], nx[n], ny[n], nz[n], n));
        }
        // how many ends drain through each node
        int[] in = new int[nodes];
        for (int i = 0; i < nodes; i++) if (to[i] >= 0) in[to[i]]++;
        int[] queue = new int[nodes];
        int n = 0;
        for (int i = 0; i < nodes; i++) if (in[i] == 0) queue[n++] = i;
        int[] left = in.clone();
        for (int i = 0; i < n; i++) {
            int a = queue[i];
            flow[a] = Math.max(1, flow[a]);
            if (to[a] < 0) continue;
            flow[to[a]] += flow[a];
            if (--left[to[a]] == 0) queue[n++] = to[a];
        }
        if (n < nodes) throw new IllegalStateException("water going round");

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
        for (int i = 0; i < nodes; i++) {
            if (kind[i] != Kind.TUBE || to[i] < 0) continue;
            double u = CavePlan.unit(seed + i * 0x369DEA0FL);
            if (u > (in[i] > 1 ? 0.22 : 0.025)) continue;
            double size = 5 + 8 * CavePlan.unit(seed + i * 0x369DEA0FL + 1) * Math.min(1, 0.4 + Math.sqrt(flow[i]) / 6);
            int cx = Math.max(0, Math.min(g - 1, (int) Math.floor(nx[i] / GRID) - x0)), cz = Math.max(0, Math.min(g - 1, (int) Math.floor(nz[i] / GRID) - z0));
            if (cx < 2 || cz < 2 || cx >= g - 2 || cz >= g - 2) continue;
            double up = Math.min(size * 0.55, roof[cz * g + cx] + 4 - ny[i]);
            if (up < 3 || !soluble(nx[i], ny[i] + up, nz[i])) continue;
            pieces.add(new Piece(Kind.ROOM, of[i], nx[i], ny[i], nz[i], nx[i], ny[i], nz[i], size, up, 0, tops[of[i]]));
        }
        int[] all = Arrays.copyOf(next, pieces.size());
        for (int i = m; i < all.length; i++) all[i] = i;   // (a room is no way on)
        List<Mark> out = new ArrayList<>();
        for (Mark q : marks) out.add(new Mark(q.end(), q.level(), q.x(), q.y(), q.z(), q.next() < 0 ? -1 : to[q.next()] < 0 ? -1 : piece[q.next()]));
        return new CaveNet(water, tops, pieces, all, out);
    }

    private Piece piece(int a, int b) {
        long h = seed + a * 0x5DEECE66DL;
        double wide = 1.5 + 0.55 * Math.sqrt(flow[a]) + 0.8 * CavePlan.unit(h);
        Kind k = kind[a];
        double half, high, slot = 0;
        switch (k) {
            case SHAFT -> {
                half = 1.5 + 1.2 * CavePlan.unit(h);
                high = half;
            }
            case CANYON -> {
                half = 1.1 + 0.8 * CavePlan.unit(h);
                high = 2.2 + 2.5 * CavePlan.unit(h + 1);
            }
            case CLEFT -> {
                half = 0.9;
                high = 1.6;
            }
            case MOUTH -> {
                half = Math.min(5, 2.2 + 0.35 * Math.sqrt(flow[a]) + CavePlan.unit(h));
                high = 2.6 + 1.6 * CavePlan.unit(h + 1);
            }
            case GATE -> {
                half = 1.8;
                high = 1.8;
            }
            default -> {
                half = Math.min(5, wide);
                high = Math.min(3.6, half * (0.62 + 0.35 * CavePlan.unit(h + 1)));
                high = Math.max(1.5, high);
                // an older level: the stream went on cutting before it left
                if (of[a] > 0) slot = Math.max(0, 1.4 * Math.sqrt(flow[a]) * (CavePlan.unit(seed + of[a]) + 0.2) - 1);
                slot = Math.min(slot, 8);
            }
        }
        return new Piece(k, of[a], nx[a], ny[a], nz[a], nx[b], ny[b], nz[b], half, high, slot, lift[a]);
    }
}
