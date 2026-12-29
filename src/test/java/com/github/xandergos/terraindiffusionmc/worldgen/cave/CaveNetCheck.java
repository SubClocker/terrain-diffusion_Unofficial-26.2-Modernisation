package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.Arrays;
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

    /** With any argument only the whole cells. */
    public static void main(String[] args) {
        if (args.length == 0) march();
        depths();
        if (args.length == 0) lands(PlantedLand.Look.values(), new double[]{3.75, 1}, new double[]{CavePlan.MANY, CavePlan.NATURE});
        whole(7680, 1);   // a cell of the river network in a metre world, and at one block a pixel
        whole(256, 30);
        System.out.println(failed == 0 ? "caves: all checks passed" : "caves: " + failed + " checks FAILED");
        if (failed > 0) System.exit(1);
    }

    /**
     * What fits into the build ({@link CavesCheck}): thick limestone between hills, which is the hardest, with the planted faults, and hard rock,
     * where water makes no passage.
     */
    static int small() {
        march();
        depths();
        lands(new PlantedLand.Look[]{PlantedLand.Look.KARST}, new double[]{3.75}, new double[]{CavePlan.MANY});
        PlantedLand hard = new PlantedLand(1024, 3.75, 0, PlantedLand.Look.HARD);
        for (PlantedLand rock : new PlantedLand[]{hard, new PlantedLand(1024, 3.75, 0, PlantedLand.Look.KARST)}) {
            int wet = 0, all = 0;
            for (CaveNet net : solve(new CavePlan(hard, rock, SEED, CavePlan.MANY)))
                for (Piece p : net.pieces) {
                    all++;
                    if (p.level() != CaveNet.CLEFTS) wet++;
                }
            if (rock == hard) say(wet == 0, "HARD: " + wet + " passages of water in rock that does not dissolve, " + all + " pieces of clefts");
            else say(wet > 0, "planted: the same walls of limestone are found, " + wet + " passages of water");
        }
        return failed;
    }

    private static void lands(PlantedLand.Look[] looks, double[] scales, double[] amounts) {
        int[] few = {0, 0};
        for (PlantedLand.Look look : looks)
            for (double mpb : scales)
                for (double amount : amounts) {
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
                    int[] steps = battlements(nets, false);
                    if (amount == CavePlan.NATURE) {   // (too few of them in one land to tell: all lands together, below)
                        few[0] += steps[0];
                        few[1] += steps[1];
                    } else if (steps[1] > 0) say(steps[0] <= EVEN * steps[1], String.format("%s: %.1f %% of %d side passages go in even steps like battlements", name, 100.0 * steps[0] / steps[1], steps[1]));
                    if (amount == CavePlan.MANY) {
                        double[] w = around(plan, false);
                        say(w[1] == 0 && w[3] == 0 && w[4] <= 0.01, name + ": " + around(w));
                        if (w[0] >= 5 && mpb == 3.75) {
                            double[] planted = around(plan, true);
                            say(planted[1] > 0 && planted[3] > 0 && planted[4] > 0.01, "planted: passages that come apart where they meet are found: " + around(planted));
                        }
                    }
                    double back = back(nets, false);
                    if (back >= 0) say(back < BACK, String.format("%s: %.1f %% of the passages turn back beside themselves", name, 100 * back));
                    if (look == PlantedLand.Look.KARST && mpb == 3.75) {
                        int[] even = battlements(nets, true);
                        say(even[0] > EVEN * even[1], String.format("planted: every tenth side passage in even steps is found, %d of %d", even[0], even[1]));
                        double folded = back(nets, true);
                        say(folded > BACK, String.format("planted: every tenth passage folded back is found, %.1f %%", 100 * folded));
                        planted(plan, nets);
                        rows(plan, nets[0]);
                    }
                    if ((look == PlantedLand.Look.BEDS || look == PlantedLand.Look.PLAIN) && mpb == 3.75 && amount == CavePlan.MANY) spoilt(plan, nets, look == PlantedLand.Look.PLAIN);
                }
        if (few[1] > 0) say(few[0] <= EVEN * few[1], String.format("as in nature, all lands: %.1f %% of %d side passages go in even steps like battlements", 100.0 * few[0] / few[1], few[1]));
    }

    static final long SEED = 4711;
    /** How deep the shafts of caves that fall are: many short ones, few deep ones, and no depth where they pile up. */
    private static void depths() {
        int[] many = new int[CaveFalls.DEEPEST + 1], capped = new int[CaveFalls.DEEPEST + 1];
        for (int i = 0; i < 10_000; i++) {
            int d = CaveFalls.drop((i + 0.5) / 10_000);
            many[d]++;
            capped[Math.min(24, d)]++;
        }
        say(spread(many) == null, "shafts from " + CaveFalls.SHALLOW + " to " + CaveFalls.DEEPEST + " blocks, " + Arrays.stream(many, 0, 20).sum() / 100 + " % under 20: " + (spread(many) == null ? "well spread" : spread(many)));
        say(spread(capped) != null, "planted: shafts of 24 blocks at most are found, " + spread(capped));
    }

    private static String spread(int[] many) {
        int deepest = many.length - 1;
        while (many[deepest] == 0) deepest--;
        for (int d = 0; d < CaveFalls.SHALLOW; d++) if (many[d] > 0) return "one is " + d + " deep";
        if (20 * many[deepest] > Arrays.stream(many).sum()) return "more than one in 20 has the greatest depth, " + deepest;
        for (int d = CaveFalls.SHALLOW + 6; d < deepest; d++) if (many[d] > many[d - 6]) return d + " comes more often than " + (d - 6);
        return null;
    }

    /** Share of the passages that may turn by more than 135 degrees where they go on. */
    private static final double BACK = 0.04;

    /**
     * What wandering does to the ways round of a cell. A way round is a passage that joins two places joined already: it is closed by the way
     * there is between them. {ways round before, of them open afterwards, places where passages meet, of them come apart, by how much (blocks) the
     * worst way round grew more than its own passages did, how much longer the ways round are (share) and how much the worst, how much all passages}.
     */
    static double[] around(CavePlan plan, boolean torn) {
        double[] out = new double[8];
        double was = 0, is = 0, all = 0, now = 0;
        for (int region = 0; region < plan.regions(); region++) {
            CaveSolver solver = new CaveSolver(plan, region);
            solver.torn = torn;
            double[][] s = solver.strayed();
            int n = s[6].length;
            // places before: nodes that lie together
            Map<List<Long>, Integer> at = new HashMap<>();
            int[] place = new int[n], first = new int[n];
            Arrays.fill(first, -1);
            int[] many = new int[n];
            boolean[] apart = new boolean[n];
            for (int i = 0; i < n; i++) {
                int q = place[i] = at.computeIfAbsent(List.of(Math.round(10 * s[0][i]), Math.round(10 * s[1][i]), Math.round(10 * s[2][i])), k -> at.size());
                if (first[q] < 0) first[q] = i;
                else if (gap(s, 3, first[q], i) > 0.1) apart[q] = true;
                many[q]++;
            }
            for (int q = 0; q < at.size(); q++) {
                if (many[q] > 1) out[2]++;
                if (apart[q]) out[3]++;
            }
            // the ways between places, a tree of them, and what it leaves over
            int[] up = new int[n], by = new int[n];   // (the place nearer to the root of the tree, and the node whose way on leads there or comes from there)
            List<List<int[]>> ways = new ArrayList<>();
            for (int q = 0; q < at.size(); q++) ways.add(new ArrayList<>());
            for (int i = 0; i < n; i++) {
                int o = (int) s[6][i];
                if (o < 0) continue;
                all += gap(s, 0, i, o);
                now += gap(s, 3, i, o);
                if (place[i] == place[o]) continue;
                ways.get(place[i]).add(new int[]{place[o], i});
                ways.get(place[o]).add(new int[]{place[i], i});
            }
            int[] deep = new int[n];
            Arrays.fill(deep, -1);
            boolean[] used = new boolean[n];
            for (int root = 0; root < at.size(); root++) {
                if (deep[root] >= 0) continue;
                deep[root] = 0;
                List<Integer> todo = new ArrayList<>(List.of(root));
                for (int k = 0; k < todo.size(); k++)
                    for (int[] w : ways.get(todo.get(k)))
                        if (deep[w[0]] < 0) {
                            deep[w[0]] = deep[todo.get(k)] + 1;
                            up[w[0]] = todo.get(k);
                            by[w[0]] = w[1];
                            used[w[1]] = true;
                            todo.add(w[0]);
                        }
            }
            for (int i = 0; i < n; i++) {
                int o = (int) s[6][i];
                if (o < 0 || used[i] || place[i] == place[o]) continue;
                List<Integer> round = new ArrayList<>(List.of(i));
                for (int a = place[i], b = place[o]; a != b; )
                    if (deep[a] >= deep[b]) {
                        round.add(by[a]);
                        a = up[a];
                    } else {
                        round.add(by[b]);
                        b = up[b];
                    }
                double before = 0, after = 0, open = 0;
                Map<Integer, Integer> ends = new HashMap<>();
                for (int k : round) {
                    int m = (int) s[6][k];
                    before += gap(s, 0, k, m);
                    after += gap(s, 3, k, m);
                    for (int e : new int[]{k, m}) {
                        Integer other = ends.putIfAbsent(place[e], e);
                        if (other != null) open += gap(s, 3, other, e);
                    }
                }
                out[0]++;
                if (open > 0.1) out[1]++;
                out[4] = Math.max(out[4], open);
                out[6] = Math.max(out[6], (after + open) / before - 1);
                was += before;
                is += after + open;
            }
        }
        out[5] = was == 0 ? 0 : is / was - 1;
        out[7] = all == 0 ? 0 : now / all - 1;
        return out;
    }

    static String around(double[] w) {
        return String.format("wandering opens %.0f of %.0f ways round, %.0f of %.0f places where passages meet come apart; the worst way round grew %.1f blocks more than its passages; ways round are %.0f %% longer (at most %.0f %%), all passages %.0f %%",
                w[1], w[0], w[3], w[2], w[4], 100 * w[5], 100 * w[6], 100 * w[7]);
    }

    private static double gap(double[][] s, int k, int i, int o) {
        double x = s[k][i] - s[k][o], y = s[k + 1][i] - s[k + 1][o], z = s[k + 2][i] - s[k + 2][o];
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** Share of the side passages that may have three legs in a row of the same length at right angles. */
    private static final double EVEN = 0.05;

    /** How many of them do, and how many blind ends there are with three legs or more up to the first crossing. */
    private static int[] battlements(CaveNet[] nets, boolean plant) {
        int all = 0, bad = 0;
        for (CaveNet net : nets) {
            int[] in = new int[net.pieces.size()];
            for (int n : net.next) if (n >= 0) in[n]++;
            for (int i = 0; i < in.length; i++) {
                Kind kind = net.pieces.get(i).kind();
                if (in[i] > 0 || kind != Kind.TUBE && kind != Kind.STREAM) continue;
                List<double[]> legs = new ArrayList<>();
                for (int k = i; k >= 0 && net.pieces.get(k).kind() == kind && (k == i || in[k] == 1); k = net.next[k]) {
                    Piece p = net.pieces.get(k);
                    double x = p.bx() - p.ax(), z = p.bz() - p.az();
                    if (Math.hypot(x, z) < 0.5) continue;
                    double[] was = legs.isEmpty() ? null : legs.get(legs.size() - 1);
                    if (was != null && (was[0] * x + was[1] * z) / Math.hypot(was[0], was[1]) / Math.hypot(x, z) > Math.cos(Math.toRadians(20))) {
                        was[0] += x;
                        was[1] += z;
                    } else legs.add(new double[]{x, z});
                }
                if (legs.size() < 3) continue;
                if (plant && all % 10 == 0) for (int k = 0; k < 3; k++) legs.set(k, k % 2 == 0 ? new double[]{10, 0} : new double[]{0, 9});
                all++;
                boolean even = false;
                for (int k = 2; k < legs.size(); k++) even |= square(legs.get(k - 2), legs.get(k - 1)) && square(legs.get(k - 1), legs.get(k)) && alike(legs.get(k - 2), legs.get(k - 1), legs.get(k));
                if (even) bad++;
            }
        }
        return new int[]{bad, all};
    }

    /** Whether two legs meet within 20 degrees of a right angle. */
    private static boolean square(double[] a, double[] b) {
        return Math.abs(a[0] * b[0] + a[1] * b[1]) <= Math.cos(Math.toRadians(70)) * Math.hypot(a[0], a[1]) * Math.hypot(b[0], b[1]);
    }

    private static boolean alike(double[]... legs) {
        double least = Double.MAX_VALUE, most = 0;
        for (double[] l : legs) {
            least = Math.min(least, Math.hypot(l[0], l[1]));
            most = Math.max(most, Math.hypot(l[0], l[1]));
        }
        return least >= 0.75 * most;
    }

    /** Share of the passages that turn by more than 135 degrees from one piece to the next, -1 where there are too few. */
    private static double back(CaveNet[] nets, boolean fold) {
        int all = 0, bad = 0;
        for (CaveNet net : nets)
            for (int i = 0; i < net.pieces.size(); i++) {
                if (net.next[i] < 0) continue;
                Piece p = net.pieces.get(i), q = net.pieces.get(net.next[i]);
                if (p.kind() != q.kind() || p.kind() != Kind.TUBE && p.kind() != Kind.STREAM) continue;
                double px = p.bx() - p.ax(), pz = p.bz() - p.az(), qx = q.bx() - q.ax(), qz = q.bz() - q.az(), l = Math.hypot(px, pz) * Math.hypot(qx, qz);
                if (Math.hypot(px, pz) < 4 || Math.hypot(qx, qz) < 4) continue;
                double dot = (px * qx + pz * qz) / l;
                if (fold && i % 10 == 0) dot = -1;
                all++;
                if (dot < -Math.sqrt(0.5)) bad++;
            }
        return all < 50 ? -1 : (double) bad / all;
    }

    static CaveNet[] solve(CavePlan plan) {
        CaveNet[] nets = new CaveNet[plan.regions()];
        for (int r = 0; r < nets.length; r++) nets[r] = plan.passages(r);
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

    static double cpu() {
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
            CavePlan.Gate over = null;
            int streams = 0;
            for (int r = 0; r < nets.length; r++)
                for (int d = 0; d < 2; d++)
                    for (CavePlan.Stream s : plan.streams(r, d)) {
                        over = s.gate();
                        streams++;
                    }
            System.out.println("    " + streams + " streams from region to region; " + about(plan, nets));
            if (over != null) {
                CaveNet n = nets[over.to()];
                List<Piece> p = new ArrayList<>(n.pieces);
                Piece q = across(n, over);
                p.set(p.indexOf(q), new Piece(Kind.STREAM, q.level(), q.ax(), q.ay(), q.az(), q.bx(), q.by(), q.bz(), q.half(), q.high(), 0, q.lift()));
                CaveNet[] spoilt = nets.clone();
                spoilt[over.to()] = new CaveNet(n.water, n.levels, p, n.next, n.marks);
                boolean found = false;
                for (String b : faults(plan, spoilt)) found |= b.startsWith("stream") && b.endsWith("open on one side only");
                say(found, "planted: a stream shut on one side" + (found ? ", found" : " was NOT found"));
            }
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
                ok &= sum(plan.passages(r)) == sum(nets[r]);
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
        Map<Long, List<double[]>> water = new HashMap<>();
        for (double[] w : plan.ground.water()) water.computeIfAbsent((long) (w[0] / 64) << 32 | (long) (w[1] / 64), q -> new ArrayList<>()).add(w);
        for (int r = 0; r < nets.length; r++) {
            CaveNet net = nets[r];
            String in = "region " + r + ": ";
            if (plan.hops[r] < 0 && net.pieces.stream().anyMatch(p -> p.level() < CaveNet.BEDS)) bad.add(in + "caves without a way out for their water");
            if (plan.hops[r] >= 0 && !reaches(plan, nets, r)) bad.add(in + "its water never gets to a spring");
            // 1. ends lead to outlets, and no shaft opens in a river
            for (int i = 0; i < net.marks.size(); i++) {
                Mark m = net.marks.get(i);
                if (m.end() == End.SINK) for (double[] w : near(water, m.x() - 20, m.z() - 20, m.x() + 20, m.z() + 20)) if (Math.hypot(w[0] - m.x(), w[1] - m.z()) < 20) {
                    bad.add(in + "shaft " + i + " opens in a river");
                    break;
                }
                if (m.next() < 0) {
                    if (m.end() != End.SPRING && m.end() != End.OLD_SPRING && m.end() != End.GATE && m.end() != End.CONTACT && m.end() != End.SUMP) bad.add(in + m.end() + " " + i + " ends at a " + m.end());
                    continue;
                }
                int at = m.next(), steps = 0;
                while (at >= 0 && steps++ <= net.pieces.size()) at = net.next[at];
                if (at >= 0) bad.add(in + m.end() + " " + i + " goes round");
                else {
                    End e = net.marks.get(-1 - at).end();
                    if (e != End.SPRING && e != End.OLD_SPRING && e != End.GATE && e != End.CONTACT && e != End.SUMP) bad.add(in + m.end() + " " + i + " ends at a " + e);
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
                // 3 c. water on top of a bed has that bed under it
                if (p.kind() == Kind.STREAM && plan.dissolves(p.ax(), p.ay() - 2 * CaveContacts.OVER, p.az()) >= CavePlan.SOLUBLE) bad.add(in + "stream " + i + " not on a bed");
                // 3 d. rock over it where it goes under a river, a lake or the sea
                double[] w = under(water, p);
                if (w != null) bad.add(in + "piece " + i + " " + p.kind() + " close under a river, " + p.ay() + " to " + p.by() + " under water at " + w[2]);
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
            if (g.sunk()) {
                if (nets[g.from()].water != nets[g.to()].water) bad.add("water stands at two levels in " + g);
                if (g.y() + a.high() > nets[g.to()].water) bad.add("gate " + g + " not under water");
            } else if (g.y() - a.high() < Math.max(nets[g.from()].water, nets[g.to()].water)) bad.add("gate " + g + " under water");
        }
        // 6. streams from region to region
        for (int r = 0; r < nets.length; r++)
            for (int d = 0; d < 2; d++)
                for (CavePlan.Stream s : plan.streams(r, d)) {
                    CavePlan.Gate g = s.gate();
                    Piece a = across(nets[g.from()], g), b = across(nets[g.to()], g);
                    if (a == null || b == null) bad.add("stream " + g + " open on one side only");
                    else if (a.half() != b.half() || a.high() != b.high() || a.ay() < b.by()) bad.add("stream " + g + " is not the same from both sides");
                }
        return bad;
    }

    /** Places of rivers, lakes and shores about a rectangle. */
    private static List<double[]> near(Map<Long, List<double[]>> water, double x0, double z0, double x1, double z1) {
        List<double[]> out = new ArrayList<>();
        for (long z = (long) (Math.max(0, z0) / 64); z <= z1 / 64; z++)
            for (long x = (long) (Math.max(0, x0) / 64); x <= x1 / 64; x++) out.addAll(water.getOrDefault(x << 32 | z, List.of()));
        return out;
    }

    /** A place of a river that has less than 12 blocks of rock between its surface and a piece of passage under it, or null. */
    private static double[] under(Map<Long, List<double[]>> water, Piece p) {
        double[] b = CaveShape.box(p);
        double high = p.kind() == Kind.CANYON || p.kind() == Kind.CLEFT ? 2 * p.high() - 1.2 : p.high();
        for (double[] w : near(water, b[0] - 8, b[2] - 8, b[3] + 8, b[5] + 8)) {
            double dx = p.bx() - p.ax(), dz = p.bz() - p.az(), l = dx * dx + dz * dz, t = l == 0 ? 0 : Math.max(0, Math.min(1, ((w[0] - p.ax()) * dx + (w[1] - p.az()) * dz) / l));
            if (Math.hypot(w[0] - p.ax() - t * dx, w[1] - p.az() - t * dz) > p.half() + 8) continue;
            if (p.ay() + t * (p.by() - p.ay()) + high > w[2] - CavePlan.ROOF) return w;
        }
        return null;
    }

    /** Whether the water of a region's lowest level comes to a spring, through as many gates as it takes. */
    private static boolean reaches(CavePlan plan, CaveNet[] nets, int r) {
        for (int steps = 0; steps <= nets.length; steps++) {
            Mark out = null;
            for (Mark m : nets[r].marks) if (m.next() < 0 && m.level() == 0 && m.end() != End.SUMP) out = m;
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

    /** Whether a mouth leads out: to an old spring or one on a bed, not from the open air to a passage or to the spring under it. */
    private static boolean outward(List<Mark> marks, int next) {
        return next < 0 && (marks.get(-1 - next).end() == End.OLD_SPRING || marks.get(-1 - next).end() == End.CONTACT);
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

    /** The same for the passages on top of beds and for those under the water of flat land. */
    private static void spoilt(CavePlan plan, CaveNet[] good, boolean flat) {
        String[][] what = {{"a shaft in the river", "opens in a river"}, {"a passage just under the river", "close under a river"}, flat ? new String[]{"higher water behind a gate under water", "at two levels"}
                : new String[]{"a stream over soluble rock", "not on a bed"}, flat ? new String[]{"a gate above the water", "not under water"} : new String[]{"a stream that climbs", "climbs"},
                flat ? new String[]{"a spring that is none", "ends at a"} : new String[]{"water on a bed that comes out nowhere", "ends at a"}};
        for (int w = 0; w < what.length; w++) {
            CaveNet[] nets = good.clone();
            int r = 0;
            Kind k = flat ? Kind.TUBE : Kind.STREAM;
            End end = w == 0 ? End.SINK : flat ? End.SPRING : End.CONTACT;
            while (good[r].pieces.stream().noneMatch(p -> p.kind() == k && p.ay() > p.by()) || good[r].marks.stream().noneMatch(m -> m.end() == end)) r++;
            CavePlan.Gate gate = null;
            for (CavePlan.Gate g : plan.gates) if (g.sunk()) gate = g;
            if (flat && w == 2) r = gate.to();
            CaveNet n = nets[r];
            List<Piece> p = new ArrayList<>(n.pieces);
            List<Mark> marks = new ArrayList<>(n.marks);
            int i = 0, m = 0;
            while (p.get(i).kind() != k || !(p.get(i).ay() > p.get(i).by())) i++;
            while (m < marks.size() - 1 && marks.get(m).end() != end) m++;
            Piece q = p.get(i);
            Mark o = marks.get(m);
            double[] river = plan.ground.water().get(9);
            double water = n.water;
            switch (w) {
                case 0 -> marks.set(m, new Mark(o.end(), o.level(), river[0] + 3, o.y(), river[1], o.next()));
                case 1 -> p.set(i, new Piece(q.kind(), q.level(), river[0], river[2] - 14, river[1], river[0] + 9, river[2] - 14, river[1], q.half(), q.high(), 0, q.lift()));
                case 2 -> {
                    if (flat) water += 5;
                    else p.set(i, new Piece(q.kind(), q.level(), q.ax(), q.ay() + 3, q.az(), q.bx(), q.by() + 3, q.bz(), q.half(), q.high(), 0, q.lift()));
                }
                case 3 -> {
                    if (flat) {
                        CavePlan.Gate g = new CavePlan.Gate(gate.from(), gate.to(), gate.alongX(), gate.x(), n.water + 4, gate.z(), gate.drain(), true);
                        plan.gates.add(g);
                        for (int e : new int[]{g.from(), g.to()}) {
                            CaveNet c = nets[e];
                            List<Piece> more = new ArrayList<>(c.pieces);
                            Piece a = across(c, gate);
                            boolean near = a.ax() == gate.x() && a.az() == gate.z();
                            more.set(more.indexOf(a), new Piece(a.kind(), a.level(), a.ax(), near ? g.y() : a.ay(), a.az(), a.bx(), near ? a.by() : g.y(), a.bz(), a.half(), a.high(), 0, a.lift()));
                            nets[e] = new CaveNet(c.water, c.levels, more, c.next, c.marks);
                        }
                    } else p.set(i, new Piece(q.kind(), q.level(), q.ax(), q.by(), q.az(), q.bx(), q.ay(), q.bz(), q.half(), q.high(), 0, Double.NaN));
                }
                default -> marks.set(m, new Mark(End.CHOKE, o.level(), o.x(), o.y(), o.z(), -1));
            }
            if (!flat || w != 3) nets[r] = new CaveNet(water, n.levels, p, n.next, marks);
            String found = null;
            for (String f : faults(plan, nets)) if (found == null && f.contains(what[w][1])) found = f;
            if (flat && w == 3) plan.gates.remove(plan.gates.size() - 1);
            say(found != null, "planted: " + what[w][0] + (found == null ? " was NOT found" : ", found: " + found.split(", |\\[")[0]));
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
                    double top = plan.ground.top(x + 0.5, z + 0.5) - (p.kind() == Kind.SHAFT || p.kind() == Kind.CANYON || p.kind() == Kind.MOUTH ? 0 : CavePlan.ROOF);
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

    /** Contacts of beds: all, on broken beds, the lowest of a column, those of them on broken beds, beds, springs, contacts that lead to one, streams. */
    static int[] contacts(CavePlan plan) {
        int[] w = new int[8];
        for (int r = 0; r < plan.regions(); r++) {
            CaveContacts b = plan.contacts(r);
            w[0] += b.count;
            for (int i = 0; i < b.count; i++) {
                if (b.broken(i)) w[1]++;
                if (b.below[i] < 0) w[2]++;
                if (b.below[i] < 0 && b.broken(i)) w[3]++;
                if (b.mouth[i] != null) w[5]++;
                if (b.own[i]) w[6]++;
            }
            w[4] += (int) java.util.Arrays.stream(b.layer, 0, b.count).distinct().count();
            for (int d = 0; d < 2; d++) w[7] += plan.streams(r, d).size();
        }
        return w;
    }

    /** Means over the regions of a plan. */
    static String about(CavePlan plan, CaveNet[] nets) {
        double[] km = new double[3];
        long dry = 0, wet = 0, beds = 0;
        int[] ends = new int[End.values().length];
        int empty = 0, hill = 0, flat = 0;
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
            List<Piece> some = new ArrayList<>();
            for (Piece p : net.pieces) if (p.level() >= CaveNet.BEDS) some.add(p);
            for (long[] e : blocks(plan, new CaveNet(net.water, net.levels, some, new int[some.size()], List.of())).values()) for (long b : e) beds += Long.bitCount(b);
            if (plan.sunk[r]) flat++;
            for (Map.Entry<Long, long[]> e : blocks(plan, net).entrySet()) {
                int y0 = (int) ((e.getKey() >> 40) - 4096) * 16;
                for (int i = 0; i < 64; i++) {
                    if (y0 + (i >> 2) < net.water) wet += Long.bitCount(e.getValue()[i]);
                    else dry += Long.bitCount(e.getValue()[i]);
                }
            }
        }
        double chunks = nets.length * plan.blocks * plan.blocks / 256.0, area = nets.length * plan.blocks * plan.blocks / 1e6, n = nets.length;
        return String.format("%.0f dry and %.0f wet blocks a chunk, %.0f on top of beds; %.1f km of passage per million square blocks, %.0f %% above the water, %.1f %% cracks; "
                        + "a region has %.1f open shafts, %.1f old springs, %.1f springs on beds and %.1f other mouths; of %d regions %d have the spring on a hillside, %d all their water under flat land, %d no caves",
                dry / chunks, wet / chunks, beds / chunks, km[0] / area, 100 * km[1] / km[0], 100 * km[2] / km[0], ends[End.SINK.ordinal()] / n, ends[End.OLD_SPRING.ordinal()] / n,
                ends[End.CONTACT.ordinal()] / n, ends[End.MOUTH.ordinal()] / n, nets.length, hill, flat, empty);
    }
}
