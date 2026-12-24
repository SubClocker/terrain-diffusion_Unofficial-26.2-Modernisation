package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Cottages and huts: the small houses, which differ most from country to country. A house has one of the forms of {@link Form}, chosen
 * by the liking of its region ({@link #liking}) among those its plot has room for; roof, openings, door and additions are chosen after it.
 * The forms are the mod's own arrangement of what such houses commonly look like; {@link Low} keeps the plain range and the house on stilts.
 */
final class Cot {
    enum Form {
        /** One range under a ridge along or across the street. */
        ROW,
        /** The same with a covered walk on posts along the front, under the main roof. */
        PORCH,
        /** One corner of the house left out for a porch on a post. */
        CORNER,
        /** A range at the back and a gabled wing to the street, the door in the angle. */
        ELL,
        /** A lean-to of another material along one side. */
        LEAN,
        /** The roof of the back drawn down over a low kitchen or shed. */
        SLIDE,
        /** The dwelling on the upper floor behind a gallery with a stone stair, a store below. */
        RAISED,
        /** The same on open posts. */
        STILTS,
        /** Two rooms one above the other. */
        TALL,
        /** Two cabins under one roof with an open passage between them. */
        TROT,
        /** Low walls banked with sods to the eaves. */
        BANKED,
        /** A range with one round end. */
        APSE,
        /** Round. */
        ROUND,
        /** A round house and a small round store that touch. */
        ROUNDS,
        /** Domes of mud brick or of stones laid dry. */
        DOME,
        /** A barrel vault with its arched end to the street. */
        VAULT,
        /** A room at the back of a small walled yard. */
        COURT,
        /** Two cubes of different height. */
        STEPPED,
        /** A flat roof with an upper room on one half, reached by a stair along the front. */
        ROOFROOM,
        /** What {@link Low} builds. */
        OLD
    }

    /** Distance of a cell from the middle line. */
    private interface Reach { double at(int x, int z); }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final BuildingType type;
    private final boolean jl, jr, left;
    private final int w, d, x0, x1, z1;
    /** Beds that still want a place. */
    int want;
    /** Buildings against the walls: no hearth stands on that side. */
    List<Box> shut = List.of();
    /** A cell of the room that stays empty, such as the foot of a ladder, or null. */
    int[] clear;
    /** Column of the front door. */
    int doorX;
    /** Sides without windows. */
    final Set<Direction> blank = EnumSet.noneOf(Direction.class);

    Cot(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.type = k.s.type();
        this.jl = k.s.joinLeft();
        this.jr = k.s.joinRight();
        this.w = k.w;
        this.d = k.d;
        this.x0 = jl ? 0 : 1;
        this.x1 = w - 1 - (jr ? 0 : 1);
        this.z1 = d - 2;
        this.left = k.roll(451) < 0.5;
        this.want = type.beds(k.s.variant());
    }

    /** A shop of one storey: counter or shop window to the street, a workplace behind it. */
    private boolean shop() { return type == BuildingType.SHOP_HOUSE; }

    private boolean mill() { return type == BuildingType.WATERMILL || type == BuildingType.WINDMILL; }

    /** Any form a cottage has here, without the garden: part of a larger design. */
    void any() {
        Form q = choose();
        build(q == Form.OLD ? Form.ROW : q);
    }

    /** The house on legs. */
    void legs() { build(Form.STILTS); }

    /** Where grain is ground: the bin the farmer brings it to, the stones, sacks. */
    private void gear(Room r) {
        for (Direction q : new Direction[]{Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            int[] c = r.wallSpot(q);
            if (c != null && r.job(c[0], c[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer")) break;
        }
        for (Direction q : new Direction[]{Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.NORTH}) {
            int[] c = r.wallSpot(q);
            if (c != null && r.put(c[0], c[1], B("smooth_stone"))) { r.on(c[0], c[1], bottom(B("smooth_stone_slab"))); break; }
        }
        r.anywhere(Inside.barrel());
    }

    private boolean toll() { return type == BuildingType.TOLL_HOUSE; }

    /** The window where carters pay: a shelf below bars, a lamp and a sign beside it. */
    private void takings(Face a, int di) {
        int at = -1;
        for (int i = 1; i < a.n - 1; i++) if (Math.abs(i - di) > 1 && a.plot(i, 1) && (at < 0 || Math.abs(Math.abs(i - di) - 3) < Math.abs(Math.abs(at - di) - 3))) at = i;
        if (at < 0) return;
        for (int s = -1; s <= 1; s++) for (int y = 0; y < 3; y++) if (a.plot(at + s, 1) && !a.free(at + s, y, 1) && !Kit.full(a.at(at + s, y, 1)) && Math.abs(at + s - di) > 0) a.set(at + s, y, 1, Frame.AIR);
        a.set(at, 1, 0, B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM));
        a.set(at, 2, 0, l.bars);
        for (int s : new int[]{1, -1}) if (at + s != di && at + s > 0 && at + s < a.n - 1 && Kit.full(a.at(at + s, 2, 0)) && a.free(at + s, 2, 1)) { a.put(at + s, 2, 1, Kit.facing(B("wall_torch"), Direction.NORTH)); break; }
    }

    private void shopFront(Face a, int di) {
        if (toll()) takings(a, di);
        if (!shop()) return;
        boolean glazed = k.roll(502) < 0.4;
        for (int i = 1; i < a.n - 1; i++) {
            if (Math.abs(i - di) < 2) continue;
            for (int y = 0; y < 3; y++) if (a.plot(i, 1) && !a.free(i, y, 1) && !Kit.full(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
            a.set(i, 0, 0, l.board);
            a.set(i, 1, 0, glazed ? l.pane : B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM));
            a.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
        }
        sh.sign(a, di > a.n / 2 ? di - 2 : di + 2, 2);
    }

    private void counterRoom(Room r) {
        String[][] trades = {{"cartography_table", "cartographer"}, {"loom", "shepherd"}, {"cauldron", "leatherworker"}, {"fletching_table", "fletcher"}, {"smoker", "butcher"}, {"lectern", "librarian"}};
        String[] t = trades[(int) (k.roll(483) * trades.length)];
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) {
            int[] c = r.wallSpot(q);
            if (c != null && r.job(c[0], c[1], Kit.facing(B(t[0]), q.getOpposite()), t[1])) return;
        }
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Cot h = new Cot(new Shell(new Kit(s, c)));
        Form q = h.choose();
        if (q == Form.OLD) { if (h.toll()) Civic.draw(s, c); else Low.draw(s, c); return; }
        h.build(q);
        h.k.stage(30);
        new Yard(h.sh).garden();
        h.k.flush();
    }

    // ================================================================================================= choice

    private boolean fits(Form q) {
        if (mill() && (q == Form.ROUNDS || q == Form.TROT || q == Form.COURT || q == Form.TALL || q == Form.CORNER && w < 9 || q == Form.SLIDE && d < 13)) return false;
        if (toll() && (q == Form.TALL || q == Form.ROUNDS || q == Form.STILTS || q == Form.BANKED)) return false;
        if (shop() && q != Form.ROW && q != Form.PORCH && q != Form.SLIDE && q != Form.LEAN) return false;
        boolean joined = jl || jr, sods = l.single == Wall.TURF, cold = l.t == Tradition.BOREAL || l.t == Tradition.HIGHLAND || l.t == Tradition.NORTH_COAST || l.t == Tradition.STEPPE;
        if (sods && q != Form.ROW && q != Form.BANKED && q != Form.APSE && q != Form.ELL && q != Form.OLD) return false;
        return switch (q) {
            case ROW -> true;
            case OLD -> w >= 9 && d >= 8 || type == BuildingType.ROW_HOUSE || toll();
            case PORCH -> d >= 9;
            case CORNER -> !joined && w >= 9;
            case ELL -> !joined && w >= 9 && d >= 10 && !l.flat;
            case LEAN -> !joined && w >= 11 && !l.flat;
            case SLIDE -> d >= 10 && !l.flat;
            case RAISED, STILTS -> !joined && w >= 9 && d >= 9 && !l.flat;
            case TALL -> d >= 11 && w <= 11 && type != BuildingType.ROW_HOUSE;
            case TROT -> !joined && w >= 12;
            case BANKED -> !joined && !l.flat && cold;
            case APSE -> !joined && !l.flat && w <= 11 && d >= 9;
            case ROUND -> !joined && Math.abs(w - d) < 4;
            case ROUNDS -> !joined && w >= 13;
            case DOME, VAULT -> !joined;
            case COURT -> d >= 10 && (!joined && w >= 9 || closed());
            case STEPPED -> l.flat && w >= 11 && !joined;
            case ROOFROOM -> l.flat && w >= 9 && d >= 10 && !joined;
        };
    }

    /** What the regions build: raised houses with galleries and corner porches round the warm sea, porches along the front on the steppe, banked and round-ended ones in the north, domes, vaults and yards in the desert. */
    private double liking(Form q) {
        boolean hut = type == BuildingType.HUT, stone = l.single == Wall.STONE;
        return switch (l.t) {
            case COAST -> switch (q) { case RAISED -> 2; case CORNER, PORCH, LEAN -> 1.2; case TALL -> 1.5; case ELL, ROW, SLIDE -> 0.9; case VAULT -> stone ? 0.6 : 0; case DOME -> stone ? hut ? 2 : 0.5 : 0; case COURT -> 0.5; case OLD -> 0.6; case STILTS -> 0.2; default -> 0; };
            case INLAND -> switch (q) { case PORCH, CORNER -> 1.4; case RAISED, TALL -> 1.2; case ELL, LEAN, TROT -> 1; case ROW, SLIDE, COURT -> 0.8; case OLD -> 0.6; default -> 0; };
            case WET_HILLS -> switch (q) { case RAISED -> 2; case STILTS -> 1; case CORNER, LEAN, TROT -> 1.1; case TALL, SLIDE, PORCH -> 0.9; case ELL, ROW, OLD -> 0.7; default -> 0; };
            case HIGHLAND -> switch (q) { case RAISED -> 1.5; case TALL -> 1.6; case SLIDE, TROT, LEAN -> 1.1; case ROW, ELL, BANKED -> 0.8; case CORNER, OLD -> 0.7; case DOME -> hut ? 1 : 0; case STILTS -> 0.3; default -> 0; };
            case STEPPE -> switch (q) { case PORCH -> 2.2; case ELL, CORNER, BANKED -> 1.2; case ROW, SLIDE, LEAN -> 1; case TROT -> 0.8; case APSE, COURT -> 0.5; case OLD -> 0.7; default -> 0; };
            case BOREAL -> switch (q) { case TROT, SLIDE, CORNER -> 1.2; case ELL, LEAN, ROW -> 1.1; case PORCH, TALL, BANKED -> 0.9; case RAISED -> 0.5; case OLD -> 0.7; default -> 0; };
            case NORTH_COAST -> switch (q) { case APSE -> 1.6; case BANKED, SLIDE -> 1.3; case ROW, ELL, LEAN -> 1.1; case TROT, CORNER -> 0.7; case TALL -> 0.6; case DOME -> hut && stone ? 1 : 0; case OLD -> 0.8; default -> 0; };
            case DESERT -> switch (q) { case COURT, STEPPED -> 1.7; case DOME, VAULT, ROOFROOM -> 1.4; case TALL -> 0.8; case PORCH, CORNER -> 0.7; case ROW, OLD -> 0.5; default -> 0; };
            case SAVANNA -> switch (q) { case ROUND -> 1.8; case ROUNDS -> 2.4; case COURT, APSE, PORCH -> 1; case ROW, CORNER -> 0.6; case STEPPED, ROOFROOM -> 1.2; case VAULT, DOME -> l.flat ? 0.6 : 0; case STILTS -> 0.4; case OLD -> 0.6; default -> 0; };
            case TROPICS -> switch (q) { case OLD -> 2.2; case STILTS -> 2; case TROT -> 1.2; case PORCH, CORNER -> 1; case APSE -> 0.8; case ELL, LEAN, RAISED -> 0.6; case ROW -> 0.4; default -> 0; };
        };
    }

    /** Houses in closed rows of dry and open country, where a wall with a gate makes the street front as often as a house. */
    private boolean closed() { return type == BuildingType.ROW_HOUSE && d > 11 && (l.t == Tradition.STEPPE || l.t == Tradition.SAVANNA || l.t == Tradition.DESERT); }

    private double wish(Form q) { return q == Form.COURT && closed() ? 3 : liking(q); }

    private Form choose() {
        double sum = 0;
        for (Form q : Form.values()) if (fits(q)) sum += wish(q);
        double r = k.roll(450) * sum;
        for (Form q : Form.values()) if (fits(q) && (r -= wish(q)) < 0) return q;
        return Form.ROW;
    }

    private void build(Form q) {
        sh.rhythm = (int) (4 * k.roll(452));
        k.stage(2);
        switch (q) {
            case PORCH -> porch();
            case CORNER -> corner();
            case ELL -> ell();
            case LEAN, SLIDE -> annexed(q == Form.SLIDE);
            case RAISED, STILTS -> raised(q == Form.STILTS);
            case TALL -> { House h = new House(sh); h.plain = true; h.draw(); }
            case TROT -> trot();
            case BANKED -> banked();
            case APSE -> apse();
            case ROUND -> round();
            case ROUNDS -> rounds();
            case DOME -> dome();
            case VAULT -> vault();
            case COURT -> court();
            case STEPPED -> stepped();
            case ROOFROOM -> roofRoom();
            default -> row();
        }
    }

    // ================================================================================================= shared parts

    int high() {
        double q = k.roll(453);
        return l.t == Tradition.NORTH_COAST || l.t == Tradition.STEPPE || l.t == Tradition.BOREAL ? q < 0.8 ? 3 : 4 : q < 0.6 ? 3 : 4;
    }

    /** Boarded, trodden or paved floor. */
    Paint ground() { return Mass.timber(l.single) || l.t == Tradition.STEPPE || l.flat ? l.floor : f.mix("coarse_dirt", Look.name(l.p.rubble()), 45); }

    void hollow(Box b, int high) {
        f.floor(b, -1, ground());
        f.hollow(b, 0, high);
    }

    static boolean glazed(BlockState s) { return s.getBlock() instanceof IronBarsBlock; }

    /** Walls of a room at the ground: a stone footing under timber, small windows with shutters, the plate. */
    void walls(Box b, List<Box> all, int high, Wall w, boolean windows) {
        boolean timber = Mass.timber(w);
        if (timber) for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth); }
        sh.storey(b, all, timber ? 1 : 0, high - 1, w, false);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            sh.plate(a, high, w);
            if (!windows || sh.party(q, b) || blank.contains(q)) continue;
            boolean[] win = sh.windows(a.n, q, sh.open(a, b, all), w, false);
            sh.blind(a, win);
            for (int i = 1; i < a.n - 1; i++) if (win[i]) pane(w, a, i, 1, high > 3 ? 2 : 1);
        }
    }

    void pane(Wall w, Face a, int i, int y, int n) {
        for (int j = y; j < y + n; j++) {
            a.set(i, j, 0, l.pane);
            if (w == Wall.LATTICE) a.set(i, j, 1, Frame.AIR);
            else if (Mass.timber(w) || w == Wall.LIME) for (int s = -1; s <= 1; s += 2) if (!glazed(a.at(i + s, j, 0))) a.put(i + s, j, 1, Kit.shutter(l.shutter, Direction.NORTH));
        }
    }

    int eave() { return l.pitch == 1 ? l.eave : 1; }

    /** Roof over a box; {@code rooms}: the boxes below it that get a ceiling. */
    void roof(Box b, int high, boolean alongX, int ends, Box... rooms) {
        if (l.flat) { sh.flat(b, List.of(), high, false); return; }
        sh.cover(high + 1, false, new Shell.Part(b, alongX, ends, eave(), 1));
        for (Box r : rooms) sh.ceiling(r, high);
        if (l.pitch == 2) sh.gableWindows(b, high + 1);
    }

    /** A door in a side at the ground: lintel and leaf, nothing hanging before it. Returns the cell behind it. */
    int[] door(Face a, int i) {
        sh.clear(a, i, i, 0, 2);
        for (int y = 0; y < 3; y++) if (a.plot(i, 1) && !a.free(i, y, 1) && !Kit.full(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
        sh.door(a, i, i > a.n / 2);
        return new int[]{a.px(i, -1), a.pz(i, -1)};
    }

    /** A little roof over the door of some houses. */
    void hood(Face a, int i) {
        double q = k.roll(454);
        if (l.flat || q < 0.45) return;
        int o = q > 0.8 ? 2 : 1;
        for (int j = i - o; j <= i + o; j++) if (j > 0 && j < a.n - 1) a.put(j, 2, 1, top(l.tile.slab().at(a.px(j, 1), 2, a.pz(j, 1))));
    }

    /** Where the front door stands on a wall of n cells. */
    int spot(int n) {
        double q = k.roll(455);
        return n < 6 || q < 0.3 ? n / 2 : q < 0.65 ? 2 : n - 3;
    }

    /** Bench, sills, firewood and the like at the front. */
    void outside(Box b, boolean wood) {
        k.stage(6);
        Face a = f.face(b, Direction.NORTH);
        int i = doorX - b.x0(), bench = i > a.n / 2 ? i - 3 : i + 3;
        new Life(sh).dress(b, doorX, b, 1, wood);
        if (bench > 0 && bench < a.n - 1 && k.roll(456) < 0.55 && !k.nearDoor(a.px(bench, 1), a.pz(bench, 1))) a.put(bench, 0, 1, stair(l.boardStair, Direction.SOUTH, false));
    }

    // ---- rooms

    /** Furnishes a dwelling on one floor: a chamber behind boards where it is long enough, hearth, beds, table. {@code at}: the cell inside its door. */
    void dwell(Box b, int y, int c, int[] at) {
        k.stage(5);
        boolean along = b.w() >= b.d();
        int n = along ? b.w() : b.d(), o = along ? b.d() : b.w();
        Box hall = b;
        if (n >= 8 && o >= 3) {
            int cw = n >= 10 ? 4 : 3;
            boolean far = along ? 2 * at[0] <= b.x0() + b.x1() : 2 * at[1] <= b.z0() + b.z1();
            int p = along ? far ? b.x1() - cw : b.x0() + cw : far ? b.z1() - cw : b.z0() + cw, in1 = o > 3 ? 1 : 0;
            for (int[] q : k.doors) if (q[1] == y && (along ? q[0] == p && (q[2] == b.z0() - 1 || q[2] == b.z1() + 1) : q[2] == p && (q[0] == b.x0() - 1 || q[0] == b.x1() + 1))) { p += far ? -1 : 1; break; }   // never against a door
            in.partition(b, along, p, along ? b.z1() - in1 : k.roll(457) < 0.5 ? b.x0() + in1 : b.x1() - in1, y, c);
            for (int s : along ? new int[]{b.z0() - 1, b.z1() + 1} : new int[]{b.x0() - 1, b.x1() + 1}) for (int yy = y; yy < c; yy++) {   // it meets the wall in a post, not in a pane
                int x = along ? p : s, z = along ? s : p;
                if (glazed(k.at(x, yy, z))) k.set(x, yy, z, Mass.timber(y > 0 ? l.above : l.single) ? l.post : l.infill.at(x, yy, z));
            }
            Box ch = along ? far ? new Box(p + 1, b.z0(), b.x1(), b.z1()) : new Box(b.x0(), b.z0(), p - 1, b.z1()) : far ? new Box(b.x0(), p + 1, b.x1(), b.z1()) : new Box(b.x0(), b.z0(), b.x1(), p - 1);
            hall = along ? far ? new Box(b.x0(), b.z0(), p - 1, b.z1()) : new Box(p + 1, b.z0(), b.x1(), b.z1()) : far ? new Box(b.x0(), b.z0(), b.x1(), p - 1) : new Box(b.x0(), p + 1, b.x1(), b.z1());
            want -= in.chamber(in.room(ch, y, c), want);
        }
        Room r = in.room(hall, y, c, at, clear);
        if (shop()) counterRoom(r);
        if (mill()) { if (want > 0) want -= r.beds(want); gear(r); }
        fire(r, hall, y, c, at);
        if (want > 0) want -= r.beds(want);
        in.hall(r, false);
    }

    /** The hearth at the end away from the door, on a wall without an opening, near the ridge. @return its cell and side, null where there is no place */
    int[] fire(Room r, Box b, int y, int c, int[] at) { return fire(r, b, y, c, at, true); }

    /** @param own false: no chimney through the roof, the smoke goes out through the wall behind (at the foot of a tower, in a hut of poles) */
    int[] fire(Room r, Box b, int y, int c, int[] at, boolean own) {
        Direction far = 2 * at[0] <= b.x0() + b.x1() ? Direction.EAST : Direction.WEST;
        Direction[] order = b.d() > b.w() ? new Direction[]{Direction.SOUTH, far, far.getOpposite()} : new Direction[]{far, far.getOpposite(), Direction.SOUTH};
        for (int pass = 0; pass < 2; pass++) for (Direction q : order) {
            Face a = f.face(b.grow(1), q);
            for (int o = 0; o < 2 * a.n; o++) {
                int i = (a.n - 1) / 2 + ((o & 1) == 0 ? o / 2 : -(o + 1) / 2);
                if (i < 1 || i > a.n - 2) continue;
                int x = a.px(i, -1), z = a.pz(i, -1);
                boolean solid = true;
                for (int yy = y; yy < y + 3; yy++) solid &= Kit.full(a.at(i, yy, 0)) || pass > 0 && glazed(a.at(i, yy, 0));
                for (Box o2 : shut) solid &= !o2.in(a.px(i, 1), a.pz(i, 1)) && !o2.in(a.px(i, 0), a.pz(i, 0));
                if (!solid || !r.fits(x, z) || !r.has(x - q.getStepX(), z - q.getStepZ())) continue;
                in.hearth(r, x, z, q, own && l.flat ? c + 1 : c, own);
                return new int[]{x, z, q.ordinal()};
            }
        }
        return null;
    }

    void lamp(int x, int y, int z) {
        if (!k.free(x, y, z)) return;
        k.set(x, y, z, hanging(B("lantern")));
        for (int q = y + 1; q < y + 6 && k.free(x, q, z); q++) k.set(x, q, z, B("iron_chain"));
    }

    /** Posts of a porch in a row, from row y to the roof, by the region's habit: slender posts, squared ones with braces, or pillars. */
    void posts(int a0, int a1, int z, int y, int skip, boolean rail) {
        double q = k.roll(458);
        int kind = l.t == Tradition.COAST && q < 0.4 ? 2 : q < 0.45 ? 0 : 1, n = a1 - a0 + 1;
        int[] ps = Frame.posts(n, kind == 2 ? 3 : 3.5);
        for (int i = 0; i < n; i++) {
            int x = a0 + i;
            Integer r = k.roofBottom.get(x, z);
            int t = r == null ? y + 3 : Math.floorDiv(r, 2);
            boolean post = Frame.has(ps, i) && x != skip;
            if (post) for (int j = y; j < t; j++) if (k.free(x, j, z)) k.set(x, j, z, kind == 0 ? l.fence : kind == 1 ? j == 0 ? l.p.dressed() : l.post : l.single == Wall.LIME || l.single == Wall.MUD ? l.infill.at(x, j, z) : l.quoin == null ? l.p.dressed() : l.quoin.at(x, j, z));
            if (!post && rail && Math.abs(x - skip) > 1) k.put(x, y, z, l.fence);
            if (kind == 0 || t - y < 4 || post || !k.free(x, t - 1, z)) continue;
            boolean a = Frame.has(ps, i - 1) && x - 1 != skip, b = Frame.has(ps, i + 1) && x + 1 != skip;
            if (a != b) k.set(x, t - 1, z, stair(kind == 2 ? l.arch : l.boardStair, a ? Direction.WEST : Direction.EAST, true));
        }
    }

    // ================================================================================================= one range

    private void row() {
        int high = high();
        Box b = new Box(x0, 1, x1, z1);
        hollow(b, high);
        walls(b, List.of(b), high, l.single, true);
        boolean alongX = jl || jr || b.w() > b.d() + 2 || k.roll(459) < 0.45;
        Face a = f.face(b, Direction.NORTH);
        int i = spot(a.n);
        doorX = a.px(i, 0);
        if (!l.flat && alongX && b.w() >= 7 && !l.turf && k.roll(460) < 0.35) {   // a gable over the door
            int c = Math.max(b.x0() + 2, Math.min(b.x1() - 2, doorX));
            sh.cover(high + 1, false, new Shell.Part(b, true, sh.ends(), eave(), 1), new Shell.Part(new Box(c - 2, b.z0(), c + 2, b.z0() + 3), false, Shell.GABLE, 1, 1));
            sh.ceiling(b, high);
            if (l.pitch == 2) sh.gableWindows(b, high + 1);
        } else roof(b, high, alongX, sh.ends(), b);
        int[] at = door(a, i);
        hood(a, i);
        shopFront(a, i);
        dwell(b.grow(-1), 0, high, at);
        outside(b, true);
        if (l.flat && !jl && !jr) terrace(b, high);
    }

    /** What stands on a flat roof: a ladder to it, a sunshade, jars. */
    void terrace(Box b, int high) {
        Face s = f.face(b, left ? Direction.WEST : Direction.EAST);
        int i = left ? s.n - 3 : 2, y = high + 1;
        rungs(s, i, high);
        s.set(i, y, 0, Frame.AIR);
        if (k.roll(461) < 0.5) shade(new Box(b.x0() + 1, b.z1() - 3, b.x0() + 3, b.z1() - 1), y);
        k.put(b.x1() - 1, y, b.z1() - 1, B("decorated_pot"));
        k.put((b.x0() + b.x1()) / 2, y, b.z0() + 1, B("lantern"));
    }

    /** A ladder up a wall, which has no window behind it. */
    private void rungs(Face s, int i, int high) {
        BlockState low = s.at(i, 0, 0);
        for (int q = 0; q <= high; q++) {
            if (!Kit.full(s.at(i, q, 0))) s.set(i, q, 0, Kit.full(low) ? low : l.p.rubble());
            s.put(i, q, 1, Kit.facing(B("ladder"), Direction.NORTH));
        }
    }

    /** Poles with mats over a part of a flat roof. */
    private void shade(Box b, int y) {
        for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), b.z1()}) for (int q = y; q < y + 2; q++) k.put(x, q, z, l.fence);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.put(x, y + 2, z, bottom(B(l.t == Tradition.DESERT ? "birch_slab" : "bamboo_mosaic_slab")));
    }

    /** Floor of a porch: boards, or slabs of stone. */
    private void deck(int p0, int p1, int z0) {
        for (int x = p0; x <= p1; x++) for (int z = z0; z < z0 + 2; z++) k.set(x, -1, z, Mass.timber(l.single) && l.t != Tradition.COAST ? l.board : l.p.dressed());
    }

    /** A covered walk two cells deep before a wall in row {@code zw}: a roof of its own on posts, or beam and joists under mats where roofs are flat. */
    void veranda(int p0, int p1, int zw, int high, int skip, boolean rail) {
        deck(p0, p1, zw - 2);
        if (!l.flat) {
            Frame.Roof r = new Frame.Roof(Math.max(0, p0 - 1), zw - 3, Math.min(w - 1, p1 + 1), zw - 1, high - 1, 1, 0).slope(Direction.NORTH, 1);
            r.noVerge = Direction.SOUTH;
            f.roofs(l.tile, r);
            posts(p0, p1, zw - 2, 0, skip, rail);
            return;
        }
        int[] ps = Frame.posts(p1 - p0 + 1, 3);
        for (int x = p0; x <= p1; x++) {
            boolean post = Frame.has(ps, x - p0);
            k.set(x, 2, zw - 2, Frame.log(l.post, Direction.Axis.X));
            k.set(x, 2, zw - 1, post ? Frame.log(l.post, Direction.Axis.Z) : top(l.boardSlab));
            if (post && x != skip) for (int y = 0; y < 2; y++) k.set(x, y, zw - 2, l.post);
        }
    }

    private void porch() {
        int high = high();
        Box b = new Box(x0, 3, x1, z1), all = new Box(x0, 1, x1, z1);
        hollow(b, high);
        walls(b, List.of(b), high, l.single, true);
        Face a = f.face(b, Direction.NORTH);
        int i = spot(a.n), mid = (x0 + x1) / 2;
        boolean half = !jl && !jr && b.w() >= 9 && k.roll(462) < 0.4, rail = k.roll(463) < 0.6;
        int p0 = half && !left ? mid : x0, p1 = half && left ? mid : x1;
        if (half) i = left ? 2 : a.n - 3;
        doorX = a.px(i, 0);
        if (l.flat || half) {
            roof(b, high, true, half ? sh.ends() : 0, b);
            veranda(p0, p1, 3, high, doorX, rail);
        } else {
            sh.cover(high + 1, false, new Shell.Part(all, jl || jr || b.w() >= b.d() || k.roll(459) < 0.7, sh.ends(), 1, 1));
            f.upToRoof(a, high + 1, sh.gablePaint(), l.boardSlab);
            sh.ceiling(b, high);
            if (l.pitch == 2) sh.gableWindows(b, high + 1);
            deck(p0, p1, 1);
            posts(p0, p1, 1, 0, doorX, rail);
            if (!jl && !jr && k.roll(464) < 0.3 && Math.abs(doorX - (left ? x1 : x0)) > 1) {   // one end closed against the wind
                int x = left ? x1 : x0;
                for (int y = 0; y < high; y++) for (int z = 1; z < 3; z++) k.set(x, y, z, y == 0 ? l.plinth.at(x, 0, z) : Mass.timber(l.single) ? l.boards.at(x, y, z) : l.infill.at(x, y, z));
            }
        }
        int[] at = door(a, i);
        shopFront(a, i);
        dwell(b.grow(-1), 0, high, at);
        k.stage(6);
        int s = 2 * doorX > x0 + x1 ? -1 : 1;
        if (!l.flat) lamp(doorX + s, 2, 2);
        else k.put(doorX + s, 1, 2, hanging(B("lantern")));
        if (doorX + 3 * s > p0 && doorX + 3 * s < p1) k.put(doorX + 3 * s, 0, 2, stair(l.boardStair, Direction.SOUTH, false));
    }

    private void corner() {
        int high = high(), rw = w >= 11 ? k.roll(465) < 0.5 ? 5 : 4 : 3;
        Box a = new Box(x0, 3, x1, z1), b = left ? new Box(x0 + rw, 1, x1, 3) : new Box(x0, 1, x1 - rw, 3), all = new Box(x0, 1, x1, z1);
        List<Box> two = List.of(a, b);
        hollow(a, high);
        hollow(b, high);
        walls(a, two, high, l.single, true);
        walls(b, two, high, l.single, true);
        f.hollow(a, 0, high);
        f.hollow(b, 0, high);
        for (int x = b.x0() + 1; x < b.x1(); x++) {
            for (int y = 0; y < high; y++) k.set(x, y, 3, Frame.AIR);
            k.set(x, -1, 3, ground().at(x, -1, 3));
            k.set(x, high, 3, l.board);
        }
        int p0 = left ? x0 : b.x1() + 1, p1 = left ? b.x0() - 1 : x1, ex = left ? x0 : x1;
        for (int x = p0; x <= p1; x++) { for (int z = 1; z < 3; z++) k.set(x, -1, z, l.p.dressed()); k.set(x, high, 1, Frame.log(l.post, Direction.Axis.X)); }
        k.set(ex, high, 2, Frame.log(l.post, Direction.Axis.Z));
        roof(all, high, all.w() >= all.d() || k.roll(459) < 0.4, sh.ends(), a, b);
        if (!l.flat) for (int x = p0; x <= p1; x++) for (int z = 1; z < 3; z++) k.put(x, high, z, bottom(l.boardSlab));
        boolean stout = l.flat || k.roll(466) < 0.5;
        for (int y = 0; y < high; y++) k.set(ex, y, 1, y == 0 ? l.p.dressed() : l.flat ? l.infill.at(ex, y, 1) : stout ? l.post : l.fence);
        Face n = f.face(a, Direction.NORTH);
        int o = rw > 3 ? 2 : 1, i = left ? o : n.n - 1 - o;
        doorX = n.px(i, 0);
        if (k.roll(463) < 0.6) for (int x = p0; x <= p1; x++) if (x != ex && x != doorX) k.put(x, 0, 1, l.fence);
        int[] at = door(n, i);
        k.stage(5);
        Room r = in.room(new Box(x0 + 1, 2, x1 - 1, z1 - 1), 0, high, at);
        for (int x = p0; x <= p1; x++) { r.take(x, 2); r.take(x, 3); }
        fire(r, new Box(x0 + 1, 4, x1 - 1, z1 - 1), 0, high, at);
        want -= r.beds(want);
        in.hall(r, false);
        k.stage(6);
        lamp(left ? p1 : p0, 2, 2);
        new Life(sh).dress(b, -1, b, 1, true);
    }

    // ================================================================================================= two parts

    private void ell() {
        int high = high(), rd = d >= 12 ? 5 : 4, ww = Math.max(4, Math.min(6, (x1 - x0) / 2)), zr = z1 - rd;
        Box r = new Box(x0, zr, x1, z1), g = left ? new Box(x0, 1, x0 + ww, zr) : new Box(x1 - ww, 1, x1, zr);
        List<Box> two = List.of(r, g);
        hollow(r, high);
        hollow(g, high);
        Wall gw = l.single != Wall.TURF && Mass.timber(l.single) && k.roll(465) < 0.3 ? Wall.STONE : l.single;
        walls(r, two, high, l.single, true);
        walls(g, two, high, gw, true);
        int ends = sh.ends(), ge = ends == Shell.HIP && k.roll(467) < 0.5 ? Shell.HIP : ends == Shell.HALF ? Shell.HALF : Shell.GABLE;
        sh.cover(high + 1, false, new Shell.Part(r, true, ends, eave(), 1), new Shell.Part(new Box(g.x0(), 1, g.x1(), zr + rd / 2 + 1), false, ge, eave(), 1));
        sh.ceiling(r, high);
        sh.ceiling(g, high);
        for (int x = g.x0() + 1; x < g.x1(); x++) if (k.free(x, high + 1, zr)) k.set(x, high + 1, zr, bottom(l.boardSlab));
        if (l.pitch == 2) { sh.gableWindows(r, high + 1); sh.gableWindows(g, high + 1); }
        Face n = f.face(r, Direction.NORTH);
        doorX = left ? g.x1() + (x1 - g.x1() > 3 ? 2 : 1) : g.x0() - (g.x0() - x0 > 3 ? 2 : 1);
        int[] at = door(n, doorX - x0);
        hood(n, doorX - x0);
        f.door(f.new Face((g.x0() + g.x1()) / 2, zr, 1, Direction.NORTH), 0, 0, l.door, false);
        k.stage(5);
        want -= in.chamber(in.room(g.grow(-1), 0, high), Math.max(1, want - 1));
        dwell(r.grow(-1), 0, high, at);
        k.stage(6);
        new Life(sh).dress(g, -1, g, 1, true);
        int bench = doorX + (left ? 2 : -2);
        if (bench > x0 && bench < x1) k.put(bench, 0, zr - 1, stair(l.boardStair, Direction.SOUTH, false));
    }

    private void annexed(boolean rear) {
        int high = high();
        double use = k.roll(468);
        Annex.Use u = use < 0.3 ? Annex.Use.WOOD : use < 0.6 && type != BuildingType.HUT ? Annex.Use.BYRE : Annex.Use.KITCHEN;
        Wall aw = Annex.wall(l, k.roll(469));
        Box b;
        Annex x;
        if (rear) {
            b = new Box(x0, 1, x1, z1 - 3);
            int cut = jl || jr || b.w() < 8 ? 0 : (int) (3 * k.roll(470));
            x = new Annex(sh, left ? new Box(x0, z1 - 3, x1 - cut, z1) : new Box(x0 + cut, z1 - 3, x1, z1), Direction.SOUTH, 3, u, aw, false);
        } else {
            int n = w >= 13 ? 4 : 3, fore = (int) (3 * k.roll(470)), back = (int) (2 * k.roll(471));
            b = left ? new Box(x0 + n, 1, x1, z1) : new Box(x0, 1, x1 - n, z1);
            x = new Annex(sh, left ? new Box(x0, 1 + fore, x0 + n, z1 - back) : new Box(x1 - n, 1 + fore, x1, z1 - back), left ? Direction.WEST : Direction.EAST, 3, u, aw, false);
        }
        sh.blind = x.b;
        x.walls(ground());
        hollow(b, high);
        walls(b, List.of(b), high, l.single, true);
        Face a = f.face(b, Direction.NORTH);
        int i = spot(a.n);
        if (rear) i = Math.max(x.b.x0() + 1 - b.x0(), Math.min(x.b.x1() - 1 - b.x0(), i));
        doorX = a.px(i, 0);
        x.roof(rear ? doorX : House.NONE);
        roof(b, high, rear || b.w() > b.d() || k.roll(459) < 0.35, sh.ends(), b);
        int[] at = door(a, i);
        hood(a, i);
        shopFront(a, i);
        if (rear) door(f.face(b, Direction.SOUTH), b.x1() - doorX);
        else if (u != Annex.Use.WOOD) {
            Face s = f.new Face(left ? b.x0() : b.x1(), x.b.z0() + 2, 1, x.to);
            f.door(s, 0, 0, l.door, false);
            s.set(0, 2, 0, Frame.log(l.post, Direction.Axis.X));
        }
        x.openings(k.garden > 0);
        dwell(b.grow(-1), 0, high, at);
        x.furnish(in);
        outside(b, u != Annex.Use.WOOD);
    }

    /** The dwelling above a store or on posts; a stair along the front leads to a gallery under the roof. */
    private void raised(boolean stilts) {
        int up = 4, beam = up + (k.roll(453) < 0.6 ? 3 : 4);
        Box b = new Box(x0, 3, x1, z1), all = new Box(x0, 1, x1, z1);
        f.floor(b, -1, stilts ? f.mix("coarse_dirt", "gravel", 40) : f.mix("cobblestone", "stone_bricks", 30, "andesite", 16));
        f.hollow(b, 0, beam);
        if (stilts) {
            for (int i : Frame.posts(b.w(), 3.2)) for (int j : Frame.posts(b.d(), 3.2)) for (int y = 0; y < 3; y++) k.set(b.x0() + i, y, b.z0() + j, y == 0 ? l.p.dressed() : l.post);
        } else sh.storey(b, List.of(b), 0, 2, l.below, false);
        f.floor(b, 3, l.floorUp);
        sh.course(b, 3);
        Wall uw = l.above == Wall.TURF ? Wall.BOARDS : l.above;
        sh.storey(b, List.of(b), up, beam - 1, uw, true);
        sh.course(b, beam);
        int dir = left ? 1 : -1, s0 = left ? x0 : x1, g0 = s0 + 4 * dir, g1 = left ? x1 : x0, lo = Math.min(g0, g1), hi = Math.max(g0, g1), mid = (lo + hi) / 2;
        // the gallery
        for (int x = lo; x <= hi; x++) for (int z = 1; z < 3; z++) k.set(x, 3, z, z == 1 ? Frame.log(l.post, Direction.Axis.X) : l.board);
        for (int x = x0; x <= x1; x++) for (int z = 1; z < 3; z++) k.set(x, -1, z, l.p.rubble());
        sh.cover(beam + 1, true, new Shell.Part(all, b.w() + 1 >= b.d() || k.roll(459) < 0.6, sh.ends(), 1, 1));
        f.upToRoof(f.face(b, Direction.NORTH), beam + 1, sh.gablePaint(), l.boardSlab);
        sh.ceiling(b, beam);
        if (l.pitch == 2) sh.gableWindows(b, beam + 1);
        // the steps
        BlockState st = stilts && l.t == Tradition.TROPICS ? l.boardStair : l.stoneStair;
        for (int j = 0; j < 4; j++) {
            int x = s0 + j * dir;
            k.set(x, j, 2, stair(st, left ? Direction.EAST : Direction.WEST, false));
            for (int y = 0; y < j; y++) k.set(x, y, 2, !stilts ? l.stone.at(x, y, 2) : y == j - 1 ? l.board : Frame.AIR);
            if (j > 1) k.set(x, j, 1, l.fence);
        }
        for (int j = 0, x = s0; x != mid + dir; j++, x += dir) for (int y = Math.min(j, 4); y < Math.min(j, 4) + 4; y++) if (Kit.isShutter(k.at(x, y, 2))) k.set(x, y, 2, Frame.AIR);   // no shutter opens over the steps
        if (uw == Wall.LATTICE) for (int x = x0; x <= x1; x++) for (int y = up; y < beam; y++) if (!Kit.full(k.at(x, y, 2)) && !(k.at(x, y, 2).getBlock() instanceof net.minecraft.world.level.block.StairBlock)) k.set(x, y, 2, Frame.AIR);   // plain infill behind the gallery
        // posts and rail: slender above, stout or of masonry below
        boolean slim = k.roll(466) < 0.8, pier = !stilts && k.roll(458) < 0.4;
        doorX = mid;
        for (int x : new int[]{g0, g1, s0}) {
            Integer r = k.roofBottom.get(x, 1);
            int t = r == null ? beam : Math.floorDiv(r, 2);
            for (int y = 0; y < t; y++) if (y != 3 || x == s0) k.set(x, y, 1, y == 0 ? l.p.dressed() : y > 3 && slim ? l.fence : pier && x != s0 ? l.quoin == null ? l.p.dressed() : l.quoin.at(x, y, 1) : y < 4 || x != s0 || !slim ? l.post : l.fence);
        }
        for (int x = lo; x <= hi; x++) k.put(x, up, 1, l.fence);
        k.put(g1, up, 2, l.fence);
        Face a = f.face(b, Direction.NORTH);
        int i = mid - x0;
        sh.clear(a, i, i, up, up + 2);
        for (int y = up; y < up + 3; y++) if (!a.free(i, y, 1) && !Kit.full(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
        a.set(i, up + 2, 0, uw == Wall.MUD || uw == Wall.LIME ? l.infill.at(0, 0, 0) : Frame.log(l.post, Direction.Axis.X));
        f.door(a, i, up, l.door, false);
        k.doorAt(Math.max(0, Math.min(w - 1, s0 - dir)), 2, BuildingCatalogue.DOOR_FRONT);
        lamp(mid + dir, beam - 1, 2);
        lamp(mid, 2, 2);
        if (!stilts) {
            door(a, i);
            for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) { Face s = f.face(b, q); for (int j : Frame.posts(s.n, 4)) if (j > 1 && j < s.n - 2 && Kit.full(s.at(j, 1, 0))) s.set(j, 1, 0, l.bars); }
        }
        dwell(b.grow(-1), up, beam, new int[]{mid, 4});
        k.stage(7);
        if (stilts) {
            for (int q = 0; q < 3; q++) { int x = b.x0() + 1 + (int) ((b.w() - 2) * k.roll(472 + q)), z = b.z1() - q; if (z > b.z0() + 1) k.put(x, 0, z, q == 1 ? Inside.barrel() : B("hay_block")); }
            lamp((b.x0() + b.x1()) / 2, 2, (b.z0() + b.z1()) / 2);
            return;
        }
        Room r = in.room(b.grow(-1), 0, 3);
        if (k.roll(468) < 0.5) in.byre(r, left ? b.x1() - 1 : b.x0() + 1, b.z1() - 1, "goat", "sheep");
        in.stores(r);
    }

    /** Two cabins and the open passage between them. */
    private void trot() {
        int high = high(), n = w >= 15 ? 6 : 5, gap = 2 + (w >= 14 ? 1 : 0);
        Box a = left ? new Box(x0, 1, x0 + n, z1) : new Box(x1 - n, 1, x1, z1), c = left ? new Box(a.x1() + gap + 1, 1, x1, z1) : new Box(x0, 1, a.x0() - gap - 1, z1), all = new Box(x0, 1, x1, z1);
        Wall cw = k.roll(465) < 0.35 && l.single != Wall.LIME && l.single != Wall.MUD ? Mass.timber(l.single) ? Wall.STONE : Wall.BOARDS : l.single;
        hollow(a, high);
        hollow(c, high);
        walls(a, List.of(a), high, l.single, true);
        walls(c, List.of(c), high, cw, true);
        int p0 = Math.min(a.x1(), c.x1()) + 1, p1 = Math.max(a.x0(), c.x0()) - 1;
        for (int x = p0; x <= p1; x++) for (int z = 1; z <= z1; z++) {
            k.set(x, -1, z, l.p.dressed());
            for (int y = 0; y < high; y++) k.set(x, y, z, Frame.AIR);
            if (!l.flat) k.set(x, high, z, z == 1 || z == z1 ? Frame.log(l.post, Direction.Axis.X) : bottom(l.boardSlab));
        }
        roof(all, high, true, sh.ends(), a, c);
        Direction to = left ? Direction.EAST : Direction.WEST;
        Face da = f.face(a, to), dc = f.face(c, to.getOpposite());
        int[] at = door(da, left ? 2 : da.n - 3), ct = door(dc, left ? dc.n - 3 : 2);
        k.doorAt((p0 + p1) / 2, 0, BuildingCatalogue.DOOR_FRONT);
        dwell(a.grow(-1), 0, high, at);
        Room r = in.room(c.grow(-1), 0, high, ct);
        if (want > 0) want -= r.beds(want);
        k.stage(7);
        if (k.roll(468) < 0.5) in.kitchen(r); else in.stores(r);
        lamp((p0 + p1) / 2, high - 1, (1 + z1) / 2);
        k.stage(6);
        new Life(sh).dress(a, -1, a, 1, true);
    }

    /** Low walls with sods heaped against them. */
    private void banked() {
        int high = 3;
        blank.addAll(List.of(Direction.EAST, Direction.WEST, Direction.SOUTH));
        Box b = new Box(1, 1, w - 2, d - 2);
        hollow(b, high);
        walls(b, List.of(b), high, l.single, true);
        roof(b, high, b.w() > b.d() + 1 || k.roll(459) < 0.5, sh.ends(), b);
        Face a = f.face(b, Direction.NORTH);
        int i = spot(a.n);
        doorX = a.px(i, 0);
        int[] at = door(a, i);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) {
            Face s = f.face(b, q);
            for (int j = -1; j <= s.n; j++) {
                if (!s.plot(j, 1) || k.nearDoor(s.px(j, 1), s.pz(j, 1)) || s.pz(j, 1) == 0) continue;
                int hb = j < 0 || j == s.n || k.h(s.px(j, 1), 5, s.pz(j, 1)) < 0.25 ? 1 : 2;
                for (int y = 0; y < hb && (s.free(j, y, 1) || s.at(j, y, 1).is(l.log.getBlock())); y++) s.set(j, y, 1, y == hb - 1 ? B("grass_block") : l.p.rubble());
            }
        }
        dwell(b.grow(-1), 0, high, at);
    }

    // ================================================================================================= round

    Paint skin() {
        return switch (l.single) { case STONE -> l.stone; case BOARDS, LOGS, LATTICE -> l.boards; default -> l.infill; };
    }

    Paint base() { return l.single == Wall.LIME || l.single == Wall.MUD || l.single == Wall.TURF ? l.foot : l.plinth; }

    private void lid(int x, int z, int y) {
        if (!k.free(x, y, z)) return;
        k.set(x, y, z, bottom(l.boardSlab));
        k.loft.put(k.plotX(x, z), k.plotZ(x, z), y);
    }

    /** Fills a wall cell from row y up to the roof over it. */
    private void fill(int x, int z, int y, Paint p) {
        Integer r = k.roofBottom.get(x, z);
        if (r == null) return;
        for (; 2 * (y + 1) <= r; y++) k.set(x, y, z, p.at(x, y, z));
        if (2 * y + 1 != r) return;
        BlockState s = k.at(x, y, z);
        if (s.hasProperty(BlockStateProperties.SLAB_TYPE)) k.set(x, y, z, Kit.slab(s, SlabType.DOUBLE));
    }

    private void apse() {
        int high = high(), xb = (x1 - x0) % 2 == 0 ? x1 : x1 - 1, r0 = (xb - x0) / 2, cx = x0 + r0, zc = Math.max(4, z1 - r0);
        double rz = Math.max(1, z1 - zc);
        Box b = new Box(x0, 1, xb, zc);
        Reach q = (x, z) -> z <= zc ? Math.abs(x - cx) : Math.hypot(x - cx, (z - zc) * r0 / rz);
        hollow(b, high);
        blank.add(Direction.SOUTH);
        walls(b, List.of(b), high, l.single, true);
        for (int x = x0 + 1; x < xb; x++) { for (int y = 0; y <= high; y++) k.set(x, y, zc, Frame.AIR); k.set(x, -1, zc, ground().at(x, -1, zc)); }
        for (int x = x0; x <= xb; x++) for (int z = zc + 1; z <= z1; z++) {
            if (q.at(x, z) > r0 + 0.4) continue;
            boolean rim = false;
            for (Direction s : Frame.SIDES) rim |= q.at(x + s.getStepX(), z + s.getStepZ()) > r0 + 0.4;
            k.set(x, -1, z, rim ? l.p.rubble() : ground().at(x, -1, z));
            for (int y = 0; y <= high; y++) k.set(x, y, z, !rim ? Frame.AIR : (y == 0 ? base() : skin()).at(x, y, z));
        }
        f.field(Math.max(0, x0 - 1), 0, Math.min(w - 1, xb + 1), d - 1, high, (x, z) -> {
            double e = r0 + 1 - q.at(x, z);
            return e < -0.35 ? Frame.OPEN : 2 * high + (int) Math.floor(Math.max(0, e) + 0.3) * l.pitch;
        }, l.tile);
        for (Direction s : new Direction[]{Direction.NORTH, Direction.EAST, Direction.WEST}) f.upToRoof(f.face(b, s), high + 1, sh.gablePaint(), l.boardSlab);
        for (int x = x0; x <= xb; x++) for (int z = zc + 1; z <= z1; z++) if (q.at(x, z) <= r0 + 0.4 && Kit.full(k.at(x, high - 1, z))) fill(x, z, high + 1, skin());
        for (int x = x0 + 1; x < xb; x++) for (int z = 2; z < z1; z++) if (q.at(x, z) <= r0 + 0.4 && k.free(x, high - 1, z)) lid(x, z, high);
        boolean side = zc >= 5 && k.roll(474) < 0.4;
        Face a = f.face(b, side ? left ? Direction.WEST : Direction.EAST : Direction.NORTH);
        int i = side ? left ? a.n - 3 : 2 : spot(a.n);
        doorX = side ? -5 : a.px(i, 0);
        int[] at = door(a, i);
        if (!side) hood(a, i);
        k.stage(5);
        Room r = in.room(new Box(x0 + 1, 2, xb - 1, z1 - 1), 0, high, at);
        fire(r, new Box(x0 + 1, 2, xb - 1, zc - 1), 0, high, at);
        want -= r.beds(want);
        in.hall(r, false);
        if (!side) { outside(b, true); return; }
        k.stage(6);
        new Life(sh).dress(b, -1, b, 1, false);
    }

    /** Walls and floor of a round room. */
    void circle(int cx, int cz, double r, int high) {
        int a = (int) Math.ceil(r);
        double q = (r + 0.35) * (r + 0.35);
        Paint wall = Mud.built(l) ? new Mud(sh).round(skin()) : skin();
        for (int x = cx - a; x <= cx + a; x++) for (int z = cz - a; z <= cz + a; z++) {
            int dx = x - cx, dz = z - cz;
            if (dx * dx + dz * dz > q) continue;
            boolean rim = false;
            for (Direction s : Frame.SIDES) { int i = dx + s.getStepX(), j = dz + s.getStepZ(); rim |= i * i + j * j > q; }
            k.set(x, -1, z, rim ? l.p.rubble() : ground().at(x, -1, z));
            for (int y = 0; y <= high; y++) k.set(x, y, z, !rim ? Frame.AIR : (y == 0 ? base() : wall).at(x, y, z));
        }
    }

    void roundRoof(int cx, int cz, double r, double over, int base, int high, double pitch, boolean dome) {
        if (dome) f.dome(cx, cz, r + over, base, 0.85, l.tile); else f.cone(cx, cz, r + over, base, pitch, l.tile);
        int a = (int) Math.ceil(r);
        double q = (r + 0.35) * (r + 0.35);
        for (int x = cx - a; x <= cx + a; x++) for (int z = cz - a; z <= cz + a; z++) {
            int dx = x - cx, dz = z - cz;
            if (dx * dx + dz * dz > q) continue;
            if (Kit.full(k.at(x, high - 1, z))) fill(x, z, high + 1, skin()); else lid(x, z, high);
        }
    }

    private void round() {
        int m = Math.min(w, d), high = 3 + (k.roll(453) < 0.3 ? 1 : 0), cx = w / 2, cz = d / 2;
        boolean walk = m >= 11 && k.roll(462) < 0.5;
        int r = Math.max(Math.min(3, m / 2 - 1), m / 2 - 1 - (walk ? 2 : m > 9 && k.roll(465) < 0.4 ? 1 : 0));
        double q = k.roll(475);
        circle(cx, cz, r, high);
        roundRoof(cx, cz, r, walk ? 3.3 : 1.45, high, high, q < 0.6 ? 2 : 1.5, q > 0.8 && !walk);
        if (walk) for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {   // a ring of posts under a wide roof
            double e = Math.hypot(x - cx, z - cz);
            if (e > r + 2.6 || e < r + 1.6 || (x + z) % 3 != 0 || Math.abs(x - cx) < 2 && z < cz) continue;
            Integer t = k.roofBottom.get(x, z);
            if (t != null) for (int y = 0; y < Math.floorDiv(t, 2); y++) k.put(x, y, z, l.fence);
        }
        Face n = f.new Face(cx - 1, cz - r, 3, Direction.NORTH);
        doorX = cx;
        f.door(n, 1, 0, l.door, false);
        if (k.roll(476) < 0.5) for (int s = -1; s <= 1; s++) k.put(cx + s, 2, cz - r - 1, top(l.boardSlab));
        for (int s = -1; s <= 1; s += 2) if (s < 0 || k.roll(477) < 0.75) k.set(cx + s * r, 1, cz, l.pane);
        k.stage(5);
        int[] at = {cx, cz - r + 1};
        Box b = new Box(cx - r + 1, cz - r + 1, cx + r - 1, cz + r - 1);
        Room h = in.room(b, 0, high, at);
        if (r < 3) want -= h.beds(want);   // small: the bed first
        fire(h, b, 0, high, at);
        want -= h.beds(want);
        in.hall(h, false);
    }

    private void rounds() {
        int high = 3, r = Math.min(3, (d - 2) / 2), dir = left ? 1 : -1, c1 = left ? 1 + r : w - 2 - r, c2 = c1 + dir * (r + 2), z = 1 + r;
        circle(c2, z, 2, high);
        circle(c1, z, r, high);
        roundRoof(c2, z, 2, 1.45, high, high, 2, false);
        roundRoof(c1, z, r, 1.45, high, high, k.roll(475) < 0.7 ? 2 : 1.5, false);
        int wx = c1 + dir * r;
        for (int y = 0; y < high; y++) for (int x = -1; x <= 1; x++) for (int q = -1; q <= 1; q++) if (Math.abs(x) + Math.abs(q) < 2) k.set(c2 + x, y, z + q, Frame.AIR);
        for (int y = 0; y < 3; y++) for (int q = -1; q <= 1; q++) k.set(wx, y, z + q, (y == 0 ? base() : skin()).at(wx, y, z + q));
        doorX = c1;
        f.door(f.new Face(c1, z - r, 1, Direction.NORTH), 0, 0, l.door, false);
        f.door(f.new Face(wx, z, 1, left ? Direction.EAST : Direction.WEST), 0, 0, l.door, false);
        k.set(c1 - dir * r, 1, z, l.pane);
        k.set(c2, 1, z - 2, l.pane);
        k.stage(5);
        Box b = new Box(c1 - r + 1, z - r + 1, c1 + r - 1, z + r - 1);
        int[] at = {c1, z - r + 1};
        Room h = in.room(b, 0, high, at, new int[]{wx - dir, z});
        fire(h, b, 0, high, at);
        want -= h.beds(want);
        in.hall(h, false);
        k.stage(7);
        Room s = in.room(new Box(c2 - 1, z - 1, c2 + 1, z + 1), 0, high, new int[]{c2 - dir, z});
        if (want > 0) want -= s.beds(want);
        s.anywhere(Inside.barrel());
        s.anywhere(B("decorated_pot"));
        s.lamp();
    }

    // ================================================================================================= vaults, cubes and yards

    /** The roof's own material laid as a shell: mud brick, limewash, or the stones of the walls. */
    private Cover masonry() {
        BlockState s = l.flat ? l.infillSlab : l.stoneSlab;
        return new Cover(Frame.plain(s), Frame.plain(s), l.flat ? l.infill : l.stone, top(s));
    }

    private Paint mass() { return l.flat ? l.infill : l.stone; }

    private void box(Box b, int high) {
        hollow(b, high + 6);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) if (!b.inside(x, z)) for (int y = 0; y <= high; y++) k.set(x, y, z, (y == 0 ? base() : mass()).at(x, y, z));
        int bz = b.z0() + 1 + (b.d() - 2) / 2;
        for (int x = b.x0() + 1; x < b.x1(); x++) k.set(x, high, bz, Frame.log(l.post, Direction.Axis.X));   // a tie, the lamp hangs from it
    }

    private void dome() {
        int high = 3, n = x1 - x0 >= 9 ? 2 : 1, cut = left ? x0 + (x1 - x0 + 1) / 2 + 1 : x1 - (x1 - x0 + 1) / 2 - 1;
        List<Box> rooms = n == 1 ? List.of(new Box(x0, 1, x1, z1)) : left ? List.of(new Box(x0, 1, cut, z1), new Box(cut, 1, x1, z1)) : List.of(new Box(cut, 1, x1, z1), new Box(x0, 1, cut, z1));
        Cover m = masonry();
        double rise = 0.75 + 0.5 * k.roll(475);
        for (Box b : rooms) box(b, high);
        for (Box b : rooms) {
            double cx = (b.x0() + b.x1()) / 2.0, cz = (b.z0() + b.z1()) / 2.0, ax = b.w() / 2.0 - 0.1, az = b.d() / 2.0 - 0.1, r = Math.min(ax, az);
            f.field(b.x0(), b.z0(), b.x1(), b.z1(), high + 1, (x, z) -> {
                double e = Math.cbrt(Math.pow(Math.abs(x - cx) / ax, 3) + Math.pow(Math.abs(z - cz) / az, 3));
                return e >= 1 ? Frame.OPEN : 2 * high + 2 + (int) Math.floor(2 * rise * r * Math.sqrt(1 - e * e));
            }, m);
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) if (!b.inside(x, z)) { if (k.free(x, high + 1, z)) k.set(x, high + 1, z, bottom(m.slab().at(x, high + 1, z))); else fill(x, z, high + 1, mass()); }
            int tx = (int) cx, tz = (int) cz;
            k.set(tx, k.roofTopY(tx, tz) + 1, tz, l.flat ? bottom(l.infillSlab) : l.stoneWall);
        }
        Box b = rooms.get(0);
        for (Box o : rooms) for (Direction q : new Direction[]{Direction.NORTH, Direction.EAST, Direction.WEST}) {
            Face a = f.face(o, q);
            boolean inner = q == Direction.NORTH && o == b || a.n < 5 || k.roll(484 + q.get2DDataValue()) < 0.35;
            for (Box e : rooms) inner |= e != o && e.in(a.px(a.n / 2, 1), a.pz(a.n / 2, 1));
            if (!inner) a.set(a.n / 2, 1, 0, l.pane);
        }
        Face a = f.face(b, Direction.NORTH);
        int i = n == 1 ? a.n / 2 : spot(a.n);
        doorX = a.px(i, 0);
        for (int y = 0; y < 2; y++) for (int s = -1; s <= 1; s += 2) a.paint(i + s, y, l.quoin == null ? mass() : l.quoin);
        rooms(rooms, door(a, i), high, cut);
    }

    /** One room with everything in it, or a hall and a chamber beside it. */
    private void rooms(List<Box> rooms, int[] at, int high, int cut) {
        Box b = rooms.get(0);
        if (rooms.size() > 1) {
            f.door(f.new Face(cut, 3, 1, left ? Direction.EAST : Direction.WEST), 0, 0, l.door, false);
            k.stage(5);
            want -= in.chamber(in.room(rooms.get(1).grow(-1), 0, high), Math.max(1, want - 1));
        }
        dwell(b.grow(-1), 0, high, at);
    }

    private void vault() {
        int high = 3, n = w >= 11 ? 2 : 1, cut = (x0 + x1) / 2;
        List<Box> bays = n == 1 ? List.of(new Box(x0, 1, x1, z1)) : left ? List.of(new Box(x0, 1, cut, z1), new Box(cut, 1, x1, z1)) : List.of(new Box(cut, 1, x1, z1), new Box(x0, 1, cut, z1));
        double rise = 0.6 + 0.4 * k.roll(475);
        for (Box b : bays) box(b, high);
        for (Box b : bays) {
            double cx = (b.x0() + b.x1()) / 2.0, r = b.w() / 2.0;
            int foot = (int) Math.floor(2 * rise * Math.sqrt(r - 0.25));
            f.field(b.x0(), 1, b.x1(), z1, high + 1, (x, z) -> 2 * high + 2 + (int) Math.floor(2 * rise * Math.sqrt(Math.max(0, r * r - (x - cx) * (x - cx)))) - foot, masonry());
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = 1; z <= z1; z++) if (!b.inside(x, z)) fill(x, z, high + 1, mass());
            int c = (b.x0() + b.x1()) / 2;
            if (b.w() > 5) for (int z : new int[]{1, z1}) if (Kit.full(k.at(c, high + 1, z))) k.set(c, high + 1, z, l.pane);
        }
        Box b = bays.get(0);
        Face a = f.face(b, Direction.NORTH);
        int i = a.n / 2;
        doorX = a.px(i, 0);
        int[] at = door(a, i);
        if (a.n > 6) for (int s : new int[]{1, a.n - 2}) a.set(s, 1, 0, l.pane);
        if (n > 1) f.face(bays.get(1), Direction.NORTH).set(bays.get(1).w() / 2, 1, 0, l.pane);
        else if (d > 9) f.face(b, left ? Direction.WEST : Direction.EAST).set(d / 2 - 1, 1, 0, l.pane);
        rooms(bays, at, high, cut);
    }

    /**
     * What a row of court houses shows to the street: a roofed gate, a door in a portal higher than the wall, or a low wall with two
     * pillars. The wall itself, all one sees of many of them, is of rubble, plastered, or plastered above a foot of stones; two to four
     * blocks high; under a coping, with pinnacles or with a stepped top; closed, with a grille beside the gate or a row of holes for the
     * wind; and a tree of the court may stand above it.
     */
    private void street(Yard y, int gx) {
        double q = k.roll(609);
        int high = q < 0.7 ? 3 : 2;
        if (q < 0.36) gateway(gx);
        else if (q < 0.7) {
            Frame.Paint p = l.quoin == null ? mass() : l.quoin;
            for (int x = gx - 1; x <= gx + 1; x++) for (int r = -1; r < 4; r++) k.set(x, r, 1, (x == gx ? mass() : p).at(x, r, 1));
            for (int x = gx - 1; x <= gx + 1; x += 2) k.set(x, 4, 1, p.at(x, 4, 1));
            k.set(gx, 4, 1, bottom(l.infillSlab));
            f.door(f.new Face(gx, 1, 1, Direction.NORTH), 0, 0, l.door, false);
            k.set(gx, 2, 1, Frame.log(l.post, Direction.Axis.X));
            k.put(gx - 1, 2, 2, Kit.facing(B("wall_torch"), Direction.SOUTH));
        } else {
            for (int x : new int[]{gx - 1, gx + 2}) {
                for (int r = -1; r < 3; r++) k.set(x, r, 1, l.quoin == null ? mass().at(x, r, 1) : l.quoin.at(x, r, 1));
                k.set(x, 3, 1, bottom(l.infillSlab));
            }
            f.doubleDoor(f.new Face(gx, 1, 2, Direction.NORTH), 0, 0, l.door);
            k.put(gx - 1, 2, 2, Kit.facing(B("wall_torch"), Direction.SOUTH));
        }
        double top = k.roll(610), body = k.roll(612), holes = k.roll(613);
        if (q >= 0.36) high = Math.max(2, high + (int) (3 * k.roll(611)) - 1);
        boolean[] own = new boolean[w];
        for (int x = x0; x <= x1; x++) own[x] = k.free(x, 0, 1);
        if (top < 0.3) for (int x = x0; x <= x1; x += Math.max(3, (x1 - x0) / 3)) if (own[x]) {   // pinnacles
            for (int r = -1; r <= high; r++) k.set(x, r, 1, mass().at(x, r, 1));
            k.set(x, high + 1, 1, bottom(l.infillSlab));
        }
        if (body < 0.36) y.wall(x0, 1, x1, 1, high);   // rubble
        else for (int x = x0; x <= x1; x++) if (own[x] && k.free(x, 0, 1)) {
            for (int r = -1; r < high; r++) k.set(x, r, 1, r < (body < 0.68 ? 0 : 1) ? l.p.rubble() : mass().at(x, r, 1));
            if (k.free(x, high, 1)) k.set(x, high, 1, bottom(l.infillSlab));
        }
        if (top > 0.72) for (int x = x0; x <= x1; x++) if (own[x] && (x - x0 & 1) == 0 && !Kit.full(k.at(x, high, 1)) && k.free(x, high + 1, 1)) {   // a stepped top
            k.set(x, high, 1, mass().at(x, high, 1));
            k.set(x, high + 1, 1, bottom(l.infillSlab));
        }
        int far = gx - x0 > x1 - gx - 1 ? x0 + 1 : x1 - 2;   // the longer piece of the wall
        if (holes < 0.3) { for (int x = far; x < far + 2; x++) if (own[x] && x != gx - 1 && x != gx + 2) k.set(x, 1, 1, l.fence); }
        else if (holes < 0.6) for (int x = x0 + 1; x < x1; x++) if (own[x] && (x - x0 & 1) == 1 && Math.abs(2 * x - 2 * gx - 1) > 3) k.set(x, high - 1, 1, l.fence);
    }

    /**
     * The gate of a narrow court is nearly all of its front, so it has forms of its own: under a small roof along the street, under a
     * gable towards it, or open above between two raised pillars; low, or higher with a grille over the leaves; two leaves, or one
     * beside a piece of wall.
     */
    private void gateway(int x) {
        double form = k.roll(615);
        int up = k.roll(616) < 0.5 ? 0 : 1, lintel = 2 + up;
        boolean one = k.roll(617) < 0.4;
        Paint p = l.quoin == null ? mass() : l.quoin;
        for (int i = x - 1; i <= x + 2; i++) for (int r = -1; r <= lintel; r++) {
            boolean pillar = i == x - 1 || i == x + 2;
            if (pillar || r < 0 || one && i == x + 1) k.set(i, r, 1, (pillar ? p : mass()).at(i, r, 1));
            else if (r == lintel) k.set(i, r, 1, Frame.log(l.post, Direction.Axis.X));
            else if (r == 2) k.set(i, r, 1, l.fence);
        }
        Face a = f.new Face(x, 1, 1, Direction.NORTH);
        if (one) f.door(a, 0, 0, l.door, false); else f.doubleDoor(f.new Face(x, 1, 2, Direction.NORTH), 0, 0, l.door);
        int top = lintel + 1;
        if (form < 0.4 && !l.flat) {
            for (int i = x - 1; i <= x + 2; i++) k.set(i, top, 1, l.board);
            f.roofs(l.tile, new Frame.Roof(x - 2, 0, x + 3, 2, top, 2, 0, Direction.NORTH, Direction.SOUTH));
        } else if (form < 0.7 && !l.flat) {
            for (int i = x - 1; i <= x + 2; i++) k.set(i, top, 1, mass().at(i, top, 1));
            for (int i = x; i <= x + 1; i++) k.set(i, top + 1, 1, mass().at(i, top + 1, 1));
            f.roofs(l.tile, new Frame.Roof(x - 2, 0, x + 3, 2, top, 2, 0, Direction.WEST, Direction.EAST));
        } else for (int i = x - 1; i <= x + 2; i++) {
            boolean pillar = i == x - 1 || i == x + 2;
            if (pillar || form > 0.85) k.set(i, top, 1, (pillar ? p : mass()).at(i, top, 1));
            k.set(i, pillar || form > 0.85 ? top + 1 : top, 1, bottom(l.infillSlab));
        }
        k.put(x - 1, 2, 2, Kit.facing(B("wall_torch"), Direction.SOUTH));
    }

    private void court() {
        int high = high(), rd = d >= 13 ? 5 : 4, zr = z1 - rd;
        Box b = new Box(x0, zr, x1, z1);
        hollow(b, high);
        walls(b, List.of(b), high, l.single, true);
        roof(b, high, true, sh.ends(), b);
        Yard y = new Yard(sh);
        y.paving(x0 + 1, 2, x1 - 1, zr - 1);
        for (int x = x0; x <= x1; x++) k.set(x, -1, 1, l.p.rubble());
        double at0 = k.roll(608);
        int gx = at0 < 0.38 ? left ? x0 + 2 : x1 - 3 : at0 < 0.7 ? (x0 + x1) / 2 : left ? x1 - 3 : x0 + 2;
        if (closed()) street(y, gx); else { y.gate(gx, 1); y.wall(x0, 1, x1, 1, 2); }
        y.wall(x0, 2, x0, zr - 1, 2);
        y.wall(x1, 2, x1, zr - 1, 2);
        Face a = f.face(b, Direction.NORTH);
        int i = left ? a.n - 3 : 2;
        doorX = a.px(i, 0);
        int[] at = door(a, i);
        dwell(b.grow(-1), 0, high, at);
        k.stage(6);
        int sx = left ? x1 - 1 : x0 + 1;
        if (sx < gx || sx > gx + 1) { k.put(sx, 0, 2, Inside.barrel()); k.put(sx, 1, 2, B("lantern")); }
        if (zr >= 5 && k.roll(461) < 0.7) {   // mats on two poles before the house
            int s0 = left ? x0 + 1 : x1 - 3;
            for (int x = s0; x <= s0 + 2; x++) for (int z = zr - 2; z < zr; z++) k.put(x, 2, z, bottom(B(l.t == Tradition.DESERT ? "birch_slab" : "bamboo_mosaic_slab")));
            for (int x : new int[]{s0, s0 + 2}) for (int q = 0; q < 2; q++) k.put(x, q, zr - 2, l.fence);
        }
        k.put(left ? x0 + 1 : x1 - 1, 0, zr - 1, stair(l.boardStair, Direction.SOUTH, false));
        if (closed() && k.roll(614) < 0.45) for (int x : gx < (x0 + x1) / 2 ? new int[]{x1 - 2, x1 - 3} : new int[]{x0 + 2, x0 + 3}) if (k.free(x, 0, 3) && x != gx && x != gx + 1) { y.tree(x, 3); break; }
        if (l.flat && !jl && !jr) terrace(b, high);
    }

    private void stepped() {
        int half = (x1 - x0) / 2 + (k.roll(465) < 0.4 ? 1 : 0), cut = left ? x0 + half : x1 - half, lo = 3, hi = k.roll(453) < 0.5 ? 4 : 5;
        int back = d >= 9 ? (int) (3 * k.roll(470)) : 0, fore = d >= 9 && back == 0 ? (int) (3 * k.roll(471)) : 0;
        Box a = left ? new Box(x0, 1 + fore, cut, z1 - back) : new Box(cut, 1 + fore, x1, z1 - back), b = left ? new Box(cut, 1, x1, z1) : new Box(x0, 1, cut, z1);
        List<Box> two = List.of(a, b);
        hollow(a, lo);
        hollow(b, hi);
        walls(a, two, lo, l.single, true);
        walls(b, two, hi, l.single, true);
        sh.flat(a, List.of(b), lo, false);
        sh.flat(b, List.of(), hi, false);
        Face n = f.face(b, Direction.NORTH);
        doorX = n.px(n.n / 2, 0);
        int[] at = door(n, n.n / 2);
        f.door(f.new Face(cut, a.z0() + 2, 1, left ? Direction.WEST : Direction.EAST), 0, 0, l.door, false);
        k.stage(5);
        want -= in.chamber(in.room(a.grow(-1), 0, lo), Math.max(1, want - 1));
        dwell(b.grow(-1), 0, hi, at);
        // the lower roof is used
        k.stage(6);
        Face s = f.face(a, left ? Direction.WEST : Direction.EAST);
        int j = left ? 2 : s.n - 3;
        rungs(s, j, lo);
        s.set(j, lo + 1, 0, Frame.AIR);
        if (a.d() >= 6 && k.roll(461) < 0.6) shade(new Box(a.x0() + 1, a.z1() - 3, a.x1() - 1, a.z1() - 1), lo + 1);
        else k.put(left ? a.x0() + 1 : a.x1() - 1, lo + 1, a.z1() - 1, B("decorated_pot"));
        k.put(left ? cut - 1 : cut + 1, lo + 1, a.z0() + 1, B("lantern"));
        outside(b, false);
    }

    private void roofRoom() {
        int high = 3, y = 4;
        Box b = new Box(x0, 3, x1, z1);
        hollow(b, high);
        walls(b, List.of(b), high, l.single, true);
        sh.flat(b, List.of(), high, false);
        int dir = left ? 1 : -1, s0 = left ? x0 : x1, lx = s0 + 4 * dir, cut = lx - dir, zu = d >= 11 && k.roll(465) < 0.5 ? 5 : 3;
        Box u = left ? new Box(x0, zu, cut, z1) : new Box(cut, zu, x1, z1);
        f.hollow(u, y, y + 3);
        sh.storey(u, List.of(u), y, y + 2, l.above == Wall.TURF ? l.single : l.above, true);
        sh.flat(u, List.of(), y + 3, false);
        for (int j = 0; j < 5; j++) {   // solid steps along the front, a landing before the opening in the parapet
            int x = s0 + j * dir;
            for (int q = 0; q < Math.min(j, 4); q++) k.set(x, q, 2, (q == 0 ? base() : skin()).at(x, q, 2));
            for (int q = j; q < j + 3; q++) k.set(x, q, 2, Frame.AIR);
            if (j < 4) k.set(x, j, 2, stair(l.stoneStair, left ? Direction.EAST : Direction.WEST, false));
            k.set(x, -1, 2, l.p.rubble());
            for (int q = 0; q < 3; q++) if (glazed(k.at(x, q, 3))) k.set(x, q, 3, l.infill.at(x, q, 3));   // no window behind the steps
        }
        for (int q = 4; q < 7; q++) k.set(lx, q, 3, Frame.AIR);
        Face a = f.face(b, Direction.NORTH);
        doorX = left ? x1 - 1 : x0 + 1;
        int[] at = door(a, doorX - x0);
        Face e = f.face(u, left ? Direction.EAST : Direction.WEST);
        int i = left ? Math.max(1, e.n - 3) : Math.min(2, e.n - 2);
        sh.clear(e, i, i, y, y + 2);
        for (int q = y; q < y + 3; q++) if (!e.free(i, q, 1) && !Kit.full(e.at(i, q, 1))) e.set(i, q, 1, Frame.AIR);
        f.door(e, i, y, l.door, false);
        k.stage(5);
        Room r = in.room(u.grow(-1), y, y + 3);
        if (want > 1) want -= in.chamber(r, 1);
        else { r.anywhere(Inside.barrel()); r.anywhere(B("chest")); r.lamp(); }
        dwell(b.grow(-1), 0, high, at);
        k.stage(6);
        k.put(left ? x1 - 1 : x0 + 1, y, z1 - 1, B("decorated_pot"));
        k.put(left ? x1 - 1 : x0 + 1, y, 4, B("lantern"));
    }
}
