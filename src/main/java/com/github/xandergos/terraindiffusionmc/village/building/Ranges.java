package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Low houses of several ranges: farmhouses, crofts and the houses of countries that build along the ground. One to three ranges lie
 * on the plot in one of the plans of {@link Plan}, each region with its own liking; a range is cut into rooms by board walls: a hall
 * with the hearth behind the front door, chambers, kitchen, store, a byre on farms. What the ranges leave free becomes a yard.
 */
final class Ranges {
    enum Plan {
        /** One range along the street, often behind a porch, with a lean-to at one end. */
        LONG,
        /** The same with a wing behind it. */
        ELL_BACK,
        /** A range at the back and a gabled wing to the street, a yard in the angle. */
        ELL_FRONT,
        /** A range at the back and two wings to the street. */
        YOU,
        /** A gabled middle part across a range. */
        TEE,
        /** One range with its gable to the street beside a yard. */
        END,
        /** A walled yard with the house along two of its sides. */
        COURT,
        /** House and kitchen or byre as two buildings. */
        PAIR,
        /** Round huts round a yard. */
        HUTS,
        /** Dwelling and byre in line under roofs of their own; the narrow plots of crofts. */
        INLINE,
        /** What {@link Low} builds. */
        OLD
    }

    /** One range: its walls, its rooms from one end to the other. */
    private final class Part {
        final Box b;
        final boolean along;
        final Wall wall;
        final List<Box> rooms = new ArrayList<>();

        Part(Box b, boolean along, Wall wall) { this.b = b; this.along = along; this.wall = wall; }
    }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Cot c;
    private final BuildingType type;
    private final boolean left, farm, jl, jr;
    private final int w, d, x0, x1, z1, high;
    private final List<Part> parts = new ArrayList<>();
    private final List<Box> boxes = new ArrayList<>();
    /** The part and side with the front door, and the row or column wanted for it. */
    private Part home;
    private Direction doorSide = Direction.NORTH;
    private int beasts;

    Ranges(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.c = new Cot(sh);
        this.type = k.s.type();
        this.farm = type == BuildingType.FARMHOUSE || type == BuildingType.CROFT;
        this.jl = k.s.joinLeft();
        this.jr = k.s.joinRight();
        this.w = k.w;
        this.d = k.d;
        this.x0 = jl ? 0 : 1;
        this.x1 = w - 1 - (jr ? 0 : 1);
        this.z1 = d - 2;
        this.left = k.roll(451) < 0.5;
        this.high = c.high();
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Ranges r = new Ranges(new Shell(new Kit(s, canvas)));
        Plan p = r.choose();
        if (p == Plan.OLD) { Low.draw(s, canvas); return; }
        r.build(p);
        r.k.stage(30);
        new Yard(r.sh).garden();
        r.k.flush();
    }

    // ================================================================================================= choice

    private boolean fits(Plan p) {
        boolean joined = jl || jr;
        return switch (p) {
            case OLD -> true;
            case LONG -> w >= 11;
            case ELL_BACK -> w >= 11 && d >= 11 && !l.flat;
            case ELL_FRONT -> !joined && w >= 11 && d >= 11;
            case YOU -> !joined && w >= 16;
            case TEE -> !joined && w >= 13 && !l.flat && l.single != Wall.TURF;
            case END -> !joined && w >= 11;
            case COURT -> !joined && w >= 11 && d >= 11;
            case PAIR -> !joined && w >= 16;
            case HUTS -> !joined && w >= 13 && l.single != Wall.TURF;
            case INLINE -> !joined && w <= 13 && d >= 13;
        };
    }

    private double liking(Plan p) {
        if (type == BuildingType.CROFT) return switch (p) { case OLD -> 1; case INLINE -> 3; case END -> 1.2; case HUTS -> l.t == Tradition.SAVANNA ? 3 : 0; case COURT -> l.flat ? 1.5 : 0; default -> 0; };
        return switch (l.t) {
            case STEPPE -> switch (p) { case LONG -> 2.2; case ELL_FRONT, END -> 1.4; case ELL_BACK -> 1; case YOU, TEE -> 0.8; case PAIR, OLD -> 0.6; default -> 0; };
            case SAVANNA -> switch (p) { case HUTS -> 2; case COURT -> 1.6; case YOU -> 1; case PAIR -> 0.9; case LONG, OLD -> 0.6; case ELL_FRONT -> 0.7; default -> 0; };
            case DESERT -> switch (p) { case COURT -> 2.2; case YOU -> 1.1; case ELL_FRONT -> 1; case END -> 0.7; case LONG, OLD -> 0.3; case PAIR -> 0.4; default -> 0; };
            case BOREAL -> switch (p) { case LONG, ELL_BACK, TEE -> 1; case PAIR -> 1.3; case ELL_FRONT -> 0.9; case YOU, END, OLD -> 0.6; default -> 0; };
            case NORTH_COAST -> switch (p) { case LONG -> 1.6; case PAIR -> 1.3; case END -> 1.1; case ELL_BACK, ELL_FRONT, OLD -> 0.7; case TEE -> 0.5; default -> 0; };
            case TROPICS -> switch (p) { case OLD -> 2; case LONG, PAIR -> 1.1; case TEE -> 0.9; case YOU, ELL_FRONT -> 0.7; case ELL_BACK, END -> 0.4; default -> 0; };
            case HIGHLAND -> switch (p) { case LONG, TEE -> 1; case ELL_BACK, PAIR, END -> 0.8; case ELL_FRONT -> 0.7; default -> 0; };
            default -> switch (p) { case LONG, ELL_FRONT -> 1.2; case ELL_BACK, TEE, END, COURT -> 0.8; case YOU, PAIR -> 0.7; default -> 0; };
        };
    }

    private Plan choose() {
        double sum = 0;
        for (Plan p : Plan.values()) if (fits(p)) sum += liking(p);
        double r = k.roll(510) * sum;
        for (Plan p : Plan.values()) if (fits(p) && (r -= liking(p)) < 0) return p;
        return Plan.OLD;
    }

    // ================================================================================================= plans

    private Part add(int a0, int b0, int a1, int b1, boolean along, Wall wall) {
        Part p = new Part(new Box(a0, b0, a1, b1), along, wall);
        parts.add(p);
        boxes.add(p.b);
        return p;
    }

    /** A box counted from the side the plan begins on. */
    private Box m(int a0, int b0, int a1, int b1) { return left ? new Box(a0, b0, a1, b1) : new Box(w - 1 - a1, b0, w - 1 - a0, b1); }

    private Part add(Box b, boolean along, Wall wall) { return add(b.x0(), b.z0(), b.x1(), b.z1(), along, wall); }

    /** A wall for the parts where nobody sleeps: now and then of another material. */
    private Wall other() {
        if (l.single == Wall.TURF || l.single == Wall.LIME || l.single == Wall.MUD || k.roll(511) > 0.45) return l.single;
        return Mass.timber(l.single) ? Wall.STONE : l.boards != null ? Wall.BOARDS : l.single;
    }

    private void build(Plan p) {
        sh.rhythm = (int) (4 * k.roll(452));
        k.stage(2);
        if (p == Plan.HUTS) { huts(); return; }
        boolean porch = false, shelf = k.roll(512) < switch (l.t) { case STEPPE, TROPICS -> 0.75; case COAST, INLAND, WET_HILLS, SAVANNA -> 0.5; case HIGHLAND, BOREAL -> 0.35; default -> 0.15; };
        int rd = d >= 13 && k.roll(513) < 0.5 ? 6 : 5, xm = w - 2;
        Box front = null;   // open ground towards the street
        Annex lean = null;
        switch (p) {
            case LONG, ELL_BACK -> {
                porch = shelf && d >= 10;
                int f0 = porch ? 3 : 1, deep = p == Plan.ELL_BACK ? 5 : Math.min(z1 - f0, rd + (d - f0 > 11 && k.roll(514) < 0.4 ? 1 : 0)), cut = p == Plan.LONG && !jl && !jr && w >= 15 ? new int[]{0, 0, 3, 4}[(int) (4 * k.roll(515))] : 0;
                Box b = jl || jr ? new Box(x0, f0, x1, f0 + deep) : m(1, f0, xm - cut, f0 + deep);
                home = add(b, true, l.single);
                if (cut > 0) lean = new Annex(sh, m(xm - cut, f0 + 1, xm, f0 + deep), left ? Direction.EAST : Direction.WEST, 3, farm || k.roll(468) < 0.4 ? Annex.Use.BYRE : Annex.Use.WOOD, Annex.wall(l, k.roll(469)), false);
                if (p == Plan.ELL_BACK) {
                    int ww = 5 + (w >= 16 ? 1 : 0);
                    if (z1 - f0 - deep >= 3) add(jl || jr ? left ? new Box(x0, f0 + deep, x0 + ww, z1) : new Box(x1 - ww, f0 + deep, x1, z1) : m(1, f0 + deep, 1 + ww, z1), false, other());
                }
            }
            case ELL_FRONT -> {
                int ww = w >= 16 ? 6 : 5, zr = z1 - 5;
                home = add(m(1, zr, xm, z1), true, l.single);
                add(m(1, 1, 1 + ww, zr), false, other());
                front = m(2 + ww, 1, xm, zr - 1);
                porch = shelf && zr >= 5;
            }
            case YOU -> {
                int ww = w >= 20 ? 6 : w >= 19 ? 5 : 4, wr = Math.min(ww, 5), zr = z1 - 5;
                home = add(m(1, zr, xm, z1), true, l.single);
                add(m(1, 1, 1 + ww, zr), false, l.single);
                int fore = zr > 6 && k.roll(516) < 0.5 ? 2 : 0;
                add(m(xm - wr, 1 + fore, xm, zr), false, other());
                front = m(2 + ww, 1, xm - wr - 1, zr - 1);
            }
            case TEE -> {
                int half = w >= 18 ? 4 : 3, at = w / 2 + (w >= 16 ? (int) (5 * k.roll(517)) - 2 : 0), f0 = 3 + (z1 > 9 && k.roll(514) < 0.4 ? 1 : 0);
                home = add(at - half, 1, at + half, z1, false, l.single);
                int back = Math.min(z1, f0 + 5);
                if (at - half - 1 >= 4) add(1, f0, at - half, back, true, l.single);
                if (xm - at - half >= 4) add(at + half, f0, xm, back, true, other());
            }
            case END -> {
                int ww = Math.min(w - 5, w >= 15 ? 7 : 6);
                home = add(m(1, 1, 1 + ww, z1), false, l.single);
                if (k.roll(518) < 0.6) doorSide = left ? Direction.EAST : Direction.WEST;
                front = m(2 + ww, 1, xm, z1);
            }
            case COURT -> {
                int zr = z1 - 4;
                home = add(m(1, zr, xm, z1), true, l.single);
                int ww = w >= 13 ? 5 : 4, fore = l.flat && k.roll(516) < 0.4 ? 1 + (int) (2 * k.roll(514)) : 0;
                if (zr - fore > 4) add(m(1, 1 + fore, 1 + ww, zr), false, other());
                front = m(2 + ww, 1, xm, zr - 1);
            }
            case PAIR -> {
                int a = (w * 5) / 9, back = k.roll(514) < 0.5 ? 0 : 2, bw = w - 2 - a - 3;
                home = add(m(1, 1, a, Math.min(z1, 1 + rd + 1)), true, l.single);
                add(m(xm - bw, 1 + back, xm, Math.min(z1, back + 1 + (d >= 14 ? 7 : 6))), bw > 6, other());
            }
            case INLINE -> {
                int cut = 1 + (int) Math.round((z1 - 1) * 0.55), ww = Math.min(w - 2 - (w > 9 ? 1 : 0), 8);
                home = add(m(1, 1, ww, cut), false, l.single);
                double q = k.roll(516);
                if (q < 0.4) add(m(1, cut, ww - (ww > 6 ? 1 : 0), z1), false, other());   // in line, a little narrower
                else if (q < 0.7) add(m(1, cut, xm, z1), true, other());   // across the end
                else add(m(w > 9 ? 2 : 1, cut + 3, xm, z1), z1 - cut - 3 < xm - 2, other());   // on its own
                if (w > 9 && k.roll(518) < 0.5) doorSide = left ? Direction.EAST : Direction.WEST;
            }
            default -> { }
        }
        if (lean != null) { sh.blind = lean.b; lean.walls(c.ground()); }
        for (Part q : parts) c.hollow(q.b, high);
        for (int j = parts.size() - 1; j >= 0; j--) { Part q = parts.get(j); c.walls(q.b, boxes, high, q.wall, true); }
        if (lean != null) lean.roof(House.NONE);
        roofs(p);
        // ---- rooms and doors
        for (Part q : parts) split(q);
        List<Box> linked = new ArrayList<>(home.rooms);
        List<Part> apart = new ArrayList<>();
        for (Part q : parts) if (q != home) { if (link(home, q)) linked.addAll(q.rooms); else apart.add(q); }
        Box hall = home.rooms.get(p == Plan.END || p == Plan.INLINE || p == Plan.TEE ? 0 : home.rooms.size() == 3 ? (int) (3 * k.roll(519)) : (int) (home.rooms.size() * k.roll(519)));
        Face a = f.face(home.b, doorSide);
        int i = place(a, hall);
        if (i < 0) { doorSide = Direction.NORTH; for (Box r : home.rooms) { a = f.face(home.b, doorSide); i = place(a, r); if (i >= 0) { hall = r; break; } } }
        int[] at = c.door(a, i);
        c.doorX = doorSide == Direction.NORTH ? a.px(i, 0) : -9;
        if (porch) porch(p, a, i, front);
        else if (doorSide == Direction.NORTH || k.roll(454) > 0.7) c.hood(a, i);
        if (front != null) yard(front, a, i, p == Plan.COURT);
        furnish(linked, hall, at);
        for (Part q : apart) shed(q);
        if (lean != null) { lean.openings(k.garden > 0); lean.furnish(in); }
        Part first = home;
        for (Part q : parts) if (q.b.z0() < first.b.z0()) first = q;
        k.stage(6);
        new Life(sh).dress(first.b, first == home ? c.doorX : -1, first.b, 1, true);
    }

    /** The cell of a side nearest the middle of a room where a front door can stand: open ground before it, floor behind it. */
    private int place(Face a, Box room) {
        int best = -1, far = 99, cx = (room.x0() + room.x1()) / 2, cz = (room.z0() + room.z1()) / 2, side = k.roll(455) < 0.5 ? 0 : k.roll(455) < 0.75 ? 1 : -1;
        for (int i = 1; i < a.n - 1; i++) {
            int x = a.px(i, 0), z = a.pz(i, 0), ox = a.px(i, 1), oz = a.pz(i, 1);
            if (!room.in(a.px(i, -1), a.pz(i, -1)) || !k.free(a.px(i, -1), 0, a.pz(i, -1)) || !a.plot(i, 1)) continue;
            boolean out = true;
            for (Box b : boxes) out &= !b.in(ox, oz);
            if (sh.blind != null) out &= !sh.blind.in(ox, oz);
            int q = a.out.getAxis() == Direction.Axis.Z ? Math.abs(x - cx - side) : Math.abs(z - cz - side);
            if (out && q < far) { far = q; best = i; }
        }
        return best;
    }

    private void roofs(Plan p) {
        List<Shell.Part> ps = new ArrayList<>();
        int ends = sh.ends();
        for (Part q : parts) {
            Box b = q.b, r = b;
            if (q != home) {   // a wing runs on under the ridge of the main range
                Box h = home.b;
                int half = (home.along ? h.d() : h.w()) / 2;
                if (home.along && !q.along && b.z1() == h.z0()) r = new Box(b.x0(), b.z0(), b.x1(), h.z0() + half);
                else if (home.along && !q.along && b.z0() == h.z1()) r = new Box(b.x0(), h.z1() - half, b.x1(), b.z1());
                else if (!home.along && q.along && b.x1() == h.x0()) r = new Box(b.x0(), b.z0(), h.x0() + half, b.z1());
                else if (!home.along && q.along && b.x0() == h.x1()) r = new Box(h.x1() - half, b.z0(), b.x1(), b.z1());
            }
            if (l.flat) sh.flat(b, List.of(), high, false);
            else ps.add(new Shell.Part(r, q.along, r == b || ends != Shell.HIP || k.roll(467) < 0.5 ? ends : Shell.GABLE, c.eave(), 1));
        }
        if (l.flat) return;
        sh.cover(high + 1, false, ps.toArray(new Shell.Part[0]));
        for (Part q : parts) sh.ceiling(q.b, high);
        for (Part q : parts) for (Direction s : Frame.SIDES) {   // the tops of walls between two ranges
            Face a = f.face(q.b, s);
            for (int i = 0; i < a.n; i++) { int x = a.px(i, 0), z = a.pz(i, 0), u = k.roofUnderY(x, z); if (u != Integer.MAX_VALUE && u >= high + 1 && k.free(x, high + 1, z)) k.set(x, high + 1, z, Kit.bottom(l.boardSlab)); }
        }
        if (l.pitch == 2 && !l.turf) for (Part q : parts) sh.gableWindows(q.b, high + 1);
    }

    /** Cuts a range into rooms of four to six cells with doors in a row near the back wall. */
    private void split(Part p) {
        Box b = p.b.grow(-1);
        int n = p.along ? b.w() : b.d(), o = p.along ? b.d() : b.w(), count = Math.max(1, (int) Math.round((n + 1) / (type == BuildingType.HOUSE && n < 13 ? 6.0 : 6.4))), s = p.along ? b.x0() : b.z0();
        if (o < 3) count = 1;
        for (int j = 0, a = s; j < count; j++) {
            int e = j == count - 1 ? s + n - 1 : s + Math.round((j + 1) * (n + 1) / (float) count) - 2;
            p.rooms.add(p.along ? new Box(a, b.z0(), e, b.z1()) : new Box(b.x0(), a, b.x1(), e));
            if (j == count - 1) break;
            int at = e + 1, d0 = o > 3 ? 1 : 0;
            in.partition(b, p.along, at, p.along ? b.z1() - d0 : left ? b.x1() - d0 : b.x0() + d0, 0, high);
            for (int q : p.along ? new int[]{b.z0() - 1, b.z1() + 1} : new int[]{b.x0() - 1, b.x1() + 1}) for (int y = 0; y < high; y++) {
                int x = p.along ? at : q, z = p.along ? q : at;
                if (Cot.glazed(k.at(x, y, z))) k.set(x, y, z, Mass.timber(p.wall) ? l.post : l.infill.at(x, y, z));
            }
            a = at + 1;
        }
    }

    /** A door through the wall that two ranges share, or nothing where they stand apart. */
    private boolean link(Part a, Part b) {
        List<int[]> at = new ArrayList<>();
        for (Direction q : Frame.SIDES) {
            Face s = f.face(a.b, q);
            for (int i = 1; i < s.n - 1; i++) {
                int ix = s.px(i, -1), iz = s.pz(i, -1), ox = s.px(i, 1), oz = s.pz(i, 1);
                if (b.b.inside(ox, oz) && a.b.inside(ix, iz) && k.free(ix, 0, iz) && k.free(ix, 1, iz) && k.free(ox, 0, oz) && k.free(ox, 1, oz)) at.add(new int[]{s.px(i, 0), s.pz(i, 0), q.get2DDataValue()});
            }
        }
        if (at.isEmpty()) return false;
        int[] c = at.get(at.size() / 2);
        Face s = f.new Face(c[0], c[1], 1, Direction.from2DDataValue(c[2]));
        f.door(s, 0, 0, l.door, false);
        s.set(0, 2, 0, l.single == Wall.LIME || l.single == Wall.MUD ? l.infill.at(c[0], 2, c[1]) : Frame.log(l.post, Direction.Axis.X));
        return true;
    }

    // ================================================================================================= rooms

    /** Chambers first, then the byre of a farm, kitchen and store; what beds are left stand in the hall by the fire. */
    private void furnish(List<Box> rooms, Box hall, int[] at) {
        k.stage(5);
        List<Box> rest = new ArrayList<>(rooms);
        rest.remove(hall);
        List<Room> free = new ArrayList<>();
        boolean byre = farm && rest.size() > 1 && parts.size() == linkedParts(rooms);
        for (int j = 0; j < rest.size(); j++) {
            Box b = rest.get(j);
            if (byre && j == rest.size() - 1) { byre(b); continue; }
            Room r = in.room(b, 0, high);
            if (c.want > 0 && (c.want > 1 || j == 0)) c.want -= in.chamber(r, Math.min(2, c.want)); else free.add(r);
        }
        Room h = in.room(hall, 0, high, at);
        c.fire(h, hall, 0, high, at);
        if (c.want > 0) c.want -= h.beds(c.want);
        for (int j = 0; j < free.size(); j++) {
            Room r = free.get(j);
            if (c.want > 0) { c.want -= in.chamber(r, c.want); continue; }
            if (farm && j == 0) farmer(r);
            if (j % 2 == 0) in.kitchen(r); else in.stores(r);
        }
        if (farm && free.isEmpty() && !byre) farmer(h);
        in.hall(h, false);
    }

    private int linkedParts(List<Box> rooms) { int n = 0; for (Part p : parts) if (rooms.containsAll(p.rooms)) n++; return n; }

    private void farmer(Room r) {
        for (Direction q : new Direction[]{Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            int[] s = r.wallSpot(q);
            if (s != null && r.job(s[0], s[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer")) return;
        }
    }

    /** Beasts, their manger, and a gate of their own where the wall looks into the open. */
    private void byre(Box b) {
        gate(b);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, -1, z, B(k.h(x, 0, z) < 0.6 ? "coarse_dirt" : "gravel"));
        Room r = in.room(b, 0, high);
        boolean east = k.roll(520) < 0.5;
        farmer(r);
        in.byre(r, east ? b.x1() : b.x0(), b.z1(), beasts++ < 2 ? new String[]{"cow", "sheep", "goat"} : new String[0]);
        r.anywhere(B("hay_block"));
        in.lamps(r);
    }

    private void gate(Box b) {
        for (Direction q : left ? new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH} : new Direction[]{Direction.WEST, Direction.EAST, Direction.SOUTH, Direction.NORTH}) {
            Face a = f.face(b.grow(1), q);
            boolean ok = false;
            for (Part p : parts) ok |= p.rooms.contains(b) && switch (q) { case NORTH -> p.b.z0() == b.z0() - 1; case SOUTH -> p.b.z1() == b.z1() + 1; case WEST -> p.b.x0() == b.x0() - 1; default -> p.b.x1() == b.x1() + 1; };
            int i = place(a, b);
            if (!ok || i < 0 || sh.party(q, a.n > 0 ? b.grow(1) : b)) continue;
            c.door(a, i);
            return;
        }
    }

    /** A building of its own beside the house: byre on a farm, else kitchen or store. */
    private void shed(Part p) {
        k.stage(7);
        for (int j = 0; j < p.rooms.size(); j++) {
            Box b = p.rooms.get(j);
            if (farm && j == 0) { byre(b); continue; }
            if (j == 0) gate(b);
            Room r = in.room(b, 0, high);
            if (c.want > 0) { c.want -= in.chamber(r, c.want); continue; }
            if ((j & 1) == 0) in.kitchen(r); else in.stores(r);
        }
    }

    // ================================================================================================= outside

    private void porch(Plan p, Face a, int i, Box front) {
        int zw = home.b.z0(), p0 = home.b.x0(), p1 = home.b.x1(), skip = a.px(i, 0);
        if (front != null) { p0 = front.x0(); p1 = front.x1(); }
        else if (!jl && !jr && k.roll(462) < 0.35) { if (2 * skip < p0 + p1) p1 = (p0 + p1) / 2; else p0 = (p0 + p1) / 2; }
        for (int x = p0; x <= p1; x++) for (int y = 2; y < high; y++) for (int z = zw - 1; z >= zw - 2; z--) if (Kit.isShutter(k.at(x, y, z))) k.set(x, y, z, Frame.AIR);
        c.veranda(p0, p1, zw, high, skip, k.roll(463) < 0.5);
        k.stage(6);
        int s = 2 * skip > p0 + p1 ? -1 : 1;
        if (l.flat) k.put(skip + s, 1, zw - 1, Kit.hanging(B("lantern"))); else c.lamp(skip + s, 2, zw - 1);
        if (skip + 3 * s > p0 && skip + 3 * s < p1) k.put(skip + 3 * s, 0, zw - 1, stair(l.boardStair, Direction.SOUTH, false));
    }

    /** The yard before or beside the house: a way to the door, a wall with a gate or a fence to the street, a tree or a bush in the ground. */
    void yard(Box b, Face a, int di, boolean walled) {
        k.stage(4);
        Yard y = new Yard(sh);
        int dx = a.px(di, 1), dz = a.pz(di, 1), gx = doorSide == Direction.NORTH ? Math.max(b.x0() + 1, Math.min(b.x1() - 2, dx)) : (b.x0() + b.x1()) / 2;
        double q = k.roll(521);
        boolean dry = l.flat || l.t == Tradition.SAVANNA;
        if (dry || k.roll(522) < 0.35) y.paving(b.x0(), 2, b.x1(), b.z1());
        else for (int z = 1; z <= dz; z++) for (int x = Math.min(gx, dx) - (z == dz ? 0 : 0); x <= Math.max(gx, dx); x++) if (x == gx || z == dz) k.set(x, -1, z, k.h(x, 4, z) < 0.6 ? l.p.rubble() : B("gravel"));
        if (walled || dry && q < 0.7 || q < 0.35) {
            for (int x = b.x0(); x <= b.x1(); x++) k.set(x, -1, 1, l.p.rubble());
            if (b.w() >= 4) y.gate(gx, 1); else gx = b.x0() + 1;
            y.wall(b.x0(), 1, b.x1(), 1, 2);
            if (b.w() < 4) for (int j = 0; j < 4; j++) k.set(gx, j, 1, Frame.AIR);
            int edge = left ? b.x1() : b.x0();
            if ((walled || q < 0.5) && b.z1() > 2 && k.free(edge + (left ? 1 : -1), 0, 2)) y.wall(edge, 2, edge, b.z1(), 2);
        } else if (q < 0.75) {   // a fence with a gap
            for (int x = b.x0(); x <= b.x1(); x++) if (x != gx && x != gx + 1) k.put(x, 0, 1, l.fence);
        }
        int row = Math.min(b.z1(), 2);
        for (int x : new int[]{gx + 1 > b.x1() ? b.x0() : b.x1() - (walled ? 1 : 0), b.x1(), b.x0()})   // not behind a leaf of the gate
            if (k.free(x, 0, row) && !k.nearDoor(x, row)) { k.put(x, 0, row, Inside.barrel()); break; }
        int tx = 2 * gx > b.x0() + b.x1() ? b.x0() + 1 : b.x1() - 2, tz = Math.min(b.z1() - 1, 4);
        if (b.w() >= 6 && b.d() >= 5 && Math.abs(tx - gx) > 1 && Math.abs(tz - dz) > 1) y.tree(tx, tz);
        for (int x : new int[]{b.x0(), b.x1() - 1}) if (Math.abs(x - gx) > 1 && Math.abs(x - dx) > 1 && y.bare(x, 2) && !k.nearDoor(x, 2) && l.t != Tradition.DESERT && k.roll(523) < 0.7) {
            k.set(x, -1, 2, B("grass_block"));
            k.set(x, 0, 2, B((x & 1) == 0 ? "azalea" : "flowering_azalea"));
        }
    }

    // ================================================================================================= round huts

    /** Three or four round huts, one for the family's hall, others to sleep and for stores, joined by a low wall round their yard. */
    private void huts() {
        List<int[]> at = new ArrayList<>();   // {column, row, radius}: the family's hall, then what finds room round the yard
        int mx = left ? 4 : w - 5, want = w * d > 240 ? 5 : 4;
        at.add(new int[]{mx, z1 - 3, 3});
        for (int n = 0; n < want - 1; n++) for (int r = n == 0 && w * d > 200 ? 3 : 2; r >= 2; r--) {
            int[] best = null;
            double far = 0;
            for (int x = 1 + r; x <= w - 2 - r; x++) for (int z = 1 + r; z <= z1 - r; z++) {
                if (Math.abs(x - w / 2) <= r + 1 && z <= 3 + r) continue;   // the gate
                double q = 0.8 * k.h(x, 510 + n, z), near = 99;
                for (int[] o : at) near = Math.min(near, Math.hypot(x - o[0], z - o[1]) - r - o[2]);
                if (near < 1.9) continue;
                q += 2 - Math.min(near, 4) / 2 + (x == 1 + r || x == w - 2 - r ? 0.8 : 0) + (z == 1 + r || z == z1 - r ? 0.8 : 0);   // close together, along the edge
                if (q > far) { far = q; best = new int[]{x, z, r}; }
            }
            if (best != null) { at.add(best); break; }
        }
        new Yard(sh).paving(1, 1, w - 2, z1);
        double pitch = k.roll(475) < 0.7 ? 2 : 1.5;
        for (int[] q : at) {
            c.circle(q[0], q[1], q[2], 3);
            c.roundRoof(q[0], q[1], q[2], 1.45, 3, 3, pitch, false);
        }
        // a wall from hut to hut along the edge of the plot
        for (int x = 1; x < w - 1; x++) for (int z = 1; z <= z1; z++) {
            if (x != 1 && x != w - 2 && z != 1 && z != z1 || Math.abs(x - w / 2) < 2 && z == 1 || !k.free(x, 0, z) || !k.free(x, 1, z)) continue;
            k.set(x, -1, z, l.p.rubble());
            k.set(x, 0, z, c.base().at(x, 0, z));
            if (k.free(x, 1, z) && k.free(x, 2, z)) k.set(x, 1, z, l.infillSlab);
        }
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
        for (int j = 0; j < at.size(); j++) {
            int[] q = at.get(j);
            int rr = q[2];
            Direction o = j == 0 ? Direction.NORTH : q[1] > z1 - 2 - rr && Math.abs(q[0] - w / 2) < 3 ? Direction.NORTH : q[0] < w / 2 ? Direction.EAST : Direction.WEST;   // all doors look into the yard
            Face a = f.new Face(q[0] + o.getStepX() * rr, q[1] + o.getStepZ() * rr, 1, o);
            f.door(a, 0, 0, l.door, false);
            for (int y = 0; y < 2; y++) a.set(0, y, 1, Frame.AIR);
            Direction s = o.getClockWise();
            k.set(q[0] + s.getStepX() * rr, 1, q[1] + s.getStepZ() * rr, l.pane);
            int[] door = {q[0] + o.getStepX() * (rr - 1), q[1] + o.getStepZ() * (rr - 1)};
            Box b = new Box(q[0] - rr + 1, q[1] - rr + 1, q[0] + rr - 1, q[1] + rr - 1);
            k.stage(5);
            Room h = in.room(b, 0, 3, door);
            if (j > 0 && c.want > 0) { c.want -= in.chamber(h, c.want); continue; }
            if (j == 0) {
                if (at.size() == 1) c.want -= h.beds(c.want);
                c.fire(h, b, 0, 3, door);
                if (farm) farmer(h);
                if (c.want > 2) c.want -= h.beds(1);
                in.hall(h, false);
            } else if (rr > 2) in.stores(h);
            else { h.anywhere(Inside.barrel()); h.anywhere(B("hay_block")); h.lamp(); }
        }
        k.stage(6);
        Yard y = new Yard(sh);
        int tx = 0, tz = 0;
        double room = 2.6;
        for (int x = 3; x < w - 3; x++) for (int z = 4; z < d - 3; z++) {
            double near = Math.abs(x - w / 2) < 2 ? 0 : 9;
            for (int[] o : at) near = Math.min(near, Math.hypot(x - o[0], z - o[1]) - o[2]);
            if (near > room) { room = near; tx = x; tz = z; }
        }
        if (tx > 0) y.tree(tx, tz);
        if (k.free(w / 2 - 2, 0, 2) && !k.nearDoor(w / 2 - 2, 2)) { k.put(w / 2 - 2, 0, 2, Inside.barrel()); k.put(w / 2 - 2, 1, 2, B("lantern")); }
    }
}
