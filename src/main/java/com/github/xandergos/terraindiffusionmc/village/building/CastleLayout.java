package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.Castles;
import com.github.xandergos.terraindiffusionmc.village.Castles.Place;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Where the parts of a castle stand on its ground: wards with their walls, gates, towers, stairs to the wall walk, buildings.
 * Everything is worked out for the largest size the ground carries; each part knows the stage it comes with and the stage it
 * goes with, so that a castle can grow with its town without anything moving.
 *
 * <p><b>Outlines.</b> A ward is a convex figure whose sides run straight along the blocks or shift by one block in every four,
 * so that no wall breaks up into ribs. It starts at the point worth holding and pushes out, block by block, the side that wins the best ground:
 * level with the ward, not steep, within the ground meant for it. So it ends by itself where a spur falls away, stretches along a
 * ridge and stays small on a crag; where it would run out into a point on a narrow crest, a wall across ends it. Wards overlap; a wall is only built where it is an outer edge, so they join without a gap.
 *
 * <p>Coordinates are columns of the castle's own rectangle, heights are those of the world.
 */
final class CastleLayout {
    /** Blocks from one shift of a slanting side to the next. */
    static final int RUN = 4;
    /** Normals of 16 directions, turning from +x towards +z; those at 45 degrees are not used, they would make a saw. */
    static final int[][] N = {{1, 0}, {RUN, 1}, {1, 1}, {1, RUN}, {0, 1}, {-1, RUN}, {-1, 1}, {-RUN, 1}, {-1, 0}, {-RUN, -1}, {-1, -1}, {-1, -RUN}, {0, -1}, {1, -RUN}, {1, -1}, {RUN, -1}};
    static final int NEVER = 99;

    private static final double[] LEN = new double[16];

    static {
        for (int k = 0; k < 16; k++) LEN[k] = Math.hypot(N[k][0], N[k][1]);
    }

    static double len(int k) { return LEN[k]; }

    /** How the edge of a ward is built. */
    enum Edge { CURTAIN, PALISADE, FENCE }

    /** One straight side: from (x0, z0) to (x1, z1), stations {@code first} to {@code first + n - 1} counted along the longer axis. */
    record Side(int k, double x0, double z0, double x1, double z1, int first, int n) {
        boolean alongX() { return Math.abs(N[k][1]) >= Math.abs(N[k][0]); }

        /** Way along the side in which the stations count. */
        int sign() { return alongX() ? -Integer.signum(N[k][1]) : Integer.signum(N[k][0]); }

        double length() { return Math.hypot(x1 - x0, z1 - z0); }
    }

    /** The way in through a side: middle column of the wall line, half width of the passage, direction out, level of the way. */
    static final class Gate {
        int x, z, half, y, from, until = NEVER;
        /** 0 an arch in the wall, 1 a square tower over the way, 2 between two round towers, 3 posts in a palisade. */
        int kind;
        Direction out;
        Side side;
        /** Whether a small walled court lies before it, beyond the ditch. */
        boolean fore;

        int at(int dx, int dz) { return dx * out.getStepX() + dz * out.getStepZ(); }

        /** Blocks before the wall line (outwards) and to the right of the middle, of a column. */
        int o(int px, int pz) { return at(px - x, pz - z); }

        int a(int px, int pz) { Direction r = out.getClockWise(); return (px - x) * r.getStepX() + (pz - z) * r.getStepZ(); }

        /** Outer half width of the whole gate. */
        int wide() { return switch (kind) { case 0 -> half + 1; case 1 -> half + 3; case 2 -> half + 9; default -> half + 1; }; }
    }

    static final class Ward {
        int no, from, until = NEVER, ax, az, area, thick = 3, high = 9, ref;
        Edge edge = Edge.CURTAIN;
        final int[] c = new int[16];
        final boolean[] on = new boolean[16];
        List<Side> sides = List.of();
        Gate gate;
        /** Whether the wall walk has a roof. */
        boolean covered;
        /** Walking level of the wall by station. */
        int[] walk;
        int stations;
        final List<Flight> flights = new ArrayList<>();

        /** Blocks from a column inwards to the nearest side; below 0 outside. */
        double depth(int x, int z) {
            double m = 1e9;
            for (Side s : sides) m = Math.min(m, (c[s.k] - N[s.k][0] * (x - ax) - N[s.k][1] * (z - az)) / len(s.k));
            return m;
        }

        boolean in(int x, int z) {
            for (Side s : sides) if (N[s.k][0] * (x - ax) + N[s.k][1] * (z - az) > c[s.k]) return false;
            return true;
        }

        Side side(int x, int z) {
            Side b = null;
            double m = 1e9;
            for (Side s : sides) {
                double q = (c[s.k] - N[s.k][0] * (x - ax) - N[s.k][1] * (z - az)) / len(s.k);
                if (q < m - 1e-9) { m = q; b = s; }
            }
            return b;
        }

        int station(int x, int z) { return station(side(x, z), x, z); }

        int station(Side s, int x, int z) {
            int i = s.alongX() ? (x - (int) Math.round(s.x0)) * s.sign() : (z - (int) Math.round(s.z0)) * s.sign();
            return s.first + Math.max(0, Math.min(s.n - 1, i));
        }

        int walk(int x, int z) { return walk[station(x, z)]; }

        boolean lives(int stage) { return stage >= from && stage < until; }

        /** Works out the corners from the half planes; sides that no longer show are dropped. */
        void corners() {
            while (true) {
                List<Integer> ks = new ArrayList<>();
                for (int k = 0; k < 16; k++) if (on[k]) ks.add(k);
                int m = ks.size();
                double[][] v = new double[m][];
                for (int i = 0; i < m; i++) v[i] = cross(ks.get(i), ks.get((i + 1) % m));
                int gone = -1;
                for (int i = 0; i < m && gone < 0; i++) {
                    double[] p = v[(i + m - 1) % m], q = v[i];
                    int k = ks.get(i);
                    if (p == null || q == null) continue;
                    if ((q[0] - p[0]) * -N[k][1] + (q[1] - p[1]) * N[k][0] < 0.5) gone = k;
                }
                if (gone >= 0 && m > 3) { on[gone] = false; continue; }
                List<Side> l = new ArrayList<>();
                int at = 0;
                for (int i = 0; i < m; i++) {
                    double[] p = v[(i + m - 1) % m], q = v[i];
                    Side s = new Side(ks.get(i), p[0] + ax, p[1] + az, q[0] + ax, q[1] + az, at, 0);
                    int n = 1 + (int) Math.abs(s.alongX() ? Math.round(s.x1) - Math.round(s.x0) : Math.round(s.z1) - Math.round(s.z0));
                    l.add(new Side(s.k, s.x0, s.z0, s.x1, s.z1, at, n));
                    at += n;
                }
                sides = l;
                stations = at;
                return;
            }
        }

        private double[] cross(int i, int j) {
            double det = N[i][0] * N[j][1] - N[i][1] * N[j][0];
            if (Math.abs(det) < 1e-9) return null;
            return new double[]{(c[i] * N[j][1] - c[j] * N[i][1]) / det, (N[i][0] * c[j] - N[j][0] * c[i]) / det};
        }

        Side of(int k) {
            for (Side s : sides) if (s.k == k) return s;
            return null;
        }

        int[] box() {
            double a = 1e9, b = 1e9, e = -1e9, f = -1e9;
            for (Side s : sides) { a = Math.min(a, s.x0); b = Math.min(b, s.z0); e = Math.max(e, s.x0); f = Math.max(f, s.z0); }
            return new int[]{(int) Math.floor(a), (int) Math.floor(b), (int) Math.ceil(e), (int) Math.ceil(f)};
        }
    }

    enum Form { ROUND, SQUARE, EIGHT }

    /** What a tower ends in: battlements under the sky, a roof over them, a jutting crown on corbels. */
    enum Head { OPEN, ROOFED, CROWN, CROWN_ROOFED }

    static final class Tower {
        int x, z, r, wall = 2, from, until = NEVER;
        Form form = Form.ROUND;
        Head head = Head.OPEN;
        /** The one that was there first, where the holder lives. */
        boolean great;
        Ward ward;
        /** Level of the door to the yard, of the wall walk it joins (or -1), and of its platform. */
        int floor, walk = Integer.MIN_VALUE, top;
        /** Leans in towards the top (mud brick); stands beside a gate. */
        boolean taper, gate;

        boolean in(int px, int pz) { return in(px, pz, r); }

        boolean in(int px, int pz, double q) {
            int dx = Math.abs(px - x), dz = Math.abs(pz - z);
            return switch (form) {
                case SQUARE -> Math.max(dx, dz) <= q;
                case EIGHT -> Math.max(dx, dz) <= q && dx + dz <= q * 1.45 + 0.2;
                default -> dx * dx + dz * dz <= (q + 0.45) * (q + 0.45);
            };
        }

        /** The room within the walls. */
        boolean inner(int px, int pz) { return in(px, pz, r - wall); }

        boolean lives(int stage) { return stage >= from && stage < until; }
    }

    /** Stairs from the yard up to the wall walk: along a side from station {@code s0} in steps of {@code dir}, {@code n} steps from level {@code y}. */
    record Flight(Side side, int s0, int dir, int n, int y) {
        /** Step number of a station, or -1. {@code n} and {@code n + 1} are the landing. */
        int step(int st) { int i = (st - s0) * dir; return i < 0 || i > n + 1 ? -1 : i; }
    }

    /** What a building in the ward is for. */
    enum Use { HALL, CHAPEL, QUARTERS, STABLE, KITCHEN, STORE, SMITHY, WELL, SHED, LODGING, ARMOURY, GUARDROOM }

    /** A building in a ward: its rectangle, front, level. */
    static final class House {
        Use use;
        int x, z, w, d, y, from, until = NEVER, variant, floors = 1;
        /** The design it is drawn with, or null for one of the castle's own. */
        BuildingType type;
        Direction front;
        Ward ward;

        int sx() { return front.getAxis() == Direction.Axis.Z ? w : d; }

        int sz() { return front.getAxis() == Direction.Axis.Z ? d : w; }

        boolean in(int px, int pz, int m) { return px >= x - m && pz >= z - m && px < x + sx() + m && pz < z + sz() + m; }

        boolean lives(int stage) { return stage >= from && stage < until; }

        int no;
    }

    // ================================================================================================= input

    final Castles.Site s;
    final Palette pal;
    final int w, d;
    /** The point it grows from. */
    private int cx, cz;
    /** Walking level of the natural ground, and whether a column holds water. */
    final short[] g;
    final boolean[] wet;
    private final byte[] use;
    private final float[] steep;
    final long seed;
    /** Largest stage there is room for. */
    int most;
    final List<Ward> wards = new ArrayList<>();
    final List<Tower> towers = new ArrayList<>();
    final List<House> houses = new ArrayList<>();
    Tower keep;
    /** Direction (of the 16) that looks to the neck, on an axis. */
    final double neck;
    /** 0 poor, 1 common, 2 rich. */
    final int wealth;
    final boolean water;
    /** What is tried where the ground lets the castle not grow as it might, or its way goes far round: 0 the gates towards the neck, 1 towards the road, 2 the first gate on the next best side, 3 a wide ward in place of the first, 4 the first gate on the third best side. */
    private final int form;
    /** What is done where a yard would run out into a point: 0 nothing, 1 a wall across cuts the point off, 2 the ward grows once more and that side of it only as far as there is width. */
    private final int ends;

    CastleLayout(Castles.Site s, Palette pal, int x0, int z0, int w, int d, short[] g, boolean[] wet, int form, int ends) {
        this.form = form;
        this.ends = ends;
        busy = new byte[2][w * d];
        this.s = s;
        this.pal = pal;
        this.w = w;
        this.d = d;
        this.g = g;
        this.wet = wet;
        this.cx = s.x() - x0;
        this.cz = s.z() - z0;
        this.seed = s.of().seed();
        this.neck = s.neck();
        this.wealth = s.of().wealth() < 0.33 ? 0 : s.of().wealth() < 0.7 ? 1 : 2;
        this.water = s.place() == Place.WATER;
        use = new byte[w * d];
        steep = new float[w * d];
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            int i = z * w + x, q = s.ground() == null ? 0 : s.ground().at(x + x0, z + z0);
            use[i] = s.ground() == null ? 2 : q < 0 ? 0 : s.ground().use()[q];
            steep[i] = Math.max(Math.abs(ground(x + 2, z) - ground(x - 2, z)), Math.abs(ground(x, z + 2) - ground(x, z - 2))) / 4f;
        }
    }

    boolean has(int x, int z) { return x >= 0 && z >= 0 && x < w && z < d; }

    int ground(int x, int z) { return g[Math.max(0, Math.min(d - 1, z)) * w + Math.max(0, Math.min(w - 1, x))]; }

    double roll(int n) { return (Kit.mix(seed ^ 0x43A57L, n) >>> 11) * 0x1.0p-53; }

    int pick(int n, int of) { return (int) (roll(n) * of); }

    static double cos(double a, double b) { return Math.cos(a - b); }

    static double angle(int k) { return Math.atan2(N[k][1], N[k][0]); }

    static Direction axis(int k) { return switch (k) { case 0 -> Direction.EAST; case 4 -> Direction.SOUTH; case 8 -> Direction.WEST; default -> Direction.NORTH; }; }

    // ================================================================================================= outlines

    private static final double SHUT = 1e6;

    private double pay(int x, int z, int ref) {
        if (!has(x, z) || x < 6 || z < 6 || x >= w - 6 || z >= d - 6) return SHUT;
        int i = z * w + x;
        if (wet[i] || use[i] == 0) return SHUT;
        double h = g[i] - ref;
        return (use[i] == 2 ? 0 : 0.8) + 0.055 * h * h * (h < 0 ? 1.25 : 0.8) + 5 * Math.max(0, steep[i] - 0.4);
    }

    /** Grows a ward from its anchor to about {@code target} blocks; {@code within}: ground that others hold already, which costs and counts nothing. */
    private Ward grow(int ax, int az, boolean[] may, int[] most, int target, int ref, double limit, int salt, List<Ward> within) {
        Ward q = new Ward();
        q.ax = ax;
        q.az = az;
        q.ref = ref;
        double[] bias = new double[16];
        boolean[] shut = new boolean[16];
        for (int k = 0; k < 16; k++) {
            q.on[k] = may[k];
            q.c[k] = (int) Math.round(4 * len(k));
            bias[k] = 1.6 * roll(salt + k);
        }
        int area = 0;
        for (int z = -5; z <= 5; z++) for (int x = -5; x <= 5; x++) if (holds(q, ax + x, az + z, -1) && free(within, ax + x, az + z)) { area++; if (pay(ax + x, az + z, ref) >= SHUT) return null; }
        double round = Math.sqrt(target / Math.PI);
        double[] cost = new double[16];
        int[] wins = new int[16];
        boolean[] stale = new boolean[16];
        Arrays.fill(stale, true);
        while (area < target) {
            int best = -1;
            for (int k = 0; k < 16; k++) {
                if (!q.on[k] || shut[k]) continue;
                int step = Math.max(1, (int) Math.round(len(k)));
                if (q.c[k] + step > most[k]) { shut[k] = true; continue; }
                if (stale[k]) {
                    double sum = 0;
                    int n = 0, bad = 0, all = 0, own = 0;
                    for (int t = 1 - step; t <= step; t++) {
                        int v = q.c[k] + t, a = N[k][0], b = N[k][1], px = Math.abs(a) == 1 ? a * v : 0, pz = Math.abs(a) == 1 ? 0 : b * v;
                        for (int j = -90; j <= 90; j++) {
                            int x = ax + px - b * j, z = az + pz + a * j;
                            if (!holds(q, x, z, k)) continue;
                            if (t <= 0) { own++; continue; }
                            all++;
                            if (!free(within, x, z)) continue;
                            double e = pay(x, z, ref);
                            n++;
                            if (e >= SHUT) bad++; else sum += Math.min(e, 25);
                        }
                    }
                    if (all == 0 && own == 0) { cost[k] = SHUT; stale[k] = false; continue; }   // cuts nothing off, until a neighbour moves
                    boolean poor = bad * 8 > n || n > 0 && sum / n > limit;
                    if (poor && (n > 6 || bad > 2)) { shut[k] = true; continue; }
                    cost[k] = n == 0 ? 0.3 : poor ? 2 * limit : sum / n;   // a few bad blocks do not end a side that has hardly begun
                    wins[k] = n;
                    stale[k] = false;
                }
                double far = q.c[k] / len(k) / round, c = cost[k] + bias[k] + 1.1 * far * far;
                if (c < SHUT && (best < 0 || c < cost(best, cost, bias, q, round))) best = k;
            }
            if (best < 0) break;
            q.c[best] += Math.max(1, (int) Math.round(len(best)));
            area += wins[best];
            for (int o = -4; o <= 4; o++) stale[(best + o) & 15] = true;
        }
        q.area = area;
        q.corners();
        return q;
    }

    private static double cost(int k, double[] cost, double[] bias, Ward q, double round) {
        double far = q.c[k] / len(k) / round;
        return cost[k] + bias[k] + 1.1 * far * far;
    }

    private static boolean holds(Ward q, int x, int z, int but) {
        for (int k = 0; k < 16; k++) if (k != but && q.on[k] && N[k][0] * (x - q.ax) + N[k][1] * (z - q.az) > q.c[k]) return false;
        return true;
    }

    private static boolean free(List<Ward> l, int x, int z) {
        for (Ward o : l) if (o.in(x, z)) return false;
        return true;
    }

    /** Drops short sides; a neighbour then reaches a little further out. */
    private void prune(Ward q, double least, int keep) {
        for (int guard = 0; guard < 16 && q.sides.size() > 4; guard++) {
            Side b = null;
            int n = q.sides.size();
            for (int i = 0; i < n; i++) {
                Side s = q.sides.get(i);
                if (s.k == keep || s.length() >= least || b != null && s.length() >= b.length()) continue;
                if (((q.sides.get((i + 1) % n).k - q.sides.get((i + n - 1) % n).k) & 15) < 7) b = s;   // else its neighbours would meet far away
            }
            if (b == null) return;
            q.on[b.k] = false;
            q.corners();
        }
    }

    /** Two sides that close at less than this many degrees need an end of so many blocks between the walls. */
    static final int CLOSE = 50, END = 8;

    /**
     * Where a ward runs out into a point: the places in {@link Ward#sides} of two sides that close too sharply with too little room at their end, of all
     * such the two with the longest narrow piece; null where there are none. An end that lies within one of the {@code others} is no end.
     */
    static int[] point(Ward q, List<Ward> others) {
        int m = q.sides.size(), need = END + 2 * q.thick;
        int[] worst = null;
        double most = 0;
        for (int i = 0; i < m; i++) for (int skip = 1; skip < m - 1; skip++) {
            int j = (i + skip) % m;
            Side a = q.sides.get(i), b = q.sides.get(j);
            double close = 180 - Math.toDegrees(turn(a.k, b.k)), end = Math.hypot(a.x1 - b.x0, a.z1 - b.z0);
            if (close >= CLOSE || end >= need) continue;
            int x = (int) Math.floor((a.x1 + b.x0) / 2), z = (int) Math.floor((a.z1 + b.z0) / 2);
            boolean within = false;
            for (Ward o : others) within |= o != q && o.depth(x, z) > 2;
            double narrow = (need - end) / Math.max(0.01, Math.tan(Math.toRadians(close) / 2));
            if (!within && narrow > most) { most = narrow; worst = new int[]{i, j}; }
        }
        return worst;
    }

    /** Whether a yard runs out into a point at any stage. */
    boolean pointed() {
        for (int st = 0; st <= most; st++) {
            int now = st;
            List<Ward> l = wards.stream().filter(o -> o.lives(now)).toList();
            for (Ward q : l) if (point(q, l) != null) return true;
        }
        return false;
    }

    /** By how much a wall turns from one direction to another, 0 to pi; below 0 where that is more than half round. */
    private static double turn(int a, int b) { return Math.atan2(N[a][0] * N[b][1] - N[a][1] * N[b][0], N[a][0] * N[b][0] + N[a][1] * N[b][1]); }

    /** The direction for a wall across between two sides of a ward that run out into a point: the one that looks most along the crest; -1 where there is none. */
    private static int across(Ward q, int[] point) {
        int a = q.sides.get(point[0]).k, b = q.sides.get(point[1]).k, best = -1;
        double mid = angle(a) + turn(a, b) / 2, most = -1;
        for (int k = a + 1 & 15; k != b; k = k + 1 & 15) if ((k & 3) != 2 && cos(angle(k), mid) > most) { most = cos(angle(k), mid); best = k; }
        return best;
    }

    private static Ward copy(Ward q) {
        Ward t = new Ward();
        t.ax = q.ax;
        t.az = q.az;
        t.thick = q.thick;
        t.area = q.area;
        System.arraycopy(q.c, 0, t.c, 0, 16);
        System.arraycopy(q.on, 0, t.on, 0, 16);
        t.corners();
        return t;
    }

    /**
     * {@link #grow}, but where the ward would run out into a point it grows once more and that side goes only as far as the crest is wide enough, so that it
     * takes its ground elsewhere.
     */
    private Ward grown(int ax, int az, boolean[] may, int[] most, int target, int ref, double limit, int salt, List<Ward> within, int thick, double least) {
        int[] lim = most.clone();
        Ward last = null;
        for (int guard = 0; guard < 7; guard++) {
            Ward q = grow(ax, az, may, lim, target, ref, limit, salt, within);
            if (q == null || ends < 2) return last == null ? q : last;
            last = q;
            q.thick = thick;
            Ward t = copy(q);
            prune(t, least, -1);
            int[] e = point(t, within);
            int k = e == null ? -1 : across(t, e), near = k < 0 ? 0 : (int) Math.round(4 * len(k));   // (as far from the middle as a ward begins)
            if (k < 0 || !widen(t, k, END + 2 * thick, 400, -60) || t.c[k] >= lim[k]) return q;
            lim[k] = t.c[k];
            if (lim[k] >= near) continue;
            if (thick == 1) return q;   // (the first yard keeps its tower in the middle)
            // the crest is too narrow round the middle: the ward begins further back
            double back = (near - lim[k]) / len(k) + 1;
            int dx = -(int) Math.round(back * N[k][0] / len(k)), dz = -(int) Math.round(back * N[k][1] / len(k));
            for (int i = 0; i < 16; i++) lim[i] -= N[i][0] * dx + N[i][1] * dz;
            ax += dx;
            az += dz;
        }
        return last;
    }

    /**
     * Ends a ward with a wall across where it would run out into a point: along a narrow crest a short side costs next to nothing and is pushed on until
     * nothing is left of it, and a corner like that holds nobody. Not where the side of the gate, {@code keep}, would become shorter than {@code gate} blocks.
     *
     * @param room blocks the wall has to stay away from the ward's middle
     */
    private void blunt(Ward q, int keep, double gate, double room, List<Ward> others) {
        for (int guard = 0; guard < 4 && ends > 0; guard++) {
            int[] e = point(q, others);
            if (e == null) return;
            int k = across(q, e);
            Ward t = copy(q);
            if (k < 0 || !widen(t, k, END + 2 * q.thick, 400, (int) Math.ceil(room * len(k))) || keep >= 0 && (t.of(keep) == null || t.of(keep).length() < gate)) return;
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (q.in(x, z) && !t.in(x, z) && free(others, x, z)) q.area--;
            System.arraycopy(t.c, 0, q.c, 0, 16);
            System.arraycopy(t.on, 0, q.on, 0, 16);
            q.corners();
        }
    }

    /** Makes the side of the gate long enough by moving it inwards; false where the ward is too small for that. */
    private static boolean widen(Ward q, int k, double need) { return widen(q, k, need, 40, 5); }

    /** @param steps how often it may move; on a slanting side four steps make a block @param least how near it may come to the middle, in the same steps */
    private static boolean widen(Ward q, int k, double need, int steps, int least) {
        if (!q.on[k]) {   // a new face cut into the outline
            q.on[k] = true;
            q.c[k] = 200;
            int hi = 0;
            for (Side s : q.sides) hi = Math.max(hi, (int) Math.floor(Math.max(N[k][0] * (s.x0 - q.ax) + N[k][1] * (s.z0 - q.az), 0)));
            q.c[k] = hi;
        }
        for (int i = 0; i < steps; i++) {
            Ward t = new Ward();
            t.ax = q.ax; t.az = q.az;
            System.arraycopy(q.c, 0, t.c, 0, 16);
            System.arraycopy(q.on, 0, t.on, 0, 16);
            t.corners();
            Side s = t.of(k);
            if (s != null && s.length() >= need) { System.arraycopy(t.on, 0, q.on, 0, 16); q.corners(); return true; }
            if (--q.c[k] < least) return false;
        }
        return false;
    }

    // ================================================================================================= the whole

    /** Moves the middle to the best ground near by that has room for {@code half} blocks to every side: high, level, not far off. */
    private boolean anchor(int half) {
        int R = 44, n = 2 * (R + half) + 2, x0 = cx - R - half - 1, z0 = cz - R - half - 1;
        int[] bad = new int[n * n];   // sums over all cells before
        for (int z = 1; z < n; z++) for (int x = 1; x < n; x++) bad[z * n + x] = (pay(x0 + x, z0 + z, s.y()) >= SHUT ? 1 : 0) + bad[z * n + x - 1] + bad[(z - 1) * n + x] - bad[(z - 1) * n + x - 1];
        double best = -1e9;
        int bx = 0, bz = 0;
        for (int z = half + 1; z < n - half; z++) for (int x = half + 1; x < n - half; x++) {
            int a = x - half - 1, b = z - half - 1, e = x + half, f = z + half;
            if (bad[f * n + e] - bad[f * n + a] - bad[b * n + e] + bad[b * n + a] > 0) continue;
            double q = 0.4 * (ground(x0 + x, z0 + z) - s.y()) - 0.1 * Math.hypot(x0 + x - cx, z0 + z - cz) - 2 * steep[(z0 + z) * w + x0 + x];
            if (q > best) { best = q; bx = x0 + x; bz = z0 + z; }
        }
        if (best < -1e8) return false;
        cx = bx;
        cz = bz;
        return true;
    }

    /** Lays out all stages up to the largest; false where not even the first finds room. */
    boolean plan() {
        int want = Math.max(s.most(), s.size());
        if (!anchor(want > 0 ? 8 : 6) && !anchor(5)) return false;
        boolean flat = water || relief(cx, cz, 14) < 1.5 && relief(cx, cz, 28) < 3;
        boolean widens = want >= 2 && (form == 3 || roll(1) < (water || flat ? 0.55 : 0.25) && s.place() != Place.RIDGE);
        boolean[] may = directions(flat, 100);
        int[] free = new int[16];
        Arrays.fill(free, 400);
        int[] target = {230 + pick(2, 90), 950 + pick(3, 450), widens ? 1900 + pick(4, 900) : 1300 + pick(4, 800), 2300 + pick(5, 2000)};
        int ref = s.y();
        Ward a = null;
        if (want >= 1) {
            a = grown(cx, cz, may, free, target[1], ref, 3.4, 200, List.of(), 3, 6.5);
            if (a != null && a.area < 330) a = null;
        }
        if (a == null) want = 0;
        int kg = 0;
        if (a != null) {
            prune(a, 6.5, -1);
            kg = gateSide(a, form == 2 ? 1 : form == 4 ? 2 : 0);
            if (!widen(a, kg, 13)) { a = null; want = 0; }
            else {
                prune(a, 7, kg);
                blunt(a, kg, 13, -10, List.of());
                if (a.area < 330) { a = null; want = 0; }   // (too little is left)
            }
        }
        if (a == null) kg = gateSide(null);
        // the first tower and its yard
        keep = new Tower();
        keep.great = true;
        style(keep, 10);
        keep.r = want >= 2 ? 6 : wealth == 2 ? 5 + pick(6, 2) : 5;   // thicker than the wall towers
        if (keep.form == Form.ROUND && keep.r < 6 && want >= 2) keep.r = 6;
        keep.wall = keep.r > 5 ? 3 : 2;
        boolean[] eight = new boolean[16];
        for (int k = 0; k < 16; k++) eight[k] = (k & 3) != 2;
        if (a != null) {
            a.no = 1;
            a.from = 1;
            gate(a, kg, 1);
            if (!stand(a)) { a = null; want = 0; keep.r = 5; keep.wall = 2; }
        }
        if (a == null) {
            keep.x = cx;
            keep.z = cz;
        }
        Ward yard = grown(keep.x, keep.z, flat ? may : eight, limits(a, keep), target[0], ground(keep.x, keep.z), a == null ? 4.5 : 9, 300, List.of(), 1, 6);
        if (yard == null || yard.area < 150) { if (a == null) return false; yard = null; }
        if (yard != null) {
            prune(yard, 6, -1);
            // people go round the tower and carts stand in the yard: no side comes close to it
            int[] lim = limits(a, keep);
            for (int k = 0; k < 16; k++) if (yard.on[k]) yard.c[k] = Math.max(yard.c[k], Math.min(lim[k], (int) Math.ceil((keep.r + 4.5) * len(k))));
            yard.corners();
            yard.thick = 1;
            blunt(yard, -1, 0, keep.r + 2.5, List.of());
            yard.edge = wealth == 0 || roll(7) < 0.4 && pal.wooded() ? Edge.PALISADE : Edge.FENCE;
            if (!yardGate(yard, kg)) { if (a == null) return false; yard = null; }
        }
        if (yard != null) {
            yard.high = 3;
            yard.until = a == null ? NEVER : 1;
            yard.gate.until = yard.until;
            wards.add(yard);
        } else a.from = 0;   // no room for a yard of its own: the ward stands from the beginning
        towers.add(keep);
        if (a != null) wards.add(a);
        Ward last = a;
        if (want >= 2 && widens) {   // a wider ward in place of the first
            Ward b = grown(cx, cz, directions(flat, 120), free, target[2], ref, 3.4, 400, List.of(), 3, 9);
            if (b != null && b.area > 1100) {
                prune(b, 9, -1);
                int kb = gateSide(b);
                if (widen(b, kb, 21)) {
                    prune(b, 8, kb);
                    blunt(b, kb, 21, -10, List.of());
                    b.no = 2;
                    b.from = 2;
                    a.until = 2;
                    gate(b, kb, 2);
                    if (b.area > 1100 && gateFree(b)) { wards.add(b); last = b; } else { a.until = NEVER; widens = false; }
                } else widens = false;
            } else widens = false;
        }
        for (int st = widens ? 3 : 2; st <= want; st++) {
            Ward b = before(last, st, target[st], flat);
            if (b == null) { want = st - 1; break; }
            wards.add(b);
            last = b;
        }
        most = want;
        for (Ward q : wards) {
            if (q.edge != Edge.CURTAIN) continue;
            if (q.gate.kind == 2) for (int e = -1; e <= 1; e += 2) {   // the towers beside the way
                Tower t = new Tower();
                Direction r = q.gate.out.getClockWise();
                style(t, 90 + q.no);
                if (t.form == Form.EIGHT) t.form = Form.ROUND;
                t.r = 4;
                t.gate = true;
                t.ward = q;
                t.from = q.from;
                t.until = q.until;
                t.x = q.gate.x + r.getStepX() * e * (q.gate.half + 5);
                t.z = q.gate.z + r.getStepZ() * e * (q.gate.half + 5);
                towers.add(t);
            }
            q.covered = wealth > 0 && s.of().holder() == Castles.Holder.TOWN && roll(550 + q.no) < switch (pal.tradition()) { case BOREAL, NORTH_COAST -> 0.6; case HIGHLAND, INLAND, WET_HILLS -> 0.35; case COAST, TROPICS -> 0.2; default -> 0; };
            corners(q);
            walks(q);
            climbs(q);
        }
        great();
        for (Ward q : wards) q.gate.fore = q.until == NEVER && most == 3 && q == last && q.edge == Edge.CURTAIN && roll(82) < 0.75 && foreland(q);
        for (int st = 0; st <= most; st++) fill(st);
        return true;
    }

    /** Which directions a ward's sides may have: all on uneven ground, a few of them where the ground does not say anything. */
    private boolean[] directions(boolean flat, int salt) {
        boolean[] r = new boolean[16];
        int kind = pick(salt, 4);
        for (int k = 0; k < 16; k++) r[k] = (k & 3) == 0 || (k & 3) != 2 && (!flat || roll(salt + 1 + k) < 0.12 + 0.13 * kind);
        return r;
    }

    private double relief(int x, int z, int r) {
        int lo = 999, hi = -999;
        for (int a = 0; a < 16; a++) for (int q = r / 2; q <= r; q += r / 2) {
            int y = ground(x + (int) Math.round(q * Math.cos(a * Math.PI / 8)), z + (int) Math.round(q * Math.sin(a * Math.PI / 8)));
            lo = Math.min(lo, y);
            hi = Math.max(hi, y);
        }
        return (hi - lo) / 2.0;
    }

    /** The axis side for the gate: towards the neck, or the road, where the ground outside goes on without a drop. */
    private int gateSide(Ward q) { return gateSide(q, 0); }

    /** @param rank 0 the best side, 1 the next best */
    private int gateSide(Ward q, int rank) {
        double[] cost = new double[4];
        for (int k = 0; k < 16; k += 4) {
            Direction o = axis(k);
            double r = 8;
            if (q != null) { r = 0; for (Side e : q.sides) r = Math.max(r, N[k][0] * (e.x0 - q.ax) + N[k][1] * (e.z0 - q.az)); }
            int x = (q == null ? cx : q.ax) + (int) (o.getStepX() * r), z = (q == null ? cz : q.az) + (int) (o.getStepZ() * r), y = ground(x, z);
            double c = (form == 1 ? 0.8 : 2.2) * cos(angle(k), neck) + 0.3 * roll(20 + k);
            if (form == 1 && s.road() != null) c += 2.2 * cos(angle(k), Math.atan2(s.road().z() - s.z(), s.road().x() - s.x()));
            for (int i = 3; i <= 12; i += 3) {
                int px = x + o.getStepX() * i, pz = z + o.getStepZ() * i;
                c -= has(px, pz) && !wet[pz * w + px] ? Math.max(0, Math.abs(ground(px, pz) - y) - 0.35 * i) * 0.12 : 0.6;
            }
            cost[k / 4] = c;
        }
        int best = 0;
        for (int i = 0; i <= rank; i++) {
            best = 0;
            for (int k = 1; k < 4; k++) if (cost[k] > cost[best]) best = k;
            if (i < rank) cost[best] = -1e9;
        }
        return 4 * best;
    }

    /** The gate of the first yard: on the side it should have, or on another one where the tower does not stand right behind it; false where there is none. */
    private boolean yardGate(Ward q, int first) {
        int[] c = q.c.clone();
        boolean[] on = q.on.clone();
        for (int no = 0; no < 8; no++) {
            int k = first + new int[]{0, 4, 12, 8}[no & 3] & 15, room = no < 4 ? 4 : 3;   // (a small yard has three blocks between gate and tower)
            System.arraycopy(c, 0, q.c, 0, 16);
            System.arraycopy(on, 0, q.on, 0, 16);
            q.corners();
            if (!widen(q, k, 7)) continue;
            gate(q, k, 3);
            Direction r = q.gate.out.getClockWise();
            boolean ok = true;
            for (int o = -room; o <= 5 && ok; o++) for (int a = -2; a <= 2; a++) {
                int x = q.gate.x + r.getStepX() * a + q.gate.out.getStepX() * o, z = q.gate.z + r.getStepZ() * a + q.gate.out.getStepZ() * o;
                if (!has(x, z) || wet[z * w + x] || keep.in(x, z, keep.r + 1)) ok = false;
            }
            if (ok) return true;
        }
        return false;
    }

    private void gate(Ward q, int k, int kind) {
        Side e = q.of(k);
        Gate t = new Gate();
        t.side = e;
        t.out = axis(k);
        t.kind = q.edge != Edge.CURTAIN ? 3 : kind;
        t.half = t.kind == 3 ? 1 : 2;
        t.from = q.from;
        t.until = q.until;
        double lo = Math.min(e.alongX() ? e.x0 : e.z0, e.alongX() ? e.x1 : e.z1), hi = Math.max(e.alongX() ? e.x0 : e.z0, e.alongX() ? e.x1 : e.z1), room = (hi - lo) / 2 - t.wide() - 2;
        double mid = (lo + hi) / 2 + (room > 0 ? (roll(30 + q.no) - 0.5) * 2 * Math.min(room, 9) : 0);
        int line = q.c[k];
        t.x = e.alongX() ? (int) Math.round(mid) : q.ax + N[k][0] * line;
        t.z = e.alongX() ? q.az + N[k][1] * line : (int) Math.round(mid);
        int sum = 0, n = 0;
        for (int a = -t.half; a <= t.half; a++) for (int o = -3; o <= 3; o++) {
            Direction r = t.out.getClockWise();
            sum += ground(t.x + r.getStepX() * a + t.out.getStepX() * o, t.z + r.getStepZ() * a + t.out.getStepZ() * o);
            n++;
        }
        t.y = (int) Math.round(sum / (double) n);
        q.gate = t;
    }

    /** Outer edge of a ditch, blocks before the wall; a court before the gate begins there and reaches {@link #FORE} blocks further. */
    static final int MOAT = 10, FORE = 11, FORE_HALF = 6;

    /** Whether the ground beyond the ditch is level enough for a court before the gate. */
    private boolean foreland(Ward q) {
        Direction r = q.gate.out.getClockWise();
        for (int o = MOAT; o <= MOAT + FORE + 3; o++) for (int a = -FORE_HALF - 1; a <= FORE_HALF + 1; a++) {
            int x = q.gate.x + r.getStepX() * a + q.gate.out.getStepX() * o, z = q.gate.z + r.getStepZ() * a + q.gate.out.getStepZ() * o;
            if (!has(x, z) || wet[z * w + x] || Math.abs(ground(x, z) - q.gate.y) > 4 || !free(wards, x, z)) return false;
        }
        return true;
    }

    /** Whether the first tower leaves the way through a later gate open. */
    private boolean gateFree(Ward b) {
        for (int o = -14; o < 4; o++) for (int a = -b.gate.wide() - 1; a <= b.gate.wide() + 1; a++) {
            Direction r = b.gate.out.getClockWise();
            if (keep.in(b.gate.x + r.getStepX() * a + b.gate.out.getStepX() * o, b.gate.z + r.getStepZ() * a + b.gate.out.getStepZ() * o)) return false;
        }
        for (int[] c : cells(keep, 1)) if (b.depth(c[0], c[1]) < 4) return false;
        return true;
    }

    List<int[]> cells(Tower t, int more) {
        List<int[]> l = new ArrayList<>();
        for (int z = t.z - t.r - more; z <= t.z + t.r + more; z++) for (int x = t.x - t.r - more; x <= t.x + t.r + more; x++) if (t.in(x, z, t.r + more)) l.add(new int[]{x, z});
        return l;
    }

    /** Finds the place of the first tower in its ward: on the wall towards the neck, or free on the highest ground. */
    private boolean stand(Ward a) {
        boolean wall = a.area < 900 || roll(8) < 0.6;
        double best = -1e9;
        int bx = 0, bz = 0;
        int[] b = a.box();
        for (int pass = 0; pass < 3 && best < -1e8; pass++) {
            for (int z = b[1]; z <= b[3]; z++) for (int x = b[0]; x <= b[2]; x++) {
                double p = a.depth(x, z);
                if (p < keep.r - 3 || !wall && pass == 0 && p < keep.r + a.thick + 3 || pass < 2 && a.side(x, z).length() < 2 * keep.r) continue;
                int o = a.gate.o(x, z), q = Math.abs(a.gate.a(x, z));
                if (q < keep.r + a.gate.wide() + (pass < 2 ? 1 : 0) && o > (pass < 2 ? -14 : -8) - keep.r) continue;
                Side e = a.side(x, z);
                double c = 0.55 * (ground(x, z) - a.ref) + (wall || pass > 0 ? -1.3 * Math.abs(p - keep.r + 2.5) : 0)
                        + (s.place() == Place.HILLTOP || s.place() == Place.CRAG ? 0.6 : 2.6) * cos(Math.atan2(z - a.az, x - a.ax), neck) + (keep.form == Form.SQUARE && e.k % 4 != 0 && wall ? -3 : 0) + 0.8 * noise(x, z, 9);
                if (relief(x, z, keep.r) > 4) c -= 3;
                if (c + 4 < best) continue;
                keep.x = x;
                keep.z = z;
                int ways = p < keep.r + a.thick ? contacts(a) : 2;
                c += ways == 0 ? -12 : 2.0 * ways;
                if (c > best) { best = c; bx = x; bz = z; }
            }
        }
        keep.ward = a;
        keep.x = bx;
        keep.z = bz;
        return best > -1e8;
    }

    /** On how many of its faces a door of the first tower could open straight onto the wall walk of its ward. */
    private int contacts(Ward a) {
        int n = 0;
        for (int k = 0; k < 16; k += 4) {
            Direction o = axis(k), r = o.getClockWise();
            boolean any = false;
            for (int i = keep.wall - keep.r; i <= keep.r - keep.wall && !any; i++) {
                int x = keep.x + r.getStepX() * i, z = keep.z + r.getStepZ() * i;
                if (!keep.inner(x, z)) continue;
                while (keep.in(x, z)) { x += o.getStepX(); z += o.getStepZ(); }
                double p = a.depth(x, z);
                any = p >= 1 && p < a.thick;
            }
            if (any) n++;
        }
        return n;
    }

    private double noise(int x, int z, int n) { return (Kit.mix(Kit.mix(seed + n, x), z) >>> 11) * 0x1.0p-53; }

    /** How far the first yard may reach in each direction: within the ward that comes after it. */
    private static int[] limits(Ward a, Tower t) {
        int[] m = new int[16];
        for (int k = 0; k < 16; k++) {
            m[k] = 400;
            if (a == null) continue;
            double hi = 0;
            for (Side e : a.sides) hi = Math.max(hi, N[k][0] * (e.x0 - t.x) + N[k][1] * (e.z0 - t.z));
            m[k] = Math.max((int) Math.round(4 * len(k)), (int) hi);
        }
        return m;
    }

    /** A ward before the gate of the last one. */
    private Ward before(Ward last, int st, int target, boolean flat) {
        Gate t = last.gate;
        for (int far : new int[]{11, 9, 14}) {
            int ax = t.x + t.out.getStepX() * far, az = t.z + t.out.getStepZ() * far;
            if (!has(ax, az)) continue;
            int[] lim = new int[16];
            for (int k = 0; k < 16; k++) {
                double b = N[k][0] * t.out.getStepX() + N[k][1] * t.out.getStepZ();
                lim[k] = b / len(k) < -0.5 ? (int) Math.round((far + 5 + (len(k) > 1 ? 2 : 0)) * len(k)) : 400;   // the back runs through the older ward
            }
            List<Ward> older = wards.stream().filter(o -> o.lives(st)).toList();
            Ward q = grown(ax, az, directions(flat, 100 + 20 * st), lim, target, ground(ax, az), 3.8, 400 + 40 * st, older, 3, 9);
            double enough = st == 3 ? Math.min(1000, 0.4 * target) : Math.min(600, 0.5 * target);
            if (q == null || q.area < enough) continue;
            prune(q, 9, -1);
            int kg = gateSide(q);
            if (axis(kg) == t.out.getOpposite()) continue;
            int[] c = q.c.clone();
            boolean[] on = q.on.clone();
            boolean pair = wealth > 0 && (st == 3 || roll(40 + st) < 0.6), wide = widen(q, kg, st == 3 || wealth > 0 ? 21 : 15);
            if (!wide) {   // no room for two towers: one over the way
                System.arraycopy(c, 0, q.c, 0, 16);
                System.arraycopy(on, 0, q.on, 0, 16);
                q.corners();
                pair = false;
                if (!widen(q, kg, 15)) continue;
            }
            prune(q, 8, kg);
            blunt(q, kg, pair ? 21 : 15, -10, older);
            if (q.area < enough) continue;
            q.no = st;
            q.from = st;
            q.high = st == 3 ? 8 : 9;
            gate(q, kg, pair ? 2 : 1);
            // the gate looks out of all wards, and the older gate opens into this one
            Direction r = q.gate.out.getClockWise();
            boolean ok = q.depth(t.x + 5 * t.out.getStepX(), t.z + 5 * t.out.getStepZ()) > 3;
            for (int a = -q.gate.wide(); a <= q.gate.wide() && ok; a += 2) for (int o = -9; o <= 9; o += 3)
                if (!free(wards, q.gate.x + r.getStepX() * a + q.gate.out.getStepX() * o, q.gate.z + r.getStepZ() * a + q.gate.out.getStepZ() * o)) ok = false;
            if (ok) return q;
        }
        return null;
    }

    // ================================================================================================= towers

    /** Form and head by region. */
    private void style(Tower t, int salt) {
        double a = roll(salt), b = roll(salt + 1);
        if (wealth == 0 || s.of().holder() == Castles.Holder.PILLAGERS) b *= 0.6;   // roofs and crowns cost money
        if (wealth == 2) b = 0.25 + 0.75 * b;
        switch (pal.tradition()) {
            case DESERT, SAVANNA -> { t.form = Form.SQUARE; t.taper = true; t.head = Head.OPEN; }
            case HIGHLAND -> { t.form = Form.SQUARE; t.head = b < 0.4 ? Head.CROWN : Head.CROWN_ROOFED; }
            case BOREAL, NORTH_COAST -> { t.form = a < 0.5 ? Form.ROUND : Form.SQUARE; t.head = b < 0.35 ? Head.OPEN : Head.ROOFED; }
            case STEPPE -> { t.form = a < 0.5 ? Form.ROUND : Form.EIGHT; t.head = b < 0.5 ? Head.OPEN : Head.ROOFED; }
            case TROPICS -> { t.form = a < 0.5 ? Form.SQUARE : Form.EIGHT; t.head = b < 0.2 ? Head.OPEN : Head.ROOFED; }
            default -> { t.form = a < 0.4 ? Form.SQUARE : a < 0.8 ? Form.ROUND : Form.EIGHT; t.head = b < 0.35 ? Head.OPEN : b < 0.65 ? Head.CROWN : Head.ROOFED; }
        }
    }

    /** Whether the ground falls away outside a point of the outline. */
    private double drop(Ward q, double x, double z, double nx, double nz) {
        int y = ground((int) Math.round(x), (int) Math.round(z)), lo = 0;
        for (int i = 4; i <= 10; i += 3) lo = Math.max(lo, y - ground((int) Math.round(x + nx * i), (int) Math.round(z + nz * i)));
        return lo;
    }

    /** Wall towers of a ward at corners and in long sides, the exposed ones first. */
    private void corners(Ward q) {
        record Spot(double x, double z, double nx, double nz, double worth, boolean corner) { }
        List<Spot> l = new ArrayList<>();
        int m = q.sides.size();
        for (int i = 0; i < m; i++) {
            Side a = q.sides.get(i), b = q.sides.get((i + 1) % m);
            double nx = N[a.k][0] / len(a.k) + N[b.k][0] / len(b.k), nz = N[a.k][1] / len(a.k) + N[b.k][1] / len(b.k), h = Math.hypot(nx, nz);
            double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos(angle(a.k), angle(b.k)))))) / 22.5;
            if (turn < 6.6)   // (no tower at the tip of a wedge: there the walls touch and neither a walk nor the yard leads to it)
                l.add(new Spot(a.x1, a.z1, nx / h, nz / h, 0.55 * turn + 1.4 * cos(Math.atan2(nz, nx), neck) - 0.22 * drop(q, a.x1, a.z1, nx / h, nz / h), true));
            for (int n = (int) Math.round(a.length() / 32) - 1, j = 1; j <= n; j++) {   // one every 25 to 40 blocks
                double f = j / (n + 1.0), x = a.x0 + (a.x1 - a.x0) * f, z = a.z0 + (a.z1 - a.z0) * f, ox = N[a.k][0] / len(a.k), oz = N[a.k][1] / len(a.k);
                l.add(new Spot(x, z, ox, oz, 0.8 + 1.4 * cos(Math.atan2(oz, ox), neck) - 0.22 * drop(q, x, z, ox, oz), false));
            }
        }
        l.sort((a, b) -> Double.compare(b.worth, a.worth));
        int most = q.no == 1 ? 3 : q.no == 2 ? 4 : 6, have = 0;
        Tower like = new Tower();
        style(like, 50 + 10 * q.no);
        for (Spot p : l) {
            if (have == most || p.worth < -0.6 && have > 1) break;
            Tower t = new Tower();
            t.form = like.form;
            t.head = roll(60 + 10 * q.no + have) < 0.75 ? like.head : like.head == Head.ROOFED ? Head.OPEN : Head.ROOFED;
            t.taper = like.taper;
            if (pal.tradition() == Tradition.HIGHLAND && t.head == Head.OPEN) t.head = Head.CROWN;
            t.r = 4;
            double in = t.r - (t.form == Form.ROUND ? 3 : 2.4);
            t.x = (int) Math.round(p.x - p.nx * in);
            t.z = (int) Math.round(p.z - p.nz * in);
            t.ward = q;
            t.from = q.no == 1 && have > wealth ? 2 : q.from;   // the first ward gets most of its towers later
            t.until = q.until;
            if (t.from >= t.until || t.from > this.most) continue;
            boolean ok = true;
            for (Tower o : towers) if (o.from < t.until && t.from < o.until && Math.hypot(o.x - t.x, o.z - t.z) < (o.great ? o.r + t.r + 8 : 22)) ok = false;
            for (Ward o : wards) {
                if (o.until <= t.from) continue;
                Gate a = o.gate;
                if (Math.abs(a.a(t.x, t.z)) < a.wide() + t.r + 2 && a.o(t.x, t.z) > -9 - t.r && a.o(t.x, t.z) < 14 + t.r) ok = false;
                if (o != q && o.no < q.no && o.edge == Edge.CURTAIN && o.lives(q.from) && o.depth(t.x, t.z) > -t.r - 1) ok = false;   // swallowed by the older ward
            }
            for (int[] c : cells(t, 0)) if (!has(c[0], c[1]) || wet[c[1] * w + c[0]] || ground(c[0], c[1]) < q.ref - 14) ok = false;
            if (!ok) continue;
            towers.add(t);
            have++;
        }
    }

    // ================================================================================================= wall walks

    /** A level for every station of the wall: high enough over the ground on both sides, level in runs, no step within a tower or gate. */
    private void walks(Ward q) {
        int n = q.stations;
        double[] want = new double[n];
        int[] many = new int[n];
        boolean[] tied = new boolean[n];
        int[] b = q.box();
        for (int z = b[1] - 2; z <= b[3] + 2; z++) for (int x = b[0] - 2; x <= b[2] + 2; x++) {
            double p = q.depth(x, z);
            if (p < -2.5 || p > q.thick + 2) continue;
            int st = q.station(x, z);
            double t = p < 0 ? ground(x, z) + q.high : p > q.thick ? ground(x, z) + q.high - 3 : 0;
            if (t == 0) continue;
            want[st] += t;
            many[st]++;
            for (Tower o : towers) if (o.ward == q && o.in(x, z, o.r + 2)) tied[st] = true;
            if (Math.abs(q.gate.a(x, z)) <= q.gate.wide() + 1 && Math.abs(q.gate.o(x, z)) < 5) { tied[st] = true; want[st] += 3; }
        }
        double last = q.ref + q.high;
        for (int r = 0; r < 2; r++) for (int i = 0; i < n; i++) if (many[i] > 0) { want[i] /= many[i]; many[i] = -1; last = want[i]; } else if (many[i] == 0) want[i] = last;
        for (Side e : q.sides) for (int i : new int[]{e.first, e.first + 1, e.first + e.n - 1}) tied[Math.floorMod(i, n)] = true;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (double v : want) { lo = Math.min(lo, (int) Math.floor(v)); hi = Math.max(hi, (int) Math.ceil(v)); }
        int m = hi - lo + 1;
        // least cost round the ring: from every level of the first station and back to it
        double all = 1e18;
        int[] best = null;
        for (int a = 0; a < m; a++) {
            double[] c = new double[m];
            Arrays.fill(c, 1e15);
            c[a] = 0;
            byte[][] from = new byte[n][m];
            for (int i = 0; i < n; i++) {
                double[] e = new double[m];
                boolean step = i > 0 && !tied[i] && !tied[i - 1];
                for (int v = 0; v < m; v++) {
                    double u = c[v];
                    byte f = 0;
                    if (step) {
                        if (v > 0 && c[v - 1] + 5 < u) { u = c[v - 1] + 5; f = -1; }
                        if (v < m - 1 && c[v + 1] + 5 < u) { u = c[v + 1] + 5; f = 1; }
                    }
                    double off = lo + v - want[i];
                    e[v] = u + off * off * (off < 0 ? 0.5 : 0.25);
                    from[i][v] = f;
                }
                c = e;
            }
            if (c[a] >= all) continue;
            all = c[a];
            best = new int[n];
            for (int i = n - 1, v = a; i >= 0; i--) { best[i] = lo + v; v += from[i][v]; }
        }
        q.walk = best;
        q.gate.y = Math.min(q.gate.y, best[q.station(q.gate.side, q.gate.x, q.gate.z)] - 7);
        for (Tower t : towers) if (t.ward == q && !t.great) t.walk = best[q.station(t.x, t.z)];
        if (keep.ward == q) for (int[] c : cells(keep, 0)) { double p = q.depth(c[0], c[1]); if (p >= 1 && p < q.thick) keep.walk = best[q.station(c[0], c[1])]; }
    }

    /** Whether a column belongs to a gate's own building. */
    static boolean gated(Gate t, int x, int z, int more) { return t.kind != 3 && Math.abs(t.a(x, z)) <= t.wide() + more && t.o(x, z) <= 3 + more && t.o(x, z) >= -5 - more; }

    /** Stairs from the yard to the wall walk: one near the gate, in a large ward another far from it. */
    private void climbs(Ward q) {
        record Spot(Flight f, double x, double z, double worth) { }
        List<Spot> l = new ArrayList<>();
        for (Side e : q.sides) for (int dir = -1; dir <= 1; dir += 2) for (int st = e.first + 2; st < e.first + e.n - 2; st++) {
            int px = e.alongX() ? (int) Math.round(e.x0) + (st - e.first) * e.sign() : 0, pz = e.alongX() ? 0 : (int) Math.round(e.z0) + (st - e.first) * e.sign();
            int[] c = at(q, e, st, q.thick + 0.3);
            if (c == null) continue;
            int y = ground(c[0], c[1]), n = q.walk[st] - y;
            if (n < 4 || n > 13) continue;
            int end = st + dir * (n + 1);
            if (end < e.first + 1 || end > e.first + e.n - 2) continue;
            boolean ok = true;
            double low = 0;
            for (int i = 0; i <= n + 1 && ok; i++) {
                int at = st + dir * i;
                if (q.walk[at] != q.walk[st]) ok = false;
                for (double p = q.thick + 0.3; p < q.thick + 3 && ok; p++) {
                    int[] f = at(q, e, at, p);
                    if (f == null || q.side(f[0], f[1]) != e || gated(q.gate, f[0], f[1], 2) || Math.abs(ground(f[0], f[1]) - y) > 4) { ok = false; break; }
                    for (Tower t : towers) if (t.until > q.from && t.from < q.until && t.in(f[0], f[1], t.r + 2)) ok = false;
                    for (Ward o : wards) if (o != q && o.no < q.no && o.until > q.from && o.edge == Edge.CURTAIN && o.depth(f[0], f[1]) > -3) ok = false;
                }
            }
            if (!ok) continue;
            int[] mid = at(q, e, st + dir * n / 2, q.thick);
            if (mid == null) continue;
            double far = Math.hypot(mid[0] - q.gate.x, mid[1] - q.gate.z);
            l.add(new Spot(new Flight(e, st, dir, n, y), mid[0], mid[1], -far * 0.15 - 0.4 * n + 2 * noise(px + 7, pz + st, 31)));
        }
        l.sort((a, b) -> Double.compare(b.worth, a.worth));
        for (Spot p : l) {
            boolean ok = q.flights.size() < (q.area > 1300 ? 2 : 1);
            for (Flight f : q.flights) { int[] o = at(q, f.side, f.s0, q.thick); if (o != null && Math.hypot(o[0] - p.x, o[1] - p.z) < 30) ok = false; }
            if (ok) q.flights.add(p.f);
        }
    }

    /** The column of a side at a station, {@code in} blocks behind its line; null when it belongs to another side. */
    static int[] at(Ward q, Side e, int st, double in) {
        int i = (st - e.first) * e.sign(), a = N[e.k][0], b = N[e.k][1];
        double v = q.c[e.k] - in * len(e.k);
        int x, z;
        if (e.alongX()) { x = (int) Math.round(e.x0) + i; z = q.az + (int) Math.round((v - a * (x - q.ax)) / b); }
        else { z = (int) Math.round(e.z0) + i; x = q.ax + (int) Math.round((v - b * (z - q.az)) / a); }
        return new int[]{x, z};
    }

    /** Levels and height of the first tower. */
    private void great() {
        for (Tower t : towers) {
            int sum = 0, n = 0;
            for (int[] c : cells(t, 2)) if (!t.in(c[0], c[1]) && (t.ward == null || t.ward.depth(c[0], c[1]) > t.ward.thick)) { sum += ground(c[0], c[1]); n++; }
            t.floor = t.gate ? t.ward.gate.y : n == 0 ? ground(t.x, t.z) : (int) Math.round(sum / (double) n);
            int storeys = t.great ? 3 + (wealth > 0 ? 1 : 0) + (pal.tradition() == Tradition.HIGHLAND ? 1 : 0) + (t.r > 5 ? 0 : pick(12, 2)) : 0;
            t.top = t.great ? t.floor + 5 * storeys : t.walk + (!t.gate && roll(540 + towers.indexOf(t)) < 0.35 ? 10 : 5);
            if (t.great && t.walk > Integer.MIN_VALUE) t.top = Math.max(t.top, t.walk + 10);
        }
    }

    // ================================================================================================= buildings

    /** Puts the buildings of a stage where there is room, the most needed first. */
    private void fill(int st) {
        List<Ward> alive = new ArrayList<>();
        for (Ward q : wards) if (q.lives(st)) alive.add(q);
        if (alive.isEmpty()) return;
        for (House h : houses) if (h.until > st && h.ward.until <= st) h.until = st;   // what stood in a ward that goes is built anew
        Ward in = alive.get(0), out = alive.get(alive.size() - 1);
        List<Use> have = new ArrayList<>();
        for (House h : houses) if (h.lives(st)) have.add(h.use);
        List<Object[]> want = new ArrayList<>();   // use, ward
        if (st >= 0 && !have.contains(Use.WELL)) want.add(new Object[]{Use.WELL, in});
        if (st == 0) want.add(new Object[]{Use.SHED, in});
        if (st >= 1) {
            if (!have.contains(Use.HALL)) want.add(new Object[]{Use.HALL, in});
            if (!have.contains(Use.STORE)) want.add(new Object[]{Use.STORE, in});
            if (!have.contains(Use.KITCHEN) && st == 1) want.add(new Object[]{Use.KITCHEN, in});
            if (!have.contains(Use.STABLE)) want.add(new Object[]{Use.STABLE, out});
        }
        if (st >= 2) {
            for (Use u : new Use[]{Use.CHAPEL, Use.QUARTERS, Use.KITCHEN, Use.SMITHY, Use.ARMOURY, Use.GUARDROOM}) if (!have.contains(u)) want.add(new Object[]{u, u == Use.CHAPEL || u == Use.KITCHEN || u == Use.ARMOURY ? in : out});
        }
        if (st >= 3) for (Use u : new Use[]{Use.QUARTERS, Use.LODGING, Use.STORE, Use.STABLE, Use.LODGING, Use.SHED}) want.add(new Object[]{u, out});
        for (Object[] o : want) {
            House h = null;
            for (int shrink = 0; shrink < 4 && h == null; shrink++) {
                h = place((Use) o[0], (Ward) o[1], st, shrink);
                for (Ward q : alive) if (h == null && q != o[1]) h = place((Use) o[0], q, st, shrink);
            }
            if (h != null) { h.no = houses.size(); houses.add(h); }
        }
    }

    private House place(Use u, Ward q, int st, int shrink) {
        House t = new House();
        t.use = u;
        t.ward = q;
        t.from = st;
        t.until = q.until;
        int salt = 700 + 31 * st + u.ordinal() * 7;
        double a = roll(salt);
        boolean big = st >= 2;
        switch (u) {
            case WELL -> { t.type = BuildingType.WELL; t.variant = shrink > 0 || !big ? 0 : 1; }
            case CHAPEL -> { t.type = BuildingType.CHAPEL; t.variant = shrink > 0 ? 1 : a < 0.4 ? 2 : 1; }
            case STABLE -> { t.w = (big ? 14 : 11) - 3 * Math.min(shrink, big ? 2 : 1); t.d = 7; }
            case ARMOURY -> { t.w = shrink == 0 ? 9 : 7; t.d = shrink < 2 ? 7 : 6; }
            case GUARDROOM -> { t.w = shrink == 0 ? 8 : 6; t.d = 6; }
            case SMITHY -> { t.type = BuildingType.SMITHY; t.variant = 1; }
            case SHED -> { t.type = BuildingType.SHED; t.variant = shrink == 0 ? 1 : 0; }
            case HALL -> { t.w = (big ? 17 : 13) - 2 * shrink; t.d = big && shrink == 0 ? 9 : shrink < 3 ? 8 : 7; }
            case QUARTERS -> { t.w = shrink < 2 ? 13 : 9; t.d = shrink == 0 ? 8 : 7; }
            case KITCHEN -> { t.w = 9 - Math.min(2, shrink); t.d = shrink < 2 ? 7 : 6; }
            case LODGING -> { t.w = 11 - 2 * Math.min(2, shrink); t.d = shrink < 2 ? 7 : 6; }
            default -> { t.w = shrink == 0 ? 9 : 7; t.d = shrink < 2 ? 7 : 6; }
        }
        if (t.type != null) {
            t.variant = Math.min(t.variant, t.type.variants() - 1);
            t.w = t.type.width(t.variant);
            t.d = t.type.depth(t.variant);
        }
        int[] b = q.box();
        for (byte[] m : busy) Arrays.fill(m, (byte) 0);
        double best = 1e9;
        House r = null;
        double mx = 0, mz = 0;
        for (Side e : q.sides) { mx += (e.x0 + e.x1) / 2 / q.sides.size(); mz += (e.z0 + e.z1) / 2 / q.sides.size(); }
        for (Direction f : Frame.SIDES) {
            t.front = f;
            int sx = t.sx(), sz = t.sz();
            for (int z = b[1] + 2; z + sz <= b[3]; z++) for (int x = b[0] + 2; x + sx <= b[2]; x++) {
                t.x = x;
                t.z = z;
                double c = cost(t, q, st, mx, mz, salt);
                if (c >= best) continue;
                best = c;
                r = new House();
                r.x = x;
                r.z = z;
                r.front = f;
            }
        }
        if (r == null) return null;
        t.x = r.x;
        t.z = r.z;
        t.front = r.front;
        int[] ys = new int[t.sx() * t.sz()];
        for (int j = 0, z = t.z; z < t.z + t.sz(); z++) for (int x = t.x; x < t.x + t.sx(); x++) ys[j++] = ground(x, z);
        Arrays.sort(ys);
        t.y = ys[ys.length / 2];
        return t;
    }

    private double cost(House t, Ward q, int st, double mx, double mz, int salt) {
        int sx = t.sx(), sz = t.sz(), x1 = t.x + sx - 1, z1 = t.z + sz - 1;
        boolean free = t.use == Use.WELL;
        double least = q.edge == Edge.CURTAIN ? q.thick + 0.9 : 2;
        double[] p = {q.depth(t.x, t.z), q.depth(x1, t.z), q.depth(x1, z1), q.depth(t.x, z1)};   // corners clockwise from north-west
        for (double v : p) if (v < least + (free ? 2 : 0)) return 1e9;
        int k = switch (t.front) { case NORTH -> 2; case EAST -> 3; case SOUTH -> 0; default -> 1; };   // the back runs from corner k to k + 1
        double back = (p[k] + p[(k + 1) & 3]) / 2 - least, hx = t.x + (sx - 1) / 2.0, hz = t.z + (sz - 1) / 2.0, far = Math.hypot(mx - hx, mz - hz);
        double look = ((mx - hx) * t.front.getStepX() + (mz - hz) * t.front.getStepZ()) / Math.max(4, far);
        double c = free ? 0.5 * far : 1.5 * back + 0.25 * Math.abs(p[k] - p[(k + 1) & 3]) - 3 * look;
        c += 3 * noise(t.x >> 2, t.z >> 2, salt);
        double gate = Math.hypot(hx - q.gate.x, hz - q.gate.z);
        if (t.use == Use.STABLE || t.use == Use.SMITHY || t.use == Use.QUARTERS) c += 0.12 * gate;
        if (t.use == Use.GUARDROOM) c += 0.6 * gate;
        if (t.use == Use.HALL || t.use == Use.CHAPEL || t.use == Use.LODGING) c -= 0.12 * gate;
        if (t.use == Use.KITCHEN) for (House h : houses) if (h.use == Use.HALL && h.lives(st)) c += 0.25 * Math.hypot(h.x + h.sx() / 2.0 - hx, h.z + h.sz() / 2.0 - hz);
        if (c > 40) return 1e9;
        int lo = 999, hi = -999;
        for (int z = t.z - 1; z <= z1 + 1; z++) for (int x = t.x - 1; x <= x1 + 1; x++) {
            int o = (x - (int) hx) * t.front.getStepX() + (z - (int) hz) * t.front.getStepZ();
            boolean own = x >= t.x && z >= t.z && x <= x1 && z <= z1;
            if (busy(x, z, q, st, own ? 1 : 0)) return 1e9;
            if (own) { lo = Math.min(lo, ground(x, z)); hi = Math.max(hi, ground(x, z)); }
        }
        // three free cells before the front
        Direction f = t.front;
        for (int i = 1; i <= 3; i++) for (int a = 0; a < (f.getAxis() == Direction.Axis.Z ? sx : sz); a++) {
            int x = f == Direction.EAST ? x1 + i : f == Direction.WEST ? t.x - i : t.x + a, z = f == Direction.SOUTH ? z1 + i : f == Direction.NORTH ? t.z - i : t.z + a;
            if (q.depth(x, z) < least || busy(x, z, q, st, 0)) return 1e9;
        }
        if (hi - lo > 6) return 1e9;
        double y = (lo + hi) / 2.0;   // one has to get down to the gates, the stairs and the next doors within the space between
        for (Ward o : wards) {
            if (!o.lives(st)) continue;
            Gate g = o.gate;
            int ax = g.x - 8 * g.out.getStepX(), az = g.z - 8 * g.out.getStepZ();
            if (o.edge == Edge.CURTAIN && steep(y - g.y, apart(t, Math.min(ax, g.x) - 2, Math.min(az, g.z) - 2, Math.max(ax, g.x) + 2, Math.max(az, g.z) + 2))) return 1e9;
            for (Flight e : o.flights) { int[] a = at(o, e.side, e.s0 - e.dir, o.thick + 1.3); if (steep(y - e.y, apart(t, a[0], a[1], a[0], a[1]))) return 1e9; }
        }
        for (House h : houses) if (h.lives(st) && h.use != Use.WELL && steep(y - h.y, apart(t, h.x - 1, h.z - 1, h.x + h.sx(), h.z + h.sz()))) return 1e9;
        for (Tower o : towers) if (o.lives(st) && !o.gate && steep(y - o.floor, apart(t, o.x - o.r, o.z - o.r, o.x + o.r, o.z + o.r))) return 1e9;
        return c + 0.35 * (hi - lo) * (hi - lo);
    }

    private static boolean steep(double up, int far) { return Math.abs(up) > 0.75 * far + 1; }

    /** Steps between the pad of a house and a rectangle. */
    private static int apart(House t, int x0, int z0, int x1, int z1) {
        return Math.max(0, Math.max(x0 - t.x - t.sx(), t.x - 1 - x1)) + Math.max(0, Math.max(z0 - t.z - t.sz(), t.z - 1 - z1));
    }

    /** What {@link #taken} said while the place for one house is looked for: 1 free, 2 taken. */
    private final byte[][] busy;

    private boolean busy(int x, int z, Ward q, int st, int more) {
        if (!has(x, z)) return taken(x, z, q, st, more);
        int i = z * w + x;
        if (busy[more][i] == 0) busy[more][i] = (byte) (taken(x, z, q, st, more) ? 2 : 1);
        return busy[more][i] == 2;
    }

    /** Whether something stands or has to stay free there at a stage or any later one. */
    private boolean taken(int x, int z, Ward q, int st, int more) {
        for (House h : houses) if (h.lives(st) && (h.in(x, z, more) || h.in(x - h.front.getStepX(), z - h.front.getStepZ(), 0) || h.in(x - 2 * h.front.getStepX(), z - 2 * h.front.getStepZ(), 0))) return true;
        for (Tower t : towers) if (t.until > st && t.from < q.until && t.in(x, z, t.r + 1 + more)) return true;
        for (Ward o : wards) {
            if (o.until <= st || o.from >= q.until) continue;
            if (o != q && o.edge == Edge.CURTAIN) { double p = o.depth(x, z); if (p > -1.5 - more && (p < o.thick + 1 || o.no < q.no)) return true; }
            Gate t = o.gate;
            if (Math.abs(t.a(x, z)) <= t.half + 1 && t.o(x, z) >= -10 && t.o(x, z) <= 12) return true;
            if (gated(t, x, z, 1 + more)) return true;
            for (Flight f : o.flights) {
                double p = o.depth(x, z);
                if (p < o.thick + 3.2 && p > 0 && o.side(x, z) == f.side) { int i = (o.station(x, z) - f.s0) * f.dir; if (i >= -3 && i <= f.n + 2) return true; }
            }
        }
        return false;
    }
}
