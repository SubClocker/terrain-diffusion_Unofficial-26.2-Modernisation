package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.LoggerFactory;

/**
 * Where the settlements of a world are: a deterministic list that any code can query for any region (the village
 * generator, tree vetoes, {@code /td-village}, the road network).
 *
 * <p><b>Candidates.</b> Space is cut into cells of {@link #cellBlocks()} = 128 x scale blocks, each with one candidate at
 * most. The first of these that takes the cell gives it its settlement:
 * <ol>
 *   <li>a <b>town</b> founded for its place. {@link SiteSurvey} knows the relief and the rivers of every coarse cell (2 x
 *   2 candidate cells): banks, confluences, river mouths, lake outlets, heads of navigation, bays. The more such reasons
 *   and the better the land ({@link #town}), the likelier a town and the larger;</li>
 *   <li>a <b>farming village</b>, with probability {@code suitability^1.5 * 0.25 * (cell / L)^2}, where {@code L}
 *   ({@link #goodSpacing()}) is the mean distance between villages in the best farmland and suitability
 *   ({@link SiteClimate#suitabilityAt}) comes from climate, soil and relief;</li>
 *   <li>a <b>herding</b> hamlet by the same law on grass ({@link SiteClimate#herdingAt});</li>
 *   <li>a place <b>by the sea</b> where the coast runs through the cell ({@link HarbourSites#coast}), with the density per
 *   km of coast of {@link SiteClimate#harbourDensity}.</li>
 * </ol>
 * Each draws a size (few large ones, most are hamlets) and keeps a footprint radius. It is dropped if one of higher rank
 * (towns first, then the larger) lies closer than a minimum distance that depends on both footprints and on a random
 * factor of the pair (1.05-1.55 x the sum of the radii). So the pattern has no fixed spacing, and villages fill the space
 * that towns leave.
 *
 * <p><b>Rarity.</b> {@code L = 400 x scale^0.85 x worldgen.village_rarity} blocks: 400 blocks (12 km of world) at
 * scale 1, about 1,300 at scale 4 and 2,350 (about 9 km) at scale 8, in the best land; poorer land is
 * {@code suitability^-0.75} times sparser. Towns and harbours thin out in the same way.
 *
 * <p><b>Decided once.</b> The list is made in regions of 32 x 32 cells. A region reads the climate, the coarse step of the
 * terrain model and the drainage network, never the finished ground, a road or another region, so it is the same whatever
 * was asked for before. It is then kept with the world ({@link SettlementStore}) and read from there, so that a town at
 * a threshold neither comes nor goes when the player changes the graphics card. The same holds for where each settlement
 * stands.
 *
 * <p><b>Listed and standing.</b> The list ({@link #in}) says where settlements are meant to be, and roads join these
 * places. Where one stands ({@link #near}, {@link #onGround}) is decided once the ground of its area is made: at the best
 * site near by ({@link SiteSearch}), with no more houses than that ground carries, or nowhere when there is none (open
 * sea, a mountain face). Each keeps to its own side of the half-way line to every neighbour in the list, so two never
 * meet and no answer depends on which was asked for first.
 *
 * <p><b>Who may wait.</b> Making a region waits for the terrain models. The game's main thread, the render thread and the
 * thread of the models itself never wait here: they get what is known so far ({@link #missed} tells them that something
 * was left out), and so does everybody through {@link #known} and {@link #peek}.
 *
 * <p><b>Planet worlds.</b> Candidate cells repeat with the planet's circumference, so the same settlements appear on
 * both sides of the east-west seam; {@link Placed#shiftX} says where a settlement stands in the caller's frame.
 */
public final class SettlementIndex {
    /** Largest settlement (buildings) of a new world, reached at the best sites only. In play they grow without a limit. */
    public static final int MAX_BUILDINGS = 100;
    /** Largest place that lives from its fields alone. */
    private static final int MAX_VILLAGE = 45;

    /**
     * One settlement as placement decides it.
     *
     * @param id          stable id (from its candidate cell)
     * @param x           block x of the nominal centre (canonical frame on planets)
     * @param z           block z of the nominal centre
     * @param livelihood  what its people mainly live from
     * @param kind        why it was founded there
     * @param waterX      block x of the water it was founded by (a point of the bank, the shore or the river's mouth); the
     *                    centre itself where there is none, and as long as only the listed place is known
     * @param waterZ      block z of it
     * @param buildings   number of buildings (3..100) before the site's water is known; where it stands, at most as many
     *                    as the ground carries
     * @param suitability how well the place suits its livelihood, 0..1
     * @param coreRadius  radius (blocks) of the built-up village
     * @param radius      radius (blocks) of the whole footprint, farmland included (about sqrt(5) x the core:
     *                    80 % farmland, 20 % village)
     * @param seed        seed of everything about this settlement
     * @param guessX      block x where maps show it as long as it is not known where it stands ({@link #about})
     * @param guessZ      block z of it
     * @param world       the world it was found in ({@link Home#world}), which is in no file: once that one is closed,
     *                    nothing is planned from this settlement any more
     */
    public record Settlement(long id, int x, int z, Livelihood livelihood, SiteKind kind, int waterX, int waterZ, int buildings, float suitability, int coreRadius, int radius,
                             long seed, int guessX, int guessZ, int world) {
        /** Whether its world is the one that is open. */
        boolean current() {
            return world == Home.now().world();
        }
    }

    /** A settlement in a caller's frame: it stands at {@code (s.x + shiftX, s.z)}. */
    public record Placed(Settlement s, int shiftX) {
        public int x() {
            return s.x + shiftX;
        }
    }

    private record Cand(int x, int z, Livelihood by, SiteKind kind, int wx, int wz, int n, float suit, int core, int radius, long seed, long priority, int gx, int gz) {
        /** One that maps show at its listed place. */
        Cand(int x, int z, Livelihood by, SiteKind kind, int n, float suit, int core, long seed, long priority) {
            this(x, z, by, kind, x, z, n, suit, core, footprint(core), seed, priority, x, z);
        }

        boolean sea() {
            return by.bySea();
        }

        boolean town() {
            return kind != SiteKind.LAND;
        }

        /** The same settlement where it stands. */
        Cand at(int x, int z, SiteKind kind, int wx, int wz) {
            return new Cand(x, z, by, kind, wx, wz, n, suit, core, radius, seed, priority, gx, gz);
        }

        /** The same settlement, shown at (x, z) on maps. */
        Cand shown(int x, int z) {
            return new Cand(this.x, this.z, by, kind, wx, wz, n, suit, core, radius, seed, priority, x, z);
        }

        Cand of(int buildings) {
            int c = coreRadius(buildings);
            return new Cand(x, z, by, kind, wx, wz, buildings, suit, c, footprint(c), seed, priority, gx, gz);
        }
    }

    private static final Cand NONE = new Cand(0, 0, Livelihood.FARMING, SiteKind.LAND, 0, 0, 0, 0, Long.MIN_VALUE);
    /** Candidate cells of a region of the list, each way. */
    private static final int RC = 2 * SiteSurvey.N;

    /** A region of the list: its candidates and, as far as it is decided, where they stand (null: not decided yet). */
    private static final class Region {
        final Cand[] cands = new Cand[RC * RC];
        final java.util.concurrent.atomic.AtomicReferenceArray<Cand> standing = new java.util.concurrent.atomic.AtomicReferenceArray<>(RC * RC);
    }

    private static final ConcurrentHashMap<Long, Region> REGIONS = WorldCaches.kept(new ConcurrentHashMap<>());
    private record Key(Home world, long region) {
    }

    /** A region being made, and whether it is made ahead of time ({@link LocalTerrainProvider.Behind}). */
    private record Making(Shared<Region> region, boolean early) {
    }

    /** Regions being made: who comes second waits for the first. */
    private static final ConcurrentHashMap<Key, Making> MAKING = new ConcurrentHashMap<>();
    /** Regions looked for in the world's folder in vain. */
    private static final ConcurrentHashMap<Long, Boolean> ABSENT = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Boolean> KEPT = WorldCaches.kept(new ConcurrentHashMap<>());
    /** The game's main thread while a world is open. */
    private static volatile Thread main;
    private static final ThreadLocal<boolean[]> MISSED = ThreadLocal.withInitial(() -> new boolean[1]);
    /** Scale and rarity used when no world is loaded (tools). */
    private static volatile int toolScale = 0;
    private static volatile double toolRarity = -1;
    private static volatile long toolSeed = 0;

    static {
        WorldCaches.also(SettlementIndex.class, "REGIONS", SettlementIndex::forget);
    }

    private SettlementIndex() {
    }

    // ------------------------------------------------------------------ settings

    /** Not in a world of 1 block = 1 metre: nobody has looked at a village there yet. */
    public static boolean enabled() {
        return scale() != WorldScaleManager.METRE && TerrainDiffusionConfig.readBoolean("worldgen.villages", true);
    }

    public static double rarity() {
        if (toolRarity > 0) return toolRarity;
        double r = TerrainDiffusionConfig.readDouble("worldgen.village_rarity", 1.0);
        return Double.isFinite(r) && r >= 0.05 ? Math.min(r, 20.0) : 1.0;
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
        Home.next(Home.now().dir(), Long.MIN_VALUE);
        clear();
    }

    /** The terrain goes over to another world: what was worked out before is that of another one, and so is what still comes. */
    private static void forget() {
        Home.next(Home.now().dir(), Long.MIN_VALUE);
        clear();
    }

    public static void clear() {
        REGIONS.clear();
        ABSENT.clear();
        KEPT.clear();
        TURNS.clear();
        SiteClimate.clear();
        SettlementPlanner.clearCache();
        RoadNetwork.clear();
        RoadTile.clear();
        RoadBook.clear();
        Terrain.clear();
        SettlementVeto.clear();
        CoastLights.clear();
        Monasteries.clear();
        Castles.clear();
        LightStand.clear();
        MonasteryStand.clear();
        CastleStand.clear();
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

    /** Another world, or other settings: everything is forgotten. The number is also what the kept list is known by. */
    static void checkStamp() {
        long s = (toolScale > 0 ? toolSeed * 31 + toolScale : LocalTerrainProvider.landStamp())
                ^ Double.doubleToLongBits(rarity()) * 7;
        if (s == Home.now().stamp()) return;
        synchronized (SettlementIndex.class) {
            if (s == Home.now().stamp()) return;
            Home.next(Home.now().dir(), s);
            clear();
        }
    }

    /**
     * Which of the worlds opened in this game it is, counted up also when settings change. What was found in one of them is
     * not to be used in the next, though both may be the same world.
     */
    public static int opened() {
        checkStamp();
        return Home.now().world();
    }

    // ------------------------------------------------------------------ candidates

    static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    /** Candidate cells around the planet (0 when the world is not a planet). */
    private static int periodCells() {
        if (toolScale > 0 || !WorldPlanet.active()) return 0;
        return (int) (WorldPlanet.periodBlocks() / cellBlocks());
    }

    static int wrapCell(int cx) {
        int p = periodCells();
        return p > 0 ? Math.floorMod(cx + p / 2, p) - p / 2 : cx;
    }

    // ------------------------------------------------------------------ regions

    /** A world is opened: its list is kept in {@code folder} (null: nowhere), and {@code mainThread} never waits. */
    public static void open(java.nio.file.Path folder, Thread mainThread) {
        RoadBook.finish();
        SettlementStore.open(folder);
        clear();
        main = mainThread;
    }

    /** The world is closed: what was decided and not written yet is written. */
    public static void close() {
        RoadBook.finish();
        SettlementStore.open(null);
        main = null;
    }

    static boolean mayWait() {
        Thread t = Thread.currentThread();
        if (t == main || t.getName().equals("Render thread")) return false;
        if (!LocalTerrainProvider.onInferenceThread()) return true;
        // the list is made from what this thread makes: it would wait for itself
        if (!warned) LoggerFactory.getLogger(SettlementIndex.class).error("The thread of the terrain models asked for settlements", new IllegalStateException());
        warned = true;
        return false;
    }

    /** Notes that something was left out ({@link #missed}). */
    static void miss() {
        MISSED.get()[0] = true;
    }

    /** The settlement as the list has it, for one that {@link #near} or {@link #onGround} gave. */
    static Placed listed(Placed p) {
        Home h = Home.now();
        int cx = (int) (p.s.id >> 32), cz = (int) p.s.id;
        Cand c = cand(cx, cz);
        return c == NONE ? null : new Placed(toSettlement(cx, cz, c, h), p.shiftX);
    }

    static void write(java.io.DataOutputStream out, Placed p) throws java.io.IOException {
        Settlement s = p.s;
        out.writeLong(s.id);
        for (int v : new int[]{s.x, s.z, s.livelihood.ordinal(), s.kind.ordinal(), s.waterX, s.waterZ, s.buildings, s.coreRadius, s.radius, p.shiftX, s.guessX, s.guessZ}) out.writeInt(v);
        out.writeFloat(s.suitability);
        out.writeLong(s.seed);
    }

    /** What {@link #write} has written, for world {@code h}. */
    static Placed placed(java.io.DataInputStream in, Home h) throws java.io.IOException {
        long id = in.readLong();
        int[] v = new int[12];
        for (int a = 0; a < v.length; a++) v[a] = in.readInt();
        return new Placed(new Settlement(id, v[0], v[1], Livelihood.values()[v[2]], SiteKind.values()[v[3]], v[4], v[5], v[6], in.readFloat(), v[7], v[8], in.readLong(), v[10], v[11], h.world()), v[9]);
    }

    /** Whether something was left out of what this thread was told since the last call, because it may not wait. */
    public static boolean missed() {
        boolean[] m = MISSED.get();
        boolean r = m[0] | LocalTerrainProvider.refused();
        m[0] = false;
        return r;
    }

    /**
     * The region holding wrapped cell (cx, cz): from memory, from the world's folder, or made now; null for who may not
     * wait, and when the terrain models failed (it is tried again the next time then, and nothing is kept).
     */
    private static Region region(int cx, int cz, boolean wait) {
        int rx = Math.floorDiv(cx, RC), rz = Math.floorDiv(cz, RC);
        long k = key(rx, rz);
        Home h = Home.now();
        Region r = REGIONS.get(k);
        if (r != null) return r;
        if (!ABSENT.containsKey(k)) {
            r = SettlementStore.load('r', rx, rz, h, SettlementIndex::read);
            if (r != null) return h.put(REGIONS, k, r);
            h.put(ABSENT, k, true);
        }
        if (!wait || !mayWait()) {
            MISSED.get()[0] = true;
            return null;
        }
        // making a region asks for no other one, so nobody can wait here for somebody who waits for him
        Key mk = new Key(h, k);
        Making mine = new Making(new Shared<>(), LocalTerrainProvider.Behind.isCurrent()), other = MAKING.putIfAbsent(mk, mine);
        if (other != null) {
            if (other.early) LocalTerrainProvider.Behind.hurry();
            r = other.region.join();
            // (work ahead of time, and what a chunk needs that is not begun, ends when the world is closed; who still needs the
            // region, for a chunk that is finished and saved, makes it himself then)
            if (r == null && (other.early || other.region.again()) && h.still()) return region(cx, cz, true);
            if (r == null) MISSED.get()[0] = true;
            return r;
        }
        r = null;
        try {
            r = REGIONS.get(k);   // (another thread may have finished between the two looks)
            if (r == null) {
                Region made = make(rx, rz);
                if (h.still()) {
                    r = h.put(REGIONS, k, made);
                    save(rx, rz, r, h);
                } else MISSED.get()[0] = true;   // (part of it may be of the world that was opened meanwhile)
            }
        } catch (java.util.concurrent.CancellationException e) {
            MISSED.get()[0] = true;   // the world was closed
        } catch (Exception e) {
            if (!warned && !LocalTerrainProvider.letGo()) {
                LoggerFactory.getLogger(SettlementIndex.class).warn("No settlements in region {}, {}", rx, rz, e);
                warned = true;
            }
            MISSED.get()[0] = true;
        } finally {
            MAKING.remove(mk, mine);
            mine.region.done(r, r == null);
        }
        return r;
    }

    private static volatile boolean warned;

    private static Region empty() {
        Region r = new Region();
        java.util.Arrays.fill(r.cands, NONE);
        return r;
    }

    private static Region make(int rx, int rz) throws Exception {
        Region r = empty();
        final int N = SiteSurvey.N, C = cellBlocks();
        if (toolScale == 0 && WorldPlanet.active() && beyondPole(Math.min(Math.abs(rz), Math.abs(rz + 1)) * RC * C)) return r;
        SiteSurvey land = SiteSurvey.of(rz * N, rx * N, HINTERLAND);
        if (SiteClimate.at((rx + 0.5) * RC * C, (rz + 0.5) * RC * C, coarseBlocks()) == null) throw new IllegalStateException("no climate");
        final int H = HINTERLAND, M = N + 2 * H;
        Cand[] towns = new Cand[M * M];
        for (int i = 0; i < M; i++)
            for (int j = 0; j < M; j++) towns[i * M + j] = town(land, rz * N - H + i, rx * N - H + j);
        for (int i = H; i < H + N; i++)
            for (int j = H; j < H + N; j++) {
                Cand t = towns[i * M + j];
                if (t == NONE) continue;
                t = farmed(resized(t, towns, M, i, j));
                r.cands[Math.floorMod(Math.floorDiv(t.z, C), RC) * RC + Math.floorMod(Math.floorDiv(t.x, C), RC)] = t;
            }
        for (int i = 0; i < RC; i++)
            for (int j = 0; j < RC; j++)
                if (r.cands[i * RC + j] == NONE) r.cands[i * RC + j] = village(land, rx * RC + j, rz * RC + i);
        for (int k = 0; k < RC * RC; k++) if (r.cands[k] != NONE) r.cands[k] = shown(land, r.cands[k]);
        return r;
    }

    private static void save(int rx, int rz, Region r, Home h) {
        SettlementStore.save('r', rx, rz, h, out -> {
            for (Cand c : r.cands) write(out, c);
            for (int k = 0; k < RC * RC; k++) {
                Cand c = r.standing.get(k);
                out.writeByte(c == null ? 0 : c == NONE ? 1 : 2);
                if (c != null && c != NONE) {
                    out.writeInt(c.x);
                    out.writeInt(c.z);
                    out.writeShort(c.n);
                    out.writeByte(c.kind.ordinal());
                    out.writeInt(c.wx);
                    out.writeInt(c.wz);
                }
            }
        });
    }

    private static void write(java.io.DataOutputStream out, Cand c) throws java.io.IOException {
        out.writeByte(c == NONE ? -1 : c.by.ordinal());
        if (c == NONE) return;
        out.writeByte(c.kind.ordinal());
        out.writeInt(c.x);
        out.writeInt(c.z);
        out.writeShort(c.n);
        out.writeFloat(c.suit);
        out.writeLong(c.seed);
        out.writeLong(c.priority);
        out.writeInt(c.gx);
        out.writeInt(c.gz);
    }

    private static Region read(java.io.DataInputStream in) throws java.io.IOException {
        Region r = new Region();
        for (int k = 0; k < RC * RC; k++) {
            int by = in.readByte();
            if (by < 0) {
                r.cands[k] = NONE;
                continue;
            }
            SiteKind kind = SiteKind.values()[in.readByte()];
            int x = in.readInt(), z = in.readInt(), n = in.readShort(), core = coreRadius(n);
            r.cands[k] = new Cand(x, z, Livelihood.values()[by], kind, n, in.readFloat(), core, in.readLong(), in.readLong()).shown(in.readInt(), in.readInt());
        }
        for (int k = 0; k < RC * RC; k++) {
            int is = in.readByte();
            if (is == 1) r.standing.set(k, NONE);
            if (is != 2) continue;
            int x = in.readInt(), z = in.readInt(), n = in.readShort();
            r.standing.set(k, r.cands[k].at(x, z, SiteKind.values()[in.readByte()], in.readInt(), in.readInt()).of(n));
        }
        return r;
    }

    /**
     * Whether a settlement of a region as it is kept, or its land, may lie in a box: where it stands, else wherever it may come
     * to stand. A plan may move its middle by {@link PlanSite#SITE_SEARCH} blocks each way and let the place grow as much.
     */
    static boolean kept(java.io.DataInputStream in, int rx, int rz, SavedThings.Box b) throws java.io.IOException {
        Region r = read(in);
        for (int k = 0; k < RC * RC; k++) {
            Cand c = r.cands[k], s = r.standing.get(k);
            if (c == NONE || s == NONE) continue;
            int more = PlanSite.SITE_SEARCH, land = footprint((s == null ? c : s).core + more) + (int) Math.ceil(more * Math.sqrt(2));
            if (s != null) {
                if (b.near(s.x, s.z, land) || b.near(s.wx, s.wz, more)) return true;
                continue;
            }
            double[] q = range(rx * RC + k % RC, rz * RC + k / RC, c);
            if (b.near(q[0], q[1], q[2], q[3], land)) return true;
        }
        return false;
    }

    /** Blocks once round the planet, 0 when the world is none. */
    static int period() {
        return periodCells() * cellBlocks();
    }

    /** Blocks along a side of a region of the lists. */
    static int regionBlocks() {
        return RC * cellBlocks();
    }

    static int footprint(int core) {
        return (int) Math.round(core * Math.sqrt(5.0));
    }

    /** The candidate of wrapped cell (cx, cz), in that cell's own frame; NONE when there is none (or none is known). */
    private static Cand cand(int cx, int cz) {
        return cand(cx, cz, true);
    }

    private static Cand cand(int cx, int cz, boolean wait) {
        Region r = region(cx, cz, wait);
        return r == null ? NONE : r.cands[Math.floorMod(cz, RC) * RC + Math.floorMod(cx, RC)];
    }

    // ------------------------------------------------------------------ what a cell holds

    static boolean beyondPole(int z) {
        return toolScale == 0 && WorldPlanet.active() && Math.abs(z) > WorldPlanet.poleBlocks() - 4L * cellBlocks();
    }

    /** How much sparser towns and harbours are than at scale 8 and rarity 1, per area. */
    static double thinned() {
        double km = goodSpacing() * 3.84 / cellBlocks(), r = COAST_SPACING_KM / km;
        return r * r;
    }

    /**
     * The town of a coarse cell, or NONE. Its chance is {@code worth^1.5 * sqrt(living)}, with the worth of its place
     * ({@link SiteSurvey#site}) and what the land and the sea round it feed (0..1). Its size follows both as well:
     * from a dozen houses to {@value #MAX_BUILDINGS} where a place with several reasons lies in rich country.
     */
    private static Cand town(SiteSurvey land, int ci, int cj) {
        SiteSurvey.Site site = land.site(ci, cj);
        if (site.worth() <= 0f) return NONE;
        final int cb = coarseBlocks(), C = cellBlocks();
        int wj = wrapCell(2 * cj) >> 1;   // (the same on both sides of a planet's seam)
        long h = mix(worldSeed() ^ 0x70E4A5EEL, wj, ci);
        double u = unit(mix(h, 3, 4));
        if (u >= Math.pow(site.worth(), 1.5)) return NONE;
        int x = (int) Math.floor((cj + 0.5 + 0.12 * (unit(mix(h, 1, 1)) - 0.5)) * cb), z = (int) Math.floor((ci + 0.5 + 0.12 * (unit(mix(h, 1, 2)) - 0.5)) * cb);
        boolean sea = site.kind() == SiteKind.HARBOUR || site.kind() == SiteKind.RIVER_MOUTH;
        if (sea) {   // on the coast, in the candidate cell where it lies deepest in the land
            int[] at = null;
            for (int q = 0, from = (int) (unit(mix(h, 1, 3)) * 4); q < 4 && at == null; q++) {
                int c = (from + q) & 3;
                at = HarbourSites.coast(land, 2 * cj + (c & 1), 2 * ci + (c >> 1));
            }
            if (at == null) return NONE;
            x = at[0];
            z = at[1];
        }
        if (beyondPole(z)) return NONE;
        float[] clim = SiteClimate.lower(x + 0.5, z + 0.5, cb, cb / 2);
        if (clim == null) return NONE;
        float fields = SiteClimate.riverside(clim, site.flow()), grass = SiteClimate.herding(clim);
        float living = Math.max(fields, 0.8f * grass);
        if (sea) living = Math.max(living, 0.7f * Math.min(1f, 13f * SiteClimate.harbourDensity(clim)));
        if (living < 0.05f || u >= Math.pow(site.worth(), 1.5) * Math.sqrt(Math.min(1f, living / 0.7f)) * thinned()) return NONE;
        // the country that brings its goods to market: the mean over 15 km round it
        float round = 0f;
        for (int q = 0; q < 8; q++)
            round += SiteClimate.suitability(SiteClimate.at(x + 2.0 * cb * Math.cos(q * Math.PI / 4), z + 2.0 * cb * Math.sin(q * Math.PI / 4), cb)) / 8f;
        double rank = site.worth() * (0.35 + 0.65 * Math.min(1, (0.5 * living + 0.5 * round) / 0.7));
        // squared, so that sizes fall off with their rank much as those of real towns do (Zipf's law): many small ones,
        // and the largest size at one place in some ten thousand km2 of good land
        double r = Math.min(1, rank * (0.6 + 0.6 * unit(mix(h, 5, 6))) / 0.8);
        int n = (int) Math.round(TOWN * Math.pow(MAX_BUILDINGS / TOWN, r * r));
        Livelihood by = sea ? SiteClimate.grainByTheSea(clim) ? Livelihood.HARBOUR : Livelihood.FISHING
                : fields >= grass || fields >= 0.2f ? Livelihood.FARMING : Livelihood.HERDING;
        int core = coreRadius(n);
        return new Cand(x, z, by, site.kind(), n, living, core, mix(h, 7, 8), ((long) n << 40) + (mix(h, 9, 10) >>> 24) + (1L << 50));
    }

    /** Houses of the smallest towns. */
    private static final double TOWN = 8;
    /** How far (coarse cells, 61 km) the country of a town of {@value #MAX_BUILDINGS} houses reaches at scale 8. */
    private static final int HINTERLAND = 8;

    /**
     * A town with the houses its country feeds. A town of n houses needs a country without a larger one of {@code
     * HINTERLAND * sqrt(n / MAX_BUILDINGS)} cells round it, so near a large town there are small ones only, and the
     * largest stand far apart. That is what makes the sizes of real towns fall off with their rank.
     */
    private static Cand resized(Cand t, Cand[] towns, int M, int i, int j) {
        double most = t.n, full = HINTERLAND * (double) coarseBlocks() * Math.min(1, 1 / Math.sqrt(thinned()));
        for (int a = i - HINTERLAND; a <= i + HINTERLAND; a++)
            for (int b = j - HINTERLAND; b <= j + HINTERLAND; b++) {
                Cand o = towns[a * M + b];
                if (o == NONE || o.priority <= t.priority) continue;
                double d = Math.hypot(o.x - t.x, o.z - t.z) / full;
                most = Math.min(most, MAX_BUILDINGS * d * d);
            }
        int n = (int) Math.round(Math.max(Math.min(t.n, TOWN * (0.6 + 0.9 * unit(mix(t.seed, 17, 18)))), most));
        return n >= t.n ? t : with(t, n);
    }

    private static Cand with(Cand t, int n) {
        int core = coreRadius(n);
        return new Cand(t.x, t.z, t.by, t.kind, n, t.suit, core, t.seed, t.priority + ((long) (n - t.n) << 40));
    }

    /**
     * A place in good farmland has at least the houses its own fields feed, like the villages round it, however near a
     * larger town is: that takes its trade and not its land. A harbour has fields on one side only.
     */
    private static Cand farmed(Cand t) {
        boolean port = t.by == Livelihood.HARBOUR;
        if (!port && t.by != Livelihood.FARMING || t.n >= MAX_VILLAGE) return t;
        float suit = SiteClimate.suitabilityAt(t.x + 0.5, t.z + 0.5, coarseBlocks(), coarseBlocks() / 2), plain = plain(suit);
        int n = Math.round(plain * size(6, 3.0 + fed(suit) * (port ? 0.5 : 1), unit(mix(t.seed, 19, 20))));
        return n > t.n ? with(t, n) : t;
    }

    /** The village of a cell that holds no town: by farming, by herding or by the sea, or NONE. */
    private static Cand village(SiteSurvey land, int cx, int cz) {
        int C = cellBlocks();
        long h = mix(worldSeed() ^ 0x5E771E5L, cx, cz);
        double jx = unit(h), jz = unit(mix(h, 1, 2));
        int x = (int) Math.floor((cx + jx) * C), z = (int) Math.floor((cz + jz) * C);
        if (beyondPole(z)) return NONE;
        float suit = SiteClimate.suitabilityAt(x + 0.5, z + 0.5, coarseBlocks(), C / 2);
        if (suit < 0.05f || unit(mix(h, 3, 4)) >= accept(suit, C)) return coldCand(land, cx, cz, x, z, h, C);
        int n = size(3 + (int) Math.round(3 * plain(suit)), 3.0 + fed(suit), unit(mix(h, 5, 6)));
        int core = coreRadius(n);
        return new Cand(x, z, Livelihood.FARMING, SiteKind.LAND, n, suit, core, mix(h, 7, 8), ((long) n << 40) | (mix(h, 9, 10) >>> 24));
    }

    /**
     * How far (blocks) people walk to their fields, and blocks of tilled land to a household. Ours, and for the sizes of
     * the list only: the land a village lays out ({@link Land}) has pasture and meadows as well.
     */
    private static final double WALK = 300, FIELDS = 4200;
    /** Share of the land within that walk that is tilled on poor ground, and how much more on good ground; ours. */
    private static final double TILLED = 0.134, TILLED_MORE = 0.35;

    /** 0 where good soil lies in patches, 1 where it lies all round the village. */
    private static float plain(float suit) {
        return SiteClimate.smooth(suit, 0.3f, 0.65f);
    }

    /** Houses that live from the fields within a walk of the village, in the mean. */
    private static double fed(float suit) {
        return Math.PI * WALK * WALK * (TILLED + TILLED_MORE * plain(suit)) * suit / FIELDS;
    }

    /** A size from {@code least} up, exponential with this mean above it, without a heap at the largest: u is 0..1. */
    private static int size(int least, double mean, double u) {
        double all = 1 - Math.exp(-(MAX_VILLAGE + 1 - least) / mean);
        return Math.min(MAX_VILLAGE, least + (int) Math.floor(-mean * Math.log(1 - u * all)));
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
    /** Share of the listed places by the sea that find a landing place. */
    private static final double COAST_LANDS = 0.95;

    /** The candidate of a cell that is no farming village: herding or by the sea, or NONE. */
    private static Cand coldCand(SiteSurvey land, int cx, int cz, int x, int z, long h, int C) {
        int cb = coarseBlocks();
        float herd = SiteClimate.herdingAt(x + 0.5, z + 0.5, cb, C / 2);
        if (herd >= 0.05f && unit(mix(h, 11, 12)) < accept(herd, C))
            return coldCand(x, z, Livelihood.HERDING, herd, 2 + 3 * herd / SiteClimate.HERDING_BEST, h, 1L << 48);
        float[] clim = SiteClimate.at((cx + 0.5) * C, (cz + 0.5) * C, cb);
        float sea = SiteClimate.harbourDensity(clim) * 12f;   // 1 on the best coasts
        if (sea <= 0.01f) return NONE;
        // wanted in this cell, thinned like the land with the scale and the rarity
        double want = sea / 12.0 * COAST_KM * COAST_SPACING_KM / (goodSpacing() * 3.84 / C) / COAST_LANDS;
        if (unit(mix(h, 13, 14)) >= want) return NONE;
        int[] at = HarbourSites.coast(land, cx, cz);
        if (at == null) return NONE;
        boolean grain = SiteClimate.grainByTheSea(clim);
        return coldCand(at[0], at[1], grain ? Livelihood.HARBOUR : Livelihood.FISHING, sea, 3 + 5 * sea, h, grain ? 0 : 1L << 49);
    }

    /** Hamlets of 3 houses and more, exponential with the given mean above that, {@code rank} below the farming villages. */
    private static Cand coldCand(int x, int z, Livelihood by, float suit, double mean, long h, long rank) {
        int n = size(3, mean, unit(mix(h, 15, 16)));
        int core = coreRadius(n);
        return new Cand(x, z, by, SiteKind.LAND, n, suit, core, mix(h, 7, 8),
                ((long) n << 40) + (mix(h, 9, 10) >>> 24) - rank);
    }

    /** Whether the candidate of wrapped cell (cx, cz) survives the minimum distances to its neighbours. */
    private static boolean kept(int cx, int cz) {
        return kept(cx, cz, true);
    }

    private static boolean kept(int cx, int cz, boolean wait) {
        long k = key(cx, cz);
        Home h = Home.now();
        Boolean b = KEPT.get(k);
        if (b != null) return b;
        Cand c = cand(cx, cz, wait);
        if (c == NONE) return false;
        int C = cellBlocks();
        int reach = (int) Math.ceil((c.radius + maxRadius()) * 1.55 / C) + 1;
        boolean keep = true, all = true;
        for (int dz = -reach; dz <= reach && keep; dz++)
            for (int dx = -reach; dx <= reach && keep; dx++) {
                if (dx == 0 && dz == 0) continue;
                int ox = cx + dx, oz = cz + dz, wx = wrapCell(ox);
                Region r = region(wx, oz, wait);
                if (r == null) {
                    all = false;
                    continue;
                }
                Cand o = r.cands[Math.floorMod(oz, RC) * RC + Math.floorMod(wx, RC)];
                if (o == NONE || o.priority <= c.priority) continue;
                double px = o.x + (long) (ox - wx) * C, pz = o.z;
                double d = Math.hypot(px - c.x, pz - c.z);
                long a = Math.min(c.seed, o.seed), bb = Math.max(c.seed, o.seed);
                double f = 1.05 + 0.5 * unit(mix(a, bb, 11));
                if (d < f * (c.radius + o.radius)) keep = false;
            }
        if (!all && keep) return true;   // as far as is known: not to be remembered
        if (KEPT.size() > 200_000) KEPT.clear();
        h.put(KEPT, k, keep);
        return keep;
    }

    // ------------------------------------------------------------------ where they stand

    /**
     * How far (blocks, each way) from its listed position a village may stand; a place by the sea, from the middle of its
     * cell. A town may stand anywhere in its coarse cell, {@link #townReach}.
     */
    public static int reach() {
        return cellBlocks() / 2;
    }

    public static int townReach() {
        return coarseBlocks() / 2;
    }

    /** The largest {@link #reach(Settlement)} of any settlement. */
    public static int maxReach() {
        return Math.max(townReach(), cellBlocks() + HarbourSites.REACH * 8 * scale());
    }

    /**
     * How far at most (blocks, each way) from its listed position a settlement of the list may stand. Only for one of the
     * list: what a settlement was founded by may turn out otherwise where it stands.
     */
    public static int reach(Settlement s) {
        return s.livelihood.bySea() ? cellBlocks() + HarbourSites.REACH * 8 * scale() : s.kind != SiteKind.LAND ? townReach() : reach();
    }

    /** A circle, in blocks. */
    public record About(int x, int z, int radius) {
    }

    /**
     * Where a map shows a settlement of the list while {@link #peek} does not know yet where it stands, and how far from
     * there it may turn out to stand at most. In the list's own frame, like the settlement.
     */
    public static About about(Settlement s) {
        int cx = (int) (s.id >> 32), cz = (int) s.id;
        double[] q = range(cx, cz, s.x, s.z, s.livelihood.bySea(), s.kind);
        return new About(s.guessX, s.guessZ, (int) Math.ceil(Math.hypot(Math.max(s.guessX - q[0], q[2] - s.guessX), Math.max(s.guessZ - q[1], q[3] - s.guessZ))));
    }

    /**
     * A candidate with the point where maps show it as long as it is not known where it stands. The list has a town in the
     * middle of its coarse cell and a port on one of a few points of its own, which would stand in rows and columns on a
     * map. So a town inland gets a point anywhere in its cell, the lowest of three (of more, the lowest would always lie
     * on the same edge: the ground is known by coarse cells only), and a place by the sea a point of the coast of its own.
     * A village stays where it is listed, or goes to the nearest of a few points on land where that lies in the sea.
     */
    private static Cand shown(SiteSurvey land, Cand c) {
        final int C = cellBlocks(), cb = coarseBlocks(), cx = Math.floorDiv(c.x, C), cz = Math.floorDiv(c.z, C);
        double[] q = range(cx, cz, c);
        double x = c.x, z = c.z;
        if (c.sea()) {
            int[] at = HarbourSites.coast(land, cx, cz, mix(c.seed, 21, 22));
            if (at == null) return c;
            x = at[0];
            z = at[1];
        } else if (c.town()) {
            float best = Float.MAX_VALUE;
            for (int k = 0; k < 3; k++) {
                double px = q[0] + unit(mix(c.seed, 21, k)) * (q[2] - q[0]), pz = q[1] + unit(mix(c.seed, 22, k)) * (q[3] - q[1]);
                float e = land.elevation(pz / cb, px / cb);
                if (e <= 0f) e = 1e6f - e;   // the sea only where there is nothing else
                if (e >= best) continue;
                best = e;
                x = px;
                z = pz;
            }
        } else if (land.elevation(z / cb, x / cb) <= 0f) {
            double best = Double.MAX_VALUE;
            for (int k = 0; k < 16; k++) {
                double px = q[0] + unit(mix(c.seed, 21, k)) * (q[2] - q[0]), pz = q[1] + unit(mix(c.seed, 22, k)) * (q[3] - q[1]), d = Math.hypot(px - c.x, pz - c.z);
                if (d >= best || land.elevation(pz / cb, px / cb) <= 0f) continue;
                best = d;
                x = px;
                z = pz;
            }
        }
        return c.shown((int) Math.floor(Math.max(q[0], Math.min(q[2] - 1, x))), (int) Math.floor(Math.max(q[1], Math.min(q[3] - 1, z))));
    }

    /**
     * Where the middle of a listed settlement may come to stand: {x0, z0, x1, z1}. By the sea that is its candidate cell
     * and a quarter of a cell round it (the landing places), and for a town at a river's mouth also the coarse cell with
     * the river as far as {@link #townReach}; elsewhere the reach round the listed position, within its coarse cell.
     */
    private static double[] range(int cx, int cz, int x, int z, boolean sea, SiteKind kind) {
        final int C = cellBlocks(), cb = coarseBlocks(), X = Math.floorDiv(x, cb) * cb, Z = Math.floorDiv(z, cb) * cb;
        final double r = sea || kind != SiteKind.LAND ? townReach() : reach(), b = HarbourSites.REACH * 8.0 * scale();
        double[] q = {Math.max(X, x - r), Math.max(Z, z - r), Math.min(X + cb, x + r), Math.min(Z + cb, z + r)};
        if (!sea) return q;
        double[] h = {cx * (double) C - b, cz * (double) C - b, (cx + 1.0) * C + b, (cz + 1.0) * C + b};
        return kind != SiteKind.RIVER_MOUTH ? h
                : new double[]{Math.min(q[0], h[0]), Math.min(q[1], h[1]), Math.max(q[2], h[2]), Math.max(q[3], h[3])};
    }

    private static double[] range(int cx, int cz, Cand c) {
        return range(cx, cz, c.x, c.z, c.sea(), c.kind);
    }

    /** Blocks from (x, z) to the nearest place where the settlement of wrapped cell (cx, cz) may stand, seen {@code shift} blocks farther east. */
    private static double toRange(int cx, int cz, Cand c, int shift, int x, int z) {
        double[] q = range(cx, cz, c);
        return Math.hypot(Math.max(0, Math.max(q[0] + shift - x, x - q[2] - shift)), Math.max(0, Math.max(q[1] - z, z - q[3])));
    }

    /** Blocks from (x, z) to the outermost field of a listed settlement, wherever within its range that comes to stand. */
    static double toFields(Placed p, int x, int z) {
        double[] q = range((int) (p.s.id >> 32), (int) p.s.id, p.s.x, p.s.z, p.s.livelihood.bySea(), p.s.kind);
        return Math.hypot(Math.max(0, Math.max(q[0] + p.shiftX - x, x - q[2] - p.shiftX)), Math.max(0, Math.max(q[1] - z, z - q[3]))) - p.s.radius;
    }

    private static int reachOf(Cand c) {
        return c.sea() ? cellBlocks() / 2 + HarbourSites.REACH * 8 * scale() : c.town() ? townReach() : reach();
    }

    /**
     * The settlement of wrapped cell (cx, cz), which must be {@link #kept}, where it stands and with the houses its
     * ground carries; NONE when it finds no place.
     */
    private static Cand standing(int cx, int cz) {
        Home h = Home.now();
        Region r = region(cx, cz, true);
        int at = Math.floorMod(cz, RC) * RC + Math.floorMod(cx, RC);
        if (r == null) return NONE;
        Cand s = r.standing.get(at);
        if (s != null) return s;
        if (!mayWait()) {
            MISSED.get()[0] = true;
            return NONE;
        }
        // (a search asks for no other settlement's place, so nobody can wait here for somebody who waits for him)
        Turn turn = TURNS.computeIfAbsent(key(cx, cz), k -> new Turn());
        turn.take();
        try {
            s = r.standing.get(at);
            return s != null ? s : search(cx, cz, r, at, h);
        } finally {
            turn.leave();
        }
    }

    private static final ConcurrentHashMap<Long, Turn> TURNS = WorldCaches.kept(new ConcurrentHashMap<>());

    /**
     * What many threads ask for at once is worked out by the first of them. The others wait, and while they do, work
     * that was begun ahead of time no longer lets the tiles go first.
     */
    static final class Turn {
        private final java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();
        private volatile boolean early;

        void take() {
            boolean interrupted = false;
            while (true) try {
                if (lock.tryLock(20, java.util.concurrent.TimeUnit.MILLISECONDS)) break;
                if (early) LocalTerrainProvider.Behind.hurry();
            } catch (InterruptedException e) {
                interrupted = true;
            }
            if (interrupted) Thread.currentThread().interrupt();
            early = LocalTerrainProvider.Behind.isCurrent();
        }

        void leave() {
            early = false;
            lock.unlock();
        }
    }

    private static Cand search(int cx, int cz, Region r, int at, Home h) {
        Cand s, c = r.cands[at];
        boolean before = missed();
        SiteSearch.Area area = area(cx, cz, c);
        if (missed()) {   // a neighbour is not known, and it would stand on his land: not decided, asked again the next time
            MISSED.get()[0] = true;
            return NONE;
        }
        if (before) MISSED.get()[0] = true;
        double[] q = range(cx, cz, c);   // (near() looks for it nowhere else)
        area.line(q[0], 0, -1, 0, 0);
        area.line(0, q[1], 0, -1, 0);
        area.line(q[2], 0, 1, 0, 0);
        area.line(0, q[3], 0, 1, 0);
        float[] clim = SiteClimate.at(c.x + 0.5, c.z + 0.5, coarseBlocks());
        float hi = clim == null ? 1f : clim[4], mean = clim == null ? 10f : clim[1];
        SiteSearch.Site site = null;
        try {
            // each search reads the finished ground of the one coarse cell that holds the point
            if (!c.sea()) site = SiteSearch.best(new SiteSearch.Wish(c.x, c.z, reachOf(c), c.n, c.by, hi, mean, c.seed, area, c.kind));
            else {
                if (c.kind == SiteKind.RIVER_MOUTH) {   // on the shore beside the river's mouth
                    site = SiteSearch.best(new SiteSearch.Wish(c.x, c.z, townReach(), c.n, c.by, hi, mean, c.seed, area, c.kind));
                    if (site != null && site.kind() != SiteKind.RIVER_MOUTH) site = null;
                }
                java.util.Set<Long> cells = new java.util.HashSet<>();   // of the landing places, two at most
                if (site == null) for (HarbourSites.Landing l : HarbourSites.landings(cx, cz, c.core, c.seed, area)) {
                    long k = key(Math.floorDiv(l.x(), coarseBlocks()), Math.floorDiv(l.z(), coarseBlocks()));
                    if (cells.size() == 2 && !cells.contains(k)) continue;
                    cells.add(k);
                    // (the field the landing was found on has a point every 8 x scale blocks)
                    site = SiteSearch.best(new SiteSearch.Wish(l.x(), l.z(), 16 * scale(), c.n, c.by, hi, mean, c.seed, area, SiteKind.HARBOUR));
                    if (site != null) break;
                }
            }
        } catch (SiteSearch.NoGround e) {   // not decided: asked again the next time
            if (!warned && !LocalTerrainProvider.Behind.isCurrent() && !(e.getCause() instanceof LocalTerrainProvider.Unwanted)) {   // (that one was stopped by who asked)
                LoggerFactory.getLogger(SettlementIndex.class).warn("The site of a settlement is not known", e);
                warned = true;
            }
            MISSED.get()[0] = true;
            return NONE;
        }
        s = site == null ? NONE : c.of(site.buildings()).at(site.x(), site.z(), site.kind() == SiteKind.LAND && c.kind == SiteKind.MOUNTAIN_FOOT ? c.kind : site.kind(), site.waterX(), site.waterZ());
        if (!h.still()) {
            MISSED.get()[0] = true;
            return NONE;
        }
        if (!r.standing.compareAndSet(at, null, s)) return r.standing.get(at);
        save(Math.floorDiv(cx, RC), Math.floorDiv(cz, RC), r, h);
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
        double move = Math.sqrt(2.0) * (c.sea() ? reachOf(c) + C / 2 : reachOf(c));
        int reach = (int) Math.ceil((2 * move + c.radius + maxRadius()) / C) + 1;
        for (int dz = -reach; dz <= reach; dz++)
            for (int dx = -reach; dx <= reach; dx++) {
                if (dx == 0 && dz == 0) continue;
                int ox = cx + dx, oz = cz + dz, wx = wrapCell(ox);
                Cand o = cand(wx, oz);
                if (o == NONE) continue;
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
        Home h = Home.now();
        int C = cellBlocks();
        int r = (maxRadius() + reach + Math.max(C, maxReach())) / C + 1;
        int cx0 = Math.floorDiv(x, C), cz0 = Math.floorDiv(z, C);
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int ux = cx0 + dx, uz = cz0 + dz, wx = wrapCell(ux);
                Cand c = cand(wx, uz);
                if (c == NONE) continue;
                int shift = (ux - wx) * C;
                if (toRange(wx, uz, c, shift, x, z) > c.radius + reach || !kept(wx, uz)) continue;
                c = standing(wx, uz);
                if (c != NONE && Math.hypot(c.x + shift - x, c.z - z) <= c.radius + reach) out.add(new Placed(toSettlement(wx, uz, c, h), shift));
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
        Home h = Home.now();
        int cx = (int) (p.s.id >> 32), cz = (int) p.s.id;   // (see key)
        if (cand(cx, cz) == NONE || !kept(cx, cz)) return null;
        Cand c = standing(cx, cz);
        return c == NONE ? null : new Placed(toSettlement(cx, cz, c, h), p.shiftX);
    }

    /**
     * What is known so far of where a listed settlement stands: not decided yet, or {@code place} as {@link #onGround}
     * gives it (null: there is no place for it).
     */
    public record Standing(boolean decided, Placed place) {
    }

    /** The settlement of the list with this id as far as it is {@link #known}, where it is listed; else null. */
    public static Settlement listed(long id) {
        return listed(id, false);
    }

    /** The same, {@code wait}: its region is made or read if need be. */
    static Settlement listed(long id, boolean wait) {
        if (!enabled()) return null;
        checkStamp();
        Home h = Home.now();
        int cx = (int) (id >> 32), cz = (int) id;   // (see key)
        Cand c = cand(cx, cz, wait);
        return c == NONE || !kept(cx, cz, wait) ? null : toSettlement(cx, cz, c, h);
    }

    /** {@link #onGround} as far as somebody asked already. Never waits and starts no work: for maps, from any thread. */
    public static Standing peek(Placed p) {
        checkStamp();
        Home h = Home.now();
        int cx = (int) (p.s.id >> 32), cz = (int) p.s.id;
        Region r = region(cx, cz, false);
        Cand c = r == null ? null : r.standing.get(Math.floorMod(cz, RC) * RC + Math.floorMod(cx, RC));
        return c == null ? new Standing(false, null)
                : new Standing(true, c == NONE ? null : new Placed(toSettlement(cx, cz, c, h), p.shiftX));
    }

    /**
     * Settlements listed in the block rectangle [x0, x1) x [z0, z1), in that frame; {@link #onGround} tells where they
     * stand. It may wait for the coarse step of the terrain models, but not on the game's main thread or the render
     * thread, which get what is known.
     */
    public static List<Placed> in(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, true);
    }

    /**
     * {@link #in} as far as it is known already, in this session or from the world's folder. Never waits for the terrain
     * models: for maps and wide searches. {@link #missed} tells whether a part of the rectangle is not known yet.
     */
    public static List<Placed> known(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, false);
    }

    static List<Placed> in(int x0, int z0, int x1, int z1, boolean wait) {
        List<Placed> out = new ArrayList<>();
        if (!enabled()) return out;
        checkStamp();
        Home h = Home.now();
        int C = cellBlocks();
        for (int uz = Math.floorDiv(z0, C); uz <= Math.floorDiv(z1 - 1, C); uz++)
            for (int ux = Math.floorDiv(x0, C); ux <= Math.floorDiv(x1 - 1, C); ux++) {
                int wx = wrapCell(ux);
                Cand c = cand(wx, uz, wait);
                if (c == NONE) continue;
                int shift = (ux - wx) * C, px = c.x + shift;
                if (px < x0 || px >= x1 || c.z < z0 || c.z >= z1 || !kept(wx, uz, wait)) continue;
                out.add(new Placed(toSettlement(wx, uz, c, h), shift));
            }
        return out;
    }

    /** A settlement of the list nobody knows yet where it stands, and the blocks from somewhere to where it may at the nearest. */
    record Undecided(Placed place, int blocks) {
    }

    /** The nearest of them that may stand within {@code reach} blocks of (x, z), or null. Makes nothing. */
    static Undecided undecidedNear(int x, int z, int reach) {
        checkStamp();
        Home h = Home.now();
        final int C = cellBlocks(), r = (reach + maxReach()) / C + 1, cx0 = Math.floorDiv(x, C), cz0 = Math.floorDiv(z, C);
        Undecided best = null;
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int ux = cx0 + dx, uz = cz0 + dz, wx = wrapCell(ux), shift = (ux - wx) * C;
                Cand c = cand(wx, uz, false);
                if (c == NONE) continue;
                int d = (int) toRange(wx, uz, c, shift, x, z);
                if (d > reach || best != null && d >= best.blocks || !kept(wx, uz, false)) continue;
                Region g = region(wx, uz, false);
                if (g != null && g.standing.get(Math.floorMod(uz, RC) * RC + Math.floorMod(wx, RC)) == null)
                    best = new Undecided(new Placed(toSettlement(wx, uz, c, h), shift), d);
            }
        return best;
    }

    /**
     * The nearest region of the list to block (x, z) that is not known yet, out of the one there and the eight round it:
     * {block x and z of its middle, blocks from (x, z) to its edge}, or null. Makes nothing.
     */
    static int[] missingNear(int x, int z) {
        checkStamp();
        final int R = RC * cellBlocks();
        int[] best = null;
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                int rx = Math.floorDiv(x, R) + dx, rz = Math.floorDiv(z, R) + dz;
                int ex = dx == 0 ? 0 : dx < 0 ? x - (rx + 1) * R : rx * R - x, ez = dz == 0 ? 0 : dz < 0 ? z - (rz + 1) * R : rz * R - z;
                int d = (int) Math.hypot(ex, ez);
                if ((best == null || d < best[2]) && region(wrapCell(rx * RC), rz * RC, false) == null) best = new int[]{rx * R + R / 2, rz * R + R / 2, d};
            }
        missed();
        return best;
    }

    /** {@link #in} without the fishing places, which are reached by sea and have no roads. */
    public static List<Placed> inland(int x0, int z0, int x1, int z1) {
        List<Placed> out = in(x0, z0, x1, z1);
        out.removeIf(p -> p.s.livelihood == Livelihood.FISHING);
        return out;
    }

    /**
     * The nearest settlement to (x, z) within {@code maxDist} blocks, or null: where it stands if that is decided, else
     * where it is listed. Searched in growing rings; it stops when it would have to make more than {@code regions} new
     * regions of the list, and {@link #missed} is set then.
     */
    public static Placed nearest(int x, int z, int maxDist, int regions) {
        if (!enabled()) return null;
        checkStamp();
        final int C = cellBlocks(), R = RC * C, may = Math.max(C, townReach());
        maxDist = Math.min(maxDist, 64 * C + 1);
        Placed best = null;
        double bestD = Double.MAX_VALUE;
        for (int r = 512; ; r *= 2) {
            int rr = Math.min(r, maxDist), n = 0;
            for (int rz = Math.floorDiv(z - rr - may, R); rz <= Math.floorDiv(z + rr + may, R); rz++)
                for (int rx = Math.floorDiv(x - rr - may, R); rx <= Math.floorDiv(x + rr + may, R); rx++)
                    if (region(wrapCell(rx * RC), rz * RC, false) == null) n++;
            boolean wait = n <= regions;
            if (wait) regions -= n;
            for (Placed p : in(x - rr - may, z - rr - may, x + rr + may, z + rr + may, wait)) {
                Standing s = peek(p);
                if (s.decided && s.place == null) continue;
                if (s.decided) p = s.place;
                double d = Math.hypot(p.x() - x, p.s.z - z);
                if (d < bestD && d <= rr) {
                    bestD = d;
                    best = p;
                }
            }
            if (best != null || rr >= maxDist || !wait) return best;
        }
    }

    private static Settlement toSettlement(int cx, int cz, Cand c, Home h) {
        return new Settlement(key(cx, cz), c.x, c.z, c.by, c.kind, c.wx, c.wz, c.n, c.suit, c.core, c.radius, c.seed, c.gx, c.gz, h.world());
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
