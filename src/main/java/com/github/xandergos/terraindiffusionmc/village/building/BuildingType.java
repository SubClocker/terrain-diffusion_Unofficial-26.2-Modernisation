package com.github.xandergos.terraindiffusionmc.village.building;

/**
 * Every kind of building a settlement or a road can hold, with the footprints reserved for it, where it is sited, and
 * how it wants its plot. The planner reserves a footprint of exactly {@link #width} x {@link #depth} blocks (in the
 * building's own frame: width along the street front, depth away from the street) for the size variant it picks; a
 * design must stay inside it (see {@link BuildingSite}). What a design looks like depends on the settlement's
 * {@link Tradition}; the footprints do not.
 *
 * <p>Size variants: index 0 is the smallest. A type with one size has one entry. The planner picks a variant by the
 * settlement's size and the room on the plot ({@link #variants}).
 *
 * <p><b>Front.</b> The footprint's row {@code lz = 0} is the building line. The front wall stands at
 * {@code lz = frontWall}; the rows before it lie under the eaves or a jetty and belong to the street (paved or planted by
 * the street's builder; a design puts no more there than a step, a bench or a pot).
 */
public enum BuildingType {
    // ---- dwellings -------------------------------------------------------------------------------------------------
    /** Small poor cottage of one or two rooms: village edge, hamlets, alone by the road. */
    COTTAGE(Siting.ANY, 9, sizes(9, 8, 9, 10, 11, 9, 8, 11, 13, 8, 11, 11), sleeps(1, 2, 2, 2, 2, 2), plot(1, 8, true, 'B')),
    /** The common house of the tradition, detached or joined to a neighbour, with a garden. */
    HOUSE(Siting.ANY, 7, sizes(11, 11, 13, 12, 16, 13, 19, 14), sleeps(2, 3, 3, 4), plot(2, 12, true, 'B')),
    /** Narrow, deep two-storey house between party walls, for closed street fronts. */
    ROW_HOUSE(Siting.NEAR_CENTRE, 7, sizes(7, 11, 8, 13, 9, 13), sleeps(2, 2, 3), plot(2, 8, true, 'B')),
    /** The same with a shop or workshop open to the street on the ground floor. */
    SHOP_HOUSE(Siting.MAIN_STREET, 7, sizes(7, 12, 9, 13), sleeps(1, 2), plot(2, 6, true, 'B')),
    /** Large two-storey house of a merchant or landlord. */
    HOUSE_TALL(Siting.NEAR_CENTRE, 8, sizes(15, 13, 19, 15, 13, 19, 17, 21, 21, 14), sleeps(3, 4, 3, 4, 4), plot(2, 10, true, 'B')),
    /** House behind a street wall with a roofed gate and a yard. The wall line is the front wall. */
    COURTYARD_HOUSE(Siting.NEAR_CENTRE, 7, sizes(15, 17, 19, 20), sleeps(3, 4), plot(1, 6, true, 'B')),
    /** Stone tower with a lower house against it (snowy mountains). */
    TOWER_HOUSE(Siting.ANY, 18, sizes(13, 13, 9, 9, 11, 15, 15, 13, 17, 15), sleeps(3, 2, 3, 3, 3), plot(1, 6, false, 'B')),
    /** Farmhouse of an outlying farmstead or the village edge. */
    FARMHOUSE(Siting.EDGE, 7, sizes(16, 13, 20, 15), sleeps(3, 4), plot(2, 12, false, 'B')),
    /** House and byre in line under one roof, long side away from the street. */
    CROFT(Siting.EDGE, 7, sizes(9, 15, 10, 18, 9, 13, 12, 17, 8, 15), sleeps(2, 2, 2, 2, 2), plot(1, 10, false, 'R')),
    /** Hut of a shepherd or forester, far from the villages. */
    HUT(Siting.ROADSIDE, 9, sizes(9, 9, 7, 7, 8, 10, 11, 9), sleeps(1, 1, 1, 1), plot(1, 0, false, (char) 0)),

    // ---- the closed streets of a town --------------------------------------------------------------------------------
    /**
     * House at a street corner, windows and shops on the front and on the side the second street runs along ({@link BuildingSite#side});
     * the two outer rows on both street sides lie under eaves or a jetty. Its back may touch a neighbour too ({@link BuildingSite#joinBack}).
     */
    CORNER_HOUSE(Siting.NEAR_CENTRE, 12, sizes(11, 11, 13, 13, 15, 13), sleeps(2, 3, 4), plot(2, 0, true, (char) 0)),
    /** Flats round one stair over shops, for several households; a yard behind. */
    TENEMENT(Siting.NEAR_CENTRE, 21, sizes(11, 13, 13, 15, 17, 17), sleeps(6, 9, 14), plot(2, 8, true, 'B')),
    /**
     * House over a public lane, which runs straight through it from front to back: three wide and three high, at {@code lx} 1 to 3 or,
     * with {@link BuildingSite#side} 'R', width - 4 to width - 2. The lane's paving is not touched.
     */
    PASSAGE_HOUSE(Siting.NEAR_CENTRE, 12, sizes(9, 11, 11, 13), sleeps(2, 3), plot(2, 0, true, (char) 0)),

    // ---- worship and civic -----------------------------------------------------------------------------------------
    /** What stands by a road to stop at: 0 an open chapel, 1 a light in a niche, 2 a chapel with a porch, 3 a round one, 4 a spring under a roof. */
    WAYSIDE_CHAPEL(Siting.ROADSIDE, 9, sizes(5, 7, 3, 3, 5, 9, 9, 10, 5, 5), sleeps(0), plot(1, 0, false, (char) 0)),
    /** Small chapel (hamlets and small villages). */
    CHAPEL(Siting.CENTRE, 15, sizes(9, 13, 7, 9, 9, 11, 9, 13), sleeps(0), plot(1, 6, false, (char) 0)),
    /** Parish church; the larger one stands in a walled churchyard. Fronts the square or the main street. */
    CHURCH(Siting.CENTRE, 40, sizes(11, 17, 13, 21, 15, 25, 19, 27, 21, 33), sleeps(0, 0, 0, 0, 0), plot(1, 0, false, (char) 0)),
    /** Church of a town, with aisles and a high tower: on the main square or beside it. */
    TOWN_CHURCH(Siting.SQUARE, 54, sizes(25, 41), sleeps(0), plot(1, 0, false, (char) 0)),
    /** The great church of a region, in one rich town only: on the main square, its towers seen from far away. */
    MINSTER(Siting.SQUARE, 74, sizes(33, 57), sleeps(0), plot(1, 0, false, (char) 0)),
    /** Village hall: on the square. */
    VILLAGE_HALL(Siting.SQUARE, 14, sizes(15, 13, 11, 11, 13, 16, 19, 14, 17, 17), sleeps(0), plot(2, 0, false, (char) 0)),
    /** Hall of a town, on the square: arcade with stalls, ledger, store and lock-up below, council room with its balcony above; bell or clock over it. */
    TOWN_HALL(Siting.SQUARE, 26, sizes(17, 15, 23, 19), sleeps(0, 0), plot(2, 0, false, (char) 0)),
    /** Covered market: a roof on posts or arches, open and walkable from every side; free on the square. */
    MARKET_HALL(Siting.SQUARE, 9, sizes(9, 13, 11, 17, 13, 11, 13, 13, 9, 9, 9, 19), sleeps(0), plot(0, 0, false, (char) 0)),
    /** Tavern: on the main street or the square. */
    TAVERN(Siting.MAIN_STREET, 8, sizes(13, 13, 17, 15, 13, 18, 15, 20, 20, 13), sleeps(2, 3, 2, 3, 3), plot(2, 8, true, 'B')),
    /** Wayside inn round a yard: house, coach gate, stables, well. */
    INN(Siting.ROADSIDE, 9, sizes(17, 19, 23, 23, 15, 16, 21, 18, 19, 15), sleeps(3, 4, 2, 4, 3), plot(1, 6, false, 'B')),
    /** Toll keeper's house: beside a bridge head or a village entrance. */
    TOLL_HOUSE(Siting.BRIDGE_HEAD, 9, sizes(7, 7, 9, 9, 7, 10, 11, 9), sleeps(1), plot(1, 4, false, (char) 0)),

    // ---- crafts ----------------------------------------------------------------------------------------------------
    SMITHY(Siting.MAIN_STREET, 9, sizes(11, 11, 9, 9, 13, 12, 17, 14, 9, 13), sleeps(1, 0, 1, 2, 1), plot(1, 4, false, 'F')),
    /** Communal bakehouse (oven house). */
    BAKEHOUSE(Siting.NEAR_CENTRE, 9, sizes(9, 9, 11, 10, 9, 12, 13, 12), sleeps(0), plot(1, 0, false, (char) 0)),
    SMOKEHOUSE(Siting.EDGE, 8, sizes(7, 7, 5, 6, 9, 7, 7, 10), sleeps(0), plot(1, 0, false, (char) 0)),
    /** Roofed wash-house round a basin: near water. */
    WASH_HOUSE(Siting.WATER_DOWNSTREAM, 7, sizes(9, 7, 7, 7, 13, 8, 11, 11), sleeps(0), plot(1, 0, false, 'F')),
    /** Tannery: by the water at the downstream edge (smell, water). */
    TANNERY(Siting.WATER_DOWNSTREAM, 9, sizes(11, 11, 13, 13, 17, 14), sleeps(1, 1, 2), plot(1, 0, false, 'B')),
    /** Woodcutter's yard: log piles, saw pit, shed; the edge facing woodland. */
    WOODCUTTER_YARD(Siting.EDGE_WOODLAND, 9, sizes(13, 13, 11, 11, 17, 14), sleeps(1, 1, 1), plot(1, 0, false, 'F')),
    /** Kilns (lime / pottery / charcoal): the edge of the village. */
    KILN(Siting.EDGE, 11, sizes(9, 9, 7, 7, 13, 9, 9, 16, 11, 11), sleeps(0), plot(1, 0, false, 'F')),
    /** Boat shed on the shore: its back, with the slip, touches the water. */
    BOAT_SHED(Siting.RIVER_BANK, 8, sizes(7, 11, 9, 13, 13, 12, 7, 8), sleeps(0), plot(1, 0, false, 'B')),

    // ---- farm buildings --------------------------------------------------------------------------------------------
    /** Granary; on tall posts in wet hills. */
    GRANARY(Siting.EDGE, 9, sizes(7, 7, 9, 9, 11, 7, 11, 10), sleeps(0), plot(1, 0, false, 'F')),
    /** Root cellar: dug into a bank, so it needs ground rising behind it ({@link Siting#SLOPE}). */
    ROOT_CELLAR(Siting.SLOPE, 5, sizes(5, 7, 7, 9, 9, 9), sleeps(0), plot(0, 0, false, 'F')),
    /** Threshing barn: cart doors in the long front, through to the back. */
    BARN(Siting.EDGE, 12, sizes(11, 15, 13, 19, 9, 10, 15, 12, 17, 15, 21, 16), sleeps(0), plot(1, 0, false, 'F')),
    /** Open hay barn or drying loft. */
    HAY_BARN(Siting.EDGE, 9, sizes(9, 9, 7, 7, 13, 9, 11, 13), sleeps(0), plot(1, 0, false, 'F')),
    STABLE(Siting.EDGE, 9, sizes(11, 11, 9, 8, 17, 9, 15, 14), sleeps(0), plot(1, 0, false, 'F')),
    COOP(Siting.EDGE, 5, sizes(7, 6, 5, 5, 10, 8), sleeps(0), plot(0, 0, false, 'F')),
    /** Garden shed or woodshed of a back yard. */
    SHED(Siting.PLOT, 5, sizes(5, 5, 7, 7, 5, 7, 10, 6), sleeps(0), plot(1, 0, false, 'F')),
    CART_SHED(Siting.PLOT, 6, sizes(9, 6, 6, 7, 13, 7), sleeps(0), plot(1, 0, false, 'F')),
    DOVECOTE(Siting.PLOT, 10, sizes(5, 5, 7, 7, 9, 9), sleeps(0), plot(1, 0, false, (char) 0)),
    /** Watermill: on a river or stream bank, the wheel side (its back) over the water. */
    WATERMILL(Siting.RIVER_BANK, 10, sizes(11, 11, 13, 13, 9, 11, 15, 12, 13, 15), sleeps(1), plot(1, 0, false, 'F')),
    /** Windmill: exposed higher ground at the edge; the sails turn before the front, above head height. */
    WINDMILL(Siting.HIGH_EDGE, 19, sizes(13, 13, 9, 11, 11, 13, 15, 15, 17, 17), sleeps(1), plot(3, 0, false, (char) 0)),

    // ---- industry: where rock, clay, timber or the sea give a living beside the fields ------------------------------------
    /** Mine with an adit: into a slope, the ground rising behind its yard; on level ground it brings its own mound. */
    MINE_ADIT(Siting.SLOPE, 9, sizes(11, 15, 15, 17, 13, 15), sleeps(0), plot(0, 0, false, 'F')),
    /** Mine with a shaft and winding gear, for level ground over ore. */
    MINE_SHAFT(Siting.EDGE, 12, sizes(13, 13, 15, 14), sleeps(0), plot(1, 0, false, 'F')),
    /** Smelting house with its slag heap: near a mine, away from the houses. */
    SMELTER(Siting.EDGE, 11, sizes(13, 11, 15, 15, 12, 9), sleeps(0), plot(1, 0, false, 'F')),
    /** Quarry in low benches. */
    QUARRY(Siting.EDGE, 7, sizes(15, 15, 17, 19, 13, 15, 19, 17), sleeps(0), plot(1, 0, false, 'F')),
    /** Clay pit, drying roof and brick kiln. */
    BRICKWORKS(Siting.EDGE, 9, sizes(15, 13, 17, 16, 15, 15), sleeps(0), plot(1, 0, false, 'F')),
    /** Pottery: workshop, wares and kiln under one roof. */
    POTTERY(Siting.EDGE, 9, sizes(11, 11, 9, 9, 13, 12, 16, 13), sleeps(1, 0, 1, 2), plot(1, 0, false, 'F')),
    /** Charcoal burners in the wood. */
    CHARCOAL_BURNERS(Siting.EDGE_WOODLAND, 6, sizes(13, 13, 12, 14, 17, 16), sleeps(1), plot(1, 0, false, 'F')),
    /** Sawmill: the wheel at its back stands over the water. */
    SAWMILL(Siting.RIVER_BANK, 10, sizes(13, 12, 15, 15, 11, 14, 17, 12), sleeps(0), plot(1, 0, false, 'F')),
    /** Peat cutting on wet, treeless ground. */
    PEAT_CUTTING(Siting.EDGE, 6, sizes(13, 9, 17, 10, 12, 12), sleeps(0), plot(1, 0, false, 'F')),
    /** Salt pans on a dry, warm shore. */
    SALT_PANS(Siting.RIVER_BANK, 7, sizes(15, 12, 19, 13, 12, 14), sleeps(0), plot(1, 0, false, 'F')),
    /** Racks for drying fish on a cold or windy shore. */
    FISH_RACKS(Siting.RIVER_BANK, 7, sizes(11, 8, 15, 9, 9, 11), sleeps(0), plot(1, 0, false, 'F')),
    /** Shed for nets and oars. */
    NET_SHED(Siting.RIVER_BANK, 9, sizes(7, 8, 12, 9, 8, 10), sleeps(0), plot(1, 0, false, 'F')),
    /** Warehouse of a trading place: the gable with the cart door and the hoist looks onto the quay. */
    WAREHOUSE(Siting.RIVER_BANK, 17, sizes(9, 13, 11, 15, 7, 12, 14, 13, 13, 17, 19, 12), sleeps(0), plot(1, 0, true, 'F')),

    // ---- guests and guards ------------------------------------------------------------------------------------------
    /** Large inn of a town, on the square: common room below, guest rooms on two or three floors. */
    HOTEL(Siting.SQUARE, 13, sizes(19, 15, 21, 16), sleeps(5, 6), plot(2, 6, false, 'B')),
    /** Gate over a street, which runs through it from front to back, five wide between the piers ({@code lx} 3 to 7). */
    GATEHOUSE(Siting.BRIDGE_HEAD, 17, sizes(11, 7), sleeps(0), plot(1, 0, false, (char) 0)),
    /** Watchtower with a look-out; the guard sleeps on the ground floor. */
    WATCHTOWER(Siting.HIGH_EDGE, 19, sizes(7, 7, 9, 9, 11, 10, 8, 8), sleeps(1), plot(1, 0, false, (char) 0)),
    /** Barracks round a drill yard. */
    BARRACKS(Siting.NEAR_CENTRE, 13, sizes(21, 17, 25, 19, 18, 18, 13, 8, 17, 9), sleeps(6, 6, 6, 4, 6), plot(1, 0, false, 'F')),
    /** Tents of a company behind ditch and palisade, on open ground away from the houses. */
    ARMY_CAMP(Siting.EDGE, 6, sizes(23, 21, 19, 21), sleeps(6), plot(0, 0, false, 'F')),

    // ---- lights for ships -------------------------------------------------------------------------------------------
    /** Light on a headland or a flat shore with its keepers' house and yard: the front looks inland, the back to the sea ({@link BuildingSite#light} sets the height). */
    LIGHTHOUSE(Siting.HIGH_EDGE, 72, sizes(23, 38, 27, 40, 23, 32, 21, 21, 19, 27, 15, 17, 31, 24), sleeps(2, 4, 2, 0, 1, 2, 0), plot(1, 0, false, (char) 0)),
    /** Small light on the head of a pier or beside a harbour mouth: a tower, a lantern house, a timber frame. */
    HARBOUR_LIGHT(Siting.RIVER_BANK, 40, sizes(17, 30, 15, 24, 13, 22), sleeps(0, 0, 0), plot(0, 0, false, (char) 0)),
    /** Tower on a rock in the sea with its rooms one above the other. Stands on masonry of its own, the ground level one block above the water, steps to the boat in front. */
    ROCK_LIGHT(Siting.RIVER_BANK, 66, sizes(21, 20, 23, 24), sleeps(1, 1), plot(0, 0, false, (char) 0)),
    /** Fire on a stone drum or a timber frame, on a poor coast. */
    BEACON(Siting.HIGH_EDGE, 18, sizes(7, 9, 7, 9, 13, 14), sleeps(0, 0, 0), plot(0, 0, false, (char) 0)),
    /** Short stone quay with steps and crane, or a slip with its boat: the front on the land, the ground level one block above the water. */
    LANDING(Siting.RIVER_BANK, 7, sizes(9, 13, 9, 13), sleeps(0, 0), plot(0, 0, false, (char) 0)),

    // ---- monasteries -------------------------------------------------------------------------------------------------
    /** Ranges of a monastery: two rows, two angles, two open yards, two closed ones, three garths beside a church. The front looks to the open side of the yard or to the church; {@link BuildingSite#side} 'C' leaves the yard to the planner. */
    CLOISTER(Siting.PLOT, 27, sizes(21, 12, 33, 12, 25, 23, 33, 29, 31, 25, 41, 33, 33, 31, 45, 43, 31, 25, 35, 29, 39, 33), sleeps(3, 5, 4, 6, 6, 8, 8, 12, 6, 8, 10), plot(1, 0, false, (char) 0)),
    /** Cells of monks who live by themselves: with a chapel under the same roof; a round hut of dry stones; one of a row behind a covered walk with a walled garden (joined left and right); two under one roof. */
    HERMITAGE(Siting.PLOT, 9, sizes(9, 12, 7, 7, 7, 13, 13, 9), sleeps(1, 1, 1, 2), plot(1, 0, false, (char) 0)),
    /** Gate in the wall of a monastery, the way through along the depth: an arch, a house over the way, a tower with a bell (the way left of its middle). */
    ABBEY_GATE(Siting.PLOT, 22, sizes(7, 5, 15, 9, 11, 9), sleeps(0, 1, 1), plot(0, 0, false, (char) 0)),
    /** Wine press, winery with casks, brewhouse, oil mill. */
    PRESS_HOUSE(Siting.EDGE, 11, sizes(11, 9, 15, 11, 15, 10, 11, 9), sleeps(0), plot(1, 0, false, 'F')),
    /** Hives on shelves under a lean-to, the front to the sun. */
    BEE_HOUSE(Siting.PLOT, 6, sizes(7, 4, 11, 4), sleeps(0), plot(0, 0, false, 'F')),

    // ---- street furniture with a footprint --------------------------------------------------------------------------
    MARKET_STALL(Siting.SQUARE, 3, sizes(3, 3, 5, 3), sleeps(0, 0), plot(0, 0, false, 'F')),
    WELL(Siting.SQUARE, 5, sizes(3, 3, 5, 5), sleeps(0, 0), plot(0, 0, false, (char) 0)),

    // ---- ranges for a garrison, in the ward of a castle or beside a gate; the planner never puts them at a street by itself ----
    /** Racks, chests and the grinding bench behind thick walls. */
    ARMOURY(Siting.PLOT, 9, sizes(9, 8, 11, 9, 7, 7), sleeps(0), plot(1, 0, true, (char) 0)),
    /** A small warm room for the watch. */
    GUARDROOM(Siting.PLOT, 8, sizes(7, 7, 9, 8, 8, 7), sleeps(1), plot(1, 0, true, (char) 0)),
    /** Burial ground at the edge of a village or beside its church: a plain yard, one with a chapel, a large one. {@link BuildingSite#settlementSize} says how far it has filled. */
    BURIAL_GROUND(Siting.EDGE, 9, sizes(13, 13, 15, 19, 21, 27), sleeps(0), plot(1, 0, false, (char) 0)),
    /** Chapel on the hill above a village, on natural ground that rises (or falls) up to ten blocks from the lane at its front, with a path of steps. */
    HILL_CHAPEL(Siting.HIGH_EDGE, 14, sizes(13, 25, 15, 27), sleeps(0), plot(0, 0, false, (char) 0)),
    /** Overgrown walls of an older church, alone some way outside a village; nobody lives or works there. */
    OLD_CHURCH(Siting.EDGE, 11, sizes(11, 17, 15, 23), sleeps(0), plot(0, 0, false, (char) 0));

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
        /** Plot whose back touches water (river, lake or shore). */
        RIVER_BANK,
        /** Near water, on the downstream / outer side. */
        WATER_DOWNSTREAM,
        /** Ground rising 2+ blocks behind the front. */
        SLOPE,
        /** On the open road between settlements. */
        ROADSIDE,
        /** Beside a bridge head or a village entrance. */
        BRIDGE_HEAD,
        /** In the yard or garden of another building. */
        PLOT
    }

    public final Siting siting;
    /** Clearance (blocks above ground level) emptied over the footprint before the design draws. */
    public final int height;
    private final int[][] sizes;
    /** Beds (villager homes) per size variant; workplaces have 0-1. */
    private final int[] beds;
    /** Row (lz) of the front wall: the rows before it lie under eaves or a jetty and are paved by the street. */
    public final int frontWall;
    /** Most rows of garden the design can fill behind the building ({@link BuildingSite#garden}); 0 = none. */
    public final int gardenMax;
    /** Whether neighbours may touch it left and right ({@link BuildingSite#joinLeft}). */
    public final boolean joinable;
    /** Local side that opens to a yard (cart doors, open shed fronts): 'F', 'B', 'L', 'R', or 0 for none. */
    public final char yardSide;

    BuildingType(Siting siting, int height, int[][] sizes, int[] beds, Plot plot) {
        this.siting = siting;
        this.height = height;
        this.sizes = sizes;
        this.beds = beds;
        this.frontWall = plot.frontWall;
        this.gardenMax = plot.gardenMax;
        this.joinable = plot.joinable;
        this.yardSide = plot.yardSide;
    }

    private record Plot(int frontWall, int gardenMax, boolean joinable, char yardSide) {
    }

    private static Plot plot(int frontWall, int gardenMax, boolean joinable, char yardSide) {
        return new Plot(frontWall, gardenMax, joinable, yardSide);
    }

    private static int[][] sizes(int... wd) {
        int[][] s = new int[wd.length / 2][];
        for (int i = 0; i < s.length; i++) s[i] = new int[]{wd[2 * i], wd[2 * i + 1]};
        return s;
    }

    private static int[] sleeps(int... n) {
        return n;
    }

    /** Number of size variants. */
    public int variants() {
        return sizes.length;
    }

    /**
     * The size that suits a place: {@code means} from 0 (a poor hamlet) to 1 (a rich town) picks from the smallest to the largest
     * ground plan, {@code die} (0 to 1) lets neighbours differ by a step or so.
     */
    public int sizeFor(double means, double die) {
        int n = sizes.length;
        if (n == 1) return 0;
        Integer[] by = new Integer[n];
        for (int i = 0; i < n; i++) by[i] = i;
        java.util.Arrays.sort(by, java.util.Comparator.comparingInt(i -> sizes[i][0] * sizes[i][1]));
        double span = Math.max(1.6, 0.6 * n);
        return by[(int) Math.max(0, Math.min(n - 1, Math.round(means * (n - 1) + (die - 0.5) * span)))];
    }

    /** Footprint width (along the front) of a size variant. */
    public int width(int variant) {
        return sizes[Math.min(variant, sizes.length - 1)][0];
    }

    /** Footprint depth (away from the street) of a size variant, without the garden. */
    public int depth(int variant) {
        return sizes[Math.min(variant, sizes.length - 1)][1];
    }

    /** Beds of a size variant (each gets a villager at generation). */
    public int beds(int variant) {
        return beds[Math.min(variant, beds.length - 1)];
    }

    /** Farm buildings: mostly at the farmland edge and in outlying farmsteads. */
    public boolean farm() {
        return switch (this) {
            case BARN, HAY_BARN, GRANARY, STABLE, COOP, FARMHOUSE, CROFT, CART_SHED -> true;
            default -> false;
        };
    }

    /** People live here (it has beds and stands for a household). */
    public boolean dwelling() {
        return switch (this) {
            case COTTAGE, HOUSE, ROW_HOUSE, SHOP_HOUSE, CORNER_HOUSE, TENEMENT, PASSAGE_HOUSE, HOUSE_TALL, COURTYARD_HOUSE, TOWER_HOUSE, FARMHOUSE, CROFT, HUT -> true;
            default -> false;
        };
    }

    /** Stands on foundations of its own in the water or on a rock, so its plot is not levelled for it. */
    public boolean ownGround() { return this == LIGHTHOUSE || this == HARBOUR_LIGHT || this == ROCK_LIGHT || this == LANDING || this == HILL_CHAPEL; }

    /** Counted as a building of the settlement's size (street furniture and yard sheds are not). */
    public boolean counts() {
        return this != MARKET_STALL && this != WELL && siting != Siting.PLOT;
    }
}
