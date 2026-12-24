package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Wing;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Where a place meets and trades: village halls in eight forms and covered markets in seven, each region with its own liking. The
 * forms are a choice of the mod, after the ways such houses are commonly built: a hall over arches, a long house with a porch, a
 * council room over a store, a great roof on posts, a loggia at the back of a yard, a round house.
 */
final class Halls {
    private enum Hall { OLD, LONG, TOWERED, NAVE, LODGE, LOFT, COURT, ROUND }

    private enum Market { OLD, OPEN, LOGGIA, AISLED, CROSS, ROUND, SPINE }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Mass m;
    private final Cot c;
    private final int w, d;
    private final boolean left;

    private Halls(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.m = new Mass(sh);
        this.in = m.in;
        this.c = new Cot(sh);
        this.w = k.w;
        this.d = k.d;
        this.left = k.roll(451) < 0.5;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Halls h = new Halls(new Shell(new Kit(s, canvas)));
        h.sh.rhythm = (int) (4 * h.k.roll(452));
        h.k.stage(2);
        boolean drawn = s.type() == BuildingType.VILLAGE_HALL ? h.hall() : h.market();
        if (!drawn) { Civic.draw(s, canvas); return; }
        h.k.stage(30);
        h.m.yard.garden();
        h.k.flush();
    }

    private Box m(int a0, int b0, int a1, int b1) { return left ? new Box(a0, b0, a1, b1) : new Box(w - 1 - a1, b0, w - 1 - a0, b1); }

    private boolean town() { return l.t == Tradition.COAST || l.t == Tradition.INLAND; }

    // ================================================================================================= village halls

    private boolean fits(Hall h) {
        return switch (h) {
            case OLD -> w >= 15 && d >= 13;
            case LONG -> w >= 11;
            case TOWERED -> w >= 15;
            case NAVE -> w <= 15 && d >= 11;
            case LODGE -> l.pitch == 2 || l.t == Tradition.TROPICS || l.t == Tradition.SAVANNA || l.t == Tradition.WET_HILLS || l.t == Tradition.HIGHLAND;
            case LOFT -> w >= 11 && w <= 15;
            case COURT -> w >= 13 && d >= 13;
            case ROUND -> Math.min(w, d) >= 11 && l.single != Wall.TURF && w <= d + 2;
        };
    }

    private double liking(Hall h) {
        return switch (l.t) {
            case COAST, INLAND -> switch (h) { case OLD, TOWERED -> 1.3; case NAVE, LOFT -> 0.8; case LONG -> 0.6; case COURT -> l.t == Tradition.INLAND ? 0.8 : 0.4; default -> 0; };
            case WET_HILLS -> switch (h) { case LOFT -> 1.8; case OLD, LONG -> 1; case NAVE, LODGE -> 0.6; case TOWERED -> 0.3; default -> 0; };
            case HIGHLAND -> switch (h) { case LOFT -> 1.8; case NAVE, TOWERED -> 1; case LODGE -> 0.5; case OLD -> 0.6; case LONG -> 0.5; default -> 0; };
            case BOREAL, NORTH_COAST -> switch (h) { case LONG -> 1.6; case NAVE -> 1.3; case TOWERED -> 0.7; case LOFT -> 0.6; case LODGE -> 0.3; case OLD -> 0.4; default -> 0; };
            case STEPPE -> switch (h) { case LONG -> 1.5; case OLD, TOWERED -> 0.8; case COURT -> 0.7; case LODGE -> 0.5; case NAVE -> 0.4; default -> 0; };
            case DESERT -> switch (h) { case COURT -> 2; case TOWERED -> 1; case OLD, LONG -> 0.7; case ROUND -> 0.3; default -> 0; };
            case SAVANNA -> switch (h) { case LODGE, ROUND -> 1.5; case COURT -> 1; case OLD, LONG -> 0.5; default -> 0; };
            case TROPICS -> switch (h) { case LODGE -> 2; case ROUND -> 0.8; case LONG -> 1; case LOFT -> 0.6; case OLD -> 0.5; case NAVE -> 0.4; default -> 0; };
        };
    }

    private boolean hall() {
        double sum = 0;
        for (Hall h : Hall.values()) if (fits(h)) sum += liking(h);
        double r = k.roll(550) * sum;
        Hall form = Hall.LONG;
        for (Hall h : Hall.values()) if (fits(h) && (r -= liking(h)) < 0) { form = h; break; }
        if (form == Hall.OLD) return false;
        Wall wall = l.single == Wall.LATTICE && k.roll(551) < 0.5 ? Wall.STONE : town() && k.roll(551) < 0.6 ? l.above == Wall.PLASTER || l.above == Wall.BRICK ? l.above : Wall.STONE : l.single;
        switch (form) {
            case LONG, TOWERED -> longHall(wall, form == Hall.TOWERED);
            case NAVE -> nave(wall);
            case LODGE -> lodge(wall);
            case LOFT -> loft(wall);
            case COURT -> court(wall);
            default -> round();
        }
        if (Mud.built(l)) new Mud(sh).paint(m.wings.stream().filter(g -> g.open.isEmpty()).map(g -> g.b).toArray(Box[]::new));
        return true;
    }

    /** One high storey along the square behind a porch or a covered walk; with a tower beside it in towns. */
    private void longHall(Wall wall, boolean towered) {
        double q = k.roll(552);
        int kind = q < 0.4 ? 0 : q < 0.75 && w >= 13 ? 1 : 2, f0 = kind == 2 ? 1 : d >= 13 ? 4 : 3, high = k.roll(553) < 0.5 ? 4 : 5, back = Math.min(d - 2, f0 + 9);
        int xs = towered ? 5 : 1;
        Wing h = m.add(m(xs, f0, w - 2, back), high, wall);
        h.roof(h.b, true, sh.ends());
        int cx = (h.b.x0() + h.b.x1()) / 2;
        m.pillars = l.single == Wall.MUD || l.single == Wall.LIME || town() && k.roll(554) < 0.7;
        Wing porch = null;
        if (kind == 0) {
            porch = m.add(new Box(h.b.x0(), 1, h.b.x1(), f0), l.flat ? 3 : high - 1, wall).pent(Direction.NORTH).open(Direction.NORTH, Direction.EAST, Direction.WEST);
            porch.bay = m.pillars ? 3 : 4;
        } else if (kind == 1) {
            porch = m.add(new Box(cx - 2, 1, cx + 2, f0), high, wall).open(Direction.NORTH, Direction.EAST, Direction.WEST).roof(new Box(cx - 2, 1, cx + 2, f0 + 3), false, Shell.GABLE);
        }
        m.build();
        ClanTower tower = null;
        Direction to = left ? Direction.EAST : Direction.WEST;
        Box t = null;
        if (towered) {
            int tz = kind == 2 ? 1 : k.roll(555) < 0.5 ? 1 : f0;
            t = m(1, tz, 5, tz + 4);
            tower = new ClanTower(sh);
            tower.tower(t, false, 3 + (k.roll(556) < 0.35 ? 1 : 0), ClanTower.Crown.BELLS, to, h.b);
        }
        Face a = h.face(Direction.NORTH);
        int i = m.along(a, cx);
        entrance(a, i, wall);
        for (int x = h.b.x0() + 2; x < h.b.x1() - 1; x += 3) if (Math.abs(x - cx) > 2) m.pane(wall, a, m.along(a, x), 1, 2);
        if (t != null) tower.link(t, to);
        if (kind == 0 || kind == 1) porchFloor(porch);
        Box ri = h.inner();
        Box main = ri;
        if (ri.w() >= 11 && k.roll(557) < 0.7) {   // the clerk's room at the end
            int p = left ? ri.x1() - 4 : ri.x0() + 4;
            in.partition(ri, true, p, ri.z1() - 1, 0, high);
            stop(p, ri, high, wall);
            Box o = left ? new Box(p + 1, ri.z0(), ri.x1(), ri.z1()) : new Box(ri.x0(), ri.z0(), p - 1, ri.z1());
            main = left ? new Box(ri.x0(), ri.z0(), p - 1, ri.z1()) : new Box(p + 1, ri.z0(), ri.x1(), ri.z1());
            office(in.room(o, 0, high));
            council(in.room(main, 0, high, new int[]{cx, ri.z0()}), main);
        } else {
            Room r = in.room(ri, 0, high, new int[]{cx, ri.z0()});
            office(r);
            council(r, ri);
        }
        if (tower != null) tower.finish(); else if (!l.flat && k.roll(558) < 0.6) turret(cx, (h.b.z0() + h.b.z1()) / 2, 3 * k.roll(558) < 0.9);
        lampBeside(a, i, 2);
    }

    /** The gable to the square: one high room under the roof, often with an aisle along one side. */
    private void nave(Wall wall) {
        int high = 5, wide = Math.min(w - 2, w > 13 ? 9 : 11), z0 = k.roll(552) < 0.4 && d >= 13 ? 4 : 1;
        Wing h = m.add(w > 13 ? m(1, z0, wide, d - 2) : new Box(1, z0, w - 2, d - 2), high, wall);
        h.roof(h.b, false, sh.ends() == Shell.HIP ? Shell.HALF : sh.ends());
        Wing aisle = null, porch = null;
        if (w > 13) aisle = m.add(m(wide, z0 + 1, w - 2, d - 2), 3, wall).pent(left ? Direction.EAST : Direction.WEST);
        int cx = (h.b.x0() + h.b.x1()) / 2;
        if (z0 > 1) porch = m.add(new Box(cx - 2, 1, cx + 2, z0), 3, wall).open(Direction.NORTH, Direction.EAST, Direction.WEST).roof(new Box(cx - 2, 1, cx + 2, z0), false, Shell.GABLE);
        m.build();
        Face a = h.face(Direction.NORTH);
        int i = m.along(a, cx);
        entrance(a, i, wall);
        for (int o = -1; o <= 1; o += 2) if (h.b.w() > 8) m.pane(wall, a, i + 3 * o, 1, 3);
        if (porch != null) porchFloor(porch);
        else if (k.roll(554) < 0.5 && !l.flat) banner(a);
        Room r = in.room(h.inner(), 0, high, new int[]{cx, h.b.z0() + 1});
        if (aisle != null) {
            Direction q = left ? Direction.EAST : Direction.WEST;
            m.door(h, q, m.along(h.face(q), aisle.b.z0() + 3));
            Room o = m.floor(aisle);
            desks(o);
            m.lights(aisle, o);
            r = in.room(h.inner(), 0, high, new int[]{cx, h.b.z0() + 1});
        } else office(r);
        council(r, h.inner());
        if (!l.flat && k.roll(558) < 0.7) turret(cx, h.b.z0() + 3, k.roll(558) < 0.3);
        lampBeside(a, i, 2);
    }

    /** A great roof on posts, benches round a table in its shade, the village chest in a closed room at the back. */
    private void lodge(Wall wall) {
        m.lay(Mass.Plan.HALL, wall, wall, Math.max(5, w / 2 - 1), 4);
        Room r = m.floor(m.shop);
        for (int x = m.room.b.x0(); x <= m.room.b.x1(); x++) for (int z = m.room.b.z0(); z <= m.room.b.z1(); z++) r.take(x, z);
        Box t = new Box(m.shop.b.x0() + 2, m.shop.b.z0() + 2, m.shop.b.x1() - 2, m.room.b.z0() - 2);
        for (int x = t.x0(); x <= t.x1(); x++) for (int z : new int[]{t.z0(), t.z1()}) if (t.d() > 1 && (x - t.x0()) % 4 != 3) r.put(x, z, stair(l.boardStair, z == t.z0() ? Direction.NORTH : Direction.SOUTH, false));
        if (t.d() > 3) for (int x = t.x0() + 1; x < t.x1(); x++) if (r.put(x, t.z0() + 2, l.fence)) r.on(x, t.z0() + 2, l.plate);
        m.lights(m.shop, r);
        office(in.room(m.room.inner(), 0, 4));
        banner(m.shop.face(Direction.NORTH));
    }

    /** The council meets above the store, up a stair along the wall. */
    private void loft(Wall wall) {
        Wall low = l.single == Wall.MUD || l.single == Wall.LIME ? l.single : l.t == Tradition.TROPICS ? wall : Wall.STONE;
        m.lay(Mass.Plan.TALL, Mass.timber(wall) || wall == Wall.LIME ? wall : l.boards != null && k.roll(551) < 0.6 ? Wall.BOARDS : wall, low, 7, 4);
        Room g = m.floor(m.shop);
        in.stores(g);
        g.anywhere(Inside.barrel());
        g.anywhere(B("cartography_table"));
        Room r = in.room(m.shop.inner(), m.floor, m.floor + 3);
        office(r);
        council(r, m.shop.inner());
        banner(f.face(m.shop.b, Direction.NORTH));
        if (!l.flat && k.roll(558) < 0.4) turret((m.shop.b.x0() + m.shop.b.x1()) / 2, (m.shop.b.z0() + m.shop.b.z1()) / 2, true);
    }

    /** A yard behind a wall, the loggia where the council sits at its back. */
    private void court(Wall wall) {
        m.lay(Mass.Plan.COURT, wall, wall, 6, 4);
        Room r = m.floor(m.shop);
        council(r, m.shop.inner());
        office(in.room(m.room.inner(), 0, m.room.high));
        in.stores(in.room(m.store.inner(), 0, m.store.high));
        Box y = m.court;
        if (y.w() > 6 && y.d() > 4) { if (k.roll(554) < 0.5) m.yard.tree(left ? y.x1() - 2 : y.x0() + 2, y.z0() + 2); else m.yard.well((y.x0() + y.x1()) / 2 + (left ? 2 : -2), y.z0() + 3); }
    }

    /** A round house with a bench along its wall. */
    private void round() {
        int r = Math.min(6, Math.min(w, d) / 2 - 1), cx = w / 2, cz = 1 + r, high = 4;
        c.circle(cx, cz, r, high);
        c.roundRoof(cx, cz, r, 1.45, high, high, r > 5 ? 1.2 : 1.5, l.flat);
        Face a = f.new Face(cx, cz - r, 1, Direction.NORTH);
        f.door(a, 0, 0, l.door, false);
        a.set(0, 2, 0, Frame.log(l.post, Direction.Axis.X));
        for (int y = 0; y < 3; y++) a.set(0, y, 1, Frame.AIR);
        for (int[] o : new int[][]{{r, 0}, {-r, 0}, {0, r}}) for (int y = 1; y < 3; y++) k.set(cx + o[0], y, cz + o[1], l.bars);
        k.doorAt(cx, cz - r - 1, BuildingCatalogue.DOOR_FRONT);
        Box b = new Box(cx - r + 1, cz - r + 1, cx + r - 1, cz + r - 1);
        Room u = in.room(b, 0, high, new int[]{cx, cz - r + 1}, new int[]{cx, cz - r + 2});
        if (r > 4) for (int x = -2; x <= 2; x += 4) for (int z = -2; z <= 2; z += 4) { u.take(cx + x, cz + z); for (int y = 0; y < high; y++) k.set(cx + x, y, cz + z, l.post); }
        int[] at = u.wallSpot(Direction.SOUTH);
        if (at != null) u.job(at[0], at[1], facing(B("lectern"), Direction.NORTH), "librarian");
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0() + 1; z <= b.z1(); z++) {   // the bench
            int dx = x - cx, dz = z - cz;
            if (dx == 0 || !k.free(x, 0, z)) continue;
            boolean e = dx > 0 && Kit.full(k.at(x + 1, 0, z)), o = dx < 0 && Kit.full(k.at(x - 1, 0, z));
            if (e || o) u.put(x, z, stair(l.boardStair, e ? Direction.EAST : Direction.WEST, false));
        }
        for (int x = -1; x <= 1; x++) if (u.put(cx + x, cz + 1, l.fence)) u.on(cx + x, cz + 1, l.plate);
        u.anywhere(B("chest"));
        u.lamp(cx, cz);
        if (r > 4) for (int s = -1; s <= 1; s += 2) u.lamp(cx + 3 * s, cz);
        k.stage(6);
        if (w > 2 * r + 4) for (int s = -1; s <= 1; s += 2) k.put(cx + 3 * s, 0, 0, stair(l.boardStair, Direction.SOUTH, false));
    }

    // ---- parts of halls

    /** A door two cells wide where the wall has an even middle, else one, under dressed stone or a beam. */
    private void entrance(Face a, int i, Wall wall) {
        sh.clear(a, i, i, 0, 2);
        for (int y = 0; y < 3; y++) if (a.plot(i, 1) && !a.free(i, y, 1) && !Kit.full(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
        sh.door(a, i, false);
        if (wall == Wall.STONE) for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 3; y++) if (Kit.full(a.at(i + s, y, 0))) a.paint(i + s, y, l.quoin);
    }

    /** A board wall that meets the front in a window: masonry or a post instead of the pane. */
    private void stop(int p, Box b, int high, Wall wall) {
        for (int z : new int[]{b.z0() - 1, b.z1() + 1}) for (int y = 0; y < high; y++) if (Cot.glazed(k.at(p, y, z))) k.set(p, y, z, Mass.timber(wall) ? l.post : wall == Wall.STONE ? l.stone.at(p, y, z) : l.infill.at(p, y, z));
    }

    private void porchFloor(Wing p) {
        for (int x = p.b.x0(); x <= p.b.x1(); x++) for (int z = p.b.z0(); z < p.b.z1(); z++) k.set(x, -1, z, l.p.dressed());
        m.lights(p, m.floor(p));
        for (int s = -1; s <= 1; s += 2) {
            int bx = s < 0 ? p.b.x0() + 1 : p.b.x1() - 1;
            if (p.b.w() > 7) for (int j = 0; j < 2; j++) k.put(bx - s * j, 0, p.b.z1() - 1, stair(l.boardStair, Direction.SOUTH, false));
        }
    }

    /** Two cloths in the colour of the place, where the wall is solid behind them. */
    private void banner(Face a) {
        for (int s = -1; s <= 1; s += 2) {
            int i = a.n / 2 + 2 * s;
            for (int y = 3; y > 1; y--) if (Kit.full(a.at(i, y, 0)) && Kit.full(a.at(i, y - 1, 0)) && a.free(i, y, 1) && a.free(i, y - 1, 1)) {   // on the wall, not over a pane
                a.set(i, y, 1, facing(B(l.cloth + "_wall_banner"), Direction.NORTH)); break; }
        }
    }

    private void lampBeside(Face a, int i, int y) {
        for (int s = -1; s <= 1; s += 2) if (Kit.full(a.at(i + s, y, 0))) a.put(i + s, y, 1, facing(B("wall_torch"), Direction.NORTH));
    }

    /** A bell under a little roof of its own on the ridge. */
    private void turret(int cx, int cz, boolean slim) {
        int g = k.roofTopY(cx, cz);
        if (slim) {
            for (int y = g; y <= g + 3; y++) for (int s = -1; s <= 1; s += 2) k.set(cx + s, y, cz, y <= g ? l.board : l.fence);
            k.set(cx, g, cz, l.board);
            k.set(cx, g + 3, cz, l.board);
            k.set(cx, g + 2, cz, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (z != 0 || x != 0) k.put(cx + x, z == 0 ? g + 4 : g + 3, cz + z, z == 0 ? Kit.bottom(l.boardSlab) : Kit.top(l.boardSlab));
            k.put(cx, g + 4, cz, Kit.bottom(l.boardSlab));
            return;
        }
        for (int y = g - 1; y <= g + 3; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            boolean corner = x != 0 && z != 0, mid = x == 0 && z == 0;
            if (mid) k.set(cx, y, cz, y <= g ? l.board : Frame.AIR);
            else k.set(cx + x, y, cz + z, corner ? l.post : y <= g + 1 ? l.boards.at(cx, y, cz) : y == g + 2 ? l.fence : l.board);
        }
        k.set(cx, g + 3, cz, l.board);
        k.set(cx, g + 2, cz, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
        f.roofs(l.tile, new Frame.Roof(cx - 2, cz - 2, cx + 2, cz + 2, g + 4, l.pitch, 0, Frame.SIDES));
        k.set(cx, k.roofTopY(cx, cz) + 1, cz, B("lightning_rod"));
    }

    private void office(Room r) {
        desks(r);
        in.lamps(r);
    }

    private void desks(Room r) {
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) {
            int[] a = r.wallSpot(q);
            if (a != null && r.job(a[0], a[1], facing(B("lectern"), q.getOpposite()), "librarian")) break;
        }
        for (Direction q : new Direction[]{Direction.WEST, Direction.SOUTH, Direction.EAST}) {
            int[] a = r.wallSpot(q);
            if (a != null && r.job(a[0], a[1], B("cartography_table"), "cartographer")) break;
        }
        r.anywhere(B("bookshelf"));
        r.anywhere(B("chest"));
        r.anywhere(B("bookshelf"));
    }

    /** Where the council sits: at a long table, on benches before a desk, or along the walls. */
    private void council(Room r, Box b) {
        double q = k.roll(559);
        boolean along = b.w() >= b.d();
        int cx = (b.x0() + b.x1()) / 2, cz = (b.z0() + b.z1()) / 2;
        if (q < 0.45) {
            for (int o = -(along ? b.w() : b.d()) / 2 + 2; o <= (along ? b.w() : b.d()) / 2 - 2; o++) {
                int x = along ? cx + o : cx, z = along ? cz : cz + o;
                if (r.put(x, z, l.fence)) r.on(x, z, B(o % 2 == 0 ? l.cloth + "_carpet" : Look.name(l.plate)));
                r.put(along ? x : x - 1, along ? z - 1 : z, stair(l.boardStair, along ? Direction.NORTH : Direction.WEST, false));
                r.put(along ? x : x + 1, along ? z + 1 : z, stair(l.boardStair, along ? Direction.SOUTH : Direction.EAST, false));
            }
        } else if (q < 0.75) {   // benches in rows, a way along both walls
            for (int o = along ? b.x0() + 2 : b.z0() + 2; o <= (along ? b.x1() : b.z1()) - 2; o += 2) for (int j = (along ? b.z0() : b.x0()) + 1; j < (along ? b.z1() : b.x1()); j++) {
                int x = along ? o : j, z = along ? j : o;
                r.put(x, z, stair(l.boardStair, along ? left ? Direction.EAST : Direction.WEST : Direction.NORTH, false));
            }
        } else {
            for (Direction s : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) for (int i = 0; i < 12; i++) {
                int[] a = r.wallSpot(s);
                if (a == null) break;
                r.put(a[0], a[1], stair(l.boardStair, s, false));
            }
            for (int x = cx - 1; x <= cx + 1; x++) if (r.put(x, cz, l.fence)) r.on(x, cz, l.plate);
        }
        r.anywhere(B("chiseled_bookshelf"));
        in.lamps(r);
    }

    // ================================================================================================= covered markets

    private boolean market() {
        double q = k.roll(550);
        Market form = null;
        double sum = 0;
        for (Market x : Market.values()) sum += liking(x);
        q *= sum;
        for (Market x : Market.values()) if ((q -= liking(x)) < 0) { form = x; break; }
        if (form == null || form == Market.OLD) return false;
        Box b = new Box(1, 1, w - 2, d - 2);
        int high = 4, cx = (b.x0() + b.x1()) / 2, cz = (b.z0() + b.z1()) / 2;
        m.pillars = l.single == Wall.MUD || l.single == Wall.LIME || k.roll(560) < switch (l.t) { case COAST, INLAND -> 0.6; case HIGHLAND, WET_HILLS -> 0.35; case STEPPE -> 0.5; default -> 0.1; };
        boolean alongX = w > d || w == d && k.roll(561) < 0.5;
        int ends = sh.ends();
        Frame.Paint paving = f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 30);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, b.in(x, z) ? paving.at(x, -1, z) : l.p.rubble());
        Direction[] all = Frame.SIDES;
        Wing main;
        Box goods = b;
        switch (form) {
            case OPEN -> {
                main = m.add(b, high + (k.roll(562) < 0.3 ? 1 : 0), l.single).open(all).roof(b, alongX, ends);
                main.bay = 2 + 2 * k.roll(563) + (m.pillars ? 0 : 1);
            }
            case LOGGIA -> {   // the weigh house at the back, arches before it
                Wing r = m.add(new Box(1, d - 6, w - 2, d - 2), high, m.pillars && Mass.timber(l.single) ? Wall.STONE : l.single).under();
                main = m.add(b, high, l.single).open(Direction.NORTH, Direction.EAST, Direction.WEST).roof(b, alongX, ends);
                goods = new Box(1, 1, w - 2, d - 6);
                r.floor(paving);
            }
            case AISLED -> {
                int a = w >= 11 ? 3 : 2;
                main = m.add(new Box(1 + a, 1, w - 2 - a, d - 2), high + 2, l.single).open(all).roof(new Box(1 + a, 1, w - 2 - a, d - 2), false, ends);
                m.add(new Box(1, 1, 1 + a, d - 2), high - 1, l.single).pent(Direction.WEST).open(Direction.NORTH, Direction.SOUTH, Direction.WEST).floor(paving);
                m.add(new Box(w - 2 - a, 1, w - 2, d - 2), high - 1, l.single).pent(Direction.EAST).open(Direction.NORTH, Direction.SOUTH, Direction.EAST).floor(paving);
            }
            case CROSS -> {
                int hx = Math.max(2, Math.min(3, w / 5)), hz = Math.max(2, Math.min(3, d / 5));
                main = m.add(new Box(cx - hx, 1, cx + hx, d - 2), high, l.single).open(all).roof(new Box(cx - hx, 1, cx + hx, d - 2), false, Shell.GABLE);
                m.add(new Box(1, cz - hz, w - 2, cz + hz), high, l.single).open(all).roof(new Box(1, cz - hz, w - 2, cz + hz), true, Shell.GABLE).floor(paving);
            }
            case ROUND -> { roundMarket(); return true; }
            default -> {   // stalls back to back along a wall under a wide roof
                main = m.add(b, high, l.single).open(all).roof(b, alongX, ends);
                main.bay = 4;
            }
        }
        main.floor(paving);
        for (Wing g : m.wings) g.floor(paving);
        m.build();
        if (form == Market.LOGGIA) {   // before the tables, which leave the way to it free
            Wing g = m.wings.get(0);
            m.door(g, Direction.NORTH, g.face(Direction.NORTH).n / 2);
        }
        Room r = in.room(goods, 0, main.high);
        for (Direction s : Frame.SIDES) {   // ways in on all sides
            Face a = f.face(goods, s);
            for (int i = 0; i < a.n; i++) if (!k.free(a.px(i, 0), 0, a.pz(i, 0))) r.take(a.px(i, 0), a.pz(i, 0));
            for (int o = 0; o < 2; o++) r.keep(a.px(a.n / 2, -o), a.pz(a.n / 2, -o));
        }
        if (form == Market.SPINE) {
            for (int i = (alongX ? b.x0() : b.z0()) + 2; i <= (alongX ? b.x1() : b.z1()) - 2; i++) {
                int x = alongX ? i : cx, z = alongX ? cz : i;
                boolean gap = Math.abs(i - (alongX ? cx : cz)) < 1;
                for (int y = gap ? high : 0; y < high; y++) k.set(x, y, z, Mass.timber(l.single) && !m.pillars ? y == 0 ? l.p.dressed() : l.board : m.pillars && Mass.timber(l.single) ? l.stone.at(x, y, z) : l.infill.at(x, y, z));
                if (!gap) r.take(x, z);
                if (!gap && (i & 3) != 0) for (int s = -1; s <= 1; s += 2) table(r, alongX ? x : x + s, alongX ? z + s : z);
            }
            for (int s = -1; s <= 1; s += 2) for (int i = (alongX ? b.x0() : b.z0()) + 3; i < (alongX ? b.x1() : b.z1()) - 1; i += 5) {
                int x = alongX ? i : cx + 2 * s, z = alongX ? cz + 2 * s : i;
                for (int y = high - 1; y < high + 1; y++) if (y == high - 1 && k.free(x, y, z) && Kit.full(k.at(x, y + 1, z))) k.set(x, y, z, hanging(B("lantern")));
            }
        } else tables(r, goods, form);
        if (form == Market.LOGGIA) {
            Wing g = m.wings.get(0);
            Room o = in.room(g.inner(), 0, high);
            for (Direction q2 : new Direction[]{Direction.EAST, Direction.WEST}) { int[] at = o.wallSpot(q2); if (at != null && o.job(at[0], at[1], B(q2 == Direction.EAST ? "grindstone" : "cartography_table").trySetValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR), q2 == Direction.EAST ? "weaponsmith" : "cartographer")) break; }
            for (int i = 0; i < 3; i++) o.anywhere(Inside.barrel());
            o.anywhere(B("chest"));
            in.lamps(o);
        }
        m.lights(main, r);
        if (form == Market.AISLED) for (int side = 1; side < 3; side++) { Box g = m.wings.get(side).b; m.lights(m.wings.get(side), in.room(new Box(g.x0() + (side == 1 ? 1 : 0), g.z0() + 1, g.x1() - (side == 1 ? 0 : 1), g.z1() - 1), 0, high - 1)); }
        if (form == Market.CROSS) m.lights(m.wings.get(1), in.room(m.wings.get(1).inner(), 0, high));
        if (!l.flat && k.roll(558) < 0.4 && form != Market.SPINE) turret(cx, form == Market.CROSS ? cz : alongX ? cz : Math.min(cz, b.z0() + 3), k.roll(558) < 0.2);
        k.doorAt(cx, 0, BuildingCatalogue.DOOR_FRONT);
        return true;
    }

    private double liking(Market x) {
        return switch (x) {
            case OLD -> 0.8;
            case OPEN -> 1.2;
            case LOGGIA -> d >= 13 ? town() || l.t == Tradition.DESERT ? 1.3 : 0.5 : 0;
            case AISLED -> w >= 9 && d >= 11 && l.single != Wall.TURF ? l.t == Tradition.BOREAL || l.t == Tradition.HIGHLAND || town() ? 1.2 : 0.7 : 0;
            case CROSS -> w >= 11 && d >= 11 && !l.flat ? 1 : 0;
            case ROUND -> Math.abs(w - d) <= 4 ? l.t == Tradition.SAVANNA || l.t == Tradition.TROPICS || l.t == Tradition.STEPPE || l.t == Tradition.DESERT ? 1.6 : 0.6 : 0;
            case SPINE -> l.t == Tradition.DESERT || l.t == Tradition.STEPPE || l.t == Tradition.NORTH_COAST ? 1.2 : 0.7;
        };
    }

    /** A ring of posts or pillars under a cone, a dome where roofs are of clay. */
    private void roundMarket() {
        int r = Math.min(w, d) / 2 - 1, cx = w / 2, cz = d / 2, high = 4;
        double q = (r + 0.35) * (r + 0.35);
        Box b = new Box(cx - r, cz - r, cx + r, cz + r);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            int dx = x - cx, dz = z - cz;
            if (dx * dx + dz * dz > q) continue;
            boolean rim = false;
            for (Direction s : Frame.SIDES) { int i = dx + s.getStepX(), j = dz + s.getStepZ(); rim |= i * i + j * j > q; }
            if (!rim) continue;
            boolean post = Math.abs(dx) == Math.abs(dz) || r > 4 && (Math.abs(dx) == 2 || Math.abs(dz) == 2) || r <= 4 && (dx == 0 || dz == 0) && Math.abs(dx) + Math.abs(dz) == r && false;
            boolean clay = l.single == Wall.MUD || l.single == Wall.LIME;
            k.set(x, high, z, clay ? l.infill.at(x, high, z) : m.pillars ? l.quoin.at(x, high, z) : l.board);
            if (post) for (int y = 0; y < high; y++) k.set(x, y, z, clay ? l.infill.at(x, y, z) : m.pillars ? l.quoin.at(x, y, z) : y == 0 ? l.p.dressed() : l.post);
        }
        if (l.flat) f.dome(cx, cz, r + 0.6, high + 1, 0.7, new Frame.Cover(Frame.plain(l.infillSlab), Frame.plain(l.arch), l.infill, l.infillSlab));
        else f.cone(cx, cz, r + 1.4, high, l.pitch == 2 ? 2 : 1.2, l.tile);
        Room u = in.room(b.grow(-1), 0, high, new int[]{cx, b.z0() + 1}, new int[]{cx, b.z1() - 1}, new int[]{b.x0() + 1, cz}, new int[]{b.x1() - 1, cz});
        boolean fountain = r > 4 && k.roll(562) < 0.4;
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) {
            int dx = Math.abs(x - cx), dz = Math.abs(z - cz);
            if (dx * dx + dz * dz > q) { u.take(x, z); continue; }
            if (fountain && dx < 2 && dz < 2) { u.take(x, z); k.set(x, 0, z, dx + dz == 0 ? B("water") : dx + dz == 2 ? l.p.dressed() : l.p.dressedWall()); if (dx + dz == 0) k.set(x, -1, z, l.p.dressed()); continue; }
            if (Math.max(dx, dz) == Math.max(2, r - 2) && Math.min(dx, dz) > 0) table(u, x, z);
        }
        int y = high;
        while (y < high + 14 && k.free(cx, y, cz)) y++;
        for (int j = 3; j < y; j++) k.set(cx, j, cz, j == 3 ? hanging(B("lantern")) : B("iron_chain"));
        for (int s = -1; s <= 1; s += 2) for (int o = 0; o < 2; o++) { int x = cx + (o == 0 ? s * (r - 1) : 0), z = cz + (o == 1 ? s * (r - 1) : 0); if (k.free(x, high - 1, z) && Kit.full(k.at(x, high, z))) k.set(x, high - 1, z, hanging(B("lantern"))); }
        k.doorAt(cx, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Rows of tables along the roof, or islands of four between the posts; the ways to all sides stay open. */
    private void tables(Room r, Box b, Market form) {
        boolean along = b.d() >= b.w(), isles = k.roll(564) < 0.4;
        int n = along ? b.d() : b.w(), o = along ? b.w() : b.d(), mid = o / 2;
        for (int i = 1; i < n - 1; i++) for (int j = 1; j < o - 1; j++) {
            boolean t = isles ? i % 4 != 0 && i % 4 != 3 && j % 4 != 0 && j % 4 != 3 : i % 5 != 0 && (o > 8 ? Math.abs(j - mid) == 2 || o > 12 && Math.abs(j - mid) == 5 : j == mid);
            if (t) table(r, along ? b.x0() + j : b.x0() + i, along ? b.z0() + i : b.z0() + j);
        }
    }

    private void table(Room r, int x, int z) {
        if (k.before(x, z)) return;
        double q = k.h(x, 41, z);
        if (q < 0.12) { if (r.put(x, z, Inside.barrel()) && k.h(x, 42, z) < 0.4) k.set(x, 1, z, Inside.barrel()); return; }
        if (!r.put(x, z, q < 0.6 ? Kit.top(l.boardSlab) : stair(l.boardStair, Direction.NORTH, true)) || q > 0.92) return;
        int kind = (int) (7 * k.h(x, 43, z));
        k.set(x, 1, z, switch (kind) {
            case 0 -> B("melon");
            case 1 -> B("pumpkin");
            case 2, 3 -> B(new String[]{"red", "blue", "yellow", "green", "white", "orange"}[(int) (6 * k.h(x, 44, z))] + "_carpet");
            case 4 -> B("hay_block");
            case 5 -> facing(B(new String[]{"white_wool", "light_gray_wool", "brown_wool"}[(int) (3 * k.h(x, 44, z))]), Direction.NORTH);
            default -> facing(B("barrel"), Direction.NORTH);
        });
    }
}
