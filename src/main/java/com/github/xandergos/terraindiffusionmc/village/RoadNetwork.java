package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;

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
 * also joined by a second relative-neighbourhood graph over the large ones only, and their roads are main roads. Links
 * between two small hamlets are sometimes left out (some remote hamlets stay unlinked), and lines over open sea (judged on
 * the coarse climate elevation) are dropped. Fishing places on cold coasts have no roads: they are reached by sea, as the
 * towns of Greenland are.
 *
 * <p><b>Rank.</b> How a road is built follows from its traffic: between any two places as many people travel as the product
 * of their sizes over the square of the way between them (the gravity model of trips), each along the shortest way through
 * the network; the rank of a road comes from the sum over all pairs near it whose way leads over it ({@link #traffic}).
 *
 * <p><b>Reach.</b> The settlement list is made region by region, and a road in new country has to wait for the regions it
 * reads. So every question here has a short reach that depends on the road alone: {@link #maxLen()} for who is joined to
 * whom, {@value #ROUND} mean distances round the middle of a road for its rank.
 *
 * <p><b>Known and not known.</b> The main thread and the render thread never wait for the list ({@link
 * SettlementIndex#missed}). What they are told here may leave roads out; {@link #missed} says so, and nothing of it is
 * remembered, so a road is the same whoever asked first.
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
    /** Settlements of this many buildings or more are joined by main roads. */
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
        /** Up to where from its beginning, and from where to its end, the road runs to a place whose ground is known; the lengths of {@link #cum}. */
        private double knownA = -1, knownB = Double.POSITIVE_INFINITY;

        /** Blocks on foot from a point of the road to its beginning or its end, as it runs. */
        double left(boolean toA, double arc) {
            double sum = 0;
            for (int i = 1; i < xs.length; i++) {
                double d = Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]), span = cum[i] - cum[i - 1];
                double past = span <= 0 ? arc >= cum[i] ? 1 : 0 : Math.max(0, Math.min(1, (arc - cum[i - 1]) / span));
                sum += d * (toA ? past : 1 - past);
            }
            return sum;
        }

        /**
         * Within how many blocks {@link #left} is true: 0 on the last stretch before a place that is known, else as far as the
         * place may stand from where it is listed, as a round number. The same for everybody who asks at one point of the road.
         */
        double about(boolean toA, double arc) {
            if (toA ? arc <= knownA : arc >= knownB) return 0;
            int r = reach(toA ? a : b), n = 100;
            while (n < 0.9 * r) n *= n == 100 || n == 1000 || n == 10_000 ? 5 : 2;
            return n;
        }

        /** Whether villages stand at both of its ends, as far as is known. */
        public boolean joins() {
            return !bareA && !bareB;
        }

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

    private static final ConcurrentHashMap<Long, List<Nb>> NBS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Answer> LINKS = WorldCaches.kept(new ConcurrentHashMap<>());
    /** What is known of the road between two neighbours: nothing yet, or the road (null: there is none, the sea lies between). */
    public record Answer(boolean known, Link link) {
    }

    private static final Answer NOT_YET = new Answer(false, null);
    /** How often a thread was told less than there is, and how often it had been when it last asked {@link #missed}. */
    private static final ThreadLocal<int[]> MISSES = ThreadLocal.withInitial(() -> new int[2]);

    /**
     * How often this thread has been told less than there is, by the list or here. What was worked out while the number
     * went up is not to be kept.
     */
    static int misses() {
        int[] m = MISSES.get();
        if (SettlementIndex.missed()) m[0]++;
        return m[0];
    }

    /**
     * Whether something was left out of what this thread was told since the last call, by the settlement list or by the
     * roads, because it may not wait: to be asked in place of {@link SettlementIndex#missed} by who asks for roads.
     */
    public static boolean missed() {
        int n = misses();
        int[] m = MISSES.get();
        boolean r = n != m[1];
        m[1] = n;
        return r;
    }

    /** The bare lines, before anybody has asked how much they are used. */
    private static final ConcurrentHashMap<Long, Optional<Line>> LINES = WorldCaches.kept(new ConcurrentHashMap<>());

    record Line(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift, double[] xs, double[] zs, double length, float tAnn, float hi,
                        double minX, double minZ, double maxX, double maxZ) {
    }

    /** Links with one end or both led to where the places stand; the key holds which. */
    private static final ConcurrentHashMap<Long, Link> STANDING = WorldCaches.kept(new ConcurrentHashMap<>());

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
        MonasteryRoads.clear();
        CastleRoads.clear();
    }

    /** Longest link (blocks). */
    public static double maxLen() {
        return 6.0 * SettlementIndex.goodSpacing();
    }

    /**
     * Whether this end of a link is a monastery ({@link MonasteryRoads}) or a castle ({@link CastleRoads}) and no settlement
     * of the list: it has no plan, and {@link SettlementIndex} knows nothing of it.
     */
    public static boolean lone(SettlementIndex.Settlement s) {
        return MonasteryRoads.is(s) || CastleRoads.is(s);
    }

    // ------------------------------------------------------------------ graph

    /** The settlements linked to {@code s}, in s's frame (cached). */
    public static List<Nb> neighbours(SettlementIndex.Settlement s) {
        if (s.livelihood() == Livelihood.FISHING) return List.of();
        List<Nb> c = NBS.get(s.id());
        if (c != null) return c;
        Home h = Home.now();
        if (s.world() != h.world()) return List.of();
        int before = misses();
        c = computeNeighbours(s);
        if (misses() != before) return c;   // not all of them are known to this thread
        if (NBS.size() > 20_000) NBS.clear();
        return h.put(NBS, s.id(), c);
    }

    private static List<Nb> computeNeighbours(SettlementIndex.Settlement s) {
        int M = (int) Math.ceil(maxLen()) + 1;
        List<SettlementIndex.Placed> all = SettlementIndex.inland(s.x() - M, s.z() - M, s.x() + M + 1, s.z() + M + 1);
        List<Nb> out = new ArrayList<>();
        int me = index(all, s, 0);
        if (me < 0) return out;
        for (int k = 0; k < all.size(); k++) {
            SettlementIndex.Placed b = all.get(k);
            if (k != me && joined(all, me, k)) out.add(new Nb(b.s(), b.shiftX(), s.buildings() >= BIG && b.s().buildings() >= BIG));
        }
        return out;
    }

    private static int index(List<SettlementIndex.Placed> all, SettlementIndex.Settlement s, int shift) {
        for (int k = 0; k < all.size(); k++) if (all.get(k).s().id() == s.id() && all.get(k).shiftX() == shift) return k;
        return -1;
    }

    /** Whether two of these places are neighbours, as any two places or as two large ones among the large ones. */
    private static boolean joined(List<SettlementIndex.Placed> all, int i, int j) {
        SettlementIndex.Placed a = all.get(i), b = all.get(j);
        double ax = a.x(), az = a.s().z(), bx = b.x(), bz = b.s().z(), d = square(ax - bx, az - bz);
        boolean any = d <= square(maxLen(), 0), large = any && a.s().buildings() >= BIG && b.s().buildings() >= BIG;
        for (int k = 0; k < all.size() && (any || large); k++) {
            if (k == i || k == j) continue;
            SettlementIndex.Placed c = all.get(k);
            if (square(c.x() - ax, c.s().z() - az) >= d || square(c.x() - bx, c.s().z() - bz) >= d) continue;
            any = false;
            if (c.s().buildings() >= BIG) large = false;
        }
        if (large) return true;
        // remote hamlets: some pairs of hamlets stay unlinked
        long lo = Math.min(a.s().id(), b.s().id()), hi = Math.max(a.s().id(), b.s().id());
        return any && (Math.max(a.s().buildings(), b.s().buildings()) > 6 || SettlementIndex.unit(SettlementIndex.mix(lo, hi, 0x40AD)) >= 0.35);
    }

    private static double square(double x, double z) {
        return x * x + z * z;
    }

    /** The road between s and its neighbour nb, as far as this thread can know it. */
    public static Answer link(SettlementIndex.Settlement s, Nb nb) {
        long key = key(s, nb.s());
        Answer c = LINKS.get(key);
        if (c != null) return c;
        Home h = Home.now();
        if (s.world() != h.world() || nb.s().world() != h.world()) return NOT_YET;   // (nor ever: their world is closed)
        int before = misses();
        Line q = line(s, nb);
        Link l = null;
        if (q != null) {
            double f = traffic(q);
            int nMin = Math.min(q.a.buildings(), q.b.buildings()), cls = f >= FLOW[0] && nMin >= 12 ? HIGHWAY : f >= FLOW[1] && nMin >= 6 || nb.trunk() ? TRUNK : f >= FLOW[2] ? ROAD : PATH;
            int width = switch (cls) {
                case HIGHWAY -> 8;
                case TRUNK -> 5;
                case ROAD -> 3;
                default -> SettlementIndex.unit(SettlementIndex.mix(key, 1, 2)) < 0.5 ? 1 : 2;
            };
            l = new Link(key, q.a, q.b, q.bShift, cls, width, f, q.xs, q.zs, q.tAnn, q.hi);
        }
        if (misses() != before) return NOT_YET;
        c = new Answer(true, l);
        if (LINKS.size() > 20_000) LINKS.clear();
        return h.put(LINKS, key, c);
    }

    private static long key(SettlementIndex.Settlement s, SettlementIndex.Settlement q) {
        return SettlementIndex.mix(Math.min(s.id(), q.id()), Math.max(s.id(), q.id()), 0x70AD);
    }

    /** The line between s and its neighbour nb; null when it would cross the sea, or when it cannot be known yet ({@link #misses}). */
    private static Line line(SettlementIndex.Settlement s, Nb nb) {
        long key = key(s, nb.s());
        Optional<Line> c = LINES.get(key);
        if (c != null) return c.orElse(null);
        Home h = Home.now();
        int before = misses();
        boolean low = s.id() < nb.s().id();
        Line l = low ? makeLine(key, s, nb.s(), nb.shift()) : makeLine(key, nb.s(), s, -nb.shift());
        if (misses() != before) return null;
        if (LINES.size() > 20_000) LINES.clear();
        if (s.world() != h.world() || nb.s().world() != h.world()) return l;
        return h.put(LINES, key, Optional.ofNullable(l)).orElse(null);
    }

    // ------------------------------------------------------------------ traffic

    /** Traffic from which a road is a highway, a main road, a country road. */
    static final double[] FLOW = {800, 400, 100};

    /** Mean distances of places in good land round the middle of a road within which its traffic is counted. */
    static final double ROUND = 5;

    /**
     * The people on a road: over the pairs of places near it whose shortest way leads over it, the product of their sizes
     * over the square of that way, measured in the mean distance of places in good land. Counted are the places within
     * {@value #ROUND} times that distance round the middle of the road, joined as if there were no others, and journeys up
     * to eight times that distance: few go farther. So it reads a small part of the list, the same whoever asks.
     */
    private static double traffic(Line q) {
        double unit = SettlementIndex.goodSpacing(), R = ROUND * unit, mx = (q.a.x() + q.b.x() + q.bShift) / 2.0, mz = (q.a.z() + q.b.z()) / 2.0;
        List<SettlementIndex.Placed> p = SettlementIndex.inland((int) Math.floor(mx - R), (int) Math.floor(mz - R), (int) Math.ceil(mx + R) + 1, (int) Math.ceil(mz + R) + 1);
        p.removeIf(o -> square(o.x() - mx, o.s().z() - mz) > R * R);
        int n = p.size(), a = index(p, q.a, 0), b = index(p, q.b, q.bShift);
        if (a < 0 || b < 0) return 0;
        double[][] way = new double[n][];
        for (int i = 0; i < n; i++) {
            way[i] = new double[n];
            java.util.Arrays.fill(way[i], Double.POSITIVE_INFINITY);
        }
        for (int i = 0; i < n; i++)
            for (int j = i + 1; j < n; j++) {
                if (i == Math.min(a, b) && j == Math.max(a, b) || !joined(p, i, j)) continue;
                Line l = line(p.get(i).s(), new Nb(p.get(j).s(), p.get(j).shiftX() - p.get(i).shiftX(), false));
                if (l != null) way[i][j] = way[j][i] = l.length;
            }
        double most = Math.max(8 * unit - q.length, 3 * unit), sum = 0;
        double[] da = ways(way, a), db = ways(way, b);
        for (int i = 0; i < n; i++) {
            if (db[i] <= da[i] + q.length) continue;   // nearer to b without this road
            for (int j = 0; j < n; j++) {
                if (da[j] <= db[j] + q.length || da[i] + db[j] > most) continue;
                sum += p.get(i).s().buildings() * (double) p.get(j).s().buildings() / square((da[i] + q.length + db[j]) / unit, 0);
            }
        }
        return sum;
    }

    /** The shortest ways from one place to all others (Dijkstra). */
    private static double[] ways(double[][] way, int from) {
        int n = way.length;
        double[] d = new double[n];
        boolean[] done = new boolean[n];
        java.util.Arrays.fill(d, Double.POSITIVE_INFINITY);
        d[from] = 0;
        while (true) {
            int u = -1;
            for (int i = 0; i < n; i++) if (!done[i] && d[i] < Double.POSITIVE_INFINITY && (u < 0 || d[i] < d[u])) u = i;
            if (u < 0) return d;
            done[u] = true;
            for (int i = 0; i < n; i++) if (d[u] + way[u][i] < d[i]) d[i] = d[u] + way[u][i];
        }
    }

    /** The line from one place to another, whether or not the network joins them; null where the sea lies between, or what it runs over is not known yet. */
    static Line makeLine(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift) {
        double ax = a.x(), az = a.z(), bx = b.x() + bShift, bz = b.z();
        double d = Math.hypot(bx - ax, bz - az);
        double dir = Math.atan2(bz - az, bx - ax);
        // where the road leaves each settlement: a fixed way out from the middle, along one of 16 directions, and straight on
        // for a while (so the plan of the settlement and the road outside need not know each other)
        double ra = edge(a), rb = edge(b);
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
        // a harbour may be listed out in the bay it is named after, while its houses will stand on the shore: water from there
        // to the first land does not count, if that lies where the place can still be
        double fromA = a.livelihood().bySea() ? SettlementIndex.reach(a) - ra : 0, fromB = b.livelihood().bySea() ? SettlementIndex.reach(b) - rb : 0, sea = -1;
        boolean land = false;
        for (int i = 0; i + 1 < xs.length; i++) {
            double sl = Math.hypot(xs[i + 1] - xs[i], zs[i + 1] - zs[i]);
            int n = Math.max(1, (int) Math.ceil(sl / step));
            for (int k = 0; k < n; k++) {
                double t = (double) k / n;
                float[] c = SiteClimate.at(xs[i] + t * (xs[i + 1] - xs[i]) + 0.5, zs[i] + t * (zs[i + 1] - zs[i]) + 0.5, cb);
                if (c == null) {   // the land is not known yet
                    MISSES.get()[0]++;
                    return null;
                }
                // below sea level on the (smooth) coarse field away from the ends: the line would cross the sea;
                // near the ends the coarse field dips at coasts, so only clearly marine cells count there
                double arc = run + t * sl;
                boolean nearEnd = arc < 0.5 * cb || total - arc < 0.5 * cb;
                if (c[0] >= 0) land = true;
                if (c[0] >= (nearEnd ? -15f : 0f)) {
                    if (sea >= 0) return null;   // water between two shores
                } else if (land || arc > fromA) {
                    if (sea < 0) sea = arc;
                    if (total - sea > fromB) return null;
                }
                tSum += c[1];
                hSum += c[4];
                nc++;
            }
            run += sl;
        }
        double x0 = xs[0], z0 = zs[0], x1 = x0, z1 = z0;
        for (int i = 1; i < xs.length; i++) {
            x0 = Math.min(x0, xs[i]);
            z0 = Math.min(z0, zs[i]);
            x1 = Math.max(x1, xs[i]);
            z1 = Math.max(z1, zs[i]);
        }
        return new Line(key, a, b, bShift, xs, zs, total + ra + rb, tSum / nc, hSum / nc, x0, z0, x1, z1);
    }

    /** Gives a line its bends: the middle of every piece moves aside, four times over. */
    static void meander(List<double[]> pts, long key, int first) {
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
    static double[] inTile(double x, double z) {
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

    /** How far from the middle of a place its own ways end and the roads begin: a settlement, or the monastery at the end of a road. */
    private static double edge(SettlementIndex.Settlement s) {
        return MonasteryRoads.is(s) ? MonasteryRoads.edge(s) : SettlementIndex.coreRadius(s.buildings()) + JOINT;
    }

    /** How far from where it is listed it may stand. */
    private static int reach(SettlementIndex.Settlement s) {
        return MonasteryRoads.is(s) ? Monasteries.reach() : SettlementIndex.reach(s);
    }

    /** The vertex of a link's line up to which its beginning (or from which its end) follows the place there. */
    private static int turn(Link l, boolean atA) {
        int n = l.xs.length;
        double x = atA ? l.a.x() : l.bx(), z = atA ? l.a.z() : l.b.z();
        double r = edge(atA ? l.a : l.b) + 1.42 * reach(atA ? l.a : l.b) + 40;
        for (int k = 1; k < n / 2; k++) {
            int i = atA ? k : n - 1 - k;
            if (Math.hypot(l.xs[i] - x, l.zs[i] - z) > r) return i;
        }
        return atA ? (n - 1) / 2 : n / 2;
    }

    /** The land {x0, z0, x1, z1} on which that stretch may run, wherever the place stands. */
    private static double[] last(Link l, boolean atA) {
        double x = atA ? l.a.x() : l.bx(), z = atA ? l.a.z() : l.b.z();
        double r = edge(atA ? l.a : l.b) + reach(atA ? l.a : l.b);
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
        if (!atA && !atB || CastleRoads.is(l.b)) return l;
        long key = SettlementIndex.mix(l.key, atA ? 1 : 0, atB ? 1 : 0);
        Link c = STANDING.get(key);
        if (c != null) return c;
        Home h = Home.now();
        int before = misses();
        SettlementIndex.Placed a = atA ? SettlementIndex.onGround(new SettlementIndex.Placed(l.a, 0)) : null, q = new SettlementIndex.Placed(l.b, l.bShift);
        SettlementIndex.Placed b = !atB ? null : MonasteryRoads.is(l.b) ? MonasteryRoads.onGround(q) : SettlementIndex.onGround(q);
        if (misses() != before) return l;   // as listed, until it is decided
        c = led(l, atA, a, atB, b);
        if (l.a.world() != h.world() || l.b.world() != h.world()) return c;
        if (STANDING.size() > 20_000) STANDING.clear();
        return h.put(STANDING, key, c);
    }

    /**
     * {@link #standing} as far as the places are decided already; to one that is not, the road leads where maps show it
     * ({@link SettlementIndex#about}). Never waits. For maps.
     */
    public static Link asKnown(Link l) {
        if (CastleRoads.is(l.b)) return l;
        SettlementIndex.Placed q = new SettlementIndex.Placed(l.b, l.bShift);
        SettlementIndex.Standing a = SettlementIndex.peek(new SettlementIndex.Placed(l.a, 0)), b = MonasteryRoads.is(l.b) ? MonasteryRoads.peek(q) : SettlementIndex.peek(q);
        if (a.decided() && b.decided()) return standing(l, true, true);
        return led(l, true, a.decided() ? a.place() : shown(l.a, 0), true, b.decided() ? b.place() : shown(l.b, l.bShift));
    }

    private static SettlementIndex.Placed shown(SettlementIndex.Settlement s, int shift) {
        if (MonasteryRoads.is(s)) return new SettlementIndex.Placed(s, shift);
        SettlementIndex.About at = SettlementIndex.about(s);
        return new SettlementIndex.Placed(new SettlementIndex.Settlement(s.id(), at.x(), at.z(), s.livelihood(), s.kind(), s.waterX(), s.waterZ(), s.buildings(), s.suitability(), s.coreRadius(), s.radius(), s.seed(), at.x(), at.z(), s.world()), shift);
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
        if (atA) q.knownA = l.cum[ia];
        if (atB) q.knownB = l.cum[ib];
        q.bareA = atA && a == null;
        q.bareB = atB && b == null;
        return q;
    }

    /** A link of the list whose road ends at (x, z) on the ground, in a's frame. */
    static Link endingAt(Link l, double x, double z) {
        double[] xs = l.xs.clone(), zs = l.zs.clone();
        xs[xs.length - 1] = x;
        zs[zs.length - 1] = z;
        return new Link(l.key, l.a, l.b, l.bShift, l.cls, l.width, l.traffic, xs, zs, l.cum, l.tAnn, l.hi);
    }

    private static double dist(double[] p, double[] q) {
        return Math.hypot(p[0] - q[0], p[1] - q[1]);
    }

    /** The line from a place that stands at {@code at} (null: none does, the road runs through the listed point) to vertex {@code k} of its link. */
    private static List<double[]> stretch(Link l, boolean atA, SettlementIndex.Placed at, int k) {
        double x = at != null ? at.x() : atA ? l.a.x() : l.bx(), z = at != null ? at.s().z() : (atA ? l.a : l.b).z();
        double tx = l.xs[k], tz = l.zs[k], d = Math.hypot(tx - x, tz - z), dir = Math.atan2(tz - z, tx - x);
        double r = at == null || MonasteryRoads.is(at.s()) ? 0 : Math.min(SettlementIndex.coreRadius(at.s().buildings()) + JOINT, Math.max(0.3 * d, d - 40));
        double from = at != null && MonasteryRoads.is(at.s()) ? MonasteryRoads.arrives(at.s()) : Double.NaN;
        double h = Route.ANGLE[Route.nearestDir(!Double.isNaN(from) ? from : dir + (SettlementIndex.unit(SettlementIndex.mix(l.key, atA ? 3 : 5, 9)) - 0.5) * 0.5)];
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
        // between two arms of a river nothing lies far from water: then nearer to it, or further off; the waterline comes last
        for (int k = 0; k < 6 && best == Double.MAX_VALUE; k++) {
            int far = k < 2 ? 28 : k == 2 ? 80 : T, dry = k == 0 || k == 3 ? 10 : k < 5 ? 4 : 1;
            for (int dz = -far; dz <= far; dz += 2)
                for (int dx = -far; dx <= far; dx += 2) {
                    int x = xi + dx, z = zi + dz;
                    if (!t.in(x - 10, z - 10) || !t.in(x + 10, z + 10)) continue;
                    int w = dw[t.i(x, z)];
                    if (w <= dry) continue;
                    double steep = Math.max(Math.abs(t.ground(x + 3, z) - t.ground(x - 3, z)), Math.abs(t.ground(x, z + 3) - t.ground(x, z - 3)));
                    double c = Math.hypot(dx, dz) + 4 * Math.max(0, steep - 2) + (w < 20 ? 6 : 0);
                    if (c < best) {
                        best = c;
                        bx = x;
                        bz = z;
                    }
                }
        }
        if (best == Double.MAX_VALUE) return null;
        return new Joint(bx + 0.5, bz + 0.5, Math.round(t.mean(bx, bz, 1)), heading);
    }

    // ------------------------------------------------------------------ queries

    /** All those of which {@link #onGround} looks up how they run, without looking: no ground is asked for. */
    static List<PlacedLink> roughly(int x0, int z0, int x1, int z1, int pad) {
        return linksIn(x0, z0, x1, z1, pad + Math.max(SettlementIndex.maxReach() + SettlementIndex.coreRadius(SettlementIndex.MAX_BUILDINGS) + JOINT, Monasteries.reach() + Monasteries.radius(5) + JOINT) + 60);
    }

    /** The links that may come within {@code pad} of the block rectangle [x0, x1) x [z0, z1), as they run on the ground there. */
    static List<PlacedLink> onGround(int x0, int z0, int x1, int z1, int pad) {
        List<PlacedLink> out = new ArrayList<>();
        for (PlacedLink pl : roughly(x0, z0, x1, z1, pad)) {
            // a road to a monastery is laid once that is known to stand, wherever one comes upon the road first
            if (MonasteryRoads.is(pl.l.b) && touches(pl, x0 - pad, z0 - pad, x1 + pad, z1 + pad) && MonasteryRoads.onGround(new SettlementIndex.Placed(pl.l.b, 0)) == null && MonasteryRoads.gone(pl.l.b)) continue;
            boolean[] at = new boolean[2];
            for (int e = 0; e < 2; e++) {
                double[] q = last(pl.l, e == 0);
                at[e] = q[0] + pl.shiftX < x1 + pad && q[2] + pl.shiftX > x0 - pad && q[1] < z1 + pad && q[3] > z0 - pad;
            }
            Link l = standing(pl.l, at[0], at[1]);
            if (l.maxX + pl.shiftX < x0 - pad || l.minX + pl.shiftX >= x1 + pad || l.maxZ < z0 - pad || l.minZ >= z1 + pad) continue;
            out.add(new PlacedLink(l, pl.shiftX));
        }
        if (enabled()) CastleRoads.in(x0 - pad, z0 - pad, x1 + pad, z1 + pad, out);
        return out;
    }

    /** Whether a road as listed, or its last stretch wherever its place will stand, may come into the rectangle [x0, x1) x [z0, z1). */
    private static boolean touches(PlacedLink pl, int x0, int z0, int x1, int z1) {
        Link l = pl.l;
        for (int e = 0; e < 2; e++) {
            double[] q = last(l, e == 0);
            if (q[0] + pl.shiftX < x1 && q[2] + pl.shiftX > x0 && q[1] < z1 && q[3] > z0) return true;
        }
        for (int i = 1; i < l.xs.length; i++)
            if (Math.min(l.xs[i], l.xs[i - 1]) + pl.shiftX < x1 && Math.max(l.xs[i], l.xs[i - 1]) + pl.shiftX > x0 && Math.min(l.zs[i], l.zs[i - 1]) < z1 && Math.max(l.zs[i], l.zs[i - 1]) > z0) return true;
        return false;
    }

    /**
     * Links whose outer leg passes within the block rectangle [x0, x1) x [z0, z1) (plus {@code pad}), in that frame. On the
     * main and the render thread only those known so far, see {@link #missed}. The short roads from the towns to their
     * castles are not among them.
     */
    public static List<PlacedLink> linksIn(int x0, int z0, int x1, int z1, int pad) {
        List<PlacedLink> out = new ArrayList<>();
        if (!enabled()) return out;
        // a line keeps within a quarter of its length of the straight one, so one of its ends lies this near
        int M = (int) Math.ceil(maxLen() * 0.56) + 250 + pad;
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (SettlementIndex.Placed p : SettlementIndex.inland(x0 - M, z0 - M, x1 + M, z1 + M)) {
            for (Nb nb : neighbours(p.s())) {
                Line q = line(p.s(), nb);
                if (q == null) continue;
                int sh = p.shiftX() - (p.s().id() == q.a.id() ? 0 : q.bShift);
                if (q.maxX + sh < x0 - pad || q.minX + sh >= x1 + pad || q.maxZ < z0 - pad || q.minZ >= z1 + pad || !seen.add(q.key * 31 + sh)) continue;
                Link l = link(p.s(), nb).link;
                if (l != null) out.add(new PlacedLink(l, sh));
            }
        }
        MonasteryRoads.in(x0 - pad, z0 - pad, x1 + pad, z1 + pad, out);
        return out;
    }

    /**
     * The links of a settlement, that to its castle as soon as this is decided too, each with the shift that puts it in s's own frame and led to where s stands, if that is
     * decided already. Not those to a monastery that is known not to stand: {@link MonasteryRoads#decide} has that decided. None for a
     * place that no road goes to; on the main and the render thread only those known so far, see {@link #missed}.
     */
    public static List<PlacedLink> linksOf(SettlementIndex.Settlement s) {
        List<PlacedLink> out = away(s);
        out.removeIf(l -> gone(l.l));
        Link castle = enabled() ? CastleRoads.of(s) : null;
        if (castle != null) out.add(new PlacedLink(castle, 0));
        return out;
    }

    /** The roads from a settlement to monasteries, as listed, in its own frame. May wait for the terrain models. For maps. */
    public static List<Link> toMonasteries(SettlementIndex.Settlement s) {
        return enabled() ? MonasteryRoads.of(s) : List.of();
    }

    /** Whether a road of the list is known by now to lead to a monastery that does not stand, and so was never built. Never waits. For maps. */
    public static boolean gone(Link l) {
        return MonasteryRoads.gone(l.b);
    }

    /** The road from a settlement to its castle, or null, also as long as that is not decided. Never waits. For maps. */
    public static Link toCastle(SettlementIndex.Settlement s) {
        return enabled() ? CastleRoads.of(s) : null;
    }

    /** {@link #linksOf} without the road to its castle, but with those to every monastery of the list. */
    static List<PlacedLink> away(SettlementIndex.Settlement s) {
        List<PlacedLink> out = new ArrayList<>();
        if (!enabled() || s.livelihood() == Livelihood.FISHING) return out;
        int M = SettlementIndex.maxReach() + 1;
        for (SettlementIndex.Placed p : SettlementIndex.inland(s.x() - M, s.z() - M, s.x() + M + 1, s.z() + M + 1)) {
            if (p.s().id() != s.id() || p.shiftX() != 0) continue;
            for (Nb nb : neighbours(p.s())) {
                Link l = link(p.s(), nb).link;
                if (l == null) continue;
                boolean a = s.id() == l.a.id(), stands = SettlementIndex.peek(p).decided();
                out.add(new PlacedLink(standing(l, a && stands, !a && stands), a ? 0 : -l.bShift));
            }
            for (Link l : MonasteryRoads.of(p.s())) out.add(new PlacedLink(standing(l, SettlementIndex.peek(p).decided(), false), 0));
        }
        return out;
    }
}
