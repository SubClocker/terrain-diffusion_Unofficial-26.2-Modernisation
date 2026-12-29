package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

/** The clefts in hard rock: on its joints, in hard rock alone, never over the edge of a region, each with a mouth at the foot of a wall. */
public final class CaveCleftCheck {
    private static int failed;

    public static void main(String[] args) {
        all();
        System.out.println(failed == 0 ? "clefts: all checks passed" : "clefts: " + failed + " checks FAILED");
        if (failed > 0) System.exit(1);
    }

    static int all() {
        clefts(3.75, 1);
        return failed;
    }

    private static void clefts(double... scales) {
        for (double mpb : scales) {
            String at = "at " + mpb + " m a block: ";
            CavePlan plan = plan(mpb, 0, CavePlan.MANY);
            CaveNet[] nets = solve(plan, false);
            int[] f = faults(plan, nets);
            say(sum(f) == 0 && f[7] >= 6, at + tell(f));
            CaveNet[] back = solve(plan(mpb, 0, CavePlan.MANY), true), far = solve(plan(mpb, 20_000_000, CavePlan.MANY), false);
            say(differ(nets, back) == 0, at + "in another order " + differ(nets, back) + " of " + nets.length + " regions differ");
            say(differ(nets, far) == 0, at + "20 million blocks out " + differ(nets, far) + " of " + nets.length + " regions differ");
            CavePlan few = plan(mpb, 0, CavePlan.NATURE);
            int[] n = faults(few, solve(few, false));
            say(sum(n) == 0 && n[7] < f[7] / 2, at + "as in nature " + n[7] + " clefts where there are " + f[7] + " else");
            if (mpb != 3.75) continue;
            String[] rules = {"", "a cleft follows its joint", "it keeps from the edge of the region", "the rock is hard"};
            int[] sees = {0, 0, 1, 2};
            for (int k = 1; k < rules.length; k++) {
                CaveClefts.without = k;
                int[] bad = faults(plan, solve(plan, false));
                CaveClefts.without = 0;
                say(bad[sees[k]] > 0, "planted, not kept that " + rules[k] + ", found: " + bad[sees[k]] + " pieces");
            }
        }
    }

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) failed++;
    }

    private static CavePlan plan(double mpb, double far, double amount) {
        PlantedLand land = new PlantedLand(2048, mpb, far, PlantedLand.Look.HARD);
        return new CavePlan(land, land, CaveNetCheck.SEED, amount);
    }

    private static CaveNet[] solve(CavePlan plan, boolean back) {
        CaveNet[] out = new CaveNet[plan.regions()];
        long t = System.nanoTime();
        for (int k = 0; k < out.length; k++) {
            int r = back ? out.length - 1 - k : k;
            out[r] = plan.solve(r);
        }
        System.out.printf("    %.0f ms a region%n", (System.nanoTime() - t) / 1e6 / out.length);
        return out;
    }

    private static int differ(CaveNet[] a, CaveNet[] b) {
        int n = 0;
        for (int r = 0; r < a.length; r++) {
            boolean same = a[r].pieces.size() == b[r].pieces.size() && java.util.Arrays.equals(a[r].next, b[r].next);
            for (int i = 0; same && i < a[r].pieces.size(); i++) {
                Piece p = a[r].pieces.get(i), q = b[r].pieces.get(i);
                same = p.kind() == q.kind() && Math.abs(p.ax() - q.ax()) + Math.abs(p.ay() - q.ay()) + Math.abs(p.az() - q.az()) + Math.abs(p.bx() - q.bx()) + Math.abs(p.bz() - q.bz()) + Math.abs(p.half() - q.half()) < 1e-3;
            }
            if (!same) n++;
        }
        return n;
    }

    private static int sum(int[] f) {
        int s = 0;
        for (int i = 0; i < 7; i++) s += f[i];
        return s;
    }

    private static String tell(int[] f) {
        return f[7] + " clefts of " + f[8] + " pieces, " + f[9] + " with a side branch, " + f[10] + " with a room, " + (f[7] == 0 ? 0 : f[11] / f[7]) + " blocks long on average; " + f[0] + " pieces off their joint, " + f[1] + " near the edge of a region, "
                + f[2] + " in soft rock or in rock that dissolves, " + f[3] + " under a thin roof, " + f[4] + " mouths off the ground, " + f[5] + " that lead nowhere, " + f[6] + " mouths on gentle ground";
    }

    private static int[] faults(CavePlan plan, CaveNet[] nets) {
        int[] f = new int[12];
        CaveRock.Point p = new CaveRock.Point();
        for (int r = 0; r < nets.length; r++) {
            CaveNet net = nets[r];
            int x0 = r % plan.n * plan.blocks, z0 = r / plan.n * plan.blocks;
            boolean[] used = new boolean[net.pieces.size()];
            for (int i = 0; i < used.length; i++) {
                Piece q = net.pieces.get(i);
                if (q.level() != CaveNet.CLEFTS) continue;
                f[8]++;
                f[11] += (int) Math.round(q.length());
                if (q.kind() == Kind.ROOM) f[10]++;
                if (q.kind() != Kind.ROOM && !onJoint(plan, q)) f[0]++;
                double[] b = CaveShape.box(q);
                if (b[0] < x0 + 16 || b[2] < z0 + 16 || b[3] > x0 + plan.blocks - 16 || b[5] > z0 + plan.blocks - 16) f[1]++;
                for (int e = q.kind() == Kind.MOUTH ? 0 : 1; e >= 0; e--) {
                    double x = e == 0 ? q.ax() : q.bx(), y = e == 0 ? q.ay() : q.by(), z = e == 0 ? q.az() : q.bz();
                    plan.rock.at(plan.ground.originX() + x * plan.mpb, y * plan.mpb, plan.ground.originZ() + z * plan.mpb, p);
                    if (p.hard < CaveClefts.HARD || p.dissolves >= CavePlan.SOLUBLE) f[2]++;
                    double over = q.kind() == Kind.CLEFT ? 2 * q.high() - 1.2 : q.high();
                    // (the outer stretch may lie shallow)
                    boolean outside = false;
                    for (Mark m : net.marks) outside |= m.end() == End.CLEFT && Math.hypot(m.x() - x, m.z() - z) < 36;
                    if (!outside && plan.cover(x, z) - y - over < CavePlan.ROOF) f[3]++;
                }
                if (q.kind() == Kind.MOUTH) {
                    if (Math.abs(plan.ground.top(q.bx(), q.bz()) + 1.2 - q.by()) > 2.5) f[4]++;
                    double l = q.length(), dx = (q.ax() - q.bx()) / l, dz = (q.az() - q.bz()) / l;
                    if (plan.ground.top(q.bx() + 12 * dx, q.bz() + 12 * dz) - plan.ground.top(q.bx(), q.bz()) < 4) f[6]++;
                }
                // each leads on to a mouth
                int at = i, steps = 0;
                while (at >= 0 && steps++ < 200 && net.next[at] != at) {
                    if (at == i && net.next[at] < i - 1 && net.next[at] >= 0 && q.kind() == Kind.CLEFT) used[net.next[at]] = true;
                    int to = net.next[at];
                    if (to >= 0) {
                        Piece a = net.pieces.get(at), o = net.pieces.get(to);
                        // (a branch starts at one of the ends of the piece it leaves)
                        if (Math.min(gap(a, o.ax(), o.ay(), o.az()), gap(a, o.bx(), o.by(), o.bz())) > 1e-6) f[5]++;
                    }
                    at = to;
                }
                if (q.kind() != Kind.ROOM && (at >= 0 || net.marks.get(-1 - at).end() != End.CLEFT)) f[5]++;
            }
            for (Mark m : net.marks) if (m.end() == End.CLEFT) f[7]++;
            for (boolean u : used) if (u) f[9]++;
        }
        return f;
    }

    private static double gap(Piece a, double x, double y, double z) {
        return Math.abs(a.bx() - x) + Math.abs(a.by() - y) + Math.abs(a.bz() - z);
    }

    /** Whether both ends lie at the same joint, one of them on it. (Where a branch leaves, the other may lie a few blocks off.) */
    private static boolean onJoint(CavePlan plan, Piece q) {
        CaveRock.Joint a = new CaveRock.Joint(), b = new CaveRock.Joint();
        for (int set = 0; set < 2; set++) {
            if (!plan.rock.joint(plan.ground.originX() + q.ax() * plan.mpb, plan.ground.originZ() + q.az() * plan.mpb, set, a)) continue;
            if (!plan.rock.joint(plan.ground.originX() + q.bx() * plan.mpb, plan.ground.originZ() + q.bz() * plan.mpb, set, b)) continue;
            if (a.number == b.number && Math.abs(a.distance) < 0.75 * plan.mpb && Math.abs(b.distance) < 3.2 * plan.mpb) return true;
        }
        return false;
    }
}
