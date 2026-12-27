package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/** The small buildings of yard and garden: hen houses, sheds, dovecotes, cellars and granaries, each in several forms that differ from region to region. */
final class Small {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d;
    private final Wall wall, low;
    private final boolean dry, right;

    private Small(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.w = k.w;
        this.d = k.d;
        Wall q = Barn.wall(k, l);
        this.wall = q == Wall.LOGS ? Wall.BOARDS : q;
        this.low = l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE;
        this.dry = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA;
        this.right = k.roll(371) < 0.5;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Small b = new Small(new Shell(new Kit(s, c)));
        switch (s.type()) {
            case COOP -> b.coop();
            case DOVECOTE -> b.dovecote();
            case ROOT_CELLAR -> b.cellar();
            case GRANARY -> b.granary();
            default -> b.shed();
        }
        b.k.flush();
    }

    /** Picks a form by weights in pairs {@code name, weight}. */
    private String pick(int choice, Object... of) { return Barn.pick(k, choice, of); }

    private double at(double weight, int wide, int deep) { return w >= wide && d >= deep ? weight : 0; }

    private static BlockState hay(Direction.Axis a) { return B("hay_block").trySetValue(BlockStateProperties.AXIS, a); }

    private boolean timber(Wall q) { return Mass.timber(q); }

    /** A roof over a box whose walls end in row {@code y - 1}: flat, hipped, gabled, or one slope towards {@code down}. */
    private void roof(Box b, int y, boolean alongX, int ends, Direction down) {
        if (l.flat) {   // beams and clay, a low rim, the corners raised
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
                boolean cx = x == b.x0() || x == b.x1(), cz = z == b.z0() || z == b.z1();
                k.set(x, y, z, cx || cz ? l.infill.at(x, y, z) : l.board);
                if (cx && cz) k.set(x, y + 1, z, bottom(l.infillSlab));
                k.roofBottom.max(x, z, 2 * y);
                k.roofTop.max(x, z, 2 * y + 2);
            }
            return;
        }
        if (down != null) {
            f.roofs(l.tile, new Roof(Math.max(0, b.x0() - 1), Math.max(0, b.z0() - 1), Math.min(w - 1, b.x1() + 1), Math.min(d - 1, b.z1() + 1), y - (b.z0() > 0 ? 1 : 0), 1, 0).slope(down, 1));
        } else sh.cover(y, false, new Shell.Part(b, alongX, ends, 1, 1));
        f.upToRoof(b, y, timber(wall) || wall == Wall.STONE ? l.boards : l.infill, timber(wall) || wall == Wall.STONE ? l.boardSlab : l.infillSlab);
    }

    private void walls(Box b, int y0, int y1, Paint p, BlockState corner) {
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) for (int y = y0; y <= y1; y++) if (corner != null && (i == 0 || i == a.n - 1)) a.set(i, y, 0, corner); else a.paint(i, y, p);
        }
    }

    private Paint boards() { return timber(wall) ? l.boards : l.single == Wall.LIME || l.single == Wall.MUD ? l.infill : l.boards; }

    /** A lantern under a roof, on a rod where the roof is higher. */
    private void lamp(int x, int y, int z) {
        if (!k.free(x, y, z)) return;
        k.set(x, y, z, hanging(B("lantern")));
        for (int q = y + 1; q < y + 5 && k.free(x, q, z); q++) k.set(x, q, z, l.fence);
    }

    /** A round wall and its roof; returns the first row of cells that lies in the circle. */
    private int round(double cx, double cz, double r, int high, Paint foot, Paint wall, boolean dome, Cover cover, double pitch) {
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double q = Math.hypot(x - cx, z - cz);
            if (q > r) continue;
            k.set(x, -1, z, q > r - 1.05 ? l.p.rubble() : B(k.h(x, 1, z) < 0.6 ? "packed_mud" : "coarse_dirt"));
            for (int y = 0; y < high; y++) k.set(x, y, z, q <= r - 1.05 ? Frame.AIR : (y == 0 ? foot : wall).at(x, y, z));
        }
        if (dome) f.dome(cx, cz, r, high, pitch, cover); else f.cone(cx, cz, r + (r < Math.min(cx, w - 1 - cx) ? 1 : 0.1), high, pitch, cover);
        return (int) Math.ceil(cz - r);
    }

    /** Stone laid as a roof. */
    private Cover stones() { return new Cover(Frame.plain(l.stoneSlab), Frame.plain(l.p.rubbleStairs()), l.stone, top(l.stoneSlab)); }

    // ================================================================================================= hens

    private void coop() {
        yardGround();
        String form = pick(372, "legs", 1.2, "house", at(1.4, 7, 6), "ark", l.flat ? 0 : at(0.9, 6, 6), "round", dry || l.t == Tradition.TROPICS || l.t == Tradition.STEPPE ? 1.6 : 0,
                "wall", l.flat ? 2.5 : 0, "wood", l.t == Tradition.TROPICS || l.t == Tradition.BOREAL || l.t == Tradition.WET_HILLS ? 0.8 : 0.4);
        boolean stone = form.equals("wall");
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) if (x == 0 || x == w - 1 || z == 0 || z == d - 1) { if (stone) { k.set(x, 0, z, l.infill.at(x, 0, z)); if (x % 3 == 0 && z % 3 == 0) k.set(x, 1, z, bottom(l.infillSlab)); } else k.set(x, 0, z, l.fence); }
        int gx = right ? w - 3 : 2;
        if (w < 6) gx = w / 2;
        k.set(gx, 0, 0, facing(l.gate, Direction.NORTH));
        k.doorAt(gx, 0, BuildingCatalogue.DOOR_FRONT);
        switch (form) {
            case "house" -> henHouse();
            case "ark" -> ark();
            case "round" -> wicker();
            case "wall" -> niches();
            case "wood" -> perches();
            default -> legs();
        }
        if (w > 8 && d > 6 && k.roll(373) < 0.5) {   // a small pond
            int px = right ? w - 4 : 2;
            for (int x = px - 1; x <= px + 2; x++) for (int z = 1; z < 5; z++) {
                boolean rim = x == px - 1 || x == px + 2 || z == 1 || z == 4;
                if (z == 1 && x != px) continue;
                if (k.free(x, 0, z)) k.set(x, -1, z, rim ? B(k.h(x, 0, z) < 0.5 ? "mossy_cobblestone" : "coarse_dirt") : B("water"));
            }
        } else k.put(right ? w - 2 : 1, 0, d - 2, Mass.water(2));
        k.animal(gx, 0, 1, "chicken");
        k.animal(gx + (right ? -1 : 1), 0, 2, "chicken");
    }

    private void yardGround() {
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean edge = x == 0 || x == w - 1 || z == 0 || z == d - 1;
            k.set(x, -1, z, edge ? B("dirt") : B(k.h(x, 1, z) < 0.45 ? "coarse_dirt" : dry ? "packed_mud" : "grass_block"));
        }
    }

    /** A box on legs, the birds under it out of the rain; a ladder of slats to the hole. */
    private void legs() {
        int n = w > 8 ? 4 : 3, x0 = right ? 1 : w - 1 - n, z0 = d - 4;
        Box b = new Box(x0, z0, x0 + n - 1, z0 + 2);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean corner = (x == b.x0() || x == b.x1()) && (z == b.z0() || z == b.z1());
            k.set(x, 0, z, corner ? l.fence : Frame.AIR);
            k.set(x, 1, z, b.inside(x, z) ? hay(Direction.Axis.X) : boards().at(x, 1, z));
            k.set(x, 2, z, b.inside(x, z) ? bottom(l.boardSlab) : boards().at(x, 2, z));
        }
        int c = b.x0() + 1;
        k.set(c, 1, z0, l.trap.trySetValue(BlockStateProperties.OPEN, true).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        k.put(c, 0, z0 - 1, stair(l.boardStair, Direction.SOUTH, false));
        roof(b, 3, k.roll(374) < 0.5, Shell.GABLE, k.roll(375) < 0.4 ? Direction.NORTH : null);
    }

    /** A house to walk into, with nests along the back and a perch. */
    private void henHouse() {
        int n = w > 8 ? 6 : 5, x0 = right ? 0 : w - n;
        Box b = new Box(x0, d - 4, x0 + n - 1, d - 1);
        f.floor(b, -1, Frame.plain(B("coarse_dirt")));
        f.hollow(b, 0, 2);
        walls(b, 0, 0, l.stone, null);
        walls(b, 1, 2, boards(), l.post);
        roof(b, 3, true, Shell.GABLE, l.t == Tradition.NORTH_COAST || k.roll(374) < 0.5 ? Direction.NORTH : null);
        Face a = f.face(b, Direction.NORTH);
        f.door(a, a.n - 2, 0, l.door, false);
        a.set(1, 1, 0, l.bars);
        for (int x = b.x0() + 1; x < b.x1(); x++) { k.set(x, 0, b.z1() - 1, hay(Direction.Axis.Z)); }
        k.set(b.x0() + 1, 1, b.z1() - 1, B("lantern"));
    }

    /** A roof standing on the grass. */
    private void ark() {
        int n = 5, x0 = right ? 1 : w - 1 - n;
        Box b = new Box(x0, d - 4, x0 + n - 1, d - 2);
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) for (int y = 0; y < 2; y++) if (y == 0 || x == b.x0() + 2) k.set(x, y, z, z == b.z0() || z == b.z1() ? l.board : hay(Direction.Axis.Y));
        k.set(b.x0() + 2, 0, b.z0(), l.trap.trySetValue(BlockStateProperties.OPEN, true).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        f.roofs(l.turf ? new Cover(Frame.plain(l.boardSlab), Frame.plain(l.boardStair), Frame.plain(l.board), l.boardSlab) : l.tile, new Roof(b.x0(), b.z0(), b.x1(), b.z1(), 0, 2, 0, Direction.WEST, Direction.EAST));
    }

    /** A basket of wattle and clay under a straw hat. */
    private void wicker() {
        int cx = right ? 2 : w - 3, cz = d - 3;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            boolean corner = x != 0 && z != 0, mid = x == 0 && z == 0;
            k.set(cx + x, 0, cz + z, corner ? l.fence : mid ? hay(Direction.Axis.Y) : l.infill.at(cx + x, 0, cz + z));
            k.set(cx + x, 1, cz + z, corner ? l.fence : mid ? bottom(l.boardSlab) : l.infill.at(cx + x, 1, cz + z));
        }
        k.set(cx, 0, cz - 1, l.trap.trySetValue(BlockStateProperties.OPEN, true).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        f.cone(cx, cz, 1.6, 2, 2, l.flat ? new Cover(Frame.plain(B("acacia_slab")), Frame.plain(B("acacia_stairs")), Frame.plain(B("acacia_planks")), B("acacia_slab")) : l.tile);
    }

    /** Nests in the clay of a wall under a flat roof on poles. */
    private void niches() {
        for (int x = 1; x < w - 1; x++) {
            k.set(x, 0, d - 1, l.infill.at(x, 0, d - 1));
            k.set(x, 1, d - 1, l.infill.at(x, 1, d - 1));
            k.set(x, 0, d - 2, x % 2 == 1 ? hay(Direction.Axis.Z) : l.infill.at(x, 0, d - 2));
            k.set(x, 1, d - 2, x % 2 == 1 ? Frame.AIR : l.infill.at(x, 1, d - 2));
            for (int z = d - 3; z < d; z++) k.set(x, 2, z, bottom(l.boardSlab));
            if (x == 1 || x == w - 2 || w > 7 && x == w / 2) for (int y = 0; y < 2; y++) k.set(x, y, d - 3, l.fence);
        }
        for (int x : new int[]{0, w - 1}) k.set(x, 1, d - 1, l.infill.at(x, 1, d - 1));
    }

    /** Nesting boxes under a little roof on posts. */
    private void perches() {
        int n = Math.min(5, w - 2), x0 = right ? 1 : w - 1 - n, z = d - 2;
        for (int j = 0; j < n; j++) {
            boolean post = j == 0 || j == n - 1;
            for (int y = 0; y < 3; y++) k.set(x0 + j, y, z, post ? l.fence : y == 0 ? l.fence : y == 1 ? j % 2 == 1 ? Inside.barrel() : hay(Direction.Axis.Z) : Frame.AIR);
            if (post) for (int y = 0; y < 3; y++) k.set(x0 + j, y, z - 1, l.fence);
        }
        if (l.flat || l.turf) for (int j = 0; j < n; j++) for (int q = 0; q < 3; q++) k.set(x0 + j, 3, z + 1 - q, bottom(l.boardSlab));
        else f.roofs(l.tile, new Roof(Math.max(0, x0 - 1), z - 2, Math.min(w - 1, x0 + n), d - 1, 3, 1, 0, Direction.NORTH, Direction.SOUTH));
    }

    // ================================================================================================= sheds

    private void shed() {
        double stone = l.t == Tradition.HIGHLAND || l.t == Tradition.COAST || l.t == Tradition.NORTH_COAST ? 1.3 : l.t == Tradition.INLAND || l.t == Tradition.DESERT ? 0.8 : 0.2;
        switch (pick(380, "pent", 1.2, "gable", l.flat ? 0 : 1.4, "wood", 0.8, "two", at(1.4, 8, 6), "round", l.t == Tradition.SAVANNA || l.t == Tradition.TROPICS ? 2.5 : 0, "dome", stone, "hut", l.flat ? 0 : at(stone, 5, 7))) {
            case "gable" -> closed(false, null);
            case "wood" -> woodshed();
            case "two" -> two();
            case "round" -> hut(false);
            case "dome" -> hut(true);
            case "hut" -> stoneHut();
            default -> closed(true, k.roll(381) < 0.7 ? Direction.NORTH : right ? Direction.EAST : Direction.WEST);
        }
    }

    private void tools(Room r) {
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        r.anywhere(B("crafting_table"));
        lamp(r.x0 + r.nx / 2, 2, r.z0 + r.nz / 2);
    }

    private Box box() { return new Box(w > 5 ? 1 : 0, 1, w > 5 ? w - 2 : w - 1, d > 5 ? d - 2 : d - 1); }

    /** One closed room of boards, stone or clay. */
    private void closed(boolean alongX, Direction down) {
        Box b = box();
        int high = 3;
        f.floor(b, -1, Frame.plain(B("coarse_dirt")));
        f.hollow(b, 0, high - 1);
        sh.storey(b, List.of(b), 0, high - 1, wall, false);
        if (timber(wall)) walls(b, 0, 0, l.plinth, null);
        roof(b, high, alongX, sh.ends(), down);
        if (l.flat) f.hollow(b, 0, high - 1);
        Face a = f.face(b, Direction.NORTH);
        sh.door(a, right ? a.n - 2 : 1, false);
        if (a.n > 5) a.set(right ? 2 : a.n - 3, 1, 0, l.bars);
        tools(in.room(b.grow(-1), 0, 3));
        if (b.x1() < w - 1) for (int z = b.z0() + 1; z < b.z1(); z++) for (int y = 0; y < 2; y++) if (k.h(z, y, 3) < 0.8 - y * 0.3) k.put(right ? 0 : w - 1, y, z, split());
    }

    private BlockState split() { return Frame.log(B(l.p.wood().equals("bamboo") ? "oak_log" : l.p.wood() + "_log"), Direction.Axis.X); }

    /** Split wood drying under a roof on posts. */
    private void woodshed() {
        Box b = box();
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.5 ? "coarse_dirt" : "gravel"));
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            int[] p = Frame.posts(a.n, 3);
            for (int i = 0; i < a.n; i++) for (int y = 0; y < 3; y++) if (Frame.has(p, i)) a.set(i, y, 0, y == 0 ? l.p.dressed() : l.post); else if (q != Direction.NORTH && y == 2) a.set(i, y, 0, l.fence);
        }
        roof(b, 3, true, Shell.GABLE, l.flat || k.roll(381) < 0.6 ? Direction.NORTH : null);
        BlockState wood = Frame.log(B(l.p.wood().equals("bamboo") ? "oak_log" : l.p.wood() + "_log"), Direction.Axis.Z);
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 2; z <= b.z1(); z++) {
            int n = z == b.z1() ? 2 : k.h(x, 4, z) < 0.6 ? 1 : 2;
            for (int y = 0; y < n; y++) k.set(x, y, z, wood);
        }
        // the block and the axe's place
        k.put(b.x0() + 1, 0, b.z0(), Frame.log(B("stripped_" + (l.p.wood().equals("bamboo") ? "oak" : l.p.wood()) + "_log"), Direction.Axis.Y));
        lamp(b.x1() - 1, 2, b.z0() + 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A closed room and an open bay under one roof. */
    private void two() {
        Box b = box();
        int cut = b.x0() + (right ? 3 : b.w() - 4);
        Box room = right ? new Box(b.x0(), b.z0(), cut, b.z1()) : new Box(cut, b.z0(), b.x1(), b.z1());
        f.floor(b, -1, Frame.plain(B("coarse_dirt")));
        f.hollow(b, 0, 2);
        sh.storey(room, List.of(room), 0, 2, wall, false);
        if (timber(wall)) walls(room, 0, 0, l.plinth, null);
        for (int x = b.x0(); x <= b.x1(); x++) for (int y = 0; y < 3; y++) if (!room.in(x, b.z1())) k.set(x, y, b.z1(), x == b.x0() || x == b.x1() ? l.post : y == 0 ? l.plinth.at(x, y, b.z1()) : l.board);
        int ox = right ? b.x1() : b.x0();
        for (int y = 0; y < 3; y++) k.set(ox, y, b.z0(), y == 0 ? l.p.dressed() : l.post);
        for (int z = b.z0() + 1; z < b.z1(); z++) k.set(ox, 2, z, l.fence);
        roof(b, 3, true, Shell.GABLE, l.flat || k.roll(381) < 0.5 ? Direction.NORTH : null);
        Face a = f.face(room, Direction.NORTH);
        sh.door(a, a.n / 2, false);
        tools(in.room(room.grow(-1), 0, 3));
        for (int x = Math.min(ox, cut) + 1; x < Math.max(ox, cut); x++) for (int y = 0; y < 2; y++) if (y == 0 || k.h(x, y, 1) < 0.6) k.set(x, y, b.z1() - 1, split());
        lamp((ox + cut) / 2, 2, b.z0() + 1);
    }

    /** A round hut: clay under a straw hat, or stones laid without mortar into a dome. */
    private void hut(boolean dome) {
        double r = Math.min(w, d) / 2.0 - (Math.min(w, d) > 5 ? 0.6 : 0.2), cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        int z0 = round(cx, cz, r, 3, dome ? l.stone : l.foot, dome ? l.stone : l.infill, dome, dome ? stones() : l.tile, dome ? r < 2.6 ? 0.7 : 0.9 : 2), c = (int) cx;
        door(c, z0);
        Room q = in.room(new Box(c - 1, (int) Math.ceil(cz - 1), (int) Math.floor(cx + 1), (int) Math.floor(cz + 1)), 0, 3);
        if (z0 + 1 < q.z0) k.set(c, 0, z0 + 1, Frame.AIR);
        q.keep(c, q.z0);
        q.anywhere(Inside.barrel());
        q.anywhere(B("chest"));
        if (r > 2.6) q.anywhere(B("crafting_table"));
        lamp(c, 2, (int) cz);
    }

    /** A door between two jambs in the curve of a round wall. */
    private void door(int c, int z0) {
        Face a = f.new Face(c - 1, z0, 3, Direction.NORTH);
        for (int i = 0; i < 3; i += 2) for (int y = 0; y < 3; y++) a.paint(i, y, l.quoin);
        a.set(1, 2, 0, l.quoin.at(c, 2, z0));
        f.door(a, 1, 0, l.door, false);
        for (int z = z0 - 1; z >= 0; z--) k.set(c, -1, z, l.p.rubble());
    }

    /** A hut of stone under a stone roof, the door in the gable. */
    private void stoneHut() {
        Box b = box();
        f.floor(b, -1, Frame.plain(l.p.rubble()));
        f.hollow(b, 0, 2);
        walls(b, 0, 2, l.stone, null);
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int y = 0; y < 3; y++) { a.paint(0, y, l.quoin); a.paint(a.n - 1, y, l.quoin); } }
        f.roofs(l.turf ? l.tile : stones(), new Roof(b.x0(), 0, b.x1(), d - 1, 2 + (b.x0() > 0 ? 1 : 1), 2, 0, Direction.WEST, Direction.EAST));
        f.upToRoof(b, 3, l.stone, l.stoneSlab);
        Face a = f.face(b, Direction.NORTH);
        a.paint(a.n / 2, 2, l.quoin);
        sh.door(a, a.n / 2, false);
        tools(in.room(b.grow(-1), 0, 3));
    }

    // ================================================================================================= dovecotes

    private void dovecote() {
        switch (pick(384, "post", w < 6 ? 2.2 : 0, "square", l.flat ? 0.3 : 1.2, "legs", at(1.2, 7, 7), "round", at(l.t == Tradition.STEPPE || l.t == Tradition.HIGHLAND || l.t == Tradition.NORTH_COAST ? 2 : 1, 7, 7),
                "mud", dry ? 3 : 0, "lattice", at(l.t == Tradition.COAST ? 3 : l.t == Tradition.INLAND ? 1.2 : 0.3, 7, 7))) {
            case "post" -> dovePost();
            case "legs" -> doveLegs();
            case "round" -> doveRound();
            case "mud" -> doveMud();
            case "lattice" -> doveLattice();
            default -> doveSquare(w > 6 ? 5 : 4);
        }
    }

    /** A hole with its ledge. */
    private BlockState ledge() { return l.trap.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, false); }

    private void grain(int x, int z) { k.put(x, 0, z, Inside.barrel()); }

    /** A painted box on one stout post. */
    private void dovePost() {
        int c = w / 2, h = 3 + (int) (k.roll(385) * 2);
        k.set(c, -1, c, l.p.rubble());
        for (int y = 0; y < h; y++) k.set(c, y, c, y == 0 ? l.p.dressed() : l.post);
        for (int s = 0; s < 4; s++) { Direction q = Frame.SIDES[s]; k.set(c + q.getStepX(), h - 1, c + q.getStepZ(), stair(l.boardStair, q.getOpposite(), true)); }
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = h; y < h + 2; y++) {
            boolean corner = x != 0 && z != 0;
            k.set(c + x, y, c + z, x == 0 && z == 0 ? l.board : corner ? l.post : l.boards.at(c + x, y, c + z));
        }
        for (Direction q : Frame.SIDES) { Face a = f.face(new Box(c - 1, c - 1, c + 1, c + 1), q); a.set(1, h + (q.getAxis() == Direction.Axis.X ? 1 : 0), 0, ledge()); }
        f.roofs(l.flat || l.turf ? new Cover(Frame.plain(l.boardSlab), Frame.plain(l.boardStair), Frame.plain(l.board), l.boardSlab) : l.tile, new Roof(c - 2, c - 2, c + 2, c + 2, h + 2, 1, 0, Frame.SIDES));
        if (w > 3) { grain(0, w - 1); k.put(w - 1, 0, w - 1, l.fence); k.put(w - 1, 1, w - 1, B("lantern")); }
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A tower of stone with a boarded head. */
    private void doveSquare(int high) {
        Box b = new Box(1, 1, w - 2, d - 2);
        f.hollow(b, 0, high - 2);
        f.floor(b, -1, Frame.plain(l.p.rubble()));
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) for (int y = 0; y < high + 3; y++) {
                boolean corner = i == 0 || i == a.n - 1;
                if (y < high - 1) a.paint(i, y, corner ? l.quoin : low == Wall.STONE ? l.stone : l.infill);
                else if (y == high - 1) a.set(i, y, 0, Frame.log(l.post, Direction.Axis.X));
                else if (corner) a.set(i, y, 0, l.post);
                else a.set(i, y, 0, y == high && i % 2 == 1 || y == high + 1 && i % 2 == 0 ? ledge() : l.boards.at(i, y, 0));
            }
            if (q == Direction.NORTH) f.door(a, a.n / 2, 0, l.door, false);
        }
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) for (int y = high - 1; y < high + 3; y++) k.set(x, y, z, y > high - 1 && (x + y & 1) == 0 ? hay(Direction.Axis.Y) : l.board);
        k.set(w / 2, high - 2, d / 2, hanging(B("lantern")));
        if (w > 5) { Room r = in.room(b.grow(-1), 0, high - 1); r.anywhere(Inside.barrel()); r.anywhere(hay(Direction.Axis.Y)); }
        if (l.flat) sh.flat(b, List.of(), high + 3, false);
        else { sh.cover(high + 3, false, new Shell.Part(b, true, k.roll(386) < 0.6 ? Shell.HIP : Shell.GABLE, 1, 1)); f.upToRoof(b, high + 3, l.boards, l.boardSlab); }
        attic(b, high + 3);
    }

    /** Nothing stands in the space under a roof. */
    private void attic(Box b, int y) { for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) k.put(x, y, z, bottom(l.boardSlab)); }

    /** A boarded box on four posts, tall enough for a man to walk under. */
    private void doveLegs() {
        Box b = new Box(w > 7 ? 2 : 1, d > 7 ? 2 : 1, w > 7 ? w - 3 : w - 2, d > 7 ? d - 3 : d - 2);
        int y0 = 3;
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean corner = (x == b.x0() || x == b.x1()) && (z == b.z0() || z == b.z1());
            if (corner) for (int y = 0; y < y0 + 3; y++) k.set(x, y, z, y == 0 ? l.p.dressed() : l.post);
            else for (int y = y0; y < y0 + 3; y++) k.set(x, y, z, y == y0 && !b.inside(x, z) ? Frame.log(l.post, z == b.z0() || z == b.z1() ? Direction.Axis.X : Direction.Axis.Z) : l.boards.at(x, y, z));
        }
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 1; i < a.n - 1; i++) a.set(i, y0 + 1 + (i & 1), 0, ledge()); for (int i = 1; i < a.n - 1; i += Math.max(1, a.n - 3)) a.set(i, y0 - 1, 0, i == 1 || i == a.n - 2 ? l.fence : Frame.AIR); }
        roof(b, y0 + 3, true, Shell.HIP, null);
        attic(b, y0 + 3);
        k.set(w / 2, y0 - 1, d / 2, hanging(B("lantern")));
        grain(b.x1() - 1, b.z1());
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A round tower with rings of holes under a cone. */
    private void doveRound() {
        double r = Math.min(w, d) / 2.0 - 0.8, c0 = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        int high = 6 + (int) (k.roll(385) * 2) + (w > 7 ? 1 : 0), c = (int) c0;
        int z0 = round(c0, cz, r, high, low == Wall.STONE ? l.stone : l.foot, low == Wall.STONE ? l.stone : l.infill, false, l.flat ? stones() : l.tile, l.pitch == 1 ? 1.4 : 2);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double q = Math.hypot(x - c0, z - cz);
            if (q > r) continue;
            if (q <= r - 1.05) { for (int y = 3; y < high; y++) k.set(x, y, z, y == 3 || (x + y + z) % 3 > 0 ? l.board : hay(Direction.Axis.Y)); k.put(x, high, z, bottom(l.boardSlab)); }
            else if (Math.abs(x - c0) < 1.1 && x == c || Math.abs(z - cz) < 1.1 && z == (int) cz) {
                Direction out = Math.abs(z - cz) > Math.abs(x - c0) ? z < cz ? Direction.NORTH : Direction.SOUTH : x < c0 ? Direction.WEST : Direction.EAST;
                for (int y = 4; y < high - 1; y += 2) k.set(x, y, z, ledge().trySetValue(BlockStateProperties.HORIZONTAL_FACING, out));
            }
        }
        door(c, z0);
        if (z0 + 1 < cz - 1) k.set(c, 0, z0 + 1, Frame.AIR);
        k.set(c, 2, (int) cz, hanging(B("lantern")));
        grain(c + 1, (int) cz + 1);
    }

    /** A tapering tower of clay stuck with perches. */
    private void doveMud() {
        int c = w / 2, r0 = w < 6 ? 2 : 3, step = 3 + (int) (k.roll(385) * 2), high = step * r0 + 1 + (int) (k.roll(388) * 2);
        boolean round = k.roll(386) < 0.6 || w < 6, pegs = k.roll(389) < 0.6;
        for (int y = 0; y < high; y++) {
            int r = Math.max(1, r0 - y / step);
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                if (round && r > 1 && Math.abs(x) == r && Math.abs(z) == r) continue;
                k.set(c + x, y, c + z, (y == 0 ? l.foot : l.infill).at(c + x, y, c + z));
            }
            if (y > 2 && y < high - 1) for (Direction q : Frame.SIDES) {
                Face a = f.face(new Box(c - r, c - r, c + r, c + r), q);
                for (int i = 1; i < a.n - 1; i++) if ((i + y & 1) == 0) { if (y % 2 == 1 || !pegs) a.set(i, y, 0, ledge()); else a.put(i, y, 1, l.fence); }
            }
        }
        for (int x = -1; x <= 1; x += 2) for (int z = -1; z <= 1; z += 2) k.set(c + x, high, c + z, bottom(l.infillSlab));
        k.set(c, high, c, l.infill.at(c, high, c));
        k.set(c, high + 1, c, bottom(l.infillSlab));
        grain(w - 1, w - 1);
        if (k.free(0, 0, w - 1)) { k.put(0, 0, w - 1, l.fence); k.put(0, 1, w - 1, B("lantern")); }
        if (k.free(c, 0, 0)) k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT); else if (k.free(0, 0, 0)) k.doorAt(0, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A house of two storeys: a store below, and above a front worked into patterns of holes. */
    private void doveLattice() {
        Box b = new Box(1, 1, w - 2, d - 2);
        int high = 3, top = 7;
        f.floor(b, -1, Frame.plain(l.p.rubble()));
        f.hollow(b, 0, high - 1);
        walls(b, 0, high - 1, low == Wall.STONE ? l.stone : l.infill, null);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) for (int y = 3; y < top; y++) k.set(x, y, z, b.inside(x, z) ? l.board : (low == Wall.STONE ? l.stone : l.infill).at(x, y, z));
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) a.set(i, 3, 0, l.p.dressed());
            for (int i = 1; i < a.n - 1; i++) for (int y = 4; y < top; y++) {
                int o = Math.abs(2 * i - a.n + 1) / 2;
                boolean hole = k.roll(387) < 0.5 ? (i + y & 1) == 0 : o + (y - 4) == 1 || o == 0 && y == 5;
                if (hole && q != Direction.SOUTH) a.set(i, y, 0, ledge());
            }
            for (int y = 0; y < top; y++) { a.paint(0, y, l.quoin); a.paint(a.n - 1, y, l.quoin); }
        }
        if (l.flat || k.roll(386) < 0.5) {
            for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.set(i, top, 0, i == 0 || i == a.n - 1 ? l.quoin.at(i, top, 0) : bottom(l.stoneSlab)); }
            for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) k.set(x, top, z, bottom(l.stoneSlab));
            for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), b.z1()}) k.set(x, top + 1, z, l.stoneWall);
        } else { sh.cover(top, false, new Shell.Part(b, true, sh.ends(), 1, 1)); f.upToRoof(b, top, low == Wall.STONE ? l.stone : l.infill, low == Wall.STONE ? l.stoneSlab : l.infillSlab); attic(b, top); }
        Face a = f.face(b, Direction.NORTH);
        sh.door(a, a.n / 2, false);
        Room r = in.room(b.grow(-1), 0, 3);
        r.anywhere(Inside.barrel());
        r.anywhere(hay(Direction.Axis.Y));
        r.anywhere(B("chest"));
        r.lamp();
    }

    // ================================================================================================= cellars

    private void cellar() {
        switch (pick(390, "mound", 1.6, "vault", l.t == Tradition.COAST || l.t == Tradition.INLAND || l.t == Tradition.DESERT ? 1.6 : 0.6, "house", l.flat ? 0 : 1.6, "ice", at(l.t == Tradition.HIGHLAND || l.t == Tradition.INLAND ? 1.5 : 0.7, 7, 7))) {
            case "vault" -> vault();
            case "house" -> cellarHouse();
            case "ice" -> iceHouse();
            default -> mound();
        }
    }

    /** Living ground on a vault: green on every side where it rains. */
    private BlockState turf(int x, int y, int z) {
        if (l.t == Tradition.DESERT) return l.infill.at(x, y, z);
        if (l.t == Tradition.SAVANNA) return B(k.h(x, y, z) < 0.6 ? "coarse_dirt" : "packed_mud");
        return B(k.h(x, y, z) < 0.75 ? "moss_block" : "grass_block");
    }

    private void herbs(int x, int y, int z) {
        double q = k.h(x, 40, z);
        if (dry || q > 0.4) return;
        k.put(x, y, z, B(q < 0.25 ? "short_grass" : q < 0.34 ? "fern" : l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST ? "oxeye_daisy" : "dandelion"));
    }

    private void goods(Room r) {
        r.anywhere(Inside.barrel());
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        r.anywhere(B("decorated_pot"));
    }

    /** The front of a cellar: dressed stone, plaster or logs, its door in the middle under a lintel; it falls to both sides. */
    private void front(int half, int high) {
        int c = w / 2;
        double q = k.roll(391);
        boolean logs = (l.t == Tradition.BOREAL || l.t == Tradition.HIGHLAND) && q < 0.5, white = l.single == Wall.LIME || l.t == Tradition.STEPPE || l.t == Tradition.COAST && q < 0.4;
        Face a = f.new Face(0, 0, w, Direction.NORTH);
        for (int i = 0; i < w; i++) {
            int s = Math.abs(i - c), h = s <= half ? high : Math.max(0, high - (s - half) * (high > 3 ? 2 : 1));
            for (int y = 0; y < h; y++) {
                if (s == 1 && y < 3 || s == 0 && y == 2) a.paint(i, y, l.quoin);
                else if (logs && y > 0) a.set(i, y, 0, Frame.log(l.log, Direction.Axis.X));
                else a.paint(i, y, white && y > 0 ? l.infill : l.stone);
            }
            if (h > 0) a.set(i, h, 0, bottom(logs ? l.boardSlab : white ? l.infillSlab : l.stoneSlab));
        }
        if (q > 0.6 && high > 3) a.set(c, 3, 0, l.bars);
        f.door(a, c, 0, l.door, false);
    }

    /** Turf heaped over a vault, the front a wall with a door. */
    private void mound() {
        int c = w / 2, high = w > 6 ? 4 : 3;
        Box b = new Box(1, 1, w - 2, d - 2);
        for (int x = 0; x < w; x++) for (int z = 1; z < d; z++) {
            boolean room = b.in(x, z);
            int e = Math.min(Math.min(x, w - 1 - x), d - 1 - z), h = room ? Math.min(high, 3 + (e > 1 ? 1 : 0)) : k.h(x, 6, z) < 0.35 || z == 1 ? 3 : 2;
            k.set(x, -1, z, l.p.rubble());
            for (int y = 0; y < h; y++) k.set(x, y, z, room && y < 2 ? Frame.AIR : room && y == 2 ? l.p.rubble() : y == 0 || y < h - 1 && k.h(x, y, z) < 0.5 ? l.stone.at(x, y, z) : turf(x, y, z));
            if (h > (room ? 2 : 0) && (h > 3 || !room)) herbs(x, h, z);
            if (room && h == 3) k.set(x, 3, z, k.h(x, 7, z) < 0.5 && !dry ? B("moss_carpet") : Frame.AIR);
        }
        front(high > 3 ? 1 : c, high);
        Room r = in.room(b, 0, 2);
        r.keep(c, 1);
        goods(r);
        r.lamp(c, d - 3);
        for (int z = 2; z < d - 1; z += 4) if (r.fits(1, z)) { r.put(1, z, Inside.barrel()); k.set(1, 1, z, B("lantern")); break; }
        k.set(c, high, d / 2, bottom(l.stoneSlab));   // the air hole
    }

    /** A bare barrel vault of stone. */
    private void vault() {
        int c = w / 2, high = 2;
        Box b = new Box(0, 0, w - 1, d - 1);
        Paint p = l.single == Wall.LIME || l.single == Wall.MUD ? l.infill : l.stone;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            k.set(x, -1, z, l.p.rubble());
            for (int y = 0; y < 3; y++) k.set(x, y, z, b.inside(x, z) && y < 3 ? Frame.AIR : y < high ? (y == 0 ? l.foot : p).at(x, y, z) : Frame.AIR);
        }
        BlockState st = l.single == Wall.LIME || l.single == Wall.MUD ? l.t == Tradition.DESERT ? B("smooth_sandstone_stairs") : B("smooth_quartz_stairs") : l.p.rubbleStairs();
        BlockState slab = l.single == Wall.LIME || l.single == Wall.MUD ? l.infillSlab : l.stoneSlab;
        if (l.t == Tradition.SAVANNA) st = B("mud_brick_stairs");
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            int e = Math.min(x, w - 1 - x);
            boolean end = z == 0 || z == d - 1;
            if (e == 0) k.set(x, 2, z, stair(st, x == 0 ? Direction.EAST : Direction.WEST, false));
            else if (e == 1) { k.set(x, 3, z, bottom(slab)); k.set(x, 2, z, end ? p.at(x, 2, z) : stair(st, x == 1 ? Direction.WEST : Direction.EAST, true)); }
            else { k.set(x, 3, z, p.at(x, 3, z)); if (end) k.set(x, 2, z, p.at(x, 2, z)); }
        }
        Face a = f.new Face(0, 0, w, Direction.NORTH);
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 2; y++) a.paint(c + s, y, l.quoin);
        a.paint(c, 2, l.quoin);
        f.door(a, c, 0, l.door, false);
        Room r = in.room(b.grow(-1), 0, 2);
        r.keep(c, 1);
        goods(r);
        k.set(c, 2, d - 3, hanging(B("lantern")));
        k.set(c, 2, 2, hanging(B("lantern")));
    }

    /** Low stone walls under a roof, the door in the gable. */
    private void cellarHouse() {
        Box b = new Box(w > 5 ? 1 : 0, d > 6 ? 1 : 0, w > 5 ? w - 2 : w - 1, d > 6 ? d - 2 : d - 1);
        int c = w / 2;
        f.floor(b, -1, Frame.plain(l.p.rubble()));
        f.hollow(b, 0, 2);
        walls(b, 0, 1, l.stone, null);
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z : new int[]{b.z0(), b.z1()}) k.set(x, 2, z, l.stone.at(x, 2, z));
        boolean steep = !l.turf && (l.pitch == 2 || w < 6);
        if (l.turf) sh.cover(2, false, new Shell.Part(b, false, Shell.GABLE, 1, 0));
        else f.roofs(l.tile, new Roof(Math.max(0, b.x0() - 1), Math.max(0, b.z0() - 1), Math.min(w - 1, b.x1() + 1), Math.min(d - 1, b.z1() + 1), b.x0() > 0 ? 2 - (steep ? 1 : 0) : 2, steep ? 2 : 1, 0, Direction.WEST, Direction.EAST));
        f.upToRoof(b, 2, l.t == Tradition.STEPPE ? l.infill : k.roll(391) < 0.5 ? l.boards : l.stone, l.boardSlab);
        Face a = f.face(b, Direction.NORTH);
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 3; y++) if (k.roofUnderY(c + s, b.z0()) > y) a.paint(c - b.x0() + s, y, l.quoin);
        a.paint(c - b.x0(), 2, l.quoin);
        f.door(a, c - b.x0(), 0, l.door, false);
        Room r = in.room(b.grow(-1), 0, 2);
        r.keep(c, b.z0() + 1);
        goods(r);
        for (int z = b.z0() + 2; z < b.z1(); z += 3) lamp(c, 2, z);
        if (b.x0() > 0 && !dry) for (int z = 2; z < d - 1; z++) for (int x : new int[]{0, w - 1}) k.put(x, 0, z, turf(x, 0, z));
    }

    /** An ice house: a dome of stone under turf, with a short passage. */
    private void iceHouse() {
        int c = w / 2, n = Math.min(w, d - 2);
        double r = n / 2.0 - 0.3, cz = d - 1 - (n - 1) / 2.0, cx = (w - 1) / 2.0;
        boolean bare = l.flat || k.roll(391) < 0.4;
        round(cx, cz, r, 2, l.stone, l.stone, true, bare ? stones() : new Cover(Frame.plain(l.stoneSlab), l.stone, (x, y, z) -> turf(x, y, z), top(l.stoneSlab)), 1.0);
        if (!bare) for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {   // turf on the shoulders, the crown of stone slabs shows
            double q = Math.hypot(x - cx, z - cz);
            if (q <= r && q > r - 1.05 && k.h(x, 3, z) < 0.8) k.set(x, 1, z, turf(x, 1, z));
        }
        int z1 = (int) Math.ceil(cz - r);
        for (int z = 0; z <= z1 + 1; z++) for (int x = c - 1; x <= c + 1; x++) for (int y = 0; y < 3; y++) {
            if (z == z1 + 1 && (x != c || y > 1)) continue;
            k.set(x, y, z, x == c && y < 2 ? Frame.AIR : y == 2 ? x == c ? l.p.dressed() : bottom(l.stoneSlab) : (z == 0 ? l.quoin : l.stone).at(x, y, z));
            k.set(x, -1, z, l.p.rubble());
        }
        k.set(c, 3, 0, bottom(l.stoneSlab));
        Face a = f.new Face(c - 1, 0, 3, Direction.NORTH);
        f.door(a, 1, 0, l.door, false);
        Room q = in.room(new Box(c - 1, (int) Math.ceil(cz - 1), c + (w % 2 == 0 ? 0 : 1), (int) Math.floor(cz + 1)), 0, 2);
        q.keep(c, q.z0);
        for (int i = 0; i < 3; i++) q.anywhere(i == 0 ? B("packed_ice") : Inside.barrel());
        lamp(c, 2, (int) cz);
    }

    // ================================================================================================= granaries

    private void granary() {
        Tradition t = l.t;
        boolean posts = t == Tradition.WET_HILLS || t == Tradition.BOREAL || t == Tradition.HIGHLAND;
        switch (pick(395, "posts", dry ? 0 : posts ? 3 : t == Tradition.TROPICS ? 2 : 0.4, "staddle", dry ? 0 : 1.2, "loft", l.flat ? 0 : at(t == Tradition.COAST || t == Tradition.INLAND || t == Tradition.NORTH_COAST ? 2 : 0.7, 9, 9),
                "crib", l.flat ? 0 : t == Tradition.STEPPE || t == Tradition.TROPICS || t == Tradition.INLAND || t == Tradition.WET_HILLS ? 1.6 : 0.3, "basket", t == Tradition.STEPPE || t == Tradition.SAVANNA || t == Tradition.TROPICS ? 1.4 : 0,
                "bins", dry ? 2.5 : 0, "cells", at(l.flat ? 3 : 0, 9, 8))) {
            case "posts" -> new Stores(k, sh).posts();
            case "loft" -> loft();
            case "crib" -> crib();
            case "basket" -> bins(true);
            case "bins" -> bins(false);
            case "cells" -> cells();
            default -> staddle();
        }
    }

    private void corn(Room r) {
        r.anywhere(B("hay_block"));
        r.anywhere(Inside.barrel());
        r.anywhere(Inside.barrel());
        if (w > 8) { r.anywhere(B("hay_block")); r.anywhere(Inside.barrel()); r.anywhere(B("chest")); }
    }

    private static BlockState composter() { return B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5); }

    /** A tight little house raised knee-high on stones. */
    private void staddle() {
        Box b = new Box(1, 1, w - 2, d - 2);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean e = !b.inside(x, z);
            k.set(x, 0, z, e && (x - b.x0()) % 2 == 0 && (z - b.z0()) % 2 == 0 ? l.stoneWall : Frame.AIR);
            k.set(x, 1, z, !e ? l.board : Frame.log(l.post, z == b.z0() || z == b.z1() ? Direction.Axis.X : Direction.Axis.Z));
        }
        f.hollow(b, 2, 4);
        walls(b, 2, 4, wall == Wall.STONE || wall == Wall.TURF ? l.boards : boards(), l.post);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) { Face a = f.face(b, q); a.set(a.n / 2, 3, 0, l.fence); }
        boolean along = w > d || k.roll(396) < 0.4;
        if (l.flat) sh.flat(b, List.of(), 5, false); else sh.roof(b, 5, along, k.roll(397) < l.hip, 1, true);
        Face a = f.face(b, Direction.NORTH);
        int m = right ? a.n - 2 : 1, x = a.px(m, 1), s = right ? -1 : 1;
        if (w > 7) { m = a.n / 2; x = a.px(m, 1); }
        f.door(a, m, 2, l.door, false);
        k.set(x, 0, 0, l.p.rubble());
        k.set(x, 1, 0, bottom(l.boardSlab));
        k.set(x + s, 0, 0, stair(l.stoneStair, s > 0 ? Direction.WEST : Direction.EAST, false));
        k.doorAt(x + 2 * s, 0, BuildingCatalogue.DOOR_FRONT);
        Room r = in.room(b.grow(-1), 2, 5);
        int[] at = r.wallSpot(Direction.SOUTH);
        if (at != null) r.job(at[0], at[1], composter(), "farmer");
        corn(r);
        r.lamp();
    }

    /** The granary over a cart shed: piers below, a tight room above, a stair up the side. */
    private void loft() {
        Box b = new Box(2, 1, w - 2, d - 2);
        int y0 = 3;
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.5 ? "gravel" : "coarse_dirt"));
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            int[] p = Frame.posts(a.n, 3.5);
            boolean open = q == Direction.NORTH || q == Direction.EAST && k.roll(396) < 0.4;
            for (int i = 0; i < a.n; i++) for (int y = 0; y < y0; y++) if (Frame.has(p, i)) a.paint(i, y, l.quoin); else if (!open) a.paint(i, y, l.stone);
        }
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, y0, z, b.inside(x, z) ? l.board : Frame.log(l.post, z == b.z0() || z == b.z1() ? Direction.Axis.X : Direction.Axis.Z));
        f.hollow(b, y0 + 1, y0 + 3);
        Wall up = k.roll(398) < 0.5 && !timber(l.above) ? l.above : Wall.BOARDS;
        if (up == Wall.TURF || up == Wall.LATTICE) up = Wall.BOARDS;
        sh.storey(b, List.of(b), y0 + 1, y0 + 2, up, false);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), y0 + 3, up);
        sh.roof(b, y0 + 4, b.w() > b.d() || k.roll(397) < 0.4, k.roll(399) < l.hip, 1, true);
        Face n = f.face(b, Direction.NORTH);
        for (int i = 2; i < n.n - 1; i += 3) n.set(i, y0 + 2, 0, l.fence);
        int z = Barn.stairs(k, l, 1, 1, y0);
        Face a = f.face(b, Direction.WEST);
        f.door(a, b.z1() - z, y0 + 1, l.door, false);
        Room r = in.room(b.grow(-1), y0 + 1, y0 + 4);
        r.keep(b.x0() + 1, z);
        int[] at = r.wallSpot(Direction.EAST);
        if (at != null) r.job(at[0], at[1], composter(), "farmer");
        corn(r);
        r.lamp();
        Room g = in.room(new Box(b.x0() + 1, b.z0() + 1, b.x1() - 1, b.z1() - 1), 0, y0);
        for (int i = 0; i < 2; i++) g.anywhere(i == 0 ? Inside.barrel() : hay(Direction.Axis.X));
        k.set((b.x0() + b.x1()) / 2, y0 - 1, (b.z0() + b.z1()) / 2, hanging(B("lantern")));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A long narrow crib of slats for maize, on stones, its roof wide over it. */
    private void crib() {
        boolean alongX = w > d;
        int n = alongX ? 1 : w > 8 ? 2 : 1;
        for (int j = 0; j < n; j++) {
            Box b = alongX ? new Box(1, d / 2 - 1, w - 2, d / 2 + 1) : new Box(n == 2 ? j * (w - 3) : w / 2 - 1, 1, (n == 2 ? j * (w - 3) : w / 2 - 1) + 2, d - 2);
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
                boolean e = !b.inside(x, z), post = e && ((alongX ? x - b.x0() : z - b.z0()) % 3 == 0 || (alongX ? x == b.x1() : z == b.z1())) && (alongX ? z != b.z0() + 1 : x != b.x0() + 1);
                k.set(x, 0, z, post ? l.stoneWall : Frame.AIR);
                k.set(x, 1, z, e ? Frame.log(l.post, alongX ? Direction.Axis.X : Direction.Axis.Z) : l.board);
                for (int y = 2; y < 5; y++) k.set(x, y, z, post ? l.post : e ? y == 4 && k.h(x, y, z) < 0.5 ? l.fence : l.fence : y < 4 || k.h(x, y, z) < 0.6 ? hay(Direction.Axis.Y) : B("hay_block"));
            }
            f.roofs(l.tile, new Roof(Math.max(0, b.x0() - 1), Math.max(0, b.z0() - 1), Math.min(w - 1, b.x1() + 1), Math.min(d - 1, b.z1() + 1), 5, l.pitch, 0, alongX ? new Direction[]{Direction.NORTH, Direction.SOUTH} : new Direction[]{Direction.WEST, Direction.EAST}));
            f.upToRoof(b, 5, l.boards, l.boardSlab);
        }
        // (not on the cell where one comes in from the street)
        int x = alongX ? w / 2 + 2 : n == 2 ? w / 2 : 0, z = alongX ? 0 : n == 2 ? 1 : d - 1;
        if (k.free(x, 0, z)) k.job(x, 0, z, composter(), "farmer", alongX || n == 2 ? x - 1 : x, alongX ? 0 : n == 2 ? 0 : d - 2);
        k.put(alongX ? 0 : n == 2 ? w / 2 : w - 1, 0, alongX ? 0 : n == 2 ? d - 2 : 0, l.fence);
        k.put(alongX ? 0 : n == 2 ? w / 2 : w - 1, 1, alongX ? 0 : n == 2 ? d - 2 : 0, B("lantern"));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Round bins on stones with straw hats: of clay, or of wattle. */
    private void bins(boolean basket) {
        int nx = w < 8 ? 1 : w < 10 ? 2 : 3, nz = d < 8 ? 1 : 2, i = 0;
        double big = nx == 1 ? 2.3 : 1.5;
        for (int a = 0; a < nx; a++) for (int b = 0; b < nz; b++, i++) {
            if (nx * nz > 2 && i > 0 && k.h(a, 9, b) < 0.18) continue;
            int cx = (2 * a + 1) * w / (2 * nx), cz = (2 * b + 1) * d / (2 * nz), high = 3 + (int) (k.h(cx, 0, cz) * 2.6);
            double r = nx == 1 && k.roll(396) < 0.6 ? 2.3 : 1.5;
            int e = (int) r;
            for (int x = -e; x <= e; x++) for (int z = -e; z <= e; z++) {
                double q = Math.hypot(x, z);
                if (q > r) continue;
                boolean leg = r > 2 ? Math.abs(x) == 1 && Math.abs(z) == 1 : x != 0 && z != 0;
                k.set(cx + x, 0, cz + z, leg ? l.stoneWall : x == 0 && z == 0 ? l.p.rubble() : Frame.AIR);
                k.set(cx + x, 1, cz + z, top(l.boardSlab));
                boolean shell = r > 2 ? q > r - 1.05 : q > 0;
                if (r < 2 && q > 1.2) { if (basket) for (int y = 2; y <= high; y++) k.set(cx + x, y, cz + z, l.fence); continue; }
                for (int y = 2; y <= high; y++) k.set(cx + x, y, cz + z, shell ? basket ? B("mud_bricks") : l.infill.at(cx + x, y, cz + z) : B("hay_block"));
                if (basket && shell && y3(high) > 0) k.set(cx + x, y3(high), cz + z, l.infill.at(cx + x, 2, cz + z));
            }
            k.set(cx, high - 1, cz - e, Kit.shutter(l.trap, Direction.NORTH));
            f.cone(cx, cz, Math.min(r + 0.8, Math.min(Math.min(cx, w - 1 - cx), Math.min(cz, d - 1 - cz)) + 0.5), high + 1, 2, l.tile);
        }
        int jx = w / 2, jz = nz == 1 && nx == 1 ? 0 : d / 2;
        if (nx == 1) jx = w - 1;
        if (nx == 3) { jx = w / 3 - (w % 3 == 0 ? 0 : 0); jz = d / 2; }
        if (k.free(jx, 0, jz)) k.job(jx, 0, jz, composter(), "farmer", jx, Math.max(0, jz - 1));
        k.put(0, 0, 0, l.fence);
        k.put(0, 1, 0, B("lantern"));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    private int y3(int high) { return high > 3 ? 3 : 0; }

    /** Store cells of clay in two tiers side by side, each with its own small door; pegs and a stair to the upper ones. */
    private void cells() {
        int n = (w - 1) / 3, z0 = d - 5, y1 = 3;
        for (int x = 0; x < w; x++) for (int z = z0; z < d; z++) {
            k.set(x, -1, z, l.p.rubble());
            boolean wall = x % 3 == 0 || x > 3 * n || z == z0 || z == d - 1;
            for (int y = 0; y < 7; y++) k.set(x, y, z, x > 3 * n ? Frame.AIR : y == 3 || y == 6 ? l.infill.at(x, y, z) : wall ? (y == 0 ? l.foot : l.infill).at(x, y, z) : Frame.AIR);
        }
        for (int j = 0; j < n; j++) {   // rounded tops
            int x = 3 * j;
            for (int q = x + 1; q < x + 3; q++) for (int z = z0; z < d; z++) k.set(q, 7, z, bottom(l.infillSlab));
            for (int y = 0; y < 5; y += 4) {
                boolean at = j % 2 == 0;
                int dx = x + (at ? 1 : 2);
                Face a = f.new Face(0, z0, w, Direction.NORTH);
                f.door(a, dx, y, l.door, at);
                if (y == 4) for (int s = 0; s < 1; s++) k.put(dx == x + 1 ? x + 2 : x + 1, 5, z0 - 1, y == 4 ? facing(B("wall_torch"), Direction.NORTH) : l.fence);
                for (int z = z0 + 1; z < d - 1; z++) for (int q = x + 1; q < x + 3; q++) {
                    if (q == dx && z < d - 2) continue;
                    k.set(q, y, z, k.h(q, y, z) < 0.5 ? Inside.barrel() : k.h(q, y, z) < 0.8 ? hay(Direction.Axis.Y) : B("decorated_pot"));
                }
                k.set(dx, y + 1, d - 2, B("lantern"));
            }
        }
        // the ledge before the upper doors and the stair to it
        int last = 3 * n;
        for (int x = 0; x <= last; x++) k.set(x, 3, z0 - 1, top(l.boardSlab));
        for (int x = 2; x <= last; x += 3) k.set(x, 2, z0 - 1, x > 4 ? l.fence : Frame.AIR);
        for (int j = 0; j < 4; j++) { for (int y = 0; y < j; y++) k.set(j, y, z0 - 2, l.infill.at(j, y, z0 - 2)); k.set(j, j, z0 - 2, stair(B(l.t == Tradition.SAVANNA ? "mud_brick_stairs" : "smooth_sandstone_stairs"), Direction.EAST, false)); }
        for (int y = 0; y < 3; y++) k.set(4, y, z0 - 2, l.infill.at(4, y, z0 - 2));
        k.set(4, 3, z0 - 2, l.infill.at(4, 3, z0 - 2));
        int jx = w - 1, jz = z0 - 2;
        k.job(jx, 0, jz, composter(), "farmer", jx - 1, jz);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }
}
