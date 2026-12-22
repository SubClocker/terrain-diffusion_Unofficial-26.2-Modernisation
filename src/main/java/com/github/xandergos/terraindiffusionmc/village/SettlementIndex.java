package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where the settlements of a world are: a deterministic, cheap list that any code can query for any region (the
 * village generator, tree vetoes, {@code /td-village}, the road network).
 *
 * <p><b>No grid.</b> Candidates come from a fine jittered field ({@link #cellBlocks()} = 128 x scale blocks, one
 * candidate per cell at a hashed position). A candidate becomes a settlement with probability
 * {@code suitability^1.5 * 0.25 * (cell / L)^2}, where {@code L} ({@link #goodSpacing()}) is the mean distance between
 * settlements in the best farmland (so in good land the candidates form a Poisson field of that mean spacing), and
 * suitability ({@link SiteClimate#suitabilityAt}) comes from the climate's livability, soil and coarse relief. Each accepted candidate draws a
 * size (skewed: most are hamlets, few reach 50 buildings) and keeps a footprint radius; it is then dropped if a
 * higher-priority candidate (larger, then by hash) lies closer than a minimum distance that depends on both their
 * footprints and on a per-pair random factor (1.05-1.55 x the sum of the radii). Because the acceptance is a sparse
 * random thinning and the minimum distance varies, the pattern has no fixed spacing.
 *
 * <p><b>Rarity.</b> {@code L = 400 x scale^0.85 x worldgen.village_rarity} blocks: 400 blocks (12 km of world) at
 * scale 1, about 1,300 at scale 4 and 2,350 (about 9 km) at scale 8, in the best land; poorer land is
 * {@code suitability^-0.75} times sparser.
 *
 * <p><b>Cold country.</b> Where grain does not ripen a candidate that is no farming village may still be one of
 * {@link Livelihood#HERDING}, by the same law with {@link SiteClimate#herdingAt} for the suitability, or else one of
 * {@link Livelihood#FISHING}: its cell lies on the coast ({@link HarbourSites#coast}) and is drawn with the density per
 * km of coast of {@link SiteClimate#fishingDensity}. Both give way to every farming village and never the other way
 * round, so farming country is the same with and without them.
 *
 * <p><b>Fishing places move.</b> They are listed ({@link #in}) at the coast of the coarse elevation, and stand
 * ({@link #near}, {@link #onGround}) at the best landing place found within about a candidate cell of that
 * ({@link HarbourSites#landing}). A few find none and do not exist. They are reached by sea: no roads lead there
 * ({@link RoadNetwork} reads {@link #inland}).
 *
 * <p><b>Cost.</b> Only the coarse conditioning climate is read (no model runs, no terrain tiles), except for fishing
 * places: they need the elevation the terrain of their area is made from, which is read once a place is possible there
 * (and waits for the terrain models if nobody has worked on that area yet). Whether the site
 * itself works (water, flatness, biome) is decided by {@link SettlementPlanner} from the terrain once a chunk of the
 * settlement generates; a few listed settlements are rejected there (their plan says so).
 *
 * <p><b>Planet worlds.</b> Candidate cells repeat with the planet's circumference, so the same settlements appear on
 * both sides of the east-west seam; {@link Placed#shiftX} says where a settlement stands in the caller's frame.
 */
public final class SettlementIndex {
    /** Largest settlement (buildings). */
    public static final int MAX_BUILDINGS = 50;

    /**
     * One settlement as placement decides it.
     *
     * @param id          stable id (from its candidate cell)
     * @param x           block x of the nominal centre (canonical frame on planets)
     * @param z           block z of the nominal centre
     * @param livelihood  what its people mainly live from
     * @param buildings   nominal number of buildings (3..50) before the site's water is known
     * @param suitability how well the place suits its livelihood, 0..1
     * @param coreRadius  radius (blocks) of the built-up village
     * @param radius      radius (blocks) of the whole footprint, farmland included (about sqrt(5) x the core:
     *                    80 % farmland, 20 % village)
     * @param seed        seed of everything about this settlement
     */
    public record Settlement(long id, int x, int z, Livelihood livelihood, int buildings, float suitability, int coreRadius, int radius,
                             long seed) {
    }

    /** A settlement in a caller's frame: it stands at {@code (s.x + shiftX, s.z)}. */
    public record Placed(Settlement s, int shiftX) {
        public int x() {
            return s.x + shiftX;
        }
    }

    private record Cand(int x, int z, Livelihood by, int n, float suit, int core, int radius, long seed, long priority) {
        boolean sea() {
            return by == Livelihood.FISHING;
        }

        Cand at(int x, int z) {
            return new Cand(x, z, by, n, suit, core, radius, seed, priority);
        }
    }

    private static final Cand NONE = new Cand(0, 0, null, 0, 0, 0, 0, 0, Long.MIN_VALUE);
    private static final ConcurrentHashMap<Long, Cand> CANDS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Boolean> KEPT = new ConcurrentHashMap<>();
    /** Fishing candidates at the coast of the coarse elevation, and at their landing place; NONE without one. */
    private static final ConcurrentHashMap<Long, Cand> COAST = new ConcurrentHashMap<>(), LANDED = new ConcurrentHashMap<>();
    private static volatile long stamp = Long.MIN_VALUE;
    /** Scale and rarity used when no world is loaded (tools). */
    private static volatile int toolScale = 0;
    private static volatile double toolRarity = -1;
    private static volatile long toolSeed = 0;

    private SettlementIndex() {
    }

    // ------------------------------------------------------------------ settings

    public static boolean enabled() {
        return TerrainDiffusionConfig.readBoolean("worldgen.villages", true);
    }

    public static double rarity() {
        if (toolRarity > 0) return toolRarity;
        double r = TerrainDiffusionConfig.readDouble("worldgen.village_rarity", 1.0);
        return Double.isFinite(r) && r > 0.05 ? Math.min(r, 20.0) : 1.0;
    }

    static int scale() {
        return toolScale > 0 ? toolScale : WorldScaleManager.getCurrentScale();
    }

    static long worldSeed() {
        return toolScale > 0 ? toolSeed : LocalTerrainProvider.getSeed();
    }

    /** Tools: fixes the scale, seed and rarity instead of reading the loaded world. */
    public static void setForTools(int scale, long seed, double rarity) {
        toolScale = scale;
        toolSeed = seed;
        toolRarity = rarity;
        clear();
    }

    public static void clear() {
        CANDS.clear();
        KEPT.clear();
        COAST.clear();
        LANDED.clear();
        HarbourSites.clear();
        SiteClimate.clear();
        SettlementPlanner.clearCache();
        RoadNetwork.clear();
        RoadRouter.clear();
    }

    /** Width (blocks) of the candidate cells. */
    public static int cellBlocks() {
        return 128 * scale();
    }

    /** Width (blocks) of a coarse climate cell. */
    static int coarseBlocks() {
        return 256 * scale();
    }

    /** Mean spacing (blocks) of settlements in the best land. */
    public static double goodSpacing() {
        return 400.0 * Math.pow(scale(), 0.85) * rarity();
    }

    /** Built-up radius (blocks) of a settlement of n buildings. */
    public static int coreRadius(int n) {
        return (int) Math.round(12 + 15 * Math.sqrt(n));
    }

    /**
     * Blocks a planned footprint may reach beyond the listed one (the site moves up to 32 blocks and fresh water
     * makes a settlement up to 35 % larger): callers asking "which settlements touch here" add this to their reach.
     */
    public static final int PLAN_SLACK = 110;

    /** Largest footprint radius of any settlement. */
    public static int maxRadius() {
        return (int) Math.ceil(coreRadius(MAX_BUILDINGS) * Math.sqrt(5.0)) + 8;
    }

    private static void checkStamp() {
        long s = (toolScale > 0 ? toolSeed * 31 + toolScale : LocalTerrainProvider.cacheStamp())
                ^ Double.doubleToLongBits(rarity()) * 7;
        if (s != stamp) {
            stamp = s;
            clear();
        }
    }

    // ------------------------------------------------------------------ candidates

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    /** Candidate cells around the planet (0 when the world is not a planet). */
    private static int periodCells() {
        if (toolScale > 0 || !WorldPlanet.active()) return 0;
        return (int) (WorldPlanet.periodBlocks() / cellBlocks());
    }

    private static int wrapCell(int cx) {
        int p = periodCells();
        return p > 0 ? Math.floorMod(cx + p / 2, p) - p / 2 : cx;
    }

    /** The candidate of wrapped cell (cx, cz), in that cell's own frame; NONE when not accepted. */
    private static Cand cand(int cx, int cz) {
        long k = key(cx, cz);
        Cand c = CANDS.get(k);
        if (c != null) return c;
        c = computeCand(cx, cz);
        if (CANDS.size() > 200_000) CANDS.clear();
        CANDS.put(k, c);
        return c;
    }

    private static Cand computeCand(int cx, int cz) {
        int C = cellBlocks();
        long h = mix(worldSeed() ^ 0x5E771E5L, cx, cz);
        double jx = unit(h), jz = unit(mix(h, 1, 2));
        int x = (int) Math.floor((cx + jx) * C), z = (int) Math.floor((cz + jz) * C);
        if (toolScale == 0 && WorldPlanet.active() && Math.abs(z) > WorldPlanet.poleBlocks() - 4L * C) return NONE;
        float suit = SiteClimate.suitabilityAt(x + 0.5, z + 0.5, coarseBlocks());
        if (suit < 0.05f || unit(mix(h, 3, 4)) >= accept(suit, C)) return coldCand(cx, cz, x, z, h, C);
        // size: exponential, mean 3 + 9 x suitability more than the hamlet's 3, capped at 50
        double u = unit(mix(h, 5, 6));
        double mean = 3.0 + 9.0 * suit;
        int n = (int) Math.min(MAX_BUILDINGS, 3 + Math.floor(-mean * Math.log(1 - u)));
        int core = coreRadius(n);
        int radius = (int) Math.round(core * Math.sqrt(5.0));
        long seed = mix(h, 7, 8);
        long priority = ((long) n << 40) | (mix(h, 9, 10) >>> 24);
        return new Cand(x, z, Livelihood.FARMING, n, suit, core, radius, seed, priority);
    }

    /** Probability that a candidate on land of this suitability is a settlement. */
    private static double accept(float suit, int C) {
        double L = goodSpacing();
        return Math.pow(suit, 1.5) * 0.25 * (C / L) * (C / L);
    }

    /** Mean spacing (km of world) of settlements in the best land at scale 8, for which the densities of coasts are given. */
    private static final double COAST_SPACING_KM = 8.8;
    /** Coast (km) in a candidate cell the coast runs through: 3.84 km x pi / 4 on average over its directions. */
    private static final double COAST_KM = 3.0;
    /** Share of the listed fishing places that find a landing place. */
    private static final double COAST_LANDS = 0.95;

    /** The candidate of a cell that is no farming village: a herding or a fishing one, or NONE. */
    private static Cand coldCand(int cx, int cz, int x, int z, long h, int C) {
        int cb = coarseBlocks();
        float herd = SiteClimate.herdingAt(x + 0.5, z + 0.5, cb);
        if (herd >= 0.05f && unit(mix(h, 11, 12)) < accept(herd, C))
            return coldCand(x, z, Livelihood.HERDING, herd, 2 + 3 * herd / SiteClimate.HERDING_BEST, h, 1L << 48);
        double mx = (cx + 0.5) * C, mz = (cz + 0.5) * C;
        float sea = SiteClimate.fishingDensity(SiteClimate.at(mx, mz, cb)) * 12f;   // 1 on the best of cold coasts
        if (sea <= 0.01f) return NONE;
        // wanted in this cell, thinned like the land with the scale and the rarity; more are drawn, because of three
        // neighbours along the coast only one stays (seaKept)
        double want = sea / 12.0 * COAST_KM * COAST_SPACING_KM / (goodSpacing() * 3.84 / C) / COAST_LANDS;
        if (unit(mix(h, 13, 14)) >= 1 - Math.cbrt(Math.max(0, 1 - 3 * want))) return NONE;
        return coldCand((int) mx, (int) mz, Livelihood.FISHING, sea, 3 + 5 * sea, h, 1L << 49);
    }

    /** Hamlets of 3 houses and more, exponential with the given mean above that, below all farming villages in rank. */
    private static Cand coldCand(int x, int z, Livelihood by, float suit, double mean, long h, long rank) {
        int n = (int) Math.min(MAX_BUILDINGS, 3 + Math.floor(-mean * Math.log(1 - unit(mix(h, 15, 16)))));
        int core = coreRadius(n);
        return new Cand(x, z, by, n, suit, core, (int) Math.round(core * Math.sqrt(5.0)), mix(h, 7, 8),
                ((long) n << 40) + (mix(h, 9, 10) >>> 24) - rank);
    }

    /** A fishing candidate at the coast of the coarse elevation in its cell; NONE where there is none. */
    private static Cand onCoast(int cx, int cz, Cand c) {
        long k = key(cx, cz);
        Cand s = COAST.get(k);
        if (s != null) return s;
        int[] at = HarbourSites.coast(cx, cz);
        s = at == null ? NONE : c.at(at[0], at[1]);
        if (COAST.size() > 200_000) COAST.clear();
        COAST.put(k, s);
        return s;
    }

    /** A fishing candidate of the list at its landing place; NONE when it has none. */
    private static Cand landed(int cx, int cz, Cand c) {
        long k = key(cx, cz);
        Cand s = LANDED.get(k);
        if (s != null) return s;
        HarbourSites.Landing l = HarbourSites.landing(cx, cz, c.core, c.seed);
        s = l == null ? NONE : c.at(l.x(), l.z());
        if (LANDED.size() > 20_000) LANDED.clear();
        LANDED.put(k, s);
        return s;
    }

    /** How far (blocks, each way) from the middle of its cell a fishing place may land. */
    private static int seaReach() {
        return cellBlocks() / 2 + HarbourSites.REACH * 8 * scale();
    }

    /**
     * Whether a fishing candidate stays: no higher-ranking settlement may be so near that the two could touch
     * wherever in its reach (three quarters of a candidate cell round the middle of its own) each of them lands.
     */
    private static boolean seaKept(int cx, int cz, Cand c) {
        if (onCoast(cx, cz, c) == NONE) return false;
        int C = cellBlocks(), half = seaReach();
        int reach = (int) Math.ceil((1.05 * (c.radius + maxRadius()) + 2.0 * half) / C) + 1;
        double mx = (cx + 0.5) * C, mz = (cz + 0.5) * C;
        for (int dz = -reach; dz <= reach; dz++)
            for (int dx = -reach; dx <= reach; dx++) {
                if (dx == 0 && dz == 0) continue;
                int ox = cx + dx, oz = cz + dz, wx = wrapCell(ox);
                Cand o = cand(wx, oz);
                if (o == NONE || o.priority <= c.priority) continue;
                double px = o.sea() ? (ox + 0.5) * C : o.x + (long) (ox - wx) * C, pz = o.sea() ? (oz + 0.5) * C : o.z;
                double play = half + (o.sea() ? half : 0);
                double d = Math.hypot(Math.max(0, Math.abs(px - mx) - play), Math.max(0, Math.abs(pz - mz) - play));
                if (d < 1.05 * (c.radius + o.radius) && (!o.sea() || onCoast(wx, oz, o) != NONE)) return false;
            }
        return true;
    }

    /** Whether the candidate of wrapped cell (cx, cz) survives the minimum distances to its neighbours. */
    private static boolean kept(int cx, int cz) {
        Cand c = cand(cx, cz);
        if (c == NONE) return false;
        long k = key(cx, cz);
        Boolean b = KEPT.get(k);
        if (b != null) return b;
        if (c.sea()) {
            boolean stays = seaKept(cx, cz, c);
            if (KEPT.size() > 200_000) KEPT.clear();
            KEPT.put(k, stays);
            return stays;
        }
        int C = cellBlocks();
        int reach = (int) Math.ceil((c.radius + maxRadius()) * 1.55 / C) + 1;
        boolean keep = true;
        for (int dz = -reach; dz <= reach && keep; dz++)
            for (int dx = -reach; dx <= reach && keep; dx++) {
                if (dx == 0 && dz == 0) continue;
                int ox = cx + dx, oz = cz + dz;
                Cand o = cand(wrapCell(ox), oz);
                if (o == NONE || o.priority <= c.priority) continue;
                double px = o.x + (long) (ox - wrapCell(ox)) * C, pz = o.z;
                double d = Math.hypot(px - c.x, pz - c.z);
                long a = Math.min(c.seed, o.seed), bb = Math.max(c.seed, o.seed);
                double f = 1.05 + 0.5 * unit(mix(a, bb, 11));
                if (d < f * (c.radius + o.radius)) keep = false;
            }
        if (KEPT.size() > 200_000) KEPT.clear();
        KEPT.put(k, keep);
        return keep;
    }

    // ------------------------------------------------------------------ queries

    /**
     * Settlements whose footprint (plus {@code reach}) covers block (x, z), in the caller's frame, where they stand on
     * the ground. For the threads that make terrain: near a cold coast it may wait for the terrain models.
     */
    public static List<Placed> near(int x, int z, int reach) {
        List<Placed> out = new ArrayList<>(2);
        if (!enabled()) return out;
        checkStamp();
        int C = cellBlocks();
        int r = (maxRadius() + reach + C / 2) / C + 1;   // (a landing place lies up to a quarter cell outside its own)
        int cx0 = Math.floorDiv(x, C), cz0 = Math.floorDiv(z, C);
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int ux = cx0 + dx, uz = cz0 + dz, wx = wrapCell(ux);
                Cand c = cand(wx, uz);
                if (c == NONE) continue;
                int shift = (ux - wx) * C;
                if (c.sea()) {
                    double half = seaReach();
                    double ax = Math.max(0, Math.abs((ux + 0.5) * C - x) - half), az = Math.max(0, Math.abs((uz + 0.5) * C - z) - half);
                    if (Math.hypot(ax, az) > c.radius + reach || !kept(wx, uz)) continue;
                    c = landed(wx, uz, c);
                    if (c == NONE) continue;
                }
                if (Math.hypot(c.x + shift - x, c.z - z) > c.radius + reach) continue;
                if (!kept(wx, uz)) continue;
                out.add(new Placed(toSettlement(wx, uz, c), shift));
            }
        return out;
    }

    /**
     * The settlement where it stands on the ground: itself, but for a fishing place of {@link #in}, which goes to its
     * landing place, or null when it finds none. May wait for the terrain models.
     */
    public static Placed onGround(Placed p) {
        if (p.s.livelihood != Livelihood.FISHING) return p;
        checkStamp();
        int cx = (int) (p.s.id >> 32), cz = (int) p.s.id;   // (see key)
        Cand c = cand(cx, cz);
        if (c == NONE || !c.sea()) return null;
        c = landed(cx, cz, c);
        return c == NONE ? null : new Placed(toSettlement(cx, cz, c), p.shiftX);
    }

    /**
     * Settlements with their nominal centre in the block rectangle [x0, x1) x [z0, z1), in that frame. Fishing places
     * are listed at the coarse coast ({@link #onGround} tells where they stand); in cold country this may wait for the
     * terrain models, {@link #inland} never does.
     */
    public static List<Placed> in(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, true);
    }

    /** {@link #in} without the fishing places: the settlements that roads join. Never waits for the terrain models. */
    public static List<Placed> inland(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, false);
    }

    private static List<Placed> in(int x0, int z0, int x1, int z1, boolean sea) {
        List<Placed> out = new ArrayList<>();
        if (!enabled()) return out;
        checkStamp();
        int C = cellBlocks();
        for (int uz = Math.floorDiv(z0, C); uz <= Math.floorDiv(z1 - 1, C); uz++)
            for (int ux = Math.floorDiv(x0, C); ux <= Math.floorDiv(x1 - 1, C); ux++) {
                int wx = wrapCell(ux);
                Cand c = cand(wx, uz);
                if (c == NONE || c.sea() && !sea) continue;
                if (c.sea() && (c = onCoast(wx, uz, c)) == NONE) continue;
                int shift = (ux - wx) * C, px = c.x + shift;
                if (px < x0 || px >= x1 || c.z < z0 || c.z >= z1) continue;
                if (!kept(wx, uz)) continue;
                out.add(new Placed(toSettlement(wx, uz, c), shift));
            }
        return out;
    }

    /** The nearest settlement to (x, z) within {@code maxDist} blocks (searched in growing rings; capped), where it stands, or null. */
    public static Placed nearest(int x, int z, int maxDist) {
        if (!enabled()) return null;
        maxDist = Math.min(maxDist, 64 * cellBlocks() + 1);
        Placed best = null;
        double bestD = Double.MAX_VALUE;
        for (int r = 512; ; r *= 2) {
            int rr = Math.min(r, maxDist);
            for (Placed p : in(x - rr, z - rr, x + rr, z + rr)) {
                if (Math.hypot(p.x() - x, p.s.z - z) > bestD + 2 * cellBlocks()) continue;
                p = onGround(p);
                if (p == null) continue;
                double d = Math.hypot(p.x() - x, p.s.z - z);
                if (d < bestD && d <= rr) { bestD = d; best = p; }
            }
            if (best != null || rr >= maxDist) return best;
        }
    }

    private static Settlement toSettlement(int cx, int cz, Cand c) {
        return new Settlement(key(cx, cz), c.x, c.z, c.by, c.n, c.suit, c.core, c.radius, c.seed);
    }

    // ------------------------------------------------------------------ hashing

    static long mix(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xC2B2AE3D27D4EB4FL + b * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }
}
