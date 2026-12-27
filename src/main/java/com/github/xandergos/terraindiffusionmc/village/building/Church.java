package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Churches from a chapel to a minster, put together from parts: a nave, with or without aisles or a transept, round or eight-sided, or a
 * square hall under domes; a choir and its end; a porch; and one tower or two, in the west, over the crossing, beside the nave, standing
 * free, or only a wall for the bells. Each {@link Tradition} gives its walls, roofs, windows and caps and says which parts go together
 * there. The nave keeps its width through three sizes, so that a small church can grow into the next larger one: first the choir, then
 * the aisles outside the old walls, then the tower. Plain and without texts, like {@link Worship}.
 */
final class Church {
    enum Plan { HALL, AISLES, CROSS, ROUND, DOMED }

    enum Place { WEST, TWIN, CROSSING, SIDE, FREE, WALL, RIDGE, GABLE, FRAME }

    enum End { STRAIGHT, ROUND, THREE }

    enum Cap { NEEDLE, TENT, SADDLE, BULB, BELFRY, DOME, BATTLEMENT, TIERS, CONE, GALLERY }

    /** One way of building a church in a region: which parts go together, from which size to which. */
    private record Form(Plan plan, Place place, Cap cap, End end, int from, int to) {}

    /** Per size: half width of the nave, top row of its walls, half width of the tower, height of the tower to its tip. */
    private static final int[][] SIZE = {{2, 4, 1, 9}, {3, 4, 1, 10}, {3, 5, 2, 12}, {4, 6, 2, 15}, {4, 7, 2, 21}, {5, 8, 3, 25}, {4, 10, 3, 30}, {4, 11, 3, 34}, {5, 15, 4, 45}, {6, 20, 5, 57}};

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d, lev;

    private Plan plan;
    private Place place;
    private Cap cap;
    private End end;
    /** A transept as well as aisles. */
    private boolean cross;
    /** Axis of the nave, its half width, half width over the aisles or transept. */
    private int c, n, H;
    /** Top rows of the walls of nave, aisles and choir. */
    private int hi, ha, hc;
    /** Rows of the front wall of the nave, of the transept, the chancel arch and the end wall; radius of the round end. */
    private int zn, xz0, xz1, zc, ze, ra;
    /** Half width and height of the tower. */
    private int t, th;

    private Church(Shell sh, int lev) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.w = k.w;
        this.d = k.d;
        this.lev = lev;
    }

    /** Size of a church by its plot, 0 the smallest chapel, 9 the minster. */
    static int level(BuildingSite s) {
        return switch (s.type()) {
            case CHAPEL -> new int[]{2, 0, 1}[Math.min(2, s.variant())];
            case TOWN_CHURCH -> 8;
            case MINSTER -> 9;
            default -> 3 + Math.min(4, s.variant());
        };
    }

    /** What a site gets, in words (for the picture tool). */
    static String tell(BuildingSite s, BuildingCanvas canvas) {
        Church b = new Church(new Shell(new Kit(s, canvas)), level(s));
        b.choose();
        return b.plan + (b.cross ? "+" : "") + "/" + b.place + "/" + b.cap + "/" + b.end + "/" + b.above;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Shell sh = new Shell(new Kit(s, canvas));
        Church b = new Church(sh, level(s));
        b.choose();
        b.build();
        if (s.garden() > 0) new Yard(sh).garden();
        sh.k.flush();
    }

    // ================================================================================================= materials

    private Paint wall, corner, foot, pillar, paving;
    private BlockState mould, course, beam, deck;
    private Cover roof, caps;
    private int pitch;
    private boolean timber, flat;
    private String[] glass;
    /** Kind of window: 0 narrow, 1 wide with a round head, 2 two lights under one head. */
    private int light;

    private double roll(int i) { return k.roll(210 + i); }

    private boolean chance(int i, double q) { return roll(i) < q; }

    private Paint banded(Paint stone, BlockState brick) { return (x, y, z) -> Math.floorMod(y, 4) == 3 ? brick : stone.at(x, y, z); }

    private static Cover of(String stem) {
        BlockState full = B(stem + "_planks").isAir() ? B(Stonework.full(stem)).isAir() ? B(stem + "s") : B(Stonework.full(stem)) : B(stem + "_planks");
        return new Cover(Frame.plain(B(stem + "_slab")), Frame.plain(B(stem + "_stairs")), Frame.plain(full), B(stem + "_slab"));
    }

    /** Limewash: clean on a church that is kept, worn on a poor one. */
    private Paint limed() { return l.repair > 1 && l.wealth > 0 ? Frame.plain(B("smooth_quartz")) : f.limed(10 + l.age * 12); }

    private void materials() {
        String copper = l.wealth == 2 ? "waxed_oxidized_cut_copper" : "waxed_weathered_cut_copper";
        wall = l.stone;
        corner = l.quoin;
        foot = l.plinth;
        mould = l.p.dressedStairs();
        roof = l.tile;
        pitch = 2;
        light = (int) (3 * roll(1));
        beam = l.boardSlab;
        paving = f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 22);
        switch (l.t) {
            case COAST -> {
                boolean white = chance(2, 0.35);
                BlockState brick = B("bricks");
                wall = white ? limed() : banded(l.stone, brick);
                corner = white ? l.quoin : banded(l.quoin, brick);
                mould = B("brick_stairs");
                pitch = 1;
                light = Math.max(1, light);
                roof = caps = l.tile;
                paving = f.mix(Look.name(l.p.dressed()), "bricks", 14);
            }
            case INLAND -> {
                if (chance(2, 0.65)) wall = l.wealth == 0 ? Frame.plain(B("calcite")) : chance(3, 0.4) ? Frame.plain(B("smooth_sandstone")) : limed();
                caps = l.wealth == 0 ? of("dark_oak") : chance(4, 0.5) ? of(copper) : of("deepslate_tile");
            }
            case WET_HILLS -> { pitch = chance(3, 0.5) ? 1 : 2; caps = of("dark_oak"); }
            case HIGHLAND -> {
                roof = caps = l.wealth == 0 || l.wealth == 1 && chance(3, 0.5) ? of("spruce") : of("deepslate_tile");
                light = light == 1 ? 0 : light;
                if (chance(2, 0.35)) wall = limed();
            }
            case STEPPE -> {
                wall = corner = l.infill;
                if (l.repair > 1 && Look.name(l.infill.at(0, 0, 0)).matches("smooth_quartz|calcite")) wall = corner = limed();
                foot = l.foot;
                mould = B("smooth_quartz_stairs");
                roof = caps = of(copper);
                pitch = chance(3, 0.6) ? 1 : 2;
            }
            case BOREAL -> {
                timber = true;
                wall = Frame.plain(B("spruce_planks"));
                corner = Frame.plain(B("spruce_log"));
                mould = B("spruce_stairs");
                roof = caps = of(chance(3, 0.6) ? "dark_oak" : "spruce");
                light = 0;
                paving = Frame.plain(B("spruce_planks"));
            }
            case NORTH_COAST -> {
                timber = true;
                String b = l.wealth == 0 ? "spruce" : chance(2, 0.6) ? "pale_oak" : chance(3, 0.6) ? "mangrove" : "birch";
                wall = Frame.plain(B(b + "_planks"));
                corner = Frame.plain(B(b.equals("pale_oak") && chance(4, 0.4) ? "stripped_dark_oak_log" : "stripped_pale_oak_log"));
                mould = B("pale_oak_stairs");
                roof = caps = of(chance(5, 0.4) ? "mangrove" : chance(5, 0.7) ? "dark_oak" : "deepslate_tile");
                light = light == 1 ? 0 : light;
                paving = Frame.plain(B("spruce_planks"));
            }
            case DESERT, SAVANNA -> {
                flat = true;
                wall = corner = l.infill;
                if (Look.name(l.infill.at(0, 0, 0)).equals("calcite")) { wall = limed(); corner = chance(2, 0.5) ? wall : Frame.plain(B("cut_sandstone")); }
                mould = B(Look.name(l.infillSlab).replace("_slab", "_stairs"));
                String s = Look.name(l.infillSlab).replace("_slab", "");
                roof = caps = l.t == Tradition.DESERT && l.wealth == 2 && chance(3, 0.5) ? of(copper) : new Cover(Frame.plain(l.infillSlab), Frame.plain(mould), l.infill, l.infillSlab);
                light = light == 1 && lev < 6 ? 0 : light;
                paving = l.floor;
                if (s.isEmpty()) mould = B("mud_brick_stairs");
            }
            case TROPICS -> {
                timber = true;
                wall = l.boards;
                corner = Frame.plain(l.post);
                mould = l.boardStair;
                roof = caps = l.wealth > 0 && chance(3, 0.6) ? of("dark_oak") : l.tile;
                paving = Frame.plain(l.board);
                light = 2;
            }
        }
        deck = timber && !tiers() ? B("spruce_planks") : l.board;
        if (caps == null) caps = roof;
        course = B(Look.name(mould).replace("_stairs", "_slab"));
        if (course.isAir()) course = l.stoneSlab;
        pillar = timber ? corner : flat ? wall : Frame.plain(l.p.dressed());
        String[][] sets = {{"white", "light_blue", "blue"}, {"yellow", "orange", "red"}, {"white", "green", "yellow"}, {"white", "yellow", "light_blue"}, {"red", "blue", "white"}};
        glass = l.wealth > 0 && lev > 3 && !flat ? sets[(int) (sets.length * roll(6))] : null;
    }

    // ================================================================================================= which parts

    private static Form of(Plan p, Place t, Cap c, End e, int from, int to) { return new Form(p, t, c, e, from, to); }

    /** The heads towers have in a region. */
    private static Cap[] caps(Tradition t) {
        return switch (t) {
            case COAST -> new Cap[]{Cap.TENT, Cap.BELFRY, Cap.DOME, Cap.BATTLEMENT};
            case INLAND -> new Cap[]{Cap.BULB, Cap.NEEDLE, Cap.SADDLE, Cap.TENT, Cap.GALLERY};
            case WET_HILLS -> new Cap[]{Cap.BELFRY, Cap.NEEDLE, Cap.SADDLE, Cap.TENT, Cap.GALLERY};
            case HIGHLAND -> new Cap[]{Cap.SADDLE, Cap.BATTLEMENT, Cap.NEEDLE, Cap.TENT, Cap.GALLERY};
            case STEPPE -> new Cap[]{Cap.BULB, Cap.TENT, Cap.NEEDLE, Cap.DOME};
            case BOREAL -> new Cap[]{Cap.NEEDLE, Cap.TENT, Cap.SADDLE, Cap.GALLERY};
            case NORTH_COAST -> new Cap[]{Cap.NEEDLE, Cap.SADDLE, Cap.TENT, Cap.BULB};
            case DESERT -> new Cap[]{Cap.DOME, Cap.BATTLEMENT, Cap.CONE};
            case SAVANNA -> new Cap[]{Cap.CONE, Cap.BATTLEMENT};
            case TROPICS -> new Cap[]{Cap.TIERS};
        };
    }

    /** What a region builds. */
    private static Form[] forms(Tradition t) {
        return switch (t) {
            case COAST -> new Form[]{of(Plan.HALL, Place.WALL, Cap.TENT, End.ROUND, 0, 5), of(Plan.HALL, Place.SIDE, Cap.TENT, End.ROUND, 4, 5), of(Plan.DOMED, Place.WALL, Cap.DOME, End.THREE, 3, 5), of(Plan.ROUND, Place.WALL, Cap.DOME, End.ROUND, 1, 5),
                    of(Plan.AISLES, Place.FREE, Cap.TENT, End.THREE, 6, 7), of(Plan.AISLES, Place.WEST, Cap.BELFRY, End.THREE, 6, 9), of(Plan.DOMED, Place.WEST, Cap.TENT, End.THREE, 5, 7), of(Plan.CROSS, Place.CROSSING, Cap.DOME, End.THREE, 5, 9), of(Plan.AISLES, Place.TWIN, Cap.DOME, End.THREE, 8, 9)};
            case INLAND -> new Form[]{of(Plan.HALL, Place.RIDGE, Cap.BULB, End.STRAIGHT, 0, 3), of(Plan.HALL, Place.WEST, Cap.BULB, End.ROUND, 3, 5), of(Plan.HALL, Place.SIDE, Cap.SADDLE, End.STRAIGHT, 4, 6), of(Plan.ROUND, Place.WEST, Cap.BULB, End.ROUND, 4, 6), of(Plan.CROSS, Place.CROSSING, Cap.NEEDLE, End.STRAIGHT, 4, 7),
                    of(Plan.AISLES, Place.WEST, Cap.NEEDLE, End.ROUND, 6, 9), of(Plan.AISLES, Place.TWIN, Cap.BULB, End.ROUND, 8, 9), of(Plan.AISLES, Place.SIDE, Cap.BULB, End.ROUND, 7, 7), of(Plan.ROUND, Place.RIDGE, Cap.TENT, End.ROUND, 1, 2)};
            case WET_HILLS -> new Form[]{of(Plan.HALL, Place.RIDGE, Cap.TENT, End.STRAIGHT, 0, 3), of(Plan.HALL, Place.WEST, Cap.BELFRY, End.STRAIGHT, 3, 5), of(Plan.HALL, Place.FREE, Cap.BELFRY, End.ROUND, 5, 6), of(Plan.ROUND, Place.RIDGE, Cap.TENT, End.ROUND, 1, 5), of(Plan.CROSS, Place.CROSSING, Cap.TENT, End.ROUND, 4, 7),
                    of(Plan.AISLES, Place.WEST, Cap.TENT, End.STRAIGHT, 6, 9), of(Plan.AISLES, Place.SIDE, Cap.NEEDLE, End.ROUND, 7, 7), of(Plan.AISLES, Place.WEST, Cap.NEEDLE, End.ROUND, 8, 9)};
            case HIGHLAND -> new Form[]{of(Plan.HALL, Place.WALL, Cap.SADDLE, End.STRAIGHT, 0, 4), of(Plan.HALL, Place.WEST, Cap.SADDLE, End.STRAIGHT, 3, 5), of(Plan.HALL, Place.SIDE, Cap.BATTLEMENT, End.STRAIGHT, 4, 6), of(Plan.CROSS, Place.CROSSING, Cap.NEEDLE, End.STRAIGHT, 4, 8), of(Plan.ROUND, Place.WALL, Cap.TENT, End.ROUND, 1, 5),
                    of(Plan.AISLES, Place.WEST, Cap.BATTLEMENT, End.STRAIGHT, 6, 8), of(Plan.AISLES, Place.WEST, Cap.NEEDLE, End.ROUND, 6, 9), of(Plan.AISLES, Place.TWIN, Cap.NEEDLE, End.ROUND, 9, 9)};
            case STEPPE -> new Form[]{of(Plan.HALL, Place.RIDGE, Cap.BULB, End.ROUND, 0, 3), of(Plan.HALL, Place.WALL, Cap.TENT, End.STRAIGHT, 0, 3), of(Plan.ROUND, Place.RIDGE, Cap.TENT, End.ROUND, 1, 3), of(Plan.HALL, Place.WEST, Cap.TENT, End.ROUND, 3, 5), of(Plan.DOMED, Place.WALL, Cap.BULB, End.THREE, 3, 7), of(Plan.ROUND, Place.WALL, Cap.BULB, End.ROUND, 1, 6), of(Plan.CROSS, Place.CROSSING, Cap.BULB, End.ROUND, 4, 7),
                    of(Plan.DOMED, Place.WEST, Cap.BULB, End.THREE, 6, 9), of(Plan.HALL, Place.FREE, Cap.BULB, End.ROUND, 5, 6), of(Plan.AISLES, Place.TWIN, Cap.BULB, End.THREE, 8, 9)};
            case BOREAL -> new Form[]{of(Plan.HALL, Place.RIDGE, Cap.NEEDLE, End.STRAIGHT, 0, 4), of(Plan.CROSS, Place.CROSSING, Cap.TENT, End.STRAIGHT, 4, 7), of(Plan.ROUND, Place.RIDGE, Cap.TENT, End.STRAIGHT, 1, 5), of(Plan.HALL, Place.FREE, Cap.TENT, End.STRAIGHT, 5, 6), of(Plan.HALL, Place.WEST, Cap.NEEDLE, End.STRAIGHT, 3, 5),
                    of(Plan.AISLES, Place.WEST, Cap.NEEDLE, End.ROUND, 6, 9), of(Plan.AISLES, Place.RIDGE, Cap.NEEDLE, End.STRAIGHT, 6, 7), of(Plan.CROSS, Place.CROSSING, Cap.NEEDLE, End.STRAIGHT, 7, 9)};
            case NORTH_COAST -> new Form[]{of(Plan.HALL, Place.RIDGE, Cap.TENT, End.STRAIGHT, 0, 3), of(Plan.HALL, Place.WEST, Cap.NEEDLE, End.STRAIGHT, 3, 5), of(Plan.HALL, Place.WEST, Cap.SADDLE, End.STRAIGHT, 3, 6), of(Plan.CROSS, Place.CROSSING, Cap.TENT, End.STRAIGHT, 4, 7), of(Plan.ROUND, Place.RIDGE, Cap.NEEDLE, End.STRAIGHT, 1, 5),
                    of(Plan.HALL, Place.SIDE, Cap.NEEDLE, End.STRAIGHT, 4, 6), of(Plan.AISLES, Place.WEST, Cap.NEEDLE, End.STRAIGHT, 6, 9), of(Plan.AISLES, Place.TWIN, Cap.NEEDLE, End.ROUND, 8, 9)};
            case DESERT -> new Form[]{of(Plan.HALL, Place.WALL, Cap.DOME, End.STRAIGHT, 0, 4), of(Plan.DOMED, Place.WALL, Cap.DOME, End.STRAIGHT, 2, 5), of(Plan.HALL, Place.SIDE, Cap.DOME, End.ROUND, 4, 6), of(Plan.ROUND, Place.WALL, Cap.DOME, End.ROUND, 1, 5), of(Plan.ROUND, Place.WALL, Cap.DOME, End.ROUND, 2, 4), of(Plan.CROSS, Place.CROSSING, Cap.DOME, End.ROUND, 4, 8),
                    of(Plan.DOMED, Place.FREE, Cap.DOME, End.THREE, 6, 7), of(Plan.AISLES, Place.WEST, Cap.BATTLEMENT, End.ROUND, 6, 9), of(Plan.AISLES, Place.TWIN, Cap.DOME, End.THREE, 8, 9)};
            case SAVANNA -> new Form[]{of(Plan.HALL, Place.WALL, Cap.CONE, End.STRAIGHT, 0, 4), of(Plan.HALL, Place.WEST, Cap.CONE, End.STRAIGHT, 3, 6), of(Plan.ROUND, Place.WALL, Cap.CONE, End.STRAIGHT, 1, 5), of(Plan.HALL, Place.SIDE, Cap.CONE, End.ROUND, 4, 6), of(Plan.CROSS, Place.CROSSING, Cap.CONE, End.STRAIGHT, 5, 8),
                    of(Plan.AISLES, Place.WEST, Cap.CONE, End.ROUND, 6, 9), of(Plan.AISLES, Place.TWIN, Cap.CONE, End.STRAIGHT, 7, 9)};
            case TROPICS -> new Form[]{of(Plan.HALL, Place.RIDGE, Cap.TIERS, End.STRAIGHT, 0, 4), of(Plan.ROUND, Place.RIDGE, Cap.TIERS, End.STRAIGHT, 1, 6), of(Plan.HALL, Place.FREE, Cap.TIERS, End.STRAIGHT, 5, 6), of(Plan.CROSS, Place.CROSSING, Cap.TIERS, End.STRAIGHT, 4, 9), of(Plan.HALL, Place.WEST, Cap.TIERS, End.STRAIGHT, 3, 5),
                    of(Plan.AISLES, Place.WEST, Cap.TIERS, End.STRAIGHT, 6, 9), of(Plan.AISLES, Place.TWIN, Cap.TIERS, End.STRAIGHT, 8, 9)};
        };
    }

    /** The parts by the region, the size and the seed, and where they stand on the plot. */
    private void choose() {
        List<Form> fs = new ArrayList<>();
        for (Form q : forms(l.t)) if (lev >= q.from && lev <= q.to) fs.add(q);
        Form q = fs.get((int) (fs.size() * roll(0)));
        plan = q.plan;
        place = q.place;
        cap = q.cap;
        end = q.end;
        if (switch (place) { case WEST, SIDE, FREE, TWIN, CROSSING -> true; default -> false; } && chance(21, l.t == Tradition.WET_HILLS ? 0.7 : 0.45)) {   // another cap of the region
            Cap[] of = caps(l.t);
            cap = of[(int) (of.length * roll(22))];
        }
        materials();
        overhead();
        int[] s = SIZE[lev];
        n = s[0];
        hi = s[1] + (timber && lev > 5 ? -1 : 0);
        t = s[2];
        th = s[3] + (int) Math.round((roll(7) - 0.5) * 0.16 * s[3]);
        if (lev == 9 && l.t != Tradition.DESERT && (cap == Cap.SADDLE || cap == Cap.BELFRY || cap == Cap.BATTLEMENT)) th -= 9;   // no spire: the shaft is not to dwarf the church
        if (lev == 9 && l.t == Tradition.DESERT) th -= 15;   // the dome behind is to be seen
        if (place == Place.TWIN) { t--; if (lev == 9 && l.t != Tradition.DESERT) th -= 5; if (cap == Cap.TENT && chance(16, 0.6) || cap == Cap.SADDLE || cap == Cap.GALLERY) cap = Cap.NEEDLE; }
        if (cap == Cap.GALLERY && t < 2) cap = Cap.TENT;
        if (lev < 5 && plan == Plan.HALL && (place == Place.RIDGE || place == Place.WALL)) {   // the small ones: a turret, a wall or a frame for the bell, or only a bell under the gable; a porch on posts
            double q2 = roll(16), walk = switch (l.t) { case WET_HILLS, TROPICS -> 0.3; case BOREAL -> 0.25; case COAST, INLAND, HIGHLAND -> 0.1; default -> 0; };
            if (lev > 0 && q2 < walk) { around = true; place = lev > 2 && !tiers() ? place : tiers() && q2 < walk / 2 ? Place.FRAME : Place.GABLE; }
            else if (q2 < 0.45) place = flat ? place : Place.GABLE;
            else if (q2 < 0.65) { place = Place.FRAME; eaves = 3; }
            else if (q2 < 0.85) eaves = lev == 0 ? 2 : 3;
            if (q2 > 0.38 && q2 < 0.45 && !flat) eaves = lev == 0 ? 2 : 3;
            if (eaves > 0 || around) end = End.STRAIGHT;
        }
        c = w / 2;
        int m = lev == 9 ? 3 : 1;   // eaves and buttresses
        H = c - m;
        if (place == Place.SIDE || place == Place.FREE) {   // the nave gives way to the tower
            boolean left = chance(8, 0.5);
            if (lev < 6) t = 2;
            int gap = place == Place.FREE ? 2 : 0, x0 = 1 + 2 * t + gap;
            H = (w - 2 - x0) / 2;
            c = left ? w - 2 - H : 1 + H;
            tx = left ? 1 + t : w - 2 - t;
            if (plan == Plan.HALL) n = Math.min(H, n + 1);
        }
        if (plan == Plan.AISLES && H - n < 3) { plan = Plan.HALL; n++; }
        if (plan == Plan.HALL) {
            n = Math.min(n, around ? H - 1 : H);
            H = n;
            if (place == Place.SIDE || place == Place.FREE) {   // nave and tower side by side in the middle of the plot
                int gap = place == Place.FREE ? 2 : 0, from = (w - 1 - 2 * t - gap - 2 * n) / 2;
                boolean left = tx < c;
                tx = left ? from + t : w - 1 - from - t;
                c = left ? from + 2 * t + gap + n : w - 1 - from - 2 * t - gap - n;
            }
        }
        if (plan == Plan.CROSS && lev < 5) n = 3;
        if (plan == Plan.CROSS && lev >= 8) { plan = Plan.AISLES; cross = true; }
        if (plan == Plan.AISLES && place != Place.CROSSING && lev >= 8) cross = chance(9, lev == 9 ? l.t == Tradition.DESERT ? 1 : 0.7 : 0.4);
        if (plan == Plan.DOMED) n = H;
        if (place == Place.CROSSING) t = n;
        ha = lev < 8 ? Math.max(4, hi - 5) : lev == 8 ? 7 : 9;
        // ---- from the street to the end
        boolean west = place == Place.WEST, twin = place == Place.TWIN;
        porch = west || twin || plan == Plan.ROUND && lev < 4 ? 0 : lev < 3 ? eaves : lev < 5 ? 3 : 4;
        if (place == Place.FRAME && lev < 3 && !around) porch = 3;
        zn = west ? 1 + 2 * t : twin ? 2 : 1 + porch;
        if (end == End.THREE && plan == Plan.HALL) end = End.ROUND;
        ra = end == End.STRAIGHT ? 0 : Math.max(1, Math.min(n - 1, lev < 3 ? 2 : plan == Plan.DOMED ? Math.max(2, H / 3) : lev < 8 ? 3 : lev == 8 ? 4 : 5));
        ze = d - 2 - ra - (lev == 9 ? 1 : 0);
        hc = lev < 8 ? hi - 2 : hi;
        if (plan == Plan.ROUND) {
            int free = ze - zn;
            n = Math.min(H, free / 2);
            H = n;
            zc = ze;
            ze = zn + 2 * n;
            if (ze < zc) { zc = ze; }
            return;
        }
        if (plan == Plan.DOMED) { zc = ze; return; }
        if (around) {   // two rows of the plot on every side belong to the covered walk
            porch = 0;
            zn = 2;
            zc = ze = d - 3;
            hi = Math.max(hi, 6) + (tiers() ? 1 : 0);
            return;
        }
        int choir = lev < 3 ? 0 : lev < 5 ? 3 : lev < 6 ? 4 : lev < 8 ? 5 : lev == 8 ? 8 : 11;
        zc = ze - choir;
        boolean arms = plan == Plan.CROSS || cross;
        if (arms) {
            if (zc - 2 * n - zn < 4) { zc = ze; choir = 0; }
            xz1 = zc;
            xz0 = zc - 2 * n;
            if (plan == Plan.CROSS && choir > 0 && zc - 2 * n - zn < 4) xz0 = zn + 4;
        }
    }

    private int porch, tx, eaves;
    /** A covered walk on posts goes all round. */
    private boolean around;

    // ================================================================================================= the body

    private void put(int x, int y, int z, BlockState b) { if (k.free(x, y, z)) k.set(x, y, z, b); }

    private void build() {
        switch (plan) {
            case ROUND -> round();
            case DOMED -> domed();
            default -> nave();
        }
        bells();
    }

    private int bay() { return lev < 3 ? 3 : lev < 8 ? 4 : lev == 8 ? 5 : 6; }

    /** Walls of a box with their foot, corners and, in timber, posts. */
    private void walls(Box b, int y1, Direction... without) {
        for (Direction q : Frame.SIDES) {
            boolean skip = false;
            for (Direction o : without) skip |= o == q;
            if (skip) continue;
            Face a = f.face(b, q);
            int[] ps = Frame.posts(a.n, bay());
            for (int i = 0; i < a.n; i++) for (int y = 0; y <= y1; y++) {
                boolean edge = i == 0 || i == a.n - 1;
                if (y < (lev > 5 ? 2 : 1)) a.paint(i, y, foot);
                else if (timber && y == y1) a.set(i, y, 0, Frame.log(corner.at(0, 0, 0), Direction.Axis.X));
                else a.paint(i, y, edge || timber && Frame.has(ps, i) ? corner : wall);
            }
        }
    }

    /** Buttresses at the posts and a window in every bay of a side wall; cells {@code i0} to {@code i1} of the face. */
    private void side(Face a, int y0, int y1, int i0, int i1, boolean props, int half) {
        int[] ps = Frame.posts(a.n, bay());
        for (int j = 0; j < ps.length; j++) {
            int i = ps[j];
            if (props && i >= i0 && i <= i1 && !timber) prop(a, i, y1);
            if (j + 1 == ps.length) break;
            int m = (ps[j] + ps[j + 1]) / 2, room = ps[j + 1] - ps[j];
            if (m - 1 < i0 || m + 1 > i1) continue;
            if (y1 - y0 > 9) {   // two rows in a high wall
                window(a, m, y0, y0 + (y1 - y0) / 2 - 1, room > 3 ? half : 0);
                window(a, m, y1 - (y1 - y0) / 2 + 2, y1, 0);
            } else window(a, m, y0, y1, room > 3 ? half : 0);
        }
    }

    /** A buttress that steps back near its head. */
    private void prop(Face a, int i, int y1) {
        if (l.t == Tradition.STEPPE || l.t == Tradition.TROPICS) return;
        boolean peg = l.t == Tradition.SAVANNA;
        for (int y = 0; y < y1; y++) if (a.plot(i, 1) && a.free(i, y, 1)) { f.looks = null; k.set(a.px(i, 1), y, a.pz(i, 1), (y < 2 ? foot : corner).at(a.px(i, 1), y, a.pz(i, 1))); }
        a.put(i, y1, 1, stair(mould, Direction.SOUTH, false));
        if (lev == 9) { for (int y = 0; y < y1 - 4; y++) if (a.plot(i, 2)) k.set(a.px(i, 2), y, a.pz(i, 2), (y < 2 ? foot : corner).at(a.px(i, 2), y, a.pz(i, 2))); a.put(i, y1 - 4, 2, stair(mould, Direction.SOUTH, false)); }
        if (peg) a.set(i, y1 + 2, 0, wall.at(a.px(i, 0), y1 + 2, a.pz(i, 0)));
    }

    /** A window with its head in row y1: one light, a wide one with a round head, or two lights under one head ({@code half}: 0 narrow, 1 as the church has them, 2 wide). */
    private void window(Face a, int i, int y0, int y1, int half) {
        if (y1 - y0 < 1 || i < 1 || i > a.n - 2) return;
        int kind = half == 0 ? 0 : half == 2 ? Math.max(1, light) : light;
        if (kind == 0) {
            for (int y = y0; y <= y1; y++) a.set(i, y, 0, pane(y - y0, 0));
            if (!timber && !flat) for (int y = y0; y <= y1 + 1; y++) for (int s = -1; s <= 1; s++) if (s != 0 && (y & 1) == 0 && i + s > 0 && i + s < a.n - 1 || y == y1 + 1) a.paint(i + s, y, corner);
            a.put(i, y1 + 1, 1, bottom(course));
            if (y0 < 9 || lev < 8) a.put(i, y0 - 1, 1, top(course));
            return;
        }
        for (int j = -1; j <= 1; j++) for (int y = y0; y < y1; y++) a.set(i + j, y, 0, kind == 2 && j == 0 ? mullion() : pane(y - y0, j));
        a.set(i - 1, y1, 0, stair(mould, Direction.WEST, true));
        a.set(i, y1, 0, pane(y1 - y0, 0));
        a.set(i + 1, y1, 0, stair(mould, Direction.EAST, true));
        if (!timber && !flat) {
            for (int j = -1; j <= 1; j++) if (!a.free(i + j, y1 + 1, 0)) a.paint(i + j, y1 + 1, corner);
            for (int s = -2; s <= 2; s += 4) if (i + s > 0 && i + s < a.n - 1) for (int y = y0; y <= y1; y += 2) a.paint(i + s, y, corner);
        }
        if (y0 < 9 || lev < 8) for (int j = -1; j <= 1; j++) a.put(i + j, y0 - 1, 1, top(course));
    }

    private BlockState mullion() {
        BlockState m = timber ? l.fence : B(Look.name(mould).replace("_stairs", "_wall"));
        return m.isAir() ? l.stoneWall : m;
    }

    /** Plain glass, for towers. */
    private BlockState clear() { return flat ? l.bars : l.pane; }

    private BlockState pane(int y, int x) {
        if (glass == null) return flat ? l.bars : l.pane;
        return B(glass[Math.floorMod(y + Math.abs(x), 5) == 2 ? 2 : Math.floorMod(y + 2 * Math.abs(x), 3) == 0 ? 1 : 0] + "_stained_glass_pane");
    }

    /** A round window of five by five, its spokes of stone. */
    private void rose(Face a, int i, int y) {
        for (int x = -3; x <= 3; x++) for (int v = -3; v <= 3; v++) {
            int q = x * x + v * v;
            if (q > 10 || i + x < 0 || i + x >= a.n) continue;
            if (q > 5) { a.paint(i + x, y + v, corner); continue; }
            a.set(i + x, y + v, 0, q == 2 ? mullion() : pane(v + 2, q == 0 ? 2 : x));
        }
    }

    private Roof gable(Box b, boolean alongX, int y1, int slope, int eave, int verge) {
        int ex = alongX ? verge : eave, ez = alongX ? eave : verge;
        Roof r = new Roof(Math.max(0, b.x0() - ex), Math.max(0, b.z0() - ez), Math.min(w - 1, b.x1() + ex), Math.min(d - 1, b.z1() + ez), slope == 1 ? y1 + 1 : y1, slope, 0);
        if (alongX) r.slope(Direction.NORTH, 0).slope(Direction.SOUTH, 0); else r.slope(Direction.WEST, 0).slope(Direction.EAST, 0);
        return r;
    }

    /** A flat roof of clay on row y with a parapet, points at its corners in the grasslands. */
    private void terrace(Box b, int y) {
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            k.set(x, y, z, b.inside(x, z) ? l.floor.at(x, y, z) : wall.at(x, y, z));
            if (b.inside(x, z)) k.set(x, y + 1, z, bottom(l.infillSlab));
        }
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) {
                a.paint(i, y + 1, wall);
                boolean point = i == 0 || i == a.n - 1 || Frame.has(Frame.posts(a.n, bay()), i);
                if (l.t == Tradition.SAVANNA && point) { a.paint(i, y + 2, wall); a.set(i, y + 3, 0, mullion()); }
                else if (i % 2 == 0) a.set(i, y + 2, 0, bottom(l.infillSlab));
            }
        }
    }

    /** A hall, with aisles or a transept, its choir and its end. */
    /** Outside cell i of a face, in row y, there is air and no roof. */
    private boolean open(Face a, int i, int y) { return a.free(i, y, 1) && k.roofTopY(a.px(i, 1), a.pz(i, 1)) < y; }

    private void nave() {
        boolean aisles = plan == Plan.AISLES, arms = plan == Plan.CROSS || cross, twin = place == Place.TWIN;
        int back = aisles ? ze : zc, za = twin ? 1 + 2 * t : zn;   // the aisles run beside the choir too and begin behind twin towers
        Box ship = new Box(c - n, zn, c + n, back), out = new Box(c - H, za, c + H, zc), arm = new Box(c - H, xz0, c + H, xz1);
        Box quire = new Box(c - Math.max(2, n - (lev < 8 ? 1 : 0)), zc, c + Math.max(2, n - (lev < 8 ? 1 : 0)), ze);
        boolean choir = ze > zc && !aisles;
        // ---- ground, air, walls: low parts first
        if (aisles) {
            out = new Box(c - H, za, c + H, ze);
            f.floor(out, -1, paving);
            f.hollow(out, 0, ha);
            walls(out, ha);
            // their roofs, before the higher parts stand in them
            if (flat) terrace(out, ha + 1);
            else for (int s = -1; s <= 1; s += 2) {
                Roof r = s < 0 ? new Roof(Math.max(0, out.x0() - 1), out.z0(), c - n - 1, Math.min(d - 1, out.z1() + 1), ha + 1, 1, 0, Direction.WEST)
                        : new Roof(c + n + 1, out.z0(), Math.min(w - 1, out.x1() + 1), Math.min(d - 1, out.z1() + 1), ha + 1, 1, 0, Direction.EAST);
                f.roofs(roof, r);
                f.upToRoof(f.face(out, Direction.SOUTH), ha + 1, wall, course);
                f.upToRoof(f.face(out, Direction.NORTH), ha + 1, wall, course);
                f.upToRoof(f.face(out, s < 0 ? Direction.WEST : Direction.EAST), ha + 1, wall, course);
            }
            for (int x = c - H + 1; x < c + H; x++) if (Math.abs(x - c) > n) for (int z = out.z0() + 1; z < out.z1(); z++) k.set(x, ha, z, bottom(beam));
        }
        f.floor(ship, -1, paving);
        f.hollow(ship, 0, hi);
        if (arms) { f.floor(arm, -1, paving); f.hollow(arm, 0, hi); }
        if (choir) { f.floor(quire, -1, paving); f.hollow(quire, 0, hc); walls(quire, hc); }
        walls(ship, hi);
        if (arms) {
            walls(arm, hi);
            for (int x = c - n + 1; x < c + n; x++) for (int y = 0; y < hi; y++) { k.set(x, y, xz0, Frame.AIR); if (aisles) k.set(x, y, xz1, Frame.AIR); }
            for (int z = xz0 + 1; z < xz1; z++) for (int y = 0; y < hi; y++) for (int s = -1; s <= 1; s += 2) if (n < H) k.set(c + s * n, y, z, Frame.AIR);
            if (aisles) for (int s = -1; s <= 1; s += 2) for (int x = n + 1; x < H; x++) for (int z : new int[]{xz0, xz1}) arched(c + s * x, z, 0, ha - 1, x == n + 1 ? -s : x == H - 1 ? s : 0, Direction.Axis.X);
        }
        // ---- windows, buttresses
        int half = lev < 4 ? 0 : 1, sill = lev < 3 ? 2 : 3;
        for (Direction q : new Direction[]{Direction.WEST, Direction.EAST}) {
            if (aisles) {
                Face a = f.face(out, q);
                side(a, sill, ha - 1, 1, a.n - 2, true, half);
                Face u = f.face(ship, q);
                int from = ha + 2 + (H - n) / 2 + 1;
                int[] ps = Frame.posts(u.n, bay());
                for (int j = 0; j + 1 < ps.length; j++) { int m = (ps[j] + ps[j + 1]) / 2; if (from < hi - 1) window(u, m, from, hi - 1, lev > 7 ? half : 0); else for (int y = hi - 1; y < hi; y++) u.set(m, y, 0, pane(0, 0)); }
            } else {
                Face a = f.face(ship, q);
                int lo = q == Direction.WEST && arms ? ship.z1() - xz0 + 1 : 0, up = q == Direction.EAST && arms ? xz0 - ship.z0() - 1 : a.n - 1;
                side(a, sill, around ? 3 : hi - 2, Math.max(1, lo), Math.min(a.n - 2, up), !around && (n + 2 < c || lev > 4), half);
                if (choir) side(f.face(quire, q), sill, hc - 2, 1, ze - zc - 1, false, 0);
            }
            if (arms) {
                Face a = f.face(arm, q);
                if (lev > 6 && l.t != Tradition.BOREAL) rose(a, a.n / 2, hi - 3); else window(a, a.n / 2, sill, hi - 1, half);
                if (lev > 6) for (int o = -1; o <= 1; o += 2) window(a, a.n / 2 + 2 * o, 2, 4, 0);
            }
        }
        // ---- arcades between nave and aisles
        if (aisles) for (Direction q : new Direction[]{Direction.WEST, Direction.EAST}) {
            Face a = f.face(ship, q);
            int[] ps = Frame.posts(a.n, bay());
            for (int j = 0; j + 1 < ps.length; j++) for (int i = ps[j] + 1; i < ps[j + 1]; i++) {
                int z = a.pz(i, 0);
                if (z <= za || z >= out.z1()) continue;
                boolean open = arms && z > xz0 && z < xz1;
                if (open) continue;
                arched(a.px(i, 0), z, 0, ha - 1, i == ps[j] + 1 ? (q == Direction.EAST ? -1 : 1) : i == ps[j + 1] - 1 ? (q == Direction.EAST ? 1 : -1) : 0, Direction.Axis.Z);
            }
            for (int i : ps) if (a.pz(i, 0) > za && a.pz(i, 0) < out.z1()) for (int y = 0; y < ha; y++) k.set(a.px(i, 0), y, a.pz(i, 0), y == 0 ? l.p.dressed() : pillar.at(a.px(i, 0), y, a.pz(i, 0)));
        }
        // ---- roofs
        int eave = Math.min(1, c - n);
        if (flat) {
            if (choir) terrace(quire, hc + 1);
            if (arms) terrace(arm, hi + 1);
            terrace(ship, hi + 1);
            if (arms) for (int x = c - n; x <= c + n; x++) for (int z = xz0; z <= xz1; z++) { k.set(x, hi + 1, z, l.floor.at(x, hi + 1, z)); for (int y = 2; y < 5; y++) k.set(x, hi + y, z, y == 2 && ship.inside(x, z) ? bottom(l.infillSlab) : Frame.AIR); }
        } else {
            if (choir) {
                Roof r = new Roof(Math.max(0, quire.x0() - 1), zc + 1, Math.min(w - 1, quire.x1() + 1), Math.min(d - 1, ze + 1), pitch == 1 ? hc + 1 : hc, pitch, 0, Direction.WEST, Direction.EAST);
                if (tiers()) r.slope(Direction.SOUTH, 0);
                f.roofs(roof, r);
                f.upToRoof(quire, hc + 1, wall, course);
            }
            List<Roof> rs = new ArrayList<>();
            Roof main = gable(ship, false, hi, pitch, eave, 1);
            if (tiers()) main.slope(Direction.NORTH, 2 * Math.max(1, n / 2)).slope(Direction.SOUTH, 2 * Math.max(1, n / 2));
            rs.add(main);
            if (arms) rs.add(gable(arm, true, hi, pitch, 1, 1));
            f.roofs(roof, rs.toArray(new Roof[0]));
            f.upToRoof(ship, hi + 1, wall, course);
            if (arms) f.upToRoof(arm, hi + 1, wall, course);
        }
        // ---- ceilings
        ceiling(ship, false, hi);
        if (arms) ceiling(arm, true, hi);
        if (choir) ceiling(quire, false, hc);
        if (aisles && !flat && hi - ha > 4 && n > 2) nave(ship, arms);
        // ---- chancel arch
        if (choir) {
            int o = quire.x1() - c - 1;
            for (int x = -o; x <= o; x++) arched(c + x, zc, 0, hc - 1, x == -o ? -1 : x == o ? 1 : 0, Direction.Axis.X);
        }
        int hz = Math.min(hc, aisles ? hi : hc);
        if (ra > 0) apse(c, ze, ra, Math.max(4, hz - (lev < 3 ? 0 : 2)), true);
        else east(at(choir ? quire.x1() : c + n, ze, choir ? quire.w() : 2 * n + 1, Direction.SOUTH), aisles || !choir ? hi : hc);
        if (end == End.THREE && aisles) for (int s = -1; s <= 1; s += 2) apse(c + s * (n + H) / 2, ze, Math.max(1, (H - n - 1) / 2), ha - 1, false);
        // ---- front
        Face front = f.face(ship, Direction.NORTH);
        if (place != Place.WEST) {
            door(front, n);
            if (lev > 5 && !timber && !flat) rose(front, n, hi - 2); else if (hi > 5 && !around) window(front, n, Math.max(4, hi - 3 - lev / 3), hi - (flat ? 1 : 0), half);
            if (l.t == Tradition.SAVANNA && lev > 5) for (int y : lev == 9 ? new int[]{7, 15, 18} : new int[]{6, hi - 1}) for (int o = 1 - n; o < n; o += 2)
                if (front.free(n + o, y, 1) && !front.free(n + o, y, 0)) front.put(n + o, y, 1, Frame.log(B("stripped_" + l.frameWood + "_log"), Direction.Axis.Z));
            if (lev == 9) {   // a row of small windows between two courses
                for (int o = -4; o <= 4; o += 2) for (int y = 10; y < 13; y++) front.set(n + o, y, 0, y == 12 ? stair(mould, Direction.SOUTH, true) : pane(y, 0));
                for (int o = -5; o <= 5; o++) for (int y = 9; y <= 13; y += 4) front.put(n + o, y, 1, top(course));
            }
            if (porch > 0 && (place != Place.FRAME || lev > 2)) porch(lev < 5 ? 2 : Math.min(n, 4));
        }
        if (aisles && place != Place.TWIN) for (int s = -1; s <= 1; s += 2) {   // the ends of the aisles
            Face a = f.face(out, Direction.NORTH);
            int m = a.n / 2 + s * (n + H + 1) / 2;
            if (place != Place.SIDE || Math.abs(c + s * (n + H + 1) / 2 - tx) > t + 1) window(a, m, sill, ha - 1, H - n > 4 ? half : 0);
        }
        if (arms && lev > 4) for (Direction q : new Direction[]{Direction.WEST, Direction.EAST}) if (roll(q == Direction.WEST ? 10 : 11) < 0.5 && lev < 7) { Face a = f.face(arm, q); int at = q == Direction.WEST ? a.n - 3 : 2; f.door(a, at, 0, l.door, false); a.set(at, 2, 0, l.p.dressed()); }
        if (around) walk(ship);
        inside(ship, aisles, arms, choir ? quire : null);
    }

    /** A covered walk round a small church: a lower roof on posts, open before the door, a rail between the posts. */
    private void walk(Box s) {
        Box v = new Box(s.x0() - 2, s.z0() - 2, s.x1() + 2, s.z1() + 2);
        for (int x = v.x0(); x <= v.x1(); x++) for (int z = v.z0(); z <= v.z1(); z++) {
            if (s.in(x, z)) continue;
            int o = Math.min(Math.min(x - v.x0(), v.x1() - x), Math.min(z - v.z0(), v.z1() - z));   // 0 at the posts, 1 at the wall
            boolean way = Math.abs(x - c) < 2 && z < s.z0();
            k.set(x, -1, z, timber ? deck : paving.at(x, -1, z));
            int along = z == v.z0() || z == v.z1() ? x - v.x0() : z - v.z0(), len = z == v.z0() || z == v.z1() ? v.w() : v.d();
            boolean post = o == 0 && (Frame.has(Frame.posts(len, 3), along) && !way || x == c - 2 && z == v.z0() || x == c + 2 && z == v.z0());
            for (int y = 0; y < 3; y++) if (post) k.set(x, y, z, y == 0 && !timber ? l.p.dressed() : timber ? l.fence : mullion()); else if (o == 0 && y == 0 && !way) k.set(x, y, z, l.fence);
            Direction in = o == 0 || o == 1 ? x - v.x0() == o && z - v.z0() >= o && v.z1() - z >= o ? Direction.EAST : v.x1() - x == o && z - v.z0() >= o && v.z1() - z >= o ? Direction.WEST : z - v.z0() == o ? Direction.SOUTH : Direction.NORTH : Direction.NORTH;
            if (pitch == 1) k.set(x, 3, z, o == 0 ? bottom(roof.slab().at(x, 3, z)) : top(roof.slab().at(x, 3, z)));
            else { k.set(x, 3 + o, z, stair(roof.stair().at(x, 3 + o, z), in, false)); if (o == 1) k.set(x, 3, z, bottom(beam)); }
            k.roofTop.max(x, z, 2 * (3 + (pitch == 1 ? 0 : o)) + 2);
        }
        for (int s2 = -1; s2 <= 1; s2 += 2) k.set(c + s2 * 2, 2, s.z0() - 1, hanging(B("lantern")));
        if (pitch == 1 || timber) for (int s2 = -1; s2 <= 1; s2 += 2) for (int z = s.z0() + 3; z <= s.z1(); z += 5) if (k.free(c + s2 * (n + 1), 2, z)) k.set(c + s2 * (n + 1), 2, z, hanging(B("lantern")));
    }

    /** Two posts and a beam with a small roof for the bell, before the church or beside its porch. */
    private void frame() {
        int s = chance(8, 0.5) ? -1 : 1, x = around ? c + s * (n - 1) : s < 0 ? 1 : w - 2, z = around ? 0 : 1;
        if (around) { place = Place.GABLE; bells(); return; }
        for (int o = -1; o <= 1; o += 2) for (int y = 0; y < 4; y++) k.set(x + o, y, z, y == 0 ? l.p.dressed() : timber ? corner.at(0, 0, 0) : corner.at(x + o, y, z));
        for (int o = -1; o <= 1; o++) {
            k.set(x + o, 4, z, beamlog(Direction.Axis.X));
            k.set(x + o, 5, z, bottom(caps.slab().at(x + o, 5, z)));
            for (int e = -1; e <= 1; e += 2) k.set(x + o, 4, z + e, top(caps.slab().at(x + o, 4, z + e)));
        }
        bell(x, 3, z);
    }

    private boolean tiers() { return l.t == Tradition.TROPICS; }

    /** The end wall behind the altar: one tall window, or three in a large church. */
    private void east(Face a, int top) {
        int m = a.n / 2, y1 = top - 1;
        if (lev > 5 && a.n > 8 && !flat && !timber && !around && y1 > 8) {
            if (y1 > 13 && k.roll(248) < 0.5) {   // three lights under a rose
                for (int o = -2; o <= 2; o += 2) window(a, m + o, 3, y1 - 8, 0);
                rose(a, m, y1 - 3);
            } else great(a, m, 3, y1);
            if (a.n > 13) for (int o = -5; o <= 5; o += 10) window(a, m + o, 3, top - 4, 0);
            return;
        }
        window(a, m, lev < 3 ? 2 : 3, around ? 3 : Math.max(4, top - 1 - (flat ? 1 : 0)), lev < 3 ? 0 : 1);
        if (lev > 6 && a.n > 9) for (int o = -4; o <= 4; o += 8) window(a, m + o, 3, top - 4, a.n > 11 ? 1 : 0);
    }

    /** A window of three lights and five wide, its head rising to the middle in steps. */
    private void great(Face a, int i, int y0, int y1) {
        for (int j = -2; j <= 2; j++) {
            int up = y1 - Math.abs(j);
            for (int y = y0; y <= up; y++) a.set(i + j, y, 0, Math.abs(j) == 1 && y < y1 - 3 ? mullion() : pane(y - y0, j));
            if (j != 0) a.set(i + j, up + 1, 0, stair(mould, j < 0 ? Direction.WEST : Direction.EAST, true));
            a.put(i + j, y0 - 1, 1, top(course));
        }
        for (int s = -3; s <= 3; s += 6) for (int y = y0; y <= y1 - 2; y += 2) a.paint(i + s, y, corner);
        a.paint(i, y1 + 1, corner);
    }

    private Face at(int x, int z, int n, Direction out) { return f.new Face(x, z, n, out); }

    /** One column of an opening from row y0 to y1; at its edge ({@code side} -1 or 1) the head is rounded. */
    private void arched(int x, int z, int y0, int y1, int side, Direction.Axis axis) {
        for (int y = y0; y < y1; y++) k.set(x, y, z, Frame.AIR);
        if (side != 0) k.set(x, y1 - 1, z, stair(timber ? l.boardStair : mould, axis == Direction.Axis.X ? side < 0 ? Direction.WEST : Direction.EAST : side < 0 ? Direction.NORTH : Direction.SOUTH, true));
    }

    /** What is seen above: 0 boards, 1 the open roof frame, 2 a barrel vault, 3 cross vaults, 4 the beams of a flat roof. */
    private int above;
    private Paint vaulting;

    private void overhead() {
        double q = roll(14);
        above = flat ? 4 : lev < 3 ? q < 0.5 && pitch == 2 ? 1 : 0 : switch (l.t) {
            case BOREAL, TROPICS -> 1;
            case NORTH_COAST -> q < 0.5 ? 2 : 1;
            case WET_HILLS -> q < 0.4 ? 2 : 1;
            case HIGHLAND -> lev > 5 ? q < 0.65 ? 3 : 1 : q < 0.25 ? 2 : 1;
            case COAST, STEPPE -> lev > 5 ? q < 0.6 ? 3 : 2 : 2;
            default -> lev > 5 ? q < 0.65 ? 3 : 2 : q < 0.5 ? 2 : 1;
        };
        vaulting = l.t == Tradition.HIGHLAND ? paving : timber || l.t == Tradition.WET_HILLS ? Frame.plain(l.board) : Frame.plain(B("smooth_quartz"));
    }

    /** The ceiling over a part of the church whose walls end in row {@code y}, its ridge along x or z. */
    private void ceiling(Box b, boolean alongX, int y) {
        int len = alongX ? b.w() : b.d(), half = ((alongX ? b.d() : b.w()) - 1) / 2, mid = alongX ? (b.z0() + b.z1()) / 2 : (b.x0() + b.x1()) / 2, from = alongX ? b.x0() : b.z0();
        int[] ps = Frame.posts(len, bay());
        int spring = above == 3 ? y - (lev < 8 ? 3 : lev == 8 ? 4 : 5) : y - 1;
        double rise = above == 3 ? Math.min(half, y - spring + 2) : Math.min(half, y - spring + 0.45 * half + (pitch == 2 ? 1 : 0));
        BlockState rib = l.p.dressed(), slab = timber || l.t == Tradition.WET_HILLS ? beam : B(l.t == Tradition.HIGHLAND ? Look.name(l.p.dressedStairs()).replace("_stairs", "_slab") : "smooth_quartz_slab");
        BlockState tie = Frame.log(timber ? corner.at(0, 0, 0) : l.post, alongX ? Direction.Axis.Z : Direction.Axis.X), strut = timber ? l.fence : B(l.frameWood + "_fence");
        for (int i = 1, j = 0; i < len - 1; i++) {
            while (j + 1 < ps.length - 1 && ps[j + 1] <= i) j++;
            int s = from + i;
            double centre = (ps[j] + ps[j + 1]) / 2.0, reach = (ps[j + 1] - ps[j]) / 2.0;
            boolean post = Frame.has(ps, i), arms = plan == Plan.CROSS || cross;
            if (arms && !alongX && s > xz0 && s < xz1) {   // the crossing is one bay
                if (place == Place.CROSSING) continue;
                centre = (xz0 + xz1) / 2.0 - from;
                reach = (xz1 - xz0) / 2.0;
                post = false;
            }
            if (arms && alongX && Math.abs(s - c) < n) continue;
            for (int o = 1 - half; o < half; o++) {
                int x = alongX ? s : mid + o, z = alongX ? mid + o : s;
                if (above == 0) { k.set(x, y, z, bottom(beam)); continue; }
                if (above == 4) { if ((i & 1) == 0) k.set(x, y, z, tie); continue; }
                Integer r = k.roofBottom.get(x, z);
                int limit = r == null ? 2 * y + 1 : r;
                if (above == 1) {
                    if (!post) continue;
                    k.set(x, y, z, tie);
                    if (o == 0 || half > 4 && Math.abs(o) == (half + 1) / 2) for (int v = y + 1; 2 * v + 2 <= limit; v++) k.set(x, v, z, strut);
                    continue;
                }
                double p = o / (half - 0.3), q = (i - centre) / (reach + 0.2), h = Math.sqrt(Math.max(0, 1 - p * p));
                if (above == 3) h = Math.max(h, Math.sqrt(Math.max(0, 1 - q * q)));
                int t = Math.min(2 * spring + (int) Math.round(2 * rise * h), limit - 1);
                boolean band = post && !timber && l.t != Tradition.WET_HILLS;
                if (post && timber) { t--; }
                BlockState u = band ? B(Look.name(rib)) : null, m = band ? course : slab;
                k.set(x, Math.floorDiv(t, 2), z, (t & 1) == 0 ? bottom(m) : top(m));
                for (int v = Math.floorDiv(t, 2) + 1; 2 * v + 2 <= limit; v++) k.set(x, v, z, u != null ? u : vaulting.at(x, v, z));
            }
        }
        if (above == 4) for (int i = 2; i < len - 1; i += 2) for (int o = -1; o <= 1; o += 2) {
            int x = alongX ? from + i : mid + o * (half - 1), z = alongX ? mid + o * (half - 1) : from + i;
            if ((plan == Plan.CROSS || cross) && (alongX ? Math.abs(x - c) <= n : z >= xz0 && z <= xz1)) continue;
            if (k.free(x, y - 1, z) && !k.free(alongX ? x : x + o, y - 1, alongX ? z + o : z)) k.set(x, y - 1, z, stair(l.boardStair, alongX ? o < 0 ? Direction.NORTH : Direction.SOUTH : o < 0 ? Direction.WEST : Direction.EAST, true));
        }
    }

    /** What leads the eye along the high walls of a nave: a ledge over the arches, and a slender shaft from it to every rib of the vault. */
    private void nave(Box ship, boolean arms) {
        int y = ha + 1;
        int[] ps = Frame.posts(ship.d(), bay());
        for (int s = -1; s <= 1; s += 2) for (int z = ship.z0() + 1; z < ship.z1(); z++) {
            if (arms && z >= xz0 && z <= xz1) continue;
            int x = c + s * (n - 1);
            if (!Kit.full(k.at(x + s, y, z)) || !k.free(x, y, z)) continue;
            k.set(x, y, z, bottom(course));
            if (!Frame.has(ps, z - ship.z0())) continue;
            if (k.free(x, y - 1, z)) k.set(x, y - 1, z, stair(mould, s < 0 ? Direction.WEST : Direction.EAST, true));
            for (int v = y + 1; v < hi && k.free(x, v, z) && Kit.full(k.at(x + s, v, z)); v++) k.set(x, v, z, mullion());
        }
    }

    /** A round end against the wall in row z: a half drum with a half cone, three windows in the main one. */
    private void apse(int cx, int z, int r, int high, boolean main) {
        double R = r + 0.3;
        for (int x = -r; x <= r; x++) for (int q = 0; q <= r; q++) {
            double s = Math.sqrt(x * x + q * q);
            if (s > R + 0.3 || z + q >= d) continue;
            boolean in = Math.sqrt(x * x + (q + 1) * (q + 1)) <= R + 0.3 && Math.sqrt((Math.abs(x) + 1) * (Math.abs(x) + 1) + q * q) <= R + 0.3;
            int px = cx + x, pz = z + q;
            k.set(px, -1, pz, in ? paving.at(px, -1, pz) : foot.at(px, 0, pz));
            for (int y = 0; y < high; y++) k.set(px, y, pz, in ? Frame.AIR : y < (lev > 5 ? 2 : 1) ? foot.at(px, y, pz) : wall.at(px, y, pz));
            if (in) k.set(px, high, pz, bottom(beam)); else k.set(px, high, pz, timber ? Frame.log(corner.at(0, 0, 0), x == 0 ? Direction.Axis.X : Direction.Axis.Z) : corner.at(px, high, pz));
        }
        boolean wide = main && r > 2 && high > 6 && !flat && z + r < d;
        if (wide) window(at(cx + r, z + r, 2 * r + 1, Direction.SOUTH), r, 3, high - 2, 2);
        for (int y = 2; y < high - 1; y++) {
            if (z + r < d && !wide) k.set(cx, y, z + r, pane(y, 0));
            if (main && r > 2) for (int s = -1; s <= 1; s += 2) k.set(cx + s * r, y, z + 1, pane(y, 0));
        }
        if (flat) { for (int x = -r; x <= r; x++) for (int q = 0; q <= r; q++) if (Math.sqrt(x * x + q * q) <= R + 0.3) k.set(cx + x, high + 1, z + q, q == 0 ? k.at(cx + x, high + 1, z + q) : bottom(l.infillSlab)); return; }
        for (int x = -r - 1; x <= r + 1; x++) for (int q = 1; q <= r + 1; q++) {
            double s = R + 1.2 - Math.sqrt(x * x + q * q);
            if (s < 0 || z + q >= d) continue;
            int h = (int) Math.floor(s * (pitch == 1 ? 1 : 1.6)), y = high + (h + 1) / 2;
            int px = cx + x, pz = z + q;
            if (!k.free(px, y, pz)) continue;
            k.set(px, y, pz, (h & 1) == 1 ? bottom(roof.slab().at(px, y, pz)) : top(roof.slab().at(px, y, pz)));
            for (int yy = y - 1; yy > high; yy--) put(px, yy, pz, roof.full().at(px, yy, pz));
        }
    }

    /** The door under its round head; two leaves in a large church. */
    private void door(Face a, int i) {
        boolean two = lev > 5;
        for (int y = 0; y < 4; y++) for (int j = i - 2; j <= i + 2; j++) if (a.plot(j, 1)) a.set(j, y, 1, Frame.AIR);
        for (int j = i - 1; j <= i + 1; j++) for (int y = 0; y < (two ? 4 : 3); y++) if (two || j == i) a.set(j, y, 0, corner.at(a.px(j, 0), y, a.pz(j, 0)));
        a.set(i, 2, 0, l.p.dressed());
        f.door(a, i, 0, l.door, false);
        if (two) for (int s = -1; s <= 1; s += 2) f.door(a, i + s, 0, l.door, s > 0);
        if (two) for (int s = -1; s <= 1; s++) a.set(i + s, 2, 0, s == 0 ? pane(0, 0) : stair(mould, s < 0 ? Direction.WEST : Direction.EAST, true));
        if (lev > 7 && a.plot(i, 1)) {   // a deep portal, its gable over the doors
            for (int s = -1; s <= 1; s += 2) for (int o = 2; o <= 3; o++) for (int y = 0; y < (o == 2 ? 5 : 4); y++) a.set(i + s * o, y, 1, y == 0 ? l.p.dressed() : (timber ? corner : pillar).at(a.px(i, 1), y, a.pz(i, 1)));
            for (int x = -3; x <= 3; x++) {
                int y = 7 - Math.abs(x);
                for (int v = 4 + (Math.abs(x) < 2 ? 0 : 1); v <= y; v++) a.set(i + x, v, 1, corner.at(a.px(i + x, 1), v, a.pz(i + x, 1)));
                a.set(i + x, y + 1, 1, x == 0 ? bottom(course) : stair(mould, x < 0 ? Direction.EAST : Direction.WEST, false));
            }
            for (int s = -1; s <= 1; s += 2) { a.set(i + s, 3, 1, stair(mould, s < 0 ? Direction.WEST : Direction.EAST, true)); a.set(i + s, 3, 0, pane(1, 1)); a.set(i + s * 3, 4, 1, corner.at(0, 4, 0)); }
            a.set(i, 3, 0, pane(0, 0));
            k.doorAt(a.px(i, 1), 0, BuildingCatalogue.DOOR_FRONT);
            return;
        }
        a.put(i, two ? 3 : 2, 1, top(course));
        if (l.t != Tradition.STEPPE) for (int s = -1; s <= 1; s += 2) a.put(i + s, two ? 3 : 2, 1, top(course));
        k.doorAt(a.px(i, 1), 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A porch before the door: arches or posts and a roof of its own. */
    private void porch(int half) {
        int high = lev < 5 ? 3 : 4, z0 = zn - porch, z1 = zn - 1;
        Box b = new Box(c - half, z0, c + half, zn);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = z0; z <= z1; z++) k.set(x, -1, z, paving.at(x, -1, z));
        for (Direction q : new Direction[]{Direction.EAST, Direction.NORTH, Direction.WEST}) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) {
                int x = a.px(i, 0), z = a.pz(i, 0);
                if (z == zn) continue;
                boolean post = i == 0 && q != Direction.WEST || i == a.n - 1 && q != Direction.EAST || (x == b.x0() || x == b.x1()) && z == z0 || q == Direction.NORTH && half > 3 && Math.abs(x - c) == 2;
                for (int y = 0; y <= high; y++) {
                    if (y == high) a.set(i, y, 0, timber ? Frame.log(corner.at(0, 0, 0), Direction.Axis.X) : wall.at(x, y, z));
                    else if (post) a.set(i, y, 0, y == 0 ? l.p.dressed() : timber ? l.fence : flat ? wall.at(x, y, z) : pillar.at(x, y, z));
                    else a.set(i, y, 0, y == 0 && q != Direction.NORTH ? foot.at(x, y, z) : Frame.AIR);
                }
                if (!post && !timber) {
                    boolean l0 = i > 0 && post(q, a, i - 1, half, z0, b), r0 = i < a.n - 1 && post(q, a, i + 1, half, z0, b);
                    if (l0 != r0) a.set(i, high - 1, 0, stair(mould, l0 ? Direction.WEST : Direction.EAST, true));
                }
            }
        }
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = z0 + 1; z < zn; z++) k.set(x, high, z, bottom(beam));
        k.set(c, high - 1, z0 + 1, hanging(B("lantern")));
        if (flat) {
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = z0; z < zn; z++) if (x == b.x0() || x == b.x1() || z == z0) k.set(x, high + 1, z, (x + z & 1) == 0 ? wall.at(x, high + 1, z) : bottom(l.infillSlab)); else { k.set(x, high, z, l.floor.at(x, high, z)); k.set(x, high + 1, z, bottom(l.infillSlab)); }
            return;
        }
        Roof r = new Roof(Math.max(0, b.x0() - 1), Math.max(0, z0 - 1), Math.min(w - 1, b.x1() + 1), z1, pitch == 1 ? high + 1 : high, pitch, 0, Direction.WEST, Direction.EAST);
        if (tiers()) r.slope(Direction.NORTH, 0);
        f.roofs(roof, r);
        f.upToRoof(at(b.x0(), z0, b.w(), Direction.NORTH), high + 1, wall, course);
    }

    private boolean post(Direction q, Face a, int i, int half, int z0, Box b) {
        int x = a.px(i, 0), z = a.pz(i, 0);
        return z == zn || (x == b.x0() || x == b.x1()) && z == z0 || q == Direction.NORTH && half > 3 && Math.abs(x - c) == 2;
    }

    // ================================================================================================= round churches

    private static double far(int x, int z, boolean oct) { return oct ? Math.max(Math.max(Math.abs(x), Math.abs(z)), (Math.abs(x) + Math.abs(z)) / 1.42) : Math.sqrt(x * x + z * z); }

    /** Eight-sided in timber, round in stone: one room under a cone or a dome, an apse, a small porch or the tower before it. */
    private void round() {
        boolean oct = timber || l.t == Tradition.INLAND;
        int cz = zn + n, high = hi - (lev > 3 ? 1 : 0);
        double R = n + (oct ? 0 : 0.3);
        for (int x = -n; x <= n; x++) for (int z = -n; z <= n; z++) {
            if (far(x, z, oct) > R + 0.3) continue;
            int px = c + x, pz = cz + z;
            boolean in = inside(x, z, R, oct);
            k.set(px, -1, pz, in ? paving.at(px, -1, pz) : foot.at(px, 0, pz));
            boolean post = timber && !in && !(x == 0 || z == 0 || Math.abs(x) == Math.abs(z)) && far(x, z, oct) > n - 0.5 && (Math.abs(x) == n || Math.abs(z) == n) && !inside(x + Integer.signum(x), z, R, oct) && far(x + (Math.abs(z) == n ? Integer.signum(x) : 0), z + (Math.abs(x) == n ? Integer.signum(z) : 0), oct) > R + 0.3;
            for (int y = 0; y <= high; y++) k.set(px, y, pz, in ? y == high ? bottom(beam) : Frame.AIR : y < (lev > 5 ? 2 : 1) ? foot.at(px, y, pz) : y == high || post ? corner.at(px, y, pz) : wall.at(px, y, pz));
        }
        // ---- windows on the diagonals and the sides
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) window(at(c + q.getStepX() * n + (q == Direction.WEST ? 0 : 0), cz - 2 * q.getStepX(), 5, q), 2, 2, high - 2, oct || n > 5 ? 1 : 0);
        int e = 0;
        for (int i = n; i > 0; i--) if (far(i, i, oct) <= R + 0.3) { e = i; break; }
        for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) for (int y = 2; y < high - 1; y++) k.set(c + sx * e, y, cz + sz * e, pane(y, 0));
        // ---- the roof
        boolean dome = cap == Cap.DOME || cap == Cap.BULB && place != Place.WEST || flat && l.t == Tradition.DESERT;
        int base = high + 1;
        if (dome) {
            double rd = n > 4 ? (int) Math.max(2, n * 0.62) + 0.25 : n - 0.2;
            if (n > 4) {   // a low ring of roof round a drum
                rings(c, cz, R + 1, oct, base, flat ? 0 : 1, roof, rd);
                int dy = base + (flat ? 1 : (int) ((R + 1 - rd) / 2) + 1), dt = dy + (lev > 4 ? 3 : 2);
                drum(c, cz, rd, high, dt, true);
                dome(c, cz, rd, dt + 1);
            } else dome(c, cz, R - 0.3, base);
        } else if (l.t == Tradition.SAVANNA) rings(c, cz, R + 1, oct, base, 2, sh.l.flat ? roof : l.tile, -1);
        else rings(c, cz, R + 1, oct, base, l.t == Tradition.WET_HILLS && pitch == 1 ? 1 : 2, roof, -1);
        // ---- way in and end
        Face front = at(c - 2, zn, 5, Direction.NORTH);
        if (place != Place.WEST) { door(front, 2); if (porch > 0) porch(2); }
        int far = zn + 2 * n;
        if (ra > 0 && far + ra + 1 < d) { apse(c, far, ra, Math.max(4, high - 2), true); for (int x = -ra + 1; x < ra; x++) arched(c + x, far, 0, Math.max(3, high - 3), x == -ra + 1 ? -1 : x == ra - 1 ? 1 : 0, Direction.Axis.X); }
        ze = far;
        // ---- inside
        Room r = in.room(new Box(c - n + 1, zn + 1, c + n - 1, far - 1), 0, high, new int[]{c, zn + 1}, new int[]{c, zn + 2});
        for (int x = c - n + 1; x < c + n; x++) for (int z = zn + 1; z < far; z++) if (!inside(x - c, z - cz, R, oct)) r.take(x, z);
        for (int z = zn + 1; z < far; z++) r.keep(c, z);
        altar(r, c, far - 1);
        for (int z = zn + 4; z < far - 3; z += 2) for (int x = c - n + 2; x < c + n - 1; x++) if (Math.abs(x - c) > 1 && r.has(x - 1, z) && inside(x - c + Integer.signum(x - c), z - cz, R, oct)) r.put(x, z, stair(l.boardStair, Direction.NORTH, false));
        int light = Math.min(5, high - 1);
        hang(c, cz, light);
        if (n > 4) for (int s = -1; s <= 1; s += 2) { hang(c + s * (n - 2), cz, light); hang(c, cz + s * (n - 2), light); }
    }

    private boolean inside(int x, int z, double r, boolean oct) {
        for (Direction q : Frame.SIDES) if (far(x + q.getStepX(), z + q.getStepZ(), oct) > r + 0.3) return false;
        return far(x, z, oct) <= r + 0.3;
    }

    /** A roof in rings over a round or eight-sided room, {@code slope} half blocks a row (0 flat with a parapet); open inside radius {@code hole}. */
    private void rings(int cx, int cz, double r, boolean oct, int base, int slope, Cover m, double hole) {
        int a = (int) Math.ceil(r);
        for (int x = -a; x <= a; x++) for (int z = -a; z <= a; z++) {
            double q = far(x, z, oct);
            int px = cx + x, pz = cz + z;
            if (q > r + 0.3 || q < hole - 0.7 || px < 0 || pz < 0 || px >= w || pz >= d) continue;
            if (slope == 0) {
                if (q > r - 0.7) continue;
                k.set(px, base, pz, q > r - 1.7 ? wall.at(px, base, pz) : l.floor.at(px, base, pz));
                k.set(px, base + 1, pz, q > r - 1.7 && (x + z & 1) == 0 ? wall.at(px, base + 1, pz) : bottom(l.infillSlab));
                k.roofTop.max(px, pz, 2 * base + 2);
                continue;
            }
            int h = Math.max(0, (int) Math.floor(r + 0.3 - q));
            int y = slope == 1 ? base + h / 2 : base - 1 + h;
            boolean peak = x == 0 && z == 0;
            if (slope == 1) k.set(px, y, pz, (h & 1) == 0 ? bottom(m.slab().at(px, y, pz)) : top(m.slab().at(px, y, pz)));
            else k.set(px, y, pz, peak ? m.full().at(px, y, pz) : stair(m.stair().at(px, y, pz), Tower.inward(x, z), false));
            for (int yy = y - 1; yy >= Math.max(base, y - (slope == 1 ? 1 : 2)); yy--) put(px, yy, pz, m.full().at(px, yy, pz));
            k.roofTop.max(px, pz, 2 * y + 2);
            k.roofBottom.max(px, pz, 2 * y);
        }
    }

    // ================================================================================================= domes

    /** A square hall, a dome on a drum over its middle on four pillars, small ones over the corners of a larger one. */
    private void domed() {
        Box b = new Box(c - H, zn, c + H, ze);
        int cz = (zn + ze) / 2 + (lev > 3 ? 1 : 0), p = Math.max(2, Math.round(H * 0.42f));
        f.floor(b, -1, paving);
        f.hollow(b, 0, hi);
        walls(b, hi);
        for (Direction q : new Direction[]{Direction.WEST, Direction.EAST}) { Face a = f.face(b, q); side(a, 3, hi - 2, 1, a.n - 2, true, 1); }
        double rd = p + 0.3;
        if (flat) terrace(b, hi + 1);
        else {
            Roof r = gable(b, false, hi, 1, 1, 1);
            r.slope(Direction.NORTH, 0).slope(Direction.SOUTH, 0);
            f.roofs(roof, r);
            f.upToRoof(b, hi + 1, wall, course);
        }
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) k.set(x, hi, z, bottom(beam));
        int dy = flat ? hi + 2 : hi + 1 + (H - p) / 2 + 1, dt = dy + (lev < 5 ? 2 : lev < 8 ? 3 : 5) + (l.t == Tradition.COAST ? 2 : 0);
        drum(c, cz, rd, hi, dt, true);
        dome(c, cz, rd, dt + 1);
        if (lev > 4 && l.t != Tradition.SAVANNA) for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) {   // the small ones
            int x = c + sx * (H - 2), z = sz < 0 ? zn + 2 + (place == Place.WEST ? 0 : 0) : ze - 2, y = Math.max(hi + 1, k.roofTopY(x, z));
            double q = lev < 8 ? 1.5 : 2.3;
            if (lev < 6 && sz < 0) continue;
            drum(x, z, q, hi + 1, y + (lev < 8 ? 2 : 4), false);
            dome(x, z, q, y + (lev < 8 ? 3 : 5));
        }
        for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) {   // pillars and the arches between them
            int x = c + sx * p, z = cz + sz * p;
            if (z <= zn + 1 || z >= ze - 1 || H - p < 2) continue;
            for (int y = 0; y < hi; y++) k.set(x, y, z, y == 0 ? l.p.dressed() : pillar.at(x, y, z));
            k.set(x - sx, hi - 1, z, stair(mould, sx < 0 ? Direction.WEST : Direction.EAST, true));
            k.set(x, hi - 1, z - sz, stair(mould, sz < 0 ? Direction.NORTH : Direction.SOUTH, true));
        }
        int high = Math.max(4, hi - 2);
        if (ra > 0) {
            apse(c, ze, ra, high, true);
            for (int x = -ra + 1; x < ra; x++) arched(c + x, ze, 0, high - 1, x == -ra + 1 ? -1 : x == ra - 1 ? 1 : 0, Direction.Axis.X);
            if (end == End.THREE && H - ra > 3) for (int s = -1; s <= 1; s += 2) apse(c + s * (H - 2), ze, 1, high - 1, false);
        } else east(at(c + H, ze, 2 * H + 1, Direction.SOUTH), hi);
        Face front = f.face(b, Direction.NORTH);
        if (place != Place.WEST) {
            door(front, H);
            if (porch > 0) porch(Math.min(H, lev < 5 ? 3 : 5));
        }
        if (place == Place.WEST) for (int s = -1; s <= 1; s += 2) {   // beside the tower
            int m = (t + H + 1) / 2;
            if (H - t < 3) continue;
            window(front, H + s * m, 3, Math.min(hi - 2, 8), H - t > 4 ? 1 : 0);
            if (hi > 12) window(front, H + s * m, hi - 7, hi - 2, 0);
        }
        if (place != Place.WEST) {
            if (H > 4 && porch > 0) for (int s = -1; s <= 1; s += 2) if (Math.abs(s * (H - 1)) > (lev < 5 ? 3 : 5) + 1) window(front, H + s * (H - 2), 3, hi - 2, 0);
        }
        Room r = in.room(b.grow(-1), 0, hi, new int[]{c, zn + 1}, new int[]{c, zn + 2});
        for (int z = zn + 1; z < ze; z++) r.keep(c, z);
        altar(r, c, ze - 1);
        benches(r, c, 1, zn + 4, ze - 5);
        hang(c, cz, 5);
        for (int s = -1; s <= 1; s += 2) for (int z = zn + 2; z < ze; z += 5) hang(c + s * (H - 2), z, 4);
        for (int z = zn + 2; z < ze; z += 5) if (Math.abs(z - cz) > 2) hang(c, z, 4);
    }

    /** A hollow drum, open to the room below, with narrow windows all round. */
    private void drum(int cx, int cz, double r, int y0, int y1, boolean lit) {
        int a = (int) Math.ceil(r);
        for (int x = -a; x <= a; x++) for (int z = -a; z <= a; z++) {
            double q = Math.sqrt(x * x + z * z);
            if (q > r + 0.3) continue;
            boolean edge = !inside(x, z, r, false);
            for (int y = y0; y <= y1; y++) {
                boolean pane = lit && (x == 0 || z == 0 || Math.abs(x) == Math.abs(z)) && y > y1 - 3 && y < y1;
                k.set(cx + x, y, cz + z, !edge ? r > 2 ? Frame.AIR : wall.at(cx + x, y, cz + z) : pane ? pane(y, 0) : (timber || y == y1 ? corner : wall).at(cx + x, y, cz + z));
            }
        }
    }

    /** The dome or bulb of the region over a drum, with its rod. */
    private void dome(int cx, int cz, double r, int y) {
        boolean bulb = cap == Cap.BULB;
        int up = (int) Math.round(bulb ? 2.6 * r + 1 : r * (l.t == Tradition.DESERT ? 1.05 : 0.8) + 0.5);
        double[] s = new double[up];
        for (int j = 0; j < up; j++) { double q = j / (double) up; s[j] = bulb ? r * bulge(q) : (r + 0.35) * Math.sqrt(Math.max(0.02, 1 - (j + 0.5) * (j + 0.5) / (up * (double) up))); }
        solid(cx, cz, y, s, false, caps, r > 2 && !bulb ? 1.6 : 0);
        k.set(cx, y + up, cz, bulb ? caps.full().at(cx, y + up, cz) : bottom(caps.slab().at(cx, y + up, cz)));
        rod(cx, y + up + (bulb ? 1 : 1), cz);
    }

    /** Outline of an onion, from its foot (0) to its tip (1), as a part of the drum's radius. */
    private static double bulge(double q) {
        double[] v = {0.92, 1.14, 1.24, 1.18, 1.0, 0.76, 0.52, 0.34, 0.22, 0.14, 0.08};
        double x = q * (v.length - 1);
        int i = Math.min(v.length - 2, (int) x);
        return v[i] + (v[i + 1] - v[i]) * (x - i);
    }

    /** Layers of the given radii one on the other, their set-offs sloped with stairs; hollow where the wall is thicker than {@code shell} (0: solid). */
    private void solid(int cx, int cz, int y0, double[] r, boolean oct, Cover m, double shell) {
        for (int j = 0; j < r.length; j++) {
            int a = (int) Math.ceil(r[j] + 0.3), y = y0 + j;
            for (int x = -a; x <= a; x++) for (int z = -a; z <= a; z++) {
                double q = far(x, z, oct);
                if (q > r[j] + 0.3) continue;
                int px = cx + x, pz = cz + z;
                if (px < 0 || pz < 0 || px >= w || pz >= d) continue;
                boolean up = j + 1 < r.length && q <= r[j + 1] + 0.3, below = j == 0 || q <= r[j - 1] + 0.3, edge = x != 0 || z != 0;
                boolean rim = false;
                for (Direction s : Frame.SIDES) rim |= far(x + s.getStepX(), z + s.getStepZ(), oct) > r[j] + 0.3;
                if (shell > 0 && q < r[j] - shell) { k.set(px, y, pz, Frame.AIR); continue; }
                BlockState b = !up && below && rim && edge ? stair(m.stair().at(px, y, pz), Tower.inward(x, z), false) : !below && up && rim && edge ? stair(m.stair().at(px, y, pz), Tower.inward(x, z), true) : m.full().at(px, y, pz);
                k.set(px, y, pz, b);
                k.roofTop.max(px, pz, 2 * y + 2);
            }
        }
    }

    private void rod(int x, int y, int z) {
        if (lev > 2) k.set(x, y, z, timber ? B("dark_oak_fence") : flat ? mullion() : B("iron_bars"));
        k.set(x, lev > 2 ? y + 1 : y, z, B("lightning_rod"));
    }

    // ================================================================================================= inside

    /** The tower over the crossing stands; before it nothing can hang there. */
    private boolean topped;

    /** A lamp on a chain from whatever is above. */
    private void hang(int x, int z, int y) {
        if (!k.free(x, y, z) || (place == Place.CROSSING || crown()) && !topped && Math.abs(x - c) < n && z > xz0 && z < xz1) return;
        k.set(x, y, z, hanging(B("lantern")));
        for (int yy = y + 1; yy < 90 && k.free(x, yy, z); yy++) k.set(x, yy, z, B("iron_chain"));
    }

    private void benches(Room r, int cx, int half, int z0, int z1) {
        for (int z = z0; z <= z1; z += 2) if (xz1 == 0 || Math.abs(2 * z - xz0 - xz1) > 3) for (int x = r.x0 + 1; x < r.x0 + r.nx - 1; x++) if (Math.abs(x - cx) > half) r.put(x, z, stair(l.boardStair, Direction.NORTH, false));
    }

    /** The table with its candles, the desk of the reader, and the workplace of the one who keeps the house. */
    private void altar(Room r, int cx, int z) {
        r.cell[cx - r.x0][z - r.z0] = 0;
        r.put(cx, z, flat ? l.p.dressed() : B("chiseled_stone_bricks"));
        r.on(cx, z, B("white_candle").trySetValue(BlockStateProperties.LIT, true).trySetValue(BlockStateProperties.CANDLES, 3));
        r.job(cx + 1, z, B("brewing_stand"), "cleric");
        if (ra == 0 && plan != Plan.ROUND) for (int s = -2; s <= 2; s++) for (int y = 1; y < 3; y++) if (s != 0 && k.free(cx + s, y, z) && !k.free(cx + s, y, z + 1) && Kit.full(k.at(cx + s, y, z + 1)))   // painted boards on the wall
            k.set(cx + s, y, z, facing(l.shutter, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));
        if (lev > 3) r.job(cx - 2, Math.max(r.z0, z - 3), facing(B("lectern"), Direction.NORTH), "librarian"); else r.put(cx - 1, z, k.flowerPot());
    }

    /** Benches, altar, font, gallery, lamps of a long church. */
    private void inside(Box ship, boolean aisles, boolean arms, Box quire) {
        int last = quire != null ? quire.z1() - 1 : (aisles ? ze : ship.z1()) - 1, first = ship.z0() + 1, stop = quire != null ? zc - 1 : last - (lev > 7 ? 6 : 3);
        int alt = ra > 1 ? last + 1 : last;
        // ---- carpet down the middle, in the choir from side to side
        BlockState cloth = B((l.cloth.equals("white") ? "red" : l.cloth) + "_carpet");
        Room r = in.room(new Box(c - n + 1, first, c + n - 1, ship.z1() - (quire != null ? 1 : 1)), 0, hi, new int[]{c, first}, new int[]{c, first + 1});
        for (int z = r.z0; z < r.z0 + r.nz; z++) r.keep(c, z);
        if (quire != null) {
            Room q = in.room(quire.grow(-1), 0, hc, new int[]{c, zc + 1});
            for (int z = q.z0; z < q.z0 + q.nz; z++) q.keep(c, z);
            altar(q, c, last);
            for (int s = -1; s <= 1; s += 2) for (int z = zc + 1; z < last - 1; z++) if (quire.w() > 6) q.put(c + s * (quire.w() / 2 - 1), z, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, false));
            hang(c, (zc + ze) / 2, 4);
        } else altar(r, c, last);
        benches(r, c, lev > 5 ? 1 : lev < 3 ? 0 : 1, first + (lev > 4 ? 4 : 3), stop - 2);
        if (lev > 2) r.put(c + n - 1, first, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        // ---- lamps
        int high = lev < 3 ? 3 : 4;
        int boat = -9;
        if ((l.t == Tradition.COAST || l.t == Tradition.NORTH_COAST) && lev < 7 && k.roll(249) < 0.4)
            for (int i = 0, m = first + (last - first > 14 ? 9 : 4); i < 9 && boat < 0; i++) { int z = m + ((i & 1) == 0 ? i / 2 : -(i + 1) / 2); if (z > first + 2 && z < last - 2 && boat(z)) boat = z; }
        for (int z = first + 1; z < last; z += 5) if (Math.abs(z - boat) > 2) hang(c, z, lev > 7 ? 6 : high);
        if (n > 3) for (int s = -1; s <= 1; s += 2) for (int z = first + 3; z < last; z += 5) hang(c + s * (n - 1), z, high);
        if (aisles) for (int s = -1; s <= 1; s += 2) {
            int x = c + s * (n + H) / 2;
            for (int z = (place == Place.TWIN ? 2 * t + 2 : first) + 1; z < ze; z += 5) hang(x, z, Math.min(4, ha - 1));
            if (k.free(x, 0, ze - 1)) { k.set(x, 0, ze - 1, l.p.dressed()); k.set(x, 1, ze - 1, B("white_candle").trySetValue(BlockStateProperties.LIT, true)); }
        }
        if (arms && !aisles && H - n > 1) for (int s = -1; s <= 1; s += 2) hang(c + s * (H - 1), (xz0 + xz1) / 2, 4);
        if (arms && aisles) for (int s = -1; s <= 1; s += 2) for (int z = xz0 + 2; z < xz1; z += 4) hang(c + s * (H - 2), z, 5);
        for (int z = first; z < last; z++) if (k.free(c, 0, z)) k.set(c, 0, z, cloth);
        gallery(r, ship, first);
    }

    /** A small ship under the ceiling of a church by the sea, hung up by those who came home. */
    private boolean boat(int z) {
        int y = Math.max(4, hi - 4), half = n > 3 ? 2 : 1;   // no larger than the room bears
        int[] up = new int[2];
        for (int e = 0; e < 2; e++) {   // a chain at the bow and one at the stern
            int q = z + (e == 0 ? -half : half), v = y + 1;
            while (v < y + 9 && k.free(c, v, q)) v++;
            BlockState over = k.at(c, v, q);
            if (v < y + 2 || v > y + 8 || !over.isFaceSturdy(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO, Direction.DOWN)) return false;
            up[e] = v;
        }
        for (int q = z - half; q <= z + half; q++) for (int v = y - 1; v < y + 3; v++) if (!k.free(c, v, q)) return false;
        Chapels.ship(k, l, c, y, z, half, up[0], up[1], true);
        return true;
    }

    /** A gallery over the entrance of a wide church without aisles, with a stair along the wall. */
    private void gallery(Room r, Box ship, int first) {
        if (plan != Plan.HALL || lev < 4 || hi < 7 || ship.d() < 11 || place == Place.WEST && t > n) return;
        int y = 3, deep = 3;
        for (int x = ship.x0() + 1; x < ship.x1(); x++) for (int z = first; z < first + deep; z++) k.set(x, y, z, z == first + deep - 1 ? Frame.log(l.post, Direction.Axis.X) : l.board);
        for (int x = ship.x0() + 1; x < ship.x1(); x++) { k.set(x, y + 1, first + deep - 1, l.fence); }
        int s0 = place == Place.SIDE && tx < c ? -1 : 1, x = s0 > 0 ? ship.x0() + 1 : ship.x1() - 1, z0 = first + deep;   // away from the tower's door
        for (int j = 0; j < 4; j++) {
            int z = z0 + 3 - j;
            k.set(x, j, z, stair(l.boardStair, Direction.NORTH, false));
            for (int v = j + 1; v < j + 4; v++) k.set(x, v, z, Frame.AIR);
            for (int v = 0; v < j; v++) k.set(x, v, z, l.board);
            if (j > 0) for (int v = 0; v < j + 2; v++) k.set(x + s0, v, z, l.fence);
            r.take(x, z);
            r.take(x + s0, z);
        }
        k.set(x, y + 1, first + deep - 1, Frame.AIR);
        for (int s = -1; s <= 1; s += 2) if (n > 3) for (int v = 0; v < y; v++) if (k.free(c + s * 2, v, first + deep - 1)) k.set(c + s * 2, v, first + deep - 1, l.fence);
        put(c + 2, y + 1, first, B("lantern"));
        put(c - 2, y + 1, first, stair(l.boardStair, Direction.NORTH, false));
        put(c, 2, first + 1, hanging(B("lantern")));
    }

    // ================================================================================================= towers

    private boolean crown() { return flat && l.t == Tradition.DESERT && cross && place != Place.CROSSING; }

    private void bells() {
        if (crown()) {   // a dome of its own over the crossing
            int z = (xz0 + xz1) / 2, y = hi + 6;
            double r = n - 0.75;
            drum(c, z, r, hi, y, true);
            dome(c, z, r, y + 1);
            topped = true;
            hang(c, z, 7);
        }
        switch (place) {
            case WEST -> { tower(c, 1 + t, 0, th, true, false); }
            case TWIN -> { boolean odd = chance(17, 0.35); for (int s = -1; s <= 1; s += 2) tower(c + s * (H - t), 1 + t, 0, th - (odd && s == (chance(18, 0.5) ? 1 : -1) ? lev == 9 ? 7 : 5 : 0), false, true); }
            case SIDE, FREE -> tower(tx, place == Place.FREE ? 2 + t : zn + t + (chance(12, 0.4) ? 2 : 0), 0, th, false, false);
            case CROSSING -> over();
            case WALL -> wall();
            case RIDGE -> ridge();
            case FRAME -> frame();
            case GABLE -> { Integer r = k.roofBottom.get(c, zn - 1); if (r != null && k.free(c, r / 2 - 1, zn - 1)) bell(c, r / 2 - 1, zn - 1); }
        }
    }

    /** Rows a cap takes on a tower of half width {@code t}. */
    private int capRows() {
        return switch (cap) { case NEEDLE -> (int) (4.4 * t) + 3; case BULB -> (int) (2.9 * t) + 5; case SADDLE -> t + 2; case GALLERY -> (t > 3 ? t : 2 * t) + 7; case DOME -> t + 4; case BATTLEMENT -> 3; case TIERS -> t + 3; case CONE -> 2 * t + 2; case BELFRY -> t / 2 + 3; case TENT -> t + 4; };
    }

    /** A square tower from row {@code y0}, {@code high} rows to its tip: stages with a course between them, stairs inside, bells under the cap. */
    private void tower(int cx, int cz, int y0, int high, boolean way, boolean twin) {
        int low = t, up = t > 3 && (twin || chance(15, 0.6)) ? t - 1 : t;   // a large tower draws in by a block half way up
        t = up;
        int cr = capRows();
        t = low;
        int top = Math.max(y0 + high - cr, hi + (flat ? 4 : pitch == 2 ? n + 4 : n / 2 + 5)), bh = t < 3 ? 3 : t < 5 ? 5 : 6, fl = top - bh, wt = Math.max(1, t - 2);
        int waist = y0 + (fl - y0) / 2;
        Paint lower = timber && lev > 6 && !tiers() && chance(19, 0.6) ? l.stone : wall, upper = wall;   // a stone foot under a timber tower, another skin above
        if (lev > 4 && chance(20, 0.4)) upper = switch (l.t) {
            case COAST -> Frame.plain(B("bricks"));
            case INLAND -> l.wealth > 0 ? limed() : wall;
            case NORTH_COAST -> Frame.plain(B(Look.name(wall.at(0, 0, 0)).startsWith("pale_oak") ? "mangrove_planks" : "pale_oak_planks"));
            default -> wall;
        };
        Box b = new Box(cx - t, cz - t, cx + t, cz + t), bu = new Box(cx - up, cz - up, cx + up, cz + up);
        boolean loft = timber || l.t == Tradition.WET_HILLS;   // the bell stage is of timber
        for (int y = y0; y <= top; y++) {
            int r = y > waist ? up : t;
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                int q = Math.max(Math.abs(x), Math.abs(z)), px = cx + x, pz = cz + z;
                boolean cor = Math.abs(x) == r && Math.abs(z) == r, thick = q > r - (y >= fl ? 1 : r - t + wt);
                Paint body = y > waist ? upper : y < y0 + (fl - y0) / 4 ? lower : wall, edge = y < y0 + (fl - y0) / 4 && lower != wall ? l.quoin : corner;
                k.set(px, y, pz, !thick ? Frame.AIR : y < y0 + (lev > 5 ? 2 : 1) ? foot.at(px, y, pz) : cor || y == top && !flat ? edge.at(px, y, pz) : body.at(px, y, pz));
            }
        }
        for (int x = -t + 1; x < t; x++) for (int z = -t + 1; z < t; z++) k.set(cx + x, -1, cz + z, paving.at(cx + x, -1, cz + z));
        // ---- courses, corner posts, openings of the bell stage
        List<Integer> bands = new ArrayList<>(List.of(fl - 1));
        if (top - y0 > 16) bands.add(waist);
        if (top - y0 > 34) bands.add(y0 + (fl - y0) / 4);
        bands.add(top);
        bands.sort(null);
        int side = up > 2 ? 2 : 1;
        for (Direction q : Frame.SIDES) {
            for (int y : bands) { Face a = f.face(y > waist ? bu : b, q); for (int i = -1; i <= a.n; i++) if ((!flat || l.t == Tradition.DESERT) && open(a, i, y)) a.put(i, y, 1, y == top ? stair(mould, Direction.SOUTH, true) : top(course)); }
            if (up < t) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.set(i, waist + 1, 0, i == 0 || i == a.n - 1 ? bottom(course) : stair(mould, Direction.SOUTH, false)); }
            Face a = f.face(bu, q);
            int m = up;
            boolean mid = up > 3 || up == 3 && light == 2;
            for (int y = fl; y < top; y++) for (int i = side; i < a.n - side; i++) {
                if (mid && i == m) continue;
                a.set(i, y, 0, y == fl ? timber || loft ? l.fence : flat ? l.bars : mullion() : Frame.AIR);
                boolean lo = i == side || mid && i == m + 1, hiE = i == a.n - 1 - side || mid && i == m - 1;
                if (y == top - 1 && lo != hiE) a.set(i, y, 0, stair(mould, lo ? Direction.WEST : Direction.EAST, true));
            }
        }
        // ---- tall sunk panels between the corners and a middle strip, a row of small arches at their heads
        int from = y0 + 2;
        for (int to : bands) {
            if (to >= fl) break;
            Box e = to > waist ? bu : b;
            int thick = to > waist ? up - t + wt : wt;
            if (thick > 1 && y0 == 0 && to - from > 6 && (from > y0 + 2 || !way)) for (Direction q : Frame.SIDES) {
                Face a = f.face(e, q);
                if (!a.plot(a.n / 2, 1) || !open(a, a.n / 2, from + 1)) continue;
                for (int i = 2; i < a.n - 2; i++) for (int y = from + 1; y < to; y++) {
                    int px = a.px(i, 0), pz = a.pz(i, 0);
                    if (i == a.n / 2 && a.n > 6 && to - from > 8) continue;
                    if (y == from + 1 && from == waist) continue;
                    a.set(i, y, 0, y == to - 1 ? stair(mould, Direction.SOUTH, true) : Frame.AIR);
                    k.set(a.px(i, -1), y, a.pz(i, -1), (to > waist ? upper : y < y0 + (fl - y0) / 4 ? lower : wall).at(a.px(i, -1), y, a.pz(i, -1)));
                }
            }
            from = to;
        }
        if (l.t == Tradition.SAVANNA) for (Direction q : Frame.SIDES) {
            for (int y = y0 + 5; y < fl; y += 3) {   // the ends of the beams the wall is built round, and what the plasterers stand on
                Face a = f.face(y > waist ? bu : b, q);
                boolean stage = Math.abs(y - waist) < 2 || y > fl - 4;
                for (int i = 1; i < a.n - 1; i += 2) if (y != waist + 1 && a.free(i, y, 1) && !a.free(i, y, 0)) a.put(i, y, 1, stage ? Frame.log(B("stripped_" + l.frameWood + "_log"), Direction.Axis.Z)
                        : facing(B(l.frameWood + "_button"), Direction.NORTH).trySetValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.WALL));
            }
        }
        for (int x = -up + 1; x < up; x++) for (int z = -up + 1; z < up; z++) k.set(cx + x, fl - 1, cz + z, deck);
        // ---- bells under a beam
        for (int x = -up + 1; x < up; x++) k.set(cx + x, top, cz, beamlog(Direction.Axis.X));
        for (int x = up > 3 ? -2 : 0; x <= (up > 3 ? 2 : 0); x += 4) bell(cx + x, top - 1, cz);
        if (up > 3) bell(cx, top - 1, cz);
        k.set(cx - up + 1, top - 1, cz, hanging(B("lantern")));
        // ---- the way through, and the door
        Direction in = way ? Direction.SOUTH : twin ? Direction.SOUTH : place == Place.FREE ? Direction.NORTH : tx < c ? Direction.EAST : Direction.WEST;
        Face a = f.face(b, in);
        if (way) {
            int half = Math.min(1, n - 1), rise = lev > 5 ? 4 : 3;
            for (int o = 0; o < wt; o++) for (int x = -half; x <= half; x++) for (int y = 0; y < rise; y++) k.set(cx + x, y, cz + t - o, y == rise - 1 && x != 0 ? stair(mould, x < 0 ? Direction.WEST : Direction.EAST, true) : Frame.AIR);
            Face front = f.face(b, Direction.NORTH);
            for (int o = 1; o < wt; o++) for (int x = -1; x <= 1; x++) for (int y = 0; y < 3; y++) if (lev > 5 || x == 0) k.set(cx + x, y, cz - t + o, Frame.AIR);
            door(front, t);
            if (lev > 7 && !timber && !flat) rose(front, t, hi - 2); else if (fl > 10) window(front, t, 5, Math.min(fl - 4, 8), t > 2 ? 1 : 0);
        } else {
            for (int o = 0; o < wt; o++) for (int y = 0; y < 3; y++) a.set(t, y, -o, y == 2 ? l.p.dressed() : Frame.AIR);
            f.door(a, t, 0, l.door, false);
            if (twin) for (int y = 0; y < 2; y++) k.set(a.px(t, 1), y, a.pz(t, 1), Frame.AIR);
        }
        // ---- slits that light the stair
        for (int y = y0 + 6; y < fl - 3; y += 6) for (Direction q : Frame.SIDES) {
            int r = y > waist ? up : t, high2 = timber && t > 3 ? 3 : 2;
            if (y == waist || y == waist - 1) continue;
            if (y > waist && t > 2 && r > 2) {   // two lights in the upper half
                Face s = f.face(bu, q);
                if (open(s, r, y) || !s.plot(r, 1)) for (int i = r - 1; i <= r + 1; i += 2) for (int v = 0; v < 3; v++) {
                    int o = 0, g = r - t + wt;
                    if (y + v >= fl - 1) continue;
                    while (o < g && s.free(i, y + v, -o)) o++;
                    if (o == g) continue;
                    s.set(i, y + v, -o, v == 2 ? stair(mould, i < r ? Direction.EAST : Direction.WEST, true) : clear());
                    for (int e = o + 1; e < g; e++) s.set(i, y + v, -e, Frame.AIR);
                }
                continue;
            }
            Face s = f.face(y > waist ? bu : b, q);
            if (way && q == Direction.NORTH && y < fl - 6 && y < hi + 4) continue;
            if (open(s, r, y) || !s.plot(r, 1)) for (int v = 0; v < high2; v++) if (!bands.contains(y + v)) {
                int g = r - t + wt, first = 0;
                while (first < g - 1 && s.free(r, y + v, -first)) first++;   // the glass stands in the wall, also behind a sunken field
                for (int o = first; o < g; o++) s.set(r, y + v, -o, o == first ? clear() : Frame.AIR);
            }
        }
        climb(cx, cz, fl, t > 2 ? 3 : 0, in);
        t = up;
        cap(cx, cz, t, top);
        t = low;
    }

    private BlockState beamlog(Direction.Axis a) { return Frame.log(timber ? corner.at(0, 0, 0) : l.post, a); }

    private void bell(int x, int y, int z) { k.set(x, y, z, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING)); }

    /** Up to the bells: a ladder in a small tower, else a stair round a thick pier that begins above the way through. */
    private void climb(int cx, int cz, int fl, int free, Direction in) {
        if (free == 0) {
            int s = in == Direction.WEST ? 1 : -1;
            for (int y = 0; y < fl; y++) k.set(cx + s, y, cz - 1, facing(B("ladder"), s < 0 ? Direction.EAST : Direction.WEST));
            for (int y = 3; y < fl - 2; y += 6) k.set(cx - s, y, cz + 1, facing(B("wall_torch"), s < 0 ? Direction.WEST : Direction.EAST));
            k.set(cx - s, 2, cz + 1, facing(B("wall_torch"), s < 0 ? Direction.WEST : Direction.EAST));
            return;
        }
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = free; y < fl - 1; y++) k.set(cx + x, y, cz + z, timber ? corner.at(0, 0, 0) : l.stone.at(cx + x, y, cz + z));
        k.set(cx, free - 1, cz, hanging(B("lantern")));
        int[][] way = new int[16][];   // round the pier: along the west wall to the front, then the east side, then the back
        for (int i = 0; i < 4; i++) { way[i] = new int[]{-2, 2 - i}; way[4 + i] = new int[]{-2 + i, -2}; way[8 + i] = new int[]{2, -2 + i}; way[12 + i] = new int[]{2 - i, 2}; }
        Direction[] go = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        int y = 0;
        BlockState step = timber ? l.boardStair : l.p.dressedStairs(), slab = timber ? l.board : l.p.dressed();
        for (int i = 1; y < fl; i++) {
            int[] q = way[i & 15];
            int px = cx + (in == Direction.WEST ? -q[0] : q[0]), pz = cz + q[1];   // the first steps clear of the door
            Direction ahead = go[(i & 15) >> 2], out = ahead.getCounterClockWise();
            if (in == Direction.WEST) { if (ahead.getAxis() == Direction.Axis.X) ahead = ahead.getOpposite(); if (out.getAxis() == Direction.Axis.X) out = out.getOpposite(); }
            if ((i & 3) == 0) k.set(px, y - 1, pz, slab);
            else {
                k.set(px, y, pz, stair(step, ahead, false));
                if (y > 3) k.set(px, y - 1, pz, stair(step, ahead.getOpposite(), true));
                y++;
            }
            if (y > fl - 4) for (int v = y; v <= fl; v++) k.set(px, v, pz, Frame.AIR);
            if ((i & 3) == 2 && y + 1 < fl - 1 && y > free) k.set(px, y + 1, pz, facing(B("wall_torch"), out));
        }
    }

    /** Over the crossing: a lantern tower on the four arches, open to the church below, the bells above. */
    private void over() {
        int cz = (xz0 + xz1) / 2, base = hi, top = Math.max(hi + (flat ? 6 : n + 5), th - capRows()), fl = top - (n < 5 ? 4 : 6);
        for (int y = 0; y <= top; y++) for (int x = -n; x <= n; x++) for (int z = -n; z <= n; z++) {
            int q = Math.max(Math.abs(x), Math.abs(z)), px = c + x, pz = cz + z;
            boolean cor = Math.abs(x) == n && Math.abs(z) == n, pier = Math.abs(x) + Math.abs(z) >= 2 * n - 1;
            if (y < base) { if (pier) k.set(px, y, pz, y == 0 ? l.p.dressed() : pillar.at(px, y, pz)); continue; }
            if (q == n) k.set(px, y, pz, cor || y == top || y == base ? corner.at(px, y, pz) : wall.at(px, y, pz));
            else k.set(px, y, pz, Frame.AIR);
        }
        for (Direction q : Frame.SIDES) {
            Face a = f.face(new Box(c - n, cz - n, c + n, cz + n), q);
            for (int s = 0; s < 2; s++) a.set(s == 0 ? 2 : a.n - 3, base - 1, 0, stair(timber ? l.boardStair : mould, s == 0 ? Direction.WEST : Direction.EAST, true));
            for (int y : new int[]{fl - 1, top}) for (int i = -1; i <= a.n; i++) a.put(i, y, 1, y == top ? stair(mould, Direction.SOUTH, true) : top(course));
            if (fl - 2 > base + 2) for (int i : n > 3 ? new int[]{n - 2, n + 2} : new int[]{n}) if (a.free(i, fl - 3, 1)) for (int y = fl - 3; y < fl - 1; y++) a.set(i, y, 0, pane(y, 0));
            for (int y = fl; y < top; y++) for (int i = 2; i < a.n - 2; i++) {
                if (n > 3 && i == n) continue;
                a.set(i, y, 0, y == fl ? timber || flat ? l.fence : mullion() : Frame.AIR);
                boolean lo = i == 2 || n > 3 && i == n + 1, up = i == a.n - 3 || n > 3 && i == n - 1;
                if (y == top - 1 && lo != up) a.set(i, y, 0, stair(mould, lo ? Direction.WEST : Direction.EAST, true));
            }
        }
        for (int x = -n + 1; x < n; x++) for (int z = -n + 1; z < n; z++) k.set(c + x, fl - 1, cz + z, deck);
        for (int x = -n + 1; x < n; x++) k.set(c + x, top, cz, beamlog(Direction.Axis.X));
        bell(c, top - 1, cz);
        if (n > 3) for (int s = -2; s <= 2; s += 4) bell(c + s, top - 1, cz);
        k.set(c + n - 1, top - 1, cz, hanging(B("lantern")));
        for (int y = 0; y < fl; y++) k.set(c - n + 1, y, cz - n + 1, facing(B("ladder"), Direction.EAST));
        for (int y = 0; y < base; y++) if (Kit.full(k.at(c - n, y, cz - n + 1)) == false) k.set(c - n, y, cz - n + 1, pillar.at(c - n, y, cz - n + 1));
        topped = true;
        hang(c, cz, lev > 7 ? 7 : 5);
        cap(c, cz, n, top);
    }

    /** What stands on a square tower of half width {@code t} whose walls end in row {@code top}. */
    private void cap(int cx, int cz, int t, int top) {
        int y = top + 1;
        switch (cap) {
            case NEEDLE -> {
                if (t == 1) {
                    for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                        int q = Math.max(Math.abs(x), Math.abs(z)), px = cx + x, pz = cz + z;
                        if (q == 2) { if (Math.abs(x) + Math.abs(z) < 4) k.set(px, y, pz, bottom(caps.slab().at(px, y, pz))); continue; }
                        k.set(px, y, pz, caps.full().at(px, y, pz));
                        k.set(px, y + 1, pz, q == 0 || Math.abs(x) + Math.abs(z) == 2 ? q == 0 ? caps.full().at(px, y + 1, pz) : bottom(caps.slab().at(px, y + 1, pz)) : stair(caps.stair().at(px, y + 1, pz), Tower.inward(x, z), false));
                    }
                    k.set(cx, y + 2, cz, caps.full().at(cx, y + 2, cz));
                    for (int j = 3; j < 5; j++) k.set(cx, y + j, cz, timber ? B("dark_oak_fence") : mullion());
                    k.set(cx, y + 5, cz, B("lightning_rod"));
                    return;
                }
                int h = Math.max(6, (int) (4.4 * t) + 1);
                double[] r = new double[h];
                for (int j = 0; j < h; j++) r[j] = j == 0 ? t + 0.7 : (t + 0.35) * (1 - j / (double) h);
                solid(cx, cz, y, r, true, caps, 0);
                for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) if (t > 1) {   // small ones at the corners
                    k.set(cx + sx * t, y, cz + sz * t, corner.at(cx + sx * t, y, cz + sz * t));
                    k.set(cx + sx * t, y + 1, cz + sz * t, t > 2 ? mullion() : bottom(course));
                    if (t > 2) k.set(cx + sx * t, y + 2, cz + sz * t, mullion());
                }
                rod(cx, y + h, cz);
            }
            case TENT, BELFRY -> {
                int slope = cap == Cap.BELFRY || l.t == Tradition.COAST ? 1 : 2;
                f.roofs(caps, new Roof(Math.max(0, cx - t - 1), Math.max(0, cz - t - 1), Math.min(w - 1, cx + t + 1), Math.min(d - 1, cz + t + 1), slope == 1 ? y : y - 1 + 1, slope, 0, Frame.SIDES));
                rod(cx, k.roofTopY(cx, cz) + 1, cz);
                shut(cx, cz, t, y);
            }
            case GALLERY -> {   // where people once fled to the church: a gallery of boards hung out round the top, with holes to look down from
                BlockState post = beamlog(Direction.Axis.Y);
                for (int x = -t - 1; x <= t + 1; x++) for (int z = -t - 1; z <= t + 1; z++) {
                    int q = Math.max(Math.abs(x), Math.abs(z)), px = cx + x, pz = cz + z;
                    boolean cor = Math.abs(x) == Math.abs(z);
                    if (px < 0 || pz < 0 || px >= w || pz >= d) continue;
                    if (q <= t) { k.set(px, y, pz, bottom(beam)); continue; }
                    k.set(px, y, pz, cor ? post : beamlog(Math.abs(x) > Math.abs(z) ? Direction.Axis.Z : Direction.Axis.X));
                    k.set(px, y + 1, pz, cor ? post : l.boards.at(px, y + 1, pz));
                    k.set(px, y + 2, pz, cor ? post : (x + z & 1) == 0 ? l.fence : Frame.AIR);
                }
                f.roofs(caps, new Roof(Math.max(0, cx - t - 2), Math.max(0, cz - t - 2), Math.min(w - 1, cx + t + 2), Math.min(d - 1, cz + t + 2), y + 3, t > 3 ? 1 : 2, 0, Frame.SIDES));
                rod(cx, k.roofTopY(cx, cz) + 1, cz);
                shut(cx, cz, t + 1, y + 3);
            }
            case SADDLE -> {
                boolean x = chance(13, 0.5), stepped = !timber && chance(23, 0.5);
                int ex = t + (stepped && x ? 0 : 1), ez = t + (stepped && !x ? 0 : 1);   // no eaves outside a gable that rises over the roof
                Roof r = new Roof(Math.max(0, cx - ex), Math.max(0, cz - ez), Math.min(w - 1, cx + ex), Math.min(d - 1, cz + ez), y - 1, 2, 0);
                if (x) r.slope(Direction.NORTH, 0).slope(Direction.SOUTH, 0); else r.slope(Direction.WEST, 0).slope(Direction.EAST, 0);
                f.roofs(caps, r);
                f.upToRoof(new Box(cx - t, cz - t, cx + t, cz + t), y, wall, course);
                if (stepped) for (int e = -1; e <= 1; e += 2) for (int o = -t; o <= t; o++) {   // the gable ends rise over the roof in steps
                    int px = x ? cx + e * t : cx + o, pz = x ? cz + o : cz + e * t, v = k.roofTopY(px, pz) + 1;
                    for (int q = y; q < v; q++) k.set(px, q, pz, wall.at(px, q, pz));
                    k.set(px, v, pz, corner.at(px, v, pz));
                    k.set(px, v + 1, pz, bottom(course));
                }
                rod(cx, k.roofTopY(cx, cz) + 1, cz);
                shut(cx, cz, t, y);
            }
            case BULB -> {
                if (t == 1) {   // a small one on a turret
                    for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) k.set(cx + x, y, cz + z, x == 0 && z == 0 ? caps.full().at(cx, y, cz) : bottom(caps.slab().at(cx + x, y, cz + z)));
                    for (Direction q : Frame.SIDES) for (int j = 0; j < 2; j++) k.set(cx + q.getStepX(), y + 1 + j, cz + q.getStepZ(), stair(caps.stair().at(cx, y + 1 + j, cz), q.getOpposite(), j == 0));
                    for (int j = 1; j < 4; j++) k.set(cx, y + j, cz, j == 3 ? bottom(caps.slab().at(cx, y + 3, cz)) : caps.full().at(cx, y + j, cz));
                    k.set(cx, y + 4, cz, B("lightning_rod"));
                    k.set(cx, y + 3, cz, caps.full().at(cx, y + 3, cz));
                    return;
                }
                f.roofs(caps, new Roof(Math.max(0, cx - t - 1), Math.max(0, cz - t - 1), Math.min(w - 1, cx + t + 1), Math.min(d - 1, cz + t + 1), y, 1, 0, Frame.SIDES));
                shut(cx, cz, t, y);
                double r = Math.max(1.3, t - 0.6);
                int at = y + 1;
                for (int j = 0; j < 2; j++) for (int x = -t; x <= t; x++) for (int z = -t; z <= t; z++) if (far(x, z, true) <= r * 0.85 + 0.3) k.set(cx + x, at + j, cz + z, corner.at(cx + x, at + j, cz + z));
                int h = (int) Math.round(2.3 * r + 2);
                double[] s = new double[h];
                for (int j = 0; j < h; j++) s[j] = r * bulge(j / (double) h);
                solid(cx, cz, at + 2, s, false, caps, 0);
                rod(cx, at + 2 + h, cz);
            }
            case DOME -> {
                disc(cx, cz, y, t + 0.2, corner);
                double r = t - 0.1;
                int h = (int) Math.round(r * 1.0 + 1);
                double[] s = new double[h];
                for (int j = 0; j < h; j++) s[j] = r * Math.sqrt(Math.max(0.03, 1 - (j + 0.6) * (j + 0.6) / (h * h)));
                for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) k.set(cx + sx * t, y, cz + sz * t, mullion());
                solid(cx, cz, y + 1, s, false, caps, 0);
                rod(cx, y + 1 + h, cz);
            }
            case BATTLEMENT -> {
                for (int x = -t; x <= t; x++) for (int z = -t; z <= t; z++) {
                    boolean edge = Math.max(Math.abs(x), Math.abs(z)) == t, cor = Math.abs(x) == t && Math.abs(z) == t;
                    int px = cx + x, pz = cz + z;
                    k.set(px, y, pz, edge ? wall.at(px, y, pz) : flat ? l.floor.at(px, y, pz) : bottom(course));
                    if (edge) k.set(px, y + 1, pz, cor || (x + z & 1) == 0 ? corner.at(px, y + 1, pz) : bottom(course));
                    if (cor) { k.set(px, y + 2, pz, mullion()); k.set(px, y + 3, pz, bottom(course)); }
                }
                rod(cx, y + 1, cz);
            }
            case TIERS -> {
                f.roofs(caps, new Roof(Math.max(0, cx - t - 1), Math.max(0, cz - t - 1), Math.min(w - 1, cx + t + 1), Math.min(d - 1, cz + t + 1), y, 2, 2, Frame.SIDES));
                shut(cx, cz, t, y);
                rod(cx, k.roofTopY(cx, cz) + 1, cz);
                for (int v = top - (t < 3 ? 6 : 8); v > hi + n; v -= t < 3 ? 5 : 7) skirt(cx, cz, t, v);
            }
            case CONE -> {
                int h = 2 * t + 2;
                double[] r = new double[h];
                for (int j = 0; j < h; j++) r[j] = (t + 0.2) * Math.pow(1 - j / (double) h, 0.75);
                solid(cx, cz, y, r, false, new Cover(caps.slab(), caps.stair(), wall, null), 0);
                for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) { k.set(cx + sx * t, y, cz + sz * t, wall.at(cx, y, cz)); k.set(cx + sx * t, y + 1, cz + sz * t, mullion()); }
                rod(cx, y + h, cz);
            }
        }
    }

    /** A narrow roof round a tower between two of its stages. */
    private void skirt(int cx, int cz, int t, int y) {
        for (int x = -t - 1; x <= t + 1; x++) for (int z = -t - 1; z <= t + 1; z++) if (Math.max(Math.abs(x), Math.abs(z)) == t + 1) {
            boolean cor = Math.abs(x) == Math.abs(z);
            put(cx + x, y, cz + z, cor ? bottom(caps.slab().at(cx + x, y, cz + z)) : stair(caps.stair().at(cx + x, y, cz + z), Tower.inward(x, z), false));
        }
    }

    /** Boards between the bells and the roof over them. */
    private void shut(int cx, int cz, int t, int y) {
        for (int x = -t + 1; x < t; x++) for (int z = -t + 1; z < t; z++) if (k.free(cx + x, y, cz + z)) k.set(cx + x, y, cz + z, bottom(beam));
    }

    private void disc(int cx, int cz, int y, double r, Paint p) {
        int a = (int) Math.ceil(r);
        for (int x = -a; x <= a; x++) for (int z = -a; z <= a; z++) if (Math.max(Math.abs(x), Math.abs(z)) <= r) k.set(cx + x, y, cz + z, p.at(cx + x, y, cz + z));
    }

    /** The front gable goes up into a wall with arches for one bell or three. */
    private void wall() {
        int z = zn, half = lev < 3 || plan == Plan.ROUND || plan == Plan.DOMED ? 1 : lev < 6 ? 2 : 3, base = hi + 1;
        for (int x = -half; x <= half; x++) base = Math.max(base, k.roofTopY(c + x, z) + 1);
        if (plan == Plan.ROUND || plan == Plan.DOMED) {   // before a round roof it stands on the porch or the wall
            z = porch > 0 ? zn - porch : zn;
            base = 0;
            for (int x = -half; x <= half; x++) base = Math.max(base, Math.max(k.roofTopY(c + x, z), porch > 0 ? 5 : hi + 1) + 1);
        }
        int rows = half == 1 ? 3 : 4;
        for (int x = -half; x <= half; x++) {
            for (int y = base - 6; y < base; y++) if (y > 3 && (k.free(c + x, y, z) || k.roofTopY(c + x, z) >= y)) k.set(c + x, y, z, wall.at(c + x, y, z));
            for (int y = base; y < base + rows; y++) k.set(c + x, y, z, corner.at(c + x, y, z));
        }
        int[] at = half == 1 ? new int[]{0} : half == 2 ? new int[]{-1, 1} : new int[]{-2, 0, 2};
        for (int x : at) { for (int y = base; y < base + 2; y++) k.set(c + x, y, z, Frame.AIR); bell(c + x, base + 1, z); }
        int y = base + rows;
        for (int x = -half; x <= half; x++) k.set(c + x, y, z, bottom((flat ? l.infillSlab : roof.slab().at(c + x, y, z))));
        if (half > 1) { for (int y2 = y; y2 < y + 2; y2++) k.set(c, y2, z, corner.at(c, y2, z)); for (int s = -1; s <= 1; s += 2) k.set(c + s, y, z, stair(mould, s < 0 ? Direction.EAST : Direction.WEST, false)); rod(c, y + 2, z); }
        else { k.set(c, y, z, corner.at(c, y, z)); rod(c, y + 1, z); }
    }

    /** A turret astride the ridge, its bell behind an open frame. */
    private void ridge() {
        int half = lev < 6 ? 1 : 2, cz = plan == Plan.ROUND ? zn + n : zn + (lev < 3 ? 1 + half : 2 + half), g = Integer.MAX_VALUE, up = lev < 3 ? 3 : 5;
        if (lev > 5) cz = (zn + zc) / 2;
        int t0 = t;
        t = half;
        for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) g = Math.min(g, k.roofTopY(c + x, cz + z));
        int high = k.roofTopY(c, cz) + up;
        for (int y = Math.max(hi + 1, g - 1); y <= high; y++) for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) {
            boolean edge = Math.max(Math.abs(x), Math.abs(z)) == half, cor = Math.abs(x) == half && Math.abs(z) == half, open = y > high - 3 && y < high;
            BlockState b = !edge ? y == high - 3 ? deck : y > high - 3 ? Frame.AIR : deck : cor ? timber ? corner.at(0, 0, 0) : l.post : open ? y == high - 2 ? l.fence : Frame.AIR : y == high ? beamlog(z == half || z == -half ? Direction.Axis.X : Direction.Axis.Z) : timber ? wall.at(0, 0, 0) : deck;
            k.set(c + x, y, cz + z, b);
        }
        k.set(c, high, cz, beamlog(Direction.Axis.X));
        bell(c, high - 1, cz);
        cap(c, cz, half, high);
        t = t0;
    }
}
