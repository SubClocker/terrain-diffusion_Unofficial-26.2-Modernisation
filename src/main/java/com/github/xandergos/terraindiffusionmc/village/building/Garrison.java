package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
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

/**
 * The buildings of the watch: a gate over the road, a watchtower, barracks round a drill yard, and the tents of a company in the
 * field behind its palisade. Guard posts and the arms store are marked ({@link BuildingCatalogue#places}) for those who will stand there.
 */
final class Garrison {
    final Kit k;
    final Shell sh;
    final Frame f;
    final Look l;
    final Inside in;
    final Yard yard;
    final boolean earth;
    final String wood;
    /** The company's colour. */
    final String colour;

    Garrison(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.yard = new Yard(sh);
        this.earth = l.single == Wall.LIME || l.single == Wall.MUD;
        this.wood = l.p.wood().equals("bamboo") ? "jungle" : l.p.wood();
        this.colour = l.cloth.equals("white") || l.cloth.equals("light_gray") ? "red" : l.cloth;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Garrison b = new Garrison(new Kit(s, c));
        switch (s.type()) {
            case GATEHOUSE -> b.gatehouse();
            case WATCHTOWER -> b.watchtower();
            case BARRACKS -> b.barracks();
            default -> b.camp();
        }
        b.k.flush();
    }

    Paint stone() { return earth ? l.infill : l.stone; }

    Paint corner() { return earth ? l.infill : l.quoin; }

    /** Battlements round a flat top at row y. */
    void crown(Box b, int y) {
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) { a.paint(i, y, stone()); if (i % 2 == (a.n - 1) / 2 % 2 || i == 0 || i == a.n - 1) a.paint(i, y + 1, stone()); }
        }
    }

    void walls(Box b, int y0, int y1) {
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) for (int y = y0; y <= y1; y++) a.paint(i, y, i == 0 || i == a.n - 1 ? corner() : stone()); }
    }

    BlockState banner(Direction out) { return facing(B(colour + "_wall_banner"), out); }

    // ================================================================================================= gate and tower

    /**
     * A gate over the street, which runs through it from front to back five blocks wide and three high: two solid piers, a
     * portcullis drawn up, a guard room over the arch with slits to both sides, reached by a ladder in the left pier.
     */
    private void gatehouse() {
        int w = k.w, z0 = 1, z1 = k.d - 2, room = 5, c = w / 2;
        Box all = new Box(0, z0, w - 1, z1);
        for (int x0 : new int[]{0, w - 3}) for (int x = x0; x < x0 + 3; x++) for (int z = z0; z <= z1; z++) for (int y = -1; y < room; y++) {
            boolean corner = (x == 0 || x == w - 1 || x == x0 || x == x0 + 2) && (z == z0 || z == z1);
            k.set(x, y, z, (corner ? corner() : stone()).at(x, y, z));
        }
        for (int x = 3; x < w - 3; x++) for (int z = z0; z <= z1; z++) {
            for (int y = 0; y < 4; y++) k.set(x, y, z, Frame.AIR);
            k.set(x, 4, z, z == z0 || z == z1 ? corner().at(x, 4, z) : l.board);
        }
        BlockState arch = earth ? l.arch : l.p.dressedStairs();
        for (int z : new int[]{z0, z1}) { k.set(3, 3, z, stair(arch, Direction.WEST, true)); k.set(w - 4, 3, z, stair(arch, Direction.EAST, true)); }
        for (int x = 4; x < w - 4; x++) k.set(x, 3, z0 + 1, B("iron_bars"));
        k.set(c, 3, (z0 + z1) / 2, hanging(B("lantern")));
        // the ladder in the left pier, its door to the passage
        int lz = (z0 + z1) / 2;
        for (int y = 0; y <= room; y++) k.set(1, y, lz, y < room ? facing(B("ladder"), Direction.EAST) : Frame.AIR);
        for (int y = 0; y < 2; y++) k.set(2, y, lz, Frame.AIR);
        Face p = f.new Face(2, lz, 1, Direction.EAST);
        for (int y = 2; y < room; y++) k.set(2, y, lz, stone().at(2, y, lz));
        f.door(p, 0, 0, l.door, false);
        // the room
        walls(all, room, room + 3);
        for (int x = 1; x < w - 1; x++) for (int z = z0 + 1; z < z1; z++) { if (x != 1 || z != lz) k.set(x, room - 1, z, l.board); for (int y = room; y < room + 4; y++) k.set(x, y, z, Frame.AIR); }
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) { Face a = f.face(all, q); for (int i : new int[]{2, a.n / 2, a.n - 3}) a.set(i, room + 1, 0, l.bars); }
        Room r = in.room(new Box(1, z0 + 1, w - 2, z1 - 1), room, room + 4, new int[]{1, lz}, new int[]{2, lz}, new int[]{1, lz - 1}, new int[]{1, lz + 1});
        r.put(w - 2, z0 + 1, B("chest"));
        r.put(w - 2, z1 - 1, Inside.barrel());
        in.table(r);
        in.lamps(r);
        k.mark(BuildingCatalogue.PLACE_GUARD, c, room, lz);
        k.mark(BuildingCatalogue.PLACE_GUARD, c - 1, 0, 0);
        k.mark(BuildingCatalogue.PLACE_ARMS, w - 2, room, z0 + 1);
        if (l.flat || k.chance(0.45)) { for (int x = 1; x < w - 1; x++) for (int z = z0 + 1; z < z1; z++) k.set(x, room + 4, z, l.flat ? l.floor.at(x, 0, z) : l.p.dressed()); walls(all, room + 4, room + 4); crown(all, room + 5); }
        else { sh.gable = stone(); sh.cover(room + 4, false, new Shell.Part(all, true, sh.ends(), 1, 1)); sh.ceiling(all, room + 3); }
        Face front = f.face(all, Direction.NORTH);
        for (int i : new int[]{1, front.n - 2}) front.put(i, 3, 1, banner(Direction.NORTH));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A square tower of three floors with a roofed look-out on top. */
    private void watchtower() {
        int w = k.w, c = w / 2, top = 9;
        Box b = new Box(1, 1, w - 2, k.d - 2);
        f.floor(b, -1, l.floor);
        f.hollow(b, 0, top);
        walls(b, -1, top - 1);
        for (int y : new int[]{4, top - 1}) f.floor(b, y, Frame.plain(l.board));
        Face a = f.face(b, Direction.NORTH);
        f.door(a, a.n / 2, 0, l.door, false);
        for (int y : new int[]{2, 6}) for (Direction q : Frame.SIDES) if (y == 6 || q == Direction.EAST) { Face s = f.face(b, q); s.set(s.n / 2, y, 0, l.bars); }
        int lx = b.x1() - 1, lz = b.z1() - 1;
        for (int y = 0; y < top; y++) k.set(lx, y, lz, facing(B("ladder"), Direction.WEST));
        Room r = in.room(b.grow(-1), 0, 4, new int[]{lx, lz}, new int[]{lx - 1, lz});
        r.take(lx, lz);
        r.beds(k.s.type().beds(k.s.variant()));
        boolean fire = l.winter >= 10 || new Cot(sh).fire(r, b.grow(-1), 0, 4, new int[]{c, b.z0() + 1}, false) != null;
        k.set(b.x0() + 1, 3, b.z0() + 1, hanging(B("lantern")));
        Room u = in.room(b.grow(-1), 5, top - 1, new int[]{lx, lz}, new int[]{lx - 1, lz});
        u.take(lx, lz);
        u.put(b.x0() + 1, b.z0() + 1, B("chest"));
        k.mark(BuildingCatalogue.PLACE_ARMS, b.x0() + 1, 5, b.z0() + 1);
        if (!fire) new Cot(sh).fire(u, b.grow(-1), 5, top - 1, new int[]{lx, lz}, false);
        k.set(b.x0() + 1, top - 2, b.z1() - 1, hanging(B("lantern")));
        // the look-out: a gallery round the head, a roof on posts
        Box g = b.grow(1);
        for (int x = 0; x < w; x++) for (int z = 0; z < k.d; z++) if (!b.inside(x, z)) k.set(x, top - 1, z, g.inside(x, z) ? Frame.log(l.post, x == b.x0() || x == b.x1() ? Direction.Axis.Z : Direction.Axis.X) : top(l.boardSlab));
        for (int x = 1; x < w - 1; x++) for (int z = 1; z < k.d - 1; z++) if (!b.inside(x, z)) k.set(x, top, z, Frame.AIR);
        for (Direction q : Frame.SIDES) { Face s = f.face(b, q); for (int i = 0; i < s.n; i++) s.set(i, top - 2, 1, i % 2 == 0 ? stair(l.bracket, Direction.SOUTH, true) : Frame.AIR); }
        for (Direction q : Frame.SIDES) { Face s = f.face(g, q); for (int i = 0; i < s.n; i++) s.set(i, top, 0, l.fence); }
        for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), b.z1()}) for (int y = top; y < top + 3; y++) k.set(x, y, z, l.post);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), top + 3, Wall.BOARDS);
        f.hollow(b, top, top + 3);
        if (l.flat) { for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, top + 4, z, bottom(l.infillSlab)); }
        else sh.cover(top + 4, false, new Shell.Part(b, true, Shell.HIP, 1, 1));
        k.set(c, top + 3, c, Frame.log(l.post, Direction.Axis.X));
        k.set(c - 1, top + 3, c, Frame.log(l.post, Direction.Axis.X));
        k.set(c + 1, top + 3, c, Frame.log(l.post, Direction.Axis.X));
        k.set(c, top + 2, c, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
        k.set(c - 1, top + 2, c, hanging(B("lantern")));
        k.mark(BuildingCatalogue.PLACE_GUARD, c, top, b.z0());
        k.mark(BuildingCatalogue.PLACE_GUARD, a.px(a.n / 2 + 1, 1), 0, a.pz(a.n / 2 + 1, 1));
        a.put(a.n / 2 + 1, 2, 1, banner(Direction.NORTH));
    }

    // ================================================================================================= barracks

    /** Barracks: the long house at the back of a walled drill yard, arms store at one end, targets, a flag. */
    private void barracks() {
        int w = k.w, d = k.d, c = w / 2, back = d - 8;
        boolean left = k.chance(0.5);
        yard.paving(1, 1, w - 2, back);
        for (int x = 3; x < w - 3; x++) for (int z = 3; z < back - 1; z++) k.set(x, -1, z, B(k.h(x, 2, z) < 0.6 ? "coarse_dirt" : k.h(x, 2, z) < 0.85 ? "packed_mud" : "gravel"));
        yard.wall(0, 1, 0, back + 1, 2);
        yard.wall(w - 1, 1, w - 1, back + 1, 2);
        yard.wall(1, 1, c - 2, 1, 2);
        yard.wall(c + 3, 1, w - 2, 1, 2);
        // gate posts with a beam, open by day
        for (int x : new int[]{c - 1, c + 2}) for (int y = -1; y < 4; y++) k.set(x, y, 1, corner().at(x, y, 1));
        for (int x = c - 1; x <= c + 2; x++) k.set(x, 4, 1, Frame.log(l.post, Direction.Axis.X));
        for (int x = c; x <= c + 1; x++) k.set(x, 0, 1, facing(l.gate, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true));   // open while the guard stands there
        k.set(c, 3, 1, hanging(B("lantern")));
        k.put(c - 1, 2, 0, banner(Direction.NORTH));
        k.put(c + 2, 2, 0, banner(Direction.NORTH));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        k.mark(BuildingCatalogue.PLACE_GUARD, c - 1 - (left ? 1 : -4), 0, 0);
        // the house
        Box b = new Box(1, back, w - 2, d - 2);
        int split = left ? w - 8 : 7;
        Wall q = earth || l.single == Wall.STONE ? l.single : l.t == Tradition.BOREAL || l.t == Tradition.HIGHLAND ? Wall.LOGS : l.t == Tradition.TROPICS ? Wall.BOARDS : Wall.STONE;
        sh.simple(b, 4, q, true, true, 1);
        Face a = f.face(b, Direction.NORTH);
        for (int z = b.z0() + 1; z < b.z1(); z++) for (int y = 0; y < 4; y++) k.set(split, y, z, l.board);
        Box hall = left ? new Box(b.x0() + 1, b.z0() + 1, split - 1, b.z1() - 1) : new Box(split + 1, b.z0() + 1, b.x1() - 1, b.z1() - 1);
        Box arms = left ? new Box(split + 1, b.z0() + 1, b.x1() - 1, b.z1() - 1) : new Box(b.x0() + 1, b.z0() + 1, split - 1, b.z1() - 1);
        int hx = (hall.x0() + hall.x1()) / 2, ax = (arms.x0() + arms.x1()) / 2;
        for (int x : new int[]{hx, ax}) { sh.clear(a, x - b.x0(), x - b.x0(), 0, 2); sh.door(a, x - b.x0(), false); }
        Room r = in.room(hall, 0, 4);
        in.hearth(r, left ? hall.x0() : hall.x1(), (hall.z0() + hall.z1()) / 2, left ? Direction.WEST : Direction.EAST, 4);
        r.beds(k.s.type().beds(k.s.variant()));
        in.table(r);
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        in.lamps(r);
        Room s = in.room(arms, 0, 4);
        s.job(left ? arms.x1() : arms.x0(), arms.z1(), facing(B("grindstone"), left ? Direction.WEST : Direction.EAST), "weaponsmith");
        s.put(left ? arms.x0() : arms.x1(), arms.z1(), B("chest"));
        k.mark(BuildingCatalogue.PLACE_ARMS, left ? arms.x0() : arms.x1(), 0, arms.z1());
        s.anywhere(B("smithing_table"));
        for (int x = arms.x0(); x <= arms.x1(); x++) if (k.free(x, 1, arms.z1()) && k.free(x, 2, arms.z1()) && Kit.full(k.at(x, 2, arms.z1() + 1))) k.set(x, 2, arms.z1(), facing(B("tripwire_hook"), Direction.NORTH));   // racks for spears and bows
        in.lamps(s);
        // drill yard: targets on their butts, straw men, a trough, the colours
        int tx = left ? 1 : w - 2, ux = left ? w - 3 : 2;
        for (int z : new int[]{4, 6}) { if (z >= back - 1) continue; k.set(tx, 0, z, B("hay_block")); k.set(tx, 1, z, facing(B("target"), Direction.EAST)); }
        for (int z : new int[]{3, 6}) { if (z >= back - 1) continue; k.set(ux, 0, z, l.fence); k.set(ux, 1, z, B("hay_block")); k.set(ux, 2, z, facing(B("carved_pumpkin"), left ? Direction.WEST : Direction.EAST)); }
        for (int y = 0; y < 6; y++) k.set(left ? 2 : w - 3, y, 2, y == 0 ? l.p.dressed() : l.fence);
        for (int y = 5; y > 3; y--) if (y == 5) k.set(left ? 3 : w - 4, y, 2, banner(left ? Direction.EAST : Direction.WEST));
        k.set(left ? 2 : w - 3, 0, back - 1, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        for (int x : new int[]{1, w - 2}) { k.put(x, 0, back - 1, l.fence); k.put(x, 1, back - 1, B("lantern")); }
        k.mark(BuildingCatalogue.PLACE_GUARD, c, 0, 4);
    }

    // ================================================================================================= in the field

    /** A company's camp: bank and palisade with a gate, tents in rows, the fire in the middle, the captain's tent, the horse lines. */
    private void camp() {
        int w = k.w, d = k.d, c = w / 2;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double q = k.h(x, 1, z);
            boolean lane = Math.abs(x - c) < 2 || Math.abs(z - 10) < 2;
            k.set(x, -1, z, B(l.p.arid() ? q < 0.6 ? "packed_mud" : "coarse_dirt" : lane && q < 0.7 ? "coarse_dirt" : q < 0.1 ? "coarse_dirt" : "grass_block"));
        }
        // ditch outside, stakes inside; the gate faces the road
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean rim = x == 0 || z == 0 || x == w - 1 || z == d - 1, stake = !rim && (x == 1 || z == 1 || x == w - 2 || z == d - 2), way = z < 2 && Math.abs(x - c) < 2;
            if (rim && !way) { k.set(x, -1, z, Frame.AIR); k.set(x, -2, z, B("coarse_dirt")); }
            if (stake && !way) { int h = 2 + (k.h(x, 4, z) < 0.35 ? 1 : 0); for (int y = 0; y < h; y++) k.set(x, y, z, B(wood + "_log")); k.set(x, h, z, B(wood + "_fence")); }
        }
        for (int s = -2; s <= 2; s += 4) { for (int y = 0; y < 5; y++) k.set(c + s, y, 1, B(wood + "_log")); k.put(c + s, 3, 0, banner(Direction.NORTH)); }
        for (int x = c - 1; x <= c + 1; x++) { k.set(x, 4, 1, Frame.log(B(wood + "_log"), Direction.Axis.X)); k.set(x, 0, 1, facing(B(wood + "_fence_gate"), Direction.NORTH).trySetValue(BlockStateProperties.OPEN, true)); }
        k.set(c, 3, 1, hanging(B("lantern")));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        k.mark(BuildingCatalogue.PLACE_GUARD, c - 1, 0, 2);
        k.mark(BuildingCatalogue.PLACE_GUARD, c + 1, 0, 2);
        // tents of two beds each
        int left = k.s.type().beds(k.s.variant());
        for (int[] at : new int[][]{{3, 2, 0}, {w - 8, 2, 1}, {3, 8, 0}, {w - 8, 8, 1}}) {
            boolean east = at[2] == 0;   // the open end to the lane
            int n = Math.min(2, left);
            left -= n;
            if (n == 0) { horses(at[0], at[1]); continue; }
            k.view(at[0], at[1], 5, 5, east ? Direction.EAST : Direction.WEST, () -> tent(5, 5, n, "white_wool"));
        }
        // the captain's tent at the head of the lane, larger and in the company's colour at the foot
        k.view(c - 3, d - 8, 7, 6, Direction.NORTH, () -> {
            tent(7, 6, 0, colour + "_wool");
            k.set(2, 0, 4, B("cartography_table"));
            k.set(3, 0, 4, B("chest"));
            k.set(4, 0, 4, Inside.barrel());
        });
        k.mark(BuildingCatalogue.PLACE_ARMS, c, 0, d - 4);
        // fire with seats, a rack of arms, the grindstone
        k.set(c, 0, 9, B("campfire"));
        for (int s = -2; s <= 2; s += 4) k.set(c + s, 0, 9, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.Z));
        k.job(c + 3, 0, 7, facing(B("grindstone"), Direction.NORTH), "weaponsmith", c + 3, 6);
        for (int[] at : new int[][]{{c - 3, 7}, {c + 3, 12}, {c - 3, 12}}) { k.put(at[0], 0, at[1], l.fence); k.put(at[0], 1, at[1], B("lantern")); }
    }

    /** A ridge tent, open at the front, walls one row up before the cloth slopes; beds along both sides. */
    void tent(int w, int d, int beds, String cloth) {
        int c = w / 2;
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            int side = Math.min(x, w - 1 - x), h = 1 + side;   // rows 0 and 1 upright, then one in for every row
            boolean end = z == d - 1;
            for (int y = 0; y <= h; y++) {
                boolean skin = side == 0 || y == h;
                if (skin) k.set(x, y, z, B(y == h && x == c || y == 0 && cloth.equals("white_wool") ? "white_wool" : y == 0 || cloth.equals("white_wool") ? cloth : "white_wool"));
                else k.set(x, y, z, end ? B("white_wool") : Frame.AIR);
            }
            if (side > 0) k.set(x, -1, z, B("coarse_dirt"));
        }
        for (int y = 0; y < 1 + c; y++) if (y > 1) k.set(c, y, 0, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.X));
        for (int i = 0; i < beds; i++) k.bed(i == 0 ? 1 : w - 2, 0, d - 3, Direction.SOUTH);
        k.set(c, 1 + c - 1, d - 3, hanging(B("lantern")));
        if (beds > 0) k.set(c, 0, d - 2, B("chest"));
    }

    /** A rail with horses, hay and a trough. */
    void horses(int x, int z) {
        for (int i = 0; i < 5; i++) k.set(x + i, 0, z + 4, l.fence);
        k.set(x, 0, z + 3, B("hay_block"));
        k.set(x + 4, 0, z + 3, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        k.set(x, 0, z, l.fence);
        k.set(x, 1, z, B("lantern"));
        k.animal(x + 1, 0, z + 2, "horse");
        k.animal(x + 3, 0, z + 2, "horse");
        k.mark(BuildingCatalogue.PLACE_STALL, x + 2, 0, z + 3);
    }
}
