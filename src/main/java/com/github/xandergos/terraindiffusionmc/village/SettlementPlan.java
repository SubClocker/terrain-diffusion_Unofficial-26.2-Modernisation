package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.ArrayList;
import java.util.List;

/**
 * The whole layout of one settlement, planned once from the seed and the finished terrain of its site
 * ({@link SettlementPlanner}) and then drawn chunk by chunk ({@link SettlementPlacer}). All coordinates are block
 * coordinates in the settlement's own frame ({@link SettlementIndex.Settlement}: canonical on planet worlds; add
 * {@link SettlementIndex.Placed#shiftX} for the caller's frame).
 *
 * <p>What stands on streets, squares, quays and in yards is drawn into {@link #work} when the plan is made. Buildings are
 * {@link BuildingSite}s. The fields around the village are described, not drawn: the placer works them out per column
 * from the chunk's own ground.
 */
public final class SettlementPlan {
    /** How a settlement grew, chosen from its ground, water and size. */
    public enum Form {
        /** A handful of houses along a road, gardens between them. */
        HAMLET,
        /** Two rows along one street. */
        STREET,
        /** Round a grazed green. */
        GREEN,
        /** Lanes round a market square with the church. */
        SQUARE,
        /** Along the contours of a hillside, stepped paths between the lanes. */
        HILL,
        /** From a square down to a quay. */
        PORT,
        /** On both banks of a river, grown at its crossing. */
        BRIDGE,
        /** Founded and measured out: straight streets, a market in the middle. */
        PLANNED
    }

    /** Direction of the field net (radians), and whether it follows a slope. */
    public double fieldAngle;
    public boolean fieldSlope;
    /** The land it works. */
    Land land = Land.NONE;
    /** Workshops, camps and guard posts that others draw and man. */
    public Trades.Marks trades = Trades.Marks.NONE;
    /** Where wagons stop: level ground beside a main road, 5 by 12 blocks. {@code heading}: along the road, inwards. */
    public record Stand(double x, double y, double z, double heading) {
    }

    public final List<Stand> stands = new ArrayList<>();

    /**
     * A square: its corners clockwise, its walking level in the middle, with which entry of the history it was laid out, and
     * how far it has come. {@code stage}: 0 grass and trodden earth, 1 gravel, 2 field stones where people walk, 3 cobbles
     * with a gutter, 4 laid patterns, 5 the finest; {@code upkeep}: 0 let go to 1 well kept. What it looks like follows from
     * these two, its seed and the tradition of the place; {@code look} names paving, monument, edge, trees and use.
     */
    public record Square(String kind, double[] xs, double[] zs, int x, int y, int z, int area, int stage, double upkeep, int age, List<String> look) {
    }

    public final List<Square> squares = new ArrayList<>();

    /** A quay: how it is built, its length, its stage of development and upkeep as with a square, and what goes on along it. */
    public record Waterfront(String kind, int length, int stage, double upkeep, List<String> reaches) {
    }

    public final List<Waterfront> waterfronts = new ArrayList<>();
    /** Present entry of its history. */
    public int entries;

    /**
     * One entry of the history: its number, why, what was pulled down for it and what was built. The reasons are "founded"
     * for public buildings, workshops and farm buildings, "new house", "front divided", "built anew", "moved out", "back of
     * a plot built over", "a house gave way" and "two houses gave way".
     */
    public record Entry(int number, String why, List<BuildingSite> gone, List<BuildingSite> came) {
    }

    /** All entries up to the present one, then the few that will come next. */
    public final List<Entry> history = new ArrayList<>();

    /** A street of the village (for people who walk it), and with which entry of the history it was laid. */
    public record Street(int rank, double[] xs, double[] zs, double[] ys, long link, int age) {
    }

    public final SettlementIndex.Settlement settlement;
    /** Sites that can hold no village (too steep, no water in dry country, wrong biome...): only the roads that meet there are built. */
    public final boolean rejected;
    public final String reason;

    public String name = "";
    public Form form = Form.HAMLET;
    public int centreX, centreZ, centreY;
    /** Final number of buildings aimed for and actually placed (counting buildings, not wells and stalls). */
    public int targetBuildings, placedBuildings;
    public int coreRadius, radius;
    public Palette palette;
    /** What its streets, walls and bridges are built from. */
    Palette works;
    /** How well grain and hay grow at this height. */
    public SiteClimate.Growth growth = new SiteClimate.Growth(1, 1, 18);
    public float tAnn, hi, warmMonth, waterScore, flatScore, siteScore;
    public boolean riverSite, coastSite, hasQuay;
    /** Field boundary style: 0 hedge, 1 fence, 2 dry-stone wall, 3 ditch. */
    public int boundaryStyle;
    /** Crops by weight (FarmModel crop keys: wheat, potato, carrot, beetroot, pumpkin, melon). */
    public String[] crops = new String[0];
    public float[] cropWeights = new float[0];
    public boolean irrigate;

    /** The planned area: what each column is used for ({@link Layout}'s kinds). */
    int gx0, gz0, gw, gh;
    byte[] kind = new byte[0];
    /** The parcel of each column: 1 + the building's number, 0 for none. */
    short[] parcel = new short[0];
    /** With which entry each column was taken: 0 from the beginning. */
    short[] age = new short[0];
    /** Ground of {@link #next}: open, but nothing lasting belongs on it. */
    boolean[] reserved = new boolean[0];
    /** Natural walking level of the planned area. */
    short[] ground = new short[0];
    Overlay.Baked work = Overlay.Baked.NONE;

    public final List<Street> streets = new ArrayList<>();
    public final List<BuildingSite> buildings = new ArrayList<>();
    /** What will be built next if the settlement grows, in this order; their ground is kept open. */
    public final List<BuildingSite> next = new ArrayList<>();
    /** Bridges in the settlement, by kind (for tools). */
    public final List<String> bridges = new ArrayList<>();
    /** Notes of the planner on what it could not do (for tools). */
    public final List<String> notes = new ArrayList<>();

    /** Distance (blocks) from built cells within which open ground is village, not farmland. */
    static final int VILLAGE_PAD = 4;

    SettlementPlan(SettlementIndex.Settlement s, boolean rejected, String reason) {
        this.settlement = s;
        this.rejected = rejected;
        this.reason = reason;
    }

    boolean inGrid(int x, int z) {
        return x >= gx0 && z >= gz0 && x < gx0 + gw && z < gz0 + gh;
    }

    int groundAt(int x, int z) {
        return ground[(z - gz0) * gw + (x - gx0)];
    }

    public byte kindAt(int x, int z) {
        return inGrid(x, z) ? kind[(z - gz0) * gw + (x - gx0)] : Layout.NONE;
    }

    /** Whether column (x, z) is built on (streets, plots, yards, gardens, quays...) or within {@code pad} of it. */
    public boolean builtNear(int x, int z, int pad) {
        for (int dz = -pad; dz <= pad; dz++)
            for (int dx = -pad; dx <= pad; dx++) if (kindAt(x + dx, z + dz) != Layout.NONE) return true;
        return false;
    }

    /** Whether (x, z) is worked land, more than {@link #VILLAGE_PAD} blocks from anything built. */
    public boolean inFarmland(int x, int z) {
        return !rejected && land.at(x, z) != null && !builtNear(x, z, VILLAGE_PAD);
    }
}
