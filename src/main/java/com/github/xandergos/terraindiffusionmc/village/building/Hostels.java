package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Inns by the road: low ranges round a yard with a well. Which sides of the yard are built on, whether the coach drives through the
 * front range or past the house, and what each range holds (common room, guests, stable, stores) differ from inn to inn; dry
 * countries close the yard on all sides, others leave it open to the road or to the fields behind.
 */
final class Hostels {
    private enum Plan {
        /** What {@link Civic} builds: a house of two storeys, a gate beside it, the stable behind. */
        OLD,
        /** Ranges on all four sides, a passage through the front one. */
        CLOSED,
        /** A front range with a passage and one range behind it. */
        HOOK,
        /** The house at the back of the yard, two wings to the road. */
        OPEN,
        /** A house along the road, a gate beside it, a range across the back. */
        ROWS
    }

    private enum Use { COMMON, KITCHEN, GUESTS, STABLE, STORE }

    /** One closed part: its walls, which way its ridge runs, which side looks into the yard. */
    private record Part(Box b, boolean along, Direction yard, Use use) { }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Cot c;
    private final Yard yard;
    private final int w, d, high;
    private final boolean left;
    private final List<Part> parts = new ArrayList<>();
    private final List<Box> boxes = new ArrayList<>();
    private int want, beasts;
    /** A front range of two storeys: its walls, and the row of its upper ceiling; null and 0 where all is low. */
    private Box front;
    private int top;
    private int[] foot;

    private Hostels(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.c = new Cot(sh);
        this.yard = new Yard(sh);
        this.w = k.w;
        this.d = k.d;
        this.high = c.high();
        this.left = k.roll(451) < 0.5;
        this.want = k.s.type().beds(k.s.variant());
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Hostels h = new Hostels(new Shell(new Kit(s, canvas)));
        Plan p = h.choose();
        if (p == Plan.OLD) { Civic.draw(s, canvas); return; }
        h.build(p);
        h.k.stage(30);
        h.yard.garden();
        h.k.flush();
    }

    private Plan choose() {
        double sum = 0;
        for (Plan p : Plan.values()) if (fits(p)) sum += liking(p);
        double r = k.roll(570) * sum;
        for (Plan p : Plan.values()) if (fits(p) && (r -= liking(p)) < 0) return p;
        return Plan.HOOK;
    }

    private boolean fits(Plan p) {
        return switch (p) {
            case OLD -> w >= 17 && d >= 19;
            case CLOSED -> w >= 21 && d >= 17;
            case HOOK -> true;
            case OPEN -> w >= 17 && d >= 15;
            case ROWS -> d >= 18;
        };
    }

    private double liking(Plan p) {
        boolean closed = l.t == Tradition.DESERT || l.t == Tradition.STEPPE || l.t == Tradition.SAVANNA;
        return switch (p) {
            case OLD -> closed ? 0.4 : l.t == Tradition.COAST || l.t == Tradition.INLAND || l.t == Tradition.HIGHLAND || l.t == Tradition.WET_HILLS ? 1.6 : 0.9;
            case CLOSED -> closed ? 2.5 : l.t == Tradition.COAST || l.t == Tradition.INLAND ? 1 : 0.2;
            case HOOK -> 1;
            case OPEN -> l.t == Tradition.TROPICS || l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST ? 1.4 : 0.8;
            case ROWS -> l.t == Tradition.NORTH_COAST || l.t == Tradition.BOREAL || l.t == Tradition.STEPPE ? 1.3 : 0.6;
        };
    }

    // ================================================================================================= plans

    private Box m(int a0, int b0, int a1, int b1) { return left ? new Box(a0, b0, a1, b1) : new Box(w - 1 - a1, b0, w - 1 - a0, b1); }

    private void add(Box b, boolean along, Direction yard, Use use) { parts.add(new Part(b, along, yard, use)); boxes.add(b); }

    private void build(Plan p) {
        sh.rhythm = (int) (4 * k.roll(452));
        k.stage(2);
        int x1 = w - 2, z1 = d - 2, deep = w >= 21 ? 6 : 5, fd = d >= 19 ? 6 : 5;
        Direction near = left ? Direction.EAST : Direction.WEST, far = near.getOpposite();   // the side of the yard as seen from the ranges
        Box pass = null, court;
        switch (p) {
            case CLOSED -> {
                int g = k.roll(571) < 0.5 ? w / 2 - 1 : deep + 2;   // the passage in the middle, or towards one end
                pass = m(g, 1, g + 2, 1 + fd);
                add(m(1, 1, g - 1, 1 + fd), true, Direction.SOUTH, g > 8 ? Use.COMMON : Use.KITCHEN);
                add(m(g + 3, 1, x1, 1 + fd), true, Direction.SOUTH, g > 8 ? Use.KITCHEN : Use.COMMON);
                add(m(1, 1 + fd, 1 + deep, z1), false, near, Use.GUESTS);
                add(m(x1 - deep, 1 + fd, x1, z1), false, far, Use.STABLE);
                if (d >= 20) { add(m(1 + deep, z1 - 5, x1 - deep, z1), true, Direction.NORTH, Use.STORE); court = m(2 + deep, 2 + fd, x1 - deep - 1, z1 - 6); }
                else court = m(2 + deep, 2 + fd, x1 - deep - 1, z1);
            }
            case HOOK -> {
                boolean edge = w < 17 || k.roll(571) < 0.5;
                int g = edge ? x1 - 3 : 1 + (int) Math.round((x1 - 1) * 0.58);
                pass = m(g, 1, edge ? x1 : g + 2, 1 + fd);
                add(m(1, 1, g - 1, 1 + fd), true, Direction.SOUTH, Use.COMMON);
                if (!edge && x1 - g - 3 >= 4) add(m(g + 3, 1, x1, 1 + fd), true, Direction.SOUTH, Use.KITCHEN);
                add(m(1, 1 + fd, 1 + deep, z1), false, near, Use.GUESTS);
                court = m(2 + deep, 2 + fd, x1 - 1, z1 - 1);
            }
            case OPEN -> {
                add(new Box(1, z1 - fd, x1, z1), true, Direction.NORTH, Use.COMMON);
                int fore = k.roll(571) < 0.4 ? 3 : 1;
                add(m(1, 1, 1 + deep, z1 - fd), false, near, Use.GUESTS);
                add(m(x1 - deep, fore, x1, z1 - fd), false, far, Use.STABLE);
                court = m(2 + deep, 1, x1 - deep - 1, z1 - fd - 1);
            }
            default -> {
                int g = x1 - 3;
                add(m(1, 1, g - 1, 1 + fd), true, Direction.SOUTH, Use.COMMON);
                add(new Box(1, z1 - 5, x1, z1), true, Direction.NORTH, Use.GUESTS);
                court = new Box(1, 2 + fd, x1, z1 - 6);
            }
        }
        for (Part q : parts) c.hollow(q.b, high);
        boolean stalls = false;
        for (Part q : parts) stalls |= q.use == Use.STABLE;
        if (upper(p, court, fd)) {
            top = high + 4;
            for (Part q : parts) if (fore(q)) front = front == null ? q.b : new Box(Math.min(front.x0(), q.b.x0()), 1, Math.max(front.x1(), q.b.x1()), q.b.z1());
            if (pass != null) front = new Box(Math.min(front.x0(), pass.x0()), 1, Math.max(front.x1(), pass.x1()), front.z1());
            // the guests sleep upstairs, so the wing is free for their horses
            if (!stalls && k.roll(572) < 0.8) for (int j = 0; j < parts.size(); j++) if (parts.get(j).use == Use.GUESTS) { Part q = parts.get(j); parts.set(j, new Part(q.b, q.along, q.yard, Use.STABLE)); }
        }
        Wall low = l.single == Wall.LATTICE || front != null && Mass.timber(l.single) && (l.t != Tradition.BOREAL && l.t != Tradition.NORTH_COAST || k.roll(578) < 0.3) ? Wall.STONE : l.single;
        for (int j = parts.size() - 1; j >= 0; j--) {
            Part q = parts.get(j);
            c.walls(q.b, boxes, high, q.use == Use.STABLE ? stable() : front == null || fore(q) ? low : l.single == Wall.LATTICE ? Wall.STONE : l.single, true);
        }
        if (pass != null) passage(pass);
        roofs(pass);
        k.stage(4);
        yard.paving(court.x0(), court.z0(), court.x1(), court.z1());
        fence(p, court, pass, fd);
        List<int[]> doors = front == null ? List.of() : gallery(p, court, pass);
        for (Part q : parts) furnish(q, p);
        if (front != null) lodgers(doors);
        k.stage(6);
        outside(court, p);
    }

    /** Whether a part lies along the road in the front range. */
    private boolean fore(Part q) { return q.along && q.b.z0() == 1; }

    /** Two storeys at the road where there is money and room for the stair in the yard. */
    private boolean upper(Plan p, Box court, int fd) {
        if (p == Plan.OPEN || court.w() < 6 || p != Plan.ROWS && court.d() < high + 5 || p == Plan.ROWS && court.d() < 5) return false;
        return k.roll(577) < switch (l.t) {
            case COAST, INLAND, WET_HILLS, HIGHLAND -> 0.7;
            case DESERT, TROPICS -> 0.5;
            case BOREAL, NORTH_COAST -> 0.45;
            case STEPPE -> 0.25;
            case SAVANNA -> 0.15;
        };
    }

    /** The upper floor's walls and floor over the front range, with the roofs of the wings against its back. */
    private void raise() {
        Wall w = l.flat || !Mass.timber(l.single) ? l.single : l.above;
        Box in = front.grow(-1);
        for (int x = front.x0(); x <= front.x1(); x++) for (int z = front.z0(); z <= front.z1(); z++) for (int y = high + 1; y <= top + 1; y++) k.set(x, y, z, Frame.AIR);
        for (int x = in.x0(); x <= in.x1(); x++) for (int z = in.z0(); z <= in.z1(); z++) k.set(x, high, z, (x - in.x0()) % 3 == 1 && !l.flat ? Frame.log(l.post, Direction.Axis.Z) : l.board);
        sh.storey(front, List.of(front), high + 1, top - 1, w, false);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(front, q);
            sh.plate(a, top, w);
            boolean[] win = sh.windows(a.n, q, sh.open(a, front, List.of(front)), w, true);
            for (int i = 1; i < a.n - 1; i++) if (win[i] && a.free(i, high + 2, 1)) c.pane(w, a, i, high + 2, w == Wall.STONE || w == Wall.MUD ? 1 : 2);
        }
    }

    /** The gallery along the yard and its stair; returns the doors to it as cells of the back wall. */
    private List<int[]> gallery(Plan p, Box court, Box pass) {
        int z = front.z1() + 1, x0 = court.x0(), x1 = court.x1(), n = high + 1;
        if (p == Plan.ROWS) { x0 = Math.max(2, Math.max(x0, front.x0())); x1 = Math.min(w - 3, Math.min(x1, front.x1())); }
        boolean along = p == Plan.ROWS;
        int sx = along ? left ? x0 : x1 : left ? x1 : x0;
        BlockState post = l.flat ? l.post : l.fence;
        for (int x = x0; x <= x1; x++) {
            k.set(x, high, z, l.board);
            k.set(x, high, z + 1, x == sx ? l.board : Frame.log(l.post, Direction.Axis.X));
            for (int y = high + 1; y < high + 4; y++) for (int o = 0; o < 2; o++) if (Kit.isShutter(k.at(x, y, z + o)) || !k.free(x, y, z + o)) k.set(x, y, z + o, Frame.AIR);
            if (x != sx) k.set(x, high + 1, z + 1, l.fence);
            boolean way = pass != null && x >= pass.x0() && x <= pass.x1() && x != court.x0() && x != court.x1();
            if (x != sx && !way && (x - x0) % 4 == 0 || !way && (x == x0 || x == x1) || pass != null && (x == pass.x0() - 1 || x == pass.x1() + 1)) for (int y = 0; y < high; y++) k.set(x, y, z + 1, l.post);
        }
        BlockState under = l.flat || l.single == Wall.MUD || l.single == Wall.LIME ? l.infill.at(sx, 0, z) : l.p.rubble();
        BlockState step = Mass.timber(l.single) ? l.boardStair : l.arch;
        if (along) { int s = left ? 1 : -1; f.flight(sx + s * n, 0, z + 2, left ? Direction.WEST : Direction.EAST, n, step, under); k.set(sx, high, z + 2, l.board); foot = new int[]{sx + s * (n + 1), z + 2}; }
        else { f.flight(sx, 0, z + 1 + n, Direction.NORTH, n, step, under); foot = new int[]{sx, z + 2 + n}; }
        List<int[]> doors = new ArrayList<>();
        Face a = f.face(front, Direction.SOUTH);
        Box in = front.grow(-1);
        int count = Math.max(2, (in.w() + 3) / 7);
        for (int j = 0, s = in.x0(); j < count; j++) {
            int e = j == count - 1 ? in.x1() : in.x0() + Math.round((j + 1) * (in.w() + 1) / (float) count) - 2, best = 99;
            for (int x = Math.max(s, x0); x <= Math.min(e, x1); x++) if (Math.abs(2 * x - s - e) < Math.abs(2 * best - s - e)) best = x;
            doors.add(new int[]{s, e, best == 99 ? -1 : best});
            s = e + 2;
        }
        for (int[] q : doors) if (q[2] >= 0) {
            int i = 0;
            while (a.px(i, 0) != q[2]) i++;
            sh.clear(a, i, i, high + 1, high + 3);
            if (!Kit.full(a.at(i, high, 0))) a.set(i, high, 0, l.board);
            f.door(a, i, high + 1, l.door, i > a.n / 2);
        }
        return doors;
    }

    /** Guest rooms side by side on the upper floor; one that has no door to the gallery opens into its neighbour. */
    private void lodgers(List<int[]> doors) {
        Box in = front.grow(-1);
        k.stage(5);
        for (int j = 0; j < doors.size(); j++) {
            int[] q = doors.get(j);
            List<int[]> ways = new ArrayList<>();
            if (q[2] >= 0) ways.add(new int[]{q[2], in.z1()});
            int gz = in.z0() + in.d() / 2;
            if (j > 0 && doors.get(j - 1)[2] < 0) ways.add(new int[]{q[0], gz});
            if (j > 0 && q[2] < 0) ways.add(new int[]{q[0], gz});
            if (j < doors.size() - 1) {
                boolean open = q[2] < 0 || doors.get(j + 1)[2] < 0;
                if (open) ways.add(new int[]{q[1], gz});
                for (int z = in.z0(); z <= in.z1(); z++) for (int y = high + 1; y < top; y++) if (k.free(q[1] + 1, y, z) && !(open && z == gz && y < high + 3)) k.set(q[1] + 1, y, z, in(q[1] + 1, y, z));
                if (open && !Kit.full(k.at(q[1] + 1, high, gz))) k.set(q[1] + 1, high, gz, l.board);
                if (open) f.door(f.new Face(q[1] + 1, gz, 1, Direction.EAST), 0, high + 1, l.door, false);
                for (int z : new int[]{in.z0() - 1, in.z1() + 1}) for (int y = high + 1; y < top; y++) if (Cot.glazed(k.at(q[1] + 1, y, z))) k.set(q[1] + 1, y, z, Mass.timber(l.single) ? l.post : l.infill.at(q[1] + 1, y, z));
            }
            guests(this.in.room(new Box(q[0], in.z0(), q[1], in.z1()), high + 1, top, ways.toArray(new int[0][])));
        }
    }

    private BlockState in(int x, int y, int z) { return in.boarding(x, y, z); }

    private Wall stable() { return l.single == Wall.TURF || l.single == Wall.LIME || l.single == Wall.MUD || k.roll(573) < 0.5 ? l.single == Wall.LATTICE ? Wall.STONE : l.single : l.boards != null && !Mass.timber(l.single) ? Wall.BOARDS : Wall.STONE; }

    /** The way through the front range: posts and a beam at both ends, paved, under the same roof. */
    private void passage(Box p) {
        boolean clay = !Mass.timber(l.single);
        for (int x = p.x0(); x <= p.x1(); x++) for (int z = p.z0(); z <= p.z1(); z++) {
            k.set(x, -1, z, l.p.rubble());
            for (int y = 0; y < high; y++) if (x > p.x0() - 1 && !wall(x, z)) k.set(x, y, z, Frame.AIR);
        }
        for (int z : new int[]{p.z0(), p.z1()}) for (int x = p.x0(); x <= p.x1(); x++) {
            k.set(x, high, z, clay ? l.infill.at(x, high, z) : Frame.log(l.post, Direction.Axis.X));
            int in = x == p.x0() ? 1 : x == p.x1() ? -1 : 0;
            if (in == 0) continue;
            if (!wall(x - in, z)) {   // the free corner stands on a post
                for (int y = -1; y < high; y++) k.set(x, y, z, y < 1 ? l.p.dressed() : clay ? l.infill.at(x, y, z) : l.post);
                if (high > 3) k.set(x + in, high - 1, z, stair(clay ? l.arch : l.boardStair, in > 0 ? Direction.WEST : Direction.EAST, true));
            } else if (high > 3) k.set(x, high - 1, z, stair(clay ? l.arch : l.boardStair, in > 0 ? Direction.WEST : Direction.EAST, true));
        }
        for (int x : new int[]{p.x0(), p.x1()}) if (!wall(x == p.x0() ? x - 1 : x + 1, p.z0())) for (int z = p.z0() + 1; z < p.z1(); z++) k.set(x, high, z, clay ? l.infill.at(x, high, z) : Frame.log(l.post, Direction.Axis.Z));
        if (k.free((p.x0() + p.x1()) / 2, high - 1, (p.z0() + p.z1()) / 2)) lamp = p;
        k.doorAt((p.x0() + p.x1()) / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    private Box lamp;

    private boolean wall(int x, int z) {
        for (Box b : boxes) if (b.in(x, z)) return true;
        return false;
    }

    private void roofs(Box pass) {
        int ends = sh.ends();
        List<Shell.Part> ps = new ArrayList<>();
        Box front = null, upper = this.front;
        for (Part q : parts) {
            if (upper != null && fore(q)) continue;
            if (pass != null && q.b.z0() == 1 && q.along) {   // both halves of the front range and the passage under one ridge
                front = front == null ? q.b : new Box(Math.min(front.x0(), q.b.x0()), 1, Math.max(front.x1(), q.b.x1()), q.b.z1());
                continue;
            }
            Box b = q.b;
            if (!q.along) for (Box o : boxes) if (o != b && (upper == null || o.z0() != 1 || o.z1() != b.z0())) {   // wings run in under the ridge of the range they meet
                if (o.z1() == b.z0()) b = new Box(b.x0(), b.z0() - o.d() / 2, b.x1(), b.z1());
                if (o.z0() == b.z1()) b = new Box(b.x0(), b.z0(), b.x1(), b.z1() + o.d() / 2);
            }
            if (l.flat) sh.flat(q.b, List.of(), high, false); else ps.add(new Shell.Part(b, q.along, ends, 1, 1));
        }
        if (front != null) {
            front = new Box(Math.min(front.x0(), pass.x0()), 1, Math.max(front.x1(), pass.x1()), front.z1());
            if (l.flat) sh.flat(front, List.of(), high, false); else ps.add(0, new Shell.Part(front, true, ends, 1, 1));
        }
        if (!l.flat) { sh.cover(high + 1, false, ps.toArray(new Shell.Part[0])); for (Part q : parts) if (upper == null || !fore(q)) sh.ceiling(q.b, high); }
        if (upper != null) {
            raise();
            if (l.flat) sh.flat(upper, List.of(), top, false); else { sh.cover(top + 1, true, new Shell.Part(upper, true, ends, 1, 1)); sh.ceiling(upper, top); }
            if (l.pitch == 2 && !l.turf) sh.gableWindows(upper, top + 1);
        }
        if (l.flat) return;
        if (pass != null && upper == null) for (int x = pass.x0(); x <= pass.x1(); x++) for (int z = pass.z0() + 1; z < pass.z1(); z++) if (k.free(x, high, z)) k.set(x, high, z, l.board);
        List<Box> all = new ArrayList<>(boxes);
        if (pass != null) all.add(pass);
        for (Box b : all) if (upper == null || b.z0() != 1) for (Direction s : Frame.SIDES) {   // the tops of walls between two ranges
            Face a = f.face(b, s);
            for (int i = 0; i < a.n; i++) { int x = a.px(i, 0), z = a.pz(i, 0), u = k.roofUnderY(x, z); if (u != Integer.MAX_VALUE && u >= high + 1 && k.free(x, high + 1, z)) k.set(x, high + 1, z, Kit.bottom(l.boardSlab)); }
        }
        if (l.pitch == 2 && !l.turf) { if (front != null) sh.gableWindows(front, high + 1); for (Part q : parts) if (front == null && upper == null || !fore(q)) sh.gableWindows(q.b, high + 1); }
    }

    /** Walls round what the ranges leave open, with a gate where the coach comes in beside the house. */
    private void fence(Plan p, Box court, Box pass, int fd) {
        int x1 = w - 2, z1 = d - 2;
        Direction s = left ? Direction.EAST : Direction.WEST;
        switch (p) {
            case OPEN -> {
                if (k.roll(574) < 0.6) {   // else open to the road
                    int g = (court.x0() + court.x1()) / 2;
                    for (int x = court.x0(); x <= court.x1(); x++) k.set(x, -1, 1, l.p.rubble());
                    if (court.w() >= 4) { yard.gate(g, 1); yard.wall(court.x0(), 1, court.x1(), 1, 2); }
                    k.doorAt(g, 0, BuildingCatalogue.DOOR_CART);
                } else k.doorAt((court.x0() + court.x1()) / 2, 0, BuildingCatalogue.DOOR_CART);
            }
            case HOOK -> {
                int e = left ? x1 : 1;
                yard.wall(e, 2 + fd, e, z1, 2);
                yard.wall(court.x0(), z1, court.x1(), z1, 2);
            }
            case CLOSED -> { if (d < 20) yard.wall(court.x0(), z1, court.x1(), z1, 2); }
            default -> {
                int a = left ? x1 - 3 : 1;
                for (int x = a; x <= a + 3; x++) for (int z = 1; z < 2 + fd; z++) if (!wall(x, z)) k.set(x, -1, z, l.p.rubble());
                yard.gate(a + 1, 1);
                yard.wall(a, 1, a + 3, 1, 2);
                yard.wall(left ? x1 : 1, 2, left ? x1 : 1, d - 8, 2);
                yard.wall(left ? 1 : x1, 2 + fd, left ? 1 : x1, d - 8, 2);
                k.doorAt(a + 1, 0, BuildingCatalogue.DOOR_CART);
            }
        }
    }

    // ================================================================================================= rooms

    /** The door of a room to a side, nearest to its middle; -1 where there is none. */
    private int place(Face a, Box room) {
        int best = -1, far = 99, cx = (room.x0() + room.x1()) / 2, cz = (room.z0() + room.z1()) / 2;
        for (int i = 1; i < a.n - 1; i++) {
            if (!room.in(a.px(i, -1), a.pz(i, -1)) || !k.free(a.px(i, -1), 0, a.pz(i, -1)) || wall(a.px(i, 1), a.pz(i, 1)) || !a.plot(i, 1) || !k.free(a.px(i, 1), 0, a.pz(i, 1)) && !Kit.isShutter(k.at(a.px(i, 1), 0, a.pz(i, 1)))) continue;
            int q = Math.abs(a.px(i, 0) - cx) + Math.abs(a.pz(i, 0) - cz);
            if (q < far) { far = q; best = i; }
        }
        return best;
    }

    private void furnish(Part p, Plan plan) {
        Box b = p.b.grow(-1);
        int n = p.along ? b.w() : b.d(), size = switch (p.use) { case COMMON -> 11; case STABLE -> 9; default -> 5; };
        int count = Math.max(1, (int) Math.round((n + 1) / (size + 1.0))), s = p.along ? b.x0() : b.z0();
        List<Box> rooms = new ArrayList<>();
        k.stage(5);
        for (int j = 0, a = s; j < count; j++) {
            int e = j == count - 1 ? s + n - 1 : s + Math.round((j + 1) * (n + 1) / (float) count) - 2;
            rooms.add(p.along ? new Box(a, b.z0(), e, b.z1()) : new Box(b.x0(), a, b.x1(), e));
            if (j == count - 1) break;
            for (int q = p.along ? b.z0() : b.x0(); q <= (p.along ? b.z1() : b.x1()); q++) for (int y = 0; y < high; y++) {
                int x = p.along ? e + 1 : q, z = p.along ? q : e + 1;
                k.set(x, y, z, in.boarding(x, y, z));
            }
            for (int q : p.along ? new int[]{b.z0() - 1, b.z1() + 1} : new int[]{b.x0() - 1, b.x1() + 1}) for (int y = 0; y < high; y++) {
                int x = p.along ? e + 1 : q, z = p.along ? q : e + 1;
                if (Cot.glazed(k.at(x, y, z))) k.set(x, y, z, Mass.timber(l.single) ? l.post : l.infill.at(x, y, z));
            }
            a = e + 2;
        }
        Face out = f.face(p.b, p.yard);
        for (int j = 0; j < rooms.size(); j++) {
            Box q = rooms.get(j);
            int i = place(out, q);
            if (i < 0) {   // its yard side is taken: it opens to the passage or the road
                for (Direction o : Frame.SIDES) { Face a = f.face(p.b, o); int t = place(a, q); if (t >= 0) { out = a; i = t; break; } }
                if (i < 0) continue;
            }
            int[] at;
            if (p.use == Use.STABLE) {
                at = new int[]{out.px(i, -1), out.pz(i, -1)};
                boolean two = i + 1 < out.n - 1 && q.in(out.px(i + 1, -1), out.pz(i + 1, -1)) && !wall(out.px(i + 1, 1), out.pz(i + 1, 1));
                c.door(out, i);
                if (two && j == 0) { sh.clear(out, i + 1, i + 1, 0, 2); }
            } else at = c.door(out, i);
            if (p.use == Use.COMMON && j == 0 && plan != Plan.OPEN) {   // and one to the road
                Face a = f.face(p.b, Direction.NORTH);
                int t = place(a, q);
                if (t >= 0) { c.door(a, t); k.doorAt(a.px(t, 0), 0, BuildingCatalogue.DOOR_FRONT); sh.sign(a, t + (t > a.n / 2 ? -2 : 2), 2); }
            }
            Room r = in.room(q, 0, high, at);
            switch (p.use) {
                case COMMON -> {
                    if (j > 0) { guests(r); break; }
                    c.fire(r, q, 0, high, at);
                    in.taproom(r);
                }
                case KITCHEN -> { if (j == 0) in.kitchen(r); else in.stores(r); }
                case GUESTS -> guests(r);
                case STABLE -> {
                    for (int x = q.x0(); x <= q.x1(); x++) for (int z = q.z0(); z <= q.z1(); z++) if ((x + z) % 3 != 0) k.set(x, -1, z, B("coarse_dirt"));
                    in.byre(r, p.yard == Direction.EAST ? q.x0() : q.x1(), q.z1(), beasts++ < 2 ? new String[]{"horse", "donkey"} : new String[0]);
                    r.anywhere(B("hay_block"));
                    in.lamps(r);
                }
                default -> in.stores(r);
            }
        }
    }

    private final List<Room> chambers = new ArrayList<>();

    private void guests(Room r) {
        chambers.add(r);
        if (want > 0) want -= in.chamber(r, Math.min(r.nx * r.nz > 19 ? 3 : 2, want)); else if (k.roll(575) < 0.5) in.stores(r); else in.chamber(r, 0);
    }

    // ================================================================================================= the yard

    private void outside(Box y, Plan p) {
        for (Room r : chambers) if (want > 0) want -= r.beds(want);
        if (lamp != null) k.set((lamp.x0() + lamp.x1()) / 2, high - 1, (lamp.z0() + lamp.z1()) / 2, hanging(B("lantern")));
        int cx = (y.x0() + y.x1()) / 2, cz = (y.z0() + y.z1()) / 2;
        boolean open = clear(cx, cz, 2);
        if (open && k.roll(576) < 0.55) yard.well(cx, cz);
        else if (open && y.w() > 5) yard.tree(cx, cz);
        // water and hay for the horses, a rail to tie them to
        for (int i = 0; i < 2; i++) {
            int x = left ? y.x1() : y.x0(), z = y.z1() - i;
            if (k.free(x, 0, z) && !k.nearDoor(x, z) && way(x, z)) k.put(x, 0, z, i == 0 ? B("hay_block") : Mass.water(3));
        }
        int rx = left ? y.x1() - 1 : y.x0() + 1;
        if (y.w() > 8 && y.d() > 6) for (int z = y.z0() + 1; z < y.z0() + 4; z++) if (way(rx, z) && !k.nearDoor(rx, z)) k.put(rx, 0, z, l.fence);
        for (Part q : parts) {
            Face a = f.face(q.b, q.yard);
            for (int i = 2; i < a.n - 2; i += 7) if (Kit.full(a.at(i, 2, 0)) && a.free(i, 2, 1) && y.in(a.px(i, 1), a.pz(i, 1))) a.put(i, 2, 1, facing(B("wall_torch"), Direction.NORTH));
        }
    }

    /** No door within two steps. */
    private boolean way(int x, int z) {
        if (foot != null && Math.abs(foot[0] - x) + Math.abs(foot[1] - z) < 3) return false;
        for (int[] o : k.doors) if (o[1] == 0 && Math.abs(o[0] - x) + Math.abs(o[2] - z) < 3) return false;
        return true;
    }

    private boolean clear(int cx, int cz, int r) {
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) if (!yard.bare(x, z) || !way(x, z)) return false;
        return true;
    }
}
