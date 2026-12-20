package com.github.xandergos.terraindiffusionmc.village.building;

/**
 * Every kind of building a settlement can hold, with the footprints reserved for it and where in a settlement it is
 * sited. The planner reserves a footprint of exactly {@link #width} x {@link #depth} blocks (in the building's own
 * frame: width along the street front, depth away from the street) for the size variant it picks; a design must stay
 * inside it (see {@link BuildingSite}).
 *
 * <p>Size variants: index 0 is the smallest. A type with one size has one entry. The planner picks a variant by the
 * settlement's size and the room on the plot ({@link #variants}).
 */
public enum BuildingType {
    // ---- dwellings -------------------------------------------------------------------------------------------------
    /** Cottage, one room or two; the longhouse of the reference screenshots is variant 3. */
    HOUSE(Siting.ANY, 4, new int[][]{{9, 8}, {11, 8}, {13, 9}, {15, 9}}, 2, 2, 3, 3),
    /** Two-storey town house, stone ground floor and timber upper floor; larger villages, near the centre. */
    HOUSE_TALL(Siting.NEAR_CENTRE, 7, new int[][]{{10, 9}, {12, 10}}, 2, 3),
    /** Farmhouse of an outlying farmstead or the village edge. */
    FARMHOUSE(Siting.EDGE, 4, new int[][]{{11, 9}, {13, 10}}, 2, 3),

    // ---- worship and civic -----------------------------------------------------------------------------------------
    /** Small chapel (hamlets and small villages). */
    CHAPEL(Siting.CENTRE, 7, new int[][]{{7, 11}}, 0),
    /** Parish church: nave, chancel, west tower; fronts the square or the main street. */
    CHURCH(Siting.CENTRE, 18, new int[][]{{11, 21}, {17, 27}}, 0, 0),
    /** Village hall / moot hall: on the square. Bell of the village (meeting point). */
    VILLAGE_HALL(Siting.SQUARE, 9, new int[][]{{13, 11}}, 0),
    /** Tavern / inn with a yard: on the main street or the square. */
    TAVERN(Siting.MAIN_STREET, 8, new int[][]{{13, 12}, {15, 13}}, 2, 3),

    // ---- crafts ----------------------------------------------------------------------------------------------------
    SMITHY(Siting.MAIN_STREET, 6, new int[][]{{11, 9}}, 1),
    /** Communal bakehouse (oven house). */
    BAKEHOUSE(Siting.NEAR_CENTRE, 5, new int[][]{{7, 7}}, 0),
    SMOKEHOUSE(Siting.EDGE, 5, new int[][]{{5, 7}}, 0),
    /** Tannery: by the water at the downstream edge (smell, water). */
    TANNERY(Siting.WATER_DOWNSTREAM, 5, new int[][]{{9, 9}}, 1),
    /** Woodcutter's yard: log piles, saw pit, shed; the edge facing woodland. */
    WOODCUTTER_YARD(Siting.EDGE_WOODLAND, 5, new int[][]{{11, 11}}, 1),
    /** Kilns (lime / pottery / charcoal): the edge of the village. */
    KILN(Siting.EDGE, 6, new int[][]{{7, 7}}, 0),

    // ---- farm buildings --------------------------------------------------------------------------------------------
    GRANARY(Siting.EDGE, 6, new int[][]{{7, 7}, {9, 9}}, 0),
    /** Root cellar: dug into a bank, so it needs ground rising behind it ({@link Siting#SLOPE}). */
    ROOT_CELLAR(Siting.SLOPE, 3, new int[][]{{5, 5}}, 0),
    BARN(Siting.EDGE, 9, new int[][]{{11, 15}, {13, 19}}, 0),
    STABLE(Siting.EDGE, 6, new int[][]{{9, 11}}, 0),
    COOP(Siting.EDGE, 3, new int[][]{{5, 5}}, 0),
    /** Watermill: on a river or stream bank, the wheel side over the water. */
    WATERMILL(Siting.RIVER_BANK, 8, new int[][]{{9, 9}}, 1),
    /** Windmill: exposed higher ground at the edge. */
    WINDMILL(Siting.HIGH_EDGE, 14, new int[][]{{9, 9}}, 1),

    // ---- street furniture with a footprint --------------------------------------------------------------------------
    MARKET_STALL(Siting.SQUARE, 3, new int[][]{{3, 3}}, 0),
    WELL(Siting.SQUARE, 4, new int[][]{{3, 3}}, 0);

    /** Where in a settlement a type is sited (the planner's rule; see {@code SettlementPlanner}). */
    public enum Siting {
        /** Anywhere along a street. */
        ANY,
        /** Within the inner half of the built-up radius. */
        NEAR_CENTRE,
        /** Facing the square, else the main street next to the centre. */
        CENTRE,
        /** On the square (else beside the main street at the centre). */
        SQUARE,
        /** Along the main street. */
        MAIN_STREET,
        /** Outer third of the built-up area, along arteries and lanes. */
        EDGE,
        /** Edge, on the side where the ground is wooded. */
        EDGE_WOODLAND,
        /** Edge, on the highest open ground. */
        HIGH_EDGE,
        /** Plot whose back touches fresh water (river or lake). */
        RIVER_BANK,
        /** Near water, on the downstream / outer side. */
        WATER_DOWNSTREAM,
        /** Ground rising 2+ blocks behind the front. */
        SLOPE
    }

    public final Siting siting;
    /** Clearance (blocks above ground level) the placer empties over the footprint before the design draws. */
    public final int height;
    private final int[][] sizes;
    /** Beds (villager homes) per size variant; workplaces have 0-1. */
    private final int[] beds;

    BuildingType(Siting siting, int height, int[][] sizes, int... beds) {
        this.siting = siting;
        this.height = height;
        this.sizes = sizes;
        this.beds = beds;
    }

    /** Number of size variants. */
    public int variants() {
        return sizes.length;
    }

    /** Footprint width (along the front) of a size variant. */
    public int width(int variant) {
        return sizes[Math.min(variant, sizes.length - 1)][0];
    }

    /** Footprint depth (away from the street) of a size variant. */
    public int depth(int variant) {
        return sizes[Math.min(variant, sizes.length - 1)][1];
    }

    /** Beds of a size variant (each gets a villager at generation). */
    public int beds(int variant) {
        return beds[Math.min(variant, beds.length - 1)];
    }

    /** Farm buildings: mostly at the farmland edge and in outlying farmsteads. */
    public boolean farm() {
        return this == BARN || this == GRANARY || this == STABLE || this == COOP || this == FARMHOUSE;
    }

    /** Counted as a building of the settlement's size (street furniture is not). */
    public boolean counts() {
        return this != MARKET_STALL && this != WELL;
    }
}
