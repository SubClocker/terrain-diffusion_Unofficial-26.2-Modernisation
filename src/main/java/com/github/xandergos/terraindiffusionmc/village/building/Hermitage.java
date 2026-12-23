package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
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

/**
 * What stands in a monastery beside its ranges and its church: the cells of monks who live by themselves, the gate, the press
 * house and the brewhouse, the bee house.
 */
final class Hermitage {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d;

    private Hermitage(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.w = k.w;
        this.d = k.d;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Hermitage h = new Hermitage(new Kit(s, c));
        int v = s.variant();
        switch (s.type()) {
            case ABBEY_GATE -> { if (v == 0) h.archway(); else if (v == 1) h.gatehouse(); else h.gateTower(); }
            case PRESS_HOUSE -> h.press();
            case BEE_HOUSE -> h.bees();
            default -> { if (v == 0) h.cellAndChapel(); else if (v == 1) h.stoneHut(); else if (v == 2) h.gardenCell(); else h.doubleCell(); }
        }
        h.k.flush();
    }

    /** Stone below in the lands of timber too: a cell is built to last. */
    private Wall wall() { return l.t == Tradition.BOREAL ? Wall.LOGS : l.single == Wall.LATTICE || l.single == Wall.LOGS || l.single == Wall.BOARDS && !l.painted() ? Wall.STONE : l.single; }

    private Room room(Box b, int high) { return in.room(b, 0, high); }

    /** Bed, table by the window, books, a fire: all that one monk has. */
    private void cell(Room r, Direction hearth, int hx, int hz, int over) {
        in.most = 1;
        in.hearth(r, hx, hz, hearth, over);
        r.beds(1);
        k.apart(40 + hx, () -> {
            for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH}) {
                int[] at = r.wallSpot(q);
                if (at == null) continue;
                r.put(at[0], at[1], top(l.boardSlab));
                r.on(at[0], at[1], k.chance(0.5) ? B("candle").trySetValue(BlockStateProperties.LIT, true) : l.plate);
                r.put(at[0] - q.getStepX(), at[1] - q.getStepZ(), stair(l.boardStair, q.getOpposite(), false));
                break;
            }
            r.anywhere(B(k.chance(0.4) ? "bookshelf" : "chest"));
            r.anywhere(Inside.barrel());
            in.lamps(r);
        });
    }

    /** A bell under a bracket on a wall, a step beside the door. */
    private void wallBell(Face a, int i, int y) {
        if (!a.plot(i, 1) || !a.free(i, y, 1)) return;
        a.set(i, y, 1, facing(B("bell"), Direction.SOUTH).trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.SINGLE_WALL));
    }

    // ================================================================================================= cells

    /** One cell and a chapel no larger than it under the same roof, a bench beside the door. */
    private void cellAndChapel() {
        boolean left = k.roll(290) < 0.5;
        Box b = new Box(1, 1, w - 2, d - 2);
        sh.simple(b, 3, wall(), true, false, 1);
        int z = 6;
        for (int x = 2; x < w - 2; x++) for (int y = 0; y < 3; y++) k.set(x, y, z, l.stone.at(x, y, z));
        Face front = f.face(b, Direction.NORTH), side = f.face(b, left ? Direction.WEST : Direction.EAST), back = f.face(b, Direction.SOUTH);
        sh.door(front, front.n / 2, left);
        int i = 0;
        while (side.pz(i, 0) != 8) i++;
        sh.door(side, i, left);
        for (int j = 1; j < back.n - 1; j++) back.paint(j, 1, l.stone);
        back.set(back.n / 2, 1, 0, l.pane);
        back.set(back.n / 2, 2, 0, l.pane);
        cell(room(new Box(2, 2, w - 3, z - 1), 3), Direction.SOUTH, w / 2, z - 1, 5);   // against the wall between the two
        chapel(new Box(2, z + 1, w - 3, d - 3));
        wallBell(front, front.n / 2 + (left ? 2 : -2), 2);
        for (int x : new int[]{left ? 1 : w - 2, left ? 2 : w - 3}) if (k.free(x, 0, 0) && !k.nearDoor(x, 0)) k.set(x, 0, 0, stair(l.stoneStair, Direction.SOUTH, false));
    }

    /** A place to pray at the end of a cell: a stone table with lights before the window, two benches. */
    private void chapel(Box b) {
        Room r = room(b, 3);
        int c = (b.x0() + b.x1()) / 2, z = b.z1();
        r.put(c, z, l.p.dressed());
        r.on(c, z, B("candle").trySetValue(BlockStateProperties.CANDLES, 3).trySetValue(BlockStateProperties.LIT, true));
        for (int s = -1; s <= 1; s += 2) { r.put(c + s, z, l.p.dressedStairs().trySetValue(BlockStateProperties.HORIZONTAL_FACING, s < 0 ? Direction.EAST : Direction.WEST)); r.put(c + 2 * s, b.z0(), l.boardStair.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)); }
        in.lamps(r);
    }

    /** A round hut of dry stones, each ring a little further in than the one below, as on bare western islands. */
    private void stoneHut() {
        double[] r = {3.3, 3.3, 3.1, 2.6, 1.9, 0.9};
        int c = w / 2;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double e = Math.hypot(x - c, z - c);
            if (e < r[0]) k.set(x, -1, z, l.floor.at(x, -1, z));
            for (int y = 0; y < r.length; y++) {
                if (e >= r[y]) continue;
                boolean shell = e >= r[y] - 1.05 || y + 1 >= r.length || e >= r[y + 1];
                k.set(x, y, z, shell ? l.stone.at(x, y, z) : Frame.AIR);
            }
            for (int y = 1; y < r.length; y++) if (e < r[y - 1] && e >= r[y] && k.h(x, y, z) < 0.55) k.put(x, y, z, l.p.rubbleSlab());
        }
        k.put(c, r.length, c, l.p.rubbleSlab());
        Face a = f.new Face(c, 0, 1, Direction.NORTH);
        k.set(c, 2, 0, l.p.dressed());
        f.door(a, 0, 0, l.door, true);
        for (int s = -1; s <= 1; s += 2) k.set(c + 3 * s, 1, c, l.pane);
        Room q = room(new Box(1, 1, w - 2, d - 2), 3);
        q.put(c, d - 2, l.p.dressed());
        q.on(c, d - 2, facing(B("furnace"), Direction.NORTH).trySetValue(BlockStateProperties.LIT, l.lit));
        k.set(c, 0, d - 2, facing(B("furnace"), Direction.NORTH).trySetValue(BlockStateProperties.LIT, l.lit));
        k.set(c, 1, d - 2, l.p.dressed());
        k.mark(BuildingCatalogue.PLACE_HEARTH, c, 0, d - 2);
        q.beds(1);
        q.anywhere(Inside.barrel());
        q.anywhere(B("chest"));
        q.lamp();
    }

    /** One of a row of cells behind a covered walk: a door and a hatch for the food on the walk, a room with a fire, and behind it a garden with a high wall for him alone. */
    private void gardenCell() {
        int zw = 2, zb = 8, high = 3;
        BuildingSite s = k.s;
        Box b = new Box(0, zw, w - 1, zb);
        Wall o = wall();
        for (int x = 0; x < w; x++) for (int z = 0; z < zw; z++) k.set(x, -1, z, (x + z & 1) == 0 ? l.p.dressed() : l.p.rubble());
        f.floor(b, -1, l.floor);
        sh.storey(b, List.of(b), 0, high - 1, o, false);
        f.hollow(b, 0, high);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), high, o);
        // ---- the walk: a post at each end, a lean-to over it that is the roof of the row
        for (int x : new int[]{0, w - 1}) {
            if (x > 0 && s.joinRight()) continue;
            for (int y = 0; y < high; y++) k.set(x, y, 0, y == 0 || o == Wall.STONE ? l.quoin.at(x, y, 0) : l.post);
        }
        for (int x = 0; x < w; x++) k.set(x, high, 0, Frame.log(l.post, Direction.Axis.X));
        if (l.flat) sh.flat(new Box(0, 0, w - 1, zb), List.of(), high, false);
        else {
            Roof r = new Roof(s.joinLeft() ? 0 : 0, 0, w - 1, Math.min(d - 1, zb + 1), high, l.pitch == 2 ? 2 : 1, 0);
            sh.cover(high + 1, true, new Shell.Part(new Box(0, 0, w - 1, zb), true, Shell.GABLE, 1, 0, null));
            sh.ceiling(new Box(0, 0, w - 1, zb), high);
        }
        Face a = f.face(b, Direction.NORTH), back = f.face(b, Direction.SOUTH);
        sh.door(a, 2, true);
        a.set(4, 1, 0, Kit.shutter(l.shutter, Direction.NORTH));   // the hatch
        int e = back.n - 1 - 4;
        sh.door(back, e, false);
        back.set(back.n - 1 - 2, 1, 0, l.pane);
        k.set(w / 2, high - 1, 1, Frame.AIR);
        if (!k.free(3, high, 1)) k.set(3, high - 1, 1, hanging(B("lantern")));
        cell(room(new Box(1, zw + 1, w - 2, zb - 1), high), Direction.WEST, 1, 5, high + 2);
        // ---- garden
        for (int x = 0; x < w; x++) for (int z = zb + 1; z < d; z++) {
            boolean wall = x == 0 || x == w - 1 || z == d - 1;
            k.set(x, -1, z, wall ? l.stone.at(x, -1, z) : x == 4 ? B("dirt_path") : B("grass_block"));
            for (int y = 0; y < 3 && wall; y++) k.set(x, y, z, y == 2 ? bottom(l.stoneSlab) : l.stone.at(x, y, z));
            if (wall || x == 4) continue;
            if (x == 5 || z == zb + 1) { if (k.chance(0.7)) k.set(x, 0, z, B(l.p.arid() ? "fern" : k.pick("fern", "allium", "azure_bluet", "oxeye_daisy"))); }
            else { k.set(x, -1, z, B("farmland").trySetValue(BlockStateProperties.MOISTURE, 7)); k.set(x, 0, z, B(z % 2 == 0 ? "carrots" : "beetroots").trySetValue(BlockStateProperties.AGE_7, 5).trySetValue(BlockStateProperties.AGE_3, 2)); }
        }
        if (d - zb > 4) { k.set(1, -1, d - 2, B("water")); k.set(1, -2, d - 2, l.p.dressed()); k.set(1, 0, d - 2, Frame.AIR); }
    }

    /** Two cells under one roof with the fires back to back. */
    private void doubleCell() {
        Box b = new Box(1, 1, w - 2, d - 2);
        int c = w / 2;
        sh.simple(b, 3, wall(), true, true, 1);
        for (int z = 2; z < d - 2; z++) for (int y = 0; y < 3; y++) k.set(c, y, z, l.stone.at(c, y, z));
        Face a = f.face(b, Direction.NORTH);
        sh.door(a, 2, true);
        sh.door(a, a.n - 3, false);
        cell(room(new Box(2, 2, c - 1, d - 3), 3), Direction.EAST, c - 1, d / 2, 5);
        cell(room(new Box(c + 1, 2, w - 3, d - 3), 3), Direction.WEST, c + 1, d / 2, 5);
        if (k.free(c, 0, 0)) { k.set(c, 0, 0, stair(l.stoneStair, Direction.SOUTH, false)); }
    }

    // ================================================================================================= gates

    /** An arch in the wall under a small roof, stone seats on both sides of the way for those who wait. */
    private void archway() {
        int c = w / 2, h = 4;
        for (int x = 0; x < w; x++) for (int z = 1; z < d - 1; z++) {
            boolean way = Math.abs(x - c) < 2;
            k.set(x, -1, z, way ? l.p.dressed() : l.stone.at(x, -1, z));
            for (int y = 0; y < h + 1; y++) k.set(x, y, z, way && y < h - 1 || way && x == c && y == h - 1 ? Frame.AIR : l.stone.at(x, y, z));
            if (way && x != c) k.set(x, h - 1, z, stair(l.p.dressedStairs(), x < c ? Direction.WEST : Direction.EAST, true));
        }
        for (int z : new int[]{1, d - 2}) {
            for (int s = -1; s <= 1; s += 2) for (int y = 0; y < h; y++) k.set(c + 2 * s, y, z, l.quoin.at(c + 2 * s, y, z));
            k.set(c, h, z, l.p.dressed());
        }
        for (int s = -1; s <= 1; s += 2) { k.set(c + 2 * s, 0, d / 2, stair(l.p.dressedStairs(), s < 0 ? Direction.WEST : Direction.EAST, false)); k.set(c + 2 * s, 1, d / 2, Frame.AIR); }
        if (l.flat) for (int x = 0; x < w; x++) for (int z = 1; z < d - 1; z++) { if (x % 2 == 0 && z != d / 2) k.set(x, h + 1, z, l.infill.at(x, h + 1, z)); }
        else sh.cover(h + 1, false, new Shell.Part(new Box(1, 1, w - 2, d - 2), true, Shell.GABLE, 1, 1, null));
        k.set(c, h - 1, d / 2, hanging(B("lantern")));
        gates(c, 1);
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
        k.doorAt(c, d, BuildingCatalogue.DOOR_YARD);
    }

    /** The leaves of a gate, open against the sides of the way. */
    private void gates(int c, int z) {
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 2; y++) {
            BlockState leaf = l.door.trySetValue(BlockStateProperties.DOUBLE_BLOCK_HALF, y == 0 ? net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER)
                    .trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH).trySetValue(BlockStateProperties.OPEN, true)
                    .trySetValue(BlockStateProperties.DOOR_HINGE, s < 0 ? net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT : net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT);
            k.set(c + s, y, z, leaf);
        }
    }

    /** The way in under a house: the porter on one side with his fire, alms and a bench for travellers on the other, a room for guests above. */
    private void gatehouse() {
        Box b = new Box(1, 1, w - 2, d - 2);
        int c = w / 2, up = 5;
        List<Box> all = List.of(b);
        f.floor(b, -1, l.floor);
        f.hollow(b, 0, up);
        sh.storey(b, all, 0, up - 2, l.below, false);
        sh.course(b, up - 1);
        Wall o = l.above == Wall.LATTICE ? Wall.BOARDS : l.above;
        f.hollow(b, up, up + 3);
        sh.storey(b, all, up, up + 2, o, true);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), up + 3, o);
        for (int x = 2; x < w - 2; x++) for (int z = 2; z < d - 2; z++) k.set(x, up - 1, z, l.floorUp.at(x, up - 1, z));
        for (int s = -1; s <= 1; s += 2) for (int z = 2; z < d - 2; z++) for (int y = 0; y < up - 1; y++) k.set(c + 2 * s, y, z, l.stone.at(c + 2 * s, y, z));
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
            Face a = f.face(b, q);
            int m = a.n / 2;
            for (int i = m - 2; i <= m + 2; i++) for (int y = 0; y < 4; y++) a.set(i, y, 0, Math.abs(i - m) == 2 ? l.quoin.at(a.px(i, 0), y, a.pz(i, 0)) : y < 3 || i == m ? Frame.AIR : stair(l.p.dressedStairs(), i < m ? Direction.WEST : Direction.EAST, true));
            for (int i = m - 2; i <= m + 2; i++) if (a.plot(i, 1) && Kit.isShutter(a.at(i, 1, 1))) a.set(i, 1, 1, Frame.AIR);
            for (int i : new int[]{2, a.n - 3}) a.set(i, 1, 0, l.bars);
        }
        for (int z = 1; z < d - 1; z++) for (int x = c - 1; x <= c + 1; x++) k.set(x, -1, z, (x + z & 1) == 0 ? l.p.dressed() : l.p.rubble());
        // doors from the way into both rooms
        int zd = d / 2;
        for (int s = -1; s <= 1; s += 2) {
            Face a = f.new Face(c + 2 * s, zd, 1, s < 0 ? Direction.EAST : Direction.WEST);
            k.set(c + 2 * s, 2, zd, l.p.dressed());
            f.door(a, 0, 0, l.door, s < 0);
        }
        sh.roof(b, up + 4, true, sh.ends() == Shell.HIP, 1, true);
        // ---- stair along the back of the porter's room
        int xs = c - 3;
        for (int n = 0; n < 4; n++) {
            int z = d - 3 - n, x = 2;
            k.set(x, n, z, stair(l.boardStair, Direction.NORTH, false));
            for (int y = 0; y < n; y++) k.set(x, y, z, l.board);
        }
        k.set(2, 3, 2, l.board);
        for (int y = 0; y < 3; y++) k.set(2, y, 2, y == 0 ? Inside.barrel() : Frame.AIR);
        for (int z = 2; z < d - 2; z++) k.set(2, up - 1, z, Frame.AIR);
        k.set(3, up - 1, 2, stair(l.boardStair, Direction.EAST, false));
        for (int z = 3; z < d - 2; z++) k.set(3, up, z, l.fence);
        Room porter = room(new Box(3, 2, xs, d - 3), up - 1), alms = room(new Box(c + 3, 2, w - 3, d - 3), up - 1);
        in.lamps(porter);
        porter.anywhere(Inside.barrel());
        in.most = 1;
        in.hearth(alms, w - 3, zd, Direction.EAST, up + 4);
        k.apart(41, () -> { alms.anywhere(stair(l.boardStair, Direction.SOUTH, false)); alms.anywhere(B("chest")); in.lamps(alms); });
        Room guest = in.room(new Box(4, 2, w - 3, d - 3), up, up + 3, new int[]{4, 2});
        in.chamber(guest, k.s.type().beds(k.s.variant()));
        k.apart(42, () -> { in.table(guest); in.lamps(guest); });
        k.set(c, 3, zd, hanging(B("lantern")));
        gates(c, 1);
        wallBell(f.face(b, Direction.NORTH), f.face(b, Direction.NORTH).n / 2 - 3, 2);
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
        k.doorAt(c, d, BuildingCatalogue.DOOR_YARD);
    }

    /** A square tower over the way, a guard room above it reached by a ladder, on top the bell under an open lantern. */
    private void gateTower() {
        Box b = new Box(1, 1, w - 2, d - 2);
        int c = 4, up = 5, bell = 10, plate = bell + 4;
        List<Box> all = List.of(b);
        f.floor(b, -1, l.floor);
        for (int y0 : new int[]{0, up, bell}) {
            f.hollow(b, y0, y0 + 4);
            sh.storey(b, all, y0, y0 + 3, Wall.STONE, false);
            sh.course(b, y0 + 4);
            if (y0 > 0) for (int x = 2; x < w - 2; x++) for (int z = 2; z < d - 2; z++) k.set(x, y0 - 1, z, l.floorUp.at(x, y0 - 1, z));
        }
        for (int z = 2; z < d - 2; z++) for (int y = 0; y < up - 1; y++) k.set(c + 2, y, z, l.stone.at(c + 2, y, z));
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) {
                int t = a.px(i, 0) - c;
                if (Math.abs(t) <= 2) for (int y = 0; y < 4; y++) a.set(i, y, 0, Math.abs(t) == 2 ? l.quoin.at(a.px(i, 0), y, a.pz(i, 0)) : y < 3 || t == 0 ? Frame.AIR : stair(l.p.dressedStairs(), t < 0 == (a.along == Direction.EAST) ? Direction.WEST : Direction.EAST, true));
            }
        }
        for (int z = 1; z < d - 1; z++) for (int x = c - 1; x <= c + 1; x++) k.set(x, -1, z, (x + z & 1) == 0 ? l.p.dressed() : l.p.rubble());
        Face side = f.face(b, Direction.EAST);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            int m = a.n / 2;
            a.set(m, up + 1, 0, l.pane);
            a.set(m, up + 2, 0, l.pane);
            for (int i = m - 1; i <= m + 1; i++) for (int y = bell; y < bell + 4; y++) a.set(i, y, 0, y == bell ? l.p.dressedWall() : y < bell + 3 || i == m ? Frame.AIR : stair(l.p.dressedStairs(), i < m ? Direction.WEST : Direction.EAST, true));
        }
        Face inner = f.new Face(c + 2, d / 2, 1, Direction.WEST);
        k.set(c + 2, 2, d / 2, l.p.dressed());
        f.door(inner, 0, 0, l.door, true);
        int xl = w - 3, zl = 2;
        for (int y = 0; y < bell; y++) k.set(xl, y, zl, facing(B("ladder"), Direction.WEST));
        Room porter = in.room(new Box(c + 3, 2, w - 3, d - 3), 0, up - 1, new int[]{xl - 1, zl}, new int[]{xl, zl}), guard = in.room(new Box(2, 2, w - 3, d - 3), up, up + 4, new int[]{xl - 1, zl}, new int[]{xl, zl});
        in.chamber(porter, k.s.type().beds(k.s.variant()));
        k.apart(43, () -> { porter.anywhere(Inside.barrel()); in.lamps(porter); });
        k.apart(44, () -> { in.table(guard); guard.anywhere(B("chest")); in.lamps(guard); });
        int m = w / 2, n = d / 2;
        for (int z = 2; z < d - 2; z++) k.set(m, plate, z, Frame.log(l.post, Direction.Axis.Z));
        k.set(m, plate - 1, n, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
        k.set(m, plate - 1, n - 2, hanging(B("lantern")));
        if (l.flat) sh.flat(b, List.of(), plate, false);
        else sh.cover(plate + 1, true, new Shell.Part(b, w > d, Shell.HIP, 1, 1, null));
        k.set(c, 3, n, hanging(B("lantern")));
        gates(c, 1);
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
        k.doorAt(c, d, BuildingCatalogue.DOOR_YARD);
    }

    // ================================================================================================= press house, brewhouse, hives

    /** Wine press, winery with a store of casks, brewhouse, oil mill. */
    private void press() {
        int v = k.s.variant();
        Box b = new Box(1, 1, w - 2, d - 2);
        boolean flip = k.roll(292) < 0.5;
        int split = v == 1 || v == 2 ? flip ? 6 : w - 7 : 0;
        sh.simple(b, 4, l.t == Tradition.BOREAL ? Wall.LOGS : wall() == Wall.PLASTER || wall() == Wall.BRICK ? wall() : wall(), true, true, 1);
        Face a = f.face(b, Direction.NORTH);
        int door = split == 0 ? w / 2 : flip ? (split + w) / 2 : split / 2;
        sh.clear(a, door - 2, door - 1, 0, 3);
        f.doubleDoor(a, door - 2, 0, l.door);
        for (int i = door - 2; i < door; i++) a.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
        if (split > 0) in.partition(new Box(2, 2, w - 3, d - 3), true, split, d / 2, 0, 4);
        Box work = split == 0 ? new Box(2, 2, w - 3, d - 3) : flip ? new Box(split + 1, 2, w - 3, d - 3) : new Box(2, 2, split - 1, d - 3);
        Room r = in.room(work, 0, 4, split == 0 ? null : new int[]{split + (flip ? 1 : -1), d / 2});
        if (v == 2) kettle(r, work); else if (v == 3) mill(r, work); else beam(r, work.x0() + 1, work.x1() - 1, d - 4, "mud_brick_slab");
        if (v < 2) vats(r, false); else if (v == 2) { r.anywhere(B("hay_block")); r.anywhere(B("hay_block")); vats(r, true); } else jars(r);
        in.lamps(r);
        if (split == 0) return;
        Room s = in.room(flip ? new Box(2, 2, split - 1, d - 3) : new Box(split + 1, 2, w - 3, d - 3), 0, 4, new int[]{split + (flip ? -1 : 1), d / 2});
        for (Direction q : new Direction[]{Direction.SOUTH, Direction.NORTH}) for (int x = s.x0; x < s.x0 + s.nx; x++) {
            int z = q == Direction.SOUTH ? s.z0 + s.nz - 1 : s.z0;
            if (r != s && s.fits(x, z) && s.put(x, z, facing(B("barrel"), q.getOpposite())) && k.h(x, 1, z) < 0.6) s.on(x, z, facing(B("barrel"), q.getOpposite()));
        }
        in.lamps(s);
    }

    /** A beam press: between two posts a beam, from it the screw down onto the basket on its stone bed. */
    private void beam(Room r, int x0, int x1, int z, String bed) {
        int c = (x0 + x1) / 2;
        x0 = Math.max(x0, c - 2);
        x1 = Math.min(x1, c + 2);
        if (!r.fits(c, z, x0, z, x1, z)) return;
        for (int x : new int[]{x0, x1}) { r.put(x, z, l.post); k.set(x, 1, z, l.post); k.set(x, 2, z, l.post); }
        for (int x = x0; x <= x1; x++) k.set(x, 3, z, Frame.log(l.post, Direction.Axis.X));
        r.put(c, z, B("composter"));
        k.set(c, 1, z, B("composter"));
        k.set(c, 2, z, l.fence);
        for (int s = -1; s <= 1; s += 2) if (r.fits(c + s, z)) r.put(c + s, z, B("cauldron"));
        r.keep(c, z - 1);
    }

    /** Vats and casks along the walls. */
    private void vats(Room r, boolean water) {
        for (int i = 0; i < 3; i++) r.against(i == 1 ? Direction.EAST : i == 0 ? Direction.WEST : Direction.SOUTH, i == 0 && water ? B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3) : facing(B("barrel"), Direction.UP));
        r.anywhere(B("composter"));
    }

    private void jars(Room r) {
        for (int i = 0; i < 3; i++) r.anywhere(B("decorated_pot"));
        r.anywhere(Inside.barrel());
    }

    /** The copper of the brewhouse, bricked in over its fire. */
    private void kettle(Room r, Box b) {
        int c = (b.x0() + b.x1()) / 2, z = b.z1();
        if (!r.fits(c, z, c + 1, z)) return;
        for (int x = c; x < c + 2; x++) {
            sh.solid(x, z + 1, Direction.SOUTH, 0, 4, l.stone.at(x, 1, z + 1));
            r.put(x, z, facing(B("furnace"), Direction.NORTH).trySetValue(BlockStateProperties.LIT, l.lit));
            k.set(x, 1, z, B(l.wealth == 2 ? "waxed_copper_block" : "waxed_exposed_copper"));
            k.set(x, 2, z, bottom(B(l.wealth == 2 ? "waxed_cut_copper_slab" : "waxed_exposed_cut_copper_slab")));
        }
        k.mark(BuildingCatalogue.PLACE_HEARTH, c, 0, z);
        if (r.fits(c - 1, z)) { r.put(c - 1, z, l.p.dressed()); k.set(c - 1, 1, z, l.p.dressedWall()); for (int y = 2; y < 4; y++) k.set(c - 1, y, z, l.chimney.at(c - 1, y, z)); f.chimney(c - 1, z, 4, l, 2); }
    }

    /** The oil mill: two upright stones on a round bed, turned by a beam; and a small press beside it. */
    private void mill(Room r, Box b) {
        int c = b.x1() - 2, z = d / 2;
        if (r.fits(c, z, c - 1, z, c + 1, z, c, z - 1, c, z + 1)) {
            for (int x = -1; x <= 1; x++) for (int q = -1; q <= 1; q++) if (r.fits(c + x, z + q)) { r.put(c + x, z + q, x == 0 && q == 0 ? l.p.dressed() : bottom(l.p.dressedSlab())); }
            for (int y = 1; y < 4; y++) k.set(c, y, z, l.fence);
            for (int s = -1; s <= 1; s += 2) k.set(c + s, 1, z, B("grindstone").trySetValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR).trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        }
        int x = b.x0() + 1;
        if (r.fits(x, b.z1())) { r.put(x, b.z1(), B("composter")); k.set(x, 1, b.z1(), l.fence); k.set(x, 2, b.z1(), l.fence); k.set(x, 3, b.z1(), Frame.log(l.post, Direction.Axis.X)); }
    }

    /** Hives on two shelves under a lean-to, open to the sun, a strip of flowers before them. */
    private void bees() {
        int zb = d - 2;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, B("grass_block"));
        for (int x = 1; x < w - 1; x++) for (int y = 0; y < 4; y++) k.set(x, y, zb, y == 0 ? l.stone.at(x, y, zb) : l.boards.at(x, y, zb));
        for (int x : new int[]{1, w - 2}) for (int y = 0; y < 3; y++) { k.set(x, y, 1, l.post); k.set(x, y, zb, l.post); }
        for (int x = 1; x < w - 1; x++) k.set(x, 3, 1, Frame.log(l.post, Direction.Axis.X));
        Roof r = new Roof(0, 0, w - 1, d - 1, 3, 1, 0).slope(Direction.NORTH, 1);
        if (l.flat) for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, 4, z, bottom(l.infillSlab)); else f.roofs(l.tile, r);
        for (int x = 2; x < w - 2; x++) {
            k.put(x, 0, zb - 1, l.p.dressed());
            BlockState hive = facing(B(k.h(x, 1, 2) < 0.75 ? "beehive" : "bee_nest"), Direction.NORTH);
            if (k.h(x, 1, 1) < 0.85) k.put(x, 1, zb - 1, hive);
        }
        for (int x = 1; x < w - 1; x++) if (k.chance(0.8) && k.free(x, 0, 0)) k.set(x, 0, 0, B(k.pick("cornflower", "oxeye_daisy", "allium", "azure_bluet", "dandelion")));
        k.put(1, 0, 0, Frame.AIR);
    }
}
