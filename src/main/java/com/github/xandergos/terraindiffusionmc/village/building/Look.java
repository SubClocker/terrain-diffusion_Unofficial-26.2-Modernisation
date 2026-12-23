package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;

/**
 * The materials and habits of one building: what its {@link Tradition} uses for each part, in the local stone and
 * timber, varied by wealth and age. A poor house keeps bare timber and old tiles, a rich one has fresh limewash, new tiles and
 * painted shutters; within one house everything is of a piece.
 */
final class Look {
    /** How a wall is built. */
    enum Wall {
        /** Rubble with squared quoins. */
        STONE,
        /** Fine dark timber lattice filled with stone and lime. */
        LATTICE,
        /** Boards between corner posts. */
        BOARDS,
        /** Limewashed frame, posts and rails showing. */
        PLASTER,
        /** The same with brick fillings and more timber. */
        BRICK,
        /** Lying logs with crossed ends at the corners. */
        LOGS,
        /** Whitewashed clay, all in one, over a coloured foot. */
        LIME,
        /** Mud brick with peg-like beam ends below the parapet. */
        MUD,
        /** Bamboo matting between posts. */
        WEAVE,
        /** Sods laid in courses on a stone foot, thick and nearly without windows; the front may be boarded. */
        TURF
    }

    final Frame f;
    final Kit k;
    final Palette p;
    final Tradition t;
    /** 0 poor, 1 common, 2 rich; and 0 new .. 1 old. */
    final int wealth;
    final double age;
    /** State of repair: 0 falling down, 1 neglected, 2 kept, 3 just done up. */
    final int repair;

    /** Walls of the ground floor, of the floors above, and of a single-storey house. */
    Wall below = Wall.STONE, above, single;
    /** Half blocks of roof rise per row (1 or 2), eaves in blocks; flat roof with a parapet; how often the roof is hipped. */
    int pitch = 1, eave = 2;
    boolean flat;
    double hip, half;

    Paint stone, quoin, plinth;
    /** Stones over openings, where walls crack first. */
    Paint lintel;
    BlockState stoneStair, stoneSlab, stoneWall;
    String frameWood, boardWood;
    BlockState post, board, boardStair, boardSlab, fence, gate, trap, door, plate, log;
    Paint infill, boards;
    BlockState infillSlab;
    /** The lattice one cell before the infill, or null. */
    BlockState lattice;
    BlockState pane, bars;
    Cover tile;
    Paint floor, floorUp;
    /** Chimney: body, slender part, cap; no chimneys in hot countries. */
    Paint chimney;
    /** Stone under and before an open fire. */
    Paint hearth;
    BlockState chimneyShaft, chimneyCap;
    boolean smoke = true;
    /** Outdoor temperature of a cold winter day (degrees), from which the size of a fireplace follows. */
    int winter = 20;
    /** Whether the fires burn when the place is first seen. */
    boolean lit;
    /** Closed stoves instead of open fires in the winter room. */
    boolean stove;
    /** What is laid on the boards over the uppermost rooms against the cold, or null. */
    BlockState packing, covering;
    /** Chimney head: 0 slab on a slender shaft, 1 plain stack, 2 tile on corner stones, 3 stack with a pot. */
    int stack;
    String cloth;
    /** Brackets under jetties (upturned stairs), shutters, the blank wall against a neighbour, the foot of a limed wall. */
    BlockState bracket, shutter;
    Paint party, foot;
    /** A course of bricks laid level through the rubble walls above the openings. */
    Paint courses;
    /** Frame of a plastered wall: 0 posts between the windows, 1 corner posts only, 2 posts and a rail under the windows. */
    int framing;
    /** The gables of a plastered house are boarded. */
    boolean gableBoards;
    /** Upturned stairs at the head of pillars; whether the posts of a gallery carry timber heads. */
    BlockState arch;
    boolean galleryArch;

    Look(Frame f) {
        this.f = f;
        this.k = f.k;
        this.p = k.p;
        this.t = p.tradition();
        double w = k.roll(1);
        wealth = k.s.wealth() >= 0 ? Math.min(2, k.s.wealth()) : switch (k.s.type()) {
            case COTTAGE, HUT, SHED, COOP, CROFT -> 0;
            case HOUSE_TALL, COURTYARD_HOUSE, VILLAGE_HALL, TOWN_HALL, INN, HOTEL -> 2;
            default -> w < 0.25 ? 0 : w < 0.78 ? 1 : 2;
        };
        double years = k.roll(2);
        boolean house = switch (k.s.type()) { case COTTAGE, HUT, CROFT, HOUSE, HOUSE_TALL, ROW_HOUSE, SHOP_HOUSE, CORNER_HOUSE, TENEMENT, PASSAGE_HOUSE, FARMHOUSE, SHED, COOP -> true; default -> false; };
        double poor = 0.06 * (2 - wealth);   // people without money mend later
        repair = k.s.repair() >= 0 ? Math.min(3, k.s.repair()) : years < 0.15 ? 3 : !house || years < 0.95 - poor ? 2 : years < 0.985 ? 1 : 0;
        age = switch (repair) { case 3 -> 0.35 * years; case 2 -> years; case 1 -> 0.55 + 0.45 * years; default -> 0.8 + 0.2 * years; };
        cloth = pick(3, "red", "white", "brown", "green", "blue", "yellow", "light_gray", "cyan", "orange");
        k.bed = B(cloth + "_bed");
        switch (t) {
            case WET_HILLS -> wetHills();
            case COAST -> coast();
            case INLAND -> inland();
            case HIGHLAND -> highland();
            case STEPPE -> steppe();
            case BOREAL -> boreal();
            case DESERT -> desert();
            case SAVANNA -> savanna();
            case TROPICS -> tropics();
            case NORTH_COAST -> northCoast();
        }
        rank();
        lit = smoke && repair > 0 && switch (t) { case COAST, WET_HILLS -> chance(90, 0.55); case INLAND -> chance(90, 0.8); default -> true; };
        if (t == Tradition.BOREAL || t == Tradition.HIGHLAND || t == Tradition.NORTH_COAST) { packing = B("moss_block"); covering = B("moss_carpet"); }
        else if (t == Tradition.STEPPE) { packing = B("hay_block"); covering = B("yellow_carpet"); }
        winter = switch (t) { case BOREAL -> -12; case HIGHLAND -> -7; case STEPPE -> -5; case NORTH_COAST -> -3; case INLAND -> -1; case WET_HILLS, COAST -> 4; default -> 20; };
        stove = t == Tradition.BOREAL || t == Tradition.STEPPE;
        stack = switch (t) {
            case WET_HILLS, COAST -> pick(4, 0, 0, 2);
            case INLAND -> pick(5, 0, 2, 2, 3);
            case STEPPE -> pick(6, 1, 1, 3);
            default -> pick(7, 1, 1, 2);
        };
        if (bracket == null) bracket = B(frameWood + "_stairs");
        if (shutter == null) shutter = trap;
        calm();
        if (party == null) party = infill == null || above == Wall.LATTICE || above == Wall.STONE ? stone : infill;
        if (single == null) single = above;
        if (foot == null) foot = plinth;
        arch = above == Wall.LIME ? B("smooth_quartz_stairs") : p.dressedStairs();
        if (above == Wall.MUD) arch = B(name(infill.at(0, 0, 0)).contains("sandstone") ? "smooth_sandstone_stairs" : "mud_brick_stairs");
        framing = pick(40, 0, 0, 1, 2);
        gableBoards = chance(41, 0.45);
        galleryArch = chance(42, 0.5);
        hearth = Frame.plain(t == Tradition.COAST || t == Tradition.INLAND || t == Tradition.STEPPE ? B("bricks") : p.dressed());
    }

    // ================================================================================================= shared parts

    /** Frame timber and everything sawn from it. */
    private void timber(String frame, String boardsOf) {
        frameWood = frame;
        boardWood = boardsOf;
        boolean bamboo = frame.equals("bamboo");
        post = B(bamboo ? "bamboo_block" : "stripped_" + frame + "_log");
        log = B(bamboo ? "bamboo_block" : frame + "_log");
        fence = B(frame + "_fence");
        gate = B(frame + "_fence_gate");
        trap = B(frame + "_trapdoor");
        door = B(frame + "_door");
        plate = B(frame + "_pressure_plate");
        board = B(boardsOf + "_planks");
        boardStair = B(boardsOf + "_stairs");
        boardSlab = B(boardsOf + "_slab");
        boards = Frame.plain(board);
        floor = Frame.plain(board);
        floorUp = Frame.plain(board);
        infill = boards;
        infillSlab = boardSlab;
    }

    /** Rubble of the local rock and squared quoins, weathered by age, upkeep and damp ({@link Stonework}). */
    private void rubble() {
        stone = weathered(Stonework.Use.RUBBLE, Stonework.Form.FULL, 0);
        plinth = stone;
        quoin = weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0.3);
        lintel = weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0.9);
        stoneStair = p.rubbleStairs();
        stoneSlab = p.rubbleSlab();
        stoneWall = p.rubbleWall();
    }

    /** Masonry at its place in the world; {@code weak}: more cracks (corners, beside openings). */
    Paint weathered(Stonework.Use use, Stonework.Form form, double weak) {
        double upkeep = switch (repair) { case 3 -> 1; case 2 -> 0.2 + 0.35 * wealth; case 1 -> 0.1; default -> 0; };
        return (x, y, z) -> {
            Direction out = k.world(f.looks);
            boolean roof = use == Stonework.Use.TILE;
            double damp = Stonework.damp(p, roof ? 1 : Math.max(0, y), out, !roof && y >= 2 && !flat, 99) * (roof ? (0.03 + 0.97 * age * age) * f.gather : 0.12 + 0.88 * age) * (1.1 - 0.35 * upkeep);
            double wear = Math.max(Stonework.wear(age, upkeep, y <= 0), weak * age);
            return Stonework.block(p, use, form, k.worldX(x, z), k.s.groundY() + y, k.worldZ(x, z), roof ? f.rim ? 0 : 1 : Math.max(0, y), damp, wear);
        };
    }

    private boolean chance(int choice, double q) { return k.roll(choice) < q; }

    @SafeVarargs
    private <T> T pick(int choice, T... a) { return a[(int) (k.roll(choice) * a.length)]; }

    static String name(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
    }

    /** Roof covering from a stem that has slabs and stairs, with a share of others. */
    private Cover cover(String stem, String full, BlockState soffit, Object... others) {
        Object[] a = others.clone(), b = others.clone();
        for (int i = 0; i < a.length; i += 2) { a[i] = others[i] + "_slab"; b[i] = others[i] + "_stairs"; }
        return new Cover(f.mix(stem + "_slab", a), f.mix(stem + "_stairs", b), Frame.plain(B(full)), soffit);
    }

    /** The same with barge boards of another wood along the gables. */
    private Cover bargeboards(Cover c, String wood) {
        return new Cover(c.slab(), c.stair(), c.full(), c.soffit(),
                new Cover(Frame.plain(B(wood + "_slab")), Frame.plain(B(wood + "_stairs")), Frame.plain(B(wood + "_planks")), c.soffit()));
    }

    /** Reed or straw: grey-gold, paler when new. */
    private Cover thatch(BlockState soffit) {
        return age < 0.25 ? cover("birch", "birch_planks", soffit) : cover("oak", "oak_planks", soffit);
    }

    /** Clay tiles as they weather: patches of paler and browner ones, moss on the shaded side where it is wet. */
    private Cover clay(BlockState soffit) {
        return new Cover(weathered(Stonework.Use.TILE, Stonework.Form.SLAB, 0), weathered(Stonework.Use.TILE, Stonework.Form.STAIRS, 0), weathered(Stonework.Use.TILE, Stonework.Form.FULL, 0), soffit);
    }

    /** Tiled roof: weathered brick red, or fresh orange tiles on a new rich house. */
    private void tiles(BlockState soffit) {
        boolean fresh = wealth == 2 && repair > 1 && (age < 0.3 || chance(55, 0.6));
        double q = k.roll(52), shingled = switch (t) { case WET_HILLS -> 0.75; case COAST -> 0.6; default -> 0.55; };   // the poor split their own shingles
        tile = fresh ? cover("waxed_cut_copper", "waxed_cut_copper", soffit)
                : wealth == 0 && q < shingled ? cover(q < shingled / 2 ? "spruce" : "dark_oak", q < shingled / 2 ? "spruce_planks" : "dark_oak_planks", soffit)
                : clay(soffit);
    }

    /** Limewash, mostly white, in some houses tinted with earth colours: {plaster, slab that goes with it}. */
    private void wash(int choice, String... tints) {
        double q = k.roll(choice), plain = wealth == 2 ? 0.25 : 0.5;   // colour costs money
        int i = (int) (Math.max(0, q - 0.5) / 0.5 * tints.length);
        if (q < plain || wealth == 0) { infill = q < 0.25 ? f.mix("calcite", "smooth_quartz", 18) : f.mix("smooth_quartz", "calcite", 6 + age * 14); infillSlab = B("smooth_quartz_slab"); }
        else { infill = Frame.plain(B(tints[i])); infillSlab = B(tints[i].endsWith("sandstone") ? tints[i] + "_slab" : "smooth_quartz_slab"); }
    }

    /** Painted shutters in some houses. */
    private void paint(int choice, double share, String... woods) {
        double q = k.roll(choice);
        if (q < share && wealth > 0) shutter = B(woods[(int) (q / share * woods.length)] + "_trapdoor");
    }

    /** Plain boards are the rule, red ones are seen now and then, blue-green ones at one house in twenty: their pierced pattern is restless in a row. */
    private void calm() {
        double q = k.roll(58);
        if (!(shutter.is(B("warped_trapdoor").getBlock()) && q > 0.15) && !(shutter.is(B("mangrove_trapdoor").getBlock()) && q > 0.4)) return;
        shutter = B(pick(59, "spruce", "oak", "dark_oak", "birch") + "_trapdoor");
        if (door.is(B("warped_door").getBlock())) door = B(frameWood + "_door");
    }

    private void glass(boolean white) {
        pane = B(white ? "white_stained_glass_pane" : "glass_pane");
        bars = B("iron_bars");
    }

    private void chimneys(String body, String wall, String cap) {
        chimney = Frame.plain(B(body));
        chimneyShaft = B(wall);
        chimneyCap = B(cap);
    }

    /** What money shows from the street: rough corners and bare wood in a poor house, squared stone and painted shutters in a rich one. */
    private void rank() {
        boolean painted = t == Tradition.COAST || t == Tradition.INLAND || t == Tradition.HIGHLAND;
        if (wealth == 0 && quoin != null && infill != null && (painted || t == Tradition.WET_HILLS)) quoin = stone;
        if (wealth < 2 || !painted) return;
        if (shutter == null) shutter = B(pick(53, "warped", "mangrove", "warped", "mangrove", "pale_oak") + "_trapdoor");
        if (chance(54, 0.6)) stone = weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0);
        if (t == Tradition.COAST && above == Wall.BOARDS && chance(56, 0.65)) { board = B(pick(57, "pale_oak_planks", "pale_oak_planks", "birch_planks")); boards = Frame.plain(board); }   // painted clapboards
    }

    // ================================================================================================= traditions

    private void wetHills() {
        timber("dark_oak", "spruce");
        rubble();
        double wall = k.roll(480);
        above = wall < 0.68 ? Wall.LATTICE : wall < 0.9 ? Wall.BOARDS : Wall.STONE;
        single = chance(8, 0.6) ? Wall.LATTICE : Wall.BOARDS;
        hip = 0.72; half = 0.16;
        boolean white = wealth > 0 && chance(9, 0.75);
        if (white) {
            stone = f.mix("polished_diorite", "diorite", 16 + age * 14);
            plinth = p.rock() == com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.LIMESTONE ? stone : plinth;
            quoin = lintel = Frame.plain(B("polished_diorite"));
            stoneStair = B("diorite_stairs");
            stoneSlab = B("diorite_slab");
            stoneWall = B("diorite_wall");
        }
        double fill = k.roll(43);
        lattice = B(fill < 0.5 ? "ladder" : "dark_oak_fence");   // close-set thin timbers or a stronger grid
        infill = fill % 0.5 < 0.35 ? f.mix("smooth_quartz", "calcite", 20 + age * 30) : f.mix("diorite", "calcite", 30);   // limed, or the bare stones in their mortar
        infillSlab = B("smooth_quartz_slab");
        glass(chance(10, 0.6));
        tiles(B("dark_oak_slab"));
        chimneys(white ? "polished_diorite" : "stone_bricks", white ? "diorite_wall" : "stone_brick_wall", "brick_slab");
    }

    private void coast() {
        timber("dark_oak", "dark_oak");
        rubble();
        above = chance(11, 0.8) ? Wall.BOARDS : Wall.PLASTER;
        if (k.roll(480) > 0.88) above = Wall.STONE;
        if (above == Wall.PLASTER) wash(44, "smooth_sandstone", "white_terracotta", "smooth_sandstone", "pink_terracotta");
        else if (chance(45, 0.35)) { board = B(pick(46, "spruce_planks", "spruce_planks", "stripped_dark_oak_wood")); boards = Frame.plain(board); boardSlab = B("spruce_slab"); }
        single = chance(12, 0.5) ? Wall.STONE : Wall.BOARDS;
        hip = 0.36; half = 0.14;
        paint(47, 0.35, "spruce", "warped", "mangrove", "spruce");
        glass(chance(13, 0.35));
        tiles(B("spruce_slab"));
        chimneys("bricks", "brick_wall", "brick_slab");
        floor = floorUp = Frame.plain(B("spruce_planks"));
        boardStair = B("spruce_stairs");
        party = f.mix("cobblestone", "bricks", 22, "andesite", 15);
        if (chance(14, 0.45)) courses = f.mix("bricks", "granite", 12);
    }

    private void inland() {
        timber(chance(15, 0.7) ? "dark_oak" : "spruce", "spruce");
        rubble();
        above = wealth == 0 || chance(16, 0.25) ? Wall.BRICK : Wall.PLASTER;
        if (above == Wall.BRICK) { infill = f.mix("bricks", "granite", 8 + age * 10); infillSlab = B("brick_slab"); }
        else wash(48, "smooth_sandstone", "white_terracotta", "smooth_sandstone", "white_terracotta", "pink_terracotta");
        hip = 0.55; half = 0.2;
        glass(false);
        tiles(B("spruce_slab"));
        chimneys("bricks", "brick_wall", "brick_slab");
        paint(17, 0.5, "warped", "mangrove", "spruce", "oak");
    }

    private void highland() {
        timber("spruce", "spruce");
        rubble();
        above = k.roll(480) > 0.84 ? Wall.STONE : chance(19, 0.6) ? Wall.LOGS : Wall.BOARDS;
        single = chance(20, 0.45) ? Wall.STONE : Wall.LOGS;
        log = B(age > 0.5 ? "spruce_log" : "stripped_spruce_log");
        post = B("spruce_log");
        pitch = 2;
        hip = 0; half = 0.35;
        glass(false);
        tile = bargeboards(p.rock() == com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.VOLCANIC || chance(21, wealth == 2 ? 0.6 : 0.2)
                ? cover("cobbled_deepslate", "cobbled_deepslate", B("spruce_slab")) : cover("spruce", "spruce_planks", B("spruce_slab")), "dark_oak");
        chimneys(name(p.dressed()), name(p.dressedWall()), p.dressedStem() + "_slab");
        paint(22, 0.45, "mangrove", "dark_oak", "warped", "dark_oak");
    }

    private void steppe() {
        timber(p.wood().equals("spruce") ? "spruce" : "oak", "oak");
        rubble();
        above = single = below = Wall.LIME;
        infill = f.mix("smooth_quartz", "calcite", 8 + age * 14);
        infillSlab = B("smooth_quartz_slab");
        if (wealth > 0 && chance(49, 0.25)) infill = Frame.plain(B(pick(50, "smooth_sandstone", "white_terracotta")));
        foot = Frame.plain(B(pick(24, "light_blue_terracotta", "blue_terracotta", "brown_terracotta", "yellow_terracotta", "terracotta", "light_blue_terracotta")));
        pitch = 2;
        hip = 0.6; half = 0.22;
        glass(false);
        tile = wealth == 2 && chance(25, 0.6) ? clay(B("oak_slab")) : thatch(B("oak_slab"));
        chimneys("smooth_quartz", "diorite_wall", "brick_slab");
        shutter = B(pick(26, "warped_trapdoor", "warped_trapdoor", "oak_trapdoor", "spruce_trapdoor"));
        if (shutter.is(B("warped_trapdoor").getBlock())) door = B("warped_door");
    }

    private void boreal() {
        timber("spruce", "spruce");
        rubble();
        boolean red = wealth > 0 && chance(27, 0.45);
        above = single = red ? Wall.BOARDS : Wall.LOGS;
        log = B(age > 0.7 ? "dark_oak_log" : age > 0.3 ? "spruce_log" : "stripped_spruce_log");
        if (red) {   // red ochre paint, white corner boards
            board = B(pick(51, "mangrove_planks", "mangrove_planks", "birch_planks", "warped_planks"));
            boards = infill = Frame.plain(board);
            post = B("stripped_pale_oak_log");
            shutter = B(pick(28, "pale_oak_trapdoor", "dark_oak_trapdoor", "warped_trapdoor"));
        } else post = log;
        if (chance(85, 0.7)) below = single;
        pitch = 2;
        hip = 0; half = 0.15;
        glass(false);
        if (chance(29, 0.38)) tile = turf();
        else tile = bargeboards(cover(red ? "dark_oak" : "spruce", red ? "dark_oak_planks" : "spruce_planks", B("spruce_slab")), red ? "pale_oak" : "dark_oak");
        chimneys(red ? "bricks" : "cobblestone", red ? "brick_wall" : "cobblestone_wall", red ? "brick_slab" : "cobblestone_slab");
    }

    /** Living turf on boards; drawn with full blocks (see {@link Shell#cover}). */
    private Cover turf() {
        turf = true;
        pitch = 1;
        return bargeboards(cover("spruce", "spruce_planks", B("spruce_slab")), "spruce");
    }

    boolean turf;
    /** The front of a turf house is of boards. */
    boolean boardFront;

    /** Turf farms in the country, painted timber at the harbour. */
    /** Painted board houses with corner boards in white: the boards run through from the foot to the eaves. */
    boolean painted() { return name(post).contains("pale_oak") && !name(board).contains("pale_oak"); }

    private void northCoast() {
        timber("spruce", "spruce");
        rubble();
        boolean farm = switch (k.s.type()) {
            case COTTAGE, HUT, CROFT, FARMHOUSE, SHED, COOP, STABLE, BARN, HAY_BARN, ROOT_CELLAR, GRANARY, SMITHY, SMOKEHOUSE -> true;
            case HOUSE -> Traditions.turfHouse(k.s);
            default -> false;
        };
        board = B(pick(51, "mangrove_planks", "mangrove_planks", "pale_oak_planks", "birch_planks", "warped_planks", "dark_oak_planks"));
        if (farm && wealth == 0) board = B("spruce_planks");
        boards = Frame.plain(board);
        pitch = 2;
        eave = 1;
        hip = 0; half = 0.05;
        glass(false);
        above = Wall.BOARDS;
        boolean white = name(board).startsWith("pale_oak");
        post = B(white ? "stripped_dark_oak_log" : "stripped_pale_oak_log");
        shutter = B(white ? pick(28, "dark_oak_trapdoor", "mangrove_trapdoor", "warped_trapdoor") : "pale_oak_trapdoor");
        if (farm) {
            below = single = Wall.TURF;
            boardFront = chance(82, 0.75);
            infill = f.mix("rooted_dirt", "moss_block", 34, "mud", 12);
            infillSlab = boardSlab;
            if (wealth == 0) post = B("spruce_log");
        } else {
            infill = boards;
            single = Wall.BOARDS;
            below = chance(81, 0.65) ? Wall.BOARDS : Wall.STONE;
        }
        String edge = farm ? "spruce" : white ? "dark_oak" : "pale_oak";
        turf = farm || chance(83, 0.35);
        tile = bargeboards(turf || chance(84, 0.55) ? cover("dark_oak", "dark_oak_planks", B("spruce_slab")) : cover("cobbled_deepslate", "cobbled_deepslate", B("spruce_slab")), edge);
        chimneys(farm ? name(p.rubble()) : "bricks", farm ? name(p.rubbleWall()) : "brick_wall", farm ? name(p.rubbleSlab()) : "brick_slab");
        party = infill;
    }

    private void desert() {
        timber(p.wood().equals("acacia") ? "spruce" : "oak", p.wood().equals("acacia") ? "spruce" : "oak");   // grey-brown palm wood, not the orange of acacia
        rubble();
        above = single = below = Wall.MUD;
        boolean sand = p.stone().equals("sandstone") || p.rock() == com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.SANDSTONE;
        double wall = k.roll(506);   // clay from the river where the hills are of sandstone, or the stone itself
        boolean dressed = sand && wall > 0.82;
        sand &= wall < 0.6 || dressed;
        infill = dressed ? f.mix("sandstone", "smooth_sandstone", 20, "cut_sandstone", 12) : sand ? f.mix("smooth_sandstone", "sandstone", 10 + age * 25) : f.mix(chance(30, 0.5) ? "packed_mud" : "mud_bricks", "mud_bricks", 10, "packed_mud", 10 + age * 14);
        if (wealth > 0 && chance(31, wealth == 2 ? 0.5 : 0.2)) infill = f.mix("calcite", "smooth_sandstone", age * 12);
        infillSlab = B(sand ? "smooth_sandstone_slab" : "mud_brick_slab");
        foot = stone;
        flat = true;
        glass(false);
        bars = fence;
        tile = cover(sand ? "smooth_sandstone" : "mud_brick", sand ? "smooth_sandstone" : "packed_mud", infillSlab);
        chimneys(sand ? "smooth_sandstone" : "mud_bricks", sand ? "sandstone_wall" : "mud_brick_wall", sand ? "sandstone_slab" : "mud_brick_slab");
        smoke = false;
        floor = floorUp = Frame.plain(B(sand ? "cut_sandstone" : "packed_mud"));
    }

    private void savanna() {
        timber("acacia", "acacia");
        rubble();
        above = single = below = Wall.MUD;
        infill = f.mix(pick(32, "packed_mud", "terracotta", "packed_mud", "mud_bricks"), "packed_mud", 10 + age * 12);
        infillSlab = B("mud_brick_slab");
        foot = Frame.plain(B(pick(33, "mud_bricks", "white_terracotta", "brown_terracotta", "red_terracotta")));
        flat = chance(34, 0.25);
        pitch = 2;
        hip = 0.9; half = 0.1;
        glass(false);
        bars = fence;
        tile = flat ? cover("mud_brick", "packed_mud", infillSlab) : thatch(B("acacia_slab"));
        chimneys("mud_bricks", "mud_brick_wall", "mud_brick_slab");
        smoke = false;
        floor = floorUp = Frame.plain(B("packed_mud"));
    }

    private void tropics() {
        boolean jungle = !p.wood().equals("mangrove");
        timber(jungle ? "jungle" : "mangrove", jungle ? "jungle" : "mangrove");
        rubble();
        above = single = chance(35, 0.5) ? Wall.WEAVE : Wall.BOARDS;
        if (above == Wall.WEAVE) { infill = f.mix("bamboo_mosaic", "bamboo_planks", 12); infillSlab = B("bamboo_mosaic_slab"); }
        pitch = 2;
        hip = 0.45; half = 0.35;
        glass(false);
        bars = fence;
        tile = chance(36, wealth == 0 ? 0.9 : wealth == 1 ? 0.6 : 0.3) ? thatch(B("jungle_slab")) : cover("dark_oak", "dark_oak_planks", B("jungle_slab"));
        chimneys("cobblestone", "cobblestone_wall", "cobblestone_slab");
        smoke = false;
    }
}
