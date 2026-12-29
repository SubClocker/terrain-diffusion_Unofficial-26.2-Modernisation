package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Clefts in hard rock that does not dissolve, such as granite, sandstone and lava: where one of its large steep joints runs into
 * a steep hillside, the blocks on both sides have moved apart. The cleft follows the joint, bends with it and goes on in the crack
 * one sees in the wall outside, tall and wide enough to walk in at the mouth, lower and narrower inside. Here and there it
 * crosses a joint of the other set, which is then open for a few blocks, or ends in a small weathered room.
 *
 * <p>In nature most such joints are shut, or open for a hand's breadth. How many are made here is a choice, not a finding.
 */
final class CaveClefts {
    /** Level of all their pieces: they belong to no water. */
    static final int LEVEL = CaveNet.CLEFTS;
    /** Blocks between the places where one is looked for, and that all of them keep from the edge of a region. */
    private static final int EVERY = 96, EDGE = 28;
    /** Blocks above the foot of the wall: the finished ground may lie a little higher than the plan's. */
    private static final int SILL = 3;
    /** Blocks inside the hill, shortest and longest; furthest way to the first roof; nearest two mouths. */
    private static final int SHORT = 14, LONG = 62, OUTER = 34, APART = 40;
    /** Rise of the hillside (blocks per block) about a place that is looked at, and the least rise (blocks) over the 12 at the mouth. */
    private static final double STEEP = 0.4, WALL = 7;
    /** Resistance to weathering from which on a joint stays open. */
    static final float HARD = 0.3f;

    private final CavePlan plan;
    /** Blocks from node to node along a joint: they swing to and fro over some 95 m. */
    private final int step;
    private final double x0, z0;
    private final CaveRock.Point point = new CaveRock.Point();
    private final CaveRock.Joint joint = new CaveRock.Joint();
    private final List<Piece> pieces = new ArrayList<>();
    private final List<Integer> next = new ArrayList<>();
    private final List<Mark> marks;

    /** For checks: a rule left out. 0 none, 1 follows the joint, 2 keeps from the edge of the region, 3 asks what the rock is. */
    static int without;
    /** For checks and tools: places looked at that were near an edge, too gentle, in soft rock, without a joint into the hill, without a wall, beside another cleft, too short, made. */
    private final int[] why;

    private CaveClefts(CavePlan plan, int region, CaveNet net, int[] why) {
        this.plan = plan;
        this.why = why;
        step = plan.mpb > 2 ? 2 : 4;
        x0 = region % plan.n * plan.blocks;
        z0 = region / plan.n * plan.blocks;
        pieces.addAll(net.pieces);
        for (int i : net.next) next.add(i);
        marks = new ArrayList<>(net.marks);
    }

    /** A region's passages and its clefts. */
    static CaveNet with(CavePlan plan, int region, CaveNet net) {
        return with(plan, region, net, new int[8]);
    }

    /** @param why gets added how many places were looked at, and what became of them */
    static CaveNet with(CavePlan plan, int region, CaveNet net, int[] why) {
        CaveClefts c = new CaveClefts(plan, region, net, why);
        int m = Math.max(1, plan.blocks / EVERY), before = net.pieces.size();
        long seed = plan.seed(region) ^ 0x5C1EF7A3B2D49E61L;
        for (int j = 0; j < m; j++)
            for (int i = 0; i < m; i++) {
                long h = CavePlan.mix(seed + 0x632BE59BD9B4E019L * (j * m + i));
                if (CavePlan.unit(h) > plan.amount) continue;
                c.look(c.x0 + (i + CavePlan.unit(h + 1)) * plan.blocks / m, c.z0 + (j + CavePlan.unit(h + 2)) * plan.blocks / m, h);
            }
        return c.pieces.size() == before ? net : new CaveNet(net.water, net.levels, c.pieces, c.next.stream().mapToInt(k -> k).toArray(), c.marks);
    }

    private double top(double x, double z) {
        return plan.ground.top(x, z);
    }

    /** Whether a place lies far enough from the edge of the region: no cleft ever goes over it. */
    private boolean inside(double x, double z) {
        return without == 2 || x > x0 + EDGE && z > z0 + EDGE && x < x0 + plan.blocks - EDGE && z < z0 + plan.blocks - EDGE;
    }

    private boolean hard(double x, double y, double z) {
        if (without == 3) return true;
        plan.rock.at(plan.ground.originX() + x * plan.mpb, y * plan.mpb, plan.ground.originZ() + z * plan.mpb, point);
        return point.hard >= HARD && point.dissolves < CavePlan.SOLUBLE;
    }

    private boolean joint(double x, double z, int set) {
        return plan.rock.joint(plan.ground.originX() + x * plan.mpb, plan.ground.originZ() + z * plan.mpb, set, joint);
    }

    /** Makes a cleft in the hillside about a place, if one of its joints runs into it. */
    private void look(double x, double z, long h) {
        if (!inside(x, z)) {
            why[0]++;
            return;
        }
        double gx = (top(x + 12, z) - top(x - 12, z)) / 24, gz = (top(x, z + 12) - top(x, z - 12)) / 24, g = Math.sqrt(gx * gx + gz * gz);
        if (g < STEEP) why[1]++;
        else if (!hard(x, top(x, z) - 8, z)) why[2]++;
        else open(x, z, gx, gz, g, h);
    }

    private void open(double x, double z, double gx, double gz, double g, long h) {
        int set = -1;
        double most = 0.55;
        for (int k = 0; k < 2; k++) {
            if (!joint(x, z, k)) continue;
            double into = Math.abs(joint.nx * gz - joint.nz * gx) / g;
            if (into <= most) continue;
            most = into;
            set = k;
        }
        if (set < 0) {
            why[3]++;
            return;
        }
        joint(x, z, set);
        double[] at = {x + joint.distance / plan.mpb * joint.nx, z + joint.distance / plan.mpb * joint.nz};
        double tx = -joint.nz, tz = joint.nx, up = tx * gx + tz * gz < 0 ? -1 : 1;
        int number = joint.number;
        List<double[]> line = follow(at, -up * tx, -up * tz, set, number, OUTER + 12);
        Collections.reverse(line);
        line.add(at);
        line.addAll(follow(at, up * tx, up * tz, set, number, LONG + OUTER));

        // the mouth is where the ground rises fastest along the joint
        int mouth = -1;
        double best = WALL;
        for (int k = 0; k + 12 / step < line.size(); k++) {
            double rise = top(line.get(k + 12 / step)[0], line.get(k + 12 / step)[1]) - top(line.get(k)[0], line.get(k)[1]);
            if (rise < best) continue;
            best = rise;
            mouth = k;
        }
        if (mouth < 0) {
            why[4]++;
            return;
        }
        double[] out = line.get(mouth);
        for (Mark m : marks) if (m.end() == End.CLEFT && (m.x() - out[0]) * (m.x() - out[0]) + (m.z() - out[1]) * (m.z() - out[1]) < APART * APART) {
            why[5]++;
            return;
        }
        double floor = top(out[0], out[1]) + SILL + 1.2, rise = 0.16 * CavePlan.unit(h + 3), half = 1.1 + 0.5 * CavePlan.unit(h + 4);
        // (as high as the hill has a roof for soon)
        double high = Math.max(1.6, Math.min(2.8 + 3.4 * CavePlan.unit(h + 5), (best - 3.8) / 2));
        // as far as rock of this kind and a roof reach
        int first = -1, last = mouth;
        double u = CavePlan.unit(h + 6), longest = SHORT + (LONG - SHORT) * u * Math.sqrt(u);
        for (int k = mouth + 1; k < line.size(); k++) {
            double[] q = line.get(k);
            double y = floor + rise * step * (k - mouth);
            boolean roof = roofed(q, y + 2 * high);
            if (first < 0 && !roof && (k - mouth) * step <= OUTER) continue;
            if (!roof || first >= 0 && (k - first) * step > longest || !hard(q[0], y, q[1])) break;
            if (first < 0) first = k;
            last = k;
        }
        if (first < 0 || (last - first) * step < SHORT) {
            why[6]++;
            return;
        }
        why[7]++;

        // (up the slope from its foot, to where the floor comes out)
        double[] b = place(line, mouth, mouth, floor, rise);
        int from = mouth;
        for (int t = 0; t < 10 * (first - mouth) && top(b[0], b[2]) + 1.2 < floor; t++) {
            from = mouth + t / 10;
            double[] p = line.get(from), q = line.get(from + 1);
            b[0] = p[0] + t % 10 / 10.0 * (q[0] - p[0]);
            b[2] = p[1] + t % 10 / 10.0 * (q[1] - p[1]);
        }
        int mark = marks.size(), in = Math.min(last, from + 1 + 8 / step);
        double[] a = place(line, in, mouth, floor, rise);
        // (an arch where the inner ones have upright walls)
        add(new Piece(Kind.MOUTH, LEVEL, a[0], a[1], a[2], b[0], b[1], b[2], half + 0.3, 2 * high - 1.2, 0, Double.NaN), -1 - mark);
        marks.add(new Mark(End.CLEFT, LEVEL, b[0], b[1], b[2], -1));
        int[] of = new int[line.size()];
        for (int k = in; k < last; k += 2) {
            int to = Math.min(k + 2, last);
            double t = Math.max(0, to - first) / (double) (last - first);
            double[] q = place(line, to, mouth, floor, rise), p = place(line, k, mouth, floor, rise);
            of[k] = of[to] = pieces.size();
            add(new Piece(Kind.CLEFT, LEVEL, q[0], q[1], q[2], p[0], p[1], p[2], half + (0.9 - half) * t, high + (1.6 - high) * t, 0, Double.NaN), pieces.size() - 1);
        }
        aside(line, first, last, mouth, floor, rise, half, high, 1 - set, of, h);
        double size = 3 + 2 * CavePlan.unit(h + 8), roomy = 0.8 * size;
        double[] end = place(line, last, mouth, floor, rise);
        if (CavePlan.unit(h + 7) < 0.25 && roofed(new double[]{end[0], end[2]}, end[1] + roomy) && roofed(new double[]{end[0] + size, end[2]}, end[1] + roomy) && roofed(new double[]{end[0] - size, end[2]}, end[1] + roomy)
                && roofed(new double[]{end[0], end[2] + size}, end[1] + roomy) && roofed(new double[]{end[0], end[2] - size}, end[1] + roomy))
            add(new Piece(Kind.ROOM, LEVEL, end[0], end[1], end[2], end[0], end[1], end[2], size, roomy, 0, Double.NaN), pieces.size());
    }

    /** Where the cleft crosses a joint of the other set that one is open for a few blocks too. */
    private void aside(List<double[]> line, int first, int last, int mouth, double floor, double rise, double half, double high, int set, int[] of, long h) {
        int from = first + 1 + (int) (CavePlan.unit(h + 9) * (last - first) / 2);
        for (int k = from; k < last; k++) {
            double[] q = line.get(k);
            if (of[k] == 0 || !joint(q[0], q[1], set) || Math.abs(joint.distance) > 0.7 * step * plan.mpb) continue;
            double t = (k - first) / (double) (last - first), wide = Math.max(0.9, 0.9 * (half + (0.9 - half) * t)), tall = Math.max(1.6, 0.8 * (high + (1.6 - high) * t));
            double tx = -joint.nz, tz = joint.nx;
            int number = joint.number;
            double[] at = {q[0] + joint.distance / plan.mpb * joint.nx, q[1] + joint.distance / plan.mpb * joint.nz};
            for (int side = -1; side <= 1; side += 2) {
                List<double[]> way = follow(at, side * tx, side * tz, set, number, 8 + (int) (16 * CavePlan.unit(h + 11 + side)));
                double[] last_ = place(line, k, mouth, floor, rise);
                int to = of[k];
                for (int i = 1; i < way.size(); i += 2) {
                    double[] p = way.get(i);
                    double y = floor + rise * step * (k - mouth) + 0.1 * step * i;
                    if (!roofed(p, y + 2 * tall) || !hard(p[0], y, p[1])) break;
                    int me = pieces.size();
                    add(new Piece(Kind.CLEFT, LEVEL, p[0], y, p[1], last_[0], last_[1], last_[2], wide, tall, 0, Double.NaN), to);
                    last_ = new double[]{p[0], y, p[1]};
                    to = me;
                }
            }
            return;
        }
    }

    private void add(Piece p, int next) {
        pieces.add(p);
        this.next.add(next);
    }

    private double[] place(List<double[]> line, int k, int mouth, double floor, double rise) {
        double[] q = line.get(k);
        return new double[]{q[0], floor + rise * step * (k - mouth), q[1]};
    }

    /** Whether enough ground lies over a height, for a few blocks round a place. */
    private boolean roofed(double[] q, double y) {
        double least = Double.POSITIVE_INFINITY;
        for (int d = 0; d < 5; d++) least = Math.min(least, plan.cover(q[0] + (d == 1 ? 4 : d == 2 ? -4 : 0), q[1] + (d == 3 ? 4 : d == 4 ? -4 : 0)));
        return least >= y + CavePlan.ROOF + 2;
    }

    /** Places along a joint from one on it, without that one: as long as it is the same joint and does not turn sharply. */
    private List<double[]> follow(double[] at, double tx, double tz, int set, int number, int far) {
        List<double[]> out = new ArrayList<>();
        double x = at[0], z = at[1];
        for (int s = step; s <= far; s += step) {
            x += step * tx;
            z += step * tz;
            if (!inside(x, z)) break;
            if (without != 1) {
                if (!joint(x, z, set) || joint.number != number || Math.abs(joint.distance) > 0.8 * step * plan.mpb) break;
                x += joint.distance / plan.mpb * joint.nx;
                z += joint.distance / plan.mpb * joint.nz;
                double ux = -joint.nz, uz = joint.nx, cos = ux * tx + uz * tz;
                if (Math.abs(cos) < 0.8) break;
                tx = cos < 0 ? -ux : ux;
                tz = cos < 0 ? -uz : uz;
            }
            out.add(new double[]{x, z});
        }
        return out;
    }
}
