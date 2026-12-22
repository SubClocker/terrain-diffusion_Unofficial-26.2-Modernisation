package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * The two-storey houses of the southern and western Black Sea: a stone ground floor for stores, animals or a shop, a light
 * timber living floor above it that may stand out over the street, and a low tiled roof with wide eaves. One mass model for
 * three traditions, which differ in how the living floor is walled ({@link #upper}):
 * <ul>
 *   <li>wet hills (Rize, Trabzon, Adjara): a fine dark lattice filled with stone and lime, long rows of tall windows;</li>
 *   <li>warm coast (Nessebar, Sozopol, Sinop): dark weatherboard on brackets over rubble with level tie beams;</li>
 *   <li>inland (Safranbolu, Amasya, Kastamonu): limewashed or brick-filled frame, a bay on brackets, shutters.</li>
 * </ul>
 */
final class House {
    final Kit k;
    final Shell sh;
    final Frame f;
    final Look l;
    final Inside in;
    final BuildingType type;
    final boolean joinL, joinR;
    /** Clear height of the ground floor, level of the upper floor, its top beam, the roof's base. */
    int ground = 3, floor = 4, beam = 8, roof = 9;
    /** Main part and an optional second part (side or rear), ground floor and living floor. */
    Box low, up, low2, up2;
    boolean left, jetty, porch;
    /** Door cell on the front face and its index. */
    int doorX;
    Box bay;

    House(Kit k) {
        this(new Shell(k));
    }

    House(Shell sh) {
        this.k = sh.k;
        this.sh = sh;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.type = k.s.type();
        this.joinL = k.s.joinLeft();
        this.joinR = k.s.joinRight();
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        new House(new Kit(s, c)).build();
    }

    private void build() {
        draw();
        new Yard(sh).garden();
        k.flush();
    }

    /** Everything but the garden (also used for the house of a courtyard or an inn). */
    void draw() {
        masses();
        lower(low);
        if (low2 != null) lower(low2);
        beams();
        upperStorey();
        covering();
        openings();
        if (porch) porchStair();
        inside();
        outside();
    }

    // ================================================================================================= masses

    /** Set by callers that want a plain block without wings. */
    boolean plain;
    /** Rows before the front wall. */
    int front = 2;
    /** The side with the door when the house stands along a yard (null: the front). */
    Direction yard;

    private void masses() {
        int w = k.w, d = k.d, e = w >= 13 ? 2 : 1;
        int x0 = joinL ? 0 : e, x1 = w - 1 - (joinR ? 0 : e), z1 = d - 1 - (d >= 13 ? 2 : 1);
        left = k.chance(0.5);
        boolean town = type == BuildingType.ROW_HOUSE || type == BuildingType.SHOP_HOUSE || joinL || joinR;
        jetty = front >= 2 && switch (l.t) {
            case COAST -> k.chance(0.85);
            case INLAND -> town || k.chance(0.35);
            case WET_HILLS -> k.chance(0.12);
            case BOREAL, TROPICS -> town && k.chance(0.4);
            default -> false;
        };
        balcony = front >= 2 && !jetty && switch (l.t) {
            case HIGHLAND -> k.chance(0.8);
            case TROPICS -> k.chance(0.75);
            case COAST, DESERT -> k.chance(0.5);
            default -> false;
        };
        Box all = new Box(x0, front, x1, z1);
        int bw = all.w(), kind = town || plain || bw < 12 ? 0 : k.ri(0, 3);
        if (l.flat && !town && !plain && bw >= 11) kind = 3;
        if ((kind == 1 || kind == 2) && !balcony) {
            // an L: a part set back three blocks, in the angle a stone stair to the living floor under the eaves
            int part = bw / 2 - (bw > 13 ? 1 : 0);
            low = left ? new Box(x0 + part, front, x1, z1) : new Box(x0, front, x1 - part, z1);
            low2 = left ? new Box(x0, front + 3, x0 + part, z1) : new Box(x1 - part, front + 3, x1, z1);
            porch = true;
            jetty = false;
        } else if (kind == 3 && l.flat) {   // one part a storey lower: its roof is the terrace
            int part = bw / 3 + 1;
            low = left ? new Box(x0 + part, front, x1, z1) : new Box(x0, front, x1 - part, z1);
            low2 = left ? new Box(x0, front, x0 + part, z1) : new Box(x1 - part, front, x1, z1);
            terrace = true;
        } else low = all;
        up = jetty ? new Box(low.x0(), low.z0() - 1, low.x1(), low.z1()) : low;
        up2 = terrace ? null : low2;
        // a bay in the middle of the front, inland
        if (!jetty && !porch && !balcony && l.t == Tradition.INLAND && low.w() >= 9 && front >= 2) {
            int half = low.w() >= 13 ? 2 : 1, c = (low.x0() + low.x1()) / 2;
            bay = new Box(c - half - 1, low.z0() - 1, c + half + 1 - (low.w() & 1 ^ 1), low.z0());
        }
        boolean r = porch ? left : k.chance(0.5);
        doorX = porch ? (left ? low.x0() + 2 : low.x1() - 2) : low.w() < 8 ? (r ? low.x1() - 1 : low.x0() + 1)
                : bay != null ? (bay.x0() + bay.x1()) / 2 : r ? low.x1() - 2 : low.x0() + 2;
        lows = low2 == null ? List.of(low) : List.of(low, low2);
        ups = up2 == null ? List.of(up) : List.of(up, up2);
        floors = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? l.floor : null;
        // which way the ridge runs: along the street, or a gable to it in snow country
        across = l.t == Tradition.HIGHLAND || l.t == Tradition.BOREAL ? joinL || joinR || low.w() > low.d() + 2 || !(balcony || k.chance(0.5)) : low.w() >= low.d() || joinL || joinR;
        hip = k.chance(l.hip);
    }

    private boolean balcony, terrace, across, hip;
    private List<Box> lows, ups;
    private Paint floors;

    // ================================================================================================= stone below

    private void lower(Box b) {
        f.floor(b, -1, floors != null ? floors : type == BuildingType.SHOP_HOUSE ? f.mix("stone_bricks", "andesite", 25) : f.mix("cobblestone", "stone_bricks", 30, "andesite", 16));
        f.hollow(b, 0, beam);
        sh.storey(b, lows, 0, ground - 1, l.below, false);
    }

    /** The timber level between the floors: sole beams, joist ends, brackets under a jetty. */
    private void beams() {
        for (Box b : new Box[]{low2, low}) {
            if (b == null) continue;
            f.floor(b, ground, l.floorUp);
            sh.course(b, ground);
        }
        if (balcony) balcony();
        if (jetty) {
            for (int x = up.x0(); x <= up.x1(); x++) {
                k.set(x, ground, up.z0(), x == up.x0() || x == up.x1() ? Frame.log(l.post, Direction.Axis.Z) : Frame.log(l.post, Direction.Axis.X));
                k.set(x, ground, low.z0(), Frame.log(l.post, Direction.Axis.Z));
            }
            Face a = f.face(low, Direction.NORTH);
            int[] at = Frame.posts(a.n, 3);
            for (int i : at) if (Math.abs(a.px(i, 0) - doorX) > 0) f.bracket(a, i, ground - 1, l.bracket);
        }
        if (bay != null) {
            for (int x = bay.x0(); x <= bay.x1(); x++) k.set(x, ground, bay.z0(), Frame.log(l.post, x == bay.x0() || x == bay.x1() ? Direction.Axis.Z : Direction.Axis.X));
            Face a = f.face(low, Direction.NORTH);
            f.bracket(a, bay.x0() - low.x0(), ground - 1, l.bracket);
            f.bracket(a, bay.x1() - low.x0(), ground - 1, l.bracket);
        }
    }

    // ================================================================================================= timber above

    private void upperStorey() {
        for (Box b : ups) { f.hollow(b, floor, beam); sh.storey(b, ups, floor, beam - 1, l.above, true); sh.course(b, beam); }
        if (bay == null) return;
        // the bay stands before the front: take the wall behind it out
        Face fr = f.face(bay, Direction.NORTH);
        boolean[] out = new boolean[fr.n];
        java.util.Arrays.fill(out, true);
        sh.course(fr, beam);
        Face wall = f.face(up, Direction.NORTH);
        for (int i = bay.x0() - up.x0(); i <= bay.x1() - up.x0(); i++) for (int y = floor; y < beam; y++) if (Kit.isShutter(k.at(up.x0() + i, y, bay.z0()))) k.set(up.x0() + i, y, bay.z0(), Frame.AIR);
        sh.side(fr, floor, beam - 1, l.above, sh.windows(fr.n, Direction.NORTH, out, l.above, true), out, false);
        for (int x = bay.x0(); x <= bay.x1(); x++) {
            boolean end = x == bay.x0() || x == bay.x1();
            for (int y = floor; y < beam; y++) k.set(x, y, low.z0(), end ? l.post : Frame.AIR);
            k.set(x, beam, low.z0(), Frame.log(l.post, Direction.Axis.X));
        }
        for (int s = -1; s <= 1; s += 2) for (int y = floor; y < beam; y++) {   // shutters that would stand in the bay's side
            int x = s < 0 ? bay.x0() - 1 : bay.x1() + 1;
            if (Kit.isShutter(k.at(x, y, bay.z0()))) k.set(x, y, bay.z0(), Frame.AIR);
        }
    }

    /** A balcony before the living floor, on brackets, under the eaves. */
    private void balcony() {
        for (int x = low.x0(); x <= low.x1(); x++) for (int z = low.z0() - 2; z < low.z0(); z++) k.set(x, ground, z, z == low.z0() - 2 ? Frame.log(l.post, Direction.Axis.X) : l.board);
        Face a = f.face(low, Direction.NORTH);
        for (int i : Frame.posts(a.n, 4)) f.bracket(a, i, ground - 1, l.bracket);
        for (int x = low.x0(); x <= low.x1(); x++) k.set(x, floor, low.z0() - 2, l.fence);
        for (int z = low.z0() - 1; z < low.z0(); z++) { k.set(low.x0(), floor, z, l.fence); k.set(low.x1(), floor, z, l.fence); }
    }

    /** Posts from the balcony's rail up to the roof, once the roof is there; the door that leads out. */
    private void balconyPosts() {
        int[] ps = Frame.posts(low.w(), 5);
        for (int i : ps) {
            int x = low.x0() + i, z = low.z0() - 2;
            Integer r = k.roofBottom.get(x, z);
            int t = r == null ? floor + 1 : Math.floorDiv(r, 2);
            for (int y = floor + 1; y < t; y++) if (k.free(x, y, z)) k.set(x, y, z, l.fence);
        }
        Face a = f.face(up, Direction.NORTH);
        int best = -1;
        for (int i = 2; i < a.n - 2; i++) if (best < 0 || Math.abs(2 * i - a.n) < Math.abs(2 * best - a.n)) best = i;
        for (int i = best - 1; i <= best + 1; i++) for (int y = floor; y < floor + 3; y++) if (Kit.isShutter(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
        a.set(best, floor + 2, 0, l.above == Look.Wall.MUD ? l.infill.at(0, 0, 0) : Frame.log(l.post, Direction.Axis.X));
        f.door(a, best, floor, l.door, false);
        balconyDoor = a.px(best, 0);
    }

    private int balconyDoor = Integer.MIN_VALUE;

    // ================================================================================================= roof

    private void covering() {
        int y = beam + 1;
        if (l.flat) {
            sh.flat(up, List.of(), beam, false);
            if (up2 != null) sh.flat(up2, List.of(up), beam, false);
            if (terrace) terrace();
            if (balcony) balconyPosts();
            return;
        }
        List<Shell.Part> ps = new ArrayList<>();
        Box front = balcony ? new Box(up.x0(), up.z0() - 1, up.x1(), up.z1()) : up;
        ps.add(new Shell.Part(front, across, hip, balcony ? 1 : l.eave, 1));
        if (up2 != null) ps.add(new Shell.Part(up2, l.pitch == 2 ? !across : across, hip, l.eave, 1));
        if (bay != null && l.wealth == 2 && l.pitch == 1) {   // a gable over the bay of a rich house
            int half = bay.w() / 2 + 1;
            ps.add(new Shell.Part(new Box(bay.x0(), bay.z0(), bay.x1(), bay.z0() + half), false, false, 1, 1));
        }
        sh.cover(y, true, ps.toArray(new Shell.Part[0]));
        if (balcony) for (Direction q : new Direction[]{Direction.NORTH}) f.upToRoof(f.face(up, q), y, sh.gablePaint(), l.boardSlab);
        if (l.pitch == 2) { for (Box b : ups) { sh.gableWindows(b, y); } }
        for (Box b : ups) sh.ceiling(b, beam);
        if (balcony) balconyPosts();
    }

    /** The lower part's flat roof: parapet, reached from the living floor, with a sunshade and pots. */
    private void terrace() {
        sh.flat(low2, List.of(low), ground, false);
        Direction q = left ? Direction.WEST : Direction.EAST;
        Face a = f.face(up, q);
        int i = left ? a.n - 3 : 2;   // near the front, away from the stair
        for (int y = floor; y < floor + 3; y++) a.set(i, y, 1, Frame.AIR);
        a.set(i, floor + 2, 0, Frame.log(l.post, Direction.Axis.X));
        f.door(a, i, floor, l.door, false);
        Room r = in.room(low2.grow(-1), floor, floor + 3);
        r.anywhere(k.flowerPot());
        r.anywhere(B("decorated_pot"));
        r.anywhere(k.flowerPot());
        if (k.chance(0.6)) r.anywhere(stair(l.boardStair, Direction.NORTH, false));
        r.rug(B(l.cloth + "_carpet"), 2);
        k.set(left ? low2.x0() : low2.x1(), floor + 1, low2.z0(), B("lantern"));
    }

    // ================================================================================================= doors, small windows

    private void openings() {
        Face front = f.face(low, Direction.NORTH);
        int di = doorX - low.x0();
        if (type == BuildingType.SHOP_HOUSE) shopFront(front, di);
        if (yard != null) {   // the way in is from the yard
            Face y = f.face(low, yard);
            int i = yard == Direction.EAST ? 3 : y.n - 4;
            y.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            f.door(y, i, 0, l.door, false);
            hood(y, i);
            di = -9;
        } else {
            front.set(di, 2, 0, Frame.log(l.post, Direction.Axis.X));
            f.door(front, di, 0, l.door, di > front.n / 2);
        }
        if (!jetty && !balcony && bay == null && !porch && !l.flat && k.chance(0.5)) hood(front, di);
        if (k.garden > 0 && yard == null) {   // the way to the garden, away from the stair
            Face back = f.face(low, Direction.SOUTH);
            int bx = low.w() >= 9 ? doorX <= (low.x0() + low.x1()) / 2 ? low.x0() + 2 : low.x1() - 2 : doorX <= (low.x0() + low.x1()) / 2 ? low.x0() + 1 : low.x1() - 1;
            int i = low.x1() - bx;
            back.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            f.door(back, i, 0, l.door, false);
        }
        for (Box b : new Box[]{low, low2}) {
            if (b == null) continue;
            for (Direction q : Frame.SIDES) {
                if (sh.party(q, b)) continue;
                Face a = f.face(b, q);
                int[] at = Frame.posts(a.n, 3.6);
                for (int j = 1; j < at.length - 1; j++) {
                    int i = at[j];
                    if (nearDoor(a, i) || b == low && q == Direction.NORTH && Math.abs(i - di) < 2 || !sh.open(a, b, lows)[i] || !Kit.full(a.at(i, 1, 0))) continue;
                    if (q == Direction.SOUTH && j % 2 == 0) continue;
                    if (type == BuildingType.SHOP_HOUSE && q == Direction.NORTH) continue;
                    a.set(i, 1, 0, inn() ? l.pane : l.bars);
                }
            }
        }
    }

    private boolean nearDoor(Face a, int i) {
        for (int[] d : k.doors) if (d[1] == 0 && Math.abs(a.px(i, 0) - d[0]) + Math.abs(a.pz(i, 0) - d[2]) < 2) return true;
        return false;
    }

    /** A little tiled roof on brackets over the door. */
    private void hood(Face a, int i) {
        if (!l.flat) for (int j = i - 1; j <= i + 1; j++) a.put(j, 2, 1, top(l.tile.slab().at(a.px(j, 1), 2, a.pz(j, 1))));
    }

    /** Wide counter under a hinged board, open to the street by day. */
    private void shopFront(Face a, int di) {
        for (int i = 1; i < a.n - 1; i++) {
            if (Math.abs(i - di) < 2) continue;
            a.set(i, 0, 0, l.board);
            a.set(i, 1, 0, Frame.AIR);
            a.set(i, 0, 1, Frame.AIR);
            a.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            a.set(i, 1, 0, B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM));
        }
    }

    // ================================================================================================= inside

    private int[] stairFoot, stairHead, stairTop;

    private void inside() {
        Box in = low.grow(-1);
        // ---- the stair: along the back wall in wide houses, along the side wall in narrow ones
        boolean toRight = yard != null ? yard == Direction.WEST : doorX <= (in.x0() + in.x1()) / 2;
        boolean wide = in.w() >= 7;
        int sx, sz;
        Direction dir;
        if (wide) {
            dir = toRight ? Direction.EAST : Direction.WEST;
            sx = toRight ? in.x1() - 4 : in.x0() + 4;
            sz = in.z1();
        } else {
            dir = Direction.SOUTH;
            sx = toRight ? in.x1() : in.x0();
            sz = in.z1() - 4;
        }
        int dx = dir.getStepX(), dz = dir.getStepZ();
        int rx = wide ? 0 : toRight ? -1 : 1, rz = wide ? -1 : 0;   // towards the room
        f.flight(sx, 0, sz, dir, 4, l.boardStair, null);
        stairFoot = new int[]{sx - dx, sz - dz};
        stairHead = new int[]{sx + 3 * dx + rx, sz + 3 * dz + rz};
        stairTop = new int[]{sx + 3 * dx, sz + 3 * dz};
        for (int j = 2; j <= 3; j++) k.set(sx + dx * j, 0, sz + dz * j, facing(B("barrel"), Direction.UP));
        k.set(sx + dx * 3, 1, sz + dz * 3, facing(B("barrel"), Direction.UP));
        for (int j = 0; j < 3; j++) k.set(sx + dx * j + rx, floor, sz + dz * j + rz, l.fence);
        k.set(sx, floor, sz, l.fence);
        // ---- way through between the two parts
        if (low2 != null) {
            int wx = left ? low.x0() : low.x1(), wz = low2.z0() + 2;
            Face w = f.new Face(wx, wz, 1, left ? Direction.WEST : Direction.EAST);
            f.door(w, 0, 0, l.door, false);
            w.set(0, 2, 0, Frame.log(l.post, Direction.Axis.X));
            if (up2 != null) f.door(w, 0, floor, l.door, false);
        }
        groundRooms(in, toRight);
        livingRooms(up.grow(-1), toRight);
        if (up2 != null) want -= this.in.chamber(this.in.room(up2.grow(-1), floor, beam), want);
        if (want > 0 && lastHall != null) want -= lastHall.beds(want);
        if (want > 0) want -= groundRoom.beds(want);
    }

    private int want;

    private Room lastHall, groundRoom;

    private void groundRooms(Box in, boolean toRight) {
        want = type.beds(k.s.variant());
        Room g = groundRoom = this.in.room(in, 0, ground, stairFoot);
        if (type == BuildingType.SHOP_HOUSE) shop(g);
        else if (inn()) this.in.taproom(g);
        else if (type == BuildingType.WATERMILL) mill(g);
        else {
            if (in.w() >= 7) this.in.byre(g, toRight ? in.x1() : in.x0(), in.z0(), k.chance(0.5) ? new String[]{"cow", "cow", "sheep"} : new String[0]);
            if (type == BuildingType.FARMHOUSE) {
                int[] c = g.wallSpot(Direction.SOUTH);
                if (c == null) c = g.wallSpot(Direction.EAST);
                if (c != null) g.job(c[0], c[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer");
            }
            if (in.w() < 5 && want > 1) want -= g.beds(1);
            this.in.stores(g);
        }
        if (low2 != null) this.in.kitchen(this.in.room(low2.grow(-1), 0, ground));
    }

    private boolean inn() { return type == BuildingType.TAVERN || type == BuildingType.INN; }

    private void mill(Room g) {
        int[] c = g.wallSpot(Direction.SOUTH);
        if (c != null) g.job(c[0], c[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer");
        g.anywhere(B("hay_block"));
        g.anywhere(Inside.barrel());
        g.anywhere(Inside.barrel());
        in.lamps(g);
    }

    private void shop(Room g) {
        String[][] trades = {{"cartography_table", "cartographer"}, {"loom", "shepherd"}, {"cauldron", "leatherworker"}, {"fletching_table", "fletcher"}, {"smoker", "butcher"}, {"lectern", "librarian"}};
        String[] t = trades[k.r.nextInt(trades.length)];
        int[] c = g.wallSpot(Direction.SOUTH);
        if (c == null) c = g.wallSpot(Direction.EAST);
        if (c != null) g.job(c[0], c[1], facing(B(t[0]), Direction.NORTH), t[1]);
        g.anywhere(Inside.barrel());
        g.anywhere(B("bookshelf"));
        g.anywhere(B("chest"));
        g.anywhere(Inside.barrel());
        in.lamps(g);
    }

    private void livingRooms(Box in, boolean toRight) {
        Box hall = in, sleep = null;
        if (bay != null) for (int x = bay.x0() + 1; x < bay.x1(); x++) k.set(x, ground, low.z0(), l.floorUp.at(x, ground, low.z0()));
        boolean wide = in.w() >= 7;
        if (up2 == null && in.w() >= 9) {
            int px = toRight ? in.x0() + 3 + (in.w() > 11 ? 1 : 0) : in.x1() - 3 - (in.w() > 11 ? 1 : 0);
            if (bay != null && px >= bay.x0() && px <= bay.x1()) px = toRight ? bay.x0() : bay.x1();
            if (px == balconyDoor) px += toRight ? -1 : 1;
            this.in.partition(in, true, px, in.z1() - 2, floor, beam);
            sleep = toRight ? new Box(in.x0(), in.z0(), px - 1, in.z1()) : new Box(px + 1, in.z0(), in.x1(), in.z1());
            hall = toRight ? new Box(px + 1, in.z0(), in.x1(), in.z1()) : new Box(in.x0(), in.z0(), px - 1, in.z1());
        }
        Room h = this.in.room(hall, floor, beam, stairHead, stairTop);
        Direction hw = toRight ? Direction.EAST : Direction.WEST;
        int cx = toRight ? hall.x1() : hall.x0(), cz = hall.z0() + (wide ? hall.d() / 2 - 1 : 2);
        if (terrace && left == !toRight) { cz = hall.z0() + 3; }
        this.in.hearth(h, cx, cz, hw, beam);
        if (bay != null) for (int x = bay.x0() + 1; x < bay.x1(); x++) k.set(x, floor, low.z0(), stair(l.boardStair, Direction.NORTH, false));
        if (sleep != null) want -= this.in.chamber(this.in.room(sleep, floor, beam, stairHead, stairTop), want);
        if (up2 == null && want > 0) want -= h.beds(want);
        this.in.hall(h, bay == null && !balcony);
        lastHall = h;
    }

    // ================================================================================================= outside

    private void outside() {
        // things by the wall: a bench by the door, a barrel, firewood
        Face a = f.face(low, Direction.NORTH);
        int di = doorX - low.x0();
        if (yard != null) return;
        if (inn() || type == BuildingType.SHOP_HOUSE) sh.sign(a, di > a.n / 2 ? di - 2 : di + 2, 2);
        int bench = di > a.n / 2 ? di - 3 : di + 3;
        if (bench > 0 && bench < a.n - 1 && k.chance(0.7)) a.put(bench, 0, 1, stair(l.boardStair, Direction.SOUTH, false));
        if (k.chance(0.6)) a.put(di > a.n / 2 ? di + 1 : di - 1, 0, 1, k.flowerPot());
    }

    /** The outside stair in the angle of the L: stone steps to a landing before the door of the living floor. */
    private void porchStair() {
        int z = low2.z0() - 1, end = left ? low.x0() - 1 : low.x1() + 1;   // landing beside the main part
        Direction up = left ? Direction.EAST : Direction.WEST;
        int sx = end - up.getStepX() * 4;
        for (int j = 0; j < 4; j++) {
            int x = sx + up.getStepX() * j;
            for (int q = 0; q < 2; q++) {
                k.set(x, j, z - q, stair(l.stoneStair, up, false));
                for (int y = 0; y < j; y++) k.set(x, y, z - q, l.stone.at(x, y, z - q));
            }
            if (j > 0) k.set(x, j + 1, z - 1, l.fence);
        }
        for (int q = 0; q < 2; q++) {
            for (int y = 0; y < 4; y++) k.set(end, y, z - q, y == 3 ? l.quoin.at(end, y, z - q) : l.stone.at(end, y, z - q));
        }
        k.set(end, 4, z - 1, l.fence);
        for (int y = 5; y < beam; y++) k.set(end, y, z - 1, l.fence);
        Face w = f.new Face(left ? low.x0() : low.x1(), z, 1, left ? Direction.WEST : Direction.EAST);
        for (int y = floor; y < floor + 2; y++) for (int o = 1; o <= 1; o++) k.set(end, y, z, Frame.AIR);
        f.door(w, 0, floor, l.door, false);
        w.set(0, floor + 2, 0, l.post);
        k.c.doorAt(sx - up.getStepX(), z, BuildingCatalogue.DOOR_FRONT);
        // keep the way in free inside
    }
}
