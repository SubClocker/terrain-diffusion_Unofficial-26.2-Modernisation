package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The roads to the monasteries: each has one, from the settlement it belongs to, or, where that is a fishing place without
 * roads, from the nearest that has some. A trodden path leads to a hermitage, a small house or a ruin, a country road to an
 * abbey. Where the sea lies between there is none, and it stands beside a landing for boats.
 *
 * <p>Such a road is a {@link RoadNetwork.Link} like any other, so the tiles, the plans of the settlements and the travellers
 * need not know about it. Its end b is a made-up settlement without buildings ({@link #is}), which is not in the list: it
 * stands where the monastery is listed, and its road ends before the gate that was planned for it on the finished ground
 * ({@link Monasteries.Gate}). Where no ground carries the monastery there is no road either ({@link #gone}): whoever lays
 * a stretch of it, plans the settlement it begins at or writes a signpost has that decided first.
 *
 * <p>A road follows from the list alone, so it is the same for every tile. The questions reach {@value #FAR_KM} km round
 * a tile for the gaps between the settlements ({@link Monasteries#leading}) and further only for the few whose road may
 * come near.
 */
final class MonasteryRoads {
    /** Km from a monastery to the settlement its road leads to, at most: the list has none farther out. */
    static final int FAR_KM = 44;
    /** Blocks from the gate of the monastery to the end of the road; the way between is the monastery's own. */
    static final double OUT = 23;
    /** Blocks of a square for which the roads are kept together. */
    private static final int SQUARE = 1024;
    private static final long MARK = 1L << 62;

    private static final ConcurrentHashMap<Long, List<RoadNetwork.PlacedLink>> SQUARES = WorldCaches.kept(new ConcurrentHashMap<>());
    /** By monastery: its road, or null in the answer where the sea lies between. */
    private static final ConcurrentHashMap<Long, RoadNetwork.Answer> LINKS = WorldCaches.kept(new ConcurrentHashMap<>());

    private MonasteryRoads() {
    }

    static void clear() {
        SQUARES.clear();
        LINKS.clear();
    }

    private static int far() {
        return (int) Math.ceil(FAR_KM / 7.68 * SettlementIndex.coarseBlocks());
    }

    // ------------------------------------------------------------------ the end that is no settlement

    /** Whether this is the end of a road at a monastery and no settlement. */
    static boolean is(SettlementIndex.Settlement s) {
        return s.id() >>> 60 == 4;
    }

    private static SettlementIndex.Settlement end(Monasteries.Monastery m, int x, int z) {
        long id = MARK | ((m.id() >> 32 & 0xFFFFFFL) << 32) | m.id() & 0xFFFFFFFFL;
        int r = Monasteries.radius(m.size());
        return new SettlementIndex.Settlement(id, x, z, Livelihood.HERDING, SiteKind.LAND, x, z, 0, 0, r, r, m.seed(), x, z, m.world());
    }

    /** The end of the road of a monastery where that is listed. */
    static SettlementIndex.Settlement end(Monasteries.Monastery m) {
        return end(m, m.x(), m.z());
    }

    /** The monastery at the end of a road, or null when it is not known (any more). */
    static Monasteries.Monastery monastery(SettlementIndex.Settlement s) {
        return s.world() != Home.now().world() ? null : Monasteries.listed((s.id() >> 32 << 40 >> 40) << 32 | s.id() & 0xFFFFFFFFL);
    }

    /** Blocks from its middle at which the road ends, about. */
    static double edge(SettlementIndex.Settlement s) {
        return s.radius() + OUT;
    }

    /**
     * Where the road ends, as {@link SettlementIndex#onGround} has it for a settlement: null when no ground carries the
     * monastery, or nobody gets there on foot. May wait for the ground.
     */
    static SettlementIndex.Placed onGround(SettlementIndex.Placed p) {
        Monasteries.Monastery m = monastery(p.s());
        return m == null ? null : at(m, Monasteries.onGround(m), p.shiftX());
    }

    /** {@link #onGround} as far as that is known; never waits. */
    static SettlementIndex.Standing peek(SettlementIndex.Placed p) {
        Monasteries.Monastery m = monastery(p.s());
        if (m == null || !Monasteries.decided(m)) return new SettlementIndex.Standing(false, null);
        return new SettlementIndex.Standing(true, at(m, Monasteries.peek(m), p.shiftX()));
    }

    /** The end of a road to one that stands here, before its gate; null when none leads there. */
    static SettlementIndex.Placed at(Monasteries.Monastery m, Monasteries.Site s, int shift) {
        if (s == null || !s.road().reached()) return null;
        double h = s.gate().out();
        return new SettlementIndex.Placed(end(m, (int) Math.floor(s.gate().x() + 0.5 + OUT * Math.cos(h)), (int) Math.floor(s.gate().z() + 0.5 + OUT * Math.sin(h))), shift);
    }

    /** Whether it is decided that this is the end of a road to a monastery that does not stand, or cannot be reached on foot: then there is no road. Never waits. */
    static boolean gone(SettlementIndex.Settlement end) {
        if (!is(end)) return false;
        SettlementIndex.Standing s = peek(new SettlementIndex.Placed(end, 0));
        return s.decided() && s.place() == null;
    }

    /** Has it decided whether the monasteries stand that a settlement has roads to. May wait for their ground. */
    static void decide(SettlementIndex.Settlement s) {
        SettlementIndex.Placed p = RoadNetwork.enabled() ? SettlementIndex.listed(new SettlementIndex.Placed(s, 0)) : null;
        if (p != null) for (RoadNetwork.Link l : of(p.s())) onGround(new SettlementIndex.Placed(l.b, 0));
    }

    /** The direction (away from the monastery) in which the road leaves the end that {@link #onGround} gave; NaN when it is not known. */
    static double arrives(SettlementIndex.Settlement end) {
        Monasteries.Monastery m = monastery(end);
        Monasteries.Site s = m == null || !Monasteries.decided(m) ? null : Monasteries.peek(m);
        return s == null ? Double.NaN : s.gate().out();
    }

    // ------------------------------------------------------------------ the roads

    /** The roads that may come within the block rectangle [x0, x1) x [z0, z1), as {@link RoadNetwork#linksIn} has them. */
    static void in(int x0, int z0, int x1, int z1, List<RoadNetwork.PlacedLink> out) {
        for (int uz = Math.floorDiv(z0, SQUARE); uz <= Math.floorDiv(z1 - 1, SQUARE); uz++)
            for (int ux = Math.floorDiv(x0, SQUARE); ux <= Math.floorDiv(x1 - 1, SQUARE); ux++)
                for (RoadNetwork.PlacedLink p : square(ux, uz)) {
                    RoadNetwork.Link l = p.l();
                    if (l.maxX + p.shiftX() < x0 || l.minX + p.shiftX() >= x1 || l.maxZ < z0 || l.minZ >= z1) continue;
                    boolean had = false;
                    for (int i = out.size() - 1; i >= 0 && is(out.get(i).l().b); i--) had |= out.get(i).l().key == l.key && out.get(i).shiftX() == p.shiftX();
                    if (!had) out.add(p);
                }
    }

    private static List<RoadNetwork.PlacedLink> square(int ux, int uz) {
        long k = SettlementIndex.key(ux, uz);
        List<RoadNetwork.PlacedLink> c = SQUARES.get(k);
        if (c != null) return c;
        Home h = Home.now();
        int before = RoadNetwork.misses(), x0 = ux * SQUARE, z0 = uz * SQUARE;
        c = new ArrayList<>();
        for (Monasteries.Monastery m : Monasteries.leading(x0, z0, x0 + SQUARE, z0 + SQUARE, far())) {
            SettlementIndex.Placed to = to(m);
            RoadNetwork.Link l = to == null ? null : link(m, to).link();
            if (l == null) continue;
            int shift = to.shiftX();
            // (the line begins at the edge of the settlement, maybe outside the square in which its middle lies, where {@link #of} asks)
            boolean here = Math.floorDiv(l.a.x() + shift, SQUARE) == ux && Math.floorDiv(l.a.z(), SQUARE) == uz;
            if (here || l.maxX + shift >= x0 && l.minX + shift < x0 + SQUARE && l.maxZ >= z0 && l.minZ < z0 + SQUARE) c.add(new RoadNetwork.PlacedLink(l, shift));
        }
        if (RoadNetwork.misses() != before) return c;   // not all of them are known to this thread
        c = List.copyOf(c);
        if (SQUARES.size() > 20_000) SQUARES.clear();
        return h.put(SQUARES, k, c);
    }

    /**
     * What is still to be worked out so that every road within {@code within} blocks (each way) of block (x, z) that leads to
     * a monastery is known to lead somewhere, one step of it, for a thread that may wait; or null. Makes nothing itself.
     */
    static Runnable undecidedNear(int x, int z, int within) {
        if (!RoadNetwork.enabled()) return null;
        for (int uz = Math.floorDiv(z - within, SQUARE); uz <= Math.floorDiv(z + within, SQUARE); uz++)
            for (int ux = Math.floorDiv(x - within, SQUARE); ux <= Math.floorDiv(x + within, SQUARE); ux++) {
                List<RoadNetwork.PlacedLink> c = SQUARES.get(SettlementIndex.key(ux, uz));
                final int fx = ux, fz = uz;
                if (c == null) return () -> square(fx, fz);
                for (RoadNetwork.PlacedLink p : c) {
                    SettlementIndex.Placed end = new SettlementIndex.Placed(p.l().b, 0);
                    if (!peek(end).decided()) return () -> onGround(end);
                }
            }
        return null;
    }

    /** The roads from a settlement to monasteries, as listed, in its own frame. */
    static List<RoadNetwork.Link> of(SettlementIndex.Settlement s) {
        List<RoadNetwork.Link> out = new ArrayList<>(1);
        for (RoadNetwork.PlacedLink p : square(Math.floorDiv(s.x(), SQUARE), Math.floorDiv(s.z(), SQUARE))) if (p.l().a.id() == s.id() && p.shiftX() == 0) out.add(p.l());
        return out;
    }

    /** Whether the list has a road towards a monastery; {@link RoadNetwork#missed} tells whether that is not known yet. */
    static boolean leads(Monasteries.Monastery m) {
        SettlementIndex.Placed to = to(m);
        return to != null && link(m, to).link() != null;
    }

    /** {@link #leads} for one that is not on the list yet: only the land between is looked at, and nothing is kept. In its own frame. */
    static boolean reaches(Monasteries.Monastery m) {
        SettlementIndex.Placed to = to(m);
        if (to == null) return false;
        SettlementIndex.Settlement end = end(m, m.x(), m.z());
        return RoadNetwork.makeLine(SettlementIndex.mix(to.s().id(), end.id(), 0x70AD), to.s(), end, -to.shiftX()) != null;
    }

    /** The settlement a monastery has its road from, in the monastery's frame; null when there is none within {@value #FAR_KM} km. */
    static SettlementIndex.Placed to(Monasteries.Monastery m) {
        return to(m.x(), m.z(), m.near());
    }

    /** The same for a place whose nearest settlement is {@code near}. */
    static SettlementIndex.Placed to(int x, int z, SettlementIndex.Placed near) {
        if (near.s().livelihood() != Livelihood.FISHING) return near;
        int far = far();
        SettlementIndex.Placed to = null;
        double least = far;
        for (SettlementIndex.Placed p : SettlementIndex.inland(x - far, z - far, x + far + 1, z + far + 1)) {
            double d = Math.hypot(p.x() - x, p.s().z() - z);
            if (d >= least) continue;
            least = d;
            to = p;
        }
        return to;
    }

    /** The road of a monastery from a settlement in its frame. */
    private static RoadNetwork.Answer link(Monasteries.Monastery m, SettlementIndex.Placed to) {
        RoadNetwork.Answer c = LINKS.get(m.id());
        if (c != null) return c;
        Home h = Home.now();
        int before = RoadNetwork.misses(), cls = m.ruin() || m.size() < 4 ? RoadNetwork.PATH : RoadNetwork.ROAD;
        Monasteries.Monastery own = Monasteries.listed(m.id());   // (in its own frame, whatever frame was asked in)
        if (own == null || own.world() != h.world() || to.s().world() != h.world()) return new RoadNetwork.Answer(false, null);   // (their world is closed)
        int shift = own.near().shiftX() + to.shiftX() - m.near().shiftX();
        SettlementIndex.Settlement end = end(own, own.x(), own.z());
        long key = SettlementIndex.mix(to.s().id(), end.id(), 0x70AD);
        RoadNetwork.Line q = RoadNetwork.makeLine(key, to.s(), end, -shift);
        if (RoadNetwork.misses() != before) return new RoadNetwork.Answer(false, null);
        c = new RoadNetwork.Answer(true, q == null ? null
                : new RoadNetwork.Link(key, q.a(), q.b(), q.bShift(), cls, cls == RoadNetwork.ROAD ? 3 : m.size() < 2 || m.ruin() ? 1 : 2, 0, q.xs(), q.zs(), q.tAnn(), q.hi()));
        if (LINKS.size() > 20_000) LINKS.clear();
        return h.put(LINKS, m.id(), c);
    }
}
