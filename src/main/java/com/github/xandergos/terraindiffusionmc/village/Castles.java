package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Castles: few, and only where a height commands the land round it. Most towns have none.
 *
 * <p>Like {@link Monasteries} they come in two steps. The list ({@link #in}) follows from the listed settlements and the
 * coarse climate. Where exactly one stands ({@link #onGround}) follows from the finished ground of one square of 7.68 km
 * ({@link CastleSearch}), and where that has no height worth holding there is no castle after all.
 *
 * <p><b>Who holds them.</b> A town of {@value #LEAST} houses and more may run one within sight; the larger and richer it is
 * the likelier, and hill country has more of them than plains. Far from every settlement pillagers hold a few above the
 * roads, and a few lie in ruins. All numbers are assumptions of the mod.
 */
public final class Castles {
    /** How the ground lies: a hill's end, a hilltop, a long back, a steep rock, or low ground with water on most sides. */
    public enum Place { SPUR, HILLTOP, RIDGE, CRAG, WATER }

    /** What it was built to watch over. */
    public enum Watch { TOWN, ROAD, CROSSING, MEETING, HARBOUR, PASS }

    /** Who holds it; NOBODY: it is a ruin. */
    public enum Holder { TOWN, PILLAGERS, NOBODY }

    /** Ground (square blocks) within the walls of the four sizes, its largest fall (blocks), and the steepest ground (rise over run) they stand on. */
    static final int[] AREA = {380, 900, 2500, 6400}, FALL = {6, 8, 11, 14};
    static final float[] STEEPEST = {0.55f, 0.45f, 0.36f, 0.3f};
    /** Houses of the smallest town that runs one. */
    static final int LEAST = 15;

    /**
     * A castle of the list, in the frame of whoever asked.
     *
     * @param id     stable id
     * @param x      block x of the town, or of the place it is looked for from
     * @param z      block z of it
     * @param size   0 a watch tower with a yard, 1 small, 2 middle, 3 large: what its lord can pay for
     * @param wealth 0..1
     * @param town   the town that runs it; for pillagers and ruins far out the nearest one, whose style it has
     * @param world  the opened world it was found in ({@link Home#world})
     */
    public record Castle(long id, int x, int z, int size, double wealth, Holder holder, SettlementIndex.Placed town, long seed, int world) {
        /** One of no world, for tools. */
        Castle(long id, int x, int z, int size, double wealth, Holder holder, SettlementIndex.Placed town, long seed) {
            this(id, x, z, size, wealth, holder, town, seed, 0);
        }

        private Castle moved(int by) {
            return by == 0 ? this : new Castle(id, x + by, z, size, wealth, holder, new SettlementIndex.Placed(town.s(), town.shiftX() + by), seed, world);
        }

        /** Whether it belongs to a town near by, and not to the empty land. */
        boolean ofTown() {
            return town.s().id() == id;
        }
    }

    /**
     * A castle where it stands. Directions are angles in radians from +X (east) towards +Z (south).
     *
     * @param x          the point most worth holding, and {@code y} its ground
     * @param size       what it has now
     * @param most       the largest size its ground carries
     * @param radius     blocks round (x, z) within which everything of it lies, its path too
     * @param ground     use 0 not to be built on, 1 only gardens and paths, 2 may lie within the walls
     * @param facing     towards what it watches
     * @param neck       the side on which one comes to it on the most level ground
     * @param over       blocks above the mean ground {@value CastleSearch#AROUND} blocks round it
     * @param weather    where the storms come from
     * @param waterX     a point of its water: of the stream or lake, or a good place for the well or the cistern
     * @param watchX     a point of what it watches
     * @param road       where its path has to end
     * @param settlement blocks to the nearest settlement
     */
    public record Site(Castle of, Place place, Watch watch, int x, int z, int y, int size, int most, int radius, Monasteries.Ground ground, float facing, float neck, int over, float weather,
                       Monasteries.Water water, int waterX, int waterZ, int waterY, int watchX, int watchZ, Monasteries.Road road, float meanTemp, float humidity, int settlement) {
        /** The same place with other ground. */
        Site on(Monasteries.Ground g) {
            return new Site(of, place, watch, x, z, y, size, most, radius, g, facing, neck, over, weather, water, waterX, waterZ, waterY, watchX, watchZ, road, meanTemp, humidity, settlement);
        }

        private Site moved(int by) {
            return by == 0 ? this : new Site(of.moved(by), place, watch, x + by, z, y, size, most, radius,
                    new Monasteries.Ground(ground.x0() + by, ground.z0(), ground.step(), ground.columns(), ground.rows(), ground.y(), ground.use()), facing, neck, over, weather, water, waterX + by,
                    waterZ, waterY, watchX + by, watchZ, new Monasteries.Road(road.x() + by, road.z(), road.y(), road.from(), road.reached()), meanTemp, humidity, settlement);
        }
    }

    private static final double CELL_KM = 7.68;
    /** Km between two castles of towns, and between any other and the next, at least. */
    private static final double APART = 15, APART_LONE = 26;
    /** Km from the outermost field of every settlement from which the land is empty, and km to a settlement within which there is something to take. */
    private static final double EMPTY = 6.5, PREY = 40;
    /** Points a candidate cell is looked at, each way. */
    private static final int LOOK = 3;
    private static final int RC = 2 * SiteSurvey.N;

    /** What a cell asks for before its neighbours are heard. Of two that lie too close the one with the higher rank stays. */
    private record Wish(int x, int z, double rank, double apart, Holder holder, int size, double wealth, SettlementIndex.Placed town, long seed) {
    }

    private static final Wish NO_WISH = new Wish(0, 0, 0, 0, null, 0, 0, null, 0);
    private static final Castle NOTHING = new Castle(0, 0, 0, 0, 0, null, null, 0, 0);
    private static final Site NO_SITE = new Site(NOTHING, null, null, 0, 0, 0, 0, 0, 0, null, 0, 0, 0, 0, null, 0, 0, 0, 0, 0, null, 0, 0, 0);

    /** What is known of a region of the list; null: not decided yet. */
    private static final class Region {
        final AtomicReferenceArray<Wish> wishes = new AtomicReferenceArray<>(RC * RC);
        final AtomicReferenceArray<Castle> list = new AtomicReferenceArray<>(RC * RC);
        final AtomicReferenceArray<Site> sites = new AtomicReferenceArray<>(RC * RC);
    }

    private static final ConcurrentHashMap<Long, Region> REGIONS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, SettlementIndex.Turn> TURNS = WorldCaches.kept(new ConcurrentHashMap<>());

    private Castles() {
    }

    /** Whether the world has castles; castles already built stay. */
    static boolean enabled() {
        return SettlementIndex.enabled() && TerrainDiffusionConfig.readBoolean("worldgen.castles", false);
    }

    /** Those of pillagers can be left out; the list keeps them, so that nothing else moves. */
    private static boolean wanted(Castle c) {
        return c.holder() != Holder.PILLAGERS || TerrainDiffusionConfig.readBoolean("worldgen.pillager_castles", true);
    }

    static void clear() {
        REGIONS.clear();
        TURNS.clear();
    }

    /** Radius (blocks) of the ground within the walls of a size. */
    static double walls(int size) {
        return Math.sqrt(AREA[size] / Math.PI);
    }

    /** Blocks from the middle within which everything of a castle lies that may grow to a size. */
    public static int radius(int most) {
        return (int) Math.ceil(42 + 1.6 * walls(most));
    }

    // ------------------------------------------------------------------ the list

    /**
     * The castles listed in the block rectangle [x0, x1) x [z0, z1), in that frame; those of a town lie where it is listed.
     * May wait for the coarse step of the terrain models, like {@link SettlementIndex#in}.
     */
    public static List<Castle> in(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, true);
    }

    /** {@link #in} as far as it is known; {@link SettlementIndex#missed} tells whether something is not known yet. */
    public static List<Castle> known(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, false);
    }

    private static List<Castle> in(int x0, int z0, int x1, int z1, boolean wait) {
        List<Castle> out = new ArrayList<>();
        if (!enabled()) return out;
        SettlementIndex.checkStamp();
        int C = SettlementIndex.cellBlocks();
        // (a harbour may be listed a little outside its cell)
        for (int uz = Math.floorDiv(z0, C) - 1; uz <= Math.floorDiv(z1 - 1, C) + 1; uz++)
            for (int ux = Math.floorDiv(x0, C) - 1; ux <= Math.floorDiv(x1 - 1, C) + 1; ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Castle c = listed(wx, uz, wait);
                if (c == NOTHING) continue;
                c = c.moved((ux - wx) * C);
                if (c.x >= x0 && c.x < x1 && c.z >= z0 && c.z < z1) out.add(c);
            }
        return out;
    }

    private static Region region(int cx, int cz) {
        int rx = Math.floorDiv(cx, RC), rz = Math.floorDiv(cz, RC);
        long k = SettlementIndex.key(rx, rz);
        Home h = Home.now();
        Region r = REGIONS.get(k);
        if (r != null) return r;
        Region mine = SettlementStore.load('c', rx, rz, h, in -> read(in, h));
        return h.put(REGIONS, k, mine != null ? mine : new Region());
    }

    private static int slot(int cx, int cz) {
        return Math.floorMod(cz, RC) * RC + Math.floorMod(cx, RC);
    }

    /** What wrapped cell (cx, cz) asks for, NO_WISH, or null when that is not known. */
    private static Wish wish(int cx, int cz, boolean wait) {
        Home home = Home.now();
        Region r = region(cx, cz);
        Wish w = r.wishes.get(slot(cx, cz));
        if (w != null) return w;
        if (!wait || !SettlementIndex.mayWait()) {
            SettlementIndex.miss();
            return null;
        }
        boolean before = SettlementIndex.missed();
        SettlementIndex.Settlement s = SettlementIndex.listed(SettlementIndex.key(cx, cz), true);
        long seed = SettlementIndex.mix(SettlementIndex.worldSeed() ^ 0x5CA57E1L, cx, cz);
        w = s != null ? town(s, seed) : lone(cx, cz, seed);
        if (SettlementIndex.missed()) {
            SettlementIndex.miss();
            return null;
        }
        if (before) SettlementIndex.miss();
        if (!home.still()) {   // (another world has been opened: part of it may be that one's)
            SettlementIndex.miss();
            return null;
        }
        r.wishes.set(slot(cx, cz), w);
        return w;
    }

    private static double roll(long seed, int k) {
        return SettlementIndex.unit(SettlementIndex.mix(seed, k, 77));
    }

    private static Wish town(SettlementIndex.Settlement s, long seed) {
        int n = s.buildings();
        if (n < LEAST) return NO_WISH;
        double wealth = CoastLights.wealth(n), hills = SiteClimate.smooth(SiteClimate.relief(s.x(), s.z(), SettlementIndex.coarseBlocks()), 3f, 20f);
        double why = switch (s.kind()) {   // (what is worth watching over)
            case CONFLUENCE, RIVER_MOUTH, HEAD_OF_NAVIGATION, LAKE_OUTLET, MOUNTAIN_FOOT -> 1.3;
            case HARBOUR, RIVER_BANK -> 1.15;
            default -> 1;
        };
        double p = (0.08 + 0.72 * SiteClimate.smooth(n, 12f, 85f)) * (0.55 + 0.6 * hills) * why;
        if (roll(seed, 1) >= p) return NO_WISH;
        double of = 0.65 * SiteClimate.smooth(n, 12f, 95f) + 0.2 * wealth + 0.4 * (roll(seed, 2) - 0.4);
        boolean ruin = roll(seed, 3) < 0.08 + 0.14 * (1 - wealth);
        return new Wish(s.x(), s.z(), rank(p, seed), APART, ruin ? Holder.NOBODY : Holder.TOWN, of < 0.14 ? 0 : of < 0.38 ? 1 : of < 0.66 ? 2 : 3, wealth, new SettlementIndex.Placed(s, 0), seed);
    }

    /** The higher, the more worth it is; drawn, so that how many there are does not hang on how fast the land changes. */
    private static double rank(double worth, long seed) {
        return Math.log(Math.max(1e-300, roll(seed, 4))) / Math.max(1e-6, worth * worth);
    }

    private static Wish lone(int cx, int cz, long seed) {
        if (roll(seed, 5) >= 0.07) return NO_WISH;
        final int C = SettlementIndex.cellBlocks(), cb = SettlementIndex.coarseBlocks(), mx = cx * C + C / 2, mz = cz * C + C / 2;
        final double km = CELL_KM / cb;
        float[] c = SettlementIndex.beyondPole(mz) ? null : SiteClimate.at(mx, mz, cb);
        if (c == null || c[0] < 0f || c[1] + c[2] < 6f) return NO_WISH;
        final int R = (int) (PREY / km) + C;
        List<SettlementIndex.Placed> all = SettlementIndex.in(mx - R, mz - R, mx + R + 1, mz + R + 1);
        Wish best = NO_WISH;
        double most = 0;
        for (int k = 0; k < LOOK * LOOK; k++) {
            int x = cx * C + (int) ((k % LOOK + 0.2 + 0.6 * roll(seed, 10 + 2 * k)) * C / LOOK), z = cz * C + (int) ((k / LOOK + 0.2 + 0.6 * roll(seed, 11 + 2 * k)) * C / LOOK);
            float[] a = SiteClimate.at(x, z, cb);
            if (a == null || a[0] <= 0f || a[0] > 4200f) continue;
            double clear = Double.MAX_VALUE, least = Double.MAX_VALUE;
            SettlementIndex.Placed near = null;
            for (SettlementIndex.Placed p : all) {
                clear = Math.min(clear, SettlementIndex.toFields(p, x, z) * km);
                double d = Math.hypot(p.x() - x, p.s().z() - z) * km;
                if (d < least) {
                    least = d;
                    near = p;
                }
            }
            if (near == null || clear < EMPTY || least > PREY) continue;
            double worth = SiteClimate.smooth(SiteClimate.relief(x, z, cb), 4f, 22f) * (1 - SiteClimate.smooth((float) least, 24f, (float) PREY));
            if (worth <= most) continue;
            most = worth;
            best = new Wish(x, z, 0, APART_LONE, null, 0, 0, near, seed);
        }
        if (best == NO_WISH) return best;
        // travellers pass: that is what the ones live from, and what the others were built for once
        int by = (int) (2 / km);
        double road = 0;
        boolean out = SettlementIndex.missed();   // (in the settlements round it; the roads count for themselves)
        int misses = RoadNetwork.misses();
        for (RoadNetwork.PlacedLink l : RoadNetwork.linksIn(best.x - by, best.z - by, best.x + by, best.z + by, 0)) road = Math.max(road, l.l().cls <= RoadNetwork.TRUNK ? 1 : l.l().cls == RoadNetwork.ROAD ? 0.7 : 0.4);
        if (out || RoadNetwork.misses() != misses) SettlementIndex.miss();
        double p = most * (0.2 + 0.8 * road);
        if (roll(seed, 6) >= p) return NO_WISH;
        double u = roll(seed, 7), wealth = 0.1 + 0.4 * roll(seed, 8);
        return new Wish(best.x, best.z, rank(0.3 * p, seed), APART_LONE, road > 0 && roll(seed, 9) < 0.65 ? Holder.PILLAGERS : Holder.NOBODY, u < 0.45 ? 0 : u < 0.88 ? 1 : 2, wealth, best.town, seed);
    }

    /** The castle of wrapped cell (cx, cz), or NOTHING (also when it is not known). */
    private static Castle listed(int cx, int cz, boolean wait) {
        Home home = Home.now();
        Region r = region(cx, cz);
        Castle c = r.list.get(slot(cx, cz));
        if (c != null) return wanted(c) ? c : NOTHING;
        Wish w = wish(cx, cz, wait);
        if (w == null) return NOTHING;
        Boolean k = w == NO_WISH ? Boolean.FALSE : first(cx, cz, w, wait);
        if (k == null) return NOTHING;
        c = k ? new Castle(SettlementIndex.key(cx, cz), w.x, w.z, w.size, w.wealth, w.holder, w.town, w.seed, home.world()) : NOTHING;
        if (!home.still()) {   // (another world has been opened: part of it may be that one's)
            SettlementIndex.miss();
            return NOTHING;
        }
        r.list.set(slot(cx, cz), c);
        save(cx, cz, r, home);
        return wanted(c) ? c : NOTHING;
    }

    /** Whether no other one near goes before it; null when that is not known. */
    private static Boolean first(int cx, int cz, Wish w, boolean wait) {
        final int C = SettlementIndex.cellBlocks();
        final double km = CELL_KM / 2 / C;
        final int reach = (int) Math.ceil(APART_LONE / (CELL_KM / 2)) + 1;
        boolean all = true;
        for (int[] d : Monasteries.around(reach)) {
            int ox = cx + d[0], oz = cz + d[1], wx = SettlementIndex.wrapCell(ox);
            // (no nearer than its square, save for harbours a little outside it)
            if (Math.hypot(Math.max(0, Math.max((ox - 1L) * C - w.x, w.x - (ox + 2L) * C)), Math.max(0, Math.max((oz - 1L) * C - w.z, w.z - (oz + 2L) * C))) * km >= APART_LONE) continue;
            Wish o = wish(wx, oz, wait);
            if (o == null) all = false;
            else if (o != NO_WISH && Math.hypot(o.x + (long) (ox - wx) * C - w.x, o.z - w.z) * km < Math.max(w.apart, o.apart) && (o.rank > w.rank || o.rank == w.rank && o.seed > w.seed)) return false;
        }
        return all ? true : null;
    }

    // ------------------------------------------------------------------ where they stand

    /** How far (blocks, each way) from its place in the list one may stand. */
    public static int reach(Castle c) {
        return c.ofTown() ? SettlementIndex.reach(c.town.s()) + SettlementIndex.coreRadius(c.town.s().buildings()) + CastleSearch.far() : SettlementIndex.cellBlocks() * 3 / 4;
    }

    static int mostReach() {
        return Math.max(SettlementIndex.cellBlocks(), SettlementIndex.maxReach() + SettlementIndex.coreRadius(SettlementIndex.MAX_BUILDINGS) + CastleSearch.far());
    }

    /**
     * The castles that come within {@code reach} blocks of block (x, z), in the caller's frame. For the threads that make
     * terrain: it may wait for the terrain models, for the ground of one coarse cell each.
     */
    public static List<Site> near(int x, int z, int reach) {
        List<Site> out = new ArrayList<>(1);
        for (Standing s : standing(x, z, reach)) out.add(s.site.moved(s.shift));
        return out;
    }

    /** A castle in its own frame, and how far east of it the caller's lies. */
    record Standing(Site site, int shift) {
    }

    /** {@link #near} for whoever keeps what is built there. */
    static List<Standing> standing(int x, int z, int reach) {
        List<Standing> out = new ArrayList<>(1);
        if (!enabled()) return out;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks(), rim = reach + radius(AREA.length - 1), far = mostReach() + rim + C;
        for (int uz = Math.floorDiv(z - far, C); uz <= Math.floorDiv(z + far, C); uz++)
            for (int ux = Math.floorDiv(x - far, C); ux <= Math.floorDiv(x + far, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux), shift = (ux - wx) * C;
                Castle c = listed(wx, uz, true);
                if (c == NOTHING || Math.max(Math.abs(c.x + shift - x), Math.abs(c.z - z)) > reach(c) + rim) continue;
                Site s = onGround(c);
                if (s != null && Math.hypot(s.x + shift - x, s.z - z) <= reach + s.radius) out.add(new Standing(s, shift));
            }
        return out;
    }

    /**
     * A castle of the list where it stands, in the same frame; null when no ground in reach is worth holding. It waits for
     * the terrain models; the main thread and the render thread get null and {@link SettlementIndex#missed}.
     */
    public static Site onGround(Castle c) {
        SettlementIndex.checkStamp();
        return at(c, true);
    }

    /** {@link #onGround} if that is known already, else null: for maps. */
    public static Site peek(Castle c) {
        SettlementIndex.checkStamp();
        return at(c, false);
    }

    /** The castle that a settlement runs or that lies in ruins above it, in the settlement's own frame; null when it has none. It waits like {@link #onGround}. */
    static Site ofTown(SettlementIndex.Settlement s) {
        if (s.buildings() < LEAST || !enabled()) return null;
        SettlementIndex.checkStamp();
        Castle c = listed((int) (s.id() >> 32), (int) s.id(), true);
        return c == NOTHING || !c.ofTown() ? null : onGround(c);
    }

    /**
     * What is still to be worked out about the castles within {@code within} blocks (each way) of block (x, z), one step of
     * it, for a thread that may wait; or null. Makes nothing itself.
     */
    static Runnable undecidedNear(int x, int z, int within) {
        if (!enabled()) return null;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks();
        Runnable site = null;
        for (int uz = Math.floorDiv(z - within, C); uz <= Math.floorDiv(z + within, C); uz++)
            for (int ux = Math.floorDiv(x - within, C); ux <= Math.floorDiv(x + within, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Region r = region(wx, uz);
                Castle c = r.list.get(slot(wx, uz));
                if (c == null) return () -> in(x - within, z - within, x + within, z + within);
                if (site == null && c != NOTHING && r.sites.get(slot(wx, uz)) == null) site = () -> onGround(c);
            }
        return site;
    }

    /** The ids of those known to stand within {@code reach} blocks of block (x, z). Works out nothing and never waits. */
    static List<Long> beside(int x, int z, int reach) {
        List<Long> out = List.of();
        if (!enabled()) return out;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks(), far = mostReach() + reach + C;
        for (int uz = Math.floorDiv(z - far, C); uz <= Math.floorDiv(z + far, C); uz++)
            for (int ux = Math.floorDiv(x - far, C); ux <= Math.floorDiv(x + far, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Site s = region(wx, uz).sites.get(slot(wx, uz));
                if (s == null || s == NO_SITE || !wanted(s.of) || Math.hypot(s.x + (ux - wx) * C - x, s.z - z) > reach) continue;
                if (out.isEmpty()) out = new ArrayList<>(1);
                out.add(s.of.id);
            }
        return out;
    }

    /** The castle with this id, in its own frame, as far as it is listed already; else null. For maps: works out nothing. The castle of a town has the town's id. */
    public static Castle listed(long id) {
        if (!enabled()) return null;
        SettlementIndex.checkStamp();
        int cx = (int) (id >> 32), cz = (int) id;
        Castle c = region(cx, cz).list.get(slot(cx, cz));
        return c == null || c == NOTHING || !wanted(c) ? null : c;
    }

    /** Whether the finished ground has decided about one: {@link #peek} then tells where it stands, or null when there is no place for it. */
    public static boolean decided(Castle c) {
        SettlementIndex.checkStamp();
        int cx = (int) (c.id >> 32), cz = (int) c.id;
        return region(cx, cz).sites.get(slot(cx, cz)) != null;
    }

    /** Tells that one found no room after all, once that is decided on the finished ground, so that no map shows it. */
    static void none(Castle c) {
        Home home = Home.now();
        int cx = (int) (c.id >> 32), cz = (int) c.id;
        Region r = region(cx, cz);
        if (c.world != home.world() || !home.still()) return;   // (found on the ground of a world that is closed)
        if (r.sites.getAndSet(slot(cx, cz), NO_SITE) != NO_SITE) save(cx, cz, r, home);
    }

    private static Site at(Castle c, boolean wait) {
        Home home = Home.now();
        int cx = (int) (c.id >> 32), cz = (int) c.id, at = slot(cx, cz);   // (see SettlementIndex.key)
        Region r = region(cx, cz);
        Castle own = r.list.get(at);
        if (c.world != home.world() || own == null) {
            SettlementIndex.miss();
            return null;
        }
        int shift = c.x - own.x;
        Site s = r.sites.get(at);
        if (s == null) {
            if (!wait || !SettlementIndex.mayWait()) {
                SettlementIndex.miss();
                return null;
            }
            SettlementIndex.Turn turn = TURNS.computeIfAbsent(c.id, k -> new SettlementIndex.Turn());
            turn.take();
            try {
                s = r.sites.get(at);
                if (s == null) {
                    s = CastleSearch.best(c.moved(-shift));
                    if (s == null) s = NO_SITE;
                    if (!home.still()) {
                        SettlementIndex.miss();
                        return null;
                    }
                    if (r.sites.compareAndSet(at, null, s)) save(cx, cz, r, home);
                    else s = r.sites.get(at);
                }
            } catch (SiteSearch.NoGround e) {
                SettlementIndex.miss();
                return null;
            } finally {
                turn.leave();
            }
        }
        return s == NO_SITE ? null : s.moved(shift);
    }

    // ------------------------------------------------------------------ kept with the world

    private static void save(int cx, int cz, Region r, Home home) {
        SettlementStore.save('c', Math.floorDiv(cx, RC), Math.floorDiv(cz, RC), home, out -> {
            for (int k = 0; k < RC * RC; k++) {
                Castle c = r.list.get(k);
                Site s = r.sites.get(k);
                out.writeByte(c == null ? 0 : c == NOTHING ? 1 : s == null ? 2 : s == NO_SITE ? 3 : 4);
                if (c != null && c != NOTHING) write(out, c);
                if (s != null && s != NO_SITE) write(out, s);
            }
        });
    }

    /** Whether a castle of a region as it is kept, with the way to its gate, may lie in a box; also while castles are switched off. */
    static boolean kept(DataInputStream in, Home h, SavedThings.Box b) throws IOException {
        Region r = read(in, h);
        for (int k = 0; k < RC * RC; k++) {
            Castle c = r.list.get(k);
            Site s = r.sites.get(k);
            if (c == null || c == NOTHING || s == NO_SITE) continue;
            if (s == null ? b.near(c.x, c.z, reach(c) + radius(AREA.length - 1) + LoneStand.ROUND) : b.near(s.x, s.z, s.radius + LoneStand.ROUND)) return true;
        }
        return false;
    }

    private static Region read(DataInputStream in, Home h) throws IOException {
        Region r = new Region();
        for (int k = 0; k < RC * RC; k++) {
            int is = in.readByte();
            if (is == 0) continue;
            Castle c = is == 1 ? NOTHING : castle(in, h);
            r.list.set(k, c);
            if (is >= 3) r.sites.set(k, is == 3 ? NO_SITE : site(in, c));
        }
        return r;
    }

    private static void write(DataOutputStream out, Castle c) throws IOException {
        out.writeLong(c.id);
        out.writeInt(c.x);
        out.writeInt(c.z);
        out.writeByte(c.size);
        out.writeDouble(c.wealth);
        out.writeByte(c.holder.ordinal());
        SettlementIndex.write(out, c.town);
        out.writeLong(c.seed);
    }

    private static Castle castle(DataInputStream in, Home h) throws IOException {
        return new Castle(in.readLong(), in.readInt(), in.readInt(), in.readByte(), in.readDouble(), Holder.values()[in.readByte()], SettlementIndex.placed(in, h), in.readLong(), h.world());
    }

    private static void write(DataOutputStream out, Site s) throws IOException {
        out.writeByte(s.place.ordinal());
        out.writeByte(s.watch.ordinal());
        out.writeByte(s.water.ordinal());
        out.writeBoolean(s.road.reached());
        for (int v : new int[]{s.x, s.z, s.y, s.size, s.most, s.radius, s.over, s.waterX, s.waterZ, s.waterY, s.watchX, s.watchZ, s.road.x(), s.road.z(), s.road.y(), s.settlement}) out.writeInt(v);
        for (float v : new float[]{s.facing, s.neck, s.weather, s.road.from(), s.meanTemp, s.humidity}) out.writeFloat(v);
        Monasteries.write(out, s.ground);
    }

    private static Site site(DataInputStream in, Castle c) throws IOException {
        Place place = Place.values()[in.readByte()];
        Watch watch = Watch.values()[in.readByte()];
        Monasteries.Water water = Monasteries.Water.values()[in.readByte()];
        boolean reached = in.readBoolean();
        int[] v = new int[16];
        for (int a = 0; a < v.length; a++) v[a] = in.readInt();
        float[] f = new float[6];
        for (int a = 0; a < f.length; a++) f[a] = in.readFloat();
        return new Site(c, place, watch, v[0], v[1], v[2], v[3], v[4], v[5], Monasteries.ground(in), f[0], f[1], v[6], f[2], water, v[7], v[8], v[9], v[10], v[11],
                new Monasteries.Road(v[12], v[13], v[14], f[3], reached), f[4], f[5], v[15]);
    }
}
