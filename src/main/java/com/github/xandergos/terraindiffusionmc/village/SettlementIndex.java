package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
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
 * <p><b>Cost.</b> Only the coarse conditioning climate is read (no model runs, no terrain tiles). Whether the site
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
     * @param buildings   nominal number of buildings (3..50) before the site's water is known
     * @param suitability climate and soil suitability 0..1
     * @param coreRadius  radius (blocks) of the built-up village
     * @param radius      radius (blocks) of the whole footprint, farmland included (about sqrt(5) x the core:
     *                    80 % farmland, 20 % village)
     * @param seed        seed of everything about this settlement
     * @param world       the world it was found in ({@link WorldCaches#number}): when that one is closed, nothing more is
     *                    planned, linked or routed from this settlement
     */
    public record Settlement(long id, int x, int z, int buildings, float suitability, int coreRadius, int radius,
                             long seed, int world) {
        /** Whether its world is the one that is open. */
        boolean current() {
            return WorldCaches.open(world);
        }
    }

    /** A settlement in a caller's frame: it stands at {@code (s.x + shiftX, s.z)}. */
    public record Placed(Settlement s, int shiftX) {
        public int x() {
            return s.x + shiftX;
        }
    }

    private record Cand(int x, int z, int n, float suit, int core, int radius, long seed, long priority) {
    }

    private static final Cand NONE = new Cand(0, 0, 0, 0, 0, 0, 0, Long.MIN_VALUE);
    private static final ConcurrentHashMap<Long, Cand> CANDS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Boolean> KEPT = WorldCaches.kept(new ConcurrentHashMap<>());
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
        int world = WorldCaches.number();
        c = computeCand(cx, cz);
        if (CANDS.size() > 200_000) CANDS.clear();
        WorldCaches.put(CANDS, k, c, world);
        return c;
    }

    private static Cand computeCand(int cx, int cz) {
        int C = cellBlocks();
        long h = mix(worldSeed() ^ 0x5E771E5L, cx, cz);
        double jx = unit(h), jz = unit(mix(h, 1, 2));
        int x = (int) Math.floor((cx + jx) * C), z = (int) Math.floor((cz + jz) * C);
        if (toolScale == 0 && WorldPlanet.active() && Math.abs(z) > WorldPlanet.poleBlocks() - 4L * C) return NONE;
        float suit = SiteClimate.suitabilityAt(x + 0.5, z + 0.5, coarseBlocks());
        if (suit < 0.05f) return NONE;
        double L = goodSpacing();
        double p = Math.pow(suit, 1.5) * 0.25 * (C / L) * (C / L);
        if (unit(mix(h, 3, 4)) >= p) return NONE;
        // size: exponential, mean 3 + 9 x suitability more than the hamlet's 3, capped at 50
        double u = unit(mix(h, 5, 6));
        double mean = 3.0 + 9.0 * suit;
        int n = (int) Math.min(MAX_BUILDINGS, 3 + Math.floor(-mean * Math.log(1 - u)));
        int core = coreRadius(n);
        int radius = (int) Math.round(core * Math.sqrt(5.0));
        long seed = mix(h, 7, 8);
        long priority = ((long) n << 40) | (mix(h, 9, 10) >>> 24);
        return new Cand(x, z, n, suit, core, radius, seed, priority);
    }

    /** Whether the candidate of wrapped cell (cx, cz) survives the minimum distances to its neighbours. */
    private static boolean kept(int cx, int cz) {
        int world = WorldCaches.number();
        Cand c = cand(cx, cz);
        if (c == NONE) return false;
        long k = key(cx, cz);
        Boolean b = KEPT.get(k);
        if (b != null) return b;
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
        WorldCaches.put(KEPT, k, keep, world);
        return keep;
    }

    // ------------------------------------------------------------------ queries

    /** Settlements whose footprint (plus {@code reach}) covers block (x, z), in the caller's frame. */
    public static List<Placed> near(int x, int z, int reach) {
        List<Placed> out = new ArrayList<>(2);
        if (!enabled()) return out;
        int world = WorldCaches.number();
        checkStamp();
        int C = cellBlocks();
        int r = (maxRadius() + reach) / C + 1;
        int cx0 = Math.floorDiv(x, C), cz0 = Math.floorDiv(z, C);
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int ux = cx0 + dx, uz = cz0 + dz, wx = wrapCell(ux);
                Cand c = cand(wx, uz);
                if (c == NONE) continue;
                int shift = (ux - wx) * C;
                if (Math.hypot(c.x + shift - x, c.z - z) > c.radius + reach) continue;
                if (!kept(wx, uz)) continue;
                out.add(new Placed(toSettlement(wx, uz, c, world), shift));
            }
        return out;
    }

    /** Settlements with their nominal centre in the block rectangle [x0, x1) x [z0, z1), in that frame. */
    public static List<Placed> in(int x0, int z0, int x1, int z1) {
        List<Placed> out = new ArrayList<>();
        if (!enabled()) return out;
        int world = WorldCaches.number();
        checkStamp();
        int C = cellBlocks();
        for (int uz = Math.floorDiv(z0, C); uz <= Math.floorDiv(z1 - 1, C); uz++)
            for (int ux = Math.floorDiv(x0, C); ux <= Math.floorDiv(x1 - 1, C); ux++) {
                int wx = wrapCell(ux);
                Cand c = cand(wx, uz);
                if (c == NONE) continue;
                int shift = (ux - wx) * C, px = c.x + shift;
                if (px < x0 || px >= x1 || c.z < z0 || c.z >= z1) continue;
                if (!kept(wx, uz)) continue;
                out.add(new Placed(toSettlement(wx, uz, c, world), shift));
            }
        return out;
    }

    /** The nearest settlement to (x, z) within {@code maxDist} blocks (searched in growing rings; capped), or null. */
    public static Placed nearest(int x, int z, int maxDist) {
        if (!enabled()) return null;
        maxDist = Math.min(maxDist, 64 * cellBlocks() + 1);
        Placed best = null;
        double bestD = Double.MAX_VALUE;
        for (int r = 512; ; r *= 2) {
            int rr = Math.min(r, maxDist);
            for (Placed p : in(x - rr, z - rr, x + rr, z + rr)) {
                double d = Math.hypot(p.x() - x, p.s.z - z);
                if (d < bestD && d <= rr) { bestD = d; best = p; }
            }
            if (best != null || rr >= maxDist) return best;
        }
    }

    private static Settlement toSettlement(int cx, int cz, Cand c, int world) {
        return new Settlement(key(cx, cz), c.x, c.z, c.n, c.suit, c.core, c.radius, c.seed, world);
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
