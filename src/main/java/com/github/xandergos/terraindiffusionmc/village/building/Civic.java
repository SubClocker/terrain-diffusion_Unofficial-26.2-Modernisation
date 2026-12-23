package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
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

/** Public buildings: the village hall over its arcade, the inn round a yard, the toll house, the tower house, market hall and stalls, wells. */
final class Civic {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Yard yard;
    /** Stair and slab that go with the squared stones of arches. */
    private final BlockState mould;
    private final boolean dry;

    private Civic(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.yard = new Yard(sh);
        this.dry = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA;
        this.mould = dry || l.t == Tradition.STEPPE ? B(Look.name(l.infillSlab).replace("_slab", "_stairs")) : l.p.dressedStairs();
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Civic b = new Civic(new Kit(s, c));
        switch (s.type()) {
            case VILLAGE_HALL -> b.hall();
            case INN -> b.inn();
            case TOLL_HOUSE -> b.toll();
            case TOWER_HOUSE -> b.tower();
            case MARKET_HALL -> b.market();
            case MARKET_STALL -> b.stall();
            default -> b.well();
        }
        b.yard.garden();
        b.k.flush();
    }

    private Paint pillar() { return dry || l.t == Tradition.STEPPE ? l.infill : l.quoin; }

    /** Round-headed openings between pillars along a face, {@code high} rows of them, solid above up to row {@code y1}. */
    private void arcade(Face a, int[] ps, int high, int y1, boolean ends) {
        Paint p = pillar();
        for (int i = ends ? 0 : 1; i < (ends ? a.n : a.n - 1); i++) for (int y = 0; y <= y1; y++) {
            if (Frame.has(ps, i) || y >= high) a.paint(i, y, p);
            else a.set(i, y, 0, Frame.AIR);
        }
        for (int j = 0; j + 1 < ps.length; j++) if (ps[j + 1] - ps[j] > 2) {
            a.set(ps[j] + 1, high - 1, 0, stair(mould, Direction.WEST, true));
            a.set(ps[j + 1] - 1, high - 1, 0, stair(mould, Direction.EAST, true));
        }
    }

    // ================================================================================================= village hall

    /** Arcade to the square with the archive behind it, the council room above; one high storey behind columns on the steppe and in the grasslands. */
    private void hall() {
        int w = k.w, d = k.d, c = w / 2;
        boolean tall = l.t != Tradition.STEPPE && l.t != Tradition.SAVANNA;
        Box b = new Box(1, 2, w - 2, d - 2);
        int ground = 4, first = 5, plate = tall ? 9 : 5;
        f.floor(new Box(0, 1, w - 1, d - 1), -1, f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 18));
        for (int x = 1; x < w - 1; x++) k.set(x, -1, 2, l.p.dressed());
        f.hollow(b, 0, plate);
        Box room = new Box(1, 5, w - 2, d - 2);
        List<Box> all = List.of(room);
        Wall below = dry || l.t == Tradition.STEPPE ? l.single : Wall.STONE;
        sh.storey(room, all, 0, tall ? ground - 1 : plate - 1, below, false);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {   // the arcade's ends are arches too
            Face a = f.face(new Box(1, 2, w - 2, 5), q);
            for (int i = 1; i < a.n - 1; i++) for (int y = 0; y < ground; y++) a.set(i, y, 0, y == ground - 1 ? stair(mould, i == 1 ? Direction.WEST : Direction.EAST, true) : Frame.AIR);
        }
        Face front = f.face(b, Direction.NORTH), wall = f.face(room, Direction.NORTH);
        int[] ps = {0, 4, 9, 13};
        ps[3] = front.n - 1;
        ps[2] = front.n - 1 - ps[1];
        arcade(front, front.n == 13 ? new int[]{0, 4, 8, 12} : ps, ground, ground, true);
        for (int i = 2; i < wall.n - 2; i++) if (Math.abs(i - wall.n / 2) == 3 || Math.abs(i - wall.n / 2) == 5 && wall.n > 13) { wall.set(i, 1, 0, l.pane); wall.set(i, 2, 0, l.pane); }
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) { Face a = f.face(room, q); for (int i = 2; i < a.n - 2; i += 3) a.set(i, 2, 0, l.bars); }
        // the double door
        int m = wall.n / 2;
        wall.set(m, 2, 0, below == Wall.STONE ? l.p.dressed() : l.infill.at(0, 2, 0));
        f.door(wall, m, 0, l.door, false);
        for (int s = -1; s <= 1; s += 2) { wall.put(m + s, 1, 1, facing(B("wall_torch"), Direction.NORTH)); }
        if (tall) {
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) if (b.inside(x, z)) k.set(x, ground, z, l.floorUp.at(x, ground, z));
            for (Direction q : Frame.SIDES) if (q != Direction.NORTH) sh.course(f.face(b, q), ground);
            Wall up = l.above == Wall.BOARDS && l.t == Tradition.COAST ? Wall.PLASTER : l.above;
            sh.storey(b, List.of(b), first, plate - 1, up, true);
            for (Direction q : Frame.SIDES) sh.course(f.face(b, q), plate);
            if (l.flat) sh.flat(b, List.of(), plate, false);
            else {
                boolean hip = l.hip > 0;
                sh.cover(plate + 1, true, new Shell.Part(b, true, hip, 1, 1));
                sh.ceiling(b, plate);
                if (l.pitch == 2) sh.gableWindows(b, plate + 1);
            }
            // balcony for proclamations over the middle arch
            for (int x = c - 2; x <= c + 2; x++) { k.set(x, ground, 1, top(l.boardSlab)); k.set(x, first, 1, l.fence); }
            for (int s = -1; s <= 1; s += 2) front.put(c + 2 * s - 1, ground - 1, 1, stair(l.bracket, Direction.SOUTH, true));
            for (int i = m - 1; i <= m + 1; i++) for (int y = first; y < first + 3; y++) if (Kit.isShutter(front.at(i, y, 1)) || Math.abs(i - m) == 0) front.set(i, y, 1, Frame.AIR);
            front.set(m, first + 2, 0, l.above == Wall.MUD ? l.infill.at(0, 0, 0) : Frame.log(l.post, Direction.Axis.X));
            for (int s = -1; s <= 1; s += 2) if (l.above != Wall.MUD) for (int y = first; y < plate; y++) front.set(m + s, y, 0, y == first + 1 || y == first + 2 ? l.pane : l.post);
            f.door(front, m, first, l.door, false);
            for (int s = -1; s <= 1; s += 2) if (k.free(c + 2 * s, first + 2, 1) || Kit.isShutter(k.at(c + 2 * s, first + 2, 1))) k.set(c + 2 * s, first + 2, 1, facing(B(l.cloth + "_wall_banner"), Direction.NORTH));
        } else {
            if (l.flat) sh.flat(b, List.of(), plate, false);
            else { sh.cover(plate + 1, false, new Shell.Part(b, true, l.hip > 0.5, 1, 1)); sh.ceiling(b, plate); }
        }
        // a clock or bell turret on the ridge
        if (!l.flat && k.chance(0.7)) {
            int cz = (b.z0() + b.z1()) / 2, g = k.roofTopY(c, cz);
            for (int y = g - 1; y <= g + 3; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                boolean corner = x != 0 && z != 0, mid = x == 0 && z == 0;
                if (mid) k.set(c, y, cz, y <= g ? l.board : Frame.AIR);
                else k.set(c + x, y, cz + z, corner ? l.post : y <= g + 1 ? l.boards.at(c, y, cz) : y == g + 2 ? l.fence : l.board);
            }
            k.set(c, g + 3, cz, l.board);
            k.set(c, g + 2, cz, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
            f.roofs(l.tile, new Roof(c - 2, cz - 2, c + 2, cz + 2, g + 4, l.pitch, 0, Frame.SIDES));
            k.set(c, k.roofTopY(c, cz) + 1, cz, B("lightning_rod"));
        }
        for (int i = 0; i < 2; i++) k.set(i == 0 ? 3 : w - 4, ground - 1, 3, hanging(B("lantern")));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        // ---- inside
        Box ri = room.grow(-1);
        if (tall) {
            int sx = ri.x0() + 4, sz = ri.z1();
            f.flight(sx, 0, sz, Direction.WEST, 5, l.boardStair, l.board);
            for (int j = 0; j < 4; j++) k.set(sx - j, first, sz - 1, l.fence);
            k.set(sx, first, sz, l.fence);
            Room r = in.room(ri, 0, ground, new int[]{sx + 1, sz}, new int[]{c, ri.z0()});
            office(r);
            Room u = in.room(b.grow(-1), first, plate, new int[]{sx - 4, sz - 1}, new int[]{sx - 4, sz}, new int[]{c, b.z0() + 1});
            council(u, c, b.z0() + 3, b.z1() - 2);
        } else {
            Room r = in.room(ri, 0, plate, new int[]{c, ri.z0()});
            office(r);
            council(r, c, ri.z0() + 2, ri.z1() - 1);
        }
    }

    private void office(Room r) {
        int[] a = r.wallSpot(Direction.EAST), b;
        if (a != null) r.job(a[0], a[1], facing(B("lectern"), Direction.WEST), "librarian");
        b = r.wallSpot(Direction.WEST);
        if (b != null) r.job(b[0], b[1], B("cartography_table"), "cartographer");
        for (int i = 0; i < 3; i++) if (r.against(Direction.EAST, B("bookshelf"))) continue;
        r.anywhere(B("chest"));
        r.anywhere(B("bookshelf"));
        in.lamps(r);
    }

    /** A long table with seats on both sides. */
    private void council(Room r, int c, int z0, int z1) {
        for (int z = z0 + 1; z < z1; z++) {
            if (r.put(c, z, l.fence)) r.on(c, z, B(z % 2 == 0 ? l.cloth + "_carpet" : Look.name(l.plate)));
            r.put(c - 1, z, stair(l.boardStair, Direction.WEST, false));
            r.put(c + 1, z, stair(l.boardStair, Direction.EAST, false));
        }
        r.anywhere(B("bookshelf"));
        r.anywhere(B("chiseled_bookshelf"));
        r.anywhere(k.flowerPot());
        in.lamps(r);
    }

    // ================================================================================================= inn

    /** The house at the road with a coach gate beside it, a yard with a well behind, the stable along one side. */
    private void inn() {
        int w = k.w, d = k.d;
        boolean left = k.chance(0.5), big = w > 17;
        int gate = 5, hw = w - gate, hd = big ? 12 : 10, hx = left ? 0 : gate;
        yard.paving(0, hd - 1, w - 1, d - 1);
        yard.paving(left ? hw : 0, 0, left ? w - 1 : gate - 1, hd - 1);
        k.view(hx, 0, hw, hd, Direction.NORTH, () -> {
            House h = new House(sh);
            h.plain = true;
            h.front = 1;
            h.draw();
        });
        int gx = left ? hw + 1 : 1;
        // the gate: two leaves under a little roof, wall to the house
        yard.wall(left ? hw - 1 : 0, 1, left ? w - 1 : gate, 1, 3);
        yard.gate(gx, 1);
        yard.wall(left ? w - 1 : 0, 2, left ? w - 1 : 0, d - 1, 2);
        yard.wall(0, d - 1, w - 1, d - 1, 2);
        if (left) yard.wall(0, hd, 0, d - 1, 2); else yard.wall(w - 1, hd, w - 1, d - 1, 2);
        int sw = d - hd, sd = big ? 10 : 9;   // the stable stands behind the house, open to the yard
        k.view(left ? 0 : w - sd, hd, sd, sw, left ? Direction.EAST : Direction.WEST, () -> Farm.part(sh, BuildingType.STABLE));
        int yx = left ? w - 4 : 3;
        yard.well(yx, d - 4);
        if (big) yard.arbour(left ? sd + 2 : w - sd - 6, d - 5, left ? sd + 5 : w - sd - 3, d - 3);
        yard.woodpile(left ? w - 2 : 1, 4, 3, left ? Direction.WEST : Direction.EAST);
        k.put(left ? w - 2 : 1, 0, hd - 1, Inside.barrel());
        k.put(left ? w - 2 : 1, 0, hd, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        for (int i = 1; i < 6; i++) {   // a torch on the house wall by the yard
            int x = left ? hw - i : gate - 1 + i, back = left ? x - 1 : x + 1;
            if (!Kit.full(k.at(back, 2, hd - 4))) continue;
            k.put(x, 2, hd - 4, facing(B("wall_torch"), left ? Direction.EAST : Direction.WEST));
            break;
        }
        k.doorAt(gx, 0, BuildingCatalogue.DOOR_CART);
        sh.sign(f.new Face(hx + (left ? hw - 2 : 1), 1, 1, Direction.NORTH), 0, 4);
    }

    // ================================================================================================= toll house

    /** A small square house under a pyramid roof with a window for the takings and a bench to wait on. */
    private void toll() {
        int w = k.w, c = w / 2;
        Box b = new Box(1, 1, w - 2, k.d - 2);
        Wall q = l.single == Wall.LIME || l.single == Wall.MUD || l.single == Wall.LOGS ? l.single : k.chance(0.6) ? Wall.STONE : l.single;
        sh.simple(b, 4, q, true, true, 1, l.t != Tradition.HIGHLAND && l.t != Tradition.BOREAL, true);
        boolean left = k.chance(0.5);
        Face a = f.face(b, Direction.NORTH);
        int di = left ? 1 : a.n - 2, wi = a.n - 1 - di;
        sh.door(a, di, !left);
        for (int y = 1; y < 3; y++) a.set(wi, y, 0, y == 1 ? Frame.AIR : l.bars);   // the paying window
        a.set(wi, 1, 0, l.trap.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, false).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM));
        for (int s = -1; s <= 1; s++) if (Kit.isShutter(a.at(wi + s, 1, 1))) for (int y = 1; y < 3; y++) a.set(wi + s, y, 1, Frame.AIR);
        a.put(a.n / 2, 2, 1, facing(B("wall_torch"), Direction.NORTH));
        k.put(b.x0() - 1, 0, 2, stair(l.boardStair, Direction.EAST, false));
        Room r = in.room(b.grow(-1), 0, 4, new int[]{a.px(wi, -1), 2});
        in.hearth(r, r.x0 + (left ? r.nx - 1 : 0), r.z0 + 1, left ? Direction.EAST : Direction.WEST, 4);
        r.beds(k.s.type().beds(k.s.variant()));
        r.anywhere(B("chest"));
        r.lamp();
    }

    // ================================================================================================= tower house

    /** The mountain clans' house: a tall slender tower with a crown of arched machicolations, a low house against its foot. */
    private void tower() {
        int w = k.w, d = k.d, high = 3;
        boolean left = k.chance(0.5);
        Box house = new Box(1, 1, w - 2, 7), t = left ? new Box(1, 7, 6, d - 1) : new Box(w - 7, 7, w - 2, d - 1);
        yard.grass(0, 8, w - 1, d - 1);
        Wall q = l.single == Wall.LOGS && k.chance(0.5) ? Wall.LOGS : dry || l.t == Tradition.STEPPE ? l.single : Wall.STONE;
        sh.simple(house, high, q, true, true, 1, false, true);
        Face front = f.face(house, Direction.NORTH);
        int di = left ? 3 : front.n - 4;
        sh.door(front, di, false);
        // the tower: battered foot, four floors
        int[] floors = {4, 8, 12};
        int crown = 15;
        for (int y = -1; y <= crown + 1; y++) for (int x = t.x0(); x <= t.x1(); x++) for (int z = t.z0(); z <= t.z1(); z++) {
            boolean wall = !t.inside(x, z), corner = (x == t.x0() || x == t.x1()) && (z == t.z0() || z == t.z1());
            boolean floor = y == -1 || y == floors[0] || y == floors[1] || y == floors[2];
            k.set(x, y, z, wall ? (corner ? l.quoin : l.stone).at(x, y, z) : floor ? l.board : Frame.AIR);
        }
        for (Direction s : Frame.SIDES) {
            Face a = f.face(t, s);
            for (int y : new int[]{6, 10}) a.set(y == 6 ? 2 : 3, y, 0, l.bars);
            for (int i = 0; i < a.n; i++) {   // the crown stands out on little arches
                a.put(i, crown - 2, 1, i % 2 == 0 ? stair(l.stoneStair, Direction.SOUTH, true) : Frame.AIR);
                a.put(i, crown - 1, 1, l.stone.at(a.px(i, 1), crown - 1, a.pz(i, 1)));
                a.put(i, crown, 1, i % 2 == 0 ? l.stone.at(a.px(i, 1), crown, a.pz(i, 1)) : l.bars);
                a.put(i, crown + 1, 1, l.stone.at(a.px(i, 1), crown + 1, a.pz(i, 1)));
                for (int y = crown - 1; y <= crown + 1; y++) if (i > 0 && i < a.n - 1) a.set(i, y, 0, Frame.AIR);
            }
            for (int i : new int[]{-1, a.n}) for (int y = crown - 1; y <= crown + 1; y++) a.put(i, y, 1, l.stone.at(a.px(i, 1), y, a.pz(i, 1)));
            for (int i = 1; i < a.n - 1; i++) a.set(i, crown - 2, 0, l.stone.at(a.px(i, 0), crown - 2, a.pz(i, 0)));
        }
        Box top = new Box(Math.max(0, t.x0() - 1), t.z0() - 1, Math.min(w - 1, t.x1() + 1), d - 1);
        for (int x = top.x0(); x <= top.x1(); x++) for (int z = top.z0(); z <= top.z1(); z++) if (k.free(x, crown - 2, z) && t.in(x, z)) k.set(x, crown - 2, z, l.board);
        for (int x = top.x0(); x <= top.x1(); x++) for (int z = top.z0(); z <= top.z1(); z++) if (t.in(x, z)) k.set(x, crown - 2, z, t.inside(x, z) ? l.board : l.stone.at(x, crown - 2, z));
        f.roofs(l.tile, new Roof(top.x0(), top.z0(), top.x1(), top.z1(), crown + 2, 1, 0, Direction.WEST, Direction.EAST));
        f.upToRoof(f.face(top, Direction.NORTH), crown + 2, l.stone, l.stoneSlab);
        f.upToRoof(f.face(top, Direction.SOUTH), crown + 2, l.stone, l.stoneSlab);
        // way from the house into the tower, ladders between its floors on the back wall
        int wx = t.x0() + 2;
        Face inner = f.new Face(wx, 7, 1, Direction.NORTH);
        f.door(inner, 0, 0, l.door, false);
        inner.set(0, 2, 0, l.p.dressed());
        int lx = t.x1() - 1, lz = t.z1() - 1;
        for (int y = 0; y < crown - 1; y++) k.set(lx, y, lz, facing(B("ladder"), Direction.NORTH));
        // rooms
        Room h = in.room(house.grow(-1), 0, high, new int[]{wx, 6});
        in.hearth(h, left ? house.x1() - 1 : house.x0() + 1, 3, left ? Direction.EAST : Direction.WEST, high);
        int want = k.s.type().beds(k.s.variant());
        want -= h.beds(want);
        in.hall(h, false);
        Box ti = t.grow(-1);
        Room g = in.room(ti, 0, 4, new int[]{lx, lz - 1}, new int[]{wx, ti.z0()});
        in.stores(g);
        for (int i = 0; i < 3; i++) {
            Room r = in.room(ti, floors[i] + 1, i < 2 ? floors[i + 1] : crown + 2, new int[]{lx, lz - 1}, new int[]{lx, lz});
            r.cell[lx - r.x0][lz - r.z0] = 1;
            if (want > 0) want -= r.beds(want);
            r.anywhere(i == 0 ? B("chest") : Inside.barrel());
            if (i < 2) r.lamp(ti.x0() + 1, ti.z0() + 1); else r.put(ti.x0(), ti.z0(), B("lantern"));
        }
        yard.woodpile(left ? w - 2 : 1, 9, 3, left ? Direction.WEST : Direction.EAST);
        k.doorAt(front.px(di, 1), 0, BuildingCatalogue.DOOR_FRONT);
    }

    // ================================================================================================= market

    /** Covered market: a hipped roof on posts or arches, goods on tables along the middle, lamps in the rafters. */
    private void market() {
        int w = k.w, d = k.d, c = w / 2;
        boolean arches = dry || l.t == Tradition.STEPPE || (l.t == Tradition.COAST || l.t == Tradition.INLAND) && k.chance(0.5);
        Box b = new Box(1, 1, w - 2, d - 2);
        int high = 4;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, b.in(x, z) ? f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 30).at(x, -1, z) : l.p.rubble());
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            int[] ps = Frame.posts(a.n, 4);
            if (arches) { arcade(a, ps, high, high, true); continue; }
            for (int i = 0; i < a.n; i++) a.set(i, high, 0, Frame.log(l.post, Direction.Axis.X));
            for (int i : ps) {
                a.set(i, 0, 0, l.p.dressed());
                for (int y = 1; y < high; y++) a.set(i, y, 0, l.post);
                for (int s = -1; s <= 1; s += 2) if (i + s > 0 && i + s < a.n - 1) a.set(i + s, high - 1, 0, stair(l.boardStair, s < 0 ? Direction.EAST : Direction.WEST, true));
            }
        }
        if (l.flat) sh.flat(b, List.of(), high, false);
        else sh.cover(high + 1, false, new Shell.Part(b, false, l.hip > 0, 1, 1));
        for (int z = b.z0() + 2; z < b.z1(); z += 4) {   // tie beams carry the lamps
            if (!l.flat) for (int x = b.x0() + 1; x < b.x1(); x++) k.set(x, high, z, Frame.log(l.post, Direction.Axis.X));
            k.set(c, high - 1, z, hanging(B("lantern")));
        }
        // tables along the middle with a way through every few steps
        for (int z = b.z0() + 2; z <= b.z1() - 2; z++) {
            if ((z - b.z0()) % 4 == 0) continue;
            for (int x : w > 9 ? new int[]{c - 2, c + 2} : new int[]{c}) {
                k.set(x, 0, z, (z & 1) == 0 ? top(l.boardSlab) : stair(l.boardStair, Direction.NORTH, true));
                if (k.h(x, 3, z) < 0.75) k.set(x, 1, z, ware(x, z));
            }
        }
        k.set(b.x0() + 1, 0, b.z0() + 1, Inside.barrel());
        k.set(b.x1() - 1, 0, b.z1() - 1, Inside.barrel());
        k.set(b.x1() - 1, 1, b.z1() - 1, Inside.barrel());
        k.set(b.x1() - 1, 0, b.z0() + 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 3));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Something to sell that stands on a table. */
    private BlockState ware(int x, int z) {
        int kind = k.r.nextInt(9);
        return switch (kind) {
            case 0 -> B("decorated_pot");
            case 1 -> B("honeycomb_block");
            case 2 -> facing(B("barrel"), Direction.NORTH);
            case 3 -> B("melon");
            case 4 -> B("pumpkin");
            case 5 -> B(k.pick("red", "blue", "yellow", "green", "white", "orange") + "_carpet");
            case 6 -> B("hay_block");
            case 7 -> B(k.pick("candle", "white_candle", "yellow_candle")).trySetValue(BlockStateProperties.CANDLES, 4);
            default -> facing(B(k.pick("white_wool", "light_gray_wool", "brown_wool")), Direction.NORTH);
        };
    }

    /** A stall: counter with wares under a striped awning on four poles. */
    private void stall() {
        int w = k.w, d = k.d;
        String[] stripes = k.pick(new String[]{"red", "white"}, new String[]{"blue", "white"}, new String[]{"green", "white"}, new String[]{"yellow", "white"}, new String[]{"orange", "brown"}, new String[]{"light_gray", "white"});
        boolean cloth = k.chance(0.75);
        for (int x : new int[]{0, w - 1}) for (int z : new int[]{0, d - 1}) for (int y = 0; y < (z == 0 ? 2 : 3); y++) k.set(x, y, z, l.fence);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {   // the awning falls to the front
            int y = z == 0 ? 2 : 3;
            BlockState s = cloth ? B(stripes[x & 1] + "_wool") : null;
            if (z == 1 && d > 2) { k.set(x, 2, z, cloth ? null : null); }
            k.set(x, y, z, cloth ? z == 0 ? s : B(stripes[x & 1] + "_carpet") : bottom(l.boardSlab));
            if (cloth && z > 0) k.set(x, 2, z, x == 0 || x == w - 1 || z == d - 1 ? z == d - 1 && (x == 0 || x == w - 1) ? l.fence : top(l.boardSlab) : top(l.boardSlab));
        }
        for (int x = 1; x < w - 1; x++) { k.set(x, 0, 0, x == 1 ? Inside.barrel() : top(l.boardSlab)); k.set(x, 1, 0, x == 1 && w > 3 ? Inside.barrel() : ware(x, 0)); }
        k.set(0, 0, 1, facing(B("barrel"), Direction.NORTH));
        if (w > 3) { k.set(w - 1, 0, 1, B(k.pick("hay_block", "melon", "pumpkin", "composter"))); }
        k.set(w / 2, 1, d - 1, Frame.AIR);
        if (w > 3) k.set(w / 2 + 1, 1, 1, hanging(B("lantern")));
    }

    // ================================================================================================= wells

    /** Village wells: a roofed ring, a sweep on the steppe, a domed cistern in the desert, a fountain on richer squares. */
    private void well() {
        int w = k.w, c = w / 2;
        for (int x = 0; x < w; x++) for (int z = 0; z < k.d; z++) k.set(x, -1, z, l.p.dressed());
        if (w < 5) { small(); return; }
        if (l.t == Tradition.STEPPE && k.chance(0.7)) { sweep(); return; }
        if (l.t == Tradition.DESERT) { cistern(); return; }
        if (k.chance(l.t == Tradition.INLAND || l.t == Tradition.COAST || l.t == Tradition.WET_HILLS ? 0.6 : 0.3)) { fountain(); return; }
        // a big roofed well with a step round it
        for (int x = 0; x < w; x++) for (int z = 0; z < w; z++) {
            boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == w - 1), rim = x == 0 || z == 0 || x == w - 1 || z == w - 1;
            if (rim && !corner) k.set(x, 0, z, bottom(l.p.dressedSlab()));
        }
        ring(c, c);
        for (int x : new int[]{0, w - 1}) for (int z : new int[]{0, w - 1}) { k.set(x, 0, z, l.p.dressed()); for (int y = 1; y < 3; y++) k.set(x, y, z, l.post); }
        for (int i = 0; i < w; i++) { for (int z : new int[]{0, w - 1}) k.set(i, 3, z, Frame.log(l.post, Direction.Axis.X)); if (i > 0 && i < w - 1) for (int x : new int[]{0, w - 1}) k.set(x, 3, i, Frame.log(l.post, Direction.Axis.Z)); }
        if (l.flat) for (int x = 0; x < w; x++) for (int z = 0; z < w; z++) k.set(x, 4, z, bottom(l.infillSlab));
        else f.roofs(l.tile, new Roof(0, 0, w - 1, w - 1, 4, l.pitch, 0, Frame.SIDES));
        for (int x = 1; x < w - 1; x++) k.set(x, 3, c, Frame.log(l.post, Direction.Axis.X));
        k.set(c, 2, c, B("iron_chain"));
        k.set(c, 1, c, B("iron_chain"));
        k.set(c - 1, 2, c, hanging(B("lantern")));
    }

    /** The shaft: water a few blocks down between squared stones, a low wall round it. */
    private void ring(int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            boolean mid = i == 0 && j == 0;
            for (int y = -4; y < 0; y++) k.set(x + i, y, z + j, mid ? y == -1 ? Frame.AIR : B("water") : l.stone.at(x + i, y, z + j));
            if (!mid) k.set(x + i, 0, z + j, i != 0 && j != 0 ? l.p.dressed() : l.p.dressedWall());
        }
    }

    private void small() {
        ring(1, 1);
        for (int s = 0; s <= 2; s += 2) { k.set(s, 0, 1, l.p.dressed()); k.set(s, 1, 1, l.fence); k.set(s, 2, 1, l.fence); }
        k.set(1, 2, 1, Frame.log(l.post, Direction.Axis.X));
        k.set(1, 1, 1, B("iron_chain"));
        if (l.flat) { for (int x = 0; x < 3; x++) k.set(x, 3, 1, bottom(l.infillSlab)); return; }
        for (int x = 0; x < 3; x++) { k.set(x, 3, 1, bottom(l.tile.slab().at(x, 3, 1))); for (int z = 0; z <= 2; z += 2) k.set(x, 2, z, top(l.tile.slab().at(x, 2, z))); }
    }

    /** Draw-well with a long sweep on a forked post. */
    private void sweep() {
        ring(1, 2);
        for (int y = 0; y < 5; y++) k.set(4, y, 2, y < 4 ? l.log : l.fence);
        k.set(3, 5, 2, top(l.boardSlab));
        k.set(2, 6, 2, bottom(l.boardSlab));
        k.set(1, 6, 2, top(l.boardSlab));
        k.set(4, 5, 2, Frame.log(l.log, Direction.Axis.X));
        for (int y = 1; y < 6; y++) k.set(1, y, 2, y == 1 ? hanging(B("lantern")) : B("iron_chain"));
        k.set(4, 0, 4, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        k.set(3, 0, 4, stair(l.boardStair, Direction.SOUTH, false));
    }

    /** Cistern: a shaft under a small dome on four pillars. */
    private void cistern() {
        ring(2, 2);
        for (int x : new int[]{0, 4}) for (int z : new int[]{0, 4}) for (int y = 0; y < 3; y++) k.set(x, y, z, l.infill.at(x, y, z));
        for (Direction q : Frame.SIDES) {
            Face a = f.face(new Box(0, 0, 4, 4), q);
            for (int i = 0; i < 5; i++) a.set(i, 3, 0, l.infill.at(i, 3, 0));
            a.set(1, 2, 0, stair(mould, Direction.WEST, true));
            a.set(3, 2, 0, stair(mould, Direction.EAST, true));
        }
        f.dome(2, 2, 2.3, 4, 0.9, new Frame.Cover(Frame.plain(l.infillSlab), Frame.plain(mould), l.infill, l.infillSlab));
        k.set(2, 2, 2, B("iron_chain"));
        k.set(2, 1, 2, B("iron_chain"));
        k.set(2, 3, 2, B("iron_chain"));
        k.set(1, 2, 2, Frame.AIR);
    }

    /** A basin with a column that pours on all sides, or a wall fountain with a trough. */
    private void fountain() {
        BlockState d = l.p.dressed();
        if (k.chance(0.5)) {
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
                boolean rim = x == 0 || z == 0 || x == 4 || z == 4, corner = (x == 0 || x == 4) && (z == 0 || z == 4);
                k.set(x, 0, z, corner ? bottom(l.p.dressedSlab()) : rim ? stair(l.p.dressedStairs(), x == 0 ? Direction.EAST : x == 4 ? Direction.WEST : z == 0 ? Direction.SOUTH : Direction.NORTH, false) : B("water"));
            }
            k.set(2, 0, 2, d);
            k.set(2, 1, 2, l.p.dressedWall());
            k.set(2, 2, 2, d);
            k.set(2, 3, 2, B("lantern"));
            return;
        }
        for (int x = 0; x < 5; x++) for (int y = 0; y < 4; y++) k.set(x, y, 3, y == 3 ? x == 2 ? d : stair(l.p.dressedStairs(), x < 2 ? Direction.EAST : Direction.WEST, false) : x == 0 || x == 4 ? d : l.stone.at(x, y, 3));
        k.set(0, 3, 3, bottom(l.p.dressedSlab()));
        k.set(4, 3, 3, bottom(l.p.dressedSlab()));
        k.set(2, 4, 3, bottom(l.p.dressedSlab()));
        for (int x = 1; x < 4; x++) k.set(x, 0, 2, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        k.set(0, 0, 2, stair(l.p.dressedStairs(), Direction.SOUTH, false));
        k.set(4, 0, 2, stair(l.p.dressedStairs(), Direction.SOUTH, false));
        k.set(2, 1, 2, facing(B("tripwire_hook"), Direction.NORTH));
        k.set(1, 2, 2, facing(B("wall_torch"), Direction.NORTH));
        k.set(3, 2, 2, facing(B("wall_torch"), Direction.NORTH));
        for (int x = 0; x < 5; x++) k.set(x, 0, 4, stair(l.boardStair, Direction.NORTH, false));
    }
}
