package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which settlements are joined by roads, and the rough line of each road: a deterministic graph decided from the
 * settlement list alone ({@link SettlementIndex}: no terrain, no model runs), so any chunk can ask which roads pass
 * through it.
 *
 * <p><b>Graph.</b> A relative-neighbourhood graph: settlements a and b are linked when they are at most
 * {@link #maxLen()} apart and no third settlement is closer to both of them than they are to each other. This joins
 * each place to its natural neighbours without long parallel roads. Large settlements ({@value #BIG}+ buildings) are
 * also joined by a second relative-neighbourhood graph over the large ones only, reaching {@link #maxTrunk()}. Links
 * between two small hamlets are sometimes left out (some remote hamlets stay unlinked), and lines over open sea (judged on
 * the coarse climate elevation) are dropped. Fishing places on cold coasts have no roads: they are reached by sea, as the
 * towns of Greenland are.
 *
 * <p><b>Rank.</b> How a road is built follows from its traffic: between any two places as many people travel as the product
 * of their sizes over the square of the way between them (the gravity model of trips), each along the shortest way through
 * the network; the rank of a road comes from the sum over all pairs whose way leads over it ({@link #traffic}).
 *
 * <p><b>Line.</b> A link leaves each settlement at a {@link Joint} on the edge of the ground the settlement plans; between
 * the two joints the road follows a gently meandering polyline (midpoint displacement, hashed), led round other
 * settlements. {@link RoadTile} then routes the real road over the finished ground of each terrain tile between the points
 * where that line crosses the tile's edges; inside the joints the road is a street of the planned village.
 *
 * <p><b>Listed and standing.</b> The network joins the places where they are listed; where one stands is decided when the
 * ground there is made ({@link SettlementIndex#onGround}). The line of a link stays as it is except for its last stretch,
 * which turns to the place where it stands, or runs through the listed point where there is no village after all, so that
 * the roads meet there ({@link #standing}).
 *
 * <p><b>Frames.</b> A link is stored in the canonical frame of its lower-id settlement {@code a}; {@code b} stands at
 * {@code b.x + bShift} there (planet worlds: the nearest copy across the seam). Queries return links with the shift to
 * the caller's frame.
 */
public final class RoadNetwork {
    /** Highway between towns, main road, country road, footpath. */
    public static final int HIGHWAY = 0, TRUNK = 1, ROAD = 2, PATH = 3;
    /** Blocks beyond a settlement's nominal core where its own plan ends and the road network begins. */
    public static final int JOINT = 48;
    /** Settlements of this many buildings or more are joined by trunk roads. */
    public static final int BIG = 20;

    /** A road between settlements a (lower id) and b, in a's canonical frame. */
    public static final class Link {
        public final long key;
        public final SettlementIndex.Settlement a, b;
        public final int bShift;
        public final int cls;
        /** How many travel on it ({@link RoadNetwork#traffic}). */
        public final double traffic;
        /** Road width in blocks (footpaths 1 or 2, country roads 3, main roads 5, highways 8). */
        public final int width;
        /** The outer leg: from Pa to Pb, meandering. */
        public final double[] xs, zs, cum;
        /** Where the outer leg starts and ends (Pa, Pb), in a's frame. */
        public final double pax, paz, pbx, pbz;
        /** Bounding box of the outer leg. */
        public final double minX, minZ, maxX, maxZ;
        /** Annual mean temperature and moisture index at the middle (materials). */
        public final float tAnn, hi;
        /** Set where it is known that no village stands at that end: the road runs to a crossroads there. */
        boolean bareA, bareB;

        Link(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift, int cls, int width,
             double traffic, double[] xs, double[] zs, float tAnn, float hi) {
            this(key, a, b, bShift, cls, width, traffic, xs, zs, null, tAnn, hi);
        }

        private Link(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift, int cls, int width,
                     double traffic, double[] xs, double[] zs, double[] arcs, float tAnn, float hi) {
            this.key = key;
            this.traffic = traffic;
            this.a = a;
            this.b = b;
            this.bShift = bShift;
            this.cls = cls;
            this.width = width;
            this.xs = xs;
            this.zs = zs;
            this.cum = arcs == null ? new double[xs.length] : arcs;
            double mnx = Double.MAX_VALUE, mnz = Double.MAX_VALUE, mxx = -Double.MAX_VALUE, mxz = -Double.MAX_VALUE;
            for (int i = 0; i < xs.length; i++) {
                if (i > 0 && arcs == null) cum[i] = cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
                mnx = Math.min(mnx, xs[i]);
                mnz = Math.min(mnz, zs[i]);
                mxx = Math.max(mxx, xs[i]);
                mxz = Math.max(mxz, zs[i]);
            }
            this.minX = mnx;
            this.minZ = mnz;
            this.maxX = mxx;
            this.maxZ = mxz;
            this.pax = xs[0];
            this.paz = zs[0];
            this.pbx = xs[xs.length - 1];
            this.pbz = zs[zs.length - 1];
            this.tAnn = tAnn;
            this.hi = hi;
        }

        public double length() {
            return cum[cum.length - 1];
        }

        public double bx() {
            return b.x() + bShift;
        }

        /** The other settlement of the link seen from {@code s}. */
        public SettlementIndex.Settlement other(SettlementIndex.Settlement s) {
            return s.id() == a.id() ? b : a;
        }
    }

    /** A link in a caller's frame: its geometry is at {@code x + shiftX}. */
    public record PlacedLink(Link l, int shiftX) {
    }

    /** A neighbour of a settlement: it stands at {@code s.x + shift} in the frame of the settlement asked about. */
    public record Nb(SettlementIndex.Settlement s, int shift, boolean trunk) {
    }

    private static final ConcurrentHashMap<Long, List<Nb>> NBS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Optional<Link>> LINKS = new ConcurrentHashMap<>();
    /** The bare lines, before anybody has asked how much they are used. */
    private static final ConcurrentHashMap<Long, Optional<Line>> LINES = new ConcurrentHashMap<>();

    private record Line(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift, double[] xs, double[] zs, double length, float tAnn, float hi) {
    }

    /** Links with one end or both led to where the places stand; the key holds which. */
    private static final ConcurrentHashMap<Long, Link> STANDING = new ConcurrentHashMap<>();

    private RoadNetwork() {
    }

    public static boolean enabled() {
        return SettlementIndex.enabled() && TerrainDiffusionConfig.readBoolean("worldgen.village_roads", true);
    }

    static void clear() {
        NBS.clear();
        LINES.clear();
        LINKS.clear();
        STANDING.clear();
    }

    /** Longest ordinary link (blocks). */
    public static double maxLen() {
        return 6.0 * SettlementIndex.goodSpacing();
    }

    /** Longest trunk link (blocks). */
    public static double maxTrunk() {
        return 10.0 * SettlementIndex.goodSpacing();
    }

    // ------------------------------------------------------------------ graph

    /** The settlements linked to {@code s}, in s's frame (cached). */
    public static List<Nb> neighbours(SettlementIndex.Settlement s) {
        if (s.livelihood() == Livelihood.FISHING) return List.of();
        List<Nb> c = NBS.get(s.id());
        if (c != null) return c;
        c = computeNeighbours(s);
        if (NBS.size() > 20_000) NBS.clear();
        NBS.put(s.id(), c);
        return c;
    }

    private static List<Nb> computeNeighbours(SettlementIndex.Settlement s) {
        int M = (int) Math.ceil(maxTrunk()) + 1;
        List<SettlementIndex.Placed> all = SettlementIndex.inland(s.x() - M, s.z() - M, s.x() + M + 1, s.z() + M + 1);
        List<Nb> out = new ArrayList<>();
        double ml = maxLen(), mt = maxTrunk();
        for (SettlementIndex.Placed pb : all) {
            SettlementIndex.Settlement b = pb.s();
            if (b.id() == s.id() && pb.shiftX() == 0) continue;
            double bx = pb.x(), bz = b.z();
            double d = Math.hypot(bx - s.x(), bz - s.z());
            boolean base = d <= ml, trunk = d <= mt && s.buildings() >= BIG && b.buildings() >= BIG;
            if (!base && !trunk) continue;
            boolean baseOk = base, trunkOk = trunk;
            for (SettlementIndex.Placed pc : all) {
                if (!baseOk && !trunkOk) break;
                SettlementIndex.Settlement c = pc.s();
                if (c.id() == b.id() && pc.shiftX() == pb.shiftX() || c.id() == s.id() && pc.shiftX() == 0) continue;
                double cx = pc.x(), cz = c.z();
                double m = Math.max(Math.hypot(cx - s.x(), cz - s.z()), Math.hypot(cx - bx, cz - bz));
                if (m < d) {
                    baseOk = false;
                    if (c.buildings() >= BIG) trunkOk = false;
                }
            }
            if (!baseOk && !trunkOk) continue;
            // remote hamlets: some pairs of hamlets stay unlinked
            long lo = Math.min(s.id(), b.id()), hi = Math.max(s.id(), b.id());
            if (!trunkOk && Math.max(s.buildings(), b.buildings()) <= 6
                    && SettlementIndex.unit(SettlementIndex.mix(lo, hi, 0x40AD)) < 0.35) continue;
            out.add(new Nb(b, pb.shiftX(), trunkOk || s.buildings() >= BIG && b.buildings() >= BIG));
        }
        return out;
    }

    /** The link between s and its neighbour nb (null when the line would cross the sea). */
    public static Link link(SettlementIndex.Settlement s, Nb nb) {
        long key = key(s, nb.s());
        Optional<Link> c = LINKS.get(key);
        if (c != null) return c.orElse(null);
        Line q = line(s, nb);
        Link l = null;
        if (q != null) {
            double f = traffic(q);
            int nMin = Math.min(q.a.buildings(), q.b.buildings()), cls = f >= FLOW[0] && nMin >= 12 ? HIGHWAY : f >= FLOW[1] && nMin >= 6 ? TRUNK : f >= FLOW[2] || nb.trunk() ? ROAD : PATH;
            int width = switch (cls) {
                case HIGHWAY -> 8;
                case TRUNK -> 5;
                case ROAD -> 3;
                default -> SettlementIndex.unit(SettlementIndex.mix(key, 1, 2)) < 0.5 ? 1 : 2;
            };
            l = new Link(key, q.a, q.b, q.bShift, cls, width, f, q.xs, q.zs, q.tAnn, q.hi);
        }
        if (LINKS.size() > 20_000) LINKS.clear();
        LINKS.put(key, Optional.ofNullable(l));
        return l;
    }

    private static long key(SettlementIndex.Settlement s, SettlementIndex.Settlement q) {
        return SettlementIndex.mix(Math.min(s.id(), q.id()), Math.max(s.id(), q.id()), 0x70AD);
    }

    private static Line line(SettlementIndex.Settlement s, Nb nb) {
        long key = key(s, nb.s());
        Optional<Line> c = LINES.get(key);
        if (c != null) return c.orElse(null);
        boolean low = s.id() < nb.s().id();
        Line l = low ? makeLine(key, s, nb.s(), nb.shift()) : makeLine(key, nb.s(), s, -nb.shift());
        if (LINES.size() > 20_000) LINES.clear();
        LINES.put(key, Optional.ofNullable(l));
        return l;
    }

    // ------------------------------------------------------------------ traffic

    /** Traffic from which a road is a highway, a main road, a country road. */
    static final double[] FLOW = {900, 300, 60};

    /**
     * The people on a road: over all pairs of places whose shortest way through the network leads over it, the product of
     * their sizes over the square of that way, measured in the mean distance of places in good land. Journeys longer than
     * eight times that distance do not count: few make them. It depends on nothing but the road, so whoever asks gets the
     * same.
     */
    private static double traffic(Line q) {
        double unit = SettlementIndex.goodSpacing(), most = Math.max(8 * unit - q.length, 3 * unit);
        java.util.Map<Long, double[]> a = ways(q.a, q.b, most), b = ways(q.b, q.a, most);
        double sum = 0;
        for (var i : a.entrySet()) {
            double da = i.getValue()[0];
            double[] other = b.get(i.getKey());
            if (other != null && other[0] <= da + q.length) continue;   // nearer to b without this road
            for (var j : b.entrySet()) {
                double db = j.getValue()[0];
                double[] back = a.get(j.getKey());
                if (da + db > most || back != null && back[0] <= db + q.length) continue;
                double w = (da + q.length + db) / unit;
                sum += i.getValue()[1] * j.getValue()[1] / (w * w);
            }
        }
        return sum;
    }

    /** All places within {@code most} of {@code s} along the roads, but not over the one to {@code not}: {way, size}. */
    private static java.util.Map<Long, double[]> ways(SettlementIndex.Settlement s, SettlementIndex.Settlement not, double most) {
        java.util.Map<Long, double[]> done = new java.util.TreeMap<>();
        java.util.PriorityQueue<Object[]> open = new java.util.PriorityQueue<>((x, y) -> {
            int c = Double.compare((double) x[0], (double) y[0]);
            return c != 0 ? c : Long.compare(((SettlementIndex.Settlement) x[1]).id(), ((SettlementIndex.Settlement) y[1]).id());
        });
        open.add(new Object[]{0.0, s});
        while (!open.isEmpty()) {
            Object[] q = open.poll();
            double d = (double) q[0];
            SettlementIndex.Settlement u = (SettlementIndex.Settlement) q[1];
            if (done.putIfAbsent(u.id(), new double[]{d, u.buildings()}) != null) continue;
            for (Nb n : neighbours(u)) {
                if (done.containsKey(n.s().id()) || u.id() == s.id() && n.s().id() == not.id() || u.id() == not.id() && n.s().id() == s.id()) continue;
                Line l = line(u, n);
                if (l != null && d + l.length <= most) open.add(new Object[]{d + l.length, n.s()});
            }
        }
        return done;
    }

    private static Line makeLine(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift) {
        double ax = a.x(), az = a.z(), bx = b.x() + bShift, bz = b.z();
        double d = Math.hypot(bx - ax, bz - az);
        double dir = Math.atan2(bz - az, bx - ax);
        // where the road leaves each settlement: a fixed way out from the middle, along one of 16 directions, and straight on
        // for a while (so the plan of the settlement and the road outside need not know each other)
        double ra = SettlementIndex.coreRadius(a.buildings()) + JOINT, rb = SettlementIndex.coreRadius(b.buildings()) + JOINT;
        if (ra + rb > d - 40) {
            double k = Math.max(0.2, (d - 40) / (ra + rb));
            ra *= k;
            rb *= k;
        }
        double da = Route.ANGLE[Route.nearestDir(dir + (SettlementIndex.unit(SettlementIndex.mix(key, 3, 4)) - 0.5) * 0.5)];
        double db = Route.ANGLE[Route.nearestDir(dir + Math.PI + (SettlementIndex.unit(SettlementIndex.mix(key, 5, 6)) - 0.5) * 0.5)];
        double[] pa = inTile(ax + ra * Math.cos(da), az + ra * Math.sin(da)), pb = inTile(bx + rb * Math.cos(db), bz + rb * Math.sin(db));
        double lead = Math.min(28, Math.hypot(pb[0] - pa[0], pb[1] - pa[1]) / 4);
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[]{pa[0] + lead * Math.cos(da), pa[1] + lead * Math.sin(da)});
        pts.add(new double[]{pb[0] + lead * Math.cos(db), pb[1] + lead * Math.sin(db)});
        meander(pts, key, 0);
        around(pts, a, b, bShift);
        pts.add(0, pa);
        pts.add(pb);
        double[] xs = new double[pts.size()], zs = new double[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            xs[i] = pts.get(i)[0];
            zs[i] = pts.get(i)[1];
        }
        // no roads over open sea (coarse climate elevation along the line)
        int cb = SettlementIndex.coarseBlocks();
        double step = Math.max(48, cb / 8.0);
        float tSum = 0, hSum = 0;
        int nc = 0;
        double total = 0, run = 0;
        for (int i = 0; i + 1 < xs.length; i++) total += Math.hypot(xs[i + 1] - xs[i], zs[i + 1] - zs[i]);
        for (int i = 0; i + 1 < xs.length; i++) {
            double sl = Math.hypot(xs[i + 1] - xs[i], zs[i + 1] - zs[i]);
            int n = Math.max(1, (int) Math.ceil(sl / step));
            for (int k = 0; k < n; k++) {
                double t = (double) k / n;
                float[] c = SiteClimate.at(xs[i] + t * (xs[i + 1] - xs[i]) + 0.5, zs[i] + t * (zs[i + 1] - zs[i]) + 0.5, cb);
                if (c == null) continue;
                // below sea level on the (smooth) coarse field away from the ends: the line would cross the sea;
                // near the ends the coarse field dips at coasts, so only clearly marine cells count there
                double arc = run + t * sl;
                boolean nearEnd = arc < 0.5 * cb || total - arc < 0.5 * cb;
                if (c[0] < (nearEnd ? -15f : 0f)) return null;
                tSum += c[1];
                hSum += c[4];
                nc++;
            }
            run += sl;
        }
        return new Line(key, a, b, bShift, xs, zs, total + ra + rb, nc > 0 ? tSum / nc : 10f, nc > 0 ? hSum / nc : 1f);
    }

    /** Gives a line its bends: the middle of every piece moves aside, four times over. */
    private static void meander(List<double[]> pts, long key, int first) {
        double[] amp = {0.16, 0.11, 0.07, 0.045};
        for (int lev = first; lev < amp.length; lev++) {
            List<double[]> nx = new ArrayList<>();
            for (int i = 0; i + 1 < pts.size(); i++) {
                double[] p = pts.get(i), q = pts.get(i + 1);
                nx.add(p);
                double sl = Math.hypot(q[0] - p[0], q[1] - p[1]);
                if (sl < 48) continue;
                double u = (SettlementIndex.unit(SettlementIndex.mix(key, lev * 64L + i, 7)) - 0.5) * 2;
                double nxv = -(q[1] - p[1]) / sl, nzv = (q[0] - p[0]) / sl;
                double off = u * amp[lev] * sl;
                nx.add(new double[]{(p[0] + q[0]) / 2 + nxv * off, (p[1] + q[1]) / 2 + nzv * off});
            }
            nx.add(pts.get(pts.size() - 1));
            pts.clear();
            pts.addAll(nx);
        }
    }

    /** Moves a point at least 14 blocks into the terrain tile it lies in. */
    private static double[] inTile(double x, double z) {
        int T = Terrain.size();
        double tx = Math.floor(x / T) * T, tz = Math.floor(z / T) * T;
        return new double[]{Math.floor(Math.max(tx + 14, Math.min(tx + T - 14, x))) + 0.5, Math.floor(Math.max(tz + 14, Math.min(tz + T - 14, z))) + 0.5};
    }

    /** Leads a line round the ground of other settlements it would run through. */
    private static void around(List<double[]> pts, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift) {
        double x0 = Double.MAX_VALUE, z0 = x0, x1 = -x0, z1 = -x0;
        for (double[] p : pts) {
            x0 = Math.min(x0, p[0]);
            z0 = Math.min(z0, p[1]);
            x1 = Math.max(x1, p[0]);
            z1 = Math.max(z1, p[1]);
        }
        int M = SettlementIndex.coreRadius(SettlementIndex.MAX_BUILDINGS) + 100;
        for (SettlementIndex.Placed c : SettlementIndex.inland((int) x0 - M, (int) z0 - M, (int) x1 + M, (int) z1 + M)) {
            if (c.s().id() == a.id() && c.shiftX() == 0 || c.s().id() == b.id() && c.shiftX() == bShift) continue;
            double r = SettlementIndex.coreRadius(c.s().buildings()) + 64;
            for (int i = 1; i < pts.size() - 1; i++) {
                double[] p = pts.get(i);
                double dx = p[0] - c.x(), dz = p[1] - c.s().z(), d = Math.hypot(dx, dz);
                if (d >= r || d < 1e-6) continue;
                p[0] = c.x() + dx / d * r;
                p[1] = c.s().z() + dz / d * r;
            }
        }
    }

    // ------------------------------------------------------------------ the last stretch

    /** The vertex of a link's line up to which its beginning (or from which its end) follows the place there. */
    private static int turn(Link l, boolean atA) {
        int n = l.xs.length;
        double x = atA ? l.a.x() : l.bx(), z = atA ? l.a.z() : l.b.z();
        double r = SettlementIndex.coreRadius((atA ? l.a : l.b).buildings()) + JOINT + 1.42 * SettlementIndex.reach() + 40;
        for (int k = 1; k < n / 2; k++) {
            int i = atA ? k : n - 1 - k;
            if (Math.hypot(l.xs[i] - x, l.zs[i] - z) > r) return i;
        }
        return atA ? (n - 1) / 2 : n / 2;
    }

    /** The land {x0, z0, x1, z1} on which that stretch may run, wherever the place stands. */
    private static double[] last(Link l, boolean atA) {
        double x = atA ? l.a.x() : l.bx(), z = atA ? l.a.z() : l.b.z();
        double r = SettlementIndex.coreRadius((atA ? l.a : l.b).buildings()) + JOINT + SettlementIndex.reach();
        double[] q = {x - r, z - r, x + r, z + r};
        int n = l.xs.length, k = turn(l, atA);
        for (int i = atA ? 0 : k; i <= (atA ? k : n - 1); i++) {
            q[0] = Math.min(q[0], l.xs[i]);
            q[1] = Math.min(q[1], l.zs[i]);
            q[2] = Math.max(q[2], l.xs[i]);
            q[3] = Math.max(q[3], l.zs[i]);
        }
        q[0] -= 60;
        q[1] -= 60;
        q[2] += 60;
        q[3] += 60;
        return q;
    }

    /**
     * A link as it runs on the ground: at the ends asked for, the last stretch leads to where the place stands. May wait for
     * the ground there. Distances along the link stay those of the listed line, so everything beside the middle of a road is
     * the same whichever ends are known.
     */
    static Link standing(Link l, boolean atA, boolean atB) {
        if (!atA && !atB) return l;
        long key = SettlementIndex.mix(l.key, atA ? 1 : 0, atB ? 1 : 0);
        Link c = STANDING.get(key);
        if (c != null) return c;
        SettlementIndex.Placed a = atA ? SettlementIndex.onGround(new SettlementIndex.Placed(l.a, 0)) : null, b = atB ? SettlementIndex.onGround(new SettlementIndex.Placed(l.b, l.bShift)) : null;
        c = led(l, atA, a, atB, b);
        if (STANDING.size() > 20_000) STANDING.clear();
        STANDING.put(key, c);
        return c;
    }

    /** {@link #standing} as far as the places are decided already; never waits. For maps. */
    public static Link asKnown(Link l) {
        SettlementIndex.Standing a = SettlementIndex.peek(new SettlementIndex.Placed(l.a, 0)), b = SettlementIndex.peek(new SettlementIndex.Placed(l.b, l.bShift));
        return standing(l, a.decided(), b.decided());
    }

    private static Link led(Link l, boolean atA, SettlementIndex.Placed a, boolean atB, SettlementIndex.Placed b) {
        int n = l.xs.length, ia = turn(l, true), ib = turn(l, false);
        List<double[]> p = new ArrayList<>();   // {x, z, arc}
        if (atA) {
            List<double[]> q = stretch(l, true, a, ia);
            double all = 0, at = 0;
            for (int i = 1; i < q.size(); i++) all += dist(q.get(i), q.get(i - 1));
            for (int i = 0; i < q.size() - 1; i++) {
                if (i > 0) at += dist(q.get(i), q.get(i - 1));
                p.add(new double[]{q.get(i)[0], q.get(i)[1], l.cum[ia] * at / Math.max(1e-6, all)});
            }
        } else for (int i = 0; i < ia; i++) p.add(new double[]{l.xs[i], l.zs[i], l.cum[i]});
        for (int i = ia; i <= ib; i++) p.add(new double[]{l.xs[i], l.zs[i], l.cum[i]});
        if (atB) {
            List<double[]> q = stretch(l, false, b, ib);   // from the place outwards
            double all = 0, at = 0;
            for (int i = 1; i < q.size(); i++) all += dist(q.get(i), q.get(i - 1));
            for (int i = q.size() - 2; i >= 0; i--) {
                at += dist(q.get(i), q.get(i + 1));
                p.add(new double[]{q.get(i)[0], q.get(i)[1], l.cum[ib] + (l.length() - l.cum[ib]) * at / Math.max(1e-6, all)});
            }
        } else for (int i = ib + 1; i < n; i++) p.add(new double[]{l.xs[i], l.zs[i], l.cum[i]});
        double[] xs = new double[p.size()], zs = new double[xs.length], cum = new double[xs.length];
        for (int i = 0; i < xs.length; i++) {
            xs[i] = p.get(i)[0];
            zs[i] = p.get(i)[1];
            cum[i] = p.get(i)[2];
        }
        Link q = new Link(l.key, l.a, l.b, l.bShift, l.cls, l.width, l.traffic, xs, zs, cum, l.tAnn, l.hi);
        q.bareA = atA && a == null;
        q.bareB = atB && b == null;
        return q;
    }

    private static double dist(double[] p, double[] q) {
        return Math.hypot(p[0] - q[0], p[1] - q[1]);
    }

    /** The line from a place that stands at {@code at} (null: none does, the road runs through the listed point) to vertex {@code k} of its link. */
    private static List<double[]> stretch(Link l, boolean atA, SettlementIndex.Placed at, int k) {
        double x = at != null ? at.x() : atA ? l.a.x() : l.bx(), z = at != null ? at.s().z() : (atA ? l.a : l.b).z();
        double tx = l.xs[k], tz = l.zs[k], d = Math.hypot(tx - x, tz - z), dir = Math.atan2(tz - z, tx - x);
        double r = at == null ? 0 : Math.min(SettlementIndex.coreRadius(at.s().buildings()) + JOINT, Math.max(0.3 * d, d - 40));
        double h = Route.ANGLE[Route.nearestDir(dir + (SettlementIndex.unit(SettlementIndex.mix(l.key, atA ? 3 : 5, 9)) - 0.5) * 0.5)];
        double[] p = inTile(x + r * Math.cos(h), z + r * Math.sin(h));
        double lead = Math.min(28, Math.hypot(tx - p[0], tz - p[1]) / 4);
        List<double[]> q = new ArrayList<>();
        q.add(new double[]{p[0] + lead * Math.cos(h), p[1] + lead * Math.sin(h)});
        q.add(new double[]{tx, tz});
        meander(q, SettlementIndex.mix(l.key, atA ? 11 : 12, 13), 1);
        double[] box = last(l, atA);
        for (int i = 0; i < q.size() - 1; i++) {
            double[] o = q.get(i);
            o[0] = Math.max(box[0] + 2, Math.min(box[2] - 2, o[0]));
            o[1] = Math.max(box[1] + 2, Math.min(box[3] - 2, o[1]));
        }
        q.add(0, p);
        return q;
    }

    // ------------------------------------------------------------------ joints

    /** Where a road leaves the ground a settlement plans: middle of a column, walking level (whole), heading away from the settlement. */
    public record Joint(double x, double z, double y, double heading) {
    }

    /**
     * The joint of link {@code l} at settlement {@code s}, in s's own frame: the point the network names, moved to dry and even
     * ground near it. It reads only the terrain tile the point lies in, so the settlement's plan and the road's tile find
     * the same one.
     */
    static Joint joint(Link l, SettlementIndex.Settlement s) {
        boolean atA = s.id() == l.a.id();
        int n = l.xs.length;
        double px = atA ? l.pax : l.pbx - l.bShift, pz = atA ? l.paz : l.pbz;
        double qx = atA ? l.xs[1] : l.xs[n - 2] - l.bShift, qz = atA ? l.zs[1] : l.zs[n - 2];
        double heading = Route.ANGLE[Route.nearestDir(Math.atan2(qz - pz, qx - px))];
        int T = Terrain.size(), xi = (int) Math.floor(px), zi = (int) Math.floor(pz);
        Terrain t = Terrain.tile(Math.floorDiv(xi, T) * T, Math.floorDiv(zi, T) * T);
        short[] dw = t.waterDistance();
        int bx = xi, bz = zi;
        double best = Double.MAX_VALUE;
        for (int dz = -28; dz <= 28; dz += 2)
            for (int dx = -28; dx <= 28; dx += 2) {
                int x = xi + dx, z = zi + dz;
                if (!t.in(x - 10, z - 10) || !t.in(x + 10, z + 10)) continue;
                int w = dw[t.i(x, z)];
                if (w <= 10) continue;
                double steep = Math.max(Math.abs(t.ground(x + 3, z) - t.ground(x - 3, z)), Math.abs(t.ground(x, z + 3) - t.ground(x, z - 3)));
                double c = Math.hypot(dx, dz) + 4 * Math.max(0, steep - 2) + (w < 20 ? 6 : 0);
                if (c < best) {
                    best = c;
                    bx = x;
                    bz = z;
                }
            }
        if (best == Double.MAX_VALUE) return null;
        return new Joint(bx + 0.5, bz + 0.5, Math.round(t.mean(bx, bz, 1)), heading);
    }

    // ------------------------------------------------------------------ queries

    /** The links that may come within {@code pad} of the block rectangle [x0, x1) x [z0, z1), as they run on the ground there. */
    static List<PlacedLink> onGround(int x0, int z0, int x1, int z1, int pad) {
        List<PlacedLink> out = new ArrayList<>();
        for (PlacedLink pl : linksIn(x0, z0, x1, z1, pad + SettlementIndex.reach() + SettlementIndex.coreRadius(SettlementIndex.MAX_BUILDINGS) + JOINT + 60)) {
            boolean[] at = new boolean[2];
            for (int e = 0; e < 2; e++) {
                double[] q = last(pl.l, e == 0);
                at[e] = q[0] + pl.shiftX < x1 + pad && q[2] + pl.shiftX > x0 - pad && q[1] < z1 + pad && q[3] > z0 - pad;
            }
            Link l = standing(pl.l, at[0], at[1]);
            if (l.maxX + pl.shiftX < x0 - pad || l.minX + pl.shiftX >= x1 + pad || l.maxZ < z0 - pad || l.minZ >= z1 + pad) continue;
            out.add(new PlacedLink(l, pl.shiftX));
        }
        return out;
    }

    /** Links whose outer leg passes within the block rectangle [x0, x1) x [z0, z1) (plus {@code pad}), in that frame. */
    public static List<PlacedLink> linksIn(int x0, int z0, int x1, int z1, int pad) {
        List<PlacedLink> out = new ArrayList<>();
        if (!enabled()) return out;
        int M = (int) Math.ceil(maxTrunk() * 1.5) + 200;
        List<SettlementIndex.Placed> all = SettlementIndex.inland(x0 - M, z0 - M, x1 + M, z1 + M);
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (SettlementIndex.Placed pa : all) {
            for (Nb nb : neighbours(pa.s())) {
                if (nb.s().id() < pa.s().id()) continue;   // each link once, from its lower-id end
                Link l = link(pa.s(), nb);
                if (l == null) continue;
                int sh = pa.shiftX();
                if (l.maxX + sh < x0 - pad || l.minX + sh >= x1 + pad || l.maxZ < z0 - pad || l.minZ >= z1 + pad) continue;
                if (!seen.add(l.key * 31 + sh)) continue;
                out.add(new PlacedLink(l, sh));
            }
        }
        return out;
    }

    /**
     * The links of a settlement where it stands, each with the shift that puts it in s's own frame and led to s. None for a
     * place that no road goes to.
     */
    public static List<PlacedLink> linksOf(SettlementIndex.Settlement s) {
        List<PlacedLink> out = new ArrayList<>();
        if (!enabled() || s.livelihood() == Livelihood.FISHING) return out;
        int M = SettlementIndex.reach() + 1;
        for (SettlementIndex.Placed p : SettlementIndex.inland(s.x() - M, s.z() - M, s.x() + M + 1, s.z() + M + 1)) {
            if (p.s().id() != s.id() || p.shiftX() != 0) continue;
            for (Nb nb : neighbours(p.s())) {
                Link l = link(p.s(), nb);
                if (l == null) continue;
                boolean a = s.id() == l.a.id();
                out.add(new PlacedLink(standing(l, a, !a), a ? 0 : -l.bShift));
            }
        }
        return out;
    }
}
