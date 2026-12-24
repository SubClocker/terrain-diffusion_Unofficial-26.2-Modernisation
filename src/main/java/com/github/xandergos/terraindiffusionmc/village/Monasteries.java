package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Hermitages, monasteries and abbeys: in the empty land between the settlements, off their fields but where a road or a
 * boat still reaches them. Land without any settlement has none.
 *
 * <p>Like the settlements they come in two steps. The list ({@link #in}) follows from the listed settlements and the
 * coarse climate, so it is known far away. Where exactly one stands, how the ground lies there and what it lives from
 * ({@link #onGround}) follows from the finished ground of its square of 7.68 km ({@link MonasterySearch}).
 *
 * <p><b>How many.</b> One to {@value #PER} settlements is asked for; about one to 15 stands, for not every gap lies well
 * and one that no road and, by the coarse ground, no boat could reach is not listed. Each settlement looks for a gap between the settlements round it, and
 * one of the best within a distance that follows from how many settlements there are gets a monastery. So they lie closer together
 * in full country and far apart in empty country, but never two in one square. The numbers are assumptions of the mod.
 */
public final class Monasteries {
    /** How the ground lies. */
    public enum Place {
        /** The upper end of a valley, with a stream and hills on nearly all sides. */
        VALLEY_HEAD,
        /** A spur or hilltop with a wide view. */
        SPUR,
        /** An even slope, best towards the sun. */
        SLOPE,
        /** A level strip with a rock wall on one side and a drop on the other. */
        LEDGE,
        /** A small island in the sea or a lake. */
        ISLAND,
        /** The end of a land tongue. */
        CAPE,
        /** Between two rock walls in dry country. */
        GORGE,
        /** Level ground in a wood. */
        CLEARING,
        /** Level ground in open country. */
        LEVEL
    }

    /** What the land round it bears. */
    public enum Living { VINES, GRAIN, OLIVES, PASTURE, WOOD, FISH, DATES, ORCHARD, BEES }

    /** Where the drinking water comes from; NONE: rain, kept in cisterns. */
    public enum Water { STREAM, LAKE, SPRING, NONE }

    /** Buildings of the six sizes, the ground (square blocks) for them and the gardens between them, and the steepest ground (rise over run) they stand on. */
    static final int[] BUILDINGS = {2, 4, 8, 14, 22, 36}, AREA = {400, 900, 2025, 4225, 9000, 18200};
    static final float[] STEEPEST = {0.5f, 0.45f, 0.36f, 0.3f, 0.26f, 0.22f};
    /** Blocks between the outermost field of a settlement and that of a monastery, at least. */
    static final int GAP = 300;

    /**
     * A monastery of the list, in the frame of whoever asked.
     *
     * @param id     stable id
     * @param x      block x of the place it is looked for from
     * @param z      block z of it
     * @param size   0 (one cell and a chapel) to 5 (a great abbey): what it wants, the ground may carry less
     * @param wealth of the country round it, 0..1
     * @param ruin   whether it was given up long ago
     * @param shape  0..8, and
     * @param trade  0..8: each differs from that of every other monastery up to two squares (15 km) away
     * @param near   the nearest settlement, whose style it has
     * @param world  the opened world it was found in ({@link Home#world})
     */
    public record Monastery(long id, int x, int z, int size, double wealth, boolean ruin, int shape, int trade, SettlementIndex.Placed near, long seed, int world) {
        /** One of no world, for tools. */
        Monastery(long id, int x, int z, int size, double wealth, boolean ruin, int shape, int trade, SettlementIndex.Placed near, long seed) {
            this(id, x, z, size, wealth, ruin, shape, trade, near, seed, 0);
        }

        private Monastery moved(int by) {
            return by == 0 ? this : new Monastery(id, x + by, z, size, wealth, ruin, shape, trade, new SettlementIndex.Placed(near.s(), near.shiftX() + by), seed, world);
        }
    }

    /**
     * The ground round a monastery, in squares of {@code step} blocks from block (x0, z0), row by row.
     *
     * @param y   height (block y) of the ground
     * @param use 0 for no building (too steep, water, not reached on foot), 1 for gardens and fields, 2 for the buildings and what lies between them
     */
    public record Ground(int x0, int z0, int step, int columns, int rows, short[] y, byte[] use) {
        /** Index of the square that holds block (x, z), or -1. */
        public int at(int x, int z) {
            int j = Math.floorDiv(x - x0, step), i = Math.floorDiv(z - z0, step);
            return i < 0 || j < 0 || i >= rows || j >= columns ? -1 : i * columns + j;
        }
    }

    /** The best ground for one of the things it lives from; {@code worth} 0..1. */
    public record Patch(Living living, int x, int z, int radius, float worth) {
    }

    /**
     * What was planned on the finished ground ({@link MonasteryPlan}): the column before the gate and the direction out of
     * it, where the road ends, and the size there was room for, at most that of the place; -1 where there was none ({@link
     * Site#rest}).
     */
    public record Gate(int x, int z, float out, int size) {
    }

    /**
     * Where the road ends, or the way up from the landing, and the direction it comes from.
     *
     * @param reached whether the road of the list leads there on foot; otherwise boats do, and there is a landing
     */
    public record Road(int x, int z, int y, float from, boolean reached) {
    }

    /**
     * A monastery where it stands. All directions are angles in radians from +X (east) towards +Z (south).
     *
     * @param size       0..5, at most that of the list
     * @param radius     blocks round (x, z) within which everything of it lies, fields too
     * @param facing     to the open side: down the valley, out over the view
     * @param down       the way the ground falls, and {@code fall} how steeply (rise over run)
     * @param sun        where the sun stands at noon
     * @param weather    where the storms come from
     * @param waterX     a point of the drinking water, and {@code waterY} its height
     * @param wall       towards the rock wall, {@code wallHigh} blocks high (0: there is none)
     * @param drop       towards the drop, {@code dropDeep} blocks deep (0: there is none)
     * @param landX      a landing place on the shore, when {@code landing}
     * @param living     what it lives from, at most three, the best first; of the two smallest sizes some have nothing and live from gifts
     * @param meanTemp   mean temperature of the year there (degC)
     * @param humidity   rain over what the air could take up, below about 0.3 dry
     * @param settlement blocks to the nearest settlement of the list
     * @param gate       its gate; null as long as nobody has looked for room on the finished ground
     */
    public record Site(Monastery of, Place place, int x, int z, int y, int size, int radius, Ground ground, float facing, float down, float fall, float sun,
                       float weather, Water water, int waterX, int waterZ, int waterY, float wall, int wallHigh, float drop, int dropDeep, boolean landing,
                       int landX, int landZ, Road road, List<Patch> living, float meanTemp, float humidity, int settlement, Gate gate) {
        /** One of which only the ground is known. */
        public Site(Monastery of, Place place, int x, int z, int y, int size, int radius, Ground ground, float facing, float down, float fall, float sun, float weather, Water water, int waterX, int waterZ, int waterY,
                    float wall, int wallHigh, float drop, int dropDeep, boolean landing, int landX, int landZ, Road road, List<Patch> living, float meanTemp, float humidity, int settlement) {
            this(of, place, x, z, y, size, radius, ground, facing, down, fall, sun, weather, water, waterX, waterZ, waterY, wall, wallHigh, drop, dropDeep, landing, landX, landZ, road, living, meanTemp, humidity,
                    settlement, null);
        }

        /** The same place with other ground. */
        Site on(Ground g) {
            return new Site(of, place, x, z, y, size, radius, g, facing, down, fall, sun, weather, water, waterX, waterZ, waterY, wall, wallHigh, drop, dropDeep, landing, landX, landZ, road, living, meanTemp,
                    humidity, settlement, gate);
        }

        /** The same place with the gate that was planned there. */
        Site with(Gate g) {
            return new Site(of, place, x, z, y, size, radius, ground, facing, down, fall, sun, weather, water, waterX, waterZ, waterY, wall, wallHigh, drop, dropDeep, landing, landX, landZ, road, living, meanTemp,
                    humidity, settlement, g);
        }

        /** The same place where no house has room: there the road ends at water, a bench and a tree, for whoever comes by. */
        Site resting(float out) {
            return new Site(of, place, x, z, y, 0, radius, new Ground(ground.x0, ground.z0, ground.step, ground.columns, ground.rows, ground.y, new byte[ground.use.length]), facing, down, fall, sun, weather, water, waterX, waterZ,
                    waterY, wall, wallHigh, drop, dropDeep, false, landX, landZ, new Road(road.x, road.z, road.y, road.from, true), List.of(), meanTemp, humidity, settlement, new Gate(x, z, out, -1));
        }

        /** Whether it is only such a place to rest and no monastery. */
        public boolean rest() {
            return gate != null && gate.size < 0;
        }

        private Site moved(int by) {
            return by == 0 ? this : new Site(of.moved(by), place, x + by, z, y, size, radius, new Ground(ground.x0 + by, ground.z0, ground.step, ground.columns, ground.rows, ground.y, ground.use),
                    facing, down, fall, sun, weather, water, waterX + by, waterZ, waterY, wall, wallHigh, drop, dropDeep, landing, landX + by, landZ,
                    new Road(road.x + by, road.z, road.y, road.from, road.reached), living.stream().map(p -> new Patch(p.living, p.x + by, p.z, p.radius, p.worth)).toList(),
                    meanTemp, humidity, settlement, gate == null ? null : new Gate(gate.x + by, gate.z, gate.out, gate.size));
        }
    }

    /** Settlements to one monastery (a few less come out, as the sea and the fields of the settlements take no part in the draw). */
    private static final int PER = 12;
    /** Coarse cells (46 km) within which settlements count, and better places are looked for. */
    private static final int WIDE = 6;
    /** Km between two at least, more than the diagonal of a square of 7.68 km; and blocks, for the small scales. */
    private static final double APART = 10.9;
    private static final int APART_BLOCKS = 1200;
    /** Km within which settlements are counted. */
    private static final double COUNT = 23;
    /** Points a candidate cell is looked at, each way. */
    private static final int LOOK = 4;
    private static final int RC = 2 * SiteSurvey.N;
    private static final double CELL_KM = 7.68;

    /**
     * The best gap of a candidate cell: its worth, the km without one that goes before it, and the settlements round it.
     *
     * @param rank the highest goes first. It is drawn: among any gaps the chance to be first goes with the square of the
     *             worth. If simply the best went first, how many there are would hang on how fast the land changes
     */
    private record Gap(int x, int z, double worth, double rank, double apart, double wealth, SettlementIndex.Placed near, long seed) {
    }

    private static final Gap NO_GAP = new Gap(0, 0, 0, 0, 0, 0, null, 0);
    private static final Monastery NOTHING = new Monastery(0, 0, 0, 0, 0, false, 0, 0, null, 0, 0);
    private static final Site NO_SITE = new Site(NOTHING, Place.LEVEL, 0, 0, 0, 0, 0, null, 0, 0, 0, 0, 0, Water.NONE, 0, 0, 0, 0, 0, 0, 0, false, 0, 0, null, List.of(), 0, 0, 0);

    /** What is known of a region of the list; null: not decided yet. */
    private static final class Region {
        final AtomicReferenceArray<Gap> gaps = new AtomicReferenceArray<>(RC * RC);
        final AtomicReferenceArray<Monastery> list = new AtomicReferenceArray<>(RC * RC);
        final AtomicReferenceArray<Site> sites = new AtomicReferenceArray<>(RC * RC);
    }

    private static final ConcurrentHashMap<Long, Region> REGIONS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, SettlementIndex.Turn> TURNS = WorldCaches.kept(new ConcurrentHashMap<>());

    private Monasteries() {
    }

    static void clear() {
        REGIONS.clear();
        TURNS.clear();
    }

    /** Radius (blocks) of the ground for the buildings of a size. */
    static double walls(int size) {
        return Math.sqrt(AREA[size] / Math.PI);
    }

    /** Blocks from the middle within which everything of a size lies, gardens and fields too. */
    public static int radius(int size) {
        return (int) Math.ceil(45 + 1.5 * walls(size));
    }

    // ------------------------------------------------------------------ the list

    /**
     * The monasteries listed in the block rectangle [x0, x1) x [z0, z1), in that frame. May wait for the coarse step of
     * the terrain models, like {@link SettlementIndex#in}; the main thread and the render thread get what is known.
     */
    public static List<Monastery> in(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, true);
    }

    /** {@link #in} as far as it is known; {@link SettlementIndex#missed} tells whether something is not known yet. */
    public static List<Monastery> known(int x0, int z0, int x1, int z1) {
        return in(x0, z0, x1, z1, false);
    }

    private static List<Monastery> in(int x0, int z0, int x1, int z1, boolean wait) {
        List<Monastery> out = new ArrayList<>();
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        int C = SettlementIndex.cellBlocks();
        for (int uz = Math.floorDiv(z0, C); uz <= Math.floorDiv(z1 - 1, C); uz++)
            for (int ux = Math.floorDiv(x0, C); ux <= Math.floorDiv(x1 - 1, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Monastery m = listed(wx, uz, wait);
                if (m == NOTHING) continue;
                m = m.moved((ux - wx) * C);
                if (m.x >= x0 && m.x < x1 && m.z >= z0 && m.z < z1) out.add(m);
            }
        return out;
    }

    /**
     * The monasteries within {@code far} blocks of a block rectangle whose road, from the settlement {@link
     * MonasteryRoads#to} names, may touch it. Of the others it looks only at the gap they would lie in.
     */
    static List<Monastery> leading(int x0, int z0, int x1, int z1, int far) {
        List<Monastery> out = new ArrayList<>();
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks();
        for (int uz = Math.floorDiv(z0 - far, C); uz <= Math.floorDiv(z1 - 1 + far, C); uz++)
            for (int ux = Math.floorDiv(x0 - far, C); ux <= Math.floorDiv(x1 - 1 + far, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux), shift = (ux - wx) * C;
                if (region(wx, uz).list.get(slot(wx, uz)) == NOTHING) continue;
                Gap g = gap(wx, uz, true);
                if (g == null || g == NO_GAP) continue;
                SettlementIndex.Placed to = MonasteryRoads.to(g.x, g.z, g.near);
                if (to == null) continue;
                // (a line keeps within a quarter of its length of the straight one, and leaves its ends by some blocks)
                double ax = g.x + shift, az = g.z, bx = to.x() + shift, bz = to.s().z(), by = 0.25 * Math.hypot(ax - bx, az - bz) + 250;
                if (Math.max(ax, bx) + by < x0 || Math.min(ax, bx) - by >= x1 || Math.max(az, bz) + by < z0 || Math.min(az, bz) - by >= z1) continue;
                Monastery m = listed(wx, uz, true);
                if (m != NOTHING) out.add(m.moved(shift));
            }
        return out;
    }

    private static Region region(int cx, int cz) {
        int rx = Math.floorDiv(cx, RC), rz = Math.floorDiv(cz, RC);
        long k = SettlementIndex.key(rx, rz);
        Home h = Home.now();
        Region r = REGIONS.get(k);
        if (r != null) return r;
        Region mine = SettlementStore.load('m', rx, rz, h, in -> read(in, h));
        return h.put(REGIONS, k, mine != null ? mine : new Region());
    }

    private static int slot(int cx, int cz) {
        return Math.floorMod(cz, RC) * RC + Math.floorMod(cx, RC);
    }

    /** The best gap between the settlements in wrapped cell (cx, cz), NO_GAP, or null when that is not known. */
    private static Gap gap(int cx, int cz, boolean wait) {
        Home home = Home.now();
        Region r = region(cx, cz);
        Gap g = r.gaps.get(slot(cx, cz));
        if (g != null) return g;
        if (!wait || !SettlementIndex.mayWait()) {
            SettlementIndex.miss();
            return null;
        }
        final int C = SettlementIndex.cellBlocks(), cb = SettlementIndex.coarseBlocks(), R = WIDE * cb, mx = cx * C + C / 2, mz = cz * C + C / 2;
        final double km = CELL_KM / cb;
        final long seed = SettlementIndex.mix(SettlementIndex.worldSeed() ^ 0x40A57E21L, cx, cz);
        float[] c = SettlementIndex.beyondPole(mz) ? null : SiteClimate.at(mx, mz, cb);
        if (c == null || c[0] < -200f || c[1] + c[2] < 4f) {   // the open sea, and ice
            if (!home.still()) {
                SettlementIndex.miss();
                return null;
            }
            r.gaps.set(slot(cx, cz), NO_GAP);
            return NO_GAP;
        }
        boolean before = SettlementIndex.missed();
        List<SettlementIndex.Placed> all = SettlementIndex.in(mx - R, mz - R, mx + R + 1, mz + R + 1, true);
        if (SettlementIndex.missed()) {
            SettlementIndex.miss();
            return null;
        }
        if (before) SettlementIndex.miss();
        int count = 0, free = 0;
        double rich = 0;
        List<SettlementIndex.Placed> close = new ArrayList<>();
        for (SettlementIndex.Placed p : all) {
            double d = Math.hypot(p.x() - mx, p.s().z() - mz) * km;
            if (d <= COUNT) count++;
            rich += p.s().buildings() * Math.exp(-d / 12);
            if (d < 3 * CELL_KM) close.add(p);
        }
        g = NO_GAP;
        for (int k = 0; k < LOOK * LOOK && !all.isEmpty(); k++) {
            int x = cx * C + (int) ((k % LOOK + 0.2 + 0.6 * SettlementIndex.unit(SettlementIndex.mix(seed, k, 1))) * C / LOOK);
            int z = cz * C + (int) ((k / LOOK + 0.2 + 0.6 * SettlementIndex.unit(SettlementIndex.mix(seed, k, 2))) * C / LOOK);
            float[] a = SiteClimate.at(x, z, cb);
            if (a == null || a[0] <= 0f || a[0] > 4500f || a[1] + a[2] < 6f) continue;
            double clear = Double.MAX_VALUE, least = Double.MAX_VALUE;
            for (SettlementIndex.Placed p : close) clear = Math.min(clear, SettlementIndex.toFields(p, x, z));
            if (clear < GAP + radius(1)) continue;
            SettlementIndex.Placed near = null;
            for (SettlementIndex.Placed p : all) {
                double d = Math.hypot(p.x() - x, p.s().z() - z);
                if (d < least) {
                    least = d;
                    near = p;
                }
            }
            float walk = (float) (least * km), relief = SiteClimate.relief(x, z, cb);
            double worth = (1 - 0.55 * SiteClimate.smooth(walk, 14f, 28f)) * (1 - SiteClimate.smooth(walk, 30f, 44f))   // (an hour is 4 km)
                    * (0.45 + 0.55 * SiteClimate.smooth(relief, 3f, 18f)) * (1 - 0.6 * SiteClimate.smooth(relief, 60f, 130f))
                    * (0.35 + 0.65 * Math.max(SiteClimate.smooth(a[4], 0.1f, 0.5f), 0.4 * SiteClimate.smooth(relief, 5f, 25f)))
                    * (0.6 + 0.4 * SiteClimate.smooth(a[1] + a[2], 7f, 14f)) * (0.7 + 0.6 * SettlementIndex.unit(SettlementIndex.mix(seed, k, 3)));
            if (worth <= 0.02) continue;
            free++;
            if (worth > g.worth) g = new Gap(x, z, worth, 0, 0, 0, near, seed);
        }
        if (g != NO_GAP) g = new Gap(g.x, g.z, g.worth, Math.log(Math.max(1e-300, SettlementIndex.unit(SettlementIndex.mix(seed, 5, 9)))) / Math.pow(g.worth * (0.4 + 0.6 * Math.min(1, free / 6.0)), 2),
                Math.max(Math.max(APART, APART_BLOCKS * km), COUNT * Math.sqrt(PER / (double) Math.max(1, count))), Math.min(1, rich / 90), g.near, seed);
        if (!home.still()) {   // (another world has been opened: part of it may be that one's)
            SettlementIndex.miss();
            return null;
        }
        r.gaps.set(slot(cx, cz), g);
        return g;
    }

    /** The monastery of wrapped cell (cx, cz), or NOTHING (also when it is not known). */
    private static Monastery listed(int cx, int cz, boolean wait) {
        Home home = Home.now();
        Region r = region(cx, cz);
        Monastery m = r.list.get(slot(cx, cz));
        if (m != null) return m;
        Gap g = gap(cx, cz, wait);
        if (g == null) return NOTHING;
        Boolean k = g == NO_GAP ? Boolean.FALSE : best(cx, cz, g, wait);
        if (k == null) return NOTHING;
        m = NOTHING;
        if (k) {
            double w = g.wealth, u = SettlementIndex.unit(SettlementIndex.mix(g.seed, 11, 1)), t = Math.pow(u, 1.6 - 0.8 * w);
            int size = t < 0.14 ? 0 : t < 0.36 ? 1 : t < 0.62 ? 2 : t < 0.82 ? 3 : t < 0.95 ? 4 : 5;
            boolean ruin = SettlementIndex.unit(SettlementIndex.mix(g.seed, 11, 2)) < 0.05 + 0.13 * (1 - w) * (1 - w);
            int cb = SettlementIndex.coarseBlocks(), n = Math.floorMod(Math.floorDiv(g.z, cb), 3) * 3 + Math.floorMod(Math.floorDiv(g.x, cb), 3);
            m = new Monastery(SettlementIndex.key(cx, cz), g.x, g.z, size, w, ruin, Math.floorMod(n + SettlementIndex.worldSeed(), 9),
                    Math.floorMod(2 * n + (SettlementIndex.worldSeed() >> 8), 9), g.near, g.seed, home.world());
            // (nobody would ever get there: on made-up hills none of 35 such had found a place)
            if (!shore(m)) {
                if (!wait || !SettlementIndex.mayWait()) {
                    SettlementIndex.miss();
                    return NOTHING;
                }
                boolean before = SettlementIndex.missed();
                int misses = RoadNetwork.misses();
                boolean road = MonasteryRoads.reaches(m);
                if (RoadNetwork.misses() != misses) {
                    SettlementIndex.miss();
                    return NOTHING;
                }
                if (before) SettlementIndex.miss();   // (what was left out of another cell stays said)
                if (!road) m = NOTHING;
            }
        }
        if (!home.still()) {   // (another world has been opened: part of it may be that one's)
            SettlementIndex.miss();
            return NOTHING;
        }
        r.list.set(slot(cx, cz), m);
        save(cx, cz, r, home);
        return m;
    }

    /** Height (m) of the coarse ground below which the sea may lie between the hills. */
    private static final float LOW = 10f;

    /** Whether the sea may come near enough to one for a landing, by the coarse ground alone. */
    private static boolean shore(Monastery m) {
        final int cb = SettlementIndex.coarseBlocks(), r = reach() + radius(m.size) + LoneStand.ROUND;
        for (int i = -4; i <= 4; i++)
            for (int j = -4; j <= 4; j++) {
                float[] c = SiteClimate.at(m.x + j * r / 4 + 0.5, m.z + i * r / 4 + 0.5, cb);
                if (c == null || c[0] <= LOW) return true;
            }
        return false;
    }

    private static final ConcurrentHashMap<Integer, int[][]> AROUND = new ConcurrentHashMap<>();

    /** The cells {dx, dz} within {@code reach} each way of one, without it, the nearest first: who is beaten is mostly beaten by one close by, and then nothing farther has to be known. */
    static int[][] around(int reach) {
        return AROUND.computeIfAbsent(reach, r -> {
            int[][] a = new int[(2 * r + 1) * (2 * r + 1) - 1][];
            int n = 0;
            for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) if (dx != 0 || dz != 0) a[n++] = new int[]{dx, dz};
            java.util.Arrays.sort(a, java.util.Comparator.<int[]>comparingInt(d -> d[0] * d[0] + d[1] * d[1]).thenComparingInt(d -> d[1]).thenComparingInt(d -> d[0]));
            return a;
        });
    }

    /** Whether no gap near that of a cell goes before it; null when that is not known. */
    private static Boolean best(int cx, int cz, Gap g, boolean wait) {
        final int C = SettlementIndex.cellBlocks();
        final double s = Math.min(WIDE * CELL_KM, g.apart), km = CELL_KM / 2 / C, part = s / g.apart;
        // where they shall lie further apart than is looked for others, only a part of them is taken
        if (SettlementIndex.unit(SettlementIndex.mix(g.seed, 3, 4)) >= part * part) return false;
        final int reach = (int) Math.ceil(s / (CELL_KM / 2)) + 1;
        boolean all = true;
        for (int[] d : around(reach)) {
            int ox = cx + d[0], oz = cz + d[1], wx = SettlementIndex.wrapCell(ox);
            // (no nearer than its square: most cells are ruled out without a look)
            if (Math.hypot(Math.max(0, Math.max(ox * (long) C - g.x, g.x - (ox + 1L) * C)), Math.max(0, Math.max(oz * (long) C - g.z, g.z - (oz + 1L) * C))) * km >= s) continue;
            Gap o = gap(wx, oz, wait);
            if (o == null) all = false;
            else if (o != NO_GAP && Math.hypot(o.x + (long) (ox - wx) * C - g.x, o.z - g.z) * km < s
                    && (o.rank > g.rank || o.rank == g.rank && o.seed > g.seed)) return false;
        }
        return all ? true : null;
    }

    // ------------------------------------------------------------------ where they stand

    /** How far (blocks, each way) from its place in the list one may stand, within the same square of 7.68 km. */
    public static int reach() {
        return SettlementIndex.cellBlocks() * 3 / 4;
    }

    /**
     * The monasteries that lie within {@code reach} blocks of block (x, z) with their fields, in the caller's frame. For
     * the threads that make terrain: it may wait for the terrain models, for the ground of one coarse cell each.
     */
    public static List<Site> near(int x, int z, int reach) {
        List<Site> out = new ArrayList<>(1);
        for (Standing s : standing(x, z, reach)) out.add(s.site.moved(s.shift));
        return out;
    }

    /** A monastery in its own frame, and how far east of it the caller's lies. */
    record Standing(Site site, int shift) {
    }

    /** {@link #near} for whoever keeps what is built there. */
    static List<Standing> standing(int x, int z, int reach) {
        List<Standing> out = new ArrayList<>(1);
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks(), may = reach();
        final int most = may + reach + radius(BUILDINGS.length - 1);
        for (int uz = Math.floorDiv(z - most, C); uz <= Math.floorDiv(z + most, C); uz++)
            for (int ux = Math.floorDiv(x - most, C); ux <= Math.floorDiv(x + most, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux), shift = (ux - wx) * C;
                Monastery m = listed(wx, uz, true);
                if (m == NOTHING || Math.max(Math.abs(m.x + shift - x), Math.abs(m.z - z)) > may + reach + radius(m.size)) continue;
                Site s = onGround(m);
                if (s != null && Math.hypot(s.x + shift - x, s.z - z) <= reach + s.radius) out.add(new Standing(s, shift));
            }
        return out;
    }

    /**
     * A monastery of the list where it stands, in the same frame; null when no ground in reach carries one. It waits for
     * the terrain models; the main thread and the render thread get null and {@link SettlementIndex#missed}.
     */
    public static Site onGround(Monastery m) {
        SettlementIndex.checkStamp();
        return at(m, true);
    }

    /** Buildings of a monastery of size 0..5. */
    public static int buildings(int size) {
        return BUILDINGS[size];
    }

    /** The monastery with this id, in its own frame, as far as it is listed already; else null. For maps: works out nothing. */
    public static Monastery listed(long id) {
        if (!SettlementIndex.enabled()) return null;
        SettlementIndex.checkStamp();
        int cx = (int) (id >> 32), cz = (int) id;
        Monastery m = region(cx, cz).list.get(slot(cx, cz));
        return m == NOTHING ? null : m;
    }

    /** Whether the finished ground has decided about one: {@link #peek} then tells where it stands, or null when there is no room for it. */
    public static boolean decided(Monastery m) {
        SettlementIndex.checkStamp();
        int cx = (int) (m.id >> 32), cz = (int) m.id;
        return region(cx, cz).sites.get(slot(cx, cz)) != null;
    }

    /**
     * The ids of those known to stand within {@code reach} blocks of block (x, z), or with their fields within {@code edge}
     * blocks. Works out nothing and never waits.
     */
    static List<Long> beside(int x, int z, int reach, int edge) {
        List<Long> out = List.of();
        if (!SettlementIndex.enabled()) return out;
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks(), far = reach() + Math.max(reach, radius(BUILDINGS.length - 1) + edge);
        for (int uz = Math.floorDiv(z - far, C); uz <= Math.floorDiv(z + far, C); uz++)
            for (int ux = Math.floorDiv(x - far, C); ux <= Math.floorDiv(x + far, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Site s = region(wx, uz).sites.get(slot(wx, uz));
                if (s == null || s == NO_SITE || Math.hypot(s.x + (ux - wx) * C - x, s.z - z) > Math.max(reach, s.radius + edge)) continue;
                if (out.isEmpty()) out = new ArrayList<>(1);
                out.add(s.of.id);
            }
        return out;
    }

    /** {@link #onGround} if that is known already, else null: for maps. */
    public static Site peek(Monastery m) {
        SettlementIndex.checkStamp();
        return at(m, false);
    }

    /**
     * What is still to be worked out about the monasteries within {@code within} blocks (each way) of block (x, z), one
     * step of it, for a thread that may wait; or null. Makes nothing itself.
     */
    static Runnable undecidedNear(int x, int z, int within) {
        SettlementIndex.checkStamp();
        final int C = SettlementIndex.cellBlocks();
        Runnable site = null;
        for (int uz = Math.floorDiv(z - within, C); uz <= Math.floorDiv(z + within, C); uz++)
            for (int ux = Math.floorDiv(x - within, C); ux <= Math.floorDiv(x + within, C); ux++) {
                int wx = SettlementIndex.wrapCell(ux);
                Region r = region(wx, uz);
                Monastery m = r.list.get(slot(wx, uz));
                if (m == null) return () -> in(x - within, z - within, x + within, z + within);
                if (site == null && m != NOTHING && r.sites.get(slot(wx, uz)) == null) site = () -> onGround(m);
            }
        return site;
    }

    /** Tells that one found no room after all, once that is decided on the finished ground, so that no map shows it. */
    static void none(Monastery m) {
        Home home = Home.now();
        int cx = (int) (m.id >> 32), cz = (int) m.id;
        Region r = region(cx, cz);
        if (m.world != home.world() || !home.still()) return;   // (found on the ground of a world that is closed)
        if (r.sites.getAndSet(slot(cx, cz), NO_SITE) != NO_SITE) save(cx, cz, r, home);
    }

    private static Site at(Monastery m, boolean wait) {
        Home home = Home.now();
        if (m.world != home.world()) {
            SettlementIndex.miss();
            return null;
        }
        int cx = (int) (m.id >> 32), cz = (int) m.id, at = slot(cx, cz), C = SettlementIndex.cellBlocks();   // (see SettlementIndex.key)
        int shift = (Math.floorDiv(m.x, C) - cx) * C;
        Region r = region(cx, cz);
        Site s = r.sites.get(at);
        if (s == null) {
            if (!wait || !SettlementIndex.mayWait()) {
                SettlementIndex.miss();
                return null;
            }
            SettlementIndex.Turn turn = TURNS.computeIfAbsent(m.id, k -> new SettlementIndex.Turn());
            turn.take();
            try {
                s = r.sites.get(at);
                if (s == null) {
                    s = MonasterySearch.best(m.moved(-shift));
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

    /** Where the sun stands at noon at block row z: to the south, on the southern half of a planet to the north. */
    static float sun(int z) {
        return (float) (z > 0 && WorldPlanet.active() ? -Math.PI / 2 : Math.PI / 2);
    }

    // ------------------------------------------------------------------ kept with the world

    /** The form of a file of monasteries, first in its data; those from before it begin with a byte below 5. Another one is not read, and what it held is decided anew. */
    private static final int FORM = 0x4D6F0002;

    private static void save(int cx, int cz, Region r, Home home) {
        SettlementStore.save('m', Math.floorDiv(cx, RC), Math.floorDiv(cz, RC), home, out -> {
            out.writeInt(FORM);
            for (int k = 0; k < RC * RC; k++) {
                Monastery m = r.list.get(k);
                Site s = r.sites.get(k);
                out.writeByte(m == null ? 0 : m == NOTHING ? 1 : s == null ? 2 : s == NO_SITE ? 3 : 4);
                if (m != null && m != NOTHING) write(out, m);
                if (s != null && s != NO_SITE) write(out, s);
            }
        });
    }

    /** Whether a monastery of a region as it is kept, with its fields and the way to its gate, may lie in a box. */
    static boolean kept(DataInputStream in, Home h, SavedThings.Box b) throws IOException {
        Region r = read(in, h);
        if (r == null) return false;   // (decided anew)
        for (int k = 0; k < RC * RC; k++) {
            Monastery m = r.list.get(k);
            Site s = r.sites.get(k);
            if (m == null || m == NOTHING || s == NO_SITE) continue;
            if (s == null ? b.near(m.x, m.z, reach() + radius(m.size) + LoneStand.ROUND) : b.near(s.x, s.z, s.radius + LoneStand.ROUND)) return true;
        }
        return false;
    }

    /** What was kept of a region; null for one of another form. */
    private static Region read(DataInputStream in, Home h) throws IOException {
        if (in.readInt() != FORM) return null;
        Region r = new Region();
        for (int k = 0; k < RC * RC; k++) {
            int is = in.readByte();
            if (is == 0) continue;
            Monastery m = is == 1 ? NOTHING : monastery(in, h);
            r.list.set(k, m);
            if (is >= 3) r.sites.set(k, is == 3 ? NO_SITE : site(in, m));
        }
        return r;
    }

    private static void write(DataOutputStream out, Monastery m) throws IOException {
        out.writeLong(m.id);
        out.writeInt(m.x);
        out.writeInt(m.z);
        out.writeByte(m.size);
        out.writeDouble(m.wealth);
        out.writeBoolean(m.ruin);
        out.writeByte(m.shape);
        out.writeByte(m.trade);
        SettlementIndex.write(out, m.near);
        out.writeLong(m.seed);
    }

    private static Monastery monastery(DataInputStream in, Home h) throws IOException {
        return new Monastery(in.readLong(), in.readInt(), in.readInt(), in.readByte(), in.readDouble(), in.readBoolean(), in.readByte(), in.readByte(), SettlementIndex.placed(in, h), in.readLong(), h.world());
    }

    private static void write(DataOutputStream out, Site s) throws IOException {
        out.writeByte(s.place.ordinal());
        for (int v : new int[]{s.x, s.z, s.y, s.size, s.radius, s.waterX, s.waterZ, s.waterY, s.wallHigh, s.dropDeep, s.landX, s.landZ, s.road.x, s.road.z, s.road.y, s.settlement}) out.writeInt(v);
        for (float v : new float[]{s.facing, s.down, s.fall, s.sun, s.weather, s.wall, s.drop, s.road.from, s.meanTemp, s.humidity}) out.writeFloat(v);
        for (int v : new int[]{s.gate.x, s.gate.z, Float.floatToRawIntBits(s.gate.out), s.gate.size}) out.writeInt(v);
        out.writeByte(s.water.ordinal());
        out.writeBoolean(s.landing);
        out.writeBoolean(s.road.reached);
        out.writeByte(s.living.size());
        for (Patch p : s.living) {
            out.writeByte(p.living.ordinal());
            for (int v : new int[]{p.x, p.z, p.radius}) out.writeInt(v);
            out.writeFloat(p.worth);
        }
        write(out, s.ground);
    }

    static void write(DataOutputStream out, Ground g) throws IOException {
        for (int v : new int[]{g.x0, g.z0, g.step, g.columns, g.rows}) out.writeInt(v);
        for (short v : g.y) out.writeShort(v);
        out.write(g.use);
    }

    static Ground ground(DataInputStream in) throws IOException {
        int x0 = in.readInt(), z0 = in.readInt(), step = in.readInt(), columns = in.readInt(), rows = in.readInt();
        if (columns < 1 || rows < 1 || columns > 1024 || rows > 1024) throw new IOException("a grid of " + columns + " x " + rows);
        short[] y = new short[columns * rows];
        for (int a = 0; a < y.length; a++) y[a] = in.readShort();
        byte[] use = new byte[columns * rows];
        in.readFully(use);
        return new Ground(x0, z0, step, columns, rows, y, use);
    }

    private static Site site(DataInputStream in, Monastery m) throws IOException {
        Place place = Place.values()[in.readByte()];
        int[] v = new int[16];
        for (int a = 0; a < v.length; a++) v[a] = in.readInt();
        float[] f = new float[10];
        for (int a = 0; a < f.length; a++) f[a] = in.readFloat();
        Gate gate = new Gate(in.readInt(), in.readInt(), Float.intBitsToFloat(in.readInt()), in.readInt());
        Water water = Water.values()[in.readByte()];
        boolean landing = in.readBoolean(), reached = in.readBoolean();
        List<Patch> living = new ArrayList<>();
        for (int n = in.readByte(); n > 0; n--) living.add(new Patch(Living.values()[in.readByte()], in.readInt(), in.readInt(), in.readInt(), in.readFloat()));
        return new Site(m, place, v[0], v[1], v[2], v[3], v[4], ground(in), f[0], f[1], f[2], f[3], f[4], water, v[5], v[6], v[7], f[5], v[8], f[6], v[9],
                landing, v[10], v[11], new Road(v[12], v[13], v[14], f[7], reached), List.copyOf(living), f[8], f[9], v[15], gate);
    }
}
