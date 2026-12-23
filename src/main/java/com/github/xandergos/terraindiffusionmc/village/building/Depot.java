package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Wing;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Warehouses of a quay: high ones with a loading door on every floor under a hoist, some over an arcade; long low ones with one gable
 * beside the other, each with its cart door; sheds behind a loading porch. Goods stand in rows with a way between them.
 */
final class Depot {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d;
    private final boolean left, jl, jr;
    private final String[] trade;

    private Depot(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.w = k.w;
        this.d = k.d;
        this.left = k.roll(451) < 0.5;
        this.jl = k.s.joinLeft();
        this.jr = k.s.joinRight();
        String[][] t = {{"barrel", "barrel", "hay_block"}, {"white_wool", "brown_wool", "barrel"}, {"barrel", "dried_kelp_block", "barrel"}, {"barrel", l.p.arid() ? "melon" : "pumpkin", "barrel"}, {"stripped_oak_wood", "barrel", "spruce_planks"}, {"hay_block", "hay_block", "barrel"}};
        this.trade = t[(int) (k.roll(580) * t.length)];
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Depot h = new Depot(new Shell(new Kit(s, canvas)));
        double q = h.k.roll(581);
        boolean joined = h.jl || h.jr, wide = h.w >= 13 && !joined;
        double old = h.w >= 9 && h.w <= 13 && !h.l.flat ? 0.2 : 0;
        if (q < old) { Industry.draw(s, canvas); return; }
        h.sh.rhythm = (int) (4 * h.k.roll(452));
        h.k.stage(2);
        double low = joined ? 0 : wide ? 0.75 : switch (h.l.t) { case TROPICS, SAVANNA, STEPPE -> 0.5; case BOREAL, NORTH_COAST, DESERT -> 0.3; default -> 0.15; };
        if ((q - old) / (1 - old) < low) h.low(); else h.high();
        h.k.stage(30);
        new Yard(h.sh).garden();
        h.k.flush();
    }

    // ================================================================================================= high

    /** Two to four floors with loading doors one above another. */
    private void high() {
        boolean slim = w < 9;
        int floors = w - (jl || jr ? 1 : 2) < 7 ? 2 : slim ? k.roll(582) < 0.5 ? 3 : 2 : k.roll(582) < 0.25 ? 3 : 2, up = 4;
        Box b = new Box(jl ? 0 : 1, 1, w - 1 - (jr ? 0 : 1), d - 2);
        boolean arcade = !slim && d >= 13 && k.roll(583) < switch (l.t) { case COAST, INLAND, DESERT -> 0.5; case TROPICS, WET_HILLS -> 0.3; default -> 0.1; };
        Wall low = l.single == Wall.MUD || l.single == Wall.LIME ? l.single : l.t == Tradition.TROPICS || l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST ? k.roll(584) < 0.65 ? Wall.BOARDS : Wall.STONE : Wall.STONE;
        double q = k.roll(585);
        Wall over = l.single == Wall.MUD || l.single == Wall.LIME ? low : q < 0.4 ? low : l.above == Wall.PLASTER || l.above == Wall.BRICK || l.above == Wall.LOGS ? l.above : Wall.BOARDS;
        List<Box> all = List.of(b);
        int plate = up * floors - 1 + (floors == 2 ? 0 : 0), ground = arcade ? 4 : 1;
        f.floor(b, -1, l.stone);
        f.hollow(b, 0, plate);
        Box g = new Box(b.x0(), ground, b.x1(), b.z1());
        sh.storey(g, List.of(g), 0, up - 1, low, false);
        for (int j = 1; j < floors; j++) sh.storey(b, all, j * up, Math.min(plate - 1, j * up + up - 1), over, false);
        for (Direction s : Frame.SIDES) { for (int j = 1; j < floors; j++) if (over != low && j == 1) sh.course(f.face(b, s), up - 1); sh.plate(f.face(b, s), plate, over); }
        for (int j = 1; j < floors; j++) for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) k.set(x, j * up - 1, z, z % 3 == 1 ? Frame.log(l.post, Direction.Axis.X) : l.board);
        double e = k.roll(586);
        boolean across = !slim && !jl && !jr && b.w() >= b.d() || (jl || jr) && k.roll(587) < 0.4;
        if (l.flat) sh.flat(b, List.of(), plate, false);
        else {
            sh.cover(plate + 1, false, new Shell.Part(b, across, across ? sh.ends() : e < 0.65 ? Shell.GABLE : e < 0.85 ? Shell.HALF : Shell.HIP, 1, 1));
            sh.ceiling(b, plate);
            if (l.pitch == 2) sh.gableWindows(b, plate + 1);
        }
        // ---- the front: arcade or cart door, loading doors, hoist
        Face a = f.face(b, Direction.NORTH), gf = f.face(g, Direction.NORTH);
        int m = a.n / 2;
        if (arcade) {
            int[] ps = Frame.posts(a.n, 4);
            Frame.Paint stone = low == Wall.MUD || low == Wall.LIME ? l.infill : l.quoin;
            for (int i = 0; i < a.n; i++) {
                a.paint(i, up - 1, stone);
                if (Frame.has(ps, i)) for (int y = 0; y < up - 1; y++) a.paint(i, y, stone);
                else if (Frame.has(ps, i - 1) != Frame.has(ps, i + 1)) a.set(i, up - 2, 0, stair(l.arch, Frame.has(ps, i - 1) ? Direction.WEST : Direction.EAST, true));
            }
            for (Direction s : new Direction[]{Direction.EAST, Direction.WEST}) if (!sh.party(s, b)) {
                Face o = f.face(new Box(b.x0(), 1, b.x1(), ground), s);
                for (int i = 1; i < o.n - 1; i++) { for (int y = 0; y < up - 1; y++) o.set(i, y, 0, Frame.AIR); o.paint(i, up - 1, stone); }
            } else for (int z = 1; z <= ground; z++) for (int y = 0; y < up; y++) k.set(s == Direction.EAST ? b.x1() : b.x0(), y, z, stone.at(s == Direction.EAST ? b.x1() : b.x0(), y, z));
            for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = 1; z < ground; z++) k.set(x, -1, z, l.p.dressed());
            for (int i = 2; i < a.n - 2; i += 4) if (k.free(b.x0() + i, up - 2, 2)) k.set(b.x0() + i, up - 2, 2, Kit.hanging(B("lantern")));
        }
        cart(gf, m, low);
        boolean pair = b.w() >= 11 && k.roll(588) < 0.5;
        for (int j = 1; j < floors; j++) for (int s : pair ? new int[]{-1, 1} : new int[]{0}) loading(a, pair ? m + 3 * s : m, j * up, over);
        hoist(a, pair ? m - 3 : m, plate, across);
        if (pair) hoist(a, m + 3, plate, true);
        int air = (int) (3 * k.roll(589));
        for (Direction s : Frame.SIDES) if (!sh.party(s, b)) {
            Face o = f.face(b, s);
            for (int j = arcade && s == Direction.NORTH ? 1 : 0; j < floors; j++) for (int i = 2; i < o.n - 2; i += air == 0 ? 4 : 3) {
                int y = j * up + 1;
                if (s == Direction.NORTH && (j > 0 && !pair && Math.abs(i - m) < 3 || pair && (Math.abs(i - m) == 3 || Math.abs(i - m) == 2 || Math.abs(i - m) == 4) || j == 0 && Math.abs(i - m) < 4)) continue;
                if (j == 0 && arcade && s != Direction.SOUTH && o.pz(i, 0) <= ground + 1) continue;
                if (!Kit.full(o.at(i, y, 0)) || !o.free(i, y, 1)) continue;
                o.set(i, y, 0, l.bars);
                if (air == 2) o.set(i, y + 1, 0, l.bars);
                if (air == 1 && Mass.timber(over) && j > 0) for (int c = -1; c <= 1; c += 2) if (Kit.full(o.at(i + c, y, 0))) o.put(i + c, y, 1, Kit.shutter(l.shutter, Direction.NORTH));
            }
        }
        // ---- stairs, turning from side to side
        Room[] rooms = new Room[floors];
        int[][] foot = new int[floors][], head = new int[floors][];
        for (int j = 0; j + 1 < floors; j++) {
            boolean side = left == (j % 2 == 0);
            int sx = side ? b.x0() + 1 : b.x1() - 1, sz = b.z1() - 1 - up, y = j * up;
            f.flight(sx, y, sz, Direction.SOUTH, up, l.boardStair, null);
            for (int z = sz; z < sz + up - 1; z++) { k.set(sx, y + up - 1, z, Frame.AIR); k.set(sx + (side ? 1 : -1), y + up, z, l.fence); }
            k.set(sx, y + up, sz - 1, l.fence);
            foot[j] = new int[]{sx, sz - 1};
            head[j + 1] = new int[]{sx, sz + up};
        }
        for (int j = 0; j < floors; j++) {
            Box r = j == 0 ? g : b;
            int[] h = head[j], o = foot[j];
            Room q2 = rooms[j] = in.room(r.grow(-1), j * up, j + 1 < floors ? j * up + up - 1 : plate, o, h, h == null ? null : new int[]{h[0], h[1] - 1}, h == null ? null : new int[]{h[0] + (h[0] < w / 2 ? 1 : -1), h[1] - 1}, h == null ? null : new int[]{h[0] + (h[0] < w / 2 ? 1 : -1), h[1]});
            for (int z = r.z0() + 1; z < r.z1(); z++) q2.keep(b.x0() + m, z);
            stack(q2, r, j);
            in.lamps(q2);
        }
        k.put(b.x0() + (left ? 0 : b.w() - 1), 0, 0, Inside.barrel());
        k.doorAt(b.x0() + m, 0, BuildingCatalogue.DOOR_CART);
        if (Mud.built(l)) new Mud(sh).paint(b);
    }

    /** A cart door three wide (two in a narrow house) with leaves thrown back. */
    private void cart(Face a, int m, Wall wall) {
        int o = a.n >= 7 ? 1 : 0;
        for (int i = m - o; i <= m + o; i++) { for (int y = 0; y < 3; y++) { a.set(i, y, 0, Frame.AIR); if (a.plot(i, 1) && !a.free(i, y, 1)) a.set(i, y, 1, Frame.AIR); } a.set(i, 3, 0, wall == Wall.STONE ? l.quoin.at(a.px(i, 0), 3, a.pz(i, 0)) : Frame.log(l.post, Direction.Axis.X)); }
        if (wall == Wall.STONE && o > 0) for (int s = -1; s <= 1; s += 2) a.set(m + s, 2, 0, stair(l.arch, s < 0 ? Direction.WEST : Direction.EAST, true));
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 3; y++) {
            int i = m + (o + 1) * s;
            if (i <= 0 || i >= a.n - 1) continue;
            if (wall == Wall.STONE) a.paint(i, y, l.quoin); else if (Mass.timber(wall)) a.set(i, y, 0, l.post);
            if (a.free(i, y, 1) && k.roll(590) < 0.6) a.put(i, y, 1, Kit.shutter(l.trap, Direction.NORTH));
        }
    }

    private void loading(Face a, int i, int y, Wall wall) {
        for (int s = -1; s <= 1; s++) for (int q = y; q < y + 3; q++) if (!a.free(i + s, q, 1)) a.set(i + s, q, 1, Frame.AIR);
        for (int q = y; q < y + 2; q++) a.set(i, q, 0, Frame.AIR);
        f.door(a, i, y, l.door, false);
        for (int s = -1; s <= 1; s += 2) for (int q = y; q < y + 3; q++) if (Mass.timber(wall) || wall == Wall.PLASTER || wall == Wall.BRICK) a.set(i + s, q, 0, l.post); else if (wall == Wall.STONE) a.paint(i + s, q, l.quoin);
        a.set(i, y - 1, 1, top(l.boardSlab));   // a sill to stand on
    }

    /** A beam under the gable with a chain and hook, or under a little hood of its own. */
    private void hoist(Face a, int i, int plate, boolean plain) {
        BlockState beam = Frame.log(l.post, Direction.Axis.Z);
        int y = plate;
        a.set(i, y, 0, beam);
        a.set(i, y, 1, beam);
        a.set(i, y - 1, 1, B("iron_chain"));
        if (plain || l.flat || k.roll(591) < 0.5) return;
        for (int s = -1; s <= 1; s++) if (a.free(i + s, y + 1, 1)) a.set(i + s, y + 1, 1, s == 0 ? l.board : stair(l.boardStair, s < 0 ? Direction.EAST : Direction.WEST, false));
    }

    // ================================================================================================= low

    /** One or more gables side by side, each a high room with a cart door; some behind a loading porch. */
    private void low() {
        Mass m = new Mass(sh);
        Wall wall = l.single == Wall.LATTICE ? Wall.STONE : l.single;
        int bays = Math.max(1, Math.round((w - 3) / (k.roll(582) < 0.5 ? 6f : 7f))), high = k.roll(592) < 0.5 ? 5 : 4, ends = sh.ends();
        boolean along = l.flat || bays == 1 && k.roll(593) < 0.4 || bays > 1 && k.roll(593) < 0.3, porch = d >= 12 && k.roll(583) < 0.45;
        int z0 = porch ? 4 : 1;
        m.pillars = !Mass.timber(wall) && k.roll(594) < 0.6;
        if (along) m.add(new Box(1, z0, w - 2, d - 2), high, wall).roof(new Box(1, z0, w - 2, d - 2), true, ends);
        else for (int j = 0, a = 1; j < bays; j++) {
            int e = 1 + Math.round((j + 1) * (w - 3) / (float) bays);
            Box b = new Box(a, z0, e, d - 2);
            m.add(b, high, wall).roof(b, false, j % 2 == 0 || ends != Shell.HIP ? ends == Shell.HIP ? Shell.HALF : ends : Shell.HALF);
            a = e;
        }
        if (porch) {
            Wing p = m.add(new Box(1, 1, w - 2, z0), high - 1, wall).pent(Direction.NORTH).open(Direction.NORTH, Direction.EAST, Direction.WEST).floor(Frame.plain(l.p.dressed()));
            p.bay = 4;
        }
        m.build();
        int n = along ? 1 : bays;
        for (int j = 0; j < n; j++) {
            Wing g = m.wings.get(j);
            Face a = g.face(Direction.NORTH);
            int doors = along ? Math.max(1, (w - 2) / 7) : 1;
            for (int q = 0; q < doors; q++) {
                int i = (2 * q + 1) * a.n / (2 * doors);
                cart(a, i, wall);
                k.doorAt(a.px(i, 0), 0, BuildingCatalogue.DOOR_CART);
            }
            if (j > 0) { Face s = m.wings.get(j - 1).face(Direction.EAST); m.door(m.wings.get(j - 1), Direction.EAST, m.along(s, d - 5)); }
        }
        for (int j = 0; j < n; j++) {
            Wing g = m.wings.get(j);
            Room r = m.floor(g);
            Face a = g.face(Direction.NORTH);
            for (int i = 1; i < a.n - 1; i++) if (a.free(i, 0, 0)) for (int o = 1; o < g.b.d() - 2; o++) r.keep(a.px(i, -o), a.pz(i, -o));
            stack(r, g.b, j);
            m.lights(g, r);
        }
        if (porch) for (int i = 0; i < 4; i++) {
            int x = 2 + (int) (k.h(i, 47, 1) * (w - 4));
            if (k.free(x, 0, z0 - 1) && !k.nearDoor(x, z0 - 1) && Kit.full(k.at(x, 0, z0))) k.put(x, 0, z0 - 1, goods(trade[i % 3]));
        }
        if (Mud.built(l)) new Mud(sh).paint(m.wings.get(0).b);
    }

    /** Goods in bays along both sides, the way between them free. */
    private void stack(Room r, Box b, int floor) {
        for (int side = -1; side <= 1; side += 2) for (int z = b.z0() + 1; z < b.z1(); z++) {
            int x = side < 0 ? b.x0() + 1 : b.x1() - 1, bay = Math.floorDiv(z - b.z0() - 1, 3);
            if ((z - b.z0() - 1) % 3 == 2 || k.h(side, 40 + floor, bay) < 0.25 || !r.free(x, z)) continue;
            BlockState g = goods(trade[(int) (k.h(side + 5, 50 + floor, bay) * trade.length)]);
            if (!r.put(x, z, g)) continue;
            if (k.h(x, 60 + floor, z) < 0.6) k.set(x, r.y + 1, z, g);
            if (b.w() > 8 && k.h(x, 70 + floor, z) < 0.45) r.put(x - side, z, g);
        }
    }

    private static BlockState goods(String n) { return n.equals("barrel") ? Inside.barrel() : n.equals("stripped_oak_wood") ? Frame.log(B(n), Direction.Axis.Z) : B(n); }
}
