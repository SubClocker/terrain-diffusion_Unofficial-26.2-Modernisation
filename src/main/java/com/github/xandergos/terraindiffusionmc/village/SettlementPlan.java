package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The whole layout of one settlement, planned once from the seed and the finished terrain of its site
 * ({@link SettlementPlanner}) and then drawn chunk by chunk ({@link SettlementPlacer}). All coordinates are block
 * coordinates in the settlement's own frame ({@link SettlementIndex.Settlement}: canonical on planet worlds; add
 * {@link SettlementIndex.Placed#shiftX} for the caller's frame).
 *
 * <p>The built-up core is rasterised on a grid ({@link #gx0}, {@link #gz0}, {@link #gw} x {@link #gh}): what each
 * cell is ({@link #kind}) and, for streets, the square, quays and bridges, the graded walking level
 * ({@link #streetY}) and paving ({@link #material}). Buildings are {@link BuildingSite}s. Fields, farm tracks and
 * outlying farmsteads in the farmland ring around the core are described, not rasterised: the placer works them out
 * per column from the chunk's own terrain.
 */
public final class SettlementPlan {
    // ---- cell kinds -------------------------------------------------------------------------------------------------
    public static final byte NONE = 0, STREET = 1, SQUARE = 2, PLOT = 3, YARD = 4, GARDEN = 5, FENCE = 6, QUAY = 7,
            QUAY_EDGE = 8, BRIDGE = 9, JETTY = 10;
    // ---- street materials -------------------------------------------------------------------------------------------
    public static final byte DIRT_PATH = 0, GRAVEL = 1, COBBLE = 2, STONE_BRICK = 3, PACKED_MUD = 4, COARSE = 5,
            PLANKS = 6, SANDSTONE = 7;
    /** Street classes. */
    public static final int MAIN = 0, ARTERY = 1, LANE = 2, WATERFRONT = 3, TRACK = 4;

    /** A planned street: polyline with a graded walking level per vertex. */
    public static final class Street {
        public final int kind;
        public final float width;
        public final byte material;
        public final double[] xs, zs;
        public final int[] ys;
        /** Segment i (vertex i to i+1) is a bridge. */
        public final boolean[] bridge;
        public final boolean paved;

        Street(int kind, float width, byte material, boolean paved, double[] xs, double[] zs, int[] ys, boolean[] bridge) {
            this.kind = kind;
            this.width = width;
            this.material = material;
            this.paved = paved;
            this.xs = xs;
            this.zs = zs;
            this.ys = ys;
            this.bridge = bridge;
        }

        public double length() {
            double l = 0;
            for (int i = 1; i < xs.length; i++) l += Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
            return l;
        }
    }

    /**
     * Where a street leaves the built-up area, for the road network: position and walking level of the street's end,
     * the compass heading it leaves in (radians, 0 = +x/east, pi/2 = +z/south), its width and class.
     */
    public record RoadExit(int x, int z, int y, double heading, float width, int streetKind) {
    }

    /** Small things on the streets and yards (one column each). */
    public enum PropKind { LAMP, BENCH, TROUGH, HAY, CART, SIGNPOST, BARREL, FLOWERS, SMALL_TREE, BELL, MOORING_POST, STEPS, WELL_BUCKET }

    public record Prop(PropKind kind, int x, int z, int y, int dir) {
    }

    /** An outlying farmstead: a cluster of farm buildings around a yard, wholly inside one terrain tile. */
    public record Farmstead(int x, int z, int index, long seed) {
    }

    /** A farm track (2-3 wide, unpaved) from the village out into the fields; graded to the ground as it goes. */
    public record Track(double[] xs, double[] zs, float width) {
    }

    // ---- identity -------------------------------------------------------------------------------------------------
    public final SettlementIndex.Settlement settlement;
    /** Rejected sites (no water in dry country, too steep, wrong biome...): nothing is built. */
    public final boolean rejected;
    public final String reason;

    // ---- site -----------------------------------------------------------------------------------------------------
    public int centreX, centreZ, centreY;
    /** Final number of buildings aimed for and actually placed (counting buildings, not wells and stalls). */
    public int targetBuildings, placedBuildings;
    public int coreRadius, radius;
    /** Cells of the village proper (within {@link #VILLAGE_PAD} of anything built), set by the planner. */
    public long villageArea;
    /** Distance (blocks) from built cells within which open ground is village, not farmland. */
    public static final int VILLAGE_PAD = 5;
    public Palette palette;
    public float tAnn, hi, warmMonth, waterScore, flatScore, siteScore;
    public boolean riverSite, coastSite, hasQuay;
    /** Field boundary style: 0 hedge, 1 fence, 2 dry-stone wall, 3 ditch. */
    public int boundaryStyle;
    /** Crops by weight (FarmModel crop keys: wheat, potato, carrot, beetroot, pumpkin, melon). */
    public String[] crops = new String[0];
    public float[] cropWeights = new float[0];
    public boolean irrigate;

    // ---- grid -----------------------------------------------------------------------------------------------------
    public int gx0, gz0, gw, gh;
    public short[] ground, waterY, biome, streetY, owner;
    public byte[] kind, material, width;
    public static final short NO_WATER = Short.MIN_VALUE;

    public final List<Street> streets = new ArrayList<>();
    public final List<BuildingSite> buildings = new ArrayList<>();
    public final List<Prop> props = new ArrayList<>();
    public final List<RoadExit> exits = new ArrayList<>();
    public final List<Farmstead> farmsteads = new ArrayList<>();
    public final List<Track> tracks = new ArrayList<>();
    /** Lazily resolved farmstead buildings (from the farmstead's own tile), by farmstead index. */
    final ConcurrentHashMap<Integer, List<BuildingSite>> farmsteadSites = new ConcurrentHashMap<>();
    /** Quay statistics: edge cells, jetty cells, water cells built on. */
    public int quayEdgeCells, jettyCells, waterCellsBuilt;

    SettlementPlan(SettlementIndex.Settlement s, boolean rejected, String reason) {
        this.settlement = s;
        this.rejected = rejected;
        this.reason = reason;
    }

    // ---- grid access ----------------------------------------------------------------------------------------------
    public boolean inGrid(int x, int z) {
        return gw > 0 && x >= gx0 && z >= gz0 && x < gx0 + gw && z < gz0 + gh;
    }

    public int idx(int x, int z) {
        return (z - gz0) * gw + (x - gx0);
    }

    public byte kindAt(int x, int z) {
        return inGrid(x, z) ? kind[idx(x, z)] : NONE;
    }

    /** Whether column (x, z) is built on (streets, plots, yards, gardens, quays...) or within {@code pad} of it. */
    public boolean builtNear(int x, int z, int pad) {
        for (int dz = -pad; dz <= pad; dz++)
            for (int dx = -pad; dx <= pad; dx++) {
                byte k = kindAt(x + dx, z + dz);
                if (k != NONE) return true;
            }
        return false;
    }

    /**
     * Whether (x, z) is farmland: inside the (wobbly) footprint and more than {@link #VILLAGE_PAD} blocks from anything
     * built, so open ground between and behind the houses is farmed too (infields), not only the outer ring.
     */
    public boolean inFarmland(int x, int z) {
        double d = Math.hypot(x - centreX, z - centreZ);
        double wob = 1 + 0.12 * Math.sin(Math.atan2(z - centreZ, x - centreX) * 3 + settlement.seed() % 7);
        if (d >= radius * wob) return false;
        return d > (coreRadius + VILLAGE_PAD + 2) * wob || !builtNear(x, z, VILLAGE_PAD);
    }
}
