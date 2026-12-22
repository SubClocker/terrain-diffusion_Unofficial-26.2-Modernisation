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
 * also joined by a second relative-neighbourhood graph over the large ones only, reaching {@link #maxTrunk()}: the
 * trunk roads. Links between two small hamlets are sometimes left out (some remote hamlets stay unlinked), links that
 * touch a hamlet are footpaths, and lines over open sea (judged on the coarse climate elevation) are dropped. Fishing
 * places on cold coasts have no roads: they are reached by sea, as the towns of Greenland are.
 *
 * <p><b>Line.</b> A link leaves each settlement at a point {@code P} on the edge of its farmland (inside the area whose
 * chunks plan the settlement anyway, {@link #zone}); between the two {@code P}s the road follows a gently meandering
 * polyline (midpoint displacement, hashed). {@link RoadRouter} then routes the real road over the finished ground of
 * each terrain tile between the points where that line crosses the tile's edges, and from each {@code P} to the
 * nearest street exit of the planned village.
 *
 * <p><b>Frames.</b> A link is stored in the canonical frame of its lower-id settlement {@code a}; {@code b} stands at
 * {@code b.x + bShift} there (planet worlds: the nearest copy across the seam). Queries return links with the shift to
 * the caller's frame.
 */
public final class RoadNetwork {
    public static final int TRUNK = 0, ROAD = 1, PATH = 2;
    /** Settlements of this many buildings or more are joined by trunk roads. */
    public static final int BIG = 20;

    /** A road between settlements a (lower id) and b, in a's canonical frame. */
    public static final class Link {
        public final long key;
        public final SettlementIndex.Settlement a, b;
        public final int bShift;
        public final int cls;
        /** Road width in blocks (footpaths 1 or 2, roads 3, trunk roads 4-5). */
        public final int width;
        /** The outer leg: from Pa to Pb, meandering. */
        public final double[] xs, zs, cum;
        /** Where the outer leg starts and ends (Pa, Pb), in a's frame. */
        public final double pax, paz, pbx, pbz;
        /** Bounding box of the outer leg. */
        public final double minX, minZ, maxX, maxZ;
        /** Annual mean temperature and moisture index at the middle (materials). */
        public final float tAnn, hi;

        Link(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift, int cls, int width,
             double[] xs, double[] zs, float tAnn, float hi) {
            this.key = key;
            this.a = a;
            this.b = b;
            this.bShift = bShift;
            this.cls = cls;
            this.width = width;
            this.xs = xs;
            this.zs = zs;
            this.cum = new double[xs.length];
            double mnx = Double.MAX_VALUE, mnz = Double.MAX_VALUE, mxx = -Double.MAX_VALUE, mxz = -Double.MAX_VALUE;
            for (int i = 0; i < xs.length; i++) {
                if (i > 0) cum[i] = cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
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

    private RoadNetwork() {
    }

    public static boolean enabled() {
        return SettlementIndex.enabled() && TerrainDiffusionConfig.readBoolean("worldgen.village_roads", true);
    }

    static void clear() {
        NBS.clear();
        LINKS.clear();
    }

    /** Longest ordinary link (blocks). */
    public static double maxLen() {
        return 6.0 * SettlementIndex.goodSpacing();
    }

    /** Longest trunk link (blocks). */
    public static double maxTrunk() {
        return 10.0 * SettlementIndex.goodSpacing();
    }

    /** Radius around a settlement's nominal centre within which its chunks plan it (roads there may use the plan). */
    public static int zone(SettlementIndex.Settlement s) {
        return s.radius() + 100;
    }

    // ------------------------------------------------------------------ graph

    /** The settlements linked to {@code s}, in s's frame (cached). */
    public static List<Nb> neighbours(SettlementIndex.Settlement s) {
        if (s.livelihood() == Livelihood.FISHING) return List.of();
        List<Nb> c = NBS.get(s.id());
        if (c != null) return c;
        SettlementIndex.missed();
        c = computeNeighbours(s);
        if (SettlementIndex.missed()) return c;   // not all of them are known to this thread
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
        SettlementIndex.Settlement a, b;
        int bShift;
        if (s.id() < nb.s().id()) {
            a = s;
            b = nb.s();
            bShift = nb.shift();
        } else {
            a = nb.s();
            b = s;
            bShift = -nb.shift();
        }
        long key = SettlementIndex.mix(a.id(), b.id(), 0x70AD);
        Optional<Link> c = LINKS.get(key);
        if (c != null) return c.orElse(null);
        Link l = makeLink(key, a, b, bShift, nb.trunk());
        if (LINKS.size() > 20_000) LINKS.clear();
        LINKS.put(key, Optional.ofNullable(l));
        return l;
    }

    private static Link makeLink(long key, SettlementIndex.Settlement a, SettlementIndex.Settlement b, int bShift, boolean trunk) {
        double ax = a.x(), az = a.z(), bx = b.x() + bShift, bz = b.z();
        double d = Math.hypot(bx - ax, bz - az);
        double dir = Math.atan2(bz - az, bx - ax);
        int nMin = Math.min(a.buildings(), b.buildings()), nMax = Math.max(a.buildings(), b.buildings());
        double L = SettlementIndex.goodSpacing();
        int cls;
        if (trunk) cls = TRUNK;
        else if (nMin <= 5 || d > 4.5 * L && nMin < 8) cls = PATH;
        else cls = ROAD;
        int width = switch (cls) {
            case TRUNK -> nMin >= 30 ? 5 : 4;
            case ROAD -> 3;
            default -> SettlementIndex.unit(SettlementIndex.mix(key, 1, 2)) < 0.5 ? 1 : 2;
        };
        // where the road leaves each settlement: on the edge of its farmland, towards the other, with a hashed offset
        double ra = Math.min(zone(a) - 8, SettlementIndex.coreRadius(a.buildings()) * 1.45 + 40);
        double rb = Math.min(zone(b) - 8, SettlementIndex.coreRadius(b.buildings()) * 1.45 + 40);
        if (ra + rb > d - 30) {
            double k = Math.max(0.2, (d - 30) / (ra + rb));
            ra *= k;
            rb *= k;
        }
        double oa = (SettlementIndex.unit(SettlementIndex.mix(key, 3, 4)) - 0.5) * 0.5;
        double ob = (SettlementIndex.unit(SettlementIndex.mix(key, 5, 6)) - 0.5) * 0.5;
        double pax = ax + ra * Math.cos(dir + oa), paz = az + ra * Math.sin(dir + oa);
        double pbx = bx + rb * Math.cos(dir + Math.PI + ob), pbz = bz + rb * Math.sin(dir + Math.PI + ob);
        // meander: midpoint displacement, 4 levels
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[]{pax, paz});
        pts.add(new double[]{pbx, pbz});
        double[] amp = {0.16, 0.11, 0.07, 0.045};
        for (int lev = 0; lev < amp.length; lev++) {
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
            pts = nx;
        }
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
        return new Link(key, a, b, bShift, cls, width, xs, zs, nc > 0 ? tSum / nc : 10f, nc > 0 ? hSum / nc : 1f);
    }

    // ------------------------------------------------------------------ queries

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

    /** The links of settlement s, each with the shift that puts it in s's own frame. */
    public static List<PlacedLink> linksOf(SettlementIndex.Settlement s) {
        List<PlacedLink> out = new ArrayList<>();
        if (!enabled()) return out;
        for (Nb nb : neighbours(s)) {
            Link l = link(s, nb);
            if (l == null) continue;
            out.add(new PlacedLink(l, s.id() == l.a.id() ? 0 : -l.bShift));
        }
        return out;
    }

    /** Where link l leaves settlement s ({@code P}), in s's own frame. */
    public static double[] exitPoint(Link l, SettlementIndex.Settlement s) {
        return s.id() == l.a.id() ? new double[]{l.pax, l.paz} : new double[]{l.pbx - l.bShift, l.pbz};
    }
}
