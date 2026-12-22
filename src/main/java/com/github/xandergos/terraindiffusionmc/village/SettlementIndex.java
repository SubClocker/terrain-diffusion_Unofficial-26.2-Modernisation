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
 * round, so the farming villages are listed the same with and without them.
 *
 * <p><b>Listed and standing.</b> The list ({@link #in}, {@link #inland}) says where settlements are meant to be. Where
 * one stands ({@link #near}, {@link #onGround}) is decided once the ground of its area is made: at the best site within
 * half a candidate cell ({@link SiteSearch}), with no more houses than that ground carries, or nowhere when there is
 * none (open sea, a mountain face). Each keeps to its own side of the half-way line to every neighbour in the list, so
 * two never meet and no answer depends on which was asked for first. Fishing places first look for their landing
 * place ({@link HarbourSites#landings}). They are reached by sea: no roads lead there ({@link RoadNetwork} reads
 * {@link #inland}, and joins the listed positions).
 *
 * <p><b>Cost.</b> {@link #inland} reads only the coarse conditioning climate (no model runs, no terrain tiles);
 * {@link #in} also the coarse elevation where fishing places are possible. {@link #near} and {@link #onGround} read the
 * terrain of the area, once for each settlement, and wait for the terrain models if nobody has worked on it yet.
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
     * @param buildings   number of buildings (3..50) before the site's water is known; where it stands, at most as many
     *                    as the ground carries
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

        Cand of(int buildings) {
            int c = coreRadius(buildings);
            return new Cand(x, z, by, buildings, suit, c, (int) Math.round(c * Math.sqrt(5.0)), seed, priority);
        }
    }

    private static final Cand NONE = new Cand(0, 0, null, 0, 0, 0, 0, 0, Long.MIN_VALUE);
    private static final ConcurrentHashMap<Long, Cand> CANDS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Boolean> KEPT = new ConcurrentHashMap<>();
    /** Fishing candidates at the coast of the coarse elevation, and all kept ones where they stand; NONE without a place. */
    private static final ConcurrentHashMap<Long, Cand> COAST = new ConcurrentHashMap<>(), STANDING = new ConcurrentHashMap<>();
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
        STANDING.clear();
        HarbourSites.clear();
        SiteClimate.clear();
        SettlementPlanner.clearCache();
        RoadNetwork.clear();
        RoadTile.clear();
        Terrain.clear();
        SettlementVeto.clear();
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
        float suit = SiteClimate.suitabilityAt(x + 0.5, z + 0.5, coarseBlocks(), C / 2);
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
        float herd = SiteClimate.herdingAt(x + 0.5, z + 0.5, cb, C / 2);
        if (herd >= 0.05f && unit(mix(h, 11, 12)) < accept(herd, C))
            return coldCand(x, z, Livelihood.HERDING, herd, 2 + 3 * herd / SiteClimate.HERDING_BEST, h, 1L << 48);
        double mx = (cx + 0.5) * C, mz = (cz + 0.5) * C;
        float sea = SiteClimate.fishingDensity(SiteClimate.at(mx, mz, cb)) * 12f;   // 1 on the best of cold coasts
        if (sea <= 0.01f) return NONE;
        // wanted in this cell, thinned like the land with the scale and the rarity
        double want = sea / 12.0 * COAST_KM * COAST_SPACING_KM / (goodSpacing() * 3.84 / C) / COAST_LANDS;
        if (unit(mix(h, 13, 14)) >= want) return NONE;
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
        long world = stamp;
        int[] at = HarbourSites.coast(cx, cz);
        s = at == null ? NONE : c.at(at[0], at[1]);
        if (COAST.size() > 200_000) COAST.clear();
        if (world == stamp) COAST.put(k, s);   // (another world may have been opened meanwhile)
        return s;
    }

    /** Whether the candidate of wrapped cell (cx, cz) survives the minimum distances to its neighbours. */
    private static boolean kept(int cx, int cz) {
        Cand c = cand(cx, cz);
        if (c == NONE) return false;
        long k = key(cx, cz);
        Boolean b = KEPT.get(k);
        if (b != null) return b;
        c = listed(cx, cz, c);
        int C = cellBlocks();
        int reach = (int) Math.ceil((c.radius + maxRadius()) * 1.55 / C) + 1;
        boolean keep = c != NONE;
        for (int dz = -reach; dz <= reach && keep; dz++)
            for (int dx = -reach; dx <= reach && keep; dx++) {
                if (dx == 0 && dz == 0) continue;
                int ox = cx + dx, oz = cz + dz;
                Cand o = cand(wrapCell(ox), oz);
                if (o == NONE || o.priority <= c.priority || (o = listed(wrapCell(ox), oz, o)) == NONE) continue;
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

    /** A candidate where the list has it: itself, but for a fishing one, which goes to the coarse coast; NONE without one. */
    private static Cand listed(int cx, int cz, Cand c) {
        return c.sea() ? onCoast(cx, cz, c) : c;
    }

    // ------------------------------------------------------------------ where they stand

    /** How far (blocks, each way) from its listed position a settlement may stand; a fishing place, from the middle of its cell. */
    public static int reach() {
        return cellBlocks() / 2;
    }

    private static int reachOf(Cand c) {
        return c.sea() ? cellBlocks() / 2 + HarbourSites.REACH * 8 * scale() : reach();
    }

    /**
     * The settlement of wrapped cell (cx, cz), which must be {@link #kept}, where it stands and with the houses its
     * ground carries; NONE when it finds no place.
     */
    private static Cand standing(int cx, int cz) {
        long k = key(cx, cz);
        Cand s = STANDING.get(k);
        if (s != null) return s;
        long world = stamp;
        Cand c = listed(cx, cz, cand(cx, cz));
        SiteSearch.Area area = area(cx, cz, c);
        float[] clim = SiteClimate.at(c.x + 0.5, c.z + 0.5, coarseBlocks());
        float hi = clim == null ? 1f : clim[4], mean = clim == null ? 10f : clim[1];
        SiteSearch.Site site = null;
        if (!c.sea()) site = SiteSearch.best(new SiteSearch.Wish(c.x, c.z, reach(), c.n, c.by, hi, mean, c.seed, area));
        else for (HarbourSites.Landing l : HarbourSites.landings(cx, cz, c.core, c.seed, area)) {
            // (the field the landing was found on has a point every 8 x scale blocks)
            site = SiteSearch.best(new SiteSearch.Wish(l.x(), l.z(), 16 * scale(), c.n, c.by, hi, mean, c.seed, area));
            if (site != null) break;
        }
        s = site == null ? NONE : c.of(site.buildings()).at(site.x(), site.z());
        if (STANDING.size() > 20_000) STANDING.clear();
        if (world == stamp) STANDING.put(k, s);
        return s;
    }

    /**
     * The land a settlement of the list may take: with its whole footprint on its own side of the middle of the gap to
     * every other one.
     */
    private static SiteSearch.Area area(int cx, int cz, Cand c) {
        SiteSearch.Area out = new SiteSearch.Area();
        int C = cellBlocks();
        int p = periodCells();
        if (p > 0) {   // the ground is read as it lies on this side of the planet's seam
            out.line(p / 2.0 * C, 0, 1, 0, 0);
            out.line(-p / 2.0 * C, 0, -1, 0, 0);
        }
        double move = Math.sqrt(2.0) * (c.sea() ? reachOf(c) + C / 2 : reach());
        int reach = (int) Math.ceil((2 * move + c.radius + maxRadius()) / C) + 1;
        for (int dz = -reach; dz <= reach; dz++)
            for (int dx = -reach; dx <= reach; dx++) {
                if (dx == 0 && dz == 0) continue;
                int ox = cx + dx, oz = cz + dz, wx = wrapCell(ox);
                Cand o = cand(wx, oz);
                if (o == NONE || (o = listed(wx, oz, o)) == NONE) continue;
                double ux = o.x + (long) (ox - wx) * C - c.x, uz = o.z - c.z, d = Math.hypot(ux, uz), play = (d - c.radius - o.radius) / 2;
                if (play < move && kept(wx, oz)) out.line(c.x, c.z, ux / d, uz / d, play);
            }
        return out;
    }

    // ------------------------------------------------------------------ queries

    /**
     * Settlements whose footprint (plus {@code reach}) covers block (x, z), in the caller's frame, where they stand on
     * the ground. For the threads that make terrain: it may wait for the terrain models.
     */
    public static List<Placed> near(int x, int z, int reach) {
        List<Placed> out = new ArrayList<>(2);
        if (!enabled()) return out;
        checkStamp();
        int C = cellBlocks();
        int r = (maxRadius() + reach + C) / C + 1;
        int cx0 = Math.floorDiv(x, C), cz0 = Math.floorDiv(z, C);
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int ux = cx0 + dx, uz = cz0 + dz, wx = wrapCell(ux);
                Cand c = cand(wx, uz);
                if (c == NONE) continue;
                int shift = (ux - wx) * C, may = reachOf(c);
                double mx = c.sea() ? (ux + 0.5) * C : c.x + shift, mz = c.sea() ? (uz + 0.5) * C : c.z;
                if (Math.hypot(Math.max(0, Math.abs(mx - x) - may), Math.max(0, Math.abs(mz - z) - may)) > c.radius + reach
                        || !kept(wx, uz)) continue;
                c = standing(wx, uz);
                if (c != NONE && Math.hypot(c.x + shift - x, c.z - z) <= c.radius + reach) out.add(new Placed(toSettlement(wx, uz, c), shift));
            }
        return out;
    }

    /**
     * A settlement of the list ({@link #in}, {@link #inland}) where it stands: its final position, and at most as many
     * buildings as its ground carries; null when there is no place for it. The same answer whoever asks first. May wait
     * for the terrain models, so ask it only for places whose surroundings are being made.
     */
    public static Placed onGround(Placed p) {
        checkStamp();
        int cx = (int) (p.s.id >> 32), cz = (int) p.s.id;   // (see key)
        if (cand(cx, cz) == NONE || !kept(cx, cz)) return null;
        Cand c = standing(cx, cz);
        return c == NONE ? null : new Placed(toSettlement(cx, cz, c), p.shiftX);
    }

    /**
     * What is known so far of where a listed settlement stands: not decided yet, or {@code place} as {@link #onGround}
     * gives it (null: there is no place for it).
     */
    public record Standing(boolean decided, Placed place) {
    }

    /** {@link #onGround} as far as somebody asked already. Never waits and starts no work: for maps, from any thread. */
    public static Standing peek(Placed p) {
        checkStamp();
        Cand c = STANDING.get(p.s.id);
        return c == null ? new Standing(false, null)
                : new Standing(true, c == NONE ? null : new Placed(toSettlement((int) (p.s.id >> 32), (int) p.s.id, c), p.shiftX));
    }

    /**
     * Settlements listed in the block rectangle [x0, x1) x [z0, z1), in that frame; {@link #onGround} tells where they
     * stand. In cold country this may wait for the terrain models, {@link #inland} never does.
     */
    public static List<Placed> in(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, Sea.ALL);
    }

    /** {@link #in} without the fishing places: the settlements that roads join, at their road nodes. Never waits for the terrain models. */
    public static List<Placed> inland(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, Sea.NONE);
    }

    /**
     * {@link #inland} and those fishing places of {@link #in} that are known already because ground was made near them.
     * Never waits for the terrain models: for maps.
     */
    public static List<Placed> known(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, Sea.KNOWN);
    }

    /** Which fishing places a list holds. */
    private enum Sea { NONE, KNOWN, ALL }

    private static List<Placed> in(int x0, int z0, int x1, int z1, Sea sea) {
        List<Placed> out = new ArrayList<>();
        if (!enabled()) return out;
        checkStamp();
        int C = cellBlocks();
        for (int uz = Math.floorDiv(z0, C); uz <= Math.floorDiv(z1 - 1, C); uz++)
            for (int ux = Math.floorDiv(x0, C); ux <= Math.floorDiv(x1 - 1, C); ux++) {
                int wx = wrapCell(ux);
                Cand c = cand(wx, uz);
                if (c == NONE || c.sea() && sea == Sea.NONE) continue;
                if (c.sea()) {
                    if (sea == Sea.KNOWN && !Boolean.TRUE.equals(KEPT.get(key(wx, uz)))) continue;
                    c = sea == Sea.KNOWN ? COAST.get(key(wx, uz)) : onCoast(wx, uz, c);
                    if (c == null || c == NONE) continue;
                }
                int shift = (ux - wx) * C, px = c.x + shift;
                if (px < x0 || px >= x1 || c.z < z0 || c.z >= z1) continue;
                if (!(c.sea() && sea == Sea.KNOWN) && !kept(wx, uz)) continue;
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
            int rr = Math.min(r, maxDist), may = 2 * cellBlocks();   // (more than one may stand from where it is listed)
            for (Placed p : in(x - rr - may, z - rr - may, x + rr + may, z + rr + may)) {
                if (Math.hypot(p.x() - x, p.s.z - z) > Math.min(bestD, rr) + may) continue;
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
