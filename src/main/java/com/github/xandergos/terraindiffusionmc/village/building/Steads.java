package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Wing;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Taverns and tall houses that are more than a front on the street: beside a yard with a gate, at the back of a forecourt, with a
 * kitchen house of their own, and taverns as one long hall under an open roof. What is no such plan is drawn by {@link House}, on
 * low plains by {@link Low} and {@link Ranges}.
 */
final class Steads {
    private enum Plan {
        /** A house front alone. */
        HOUSE,
        /** The house at the street, a yard with a gate beside it. */
        YARD,
        /** The house at the back of a forecourt. */
        FORE,
        /** A hall with its gable to the street, long tables under the open roof, rooms at its end (taverns). */
        HALL,
        /** The same along the street behind a covered walk (taverns). */
        LONG
    }

    private final Kit k;
    private final Shell sh;
    private final Look l;
    private final Yard yard;
    private final boolean tavern, flatLand, left;
    private final int w, d, zf;

    private Steads(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.l = sh.l;
        this.yard = new Yard(sh);
        this.tavern = k.s.type() == BuildingType.TAVERN;
        this.flatLand = l.t == Tradition.SAVANNA || l.t == Tradition.STEPPE;
        this.left = k.roll(451) < 0.5;
        this.w = k.w;
        this.d = k.d;
        this.zf = k.s.type().frontWall;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Steads h = new Steads(new Kit(s, c));
        Plan p = h.choose();
        if (p == Plan.HOUSE) { if (!h.flatLand || s.side() != 0) House.draw(s, c); else if (h.tavern) Low.draw(s, c); else Ranges.draw(s, c); return; }
        h.build(p);
        h.k.stage(30);
        h.yard.garden();
        h.k.flush();
    }

    private boolean fits(Plan p) {
        boolean town = k.s.side() != 0 || k.s.joinLeft() || k.s.joinRight() || k.s.joinBack() || k.s.arcade() || k.s.floors() > 2;
        return switch (p) {
            case HOUSE -> true;
            case YARD -> !town && w >= 16;
            case FORE -> !town && d >= 17;
            case HALL -> !town && tavern && d >= 13 && w <= 17 && k.s.floors() < 2;
            case LONG -> !town && tavern && w >= 15 && k.s.floors() < 2;
        };
    }

    private double liking(Plan p) {
        return switch (p) {
            case HOUSE -> flatLand ? 0.7 : 1.2;
            case YARD -> 1.2;
            case FORE -> 1.6;
            case HALL -> switch (l.t) { case NORTH_COAST, BOREAL, TROPICS, HIGHLAND -> 1.1; case SAVANNA, STEPPE -> 0.8; default -> 0.45; };
            case LONG -> switch (l.t) { case STEPPE, DESERT, SAVANNA, COAST -> 0.9; case INLAND, TROPICS, WET_HILLS -> 0.6; default -> 0.35; };
        };
    }

    private Plan choose() {
        double sum = 0;
        for (Plan p : Plan.values()) if (fits(p)) sum += liking(p);
        double r = k.roll(600) * sum;
        for (Plan p : Plan.values()) if (fits(p) && (r -= liking(p)) < 0) return p;
        return Plan.HOUSE;
    }

    private void build(Plan p) {
        sh.rhythm = (int) (4 * k.roll(452));
        k.stage(2);
        switch (p) {
            case YARD -> beside();
            case FORE -> behind();
            case HALL -> new Hall(sh, k.s.type().beds(k.s.variant())).draw(true, zf);
            default -> new Hall(sh, k.s.type().beds(k.s.variant())).draw(false, zf);
        }
    }

    /** The dwelling or taproom itself, on a view of its own. */
    private void house(int x, int z, int hw, int hd) {
        int o = flatLand && !tavern ? 1 : 0;   // the small houses of the plains have one row before the wall, not two
        k.view(x, z + o, hw, hd - o, Direction.NORTH, () -> {
            Shell s = new Shell(k);
            if (flatLand && tavern) { s.rhythm = sh.rhythm; new Hall(s, k.s.type().beds(k.s.variant())).draw(hw < hd + 2, 2); }
            else if (flatLand) new Cot(s).any();
            else new House(s).draw();
        });
    }

    // ================================================================================================= yards

    /** The house at the street and a yard beside it, closed by a wall with a gate; at its back a shelter or a small house. */
    private void beside() {
        int strip = Math.max(6, Math.min(9, w - (w > 19 ? 12 : 10))), hw = w - strip, hd = Math.min(d, flatLand ? 11 : hw > 11 ? 14 : 13), hx = left ? 0 : strip;
        int y0 = left ? hw : 0, y1 = left ? w - 1 : strip - 1, out = left ? w - 1 : 0, gx = left ? hw + strip / 2 - 1 : strip / 2 - 1;
        yard.paving(y0, zf - 1, y1, d - 2);
        if (d > hd) yard.paving(1, hd, w - 2, d - 2);
        house(hx, 0, hw, hd);
        yard.gate(gx, zf);
        yard.wall(y0, zf, y1, zf, 2);
        yard.wall(out, zf + 1, out, d - 1, 2);
        yard.wall(0, d - 1, w - 1, d - 1, 2);
        if (d > hd) yard.wall(w - 1 - out, hd, w - 1 - out, d - 1, 2);
        k.doorAt(gx, zf - 1, BuildingCatalogue.DOOR_CART);
        int back = y0 + (left ? 1 : 0);
        shelter(left ? back : 1, d - 6, strip - 2, gx);
        furnish(new Box(left ? hw : 1, zf + 3, left ? w - 2 : strip - 1, d - 7));
    }

    /** A forecourt open to the street or behind a wall, the house across its back. */
    private void behind() {
        int hd = Math.min(d - 6, flatLand ? 11 : d >= 21 ? 14 : 13), z0 = d - hd, hw = Math.min(w, flatLand ? 15 : w), hx = left ? 0 : w - hw;
        yard.paving(1, zf - 1, w - 2, z0);
        house(hx, z0, hw, hd);
        boolean open = tavern && k.roll(601) < 0.55;
        int gx = w / 2 - 1 + (k.roll(602) < 0.4 ? left ? 2 : -2 : 0);
        if (open) {   // a low wall with a gap
            for (int x = 0; x < w; x++) if (x < gx - 1 || x > gx + 2) k.set(x, 0, zf, l.stoneWall);
            for (int x : new int[]{gx - 1, gx + 2}) for (int y = 0; y < 2; y++) k.set(x, y, zf, y == 0 ? l.p.dressed() : l.stoneWall);
        } else { yard.gate(gx, zf); yard.wall(0, zf, w - 1, zf, 2); }
        for (int x : new int[]{0, w - 1}) if (open) { for (int z = zf + 1; z <= z0; z++) k.set(x, 0, z, l.stoneWall); } else yard.wall(x, zf + 1, x, z0, 2);
        for (int x = 0; x < w; x++) if (hw < w && (x < hx || x >= hx + hw)) yard.wall(x, d - 1, x, d - 1, 2);
        k.doorAt(gx, zf - 1, open ? BuildingCatalogue.DOOR_YARD : BuildingCatalogue.DOOR_CART);
        furnish(new Box(1, zf + 2, w - 2, z0));
    }

    /** A lean-to on posts at the back of the yard: firewood and barrels, or a table out of the rain. */
    private void shelter(int x0, int z0, int n, int way) {
        if (n < 3) return;
        Box b = new Box(x0, z0 + 2, x0 + n - 1, z0 + 4);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) if (!yard.bare(x, z)) return;
        for (int x : new int[]{b.x0(), b.x1()}) for (int y = 0; y < 3; y++) k.set(x, y, b.z0(), l.post);
        for (int x = b.x0(); x <= b.x1(); x++) {
            k.set(x, 3, b.z0(), Frame.log(l.post, Direction.Axis.X));
            for (int y = 0; y < 4; y++) k.set(x, y, b.z1(), y == 0 ? l.p.dressed() : Mass.timber(l.single) ? l.board : l.infill.at(x, y, b.z1()));
        }
        if (l.flat) for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0() + 1; z <= b.z1(); z++) k.set(x, 3, z, z == b.z1() ? l.infill.at(x, 3, z) : l.board);
        else for (int x = b.x0() - 1; x <= b.x1() + 1; x++) if (k.free(x, 4, b.z1()) || x >= b.x0() && x <= b.x1()) for (int z = b.z0() - 1; z <= b.z1(); z++) {
            int h = z - b.z0() + 1;   // half a block a row
            k.set(x, 3 + (h + 1) / 2, z, (h & 1) == 0 ? Kit.top(l.tile.slab().at(x, 4, z)) : Kit.bottom(l.tile.slab().at(x, 4, z)));
        }
        int mid = (b.x0() + b.x1()) / 2;
        if (k.free(mid, 2, b.z0())) k.set(mid, 2, b.z0(), Kit.hanging(B("lantern")));
        for (int x = b.x0(); x <= b.x1(); x++) {
            double q = k.h(x, 7, 3);
            if (tavern) k.put(x, 0, b.z1() - 1, stair(l.boardStair, Direction.SOUTH, false));
            else if (q < 0.4) k.put(x, 0, b.z1() - 1, Inside.barrel());
            else if (q < 0.7) { k.put(x, 0, b.z1() - 1, Frame.log(l.log, Direction.Axis.Z)); k.put(x, 1, b.z1() - 1, Frame.log(l.log, Direction.Axis.Z)); }
        }
    }

    /** What stands in a yard: a tree or a well in the middle, tables of a tavern, a bench, washing. */
    private void furnish(Box y) {
        if (y.w() < 4 || y.d() < 2) return;
        int cx = (y.x0() + y.x1()) / 2, cz = (y.z0() + y.z1()) / 2;
        double q = k.roll(603);
        k.stage(6);
        if (tavern) {
            int done = 0;
            for (int z = y.z0() + 1; z <= y.z1() - 1 && done < 4; z += 3) for (int x = y.x0() + 1; x + 1 <= y.x1() - 1 && done < 4; x += 5) if (table(x, z)) done++;
            if (y.w() > 7) yard.tree(y.x1() - 1, y.z0() + 1);
            return;
        }
        if (y.w() > 6 && y.d() > 4 && q < 0.4 && clear(cx, cz)) yard.well(cx, cz);
        else if (q < 0.8) yard.tree(left ? y.x1() - 1 : y.x0() + 1, cz);
        if (y.w() > 7 && q > 0.5) yard.line(y.x0() + 1, y.x0() + 5, y.z1());
    }

    private boolean clear(int cx, int cz) {
        for (int x = cx - 2; x <= cx + 2; x++) for (int z = cz - 2; z <= cz + 2; z++) if (!yard.bare(x, z) || k.nearDoor(x, z)) return false;
        return true;
    }

    /** A table for four under the open sky. */
    private boolean table(int x, int z) {
        for (int i = x - 1; i <= x + 2; i++) if (!yard.bare(i, z) || !k.free(i, 1, z) || k.nearDoor(i, z)) return false;
        for (int i = x; i < x + 2; i++) { k.set(i, 0, z, l.fence); k.set(i, 1, z, l.plate); }
        k.set(x - 1, 0, z, stair(l.boardStair, Direction.WEST, false));
        k.set(x + 2, 0, z, stair(l.boardStair, Direction.EAST, false));
        return true;
    }

    // ================================================================================================= halls

    /** A tavern of one storey: long tables under an open roof, a hearth, a bar before the store, chambers at the end. */
    private static final class Hall {
        private final Kit k;
        private final Shell sh;
        private final Frame f;
        private final Look l;
        private final Mass m;
        private final Inside in;
        private final Cot c;
        private final boolean left;
        private int want;

        Hall(Shell sh, int beds) {
            this.sh = sh;
            this.k = sh.k;
            this.f = sh.f;
            this.l = sh.l;
            this.m = new Mass(sh);
            this.in = m.in;
            this.c = new Cot(sh);
            this.want = beds;
            this.left = k.roll(604) < 0.5;
        }

        void draw(boolean gable, int zf) {
            int w = k.w, d = k.d;
            boolean walk = !gable && d >= 11, porch = gable && k.roll(605) < 0.5 && d >= 14;
            Box b = new Box(1, walk || porch ? zf + 2 : zf, w - 2, d - 2);
            Wall wall = l.single == Wall.LATTICE ? Wall.BOARDS : l.single;
            int high = Math.min(b.w(), b.d()) > 9 ? 5 : 4;
            Wing g = m.add(b, high, wall).roof(porch ? new Box(b.x0(), zf, b.x1(), b.z1()) : b, !gable, sh.ends()).floor(l.t == Tradition.STEPPE || l.t == Tradition.SAVANNA || l.t == Tradition.DESERT ? l.floor : m.work());
            g.ceiling = l.winter < 2 && !l.flat;   // open to the roof only where the winters are mild: the heat would go up there
            m.build();
            // ---- the end with the chambers and the store
            int deep = 4;
            Box end = gable ? new Box(b.x0(), b.z1() - deep, b.x1(), b.z1()) : left ? new Box(b.x1() - deep, b.z0(), b.x1(), b.z1()) : new Box(b.x0(), b.z0(), b.x0() + deep, b.z1());
            Box room = gable ? new Box(b.x0(), b.z0(), b.x1(), end.z0()) : left ? new Box(b.x0(), b.z0(), end.x0(), b.z1()) : new Box(end.x1(), b.z0(), b.x1(), b.z1());
            int n = gable ? b.w() : b.d(), cut = n / 2;
            for (int i = 1; i < n - 1; i++) for (int y = 0; y < high; y++) set(gable, end, i, 0, y);
            for (int j = 1; j < deep; j++) for (int y = 0; y < high; y++) set(gable, end, cut, j, y);
            if (!l.flat) sh.ceiling(end, high);
            if (!l.flat && !g.ceiling) for (int i = 1; i < n - 1; i++) {   // the boards go up to the roof
                int x = gable ? b.x0() + i : left ? end.x0() : end.x1(), z = gable ? end.z0() : b.z0() + i, u = k.roofUnderY(x, z);
                if (u != Integer.MAX_VALUE) for (int y = high; y < u && y < high + 9; y++) if (k.free(x, y, z)) k.set(x, y, z, in.boarding(x, y, z));
            }
            List<int[]> ways = new ArrayList<>();
            Box[] back = new Box[2];
            for (int s = 0; s < 2; s++) {
                int i0 = s == 0 ? 1 : cut + 1, i1 = s == 0 ? cut - 1 : n - 2, di = s == 0 ? cut - 1 : cut + 1;
                Direction out = gable ? Direction.NORTH : left ? Direction.WEST : Direction.EAST;
                Box q = gable ? new Box(b.x0() + i0, end.z0() + 1, b.x0() + i1, b.z1() - 1) : left ? new Box(end.x0() + 1, b.z0() + i0, end.x1() - 1, b.z0() + i1) : new Box(end.x0() + 1, b.z0() + i0, end.x1() - 1, b.z0() + i1);
                int x = gable ? b.x0() + di : left ? end.x0() : end.x1(), z = gable ? end.z0() : b.z0() + di;
                Face a = f.new Face(x, z, 1, out);
                a.set(0, 2, 0, in.boarding(x, 2, z));
                f.door(a, 0, 0, l.door, false);
                back[s] = q;
                ways.add(new int[]{a.px(0, -1), a.pz(0, -1), a.px(0, 1), a.pz(0, 1)});
            }
            // ---- the door to the street
            Face a = g.face(Direction.NORTH);
            int di = gable ? n / 2 : left ? (room.x0() + room.x1()) / 2 - b.x0() : (room.x0() + room.x1()) / 2 - b.x0();
            if (walk) c.veranda(b.x0(), b.x1(), b.z0(), high, a.px(di, 0), k.roll(606) < 0.5);
            m.door(g, Direction.NORTH, di);
            k.doorAt(a.px(di, 0), a.pz(di, 1), BuildingCatalogue.DOOR_FRONT);
            if (porch) porch(b, zf, high, a.px(di, 0));
            sh.sign(a, di + (di > a.n / 2 ? -2 : 2), 2);
            for (int s = -1; s <= 1; s += 2) if (Kit.full(a.at(di + s, 2, 0)) && a.free(di + s, 2, 1)) { a.put(di + s, 2, 1, facing(B("wall_torch"), Direction.NORTH)); break; }
            // ---- inside
            k.stage(5);
            int[] at = {a.px(di, -1), a.pz(di, -1)};
            Room r = in.room(room.grow(-1), 0, high, at, new int[]{ways.get(0)[2], ways.get(0)[3]}, new int[]{ways.get(1)[2], ways.get(1)[3]});
            c.fire(r, room.grow(-1), 0, high, at);
            Direction bar = gable ? left ? Direction.EAST : Direction.WEST : Direction.SOUTH;
            for (Direction q : new Direction[]{bar, bar.getOpposite(), Direction.SOUTH}) { int[] p = r.wallSpot(q); if (p != null && r.job(p[0], p[1], facing(B("smoker"), q.getOpposite()), "butcher")) break; }
            for (int i = 0; i < 2; i++) r.against(bar, facing(B("barrel"), bar.getOpposite()));
            tables(r);
            r.anywhere(B("brewing_stand"));
            r.anywhere(Inside.barrel());
            m.lights(g, r);
            for (int s = 0; s < 2; s++) {
                Room q = in.room(back[s], 0, high, new int[]{ways.get(s)[0], ways.get(s)[1]});
                if (s == 0 || want > 0) want -= in.chamber(q, s == 0 ? (want + 1) / 2 : want); else in.stores(q);
            }
            if (Mud.built(l)) new Mud(sh).paint(b);
        }

        private void set(boolean gable, Box end, int i, int j, int y) {
            int x = gable ? end.x0() + i : left ? end.x0() + j : end.x1() - j, z = gable ? end.z0() + j : end.z0() + i;
            k.set(x, y, z, in.boarding(x, y, z));
            for (int[] o : gable ? new int[][]{{j == 0 && i == 1 ? -1 : 0, 0}, {j == 0 && i == end.w() - 2 ? 1 : 0, 0}, {0, j == 3 ? 1 : 0}} : new int[][]{{0, j == 0 && i == 1 ? -1 : 0}, {0, j == 0 && i == end.d() - 2 ? 1 : 0}, {j == 3 ? left ? 1 : -1 : 0, 0}}) {
                if ((o[0] | o[1]) != 0 && Cot.glazed(k.at(x + o[0], y, z + o[1]))) k.set(x + o[0], y, z + o[1], Mass.timber(l.single) ? l.post : l.infill.at(x + o[0], y, z + o[1]));   // it meets the wall in a post
            }
        }

        /** The gable end left open as a porch: posts under the roof, a bench. */
        private void porch(Box b, int zf, int high, int doorX) {
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = zf; z < b.z0(); z++) k.set(x, -1, z, l.p.dressed());
            for (int x : new int[]{b.x0(), b.x1()}) for (int z = zf; z < b.z0(); z++) k.set(x, high, z, Frame.log(l.post, Direction.Axis.Z));
            for (int x = b.x0(); x <= b.x1(); x++) k.set(x, high, zf, Frame.log(l.post, Direction.Axis.X));
            int half = b.w() / 2;
            for (int x : new int[]{b.x0(), b.x0() + half - 2, b.x0() + b.w() - 1 - half + 2, b.x1()}) if (x != doorX) for (int y = 0; y < high; y++) k.set(x, y, zf, y == 0 ? l.p.dressed() : Mud.built(l) ? l.infill.at(x, y, zf) : l.post);
            f.upToRoof(f.face(b, Direction.NORTH), high + 1, sh.gablePaint(), l.boardSlab);
            k.put(b.x0() + 1, 0, b.z0() - 1, stair(l.boardStair, Direction.SOUTH, false));
        }

        /** Rows of long tables with benches, gaps between them to walk through. */
        private void tables(Room r) {
            boolean alongZ = r.nz >= r.nx;
            int len = alongZ ? r.nz : r.nx, wide = alongZ ? r.nx : r.nz, rows = Math.max(1, (wide - 1) / 5);
            for (int q = 0; q < rows; q++) {
                int o = rows == 1 ? wide / 2 : (2 * q + 1) * wide / (2 * rows);
                for (int i = 1; i < len - 1; i++) {
                    if (i % 5 == 0) continue;
                    int x = alongZ ? r.x0 + o : r.x0 + i, z = alongZ ? r.z0 + i : r.z0 + o;
                    if (!r.put(x, z, l.fence)) continue;
                    r.on(x, z, k.h(x, 1, z) < 0.12 ? B("candle") : l.plate);
                    if (alongZ) { r.put(x - 1, z, stair(l.boardStair, Direction.WEST, false)); r.put(x + 1, z, stair(l.boardStair, Direction.EAST, false)); }
                    else { r.put(x, z - 1, stair(l.boardStair, Direction.NORTH, false)); r.put(x, z + 1, stair(l.boardStair, Direction.SOUTH, false)); }
                }
            }
        }
    }
}
