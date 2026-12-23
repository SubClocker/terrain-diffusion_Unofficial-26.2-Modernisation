package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The road from a town to its castle. It is a {@link RoadNetwork.Link} like any other, whose end b is a made-up settlement
 * without buildings ({@link #is}). Unlike the other roads it cannot be told from the list, since it is no longer than the
 * castle may be away from its place there: it is known when town and castle have been decided on the finished ground. {@link RoadNetwork#onGround} has it for the tiles, {@link
 * RoadNetwork#linksOf} for the plan of the town, and {@link RoadNetwork#linksIn} leaves it out.
 *
 * <p>{@link CastleSearch} asks for the other roads and the town, never for these.
 */
final class CastleRoads {
    private static final long MARK = 5L << 60;
    /** By castle, in the frame of its town; null in the answer where there is none. */
    private static final ConcurrentHashMap<Long, RoadNetwork.Answer> LINKS = WorldCaches.kept(new ConcurrentHashMap<>());

    private CastleRoads() {
    }

    static void clear() {
        LINKS.clear();
    }

    /** Whether this is the end of a road at a castle and no settlement. */
    static boolean is(SettlementIndex.Settlement s) {
        return s.id() >>> 60 == 5;
    }

    /** The roads to castles that may come within the block rectangle [x0, x1) x [z0, z1). May wait for the ground of a town and of its castle. */
    static void in(int x0, int z0, int x1, int z1, List<RoadNetwork.PlacedLink> out) {
        final int far = SettlementIndex.maxReach() + SettlementIndex.coreRadius(SettlementIndex.MAX_BUILDINGS) + CastleSearch.far() + 100;
        for (Castles.Castle c : Castles.in(x0 - far, z0 - far, x1 + far, z1 + far)) {
            if (!c.ofTown()) continue;
            int near = Castles.reach(c) + 100, shift = c.town().shiftX();
            if (c.x() + near < x0 || c.x() - near >= x1 || c.z() + near < z0 || c.z() - near >= z1) continue;
            // the town first: its castle lies no farther from it than this
            SettlementIndex.Placed t = SettlementIndex.onGround(c.town());
            int by = SettlementIndex.coreRadius(c.town().s().buildings()) + CastleSearch.far() + 100;
            if (t == null || t.x() + by < x0 || t.x() - by >= x1 || t.s().z() + by < z0 || t.s().z() - by >= z1) continue;
            RoadNetwork.Link l = link(c.town().s()).link();
            if (l != null && l.maxX + shift >= x0 && l.minX + shift < x1 && l.maxZ >= z0 && l.minZ < z1) out.add(new RoadNetwork.PlacedLink(l, shift));
        }
    }

    /**
     * The road from a town to its castle, in the town's frame, or null, also as long as that is not decided. Never waits:
     * whoever plans the town asks {@link #decide} before.
     */
    static RoadNetwork.Link of(SettlementIndex.Settlement town) {
        RoadNetwork.Answer a = LINKS.get(town.id());
        return a == null ? null : a.link();
    }

    /** Works out {@link #of}. May wait for the ground of the town and the castle. */
    static void decide(SettlementIndex.Settlement town) {
        if (RoadNetwork.enabled()) link(town);
    }

    /** How such a road is laid: as a country road, but no steeper than 1 in 6, for the wagons; the path to a watch tower or a ruin like any other. */
    static Route.Params params(int cls) {
        Route.Params q = RoadTile.params(cls);
        if (cls == RoadNetwork.PATH) return q;
        q.grade = 0.12;
        q.gradeLimit = 1 / 6.0;
        q.slopeCost = 8;
        q.maxWork = 6;
        return q;
    }

    private static RoadNetwork.Answer link(SettlementIndex.Settlement town) {
        RoadNetwork.Answer c = LINKS.get(town.id());
        if (c != null) return c;
        Home h = Home.now();
        if (town.world() != h.world()) return new RoadNetwork.Answer(false, null);   // (its world is closed)
        int before = RoadNetwork.misses();
        SettlementIndex.Settlement listed = SettlementIndex.listed(town.id());   // (it may stand with fewer houses than it is listed with)
        Castles.Site s = listed == null ? null : Castles.ofTown(listed);
        SettlementIndex.Placed at = s == null ? null : SettlementIndex.onGround(new SettlementIndex.Placed(listed, 0));
        RoadNetwork.Link l = at == null || !s.road().reached() ? null : make(listed, at.s(), s);
        if (RoadNetwork.misses() != before) return new RoadNetwork.Answer(false, null);
        c = new RoadNetwork.Answer(true, l);
        if (LINKS.size() > 20_000) LINKS.clear();
        return h.put(LINKS, town.id(), c);
    }

    /** The end of the road from a town to this castle of its own. */
    static SettlementIndex.Settlement end(SettlementIndex.Settlement town, Castles.Site s) {
        return new SettlementIndex.Settlement(MARK | town.id() & (1L << 56) - 1, s.road().x(), s.road().z(), Livelihood.HERDING, SiteKind.LAND, s.x(), s.z(), 0, 0, 0, 0,
                s.of().seed(), s.x(), s.z(), town.world());
    }

    /** That end as it was written down with its road ({@link RoadBook}). */
    static SettlementIndex.Settlement end(long id, int x, int z, int world) {
        return new SettlementIndex.Settlement(id, x, z, Livelihood.HERDING, SiteKind.LAND, x, z, 0, 0, 0, 0, id, x, z, world);
    }

    private static RoadNetwork.Link make(SettlementIndex.Settlement listed, SettlementIndex.Settlement town, Castles.Site s) {
        double x = s.road().x() + 0.5, z = s.road().z() + 0.5, d = Math.hypot(x - town.x(), z - town.z());
        double h = Route.ANGLE[Route.nearestDir(Math.atan2(z - town.z(), x - town.x()))], from = Route.ANGLE[Route.nearestDir(s.road().from())];
        double r = Math.min(SettlementIndex.coreRadius(town.buildings()) + RoadNetwork.JOINT, Math.max(0.3 * d, d - 60));
        double[] a = RoadNetwork.inTile(town.x() + r * Math.cos(h), town.z() + r * Math.sin(h)), b = RoadNetwork.inTile(x, z);
        long key = SettlementIndex.mix(listed.id(), s.of().seed(), 0xCA57);
        double lead = Math.min(28, Math.hypot(b[0] - a[0], b[1] - a[1]) / 4);
        List<double[]> p = new ArrayList<>();
        p.add(new double[]{a[0] + lead * Math.cos(h), a[1] + lead * Math.sin(h)});
        p.add(new double[]{b[0] + lead * Math.cos(from), b[1] + lead * Math.sin(from)});
        RoadNetwork.meander(p, key, 1);
        p.add(0, a);
        p.add(b);
        double[] xs = new double[p.size()], zs = new double[xs.length];
        for (int i = 0; i < xs.length; i++) {
            xs[i] = p.get(i)[0];
            zs[i] = p.get(i)[1];
        }
        boolean path = s.of().holder() != Castles.Holder.TOWN || s.size() == 0;
        return new RoadNetwork.Link(key, listed, end(listed, s), 0, path ? RoadNetwork.PATH : RoadNetwork.ROAD, path ? 2 : 3, 0, xs, zs, s.meanTemp(), s.humidity());
    }
}
