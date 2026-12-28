package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The networks of caves on planted land: every end leads to an outlet, water only falls except where it filled the passage,
 * passages keep to rock that dissolves, both sides of a gate agree, nothing else comes near the edge of a region, and neither
 * the order of making nor a place 20 million blocks out changes anything. Each rule is tried on a spoilt network as well.
 */
public final class CaveNetCheck {
    private static int failed;

    public static void main(String[] args) {
        march();
        for (PlantedLand.Look look : PlantedLand.Look.values())
            for (double mpb : new double[]{3.75, 1})
                for (double amount : new double[]{CavePlan.MANY, CavePlan.NATURE}) {
                    PlantedLand land = new PlantedLand(2048, mpb, 0, look);
                    CavePlan plan = new CavePlan(land, land, SEED, amount);
                    double t = cpu();
                    CaveNet[] nets = solve(plan);
                    double ms = (cpu() - t) / nets.length;
                    String name = look + " at " + mpb + " m a block, " + (amount == CavePlan.MANY ? "many" : "as in nature");
                    List<String> bad = faults(plan, nets);
                    say(bad.isEmpty(), name + ": " + (bad.isEmpty() ? "all rules hold" : bad.size() + " faults, first: " + bad.get(0)));
                    System.out.printf("    %.0f ms of processor time a region; ", ms);
                    System.out.println(about(plan, nets));
                    if (mpb == 3.75 && amount == CavePlan.MANY) {
                        same(land, nets, name);
                        PlantedLand far = new PlantedLand(2048, mpb, 20_000_000, look);
                        CaveNet[] there = solve(new CavePlan(far, far, SEED, amount));
                        boolean ok = true;
                        for (int r = 0; r < nets.length; r++) ok &= sum(nets[r]) == sum(there[r]);
                        say(ok, name + ": the same 20 million blocks out");
                    }
                    if (look == PlantedLand.Look.KARST && mpb == 3.75) {
                        planted(plan, nets);
                        rows(plan, nets[0]);
                    }
                }
        whole(7680, 1);   // a cell of the river network in a metre world, and at one block a pixel
        whole(256, 30);
        System.out.println(failed == 0 ? "caves: all checks passed" : "caves: " + failed + " checks FAILED");
        if (failed > 0) System.exit(1);
    }

    static final long SEED = 4711;

    static CaveNet[] solve(CavePlan plan) {
        CaveNet[] nets = new CaveNet[plan.regions()];
        for (int r = 0; r < nets.length; r++) nets[r] = plan.solve(r);
        return nets;
    }

    /** The list of rows a column of chunks has caves in misses none of them; without the pieces of one level it does. */
    private static void rows(CavePlan plan, CaveNet net) {
        int[] all = missing(plan, net, net);
        say(all[0] == 0 && all[1] > 300, "rows of sections with caves: " + all[0] + " of " + all[1] + " missing in the list, " + all[2] + " too many");
        List<Piece> some = new ArrayList<>();
        for (Piece p : net.pieces) if (p.level() != 1) some.add(p);
        int[] less = missing(plan, net, new CaveNet(net.water, net.levels, some, new int[some.size()], List.of()));
        say(less[0] > 0, "planted: a level left out of the list is found, " + less[0] + " rows");
    }

    /** Rows with open space that a list does not tell of, all of them, and those told of without any. */
    private static int[] missing(CavePlan plan, CaveNet net, CaveNet list) {
        Map<Long, java.util.BitSet> open = new HashMap<>();
        for (long key : blocks(plan, net).keySet()) open.computeIfAbsent(key & (1L << 40) - 1, q -> new java.util.BitSet()).set((int) (key >> 40));
        int[] out = new int[3];
        for (Map.Entry<Long, java.util.BitSet> e : open.entrySet()) {
            java.util.BitSet told = list.rows((e.getKey() & 0xFFFFF) * 16.0, (e.getKey() >> 20) * 16.0, -4096), lost = (java.util.BitSet) e.getValue().clone();
            lost.andNot(told);
            out[0] += lost.cardinality();
            out[1] += e.getValue().cardinality();
            told.andNot(e.getValue());
            out[2] += told.cardinality();
        }
        return out;
    }

    /** Fast marching: every cell's time fits its neighbours' by the equation itself, and with one speed everywhere it is distance. */
    private static void march() {
        int n = 41, h = 6;
        FastMarch m = new FastMarch(n, h, n, 16, 4);
        double[] v = new double[n * n * h];
        for (int c = 0; c < v.length; c++) v[c] = CavePlan.unit(c * 77L) < 0.25 ? 0 : Math.exp(3 * CavePlan.unit(c * 91L + 5));
        int start = m.index(20, h - 1, 20);
        v[start] = 1;
        m.run(v, start);
        double worst = residual(m, v, start);
        int reached = 0, ways = 0;
        for (int c = 0; c < v.length; c++) {
            if (Double.isInfinite(m.time[c])) continue;
            reached++;
            int at = c, steps = 0;
            while (at != start && at >= 0 && steps++ < 5000) at = m.back(at);
            if (at == start) ways++;
        }
        say(worst < 1e-9 && ways == reached, String.format("fast marching: %d cells reached in broken rock, largest error in the equation %.1e, %d ways lead back", reached, worst, ways));
        m.time[m.index(9, 2, 9)] *= 1.01;
        say(!(residual(m, v, start) < 1e-9), "planted: a time 1 % too long is found");
        java.util.Arrays.fill(v, 2);
        m.run(v, start);
        double off = 0;
        for (int z = 0; z < n; z++)
            for (int x = 0; x < n; x++) {
                double d = Math.hypot(x - 20, z - 20) * 16 / 2;
                if (d > 40) off = Math.max(off, Math.abs(m.time[m.index(x, h - 1, z)] / d - 1));
            }
        say(off < 0.2, String.format("fast marching: distance at one speed, at most %.0f %% off (first order, five cells and more from the start)", 100 * off));
    }

    private static double residual(FastMarch m, double[] v, int start) {
        double worst = 0;
        for (int c = 0; c < v.length; c++) {
            double t = m.time[c];
            if (c == start || Double.isInfinite(t)) continue;
            int x = c % m.nx, z = c / m.nx % m.nz, y = c / (m.nx * m.nz);
            double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
            int[][] by = {{1, 0, 0}, {0, 0, 1}, {0, 1, 0}};
            for (int a = 0; a < 3; a++)
                for (int s = -1; s <= 1; s += 2) {
                    int px = x + s * by[a][0], py = y + s * by[a][1], pz = z + s * by[a][2];
                    if (px >= 0 && py >= 0 && pz >= 0 && px < m.nx && py < m.ny && pz < m.nz) low[a] = Math.min(low[a], m.time[m.index(px, py, pz)]);
                }
            double sum = 0;
            for (int a = 0; a < 3; a++) sum += Math.pow(Math.max(0, t - low[a]) / (a == 2 ? m.hy : m.hx), 2);
            worst = Math.max(worst, Math.abs(Math.sqrt(sum) * v[c] - 1));
        }
        return worst;
    }

    private static double cpu() {
        return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() / 1e6;
    }

    private static void whole(int size, double mpb) {
        for (PlantedLand.Look look : PlantedLand.Look.values()) {
            PlantedLand land = new PlantedLand(size, mpb, 0, look);
            double t = cpu();
            CavePlan plan = new CavePlan(land, land, 99, CavePlan.MANY);
            double first = cpu() - t;
            CaveNet[] nets = solve(plan);
            double done = cpu();
            List<String> bad = faults(plan, nets);
            int joined = 0, springs = 0, hill = 0, none = 0;
            for (CavePlan.Gate g : plan.gates) if (across(nets[g.from()], g) != null && across(nets[g.to()], g) != null) joined++;
            for (int r = 0; r < nets.length; r++) {
                if (plan.onHill[r]) hill++;
                else if (plan.hops[r] == 0) springs++;
                if (plan.hops[r] < 0) none++;
            }
            say(bad.isEmpty(), look + ", " + size + " blocks at " + mpb + " m: " + nets.length + " regions, " + springs + " with a spring at water, " + hill + " with one on a hillside, " + none + " without caves, "
                    + joined + " of " + plan.gates.size() + " gates open from both sides" + (bad.isEmpty() ? "" : "; " + bad.size() + " faults, first: " + bad.get(0)));
            double solved = done - t - first;
            double[] km = {0, 0, 0};
            for (CaveNet net : nets)
                for (Piece p : net.pieces) {
                    km[0] += p.length() / 1000;
                    if (p.level() > 0) km[1] += p.length() / 1000;
                    if (p.kind() == Kind.CLEFT) km[2] += p.length() / 1000;
                }
            System.out.printf("    plan %.0f ms, %.0f ms a region (processor time); %.0f km of passage, %.0f %% of it above the water's level, %.1f %% cracks%n",
                    first, solved / nets.length, km[0], 100 * km[1] / km[0], 100 * km[2] / km[0]);
        }
    }

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    /** Three orders of making, each from a plan of its own. */
    private static void same(PlantedLand land, CaveNet[] nets, String name) {
        int n = nets.length;
        boolean ok = true;
        for (int o = 0; o < 3; o++) {
            CavePlan plan = new CavePlan(land, land, SEED, CavePlan.MANY);
            for (int i = 0; i < n; i++) {
                int r = o == 0 ? n - 1 - i : o == 1 ? (i * 5 + 2) % n : i ^ 1;
                ok &= sum(plan.solve(r)) == sum(nets[r]);
            }
        }
        say(ok, name + ": the same in three other orders");
    }

    static long sum(CaveNet net) {
        long h = Double.doubleToLongBits(net.water);
        for (Piece p : net.pieces)
            for (double d : new double[]{p.ax(), p.ay(), p.az(), p.bx(), p.by(), p.bz(), p.half(), p.high(), p.slot(), p.kind().ordinal()})
                h = CavePlan.mix(h * 31 + Double.doubleToLongBits(d));
        return h;
    }

    // ------------------------------------------------------------------

    static List<String> faults(CavePlan plan, CaveNet[] nets) {
        List<String> bad = new ArrayList<>();
        for (int r = 0; r < nets.length; r++) {
            CaveNet net = nets[r];
            String in = "region " + r + ": ";
            if (plan.hops[r] < 0 && !net.pieces.isEmpty()) bad.add(in + "caves without a way out for their water");
            if (plan.hops[r] >= 0 && !reaches(plan, nets, r)) bad.add(in + "its water never gets to a spring");
            // 1. ends lead to outlets
            for (int i = 0; i < net.marks.size(); i++) {
                Mark m = net.marks.get(i);
                if (m.next() < 0) {
                    if (m.end() != End.SPRING && m.end() != End.OLD_SPRING && m.end() != End.GATE) bad.add(in + m.end() + " " + i + " ends at a " + m.end());
                    continue;
                }
                int at = m.next(), steps = 0;
                while (at >= 0 && steps++ <= net.pieces.size()) at = net.next[at];
                if (at >= 0) bad.add(in + m.end() + " " + i + " goes round");
                else {
                    End e = net.marks.get(-1 - at).end();
                    if (e != End.SPRING && e != End.OLD_SPRING && e != End.GATE) bad.add(in + m.end() + " " + i + " ends at a " + e);
                }
            }
            for (int i = 0; i < net.pieces.size(); i++) {
                Piece p = net.pieces.get(i);
                if (p.kind() == Kind.ROOM) continue;
                int o = net.next[i];
                // each piece goes on where the last one ended
                if (o >= 0) {
                    Piece q = net.pieces.get(o);
                    if (Math.abs(q.ax() - p.bx()) + Math.abs(q.ay() - p.by()) + Math.abs(q.az() - p.bz()) > 1e-9) bad.add(in + "piece " + i + " does not reach the next");
                }
                // 2. water only falls, or stood that high
                if (p.by() > p.ay() + 1e-9 && !(Math.max(p.ay(), p.by()) <= p.lift() + 1e-9)) bad.add(in + "piece " + i + " " + p.kind() + " climbs from " + p.ay() + " to " + p.by() + ", water stood to " + p.lift());
                // 3. only through rock that dissolves, but for cracks
                for (int k = 0; k <= (p.kind() == Kind.MOUTH ? 2 : 4) && p.kind() != Kind.CLEFT; k++) {
                    double t = k / 4.0, y = p.ay() + t * (p.by() - p.ay());
                    if (plan.dissolves(p.ax() + t * (p.bx() - p.ax()), y, p.az() + t * (p.bz() - p.az())) < CavePlan.SOLUBLE) {
                        bad.add(in + "piece " + i + " " + p.kind() + " in rock that does not dissolve, at part " + t + " of " + p);
                        break;
                    }
                }
                // 3 b. a mouth has open air over ground, not water, before it
                if (p.kind() == Kind.MOUTH) {
                    boolean out = outward(net.marks, net.next[i]);
                    double top = plan.ground.top(out ? p.bx() : p.ax(), out ? p.bz() : p.az()), y = out ? p.by() : p.ay();
                    if (top > y || top < net.water + 1) bad.add(in + "mouth " + i + " at height " + y + " with the ground at " + top + " before it");
                }
                // 4. away from the region's edge, but for gates
                double[] b = CaveShape.box(p);
                int x0 = r % plan.n * plan.blocks, z0 = r / plan.n * plan.blocks;
                if (p.kind() != Kind.GATE && (b[0] < x0 + 6 || b[2] < z0 + 6 || b[3] > x0 + plan.blocks - 6 || b[5] > z0 + plan.blocks - 6))
                    bad.add(in + "piece " + i + " " + p.kind() + " at the edge of the region");
            }
        }
        // 5. gates, and that water going through one comes nearer to a spring
        for (CavePlan.Gate g : plan.gates) {
            if (g.drain() && plan.hops[g.to()] != plan.hops[g.from()] - 1) bad.add("drain " + g + " leads away from the spring");
            Piece a = across(nets[g.from()], g), b = across(nets[g.to()], g);
            if (a == null && b == null) continue;
            if (a == null || b == null) {
                bad.add((g.drain() ? "drain " : "link ") + g + " open on one side only");
                continue;
            }
            if (a.half() != b.half() || a.high() != b.high()) bad.add("gate " + g + " is not the same from both sides");
            if (g.y() - a.high() < Math.max(nets[g.from()].water, nets[g.to()].water)) bad.add("gate " + g + " under water");
        }
        return bad;
    }

    /** Whether the water of a region's lowest level comes to a spring, through as many gates as it takes. */
    private static boolean reaches(CavePlan plan, CaveNet[] nets, int r) {
        for (int steps = 0; steps <= nets.length; steps++) {
            Mark out = null;
            for (Mark m : nets[r].marks) if (m.next() < 0 && m.level() == 0) out = m;
            if (out == null) return false;
            if (out.end() == End.SPRING) return true;
            // in at the same gate on the other side, and on to where that water comes out
            int from = r;
            Mark in = null;
            for (int o = 0; o < nets.length && in == null; o++) {
                if (o == from) continue;
                for (Mark m : nets[o].marks) if (m.next() >= 0 && m.end() == End.GATE && m.x() == out.x() && m.y() == out.y() && m.z() == out.z()) in = m;
                if (in != null) r = o;
            }
            if (in == null) return false;
            int at = in.next(), n = 0;
            while (at >= 0 && n++ <= nets[r].pieces.size()) at = nets[r].next[at];
            if (at >= 0) return false;
            if (nets[r].marks.get(-1 - at).end() == End.OLD_SPRING) return true;
        }
        return false;
    }

    /** Whether a mouth leads out: to an old spring, not from the open air to a passage or to the spring under it. */
    private static boolean outward(List<Mark> marks, int next) {
        return next < 0 && marks.get(-1 - next).end() == End.OLD_SPRING;
    }

    private static Piece across(CaveNet net, CavePlan.Gate g) {
        for (Piece p : net.pieces)
            if (p.kind() == Kind.GATE && (p.ax() == g.x() && p.az() == g.z() && p.ay() == g.y() || p.bx() == g.x() && p.bz() == g.z() && p.by() == g.y())) return p;
        return null;
    }

    /** Spoils a good network in one way after the other: every one must be found, and by the rule it breaks. */
    private static void planted(CavePlan plan, CaveNet[] good) {
        String[][] what = {{"a passage that goes round", "goes round"}, {"a fall that climbs", "climbs"}, {"a passage raised over its water", "climbs"},
                {"a passage in shale", "does not dissolve"}, {"a gate wider on one side", "not the same from both"}, {"a passage across the edge", "at the edge"},
                {"a gap", "does not reach the next"}, {"a drain shut on one side", "one side only"}, {"a way that ends in the rock", "ends at a"}, {"a link shut on one side", "link Gate"},
                {"a region whose water goes nowhere", "never gets to a spring"}, {"a mouth that stays in the hill", "before it"}, {"caves where there is no way out", "without a way out"}};
        for (int w = 0; w < what.length; w++) {
            CavePlan.Gate gate = null;
            for (CavePlan.Gate q : plan.gates) if (across(good[q.from()], q) != null && (w != 7 || q.drain()) && (w != 9 || !q.drain())) gate = q;
            CaveNet[] nets = good.clone();
            int r = gate.from(), i = 0;
            if (w == 11) for (r = 0; good[r].pieces.stream().noneMatch(m -> m.kind() == Kind.MOUTH); ) r++;
            CaveNet n = nets[r];
            List<Piece> p = new ArrayList<>(n.pieces);
            List<Mark> marks = new ArrayList<>(n.marks);
            int[] next = n.next.clone();
            Kind k = w == 1 ? Kind.CANYON : Kind.TUBE;
            while (p.get(i).kind() != k || next[i] < 0 || p.get(next[i]).kind() != k) i++;
            if (w == 11) for (i = 0; p.get(i).kind() != Kind.MOUTH; ) i++;
            if (w == 4 || w == 7 || w == 9) i = p.indexOf(across(n, gate));
            Piece q = p.get(i);
            int hops = plan.hops[r];
            switch (w) {
                case 0 -> next[next[i]] = i;
                case 1 -> shift(p, q, 0, q.ay() - q.by() + 0.5, 0);
                case 2 -> shift(p, q, 0, q.lift() - q.by() + 3, 0);
                case 3 -> {
                    double d = 0;
                    while (plan.dissolves(q.bx(), q.by() - d, q.bz()) >= CavePlan.SOLUBLE) d += 2;
                    shift(p, q, 0, -d, 0);
                }
                case 4 -> p.set(i, new Piece(q.kind(), q.level(), q.ax(), q.ay(), q.az(), q.bx(), q.by(), q.bz(), q.half() + 0.1, q.high(), 0, q.lift()));
                case 5 -> shift(p, q, r % plan.n * plan.blocks + 1 - q.bx(), 0, 0);
                case 6 -> p.set(i, new Piece(q.kind(), q.level(), q.ax(), q.ay(), q.az(), q.bx(), q.by(), q.bz() + 1, q.half(), q.high(), q.slot(), q.lift()));
                case 7, 9 -> p.set(i, new Piece(Kind.CANYON, q.level(), q.ax(), q.ay(), q.az(), q.bx(), q.by(), q.bz(), q.half(), q.high(), 0, q.lift()));
                case 10 -> {
                    for (int m = 0; m < marks.size(); m++) {
                        Mark o = marks.get(m);
                        if (o.next() < 0 && o.level() == 0) marks.set(m, new Mark(End.GATE, 0, o.x(), o.y() + 0.5, o.z(), -1));
                    }
                }
                case 11 -> {
                    boolean out = outward(marks, next[i]);   // (its outer end is moved next to the inner one)
                    p.set(i, out ? new Piece(q.kind(), q.level(), q.ax(), q.ay(), q.az(), q.ax() + 1, q.by(), q.az(), q.half(), q.high(), 0, q.lift())
                            : new Piece(q.kind(), q.level(), q.bx() + 1, q.ay(), q.bz(), q.bx(), q.by(), q.bz(), q.half(), q.high(), 0, q.lift()));
                }
                case 12 -> plan.hops[r] = -1;
                default -> {
                    next[i] = -1 - marks.size();
                    marks.add(new Mark(End.CHOKE, q.level(), q.bx(), q.by(), q.bz(), -1));
                }
            }
            nets[r] = new CaveNet(n.water, n.levels, p, next, marks);
            String found = null;
            for (String f : faults(plan, nets)) if (found == null && f.contains(what[w][1])) found = f;
            plan.hops[r] = hops;
            say(found != null, "planted: " + what[w][0] + (found == null ? " was NOT found" : ", found: " + found.split(", water|, at part|\\[")[0]));
        }
    }

    /** Moves the end of a piece and all that meets there. */
    private static void shift(List<Piece> all, Piece q, double dx, double dy, double dz) {
        for (int i = 0; i < all.size(); i++) {
            Piece p = all.get(i);
            boolean a = p.ax() == q.bx() && p.ay() == q.by() && p.az() == q.bz(), b = p.bx() == q.bx() && p.by() == q.by() && p.bz() == q.bz();
            if (!a && !b) continue;
            all.set(i, new Piece(p.kind(), p.level(), p.ax() + (a ? dx : 0), p.ay() + (a ? dy : 0), p.az() + (a ? dz : 0),
                    p.bx() + (b ? dx : 0), p.by() + (b ? dy : 0), p.bz() + (b ? dz : 0), p.half(), p.high(), p.slot(), p.lift()));
        }
    }

    // ------------------------------------------------------------------

    /** Open blocks of a network: section (packed) to its 4096 blocks. Nearer than 12 blocks to the ground only what leads to it. */
    static Map<Long, long[]> blocks(CavePlan plan, CaveNet net) {
        Map<Long, long[]> out = new HashMap<>();
        for (Piece p : net.pieces) {
            double[] b = CaveShape.box(p);
            for (int x = (int) Math.floor(b[0]); x <= b[3]; x++)
                for (int z = (int) Math.floor(b[2]); z <= b[5]; z++) {
                    double top = plan.ground.top(x + 0.5, z + 0.5) - (p.kind() == Kind.SHAFT || p.kind() == Kind.CANYON ? 0 : CavePlan.ROOF);
                    for (int y = (int) Math.floor(b[1]); y <= Math.min(b[4], top - 1); y++) {
                        if (!CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5)) continue;
                        long key = ((long) (y >> 4) + 4096) << 40 | (long) (z >> 4) << 20 | x >> 4;
                        int i = (y & 15) << 8 | (z & 15) << 4 | x & 15;
                        out.computeIfAbsent(key, q -> new long[64])[i >> 6] |= 1L << i;
                    }
                }
        }
        return out;
    }

    /** Means over the regions of a plan. */
    static String about(CavePlan plan, CaveNet[] nets) {
        double[] km = new double[3];
        long dry = 0, wet = 0;
        int[] ends = new int[End.values().length];
        int empty = 0, hill = 0;
        for (int r = 0; r < nets.length; r++) {
            CaveNet net = nets[r];
            if (net.pieces.isEmpty()) empty++;
            if (plan.onHill[r]) hill++;
            for (Piece p : net.pieces) {
                km[0] += p.length() / 1000;
                if (p.level() > 0) km[1] += p.length() / 1000;
                if (p.kind() == Kind.CLEFT) km[2] += p.length() / 1000;
            }
            for (Mark m : net.marks) ends[m.end().ordinal()]++;
            for (Map.Entry<Long, long[]> e : blocks(plan, net).entrySet()) {
                int y0 = (int) ((e.getKey() >> 40) - 4096) * 16;
                for (int i = 0; i < 64; i++) {
                    if (y0 + (i >> 2) < net.water) wet += Long.bitCount(e.getValue()[i]);
                    else dry += Long.bitCount(e.getValue()[i]);
                }
            }
        }
        double chunks = nets.length * plan.blocks * plan.blocks / 256.0, area = nets.length * plan.blocks * plan.blocks / 1e6, n = nets.length;
        return String.format("%.0f dry and %.0f wet blocks a chunk; %.1f km of passage per million square blocks, %.0f %% above the water, %.1f %% cracks; "
                        + "a region has %.1f open shafts, %.1f old springs and %.1f other mouths; %d of %d springs on a hillside, %d regions without caves",
                dry / chunks, wet / chunks, km[0] / area, 100 * km[1] / km[0], 100 * km[2] / km[0], ends[End.SINK.ordinal()] / n, ends[End.OLD_SPRING.ordinal()] / n,
                ends[End.MOUTH.ordinal()] / n, hill, nets.length, empty);
    }
}
