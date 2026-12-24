package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Fortified houses of old families: a tall narrow tower of stone (of clay where the houses are of clay) with a low dwelling at its
 * foot. Where the tower stands, how many floors it has, whether it is square or round and how it ends at the top are chosen
 * apart from each other, each region with its own liking. People live and sleep in the house; ladders lead up the tower.
 */
final class ClanTower {
    private enum Plan { OLD, BEHIND, FORE, SIDE, ALONE, TWIN }

    enum Crown {
        /** A fighting gallery on little arches under a gabled roof. */
        ARCHES,
        /** An open platform with merlons, flush or corbelled out. */
        MERLONS,
        /** The same with small turrets on the corners. */
        TURRETS,
        /** A steep pyramid of stone. */
        PYRAMID,
        /** A storey of timber standing out on brackets. */
        TIMBER,
        /** A row of small windows under a low roof. */
        LOW,
        /** Open arches with a bell. */
        BELLS
    }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Cot c;
    private final int w, d, high;
    private final boolean left;
    /** What the tower is built of. */
    private final Paint wall, corner;

    ClanTower(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.c = new Cot(sh);
        this.w = k.w;
        this.d = k.d;
        this.high = l.flat ? 4 : c.high();   // a flat roof lies level with the tower's first floor
        this.left = k.roll(451) < 0.5;
        boolean clay = l.single == Wall.MUD;
        this.wall = clay ? l.infill : l.stone;
        this.corner = clay || l.quoin == null ? wall : l.quoin;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        int w = s.width(), d = s.depth();
        ClanTower t = new ClanTower(new Shell(new Kit(s, canvas)));
        double q = t.k.roll(530);
        Plan p = w < 11 ? Plan.ALONE : w >= 17 ? q < 0.5 ? Plan.TWIN : q < 0.75 ? Plan.SIDE : Plan.FORE : w >= 15 ? q < 0.6 ? Plan.SIDE : Plan.FORE
                : w == 13 ? q < 0.2 && !t.l.flat ? Plan.OLD : q < 0.6 ? Plan.BEHIND : Plan.FORE : q < 0.5 ? Plan.BEHIND : Plan.FORE;
        if (p == Plan.OLD) { Civic.draw(s, canvas); return; }
        t.build(p);
        t.finish();
        t.k.stage(30);
        new Yard(t.sh).garden();
        t.k.flush();
    }

    // ================================================================================================= plans

    private Box m(int a0, int b0, int a1, int b1) { return left ? new Box(a0, b0, a1, b1) : new Box(w - 1 - a1, b0, w - 1 - a0, b1); }

    private void build(Plan p) {
        sh.rhythm = (int) (4 * k.roll(452));
        k.stage(2);
        boolean slim = p == Plan.TWIN || p == Plan.FORE && w < 13;   // room for the front door beside it
        boolean round = !slim && k.roll(531) < switch (l.t) { case COAST, INLAND -> 0.35; case HIGHLAND, NORTH_COAST, SAVANNA -> 0.2; case DESERT, STEPPE, WET_HILLS -> 0.15; default -> 0.08; };
        int n = round ? 7 : p == Plan.TWIN ? 5 : k.roll(532) < 0.3 && !slim && w > 11 ? 7 : 6, x1 = w - 2, z1 = d - 2;
        int floors = 3 + (k.roll(533) < 0.35 ? 1 : 0) - (k.roll(533) > 0.85 ? 1 : 0);
        Crown crown = crown(round);
        switch (p) {
            case ALONE -> alone(new Box(1, 1, x1, z1), round, floors, crown);
            case BEHIND -> {
                int deep = 6 + (d > 13 && k.roll(534) < 0.5 ? 1 : 0), z = 1 + deep, a = w == 11 ? 1 : k.roll(535) < 0.4 ? (w - n) / 2 : 1;
                Box house = new Box(1, 1, x1, z), t = m(a, z, a + n - 1, Math.min(z1, z + n - 1));
                house(house, List.of(house, t), t);
                tower(t, round, floors, crown, Direction.NORTH);
                dwell(house, t, Direction.NORTH);
            }
            case FORE -> {
                Box t = m(1, 1, n, n), house = new Box(1, n, x1, z1);
                house(house, List.of(house, t), t);
                tower(t, round, floors, crown, Direction.SOUTH);
                dwell(house, t, Direction.SOUTH);
            }
            case SIDE -> {
                int back = k.roll(534) < 0.5 ? 0 : Math.min(3, z1 - n - 1), fore = back == 0 ? (int) (3 * k.roll(535)) : 0;
                Box t = m(1, 1 + back, n, n + back), house = m(n, 1 + fore, x1, Math.min(z1, fore + (d > 13 ? 9 : 8)));
                house(house, List.of(house, t), t);
                tower(t, round, floors, crown, left ? Direction.EAST : Direction.WEST);
                dwell(house, t, left ? Direction.EAST : Direction.WEST);
            }
            default -> {   // a house between two towers
                int fore = 1 + (int) (3 * k.roll(534)), other = k.roll(535) < 0.5 ? fore : z1 - 6;
                Box a = m(1, fore, 5, fore + 4), b = m(x1 - 4, other, x1, other + 4), house = new Box(5, 1 + (k.roll(536) < 0.5 ? 1 : 0), x1 - 4, z1 - 1);
                house(house, List.of(house, a, b), a, b);
                tower(a, false, floors, crown, left ? Direction.EAST : Direction.WEST);
                tower(b, false, Math.max(2, floors - (k.roll(537) < 0.6 ? 1 : 0)), crown, left ? Direction.WEST : Direction.EAST);
                dwell(house, a, left ? Direction.EAST : Direction.WEST, b);
            }
        }
    }

    private Crown crown(boolean round) {
        double q = k.roll(538);
        if (round) return l.flat || q < 0.45 ? Crown.MERLONS : Crown.LOW;
        if (l.flat) return q < 0.5 ? Crown.TURRETS : Crown.MERLONS;
        return switch (l.t) {
            case HIGHLAND -> q < 0.3 ? Crown.ARCHES : q < 0.55 ? Crown.PYRAMID : q < 0.75 ? Crown.TIMBER : q < 0.9 ? Crown.LOW : Crown.MERLONS;
            case WET_HILLS -> q < 0.4 ? Crown.TIMBER : q < 0.6 ? Crown.PYRAMID : q < 0.8 ? Crown.LOW : Crown.ARCHES;
            case COAST -> q < 0.35 ? Crown.TIMBER : q < 0.6 ? Crown.LOW : q < 0.8 ? Crown.MERLONS : Crown.ARCHES;
            case INLAND, BOREAL -> q < 0.5 ? Crown.TIMBER : q < 0.85 ? Crown.LOW : Crown.ARCHES;
            case TROPICS -> q < 0.6 ? Crown.TIMBER : Crown.LOW;
            case SAVANNA, STEPPE -> q < 0.5 ? Crown.LOW : q < 0.8 ? Crown.MERLONS : Crown.TURRETS;
            default -> q < 0.4 ? Crown.LOW : q < 0.7 ? Crown.MERLONS : Crown.PYRAMID;
        };
    }

    // ================================================================================================= the house

    private void house(Box b, List<Box> all, Box... towers) {
        hall = b;
        c.hollow(b, high);
        Wall w = l.single == Wall.LATTICE ? Wall.STONE : l.single;
        c.walls(b, all, high, w, true);
        c.roof(b, high, b.w() >= b.d(), sh.ends(), b);
    }

    /** The tops of the towers, drawn when the house with its chimney stands. */
    private final List<Runnable> crowns = new ArrayList<>();

    void finish() { crowns.forEach(Runnable::run); }

    private void dwell(Box b, Box t, Direction link, Box... more) {
        // the way into the tower
        Face s = f.face(t, link);
        int i = way(t, link);
        c.shut = List.of(t, more.length > 0 ? more[0] : t);
        link(s, i);
        if (more.length > 0) link(f.face(more[0], link.getOpposite()), way(more[0], link.getOpposite()));
        // the front door, where the tower leaves the front free
        Face a = f.face(b, Direction.NORTH);
        int best = -1, want = c.spot(a.n);
        for (int j = 1; j < a.n - 1; j++) {
            int x = a.px(j, 1), z = a.pz(j, 1);
            boolean ok = k.free(a.px(j, -1), 0, a.pz(j, -1));
            for (Box q : c.shut) ok &= !q.in(x, z) && !q.in(a.px(j, 0), a.pz(j, 0)) && !(q.z0() < z && x >= q.x0() - 1 && x <= q.x1() + 1);
            if (ok && (best < 0 || Math.abs(j - want) < Math.abs(best - want))) best = j;
        }
        int[] at = c.door(a, best);
        c.doorX = a.px(best, 0);
        c.hood(a, best);
        if (b.z0() > 4) {   // a yard before the house
            Box y = new Box(left ? t.x1() + 1 : 1, 1, left ? w - 2 : t.x0() - 1, b.z0() - 1);
            new Ranges(sh).yard(y, a, best, k.roll(539) < 0.6);
        }
        c.dwell(b.grow(-1), 0, high, at);
        k.stage(6);
        if (b.z0() < 4) c.outside(b, true); else if (Mud.built(l)) new Mud(sh).paint(b, t);
        k.doorAt(a.px(best, 1), a.pz(best, 1), BuildingCatalogue.DOOR_FRONT);
    }

    /** The cell of a tower's side where the door to the house is. */
    private int way(Box t, Direction link) {
        int want = t.w() == 7 ? 3 : link.getAxis() == Direction.Axis.X ? 2 : left ? 2 : t.w() - 3, best = want, far = 99;
        if (hall == null) return want;
        Face a = f.face(t, link);
        for (int i = 1; i < a.n - 1; i++) if (hall.inside(a.px(i, 1), a.pz(i, 1)) && Math.abs(i - want) < far) { far = Math.abs(i - want); best = i; }
        return best;
    }

    /** The walls of the house, or null where the tower stands alone. */
    private Box hall;

    /** The door between a tower and the house it was built against. */
    void link(Box t, Direction link) { link(f.face(t, link), way(t, link)); }

    /** A tower against the walls {@code house} of another building; {@link #link} opens the door, {@link #finish} sets the top. */
    void tower(Box t, boolean round, int floors, Crown crown, Direction link, Box house) {
        hall = house;
        tower(t, round, floors, crown, link);
    }

    private void link(Face s, int i) {
        for (int y = 0; y < 2; y++) for (int o = -1; o <= 1; o += 2) s.set(i, y, o, Frame.AIR);
        f.door(s, i, 0, l.door, false);
        if (l.flat && k.s.type() == BuildingType.TOWER_HOUSE) {   // and out to the roof of the house
            for (int y = 5; y < 7; y++) for (int o = -1; o <= 1; o += 2) s.set(i, y, o, Frame.AIR);
            f.door(s, i, 5, l.door, false);
        }
        s.set(i, 2, 0, l.single == Wall.MUD ? l.infill.at(s.px(i, 0), 2, s.pz(i, 0)) : l.p.dressed());
    }

    /** The tower is the house: its hall at the ground, ladders to the floors above. */
    private void alone(Box t, boolean round, int floors, Crown crown) {
        tower(t, round, floors, l.smoke && open(crown) ? Crown.LOW : crown, Direction.NORTH);   // the smoke needs a roof to leave by
        finish();
        crowns.clear();
        Face a = f.face(t, Direction.NORTH);
        int i = a.n / 2;
        int[] at = c.door(a, i);
        c.doorX = a.px(i, 0);
        for (int j = i - 1; j <= i + 1; j++) if (!l.flat) a.put(j, 2, 1, Kit.top(l.stoneSlab));
        c.dwell(t.grow(-1), 0, 4, at);
        c.outside(t, true);
    }

    // ================================================================================================= the tower

    /** @param link the side with the door */
    private void tower(Box t, boolean round, int floors, Crown crown, Direction link) {
        k.stage(3);
        int n = t.w(), m = t.d(), top = 4 * floors, cx = t.x0() + n / 2, cz = t.z0() + m / 2;
        round &= n == 7 && m == 7;
        double band = k.roll(540);
        for (int x = t.x0(); x <= t.x1(); x++) for (int z = t.z0(); z <= t.z1(); z++) {
            int kind = part(t, round, x, z);
            if (kind == 0) continue;
            boolean edge = kind == 2 && !round && (x == t.x0() || x == t.x1()) && (z == t.z0() || z == t.z1());
            for (int y = -1; y <= top + 2; y++) {
                boolean floor = y == -1 || y > 0 && y <= top && y % 4 == 0;
                if (kind == 2) { if (y <= top) k.set(x, y, z, (edge || band < 0.3 && y == top - 2 || band > 0.7 && y > 0 && y % 4 == 0 ? corner : wall).at(x, y, z)); }
                else k.set(x, y, z, !floor ? Frame.AIR : y == top && open(crown) ? l.single == Wall.MUD ? l.floor.at(x, y, z) : l.p.dressed() : y < 0 ? l.floor.at(x, y, z) : l.board);
            }
        }
        // the ladder on the wall across from the door
        Direction s = link.getAxis() == Direction.Axis.X ? Direction.SOUTH : link.getOpposite();
        Face back = f.face(t, s);
        int li = round ? 3 : way(t, link) * 2 < back.n - 1 || link.getAxis() == Direction.Axis.X && !left ? back.n - 2 : 1, lx = back.px(li, -1), lz = back.pz(li, -1);
        // slits, one above another or turning from floor to floor
        boolean turn = k.roll(541) < 0.5;
        for (int j = 0; j <= floors; j++) for (Direction q : Frame.SIDES) {
            Face a = f.face(t, q);
            int i = round ? 3 : turn && j % 2 == 0 ? a.n - 3 : 2, y = 4 * j + 2;
            if (j == floors || j == 0 && (q == link || q == Direction.NORTH && hall == null) || !a.free(i, y, 1) || a.px(i, -1) == lx && a.pz(i, -1) == lz) continue;
            a.set(i, y, 0, l.bars);
            if (j == floors - 1 && !round && a.free(i + 1, y, 1) && i + 1 < a.n - 1 && !(a.px(i + 1, -1) == lx && a.pz(i + 1, -1) == lz)) a.set(i + 1, y, 0, l.bars);   // two under the top
        }
        for (int y = 0; y <= top; y++) k.set(lx, y, lz, facing(B("ladder"), s.getOpposite()));
        if (!round && k.roll(546) < 0.35 && l.single != Wall.MUD) for (Direction q : Frame.SIDES) {   // the foot splays out
            Face a = f.face(t, q);
            if (q != link) for (int i = 0; i < a.n; i++) if (!(q == Direction.NORTH && hall == null && Math.abs(i - a.n / 2) < 2)) a.put(i, 0, 1, stair(l.stoneStair, Direction.SOUTH, false));
        }
        // rooms
        Box ti = t.grow(-1);
        boolean home = hall == null;
        int[] foot = {lx - s.getStepX(), lz - s.getStepZ()};
        k.stage(5);
        for (int j = home ? 1 : 0; j < floors; j++) {
            Room r = in.room(ti, j == 0 ? 0 : 4 * j + 1, 4 * j + 4, foot, new int[]{lx, lz});
            if (r.has(lx, lz)) r.cell[lx - r.x0][lz - r.z0] = 1;
            if (j == 0) { in.stores(r); continue; }
            r.anywhere(j == 1 ? B("chest") : Inside.barrel());
            if (j > 1) r.anywhere(B("hay_block"));
            r.lamp(cx, cz);
        }
        c.clear = foot;
        boolean ring = round;
        crowns.add(() -> {
            k.stage(8);
            crown(t, ring, crown, top);
            k.set(lx, top, lz, facing(B("ladder"), s.getOpposite()));
            lamp(t, ring, crown, top, lx, lz, cx, cz);
        });
    }

    private void lamp(Box t, boolean round, Crown crown, int top, int lx, int lz, int cx, int cz) {
        if (open(crown)) { int x = lx == t.x0() + 1 ? t.x1() - (round ? 2 : 1) : t.x0() + (round ? 2 : 1), z = lz == t.z0() + 1 ? t.z1() - (round ? 2 : 1) : t.z0() + (round ? 2 : 1); k.put(x, top + 1, z, B("lantern")); }
        else if (k.free(cx, top + 1, cz)) k.put(lx == cx && lz == cz ? cx - 1 : cx, top + 1, cz, B("lantern"));
    }

    private static boolean open(Crown c) { return c == Crown.MERLONS || c == Crown.TURRETS; }

    /** 0 outside, 1 floor, 2 wall. */
    private static int part(Box t, boolean round, int x, int z) {
        if (!t.in(x, z)) return 0;
        if (!round) return t.inside(x, z) ? 1 : 2;
        int dx = x - (t.x0() + t.x1()) / 2, dz = z - (t.z0() + t.z1()) / 2;
        if (dx * dx + dz * dz > 11.2) return 0;
        for (Direction s : Frame.SIDES) { int i = dx + s.getStepX(), j = dz + s.getStepZ(); if (i * i + j * j > 11.2) return 2; }
        return 1;
    }

    private void crown(Box t, boolean round, Crown c, int y) {
        int cx = (t.x0() + t.x1()) / 2, cz = (t.z0() + t.z1()) / 2;
        Box o = t.grow(1);
        switch (c) {
            case MERLONS, TURRETS -> {
                boolean out = !round && k.roll(542) < 0.6;
                if (out) corbels(o, y);
                Box b = out ? o : t;
                for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
                    if (part(b, round, x, z) != 2) { if (out && b.in(x, z)) k.put(x, y, z, l.p.dressed()); continue; }
                    k.set(x, y, z, wall.at(x, y, z));
                    k.set(x, y + 1, z, wall.at(x, y + 1, z));
                    boolean edge = !round && (x == b.x0() || x == b.x1()) && (z == b.z0() || z == b.z1());
                    if (edge || (x + z & 1) == 0) k.set(x, y + 2, z, k.roll(543) < 0.4 && !edge ? bottom(l.single == Wall.MUD ? l.infillSlab : l.stoneSlab) : wall.at(x, y + 2, z));
                    if (edge && c == Crown.TURRETS) { k.set(x, y + 3, z, corner.at(x, y + 3, z)); k.set(x, y + 4, z, bottom(l.single == Wall.MUD ? l.infillSlab : l.stoneSlab)); }
                }
                if (out) for (int x = t.x0(); x <= t.x1(); x++) for (int z = t.z0(); z <= t.z1(); z++) for (int q = y + 1; q < y + 3; q++) k.set(x, q, z, Frame.AIR);
            }
            case BELLS -> {
                for (int x = t.x0(); x <= t.x1(); x++) for (int z = t.z0(); z <= t.z1(); z++) {
                    boolean edge = (x == t.x0() || x == t.x1()) && (z == t.z0() || z == t.z1());
                    if (part(t, false, x, z) != 2) continue;
                    k.set(x, y + 1, z, edge ? corner.at(x, y + 1, z) : Mass.timber(l.single) ? l.fence : l.single == Wall.MUD ? l.infillSlab : l.p.dressedWall());
                    k.set(x, y + 2, z, edge ? corner.at(x, y + 2, z) : Frame.AIR);
                    k.set(x, y + 3, z, edge ? corner.at(x, y + 3, z) : Frame.AIR);
                    k.set(x, y + 4, z, corner.at(x, y + 4, z));
                }
                for (Direction q : Frame.SIDES) { Face a = f.face(t, q); for (int i = 1; i < a.n - 1; i += a.n - 3) a.set(i, y + 3, 0, stair(l.arch, i == 1 ? Direction.WEST : Direction.EAST, true)); }
                for (int x = t.x0() + 1; x < t.x1(); x++) k.set(x, y + 4, cz, Frame.log(l.post, Direction.Axis.X));
                k.set(cx, y + 3, cz, B("bell").trySetValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
                if (l.flat) sh.flat(t, List.of(), y + 4, false);
                else sh.cover(y + 5, false, new Shell.Part(t, false, k.roll(545) < 0.7 ? Shell.HIP : Shell.GABLE, 1, 1));
            }
            case ARCHES -> {
                corbels(o, y);
                ring(o, y, (a, i) -> {
                    a.paint(i, y + 1, wall);
                    if ((i & 1) == 0 || i == a.n - 1) a.paint(i, y + 2, wall); else a.set(i, y + 2, 0, l.bars);
                    a.paint(i, y + 3, wall);
                });
                f.roofs(l.tile, new Roof(o.x0(), o.z0(), o.x1(), o.z1(), y + 4, l.pitch, 0, Direction.WEST, Direction.EAST));
                f.upToRoof(f.face(o, Direction.NORTH), y + 4, wall, l.stoneSlab);
                f.upToRoof(f.face(o, Direction.SOUTH), y + 4, wall, l.stoneSlab);
            }
            case TIMBER -> {
                corbels(o, y);
                ring(o, y, (a, i) -> {
                    boolean post = i == 0 || i == a.n - 1 || i % 3 == 0 && i < a.n - 2;
                    a.set(i, y, 0, Frame.log(l.post, a.out.getAxis() == Direction.Axis.Z ? Direction.Axis.X : Direction.Axis.Z));
                    a.set(i, y + 1, 0, post ? l.post : l.board);
                    a.set(i, y + 2, 0, post ? l.post : k.roll(544) < 0.5 ? l.pane : (i & 1) == 0 ? l.pane : l.board);
                    a.set(i, y + 3, 0, Frame.log(l.post, a.out.getAxis() == Direction.Axis.Z ? Direction.Axis.X : Direction.Axis.Z));
                });
                sh.cover(y + 4, false, new Shell.Part(o, false, k.roll(545) < 0.75 ? Shell.HIP : Shell.GABLE, 1, 1));
            }
            case PYRAMID -> {
                ring(t, y, (a, i) -> { a.paint(i, y + 1, wall); if (i == a.n / 2) a.set(i, y + 2, 0, l.bars); else a.paint(i, y + 2, wall); });
                int rise = k.roll(545) < 0.5 ? 4 : 3;
                f.field(t.x0(), t.z0(), t.x1(), t.z1(), y + 3, (x, z) -> 2 * (y + 3) + 1 + rise * Math.min(Math.min(x - t.x0(), t.x1() - x), Math.min(z - t.z0(), t.z1() - z)),
                        new Cover(Frame.plain(l.stoneSlab), Frame.plain(l.stoneStair), l.stone, l.stoneSlab));
            }
            default -> {
                for (int x = t.x0(); x <= t.x1(); x++) for (int z = t.z0(); z <= t.z1(); z++) if (part(t, round, x, z) == 2) {
                    k.set(x, y + 1, z, wall.at(x, y + 1, z));
                    boolean slot = round ? x == cx || z == cz : (x != t.x0() && x != t.x1() || z != t.z0() && z != t.z1()) && (x + z & 1) == 0;
                    k.set(x, y + 2, z, slot ? l.bars : wall.at(x, y + 2, z));
                    if (l.pitch == 1 || round) k.set(x, y + 3, z, corner.at(x, y + 3, z));
                }
                if (round) f.cone(cx, cz, 4.4, y + 3, k.roll(545) < 0.5 ? 2 : 1.5, l.tile);
                else sh.cover(l.pitch == 1 ? y + 4 : y + 3, false, new Shell.Part(t, t.d() > t.w(), k.roll(545) < 0.75 ? Shell.HIP : Shell.GABLE, 1, 1));
            }
        }
    }

    private interface Cell { void at(Face a, int i); }

    /** Every cell of the walls round a box, each corner once from both sides. */
    private void ring(Box b, int y, Cell cell) {
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) cell.at(a, i); }
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) for (int u = y + 1; u < y + 4; u++) k.set(x, u, z, Frame.AIR);
    }

    /** Little brackets under a crown that stands out, and its floor. */
    private void corbels(Box o, int y) {
        for (Direction q : Frame.SIDES) {
            Face a = f.face(o, q);
            for (int i = 1; i < a.n - 1; i++) if ((i & 1) == 1) a.put(i, y - 1, 0, stair(l.single == Wall.MUD ? l.arch : l.stoneStair, Direction.SOUTH, true));
            for (int i = 0; i < a.n; i++) a.paint(i, y, wall);
        }
        for (int x = o.x0() + 1; x < o.x1(); x++) for (int z = o.z0() + 1; z < o.z1(); z++) k.set(x, y, z, l.single == Wall.MUD ? l.floor.at(x, y, z) : l.p.dressed());
    }
}
