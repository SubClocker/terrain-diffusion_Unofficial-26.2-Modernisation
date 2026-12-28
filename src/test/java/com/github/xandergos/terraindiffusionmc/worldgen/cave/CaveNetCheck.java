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
            for (double mpb : new double[]{3.75, 1}) {
                PlantedLand land = new PlantedLand(2048, mpb, 0, look);
                CavePlan plan = new CavePlan(land, land, 4711);
                double t = cpu();
                CaveNet[] nets = new CaveNet[plan.regions()];
                for (int r = 0; r < nets.length; r++) nets[r] = plan.solve(r);
                double ms = (cpu() - t) / nets.length;
                String name = look + " at " + mpb + " m a block";
                List<String> bad = faults(plan, nets);
                say(bad.isEmpty(), name + ": " + (bad.isEmpty() ? "all rules hold" : bad.size() + " faults, first: " + bad.get(0)));
                System.out.printf("    %.0f ms of processor time a region%n", ms);
                for (int r = 0; r < nets.length; r++) System.out.println("    " + about(plan, nets[r], r));
                if (mpb == 3.75) {
                    same(land, nets, name);
                    PlantedLand far = new PlantedLand(2048, mpb, 1 << 24, look);
                    CavePlan there = new CavePlan(far, far, 4711);
                    long a = 0, b = 0;
                    for (int r = 0; r < nets.length; r++) {
                        a = a * 31 + sum(nets[r]);
                        b = b * 31 + sum(there.solve(r));
                    }
                    say(a == b, name + ": the same 16.8 million blocks out");
                }
                if (look == PlantedLand.Look.KARST && mpb == 3.75) planted(plan, nets);
            }
        whole(7680, 1);   // a cell of the river network in a metre world, and at one block a pixel
        whole(256, 30);
        System.out.println(failed == 0 ? "caves: all checks passed" : "caves: " + failed + " checks FAILED");
        if (failed > 0) System.exit(1);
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
            CavePlan plan = new CavePlan(land, land, 99);
            double first = cpu() - t;
            CaveNet[] nets = new CaveNet[plan.regions()];
            for (int r = 0; r < nets.length; r++) nets[r] = plan.solve(r);
            double done = cpu();
            List<String> bad = faults(plan, nets);
            int joined = 0, springs = 0, hollows = 0;
            for (CavePlan.Gate g : plan.gates) if (across(nets[g.from()], g) != null && across(nets[g.to()], g) != null) joined++;
            for (int h : plan.hops) {
                if (h == 0) springs++;
                if (h < 0) hollows++;
            }
            say(bad.isEmpty(), look + ", " + size + " blocks at " + mpb + " m: " + nets.length + " regions, " + springs + " with a spring, " + hollows + " without a way out, "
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
            CavePlan plan = new CavePlan(land, land, 4711);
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
            // 1. ends lead to outlets
            for (int i = 0; i < net.marks.size(); i++) {
                Mark m = net.marks.get(i);
                if (m.next() < 0) continue;
                int at = m.next(), steps = 0;
                while (at >= 0 && steps++ <= net.pieces.size()) at = net.next[at];
                if (at >= 0) bad.add(in + m.end() + " " + i + " goes round");
                else {
                    End e = net.marks.get(-1 - at).end();
                    if (e != End.SPRING && e != End.OLD_SPRING && e != End.HOLLOW && e != End.GATE) bad.add(in + m.end() + " " + i + " ends at a " + e);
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
                for (int k = 0; k <= 4 && p.kind() != Kind.CLEFT; k++) {
                    double t = k / 4.0, y = p.ay() + t * (p.by() - p.ay());
                    if (plan.dissolves(p.ax() + t * (p.bx() - p.ax()), y, p.az() + t * (p.bz() - p.az())) < CavePlan.SOLUBLE) {
                        bad.add(in + "piece " + i + " " + p.kind() + " in rock that does not dissolve, at part " + t + " of " + p);
                        break;
                    }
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
                if (g.drain()) bad.add("drain " + g + " open on one side only");
                continue;
            }
            if (a.half() != b.half() || a.high() != b.high()) bad.add("gate " + g + " is not the same from both sides");
            if (g.y() - a.high() < Math.max(nets[g.from()].water, nets[g.to()].water)) bad.add("gate " + g + " under water");
        }
        return bad;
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
                {"a gap", "does not reach the next"}, {"a drain shut on one side", "one side only"}, {"a way that ends in the rock", "ends at a"}};
        for (int w = 0; w < what.length; w++) {
            CavePlan.Gate gate = null;
            for (CavePlan.Gate q : plan.gates) if (across(good[q.from()], q) != null && across(good[q.to()], q) != null && (w != 7 || q.drain())) gate = q;
            CaveNet[] nets = good.clone();
            int r = gate.from(), i = 0;
            CaveNet n = nets[r];
            List<Piece> p = new ArrayList<>(n.pieces);
            List<Mark> marks = new ArrayList<>(n.marks);
            int[] next = n.next.clone();
            Kind k = w == 1 ? Kind.CANYON : Kind.TUBE;
            while (p.get(i).kind() != k || next[i] < 0 || p.get(next[i]).kind() != k) i++;
            if (w == 4 || w == 7) i = p.indexOf(across(n, gate));
            Piece q = p.get(i);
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
                case 7 -> p.set(i, new Piece(Kind.CANYON, q.level(), q.ax(), q.ay(), q.az(), q.bx(), q.by(), q.bz(), q.half(), q.high(), 0, q.lift()));
                default -> {
                    next[i] = -1 - marks.size();
                    marks.add(new Mark(End.CHOKE, q.level(), q.bx(), q.by(), q.bz(), -1));
                }
            }
            nets[r] = new CaveNet(n.water, n.levels, p, next, marks);
            String found = null;
            for (String f : faults(plan, nets)) if (found == null && f.contains(what[w][1])) found = f;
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

    static String about(CavePlan plan, CaveNet net, int r) {
        double[] len = new double[8];
        double all = 0;
        int[] kinds = new int[Kind.values().length], ends = new int[End.values().length];
        for (Piece p : net.pieces) {
            all += p.length();
            len[p.level()] += p.length();
            kinds[p.kind().ordinal()]++;
        }
        for (Mark m : net.marks) ends[m.end().ordinal()]++;
        long dry = 0, wet = 0;
        for (Map.Entry<Long, long[]> e : blocks(plan, net).entrySet()) {
            int y0 = (int) ((e.getKey() >> 40) - 4096) * 16;
            for (int i = 0; i < 64; i++) {
                int y = y0 + (i >> 2);
                if (y < net.water) wet += Long.bitCount(e.getValue()[i]);
                else dry += Long.bitCount(e.getValue()[i]);
            }
        }
        double chunks = plan.blocks * plan.blocks / 256.0;
        double crack = 0;
        for (Piece p : net.pieces) if (p.kind() == Kind.CLEFT) crack += p.length();
        StringBuilder s = new StringBuilder(String.format("region %d, water %.0f, hops %d: %d pieces, %.1f km (%.1f %% cracks), dry %.0f and wet %.0f blocks a chunk; levels", r, net.water, plan.hops[r], net.pieces.size(), all / 1000, 100 * crack / Math.max(1, all), dry / chunks, wet / chunks));
        for (int k = 0; k < net.levels.length; k++) s.append(String.format(" %.0f (%.1f km)", net.levels[k], len[k] / 1000));
        for (Kind k : Kind.values()) if (kinds[k.ordinal()] > 0) s.append(' ').append(kinds[k.ordinal()]).append(' ').append(k);
        s.append(';');
        for (End k : End.values()) if (ends[k.ordinal()] > 0) s.append(' ').append(ends[k.ordinal()]).append(' ').append(k);
        return s.toString();
    }
}
