package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The lights on the coasts: a small light where the boats of a port come in, lighthouses on the headlands that ships
 * between the ports pass, and here and there one on a rock before a busy coast. A coast without ports has none.
 *
 * <p>Like the settlements they come in two steps. The list ({@link #in}) follows from the ports and the coarse coast, so
 * it is known far away. Where exactly a light stands ({@link #onGround}) follows from the finished ground of its square
 * of 7.68 km, and is worked out when the land round it is made.
 *
 * <p><b>Which headlands.</b> Two ports send ships past a point when it makes their way hardly longer; a pair counts with
 * the product of their houses over their distance. That trade, times how wide the sea lies open there and whether shoals
 * lie before it, is the worth of a point. A light stands where no better point is near: {@value #BUSY} km round it on a
 * busy coast, {@value #QUIET} km on a quiet one. The numbers are assumptions of the mod.
 */
public final class CoastLights {
    public enum Kind {
        /** By the mouth of a harbour, on its shore or its mole. */
        HARBOUR,
        /** On a cape or a strait, with the keeper's house. */
        HEADLAND,
        /** On a rock or an islet before the coast; decided on the finished ground, the list has it as a headland. */
        ROCK,
        /** A fire on a headland of a poor coast. */
        BEACON
    }

    /**
     * A light of the list, in the frame of whoever asked.
     *
     * @param id     stable id
     * @param x      block x of the place it is looked for from: a point of the coarse coast, or the listed port
     * @param z      block z of it
     * @param wealth of those who pay for it, 0..1
     * @param port   the settlement it belongs to (a harbour light), or the nearest one, whose style it has
     */
    public record Light(long id, Kind kind, int x, int z, double wealth, SettlementIndex.Placed port, long seed, int world) {
        private Light moved(int by) {
            return by == 0 ? this : new Light(id, kind, x + by, z, wealth, new SettlementIndex.Placed(port.s(), port.shiftX() + by), seed, world);
        }

        /** Whether its world is the one that is open. */
        boolean current() {
            return world == Home.now().world();
        }
    }

    public enum Colour { WHITE, RED, GREEN, FIRE }

    /**
     * How a light shows.
     *
     * @param miles   nautical miles (1,852 m of the world) it is seen from at sea on a clear night
     * @param flashes how many times it flashes, 0 when it burns steadily
     * @param seconds until it begins again
     */
    public record Lamp(Colour colour, int miles, int flashes, int seconds) {
    }

    /**
     * A light where it stands.
     *
     * @param kind    as in the list, or a rock before that headland
     * @param x       block x of the tower's middle
     * @param height  blocks from the ground there to the light: a low tower on a cliff, a tall one on flat sand
     * @param houseX  the most level spot for the keeper's house, a few blocks behind; the tower itself where there is none
     * @param landX   a point of the shore in the lee, for a landing; the tower itself where there is none
     * @param landing whether there is such a point
     * @param path    whether a path over land leads to {@link Light#port}
     * @param lamp    what burns there
     */
    public record Site(Light light, Kind kind, int x, int z, int height, int houseX, int houseZ, int landX, int landZ, boolean landing, boolean path, Lamp lamp) {
        private Site moved(int by) {
            return by == 0 ? this : new Site(light.moved(by), kind, x + by, z, height, houseX + by, houseZ, landX + by, landZ, landing, path, lamp);
        }
    }

    /** Km round a light on a busy and on a quiet coast without a better place for one. */
    private static final double BUSY = 45, QUIET = 100;
    /** Coarse cells (46 km) within which ports count for a point of the coast, and better places are looked for. */
    private static final int WIDE = 6;
    /** Trade from which a coast has lights, and from which it is a busy one (houses squared per km). */
    private static final double TRADE = 8, MUCH = 60;
    /** Houses of the smallest port with a light of its own, and of those that all have one. */
    private static final int SMALL = 8, LARGE = 32;
    /** Km between a light on a headland and the light of a port, at least. */
    private static final double APART = 6;
    /** Blocks the light of a port stands within its footprint, so that whoever builds the port meets it. */
    static final int WITHIN = 16;
    private static final int RC = 2 * SiteSurvey.N, RAYS = 32;

    /** A point of the coarse coast: how open the sea lies there (0..1), how shoal it is, and the open rays as bits. */
    record Head(int x, int z, float open, float shoal, int rays, long seed) {
    }

    /** What passes a point: its worth, the trade, the wealth of the ports and the nearest settlement. */
    private record Trade(double worth, double trade, double wealth, SettlementIndex.Placed near) {
    }

    private static final Head NO_HEAD = new Head(0, 0, 0, 0, 0, 0);
    private static final Trade NO_TRADE = new Trade(0, 0, 0, null);
    private static final Light NO_LIGHT = new Light(0, Kind.BEACON, 0, 0, 0, null, 0, 0);
    private static final Site NO_SITE = new Site(NO_LIGHT, Kind.BEACON, 0, 0, 0, 0, 0, 0, 0, false, false, null);

    /** What is known of a region of the list; null: not decided yet. */
    private static final class Region {
        volatile Head[] heads;
        final SettlementIndex.Turn coast = new SettlementIndex.Turn();
        final AtomicReferenceArray<Light> lights = new AtomicReferenceArray<>(RC * RC);
        final AtomicReferenceArray<Site> sites = new AtomicReferenceArray<>(RC * RC), harbours = new AtomicReferenceArray<>(RC * RC);
        final AtomicReferenceArray<Trade> trades = new AtomicReferenceArray<>(RC * RC);
    }

    private static final ConcurrentHashMap<Long, Region> REGIONS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, SettlementIndex.Turn> TURNS = WorldCaches.kept(new ConcurrentHashMap<>());

    private CoastLights() {
    }

    static void clear() {
        REGIONS.clear();
        TURNS.clear();
    }

    // ------------------------------------------------------------------ the list

    /**
     * The lights listed in the block rectangle [x0, x1) x [z0, z1), in that frame. May wait for the coarse step of the
     * terrain models, like {@link SettlementIndex#in}; the game's main thread and the render thread get what is known.
     */
    public static List<Light> in(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, true);
    }

    /** {@link #in} as far as it is known; {@link SettlementIndex#missed} tells whether something is not known yet. */
    public static List<Light> known(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, false);
    }

    private static List<Light> in(int x0, int z0, int x1, int z1, boolean wait) {
        List<Light> out = new ArrayList<>();
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        for (SettlementIndex.Placed p : SettlementIndex.in(x0, z0, x1, z1, wait)) {
            Light l = harbour(p);
            if (l != null) out.add(l);
        }
        int C = SettlementIndex.cellBlocks();
        for (int uz = Math.floorDiv(z0, C); uz <= Math.floorDiv(z1 - 1, C); uz++)
            for (int ux = Math.floorDiv(x0, C); ux <= Math.floorDiv(x1 - 1, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Light l = light(wx, uz, wait);
                if (l == NO_LIGHT) continue;
                l = l.moved((ux - wx) * C);
                if (l.x >= x0 && l.x < x1 && l.z >= z0 && l.z < z1) out.add(l);
            }
        return out;
    }

    /** Whether boats come here. */
    private static boolean port(SettlementIndex.Settlement s) {
        return s.livelihood().bySea() || s.kind() == SiteKind.RIVER_MOUTH || s.kind() == SiteKind.HARBOUR;
    }

    static double wealth(int houses) {
        return Math.min(1, 0.1 + houses / 50.0);
    }

    /** The light of a listed port, or null. */
    private static Light harbour(SettlementIndex.Placed p) {
        SettlementIndex.Settlement s = p.s();
        if (s.buildings() < SMALL || !port(s)) return null;
        double chance = 0.1 + 0.9 * SiteClimate.smooth(s.buildings(), SMALL, LARGE);
        if (SettlementIndex.unit(SettlementIndex.mix(s.seed(), 0x11647, 1)) >= chance) return null;
        return new Light(s.id(), Kind.HARBOUR, p.x(), s.z(), wealth(s.buildings()), p, SettlementIndex.mix(s.seed(), 0x11647, 2), s.world());
    }

    private static Region region(int cx, int cz) {
        int rx = Math.floorDiv(cx, RC), rz = Math.floorDiv(cz, RC);
        long k = SettlementIndex.key(rx, rz);
        Home h = Home.now();
        Region r = REGIONS.get(k);
        if (r != null) return r;
        Region mine = SettlementStore.load('l', rx, rz, h, in -> read(in, h));
        return h.put(REGIONS, k, mine != null ? mine : new Region());
    }

    private static int slot(int cx, int cz) {
        return Math.floorMod(cz, RC) * RC + Math.floorMod(cx, RC);
    }

    /** The point of the coast in wrapped cell (cx, cz) that may carry a light, NO_HEAD, or null for who may not wait. */
    private static Head head(int cx, int cz, boolean wait) {
        Home home = Home.now();
        Region r = region(cx, cz);
        Head[] h = r.heads;
        if (h == null) {
            if (!wait || !SettlementIndex.mayWait()) {
                SettlementIndex.miss();
                return null;
            }
            r.coast.take();
            try {
                h = r.heads;
                if (h == null) {
                    h = heads(Math.floorDiv(cx, RC), Math.floorDiv(cz, RC));
                    if (!home.still()) {
                        SettlementIndex.miss();
                        return null;
                    }
                    r.heads = h;
                }
            } catch (Exception e) {
                SettlementIndex.miss();   // (the world was closed, or the terrain models failed: asked again the next time)
                return null;
            } finally {
                r.coast.leave();
            }
        }
        return h[slot(cx, cz)];
    }

    /** The rays that look out over the open sea: {@value #RAYS} directions, 4 to 13 km. */
    private static Head[] heads(int rx, int rz) throws Exception {
        final int N = SiteSurvey.N, cb = SettlementIndex.coarseBlocks();
        SiteSurvey land = SiteSurvey.of(rz * N, rx * N, 0);
        Head[] out = new Head[RC * RC];
        for (int i = 0; i < RC; i++)
            for (int j = 0; j < RC; j++) {
                out[i * RC + j] = NO_HEAD;
                int cx = rx * RC + j, cz = rz * RC + i;
                int[] at = HarbourSites.coast(land, cx, cz);
                if (at == null || SettlementIndex.beyondPole(at[1])) continue;
                int rays = 0, shoal = 0;
                for (int a = 0; a < RAYS; a++) {
                    double t = 2 * Math.PI * a / RAYS, sin = Math.sin(t) / 7.68, cos = Math.cos(t) / 7.68;
                    boolean sea = true;
                    float shallow = -1e9f;
                    for (int km = 4; km <= 13 && sea; km += 3) {
                        float e = land.elevation(at[1] / (double) cb + km * sin, at[0] / (double) cb + km * cos);
                        sea = e < 0f;
                        if (km < 10) shallow = Math.max(shallow, e);
                    }
                    if (!sea) continue;
                    rays |= 1 << a;
                    if (shallow > -25f) shoal++;
                }
                int open = Integer.bitCount(rays);
                if (open < 0.4 * RAYS) continue;
                out[i * RC + j] = new Head(at[0], at[1], open / (float) RAYS, shoal / (float) open, rays, SettlementIndex.mix(SettlementIndex.worldSeed() ^ 0x5EA11647L, cx, cz));
            }
        return out;
    }

    /** What passes the head of a cell; null when it is not known. */
    private static Trade trade(int cx, int cz, boolean wait) {
        Home home = Home.now();
        Head h = head(cx, cz, wait);
        if (h == null) return null;
        if (h == NO_HEAD) return NO_TRADE;
        Region r = region(cx, cz);
        Trade t = r.trades.get(slot(cx, cz));
        if (t != null) return t;
        final int cb = SettlementIndex.coarseBlocks(), R = WIDE * cb;
        final double km = 7.68 / cb, thin = SettlementIndex.thinned();
        boolean before = SettlementIndex.missed();
        List<SettlementIndex.Placed> all = SettlementIndex.in(h.x - R, h.z - R, h.x + R + 1, h.z + R + 1, wait);
        if (SettlementIndex.missed()) {
            SettlementIndex.miss();
            return null;
        }
        if (before) SettlementIndex.miss();
        int n = 0;
        double[] d = new double[all.size()];
        SettlementIndex.Placed[] p = new SettlementIndex.Placed[all.size()];
        SettlementIndex.Placed near = null;
        double least = 1e9, wealth = 0;
        boolean lit = false;
        for (SettlementIndex.Placed q : all) {
            double e = Math.hypot(q.x() - h.x, q.s().z() - h.z) * km;
            if (e < least) {
                least = e;
                near = q;
            }
            if (!port(q.s()) || e > WIDE * 7.68) continue;
            wealth = Math.max(wealth, wealth(q.s().buildings()) * (1 - 0.5 * e / (WIDE * 7.68)));
            lit |= e < APART && harbour(q) != null;
            p[n] = q;
            d[n++] = e;
        }
        double trade = 0;
        for (int a = 0; a < n; a++)
            for (int b = 0; b < a; b++) {
                double D = Math.hypot(p[a].x() - p[b].x(), p[a].s().z() - p[b].s().z()) * km;
                if (D >= 8 && d[a] + d[b] < 1.2 * D + 4) trade += (double) p[a].s().buildings() * p[b].s().buildings() / D;
            }
        trade /= thin;
        t = trade < TRADE || lit ? NO_TRADE : new Trade(trade * (0.2 + 0.8 * SiteClimate.smooth(h.open, 0.4f, 0.65f)) * (1 + 0.3 * h.shoal)
                * (0.9 + 0.2 * SettlementIndex.unit(SettlementIndex.mix(h.seed, 1, 2))), trade, wealth, near);
        if (!home.still()) {
            SettlementIndex.miss();
            return null;
        }
        r.trades.set(slot(cx, cz), t);
        return t;
    }

    /** The headland light of wrapped cell (cx, cz), or NO_LIGHT (also when it is not known). */
    private static Light light(int cx, int cz, boolean wait) {
        Home home = Home.now();
        Region r = region(cx, cz);
        Light l = r.lights.get(slot(cx, cz));
        if (l != null) return l;
        Trade t = trade(cx, cz, wait);
        if (t == null) return NO_LIGHT;
        Boolean k = t == NO_TRADE ? Boolean.FALSE : best(cx, cz, t, wait);
        if (k == null) return NO_LIGHT;
        if (k) {
            Head h = head(cx, cz, wait);
            if (h == null) return NO_LIGHT;
            Kind kind = t.wealth < 0.3 && t.trade < MUCH ? Kind.BEACON : Kind.HEADLAND;
            l = new Light(SettlementIndex.key(cx, cz) ^ 1L << 62, kind, h.x, h.z, t.wealth, t.near, h.seed, home.world());
        } else l = NO_LIGHT;
        if (!home.still()) {
            SettlementIndex.miss();
            return NO_LIGHT;
        }
        r.lights.set(slot(cx, cz), l);
        save(cx, cz, r, home);
        return l;
    }

    /** Whether there is no better place for a light near the head of a cell; null when that is not known. */
    private static Boolean best(int cx, int cz, Trade t, boolean wait) {
        final int C = SettlementIndex.cellBlocks();
        final double cap = WIDE * 7.68, S = (t.trade >= MUCH ? BUSY : QUIET) / Math.sqrt(SettlementIndex.thinned()), s = Math.min(cap, S), km = 3.84 / C;
        Head h = head(cx, cz, wait);
        if (h == null) return null;
        // where they shall stand further apart than is looked for others, only a part of them is taken
        if (SettlementIndex.unit(SettlementIndex.mix(h.seed, 3, 4)) >= s / S) return false;
        final int reach = (int) Math.ceil(s / 3.84) + 1;
        boolean all = true;
        for (int dz = -reach; dz <= reach; dz++)
            for (int dx = -reach; dx <= reach; dx++) {
                if (dx == 0 && dz == 0) continue;
                int ox = cx + dx, oz = cz + dz, wx = SettlementIndex.wrapCell(ox);
                Head o = head(wx, oz, wait);
                if (o == null) all = false;
                if (o == null || o == NO_HEAD || Math.hypot(o.x + (long) (ox - wx) * C - h.x, o.z - h.z) * km >= s) continue;
                Trade q = trade(wx, oz, wait);
                if (q == null) all = false;
                else if (q.worth > t.worth || q.worth == t.worth && o.seed > h.seed) return false;
            }
        return all ? true : null;
    }

    // ------------------------------------------------------------------ where they stand

    /** How far (blocks, each way) from its point in the list a light on a headland may stand; the light of a port stands within its footprint. */
    public static int reach() {
        return SettlementIndex.cellBlocks() * 3 / 4;
    }

    /** A light that belongs to no port, in its own frame, and how far that is moved for whoever asked. */
    record Alone(Site site, int shift) {
    }

    /** The light a settlement on its ground is to have, in the settlement's own frame, or null. Needs no ground: whoever plans the port finds the place. */
    static Light of(SettlementIndex.Settlement s) {
        SettlementIndex.Placed l = port(s) ? SettlementIndex.listed(new SettlementIndex.Placed(s, 0)) : null;
        return l == null ? null : harbour(l);
    }

    /**
     * Tells where a light really came to stand, once that is decided on the finished ground, so that maps show it there; null
     * where there was no room for it after all.
     */
    static void built(Light l, Site s) {
        Home home = Home.now();
        boolean harbour = l.kind == Kind.HARBOUR;
        long id = harbour ? l.id : l.id ^ 1L << 62;
        int cx = (int) (id >> 32), cz = (int) id;
        Region r = region(cx, cz);
        AtomicReferenceArray<Site> kept = harbour ? r.harbours : r.sites;
        Site now = s == null ? NO_SITE : s;
        if (l.world != home.world() || !home.still()) return;   // (found on the ground of a world that is closed)
        if (!now.equals(kept.getAndSet(slot(cx, cz), now))) save(cx, cz, r, home);
    }

    /**
     * The lights that stand within {@code reach} blocks of block (x, z), in the caller's frame. For the threads that make
     * terrain: it may wait for the terrain models. The settlements it needs the places of are those that {@link
     * SettlementIndex#near} names for the same point.
     */
    public static List<Site> near(int x, int z, int reach) {
        List<Site> out = new ArrayList<>(1);
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        for (SettlementIndex.Placed p : SettlementIndex.near(x, z, reach)) {
            SettlementIndex.Placed listed = port(p.s()) ? SettlementIndex.listed(p) : null;
            Light l = listed == null ? null : harbour(listed);
            Site s = l == null ? null : onGround(l);
            if (s != null && Math.hypot(s.x - x, s.z - z) <= reach) out.add(s);
        }
        for (Alone a : alone(x, z, reach)) out.add(a.site.moved(a.shift));
        return out;
    }

    /** {@link #near} without the lights of the ports. */
    static List<Alone> alone(int x, int z, int reach) {
        List<Alone> out = new ArrayList<>(1);
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks(), may = reach();
        for (int uz = Math.floorDiv(z - reach - may, C); uz <= Math.floorDiv(z + reach + may, C); uz++)
            for (int ux = Math.floorDiv(x - reach - may, C); ux <= Math.floorDiv(x + reach + may, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux), shift = (ux - wx) * C;
                // (most land has no coast in it: that is asked before anything about ports)
                Head h = head(wx, uz, true);
                if (h == null || h == NO_HEAD || Math.max(Math.abs(h.x + shift - x), Math.abs(h.z - z)) > may + reach) continue;
                Light l = light(wx, uz, true);
                Site s = l == NO_LIGHT ? null : onGround(l);
                if (s != null && Math.hypot(s.x + shift - x, s.z - z) <= reach) out.add(new Alone(s, shift));
            }
        return out;
    }

    /** Where a light of the list stands, or null when there is no place for it. May wait for the terrain models. */
    public static Site onGround(Light l) {
        SettlementIndex.checkStamp();
        return at(l, true);
    }

    /** {@link #onGround} if that is known already, else null: for maps. */
    public static Site peek(Light l) {
        SettlementIndex.checkStamp();
        return at(l, false);
    }

    /** The light on a headland with this id, in its own frame, as far as it is listed already; else null. For maps: works out nothing. */
    public static Light listed(long id) {
        if (!SettlementIndex.enabled()) return null;
        SettlementIndex.checkStamp();
        int cx = (int) ((id ^ 1L << 62) >> 32), cz = (int) id;
        Light l = region(cx, cz).lights.get(slot(cx, cz));
        return l == NO_LIGHT ? null : l;
    }

    /** Whether the finished ground has decided about a light: {@link #peek} then tells where it stands, or null when it found no room. */
    public static boolean decided(Light l) {
        SettlementIndex.checkStamp();
        boolean harbour = l.kind == Kind.HARBOUR;
        long id = harbour ? l.id : l.id ^ 1L << 62;
        int cx = (int) (id >> 32), cz = (int) id;
        Region r = region(cx, cz);
        return (harbour ? r.harbours : r.sites).get(slot(cx, cz)) != null;
    }

    /** The ids of the lights, without those of the ports, that are known to stand within {@code reach} blocks of block (x, z). Works out nothing and never waits. */
    static List<Long> beside(int x, int z, int reach) {
        List<Long> out = List.of();
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks(), far = reach() + reach;
        for (int uz = Math.floorDiv(z - far, C); uz <= Math.floorDiv(z + far, C); uz++)
            for (int ux = Math.floorDiv(x - far, C); ux <= Math.floorDiv(x + far, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Site s = region(wx, uz).sites.get(slot(wx, uz));
                if (s == null || s == NO_SITE || Math.hypot(s.x + (ux - wx) * C - x, s.z - z) > reach) continue;
                if (out.isEmpty()) out = new ArrayList<>(1);
                out.add(s.light.id);
            }
        return out;
    }

    /**
     * What is still to be worked out about the lights within {@code within} blocks (each way) of block (x, z), one step
     * of it, for a thread that may wait; or null. Makes nothing itself.
     */
    static Runnable undecidedNear(int x, int z, int within) {
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks();
        for (int uz = Math.floorDiv(z - within, C); uz <= Math.floorDiv(z + within, C); uz++)
            for (int ux = Math.floorDiv(x - within, C); ux <= Math.floorDiv(x + within, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux), wz = uz;
                if (region(wx, wz).heads == null) return () -> head(wx, wz, true);
                if (head(wx, wz, false) == NO_HEAD) continue;
                Light l = region(wx, wz).lights.get(slot(wx, wz));
                if (l == null) return () -> light(wx, wz, true);
                if (l != NO_LIGHT && region(wx, wz).sites.get(slot(wx, wz)) == null) return () -> onGround(l);
            }
        for (SettlementIndex.Placed p : SettlementIndex.known(x - within, z - within, x + within, z + within)) {
            Light l = harbour(p);
            int cx = (int) (p.s().id() >> 32), cz = (int) p.s().id();
            if (l != null && region(cx, cz).harbours.get(slot(cx, cz)) == null) return () -> onGround(l);
        }
        return null;
    }

    private static Site at(Light l, boolean wait) {
        Home home = Home.now();
        if (l.world != home.world()) {
            SettlementIndex.miss();
            return null;
        }
        boolean harbour = l.kind == Kind.HARBOUR;
        long id = harbour ? l.id : l.id ^ 1L << 62;
        int cx = (int) (id >> 32), cz = (int) id, at = slot(cx, cz);   // (see SettlementIndex.key)
        Region r = region(cx, cz);
        AtomicReferenceArray<Site> kept = harbour ? r.harbours : r.sites;
        Site s = kept.get(at);
        int C = SettlementIndex.cellBlocks(), shift = harbour ? l.port.shiftX() : (Math.floorDiv(l.x, C) - cx) * C;
        if (s == null) {
            if (!wait || !SettlementIndex.mayWait()) {
                SettlementIndex.miss();
                return null;
            }
            Light own = l.moved(-shift);
            SettlementIndex.Placed port = harbour ? SettlementIndex.onGround(own.port) : null;
            if (harbour && port == null) {
                if (!SettlementIndex.peek(own.port).decided()) return null;   // (nothing could be read)
                if (!home.still()) {
                    SettlementIndex.miss();
                    return null;
                }
                s = NO_SITE;
                if (kept.compareAndSet(at, null, s)) save(cx, cz, r, home);
            } else {
                Head h = harbour ? null : head(cx, cz, true);
                if (!harbour && h == null) return null;
                SettlementIndex.Turn turn = TURNS.computeIfAbsent(l.id, k -> new SettlementIndex.Turn());
                turn.take();
                try {
                    s = kept.get(at);
                    if (s == null) s = LightSearch.best(own, port, harbour ? -1 : h.rays);
                    if (s == null) s = NO_SITE;
                    if (!home.still()) {
                        SettlementIndex.miss();
                        return null;
                    }
                    if (kept.compareAndSet(at, null, s)) save(cx, cz, r, home);
                } catch (SiteSearch.NoGround e) {
                    SettlementIndex.miss();
                    return null;
                } finally {
                    turn.leave();
                }
            }
        }
        return s == NO_SITE ? null : s.moved(shift);
    }

    // ------------------------------------------------------------------ kept with the world

    private static void save(int cx, int cz, Region r, Home home) {
        SettlementStore.save('l', Math.floorDiv(cx, RC), Math.floorDiv(cz, RC), home, out -> {
            for (int k = 0; k < RC * RC; k++) {
                Light l = r.lights.get(k);
                out.writeByte(l == null ? 0 : l == NO_LIGHT ? 1 : 2);
                if (l != null && l != NO_LIGHT) write(out, l);
                write(out, r.sites.get(k));
                write(out, r.harbours.get(k));
            }
        });
    }

    /** Whether a light of a region as it is kept, with its house and landing, may lie in a box. */
    static boolean kept(DataInputStream in, Home h, SavedThings.Box b) throws IOException {
        Region r = read(in, h);
        for (int k = 0; k < RC * RC; k++) {
            Light l = r.lights.get(k);
            Site s = r.sites.get(k), q = r.harbours.get(k);
            if (s != null && s != NO_SITE && b.near(s.x, s.z, LightStand.BOX) || q != null && q != NO_SITE && b.near(q.x, q.z, LightStand.BOX)) return true;
            if (l != null && l != NO_LIGHT && s == null && b.near(l.x, l.z, reach() + LightStand.BOX)) return true;
        }
        return false;
    }

    private static void write(DataOutputStream out, Light l) throws IOException {
        out.writeLong(l.id);
        out.writeByte(l.kind.ordinal());
        out.writeInt(l.x);
        out.writeInt(l.z);
        out.writeDouble(l.wealth);
        out.writeLong(l.seed);
        SettlementIndex.write(out, l.port);
    }

    private static Light light(DataInputStream in, Home h) throws IOException {
        long id = in.readLong();
        Kind k = Kind.values()[in.readByte()];
        int x = in.readInt(), z = in.readInt();
        double w = in.readDouble();
        long seed = in.readLong();
        return new Light(id, k, x, z, w, SettlementIndex.placed(in, h), seed, h.world());
    }

    private static void write(DataOutputStream out, Site s) throws IOException {
        out.writeByte(s == null ? 0 : s == NO_SITE ? 1 : 2);
        if (s == null || s == NO_SITE) return;
        write(out, s.light);
        out.writeByte(s.kind.ordinal());
        for (int v : new int[]{s.x, s.z, s.height, s.houseX, s.houseZ, s.landX, s.landZ}) out.writeInt(v);
        out.writeBoolean(s.landing);
        out.writeBoolean(s.path);
        for (int v : new int[]{s.lamp.colour.ordinal(), s.lamp.miles, s.lamp.flashes, s.lamp.seconds}) out.writeByte(v);
    }

    private static Site site(DataInputStream in, Home h) throws IOException {
        int is = in.readByte();
        if (is < 2) return is == 0 ? null : NO_SITE;
        Light l = light(in, h);
        Kind k = Kind.values()[in.readByte()];
        int[] v = new int[7];
        for (int a = 0; a < 7; a++) v[a] = in.readInt();
        return new Site(l, k, v[0], v[1], v[2], v[3], v[4], v[5], v[6], in.readBoolean(), in.readBoolean(), new Lamp(Colour.values()[in.readByte()], in.readByte(), in.readByte(), in.readByte()));
    }

    private static Region read(DataInputStream in, Home h) throws IOException {
        Region r = new Region();
        for (int k = 0; k < RC * RC; k++) {
            int is = in.readByte();
            if (is > 0) r.lights.set(k, is == 1 ? NO_LIGHT : light(in, h));
            r.sites.set(k, site(in, h));
            r.harbours.set(k, site(in, h));
        }
        return r;
    }
}
