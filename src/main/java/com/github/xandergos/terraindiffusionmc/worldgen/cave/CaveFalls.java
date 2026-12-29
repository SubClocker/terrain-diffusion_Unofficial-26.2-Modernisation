package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Caves that fall. High over the valley water sinks in, cuts narrow canyons along joints and down the beds, drops where joints cross,
 * and so comes down through all of the limestone to the water in it. Such caves are short and deep; those of {@link CaveSolver} are
 * long and flat, each at the height of a water that stood there.
 *
 * <p>The way is the easiest one on a net of steps along the two sets of joints: canyons that fall a little, shafts, cheap at a wide
 * joint or a fault and dear elsewhere, and cracks across thin beds that do not dissolve. It only goes down. More such water joins the
 * first cave where that is easiest. Every deeper shaft has a way round it that one can climb. What the steps cost is fitted by eye.
 */
final class CaveFalls {
    /** What a place of a way leads on by. */
    static final int CANYON = 0, SHAFT = 1, CRACK = 2, SUMP = 3, ENTRANCE = 4;

    /** Only where the ground stands so many blocks over the water. */
    static final int LEAST = 100;
    /** How many such waters a region may have, how many places are tried, and how far apart (blocks) they are at least. */
    private static final int MOST = 3, TRIES = 12, APART = 130;
    /** Blocks along a joint in one step; how far (blocks) places stray from the net. */
    private static final double RUN = 12, STRAY = 2.5;
    /** How far (blocks) a canyon falls in one step at least and at most, and a shaft at once (up to 5 more by its place), before these are split and joined. Share of the places away from crossing joints that have one. */
    private static final int LEAST_FALL = 1, MOST_FALL = 2;
    private static final int[] DROPS = {9, 13, 18, 24};
    /** How deep (blocks) shafts are at least and at most once the drops of a cave are split and joined. */
    static final int SHALLOW = 6, DEEPEST = 60;
    /** How often that is tried for a whole way and for what lies between two of its cracks, and how many places are looked at each time. */
    private static final int WAYS = 4, SPREADS = 16, PLACES = 400;
    private static final double ELSEWHERE = 0.04;
    /** Most of a bed (blocks) that a crack goes through, with the rock on both sides. */
    private static final int BED = 20;
    /** How steep a way may be that one can climb a block at a time, and a way in on the plan (the ground it is dug in may stand higher). */
    private static final double CLIMB = 0.8, WAY_IN = 0.62;
    /** From how deep a shaft on it has a way round, and how far (blocks) before and behind it that begins and ends. */
    private static final int ROUND_FROM = 5;
    private static final double BESIDE = 5.5;
    /** Most places looked at for one way: so many and so many for each block it falls; and for all ways of a region. */
    private static final int LOOK = 2500, LOOK_DOWN = 40, LOOK_ALL = 18000;
    /** How deep (blocks) a cave falls at least, how long its way is at least, and after how many places that lie no deeper the search ends. */
    private static final int DEEP = 60, LONG = 300, STUCK = 1200;
    /** What a block still to fall counts: near what it costs on the whole, so that the search goes down and does not spread. */
    private static final double PULL = 2.5;

    /** Where a passage may be, and what is there already. */
    interface Rock {
        boolean soluble(double x, double y, double z);

        /** Whether a place is away from the region's edge and under enough rock. */
        boolean under(double x, double y, double z);

        /** How many sets of joints have a wide one here. */
        int joints(double x, double z);

        /** Whether a fault runs through here. */
        boolean fault(double x, double y, double z);

        /** Whether another passage is close. */
        boolean taken(double x, double y, double z);
    }

    /** A place of a cave: where, what leads on from it ({@link #CANYON} ..), and the place it leads to, -1 none. */
    static final class Place {
        final double x, y, z;
        int by, to = -1;
        /** A way in, a way round a shaft or a winding one: no larger than one can walk in, so that its turns do not run into each other. */
        boolean small;
        /** Half its width and half its height; 0 where that is not for this class to say. */
        double half, high;

        Place(double x, double y, double z, int by) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.by = by;
        }
    }

    private final CavePlan plan;
    private final Rock rock;
    private final int region;
    private final double water, ox, oz;
    private final long seed;
    private final double[] along;
    /** All places of all caves of the region. */
    final List<Place> places = new ArrayList<>();
    /** The places where water sinks in. */
    final List<Integer> sinks = new ArrayList<>();
    /** How many places may still be looked at. */
    private int left = LOOK_ALL;
    /** How many of them belong to caves that are finished. */
    private int made;
    /** The canyon's places by their place on the net, for more water that joins. */
    private final Map<Long, List<Integer>> net = new HashMap<>();

    /** @param along the directions of two sets of joints: {x, z, x, z} */
    CaveFalls(CavePlan plan, int region, double[] along, Rock rock) {
        this.plan = plan;
        this.region = region;
        this.rock = rock;
        this.water = plan.water[region];
        this.seed = CavePlan.mix(plan.seed(region) + 0x6A09E667L);
        this.along = along;
        this.ox = (region % plan.n + 0.5) * plan.blocks;
        this.oz = (region / plan.n + 0.5) * plan.blocks;
    }

    private double x(int u, int v) {
        return ox + RUN * (u * along[0] + v * along[2]) + STRAY * (2 * luck(u, v, 1) - 1);
    }

    private double z(int u, int v) {
        return oz + RUN * (u * along[1] + v * along[3]) + STRAY * (2 * luck(u, v, 2) - 1);
    }

    private double luck(long u, long v, long k) {
        return CavePlan.unit(CavePlan.mix(seed + u * 0x2545F491L + v * 0x4F1BBCDDL + k * 0x1F123BB5L));
    }

    /** Works out the caves of the region. */
    void find() {
        if (plan.hops[region] < 0) return;
        List<double[]> tops = new ArrayList<>();
        int side = (int) (plan.blocks / RUN);
        for (int v = -side; v <= side; v++)
            for (int u = -side; u <= side; u++) {
                double x = x(u, v), z = z(u, v);
                if (!rock.under(x, Double.NEGATIVE_INFINITY, z)) continue;
                double top = plan.ground.top(x, z);
                if (top < water + LEAST || plan.damp(x, z)) continue;
                // highest first, rather in a hollow, where water comes together
                double about = 0;
                for (int d = 0; d < 4; d++) about += plan.ground.top(x + (d == 0 ? 24 : d == 1 ? -24 : 0), z + (d == 2 ? 24 : d == 3 ? -24 : 0)) / 4;
                tops.add(new double[]{(top - water) * (0.75 + 0.25 * luck(u, v, 3)) + 4 * Math.max(-3, Math.min(5, about - top)), u, v, top});
            }
        tops.sort((a, b) -> a[0] != b[0] ? Double.compare(b[0], a[0]) : a[1] != b[1] ? Double.compare(a[1], b[1]) : Double.compare(a[2], b[2]));
        int tries = 0, most = (int) Math.round(MOST * plan.amount), found = 0;
        List<double[]> near = new ArrayList<>();
        for (double[] t : tops) {
            if (found >= most || tries >= TRIES || left <= 0) break;
            int u = (int) t[1], v = (int) t[2];
            double x = x(u, v), z = z(u, v);
            boolean apart = true;
            for (double[] h : near) apart &= Math.hypot(h[0] - x, h[1] - z) > APART;
            if (!apart) continue;
            double[] in = entrance(u, v, t[3]);
            if (in == null || !whole(x, in[in.length - 2], z)) continue;
            near.add(new double[]{x, z});
            tries++;
            if (way(u, v, in)) found++;
        }
    }

    /** A way in from the ground to a place under a full roof: three steps of the net, turning once or not. {x, y, z, ..} from the open air on; or null. */
    private double[] entrance(int u, int v, double top) {
        double x = x(u, v), z = z(u, v), low = Math.floor(top - IN);
        for (int k = 0; k < 8 && !rock.under(x, low, z); k++) low--;
        if (!rock.under(x, low, z)) return null;
        int first = (int) (20 * luck(u, v, 4));
        for (int o = 0; o < 20; o++) {
            // direction, and after how many steps it turns, to which side
            int d = (o + first) % 20, turn = d / 4, du = d % 4 == 0 ? 1 : d % 4 == 1 ? -1 : 0, dv = d % 4 == 2 ? 1 : d % 4 == 3 ? -1 : 0, a = u, b = v;
            double[] in = new double[12];
            double run = 0;
            for (int k = 3; ; k--) {
                in[3 * k] = x(a, b);
                in[3 * k + 2] = z(a, b);
                if (k < 3) run += Math.hypot(in[3 * k] - in[3 * k + 3], in[3 * k + 2] - in[3 * k + 5]);
                if (k == 0) break;
                boolean turned = turn > 0 && 3 - k >= (turn + 1) / 2;
                int side = turn % 2 == 0 ? 1 : -1;
                a += turned ? side * dv : du;
                b += turned ? side * du : dv;
            }
            if (!rock.under(in[0], Double.NEGATIVE_INFINITY, in[2]) || plan.damp(in[0], in[2])) continue;
            in[1] = plan.ground.top(in[0], in[2]) - 1;
            double fall = in[1] - low;
            if (fall < 8 || fall > WAY_IN * run) continue;
            in[10] = low;
            boolean may = true;
            for (int k = 1; k < 4 && may; k++) {
                if (k < 3) in[3 * k + 1] = in[3 * k - 2] - fall / run * Math.hypot(in[3 * k] - in[3 * k - 3], in[3 * k + 2] - in[3 * k - 1]);
                may = rock.under(in[3 * k], Double.NEGATIVE_INFINITY, in[3 * k + 2]) && clear(in[3 * k - 3], in[3 * k - 2], in[3 * k - 1], in[3 * k], in[3 * k + 1], in[3 * k + 2], false);
            }
            if (may) return in;
        }
        return null;
    }

    /** Whether limestone reaches deep down with no bed between that is too thick for a crack: here or a little way off. */
    private boolean whole(double x, double high, double z) {
        for (int d = 0; d < 5; d++) {
            double px = x + (d == 0 ? 0 : d == 1 ? 90 : d == 2 ? -90 : 0), pz = z + (d == 3 ? 90 : d == 4 ? -90 : 0);
            if (!rock.under(px, Double.NEGATIVE_INFINITY, pz)) continue;
            int bed = 0;
            double y = Math.min(high, plan.ground.top(px, pz) - IN), low = Math.max(water, y - DEEP);
            for (; y > low && bed <= BED; y -= 4) bed = rock.soluble(px, y, pz) ? 0 : bed + 4;
            if (bed <= BED) return true;
        }
        return false;
    }

    /** How deep (blocks) under the ground a way in ends at least. */
    private static final double IN = 17;

    /** Whether a passage can go straight from one place to another, over the ends as well. */
    private boolean clear(double ax, double ay, double az, double bx, double by, double bz, boolean under) {
        int n = 4 * Math.max(1, (int) Math.ceil(Math.sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az)) / 16));
        for (int k = 0; k <= n; k++) {
            double t = (double) k / n, x = ax + t * (bx - ax), y = ay + t * (by - ay), z = az + t * (bz - az);
            if (under && !rock.under(x, y, z) || taken(x, y, z) || !rock.soluble(x, y, z)) return false;
        }
        return true;
    }

    /** The way in of the cave that is looked for. */
    private double[] in;
    /** The way on is a cave there is already. */
    private boolean joining;

    /** Whether a canyon here would come close to another passage. */
    private boolean taken(double x, double y, double z) {
        if (rock.taken(x, y, z)) return true;
        for (int i = 0; i < made && !joining; i++) {
            Place p = places.get(i);
            if (p.to >= 0 && near(p.x, p.y, p.z, places.get(p.to).x, places.get(p.to).y, places.get(p.to).z, x, y, z)) return true;
        }
        return false;
    }

    /** Whether a canyon at (x, y, z) has less than some blocks of rock between it and a passage from a to b. */
    static boolean near(double ax, double ay, double az, double bx, double by, double bz, double x, double y, double z) {
        return near(ax, ay, az, bx, by, bz, x, y, z, 7);
    }

    private static boolean near(double ax, double ay, double az, double bx, double by, double bz, double x, double y, double z, double apart) {
        double dx = bx - ax, dz = bz - az, l = dx * dx + dz * dz, t = l == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / l)), ex = ax + t * dx - x, ez = az + t * dz - z;
        if (ex * ex + ez * ez >= apart * apart) return false;
        double low = l == 0 ? Math.min(ay, by) : ay + t * (by - ay), high = l == 0 ? Math.max(ay, by) : low;
        return low < y + 14 && high > y - 9;
    }

    /** One step of the search. */
    private static final class Node {
        final int u, v, y, by, join;
        final double cost, still, far;
        final Node from;
        /** Down a shaft or a crack: the turns (as bits) in which one could wind down beside it. */
        int turns;

        Node(int u, int v, int y, int by, int join, double cost, double still, Node from) {
            this.u = u;
            this.v = v;
            this.y = y;
            this.by = by;
            this.join = join;
            this.cost = cost;
            this.still = still;
            this.from = from;
            // (blocks of way so far, with the way in)
            this.far = from == null ? 3 * RUN : from.far + Math.hypot(u == from.u && v == from.v ? 0 : RUN, from.y - y);
        }

        /** Water that has just dropped runs on before it drops again. */
        long key() {
            return ((u + 2048L) << 40 | (v + 2048L) << 28 | y & 0xfffffffL) << 1 | (by == CANYON ? 1 : 0);
        }
    }

    /** The easiest way down from a place to the water, or into a cave there is. */
    private boolean way(int u0, int v0, double[] in) {
        this.in = in;
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> a.cost + a.still != b.cost + b.still ? Double.compare(a.cost + a.still, b.cost + b.still) : a.key() != b.key() ? Long.compare(a.key(), b.key()) : Integer.compare(a.join, b.join));
        Map<Long, Double> done = new HashMap<>();
        int start = (int) in[10], goal = (int) Math.floor(water) + 4;
        open.add(new Node(u0, v0, start, ENTRANCE, -1, 0, 0, null));
        Node end = null, low = null;
        int deepest = start;
        for (int looked = 0, since = 0; !open.isEmpty() && looked < LOOK + LOOK_DOWN * (start - goal) && since < STUCK && left > 0; left--) {
            Node n = open.poll();
            Double known = done.get(n.key());
            if (n.join < 0 && known != null && known <= n.cost) continue;
            looked++;
            since++;
            if (n.from != null && !may(n)) continue;
            if (n.join >= 0) {
                if (n.far + rest(n.join) < LONG) continue;
                end = n;
                break;
            }
            done.put(n.key(), n.cost);
            boolean ends = n.by == CANYON && n.far >= LONG;
            if (ends && n.y <= goal && sump(n) != null) {
                end = n;
                break;
            }
            if (n.by == CANYON && n.y < deepest) {
                deepest = n.y;
                since = 0;
            }
            if (ends && start - n.y >= DEEP && (low == null || n.y < low.y) && narrow(n) != null) low = n;
            steps(n, goal, open, done);
        }
        // no way to the water: it goes on too narrow for anyone, from the lowest place there is
        if (end == null) end = low;
        if (end == null) return false;
        List<Node> path = whole(end);
        for (int k = 0; k < WAYS; k++) {
            spreading = true;
            List<Node> other = spread(path, 1000 * k);
            spreading = false;
            if (other == path) break;
            if (lay(other)) return true;
        }
        return lay(path);
    }

    /** How deep a shaft is: many are short and few are deep, one of four times the depth is an eighth as likely. Chosen by us, not measured. */
    static int drop(double luck) {
        double a = 1 / Math.sqrt(SHALLOW), b = 1 / Math.sqrt(DEEPEST + 1.0), v = a + luck * (b - a);
        return Math.min(DEEPEST, (int) (1 / (v * v)));
    }

    /**
     * The same way with its drops split and joined: the search knows only a few depths, in a real cave they lie far apart. What falls
     * between two cracks stays as much as it was, so the way meets the beds where it met them before. Where there is no room for others
     * the drops stay as they are.
     */
        private List<Node> spread(List<Node> path, int salt) {
        for (int a = 0, b; a < path.size() - 1; a = b) {
            // from one crack to the next: {its places on the net, how far it falls to each}, and what falls there down shafts
            List<int[]> on = new ArrayList<>();
            int all = 0, had = 0;
            for (b = a + 1; b < path.size() && path.get(b).by != CRACK; b++) {
                Node n = path.get(b);
                if (n.by == SHAFT) {
                    all += n.from.y - n.y;
                    had++;
                } else on.add(new int[]{n.u, n.v, n.from.y - n.y, n.join});
            }
            if (had == 0) continue;
            for (int k = salt; k < salt + SPREADS; k++) {
                List<Integer> parts = new ArrayList<>();
                for (int left = all; left > 0; left -= parts.get(parts.size() - 1)) {
                    int d = drop(luck(1000 * k + parts.size(), on.get(0)[0] * 8191L + on.get(0)[1], 78));
                    parts.add(d <= left - SHALLOW ? d : left <= DEEPEST ? left : left / 2);
                }
                tried = 0;
                List<Node> out = drops(path, b, on, 0, parts, 0, path.get(a), k);
                if (out == null) continue;
                b += out.size() - path.size();
                path = out;
                break;
            }
        }
        return path;
    }

    /** How many places were looked at. */
    private int tried;

    /**
     * Goes on from {@code last} over the places of {@code on} from the j-th, with the parts from the i-th still to fall, and from
     * {@code end} as the old way does. The whole way, or null if there is no room.
     */
    private List<Node> drops(List<Node> old, int end, List<int[]> on, int j, List<Integer> parts, int i, Node last, int k) {
        int free = on.size() - j, need = parts.size() - i;
        if (need > free || tried++ >= PLACES) return null;
        if (free == 0) {
            for (int q = end; q < old.size(); q++) {
                Node n = old.get(q);
                last = new Node(n.u, n.v, last.y - (n.from.y - n.y), n.by, n.join, 0, 0, last);
                if (!may(last)) return null;
            }
            return whole(last);
        }
        int[] to = on.get(j);
        // (rather where wide joints cross)
        double x = x(last.u, last.v), z = z(last.u, last.v), share = (double) need / free * (rock.joints(x, z) > 1 ? 3 : 1);
        boolean first = luck(1000 * k + j, to[0] * 8191L + to[1], 79) < share;
        for (int turn = 0; turn < 2; turn++) {
            boolean drop = first == (turn == 0);
            Node n = last;
            if (drop) {
                if (need == 0 || last.by != CANYON || last.from == null) continue;
                n = new Node(last.u, last.v, last.y - parts.get(i), SHAFT, -1, 0, 0, last);
                if (!clear(x, last.y, z, x, n.y, z, true)) continue;
            } else if (need == free) continue;
            Node next = new Node(to[0], to[1], n.y - to[2], CANYON, to[3], 0, 0, n);
            if (!may(next)) continue;
            if (drop && parts.get(i) > ROUND_FROM) {
                path = whole(next);
                double[] a = beside(x, last.y, z, x(last.from.u, last.from.v), last.from.y, z(last.from.u, last.from.v)), b = beside(x, n.y, z, x(next.u, next.v), next.y, z(next.u, next.v));
                if (round(a, b, x, z) == null) continue;
            }
            List<Node> out = drops(old, end, on, j + 1, parts, drop ? i + 1 : i, next, k);
            if (out != null) return out;
        }
        return null;
    }

    /** The way that leads to a place. */
    private static List<Node> whole(Node end) {
        List<Node> out = new ArrayList<>();
        for (Node n = end; n != null; n = n.from) out.add(n);
        java.util.Collections.reverse(out);
        return out;
    }

    /** How long the way is from a place to the end. */
    private double rest(int from) {
        double l = 0;
        for (Place p = places.get(from), q; p.to >= 0; p = q) {
            q = places.get(p.to);
            l += Math.sqrt((q.x - p.x) * (q.x - p.x) + (q.y - p.y) * (q.y - p.y) + (q.z - p.z) * (q.z - p.z));
        }
        return l;
    }

    /** Whether a step that the search comes to can be made. (Asked only then: most never are.) */
    private boolean may(Node n) {
        double x = x(n.from.u, n.from.v), y = n.from.y, z = z(n.from.u, n.from.v);
        if (n.join >= 0) {
            Place p = places.get(n.join);
            joining = true;
            boolean may = clear(x, y, z, p.x, p.y, p.z, true);
            joining = false;
            return may;
        }
        // (not beside or under itself)
        double tx = x(n.u, n.v), tz = z(n.u, n.v);
        for (Node a = n.from.from; a != null; a = a.from) {
            if (a.from != null ? near(x(a.from.u, a.from.v), a.from.y, z(a.from.u, a.from.v), x(a.u, a.v), a.y, z(a.u, a.v), tx, n.y, tz)
                    : near(x(a.u, a.v), a.y, z(a.u, a.v), x(a.u, a.v), a.y, z(a.u, a.v), tx, n.y, tz)) return false;
        }
        for (int k = 0; k < 9; k += 3) if (near(in[k], in[k + 1], in[k + 2], in[k + 3], in[k + 4], in[k + 5], tx, n.y, tz)) return false;
        // (past every shaft and down every crack there must be a way one can climb, whatever comes later)
        if (spreading && n.by == SHAFT) return clear(x, y, z, x, n.y, z, true) && (n.turns = turns(n, x, y, z)) >= 0;
        if (n.by != CANYON) return (n.by == CRACK || clear(x, y, z, x, n.y, z, true)) && (n.turns = turns(n, x, y, z)) != 0;
        if (n.from.by != CANYON && n.from.by != ENTRANCE && !(spreading && n.from.by == SHAFT)) {
            int left = 0;
            double fall = n.from.from.y - n.from.y;
            for (int d = 0; d < 8; d++) if ((n.from.turns >> d & 1) != 0 && !leads(d, false, n.u - n.from.u, n.v - n.from.v) && (fall > 12 || !leads(d, true, n.u - n.from.u, n.v - n.from.v))) left |= 1 << d;
            if (left == 0) return false;
        }
        return clear(x, y, z, tx, n.y, tz, true);
    }

    /** In which of eight turns one could wind down to where a shaft or crack ends, that do not go under the canyon it comes from. */
    private int turns(Node n, double x, double y, double z) {
        int out = 0, u = n.u - n.from.from.u, v = n.v - n.from.from.v;
        for (int d = 0; d < 8; d++) if (!leads(d, true, -u, -v) && (y - n.y > 18 || !leads(d, false, -u, -v)) && wound(d, x, y, z, n.y, n.by == SHAFT) != null) out |= 1 << d;
        return out;
    }

    /** Whether a turn sets out ({@code first}) or comes back on the side a step of the net leads to. */
    private static boolean leads(int d, boolean first, int u, int v) {
        boolean along = (d & 4) == 0 == first;
        int s = (d & (first ? 1 : 2)) == 0 ? 1 : -1;
        return along ? u == s && v == 0 : v == s && u == 0;
    }

    private void steps(Node n, int goal, PriorityQueue<Node> open, Map<Long, Double> done) {
        double x = x(n.u, n.v), z = z(n.u, n.v), y = n.y;
        boolean fault = rock.fault(x, y, z);
        for (int d = 0; d < 4; d++) {
            int u = n.u + (d == 0 ? 1 : d == 1 ? -1 : 0), v = n.v + (d == 2 ? 1 : d == 3 ? -1 : 0);
            double px = x(u, v), pz = z(u, v);
            for (int o : net.getOrDefault((long) u << 32 | v & 0xffffffffL, List.of())) {
                Place p = places.get(o);
                if (p.y <= y - 0.5 && p.y >= y - CLIMB * RUN) open.add(new Node(u, v, (int) p.y, CANYON, o, n.cost + RUN, 0, n));
            }
            // straight on, along a wide joint and where the rock is weak it goes more easily
            double cost = RUN * (0.7 + 0.8 * luck(u + n.u, v + n.v, 5 + Math.floorDiv(n.y, 12))) * (fault || rock.joints((x + px) / 2, (z + pz) / 2) > 0 ? 0.7 : 1);
            // (as steep as the beds it follows there, and level where it has come to the water)
            int q = Math.max(n.y - LEAST_FALL - (int) ((MOST_FALL + 1 - LEAST_FALL) * luck((u + n.u) / 6, (v + n.v) / 6, 900 + Math.floorDiv(n.y, 24))), Math.min(n.y, goal - 4));
            add(n, u, v, q, CANYON, cost, goal, open, done);
        }
        if (n.by != CANYON) return;
        double here = luck(n.u, n.v, 40 + Math.floorDiv(n.y, 20));
        if (here < ELSEWHERE || fault || rock.joints(x, z) > 1) for (int f = 0; f < DROPS.length; f++) {
            int fall = DROPS[f] + (int) (6 * luck(n.u, n.v, 80 + f));
            if (n.y - fall < goal - 1 || fall > DROPS[0] + 60 * luck(n.u, n.v, 77)) break;
            add(n, n.u, n.v, n.y - fall, SHAFT, 12 + 0.3 * fall + 10 * here, goal, open, done);
        }
        // a bed that does not dissolve: a narrow crack through it, if it is thin
        if (rock.soluble(x, y - 8, z)) return;
        for (int fall = 10; fall <= BED; fall += 2) {
            int q = n.y - fall;
            if (q < goal || !rock.soluble(x, q, z) || !rock.soluble(x, q - 3, z)) continue;
            add(n, n.u, n.v, q, CRACK, 60 + 2 * fall, goal, open, done);
            return;
        }
    }

    private static void add(Node n, int u, int v, int y, int by, double cost, int goal, PriorityQueue<Node> open, Map<Long, Double> done) {
        Node o = new Node(u, v, y, by, -1, n.cost + cost, PULL * Math.max(0, y - goal), n);
        Double known = done.get(o.key());
        if (known == null || known > o.cost) open.add(o);
    }

    /** Where a way goes on too narrow to follow, from its last place, or null. */
    private double[] narrow(Node n) {
        double x = x(n.u, n.v), z = z(n.u, n.v);
        for (int d = 0; d < 4; d++) {
            double s = d % 2 == 0 ? 6 : -6, px = x + s * along[d / 2 * 2], pz = z + s * along[d / 2 * 2 + 1];
            if ((px - x) * (x(n.from.u, n.from.v) - x) + (pz - z) * (z(n.from.u, n.from.v) - z) <= 9 && clear(x, n.y, z, px, n.y - 3, pz, true)) return new double[]{px, n.y - 3, pz};
        }
        return null;
    }

    /** Where a way ends under water, from its last place: two places, or null. */
    private double[][] sump(Node n) {
        double x = x(n.u, n.v), z = z(n.u, n.v);
        for (int d = 0; d < 5; d++) {
            // (straight on if it can)
            int du = d == 0 ? n.u - n.from.u : d == 1 ? 1 : d == 2 ? -1 : 0, dv = d == 0 ? n.v - n.from.v : d == 3 ? 1 : d == 4 ? -1 : 0;
            double ax = x + 9 * (du * along[0] + dv * along[2]), az = z + 9 * (du * along[1] + dv * along[3]), bx = x + 20 * (du * along[0] + dv * along[2]), bz = z + 20 * (du * along[1] + dv * along[3]);
            if (clear(x, n.y, z, ax, water - 1.5, az, true) && clear(ax, water - 1.5, az, bx, water - 5, bz, true)) return new double[][]{{ax, water - 1.5, az}, {bx, water - 5, bz}};
        }
        return null;
    }

    /** The way that is laid. */
    private List<Node> path;
    /** Whether the drops of a way are being split and joined: the ways round its shafts are looked for there. */
    private boolean spreading;

    /** Whether a way round a shaft or a winding one would come under or over the way it belongs to. */
    private boolean own(double x, double y, double z) {
        for (int k = 1; k < path.size(); k++) {
            Node a = path.get(k - 1), b = path.get(k);
            if (b.join < 0 && !(a.u == b.u && a.v == b.v) && near(x(a.u, a.v), a.y, z(a.u, a.v), x(b.u, b.v), b.y, z(b.u, b.v), x, y, z, 4.2)) return true;
        }
        for (int k = 0; k < 9; k += 3) if (near(in[k], in[k + 1], in[k + 2], in[k + 3], in[k + 4], in[k + 5], x, y, z)) return true;
        // (and those laid before it: two may leave and come back at one place)
        for (int i = made; i < places.size(); i++) {
            Place a = places.get(i), b = a.small && a.to >= 0 && a.to < places.size() ? places.get(a.to) : null;
            if (b != null && near(a.x, a.y, a.z, b.x, b.y, b.z, x, y, z, 4.2)) return true;
        }
        return false;
    }

    /** Makes the places of a way that was found, with the ways round its shafts. */
    private boolean lay(List<Node> path) {
        this.path = path;
        int first = places.size(), last = -1;
        List<double[]> fresh = new ArrayList<>();   // {place, u, v} of the canyon
        for (int k = 0; k < 9; k += 3) {
            last = place(last, in[k], in[k + 1], in[k + 2], ENTRANCE);
            places.get(last).small = true;
        }
        for (int i = 0; i < path.size(); i++) {
            Node n = path.get(i), on = i + 1 < path.size() ? path.get(i + 1) : null;
            if (n.join >= 0) {
                places.get(last).to = n.join;
                break;
            }
            double x = x(n.u, n.v), z = z(n.u, n.v), y = n.y;
            if (on != null && on.by == SHAFT && on.y < n.y - ROUND_FROM && i > 0 && i + 2 < path.size()) {
                // the shaft, and round it: from a little before it to a little behind it
                Node before = path.get(i - 1), after = path.get(i + 2);
                double[] a = beside(x, y, z, x(before.u, before.v), before.y, z(before.u, before.v)), b = beside(x, on.y, z, x(after.u, after.v), after.y, z(after.u, after.v));
                double[] round = round(a, b, x, z);
                if (round != null) {
                    last = place(last, a[0], a[1], a[2], CANYON);
                    int from = last, top = place(last, x, y, z, SHAFT), foot = place(top, x, on.y, z, CANYON), behind = place(foot, b[0], b[1], b[2], CANYON);
                    int c = places.size();
                    places.add(new Place(a[0], a[1], a[2], CANYON));
                    for (int k = 0; k < round.length; k += 3) places.add(new Place(round[k], round[k + 1], round[k + 2], CANYON));
                    for (int k = c; k < places.size(); k++) {
                        places.get(k).small = true;
                        places.get(k).to = k + 1 < places.size() ? k + 1 : behind;
                    }
                    last = behind;
                    i++;   // (its foot is made)
                    continue;
                }
                // no room for one: down a winding canyon instead
                last = place(last, x, y, z, CANYON);
                last = winding(last, on.turns, x, y, z, on.y, true, CANYON);
                if (last < 0) {
                    while (places.size() > first) places.remove(places.size() - 1);
                    return false;
                }
                continue;
            }
            last = place(last, x, y, z, on == null || on.join >= 0 || on.by == ENTRANCE ? CANYON : on.by);
            if (on == null) {
                double[][] s = n.y <= Math.floor(water) + 4 ? sump(n) : null;
                if (s == null) {
                    double[] t = narrow(n);
                    places.get(last).by = CRACK;
                    last = place(last, t[0], t[1], t[2], CRACK);
                } else {
                    last = place(last, s[0][0], s[0][1], s[0][2], SUMP);
                    last = place(last, s[1][0], s[1][1], s[1][2], SUMP);
                }
            } else if (on.by == CRACK) {
                last = winding(last, on.turns, x, y, z, on.y, false, CRACK);
                if (last < 0) {
                    while (places.size() > first) places.remove(places.size() - 1);
                    return false;
                }
            } else if (n.by == CANYON && on.by == CANYON) fresh.add(new double[]{last, n.u, n.v});
        }
        if (!afoot(first)) {
            while (places.size() > first) places.remove(places.size() - 1);
            return false;
        }
        for (double[] f : fresh) net.computeIfAbsent((long) (int) f[1] << 32 | (int) f[2] & 0xffffffffL, q -> new ArrayList<>()).add((int) f[0]);
        sinks.add(first);
        made = places.size();
        return true;
    }

    /** How often passages are made a little wider or narrower, higher or lower, until one can walk through. */
    private static final int ALTERED = 12;

    /**
     * Gives the passages of a cave their sizes, so that one gets from each to the next on foot. (On blocks a corner of steep narrow ones is
     * shut now and then by a step of two, on made-up windings once in 400; other sizes nearly always help.) False if they do not.
     */
    private boolean afoot(int first) {
        int n = places.size();
        Piece[] all = new Piece[n];
        for (int i = 0; i < first; i++) all[i] = piece(i);
        for (int i = first; i < n; i++) {
            size(i, 0);
            all[i] = piece(i);
        }
        boolean[] altered = new boolean[n];
        for (int k = 1; k <= ALTERED; k++) {
            boolean shut = false;
            java.util.Arrays.fill(altered, false);
            for (int i = first; i < n; i++) {
                Place p = places.get(i);
                if (!walked(i) || !walked(p.to) || leads(all, i, p.to)) continue;
                shut = altered[i] = altered[p.to] = true;
            }
            if (!shut) return true;
            for (int i = first; i < n; i++) if (altered[i]) {
                size(i, k);
                all[i] = piece(i);
            }
        }
        return false;
    }

    /** Whether one is to go from a place to the next on foot. */
    private boolean walked(int i) {
        Place p = places.get(i);
        return p.to >= 0 && (p.by == CANYON || p.by == ENTRANCE || p.by == CRACK && p.small);
    }

    private boolean leads(Piece[] all, int a, int b) {
        List<Piece> about = new ArrayList<>();
        double x = all[a].bx(), z = all[a].bz();
        for (Piece p : all) if (p != null && Math.min(p.ax(), p.bx()) < x + 16 && Math.max(p.ax(), p.bx()) > x - 16 && Math.min(p.az(), p.bz()) < z + 16 && Math.max(p.az(), p.bz()) > z - 16) about.add(p);
        return feet.leads(all[a], all[b], about);
    }

    private final CaveAfoot feet = new CaveAfoot();

    /** The passage that leads on from a place, or null: at an end, and in the water. */
    private Piece piece(int i) {
        Place p = places.get(i);
        if (p.to < 0 || p.half == 0) return null;
        Place q = places.get(p.to);
        return new Piece(p.by == SHAFT ? CaveNet.Kind.SHAFT : CaveNet.Kind.CANYON, 0, p.x, p.y, p.z, q.x, q.y, q.z, p.half, p.high, 0, Double.NaN);
    }

    /** How wide and high it is there, chosen by chance: the {@code k}th choice. */
    private void size(int i, int k) {
        Place p = places.get(i);
        double a = luck(i, k, 50), b = luck(i, k, 51);
        if (p.by == SUMP) return;
        if (p.by == SHAFT) p.half = p.high = 1.5 + 1.2 * a;
        else if (p.small) {
            p.half = 1.3 + 0.5 * a;
            p.high = 1.8 + 0.5 * b;
        } else if (p.by == CRACK) {
            p.half = 0.9;
            p.high = 1.6;
        } else {
            p.half = 1.1 + 0.8 * a;
            p.high = 2.2 + 2.3 * b;
        }
    }

    private int place(int last, double x, double y, double z, int by) {
        // (two places at one point make no passage)
        if (last >= 0) {
            Place p = places.get(last);
            if (Math.abs(p.x - x) + Math.abs(p.y - y) + Math.abs(p.z - z) < 1e-9) {
                p.by = by;
                return last;
            }
            p.to = places.size();
        }
        places.add(new Place(x, y, z, by));
        return places.size() - 1;
    }

    /** The place some blocks away from a shaft at (x, y, z) on the way to the next one. */
    private static double[] beside(double x, double y, double z, double tx, double ty, double tz) {
        double l = Math.hypot(tx - x, tz - z), t = l == 0 ? 0 : Math.min(0.5, BESIDE / l);
        return new double[]{x + t * (tx - x), y + t * (ty - y), z + t * (tz - z)};
    }

    /**
     * A way from a down to b that one can climb and that keeps away from a shaft at (x, z): past it on one side where the canyon goes
     * straight on, round its outer side where that turns, all round it where that goes back. Its corners, or null.
     */
    private double[] round(double[] a, double[] b, double x, double z) {
        double ax = a[0] - x, az = a[2] - z, bx = b[0] - x, bz = b[2] - z, la = Math.hypot(ax, az), lb = Math.hypot(bx, bz);
        if (la < 3 || lb < 3) return null;
        // the way the canyon comes, and which way it goes on: 1 straight, 0 aside, -1 back
        double dx = -ax / la, dz = -az / la, on = (dx * bx + dz * bz) / lb;
        for (int k = 0; k < 6; k++) {
            double s = k % 2 == 0 ? 1 : -1, ex = -s * dz, ez = s * dx;
            if (Math.abs(on) <= 0.7 && ex * bx + ez * bz > 0) continue;
            for (double l = 5 + 3 * (k / 2); l < Math.max(24, 0.75 * (a[1] - b[1])); l += 2) {
                double[] p = on > 0.7 ? new double[]{a[0], a[2], a[0] + l * ex, a[2] + l * ez, b[0] + l * ex, b[2] + l * ez, b[0], b[2]}
                        : on > -0.7 ? new double[]{a[0], a[2], a[0] + l * ex, a[2] + l * ez, x + l * (dx + ex), z + l * (dz + ez), b[0] + l * dx, b[2] + l * dz, b[0], b[2]}
                        : new double[]{a[0], a[2], a[0] + l * ex, a[2] + l * ez, x + l * (dx + ex), z + l * (dz + ez), x + l * (dx - ex), z + l * (dz - ez), b[0] - l * ex, b[2] - l * ez, b[0], b[2]};
                double[] out = walk(p, a[1], b[1], x, z);
                if (out == STEEP) continue;
                if (out != null) return out;
                break;
            }
        }
        return null;
    }

    private static final double[] STEEP = {};

    /** The corners p (x and z of each) with their heights, evenly down from one height to another: {@link #STEEP}, or null where there is no room. */
    private double[] walk(double[] p, double from, double to, double x, double z) {
        int n = p.length / 2 - 1;
        double all = 0, gone = 0;
        for (int k = 0; k < n; k++) all += Math.hypot(p[2 * k + 2] - p[2 * k], p[2 * k + 3] - p[2 * k + 1]);
        double slope = (from - to) / all;
        if (slope > CLIMB) return STEEP;
        double[] out = new double[3 * (n - 1)];
        for (int k = 0; k < n; k++) {
            double px = p[2 * k], pz = p[2 * k + 1], qx = p[2 * k + 2], qz = p[2 * k + 3], l = Math.hypot(qx - px, qz - pz), py = from - slope * gone, qy = py - slope * l;
            gone += l;
            // (not under or over the canyon either, also where it leaves that and comes back)
            if (k < n - 1 && own(qx, qy, qz) || k == 0 && own(px + 5 / l * (qx - px), py - 5 * slope, pz + 5 / l * (qz - pz)) || k == n - 1 && own(qx + 5 / l * (px - qx), qy + 5 * slope, qz + 5 / l * (pz - qz))) return null;
            if (!away(px, pz, qx, qz, x, z) || !clear(px, py, pz, qx, qy, qz, true)) return null;
            if (k < n - 1) {
                out[3 * k] = qx;
                out[3 * k + 1] = qy;
                out[3 * k + 2] = qz;
            }
        }
        return out;
    }

    /** Whether the way from p to q keeps 4 blocks from a shaft. */
    private static boolean away(double px, double pz, double qx, double qz, double x, double z) {
        double dx = qx - px, dz = qz - pz, l = dx * dx + dz * dz, t = l == 0 ? 0 : Math.max(0, Math.min(1, ((x - px) * dx + (z - pz) * dz) / l));
        return Math.hypot(px + t * dx - x, pz + t * dz - z) >= 4;
    }

    /** Once round along both sets of joints from a place down to height {@code low} below it: x and z of the corners; null if there is no room. */
    private double[] wound(int d, double x, double y, double z, double low, boolean dissolves) {
        double fall = (y - low) / 4, side = Math.max(5, fall / CLIMB), s = (d & 1) == 0 ? side : -side, t = (d & 2) == 0 ? side : -side;
        int one = (d & 4) == 0 ? 0 : 2, two = 2 - one;
        double[] p = {x, z, x + s * along[one], z + s * along[one + 1], x + s * along[one] + t * along[two], z + s * along[one + 1] + t * along[two + 1], x + t * along[two], z + t * along[two + 1], x, z};
        for (int k = 0; k < 8; k += 2) {
            double over = y - k / 2 * fall, under = over - fall;
            if (dissolves) {
                if (!clear(p[k], over, p[k + 1], p[k + 2], under, p[k + 3], true)) return null;
            } else if (!rock.under(p[k + 2], under, p[k + 3]) || taken(p[k + 2], under, p[k + 3]) || taken((p[k] + p[k + 2]) / 2, over - fall / 2, (p[k + 1] + p[k + 3]) / 2)) return null;
        }
        return p;
    }

    /** Winds down from a place to height {@code low} below it in one of the turns there is room for; the last place, or -1. */
    private int winding(int from, int turns, double x, double y, double z, double low, boolean dissolves, int by) {
        double fall = (y - low) / 4;
        for (int d = 0; d < 8; d++) {
            double[] p = (turns >> d & 1) == 0 ? null : wound(d, x, y, z, low, dissolves);
            if (p == null || own(p[2], y - fall, p[3]) || own(p[4], y - 2 * fall, p[5]) || own(p[6], y - 3 * fall, p[7])) continue;
            int last = from;
            places.get(last).by = by;
            for (int k = 1; k <= 4; k++) {
                places.get(last).small = true;
                last = place(last, p[2 * k], k == 4 ? low : y - k * fall, p[2 * k + 1], k == 4 ? CANYON : by);
            }
            return last;
        }
        return -1;
    }
}
