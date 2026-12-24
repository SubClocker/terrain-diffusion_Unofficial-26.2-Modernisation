package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Working buildings put together from a few wings: closed rooms, workshops and sheds on posts, lean-tos, with roofs that run into
 * each other and yards between them. Every region has its own favourite ways to lay them out ({@link #liking}), a trade adds which
 * suit it ({@link #choose}) and then furnishes the parts it finds: the {@link #room} where people live or keep their goods, the
 * {@link #shop} where they work, the {@link #court} outside.
 */
final class Mass {
    final Kit k;
    final Shell sh;
    final Frame f;
    final Look l;
    final Inside in;
    final Yard yard;

    Mass(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.yard = new Yard(sh);
    }

    /** One part of the building: walls or posts round a box, under a ridge or a single slope. */
    final class Wing {
        final Box b;
        /** Rows of wall; the plate lies in this row. */
        final int high;
        final Wall wall;
        /** Sides on posts, and sides that stay without windows. */
        final Set<Direction> open = EnumSet.noneOf(Direction.class), blank = EnumSet.noneOf(Direction.class);
        /** Ridge along x or z; the box its roof covers when other than its own; null: under another wing's roof. */
        boolean alongX;
        Box roof;
        int ends = Shell.GABLE, eave = 1, verge = 1;
        /** The side a lean-to falls to; null: a roof with a ridge. */
        Direction pent;
        boolean windows = true, ceiling = true;
        double bay = 4;
        Paint floor;

        Wing(Box b, int high, Wall wall) {
            this.b = roof = b;
            this.high = high;
            this.wall = wall;
        }

        Wing open(Direction... q) { open.addAll(List.of(q)); return this; }

        Wing roof(Box over, boolean alongX, int ends) { roof = over; this.alongX = alongX; this.ends = ends; return this; }

        Wing pent(Direction down) { pent = down; ceiling = false; return this; }

        Wing under() { roof = null; return this; }

        Wing floor(Paint p) { floor = p; return this; }

        Face face(Direction q) { return f.face(b, q); }

        /** The cells between its walls. */
        Box inner() { return b.grow(-1); }
    }

    final List<Wing> wings = new ArrayList<>();

    Wing add(Box b, int high, Wall wall) {
        Wing g = new Wing(b, high, wall);
        wings.add(g);
        return g;
    }

    static boolean timber(Wall w) { return w != Wall.STONE && w != Wall.LIME && w != Wall.MUD && w != Wall.TURF; }

    // ================================================================================================= drawing

    /** Floors, walls, plates, roofs and ceilings of all wings, the lower roofs first. */
    void build() {
        for (Wing g : wings) {
            f.floor(g.b, -1, g.floor != null ? g.floor : timber(g.wall) ? l.floor : f.mix(Look.name(l.p.rubble()), Look.name(l.p.dressed()), 28));
            f.hollow(g.b, 0, g.high);
        }
        for (int j = wings.size() - 1; j >= 0; j--) walls(j);
        List<Wing> by = new ArrayList<>(wings);
        by.sort((a, b) -> a.pent != null != (b.pent != null) ? a.pent != null ? -1 : 1 : a.high - b.high);
        for (int j = 0; j < by.size(); ) {
            Wing g = by.get(j);
            if (g.pent != null) { lean(g); j++; continue; }
            int e = j;
            List<Shell.Part> ps = new ArrayList<>();
            for (; e < by.size() && by.get(e).high == g.high; e++) {
                Wing q = by.get(e);
                if (q.roof == null) continue;
                if (l.flat) sh.flat(q.roof, List.of(), q.high, false);
                else ps.add(new Shell.Part(q.roof, q.alongX, q.ends, q.eave, q.verge));
            }
            if (!ps.isEmpty()) sh.cover(g.high + 1, false, ps.toArray(new Shell.Part[0]));
            j = e;
        }
        for (Wing g : wings) {
            if (!l.flat && g.ceiling) sh.ceiling(g.b, g.high);
            if (!l.flat) for (Direction q : Frame.SIDES) {   // the tops of walls between two parts under one roof: nothing stands on them in the dark
                Face a = g.face(q);
                for (int i = 0; i < a.n; i++) {
                    int x = a.px(i, 0), z = a.pz(i, 0), y = g.high + 1;
                    if (k.roofUnderY(x, z) != Integer.MAX_VALUE && k.roofUnderY(x, z) >= y && k.free(x, y, z)) k.set(x, y, z, Kit.bottom(l.boardSlab));
                }
            }
            if (!l.flat && g.roof != null && g.pent == null && l.pitch == 2 && !l.turf) sh.gableWindows(g.roof, g.high + 1);
        }
    }

    /** A roof of one slope that leans against nothing: its high side is a wall of its own. */
    private boolean alone(Wing g) {
        Face a = g.face(g.pent.getOpposite());
        for (int i = 0; i < a.n; i++) for (Wing o : wings) if (o != g && o.b.in(a.px(i, 0), a.pz(i, 0))) return false;
        return true;
    }

    private void lean(Wing g) {
        if (!l.flat && alone(g)) {
            Box b = g.b;
            f.roofs(l.tile, new Frame.Roof(Math.max(0, b.x0() - 1), Math.max(0, b.z0() - 1), Math.min(k.w - 1, b.x1() + 1), Math.min(k.d - 1, b.z1() + 1), g.high, 1, 0).slope(g.pent, 1));
            boolean wood = timber(g.wall) || g.wall == Wall.STONE;
            for (Direction q : Frame.SIDES) if (q != g.pent) f.upToRoof(g.face(q), g.high + 1, wood ? l.boards : l.infill, wood ? l.boardSlab : l.infillSlab);
            return;
        }
        if (!l.flat) { sh.pent(g.b, g.pent, g.high + 1); return; }
        List<Box> higher = new ArrayList<>();
        for (Wing o : wings) if (o != g && o.high >= g.high && o.pent == null) higher.add(o.b);
        sh.flat(g.b, higher, g.high, false);
    }

    /** A cell of a wall line of wing {@code j} that belongs to an earlier wing. */
    private boolean taken(int j, int x, int z) {
        for (int i = 0; i < j; i++) if (wings.get(i).b.in(x, z)) return true;
        return false;
    }

    private void walls(int j) {
        Wing g = wings.get(j);
        boolean timber = timber(g.wall);
        List<Box> all = new ArrayList<>();
        for (Wing o : wings) all.add(o.b);
        for (Direction q : Frame.SIDES) {
            if (g.pent != null && g.pent == q.getOpposite() && !alone(g)) continue;
            Face a = g.face(q);
            boolean mine = false;
            for (int i = 1; i < a.n - 1; i++) mine |= !taken(j, a.px(i, 0), a.pz(i, 0));
            if (!mine) continue;
            if (g.open.contains(q)) { posts(a, g.high, g.bay, j); continue; }
            boolean[] out = sh.open(a, g.b, all);
            if (timber) {
                for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth);
                sh.side(a, 1, g.high - 1, g.wall, new boolean[a.n], out, false);
            } else sh.side(a, 0, g.high - 1, g.wall, new boolean[a.n], out, false);
            sh.plate(a, g.high, g.wall);
            if (g.windows && !g.blank.contains(q)) windows(g, a, q, out);
        }
    }

    private void windows(Wing g, Face a, Direction q, boolean[] out) {
        boolean[] win = sh.windows(a.n, q, out, g.wall, false);
        for (int i = 1; i < a.n - 1; i++) if (win[i]) pane(g.wall, a, i, 1, g.high > 3 ? 2 : 1);
    }

    /** One window with its shutters. */
    void pane(Wall w, Face a, int i, int y, int n) {
        for (int j = y; j < y + n; j++) {
            a.set(i, j, 0, l.pane);
            if (w == Wall.LATTICE) a.set(i, j, 1, Frame.AIR);
            else if (timber(w) || w == Wall.LIME) {
                a.put(i - 1, j, 1, Kit.shutter(l.shutter, Direction.NORTH));
                a.put(i + 1, j, 1, Kit.shutter(l.shutter, Direction.NORTH));
            }
        }
    }

    /** Pillars of masonry where the country builds without much timber, and in the arcades of the coast. */
    boolean pillars;

    /** Posts on stones under a beam, with braces; not where another wing's wall stands. */
    private void posts(Face a, int high, double bay, int j) {
        boolean wall = l.single == Wall.MUD || pillars;
        for (int i = 0; i < a.n; i++) if (!taken(j, a.px(i, 0), a.pz(i, 0))) { if (wall) a.paint(i, high, l.single == Wall.STONE || pillars && l.single != Wall.MUD && l.single != Wall.LIME ? l.quoin : l.infill); else a.set(i, high, 0, Frame.log(l.post, Direction.Axis.X)); }
        int[] at = Frame.posts(a.n, bay);
        for (int i : at) {
            if (taken(j, a.px(i, 0), a.pz(i, 0))) continue;
            a.paint(i, 0, l.quoin);
            for (int y = 1; y < high; y++) if (wall) a.paint(i, y, l.single == Wall.MUD || l.single == Wall.LIME ? l.infill : l.quoin); else a.set(i, y, 0, l.post);
        }
        if (high > 3 || wall && high > 2) for (int i : at) for (int s = -1; s <= 1; s += 2) {
            if (i + s < 1 || i + s > a.n - 2 || Frame.has(at, i + s) || taken(j, a.px(i + s, 0), a.pz(i + s, 0))) continue;
            a.set(i + s, high - 1, 0, stair(wall ? l.arch : l.boardStair, s < 0 ? Direction.EAST : Direction.WEST, true));
        }
    }

    // ================================================================================================= openings

    /** A plank door in a side, {@code i} from its left as seen from outside. */
    void door(Wing g, Direction q, int i) {
        Face a = g.face(q);
        sh.clear(a, i, i, 0, 2);
        for (int y = 0; y < 3; y++) if (a.plot(i, 1) && !a.free(i, y, 1) && !Kit.full(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
        sh.door(a, i, false);
    }

    /** A wide opening under a beam, its leaves thrown back against the wall where there is room. */
    void wide(Face a, Wall w, int i0, int i1, int high, boolean leaves) {
        sh.clear(a, i0, i1, 0, high);
        for (int i = i0; i <= i1; i++) {
            for (int y = 0; y < high; y++) a.set(i, y, 0, Frame.AIR);
            a.set(i, high, 0, Frame.log(l.post, Direction.Axis.X));
            a.set(i, -1, 0, l.p.rubble());
        }
        for (int s : new int[]{i0 - 1, i1 + 1}) if (s >= 0 && s < a.n) for (int y = 0; y <= high; y++) {
            if (w == Wall.STONE || w == Wall.TURF) a.paint(s, y, l.quoin); else if (timber(w)) a.set(s, y, 0, l.post);
        }
        if (!leaves) return;
        for (int y = 0; y < high; y++) for (int j = 1; j <= (i1 - i0 + 1) / 2; j++) {
            if (i0 - j >= 0) leaf(a, i0 - j, y);
            if (i1 + j < a.n) leaf(a, i1 + j, y);
        }
    }

    private void leaf(Face a, int i, int y) {
        if (Kit.isShutter(a.at(i, y, 1)) || a.at(i, y, 0).getBlock() instanceof IronBarsBlock) return;
        a.put(i, y, 1, Kit.shutter(l.trap, Direction.NORTH));
    }

    /** A place against a wall: the side of a part and the cell along it. */
    record Spot(Face a, int i) {
        int x(int o) { return a.px(i, o); }

        int z(int o) { return a.pz(i, o); }
    }

    /**
     * Where a piece of masonry {@code 2 * half + 1} wide and {@code deep} cells deep stands in a room without barring a way: near the
     * middle of its closed side, else on another side that is no opening; null where there is no such place.
     */
    Spot spot(Wing g, Room r, int half, int deep, Direction first) {
        for (Direction q : new Direction[]{first, first.getClockWise(), first.getCounterClockWise(), first.getOpposite()}) {
            if (g.open.contains(q)) continue;
            Face a = g.face(q);
            for (int o = 0; o < 2 * a.n; o++) {
                int c = a.n / 2 + ((o & 1) == 0 ? o / 2 : -(o + 1) / 2);
                if (c - half < 1 || c + half > a.n - 2) continue;
                int[] xz = new int[2 * (2 * half + 1) * deep];
                boolean ok = true;
                for (int j = -half, n = 0; ok && j <= half; j++) {
                    for (int y = 0; y < 3; y++) ok &= Kit.full(a.at(c + j, y, 0)) || a.at(c + j, y, 0).getBlock() instanceof IronBarsBlock;
                    for (int e = 1; e <= deep; e++) { xz[n++] = a.px(c + j, -e); xz[n++] = a.pz(c + j, -e); }
                }
                if (!ok || !r.has(a.px(c, -deep - 1), a.pz(c, -deep - 1)) || !r.fits(xz)) continue;
                if (r.cell[a.px(c, -deep - 1) - r.x0][a.pz(c, -deep - 1) - r.z0] == 1) continue;
                return new Spot(a, c);
            }
        }
        return null;
    }

    // ================================================================================================= plans

    /** How a working building lies on its plot. */
    enum Plan {
        /** Room and open workshop side by side under one ridge along the street. */
        BAY(10, 8),
        /** Gable to the street, the front half open, the room behind. */
        GABLE(9, 11),
        /** A house with its gable to the street and an open lean-to along one side. */
        LEAN(11, 8),
        /** A closed range along the street with a wide door and a covered walk on posts or pillars before it. */
        PORCH(10, 10),
        /** A house to the street and an open range across the back, a yard in the corner. */
        ELL(12, 12),
        /** The same behind a wall with a gate. */
        COURT(12, 13),
        /** Two buildings with a yard between them. */
        TWO(15, 9),
        /** A great roof on posts with a boarded room in one corner. */
        HALL(11, 10),
        /** A closed range with a gabled open porch before the workshop. */
        TEE(12, 11),
        /** Narrow and high: the workshop below, the room above it, reached by a stair along the outside. */
        TALL(9, 11),
        /** A single open shed, for small places; no room. */
        SHED(7, 6);

        final int w, d;

        Plan(int w, int d) { this.w = w; this.d = d; }
    }

    /** What a region prefers: long low ranges in the north, walled yards in dry countries, covered walks at the coast, narrow high houses in the mountains. */
    private double liking(Plan p) {
        return switch (l.t) {
            case NORTH_COAST, BOREAL -> switch (p) { case BAY -> 3; case TWO -> 4; case LEAN -> 2; case GABLE -> 1.5; case COURT, PORCH -> 0; case TALL -> 0.5; default -> 1; };
            case DESERT -> switch (p) { case COURT -> 6; case ELL, PORCH -> 1.5; case BAY, TWO -> 0.7; case GABLE, TEE, LEAN -> 0.3; case TALL -> 1.5; default -> 0.5; };
            case SAVANNA -> switch (p) { case HALL, TWO, COURT -> 3; case BAY, LEAN -> 1; case TALL, PORCH -> 0.2; default -> 0.6; };
            case COAST -> switch (p) { case PORCH -> 4; case TALL -> 2.5; case LEAN, COURT -> 1.5; case ELL, GABLE -> 1.2; default -> 0.6; };
            case HIGHLAND -> switch (p) { case TALL -> 4; case GABLE -> 3; case LEAN -> 1.5; case COURT, HALL -> 0.3; default -> 0.7; };
            case WET_HILLS -> switch (p) { case TALL -> 3; case LEAN -> 2.5; case HALL, PORCH -> 1.5; case COURT -> 0.3; default -> 0.8; };
            case STEPPE -> switch (p) { case TWO, ELL -> 3; case BAY -> 2.5; case COURT -> 1.5; case TALL, GABLE -> 0.2; default -> 0.8; };
            case TROPICS -> switch (p) { case HALL -> 4; case PORCH, LEAN, TWO -> 2; case COURT, TALL -> 0.2; default -> 0.7; };
            default -> switch (p) { case COURT, ELL -> 2.5; case PORCH, TALL -> 1.8; case TEE, LEAN -> 1.3; default -> 0.8; };
        };
    }

    Plan plan;
    boolean left;
    /** Closed room; workshop, open or with a wide door; the ground outside that belongs to the work, or null. */
    Wing room, shop;
    /** A third part: a store beside the workshop, or null. The covered place before the building, or null. */
    Wing store, porch;
    Box court;
    /** The closed side of the workshop where the fire or the shelves stand. */
    Direction back;
    /** Walking level of the room, above the workshop in a high house. */
    int floor;

    /** A box counted from the side the room lies on. */
    Box m(int x0, int z0, int x1, int z1) { return left ? new Box(x0, z0, x1, z1) : new Box(k.w - 1 - x1, z0, k.w - 1 - x0, z1); }

    /** Picks one of the plans that fit the plot, by the liking of the region times the weight a trade gives it (1 where it says nothing). */
    Plan choose(int choice, Object... of) {
        Plan[] all = Plan.values();
        double[] q = new double[all.length];
        double sum = 0;
        for (Plan p : all) {
            double g = k.w >= p.w && k.d >= p.d && !(p == Plan.GABLE && k.w > 13) && !(p == Plan.TALL && (k.w > 13 || k.d > 15)) ? liking(p) : 0;
            if (p == Plan.SHED) g = k.w * k.d <= 100 && k.s.type().beds(k.s.variant()) == 0 ? 2 : 0;
            for (int i = 0; i < of.length; i += 2) if (of[i] == p) g *= ((Number) of[i + 1]).doubleValue();
            sum += q[p.ordinal()] = g;
        }
        double r = k.roll(choice) * sum;
        for (Plan p : all) if ((r -= q[p.ordinal()]) < 0) return p;
        return k.w >= 10 && k.d >= 8 ? Plan.BAY : Plan.SHED;
    }

    /** A cell that belongs to no part of the building. */
    boolean outdoors(int x, int z) {
        for (Wing g : wings) if (g.b.in(x, z)) return false;
        return true;
    }

    /** Whether the plan has a closed room for people. */
    boolean housed() { return plan != Plan.SHED; }

    /** Rows of wall by the habit of the region: low in the north and on the steppe, high in towns and hot countries. */
    int height(int choice) {
        double q = k.roll(choice);
        return switch (l.t) { case NORTH_COAST, BOREAL, STEPPE -> q < 0.75 ? 3 : 4; case TROPICS, DESERT, HIGHLAND -> q < 0.35 ? 3 : 4; default -> q < 0.4 ? 3 : 4; };
    }

    /** Trodden earth and stones of a workshop. */
    Paint work() { return f.mix(Look.name(l.p.rubble()), Look.name(l.p.dressed()), 22, "gravel", 14, "coarse_dirt", 8); }

    /**
     * Lays out and builds one plan. {@code live}: walls of the room; {@code hard}: walls of the workshop (stone where there is fire);
     * {@code size}: cells the room is wide, walls included; {@code high}: rows of wall.
     */
    void lay(Plan p, Wall live, Wall hard, int size, int high) {
        plan = p;
        left = k.roll(301) < 0.5;
        int w = k.w, d = k.d, ends = sh.ends();
        size = Math.min(size, w / 2);
        Direction away = left ? Direction.EAST : Direction.WEST, near = away.getOpposite();
        back = Direction.SOUTH;
        pillars = l.single == Wall.MUD || p == Plan.PORCH && (l.t == Tradition.COAST || l.t == Tradition.INLAND) && k.roll(305) < 0.7;
        Box all = new Box(1, 1, w - 2, d - 2);
        switch (p) {
            case BAY -> {
                room = add(m(1, 1, size, d - 2), high, live).roof(all, true, ends);
                shop = add(m(size, 1, w - 2, d - 2), high, hard).open(Direction.NORTH).under();
            }
            case GABLE -> {
                int s = Math.max(5, (d - 2) / 2);
                room = add(new Box(1, 1 + s, w - 2, d - 2), high, live).roof(all, false, ends);
                shop = add(new Box(1, 1, w - 2, 1 + s), high, hard).open(Direction.NORTH).under();
                if (k.roll(302) < 0.5) shop.open(near);
                back = away;
            }
            case LEAN -> {
                int s = w > 13 ? 6 : 4, x = w - 2 - s, hi = Math.max(high, s == 6 ? 5 : 4);
                room = add(m(1, 1, x, d - 2), hi, live).roof(m(1, 1, x, d - 2), d - 2 <= x, ends);
                shop = add(m(x, k.roll(302) < 0.4 && d > 10 ? 3 : 1, w - 2, d - 2), l.flat ? Math.max(3, hi - 2) : hi - s / 2, hard).pent(away).open(Direction.NORTH);
                if (k.roll(303) < 0.5) shop.open(away);
            }
            case PORCH -> {
                int hi = Math.max(high, 4), z = 5;
                Box over = new Box(1, z, w - 2, d - 2);
                room = add(m(1, z, size, d - 2), hi, live).roof(over, true, ends);
                shop = add(m(size, z, w - 2, d - 2), hi, hard).under();
                porch = add(k.roll(302) < 0.5 || w < 12 ? new Box(1, 1, w - 2, z) : m(size, 1, w - 2, z), hi - 1, live).pent(Direction.NORTH).open(Direction.NORTH, Direction.EAST, Direction.WEST).floor(work());
                porch.bay = pillars ? 3 : 4;
            }
            case ELL, COURT -> {
                int s = Math.max(5, Math.min(7, (d - 2) / 2)), z = d - 2 - s;
                shop = add(m(size, z, w - 2, d - 2), high, hard).open(Direction.NORTH).roof(m(1, z, w - 2, d - 2), true, ends);
                store = add(m(1, z, size, d - 2), high, hard).under();
                int z0 = 1;
                room = add(m(1, z0, size, z), high, live).roof(m(1, z0, size, z + Math.max(2, size / 2)), false, ends == Shell.HIP ? Shell.HIP : Shell.GABLE);
                court = m(size + 1, p == Plan.COURT ? 2 : 0, w - 2, z - 1);
            }
            case TWO -> {
                int s = Math.max(5, w - 6 - size), x = w - 1 - s, z = k.roll(302) < 0.5 && d > 11 ? 4 : 1;
                int zr = d > 13 && k.roll(306) < 0.5 ? d - 2 - Math.max(size, 7) : 1;
                room = add(m(1, zr, size, zr == 1 && d > 13 ? d - 5 : d - 2), high, live).roof(m(1, zr, size, zr == 1 && d > 13 ? d - 5 : d - 2), false, ends);
                room.roof(room.b, room.b.w() > room.b.d(), ends);
                shop = add(m(x, z, w - 2, d - 2), high, hard).open(near);
                if (k.roll(303) < 0.4) shop.open(Direction.NORTH);
                shop.roof(shop.b, shop.b.w() > shop.b.d(), ends);
                back = away;
                court = m(size + 1, 0, x - 1, d - 2);
            }
            case HALL -> {
                int rd = Math.min(d - 6, 6);
                room = add(m(1, d - 2 - rd, size, d - 2), high, live).under();
                shop = add(all, high, hard).roof(all, w >= d, ends).open(Direction.NORTH);
                if (k.roll(302) < 0.6) shop.open(near);
                if (k.roll(303) < 0.35) shop.open(away);
            }
            case TEE -> {
                int s = Math.max(4, Math.min(5, d / 3)), z = 1 + s, sw = w - 2 - size, pw = Math.min(sw, 7) / 2 * 2, px = size + (sw - pw) / 2;
                room = add(m(1, z, size, d - 2), high, live).roof(new Box(1, z, w - 2, d - 2), true, ends);
                shop = add(m(size, z, w - 2, d - 2), high, hard).under();
                porch = add(m(px, 1, px + pw, z), high, live).open(Direction.NORTH, Direction.EAST, Direction.WEST).roof(m(px, 1, px + pw, z + pw / 2 + 1), false, Shell.GABLE).floor(work());
            }
            case SHED -> {
                double q = k.roll(302);
                shop = add(all, high, hard).open(Direction.NORTH).roof(all, q < 0.5, ends);
                if (k.roll(303) < 0.5) shop.open(near);
                if (q > 0.8 && !l.flat) { shop.pent(Direction.NORTH); }   // one slope, high at the back
                room = shop;
            }
            case TALL -> {
                shop = add(m(1, 1, w - 4, d - 2), 4, hard).under();
                shop.ceiling = false;
                room = shop;
                back = k.roll(302) < 0.5 ? Direction.SOUTH : near;
            }
        }
        shop.floor(work());
        shop.blank.add(back);
        if (!shop.open.isEmpty()) shop.windows = false;
        build();
        if (plan == Plan.TALL) upstairs(ends, live, away);
        if (court != null) yard.paving(court.x0(), court.z0(), court.x1(), court.z1());
        if (plan == Plan.COURT) {
            int g = left ? w - 5 : 3;
            for (int x = court.x0(); x <= court.x1(); x++) k.set(x, -1, 1, l.p.rubble());
            yard.gate(g, 1);
            yard.wall(court.x0(), 1, court.x1(), 1, 2);
            int e = left ? w - 2 : 1;
            yard.wall(e, 2, e, court.z1(), 2);
        }
        passages(away);
    }

    /** The floor above the workshop: a room under the roof with a stair up along the outer wall. */
    private void upstairs(int ends, Wall live, Direction away) {
        Box b = shop.b;
        int high = 4, y = high + 1;
        Wall up = timber(live) || live == Wall.LIME || live == Wall.MUD ? live : l.above == Wall.TURF ? Wall.BOARDS : l.above;
        sh.course(b, high);
        f.floor(b, high, l.floorUp);
        f.hollow(b, y, y + 2);
        sh.storey(b, List.of(b), y, y + 2, up, true);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), y + 3, up);
        sh.roof(b, y + 4, b.w() > b.d(), ends == Shell.HIP, 1, true);
        floor = y;
        // the stair runs from the front to a landing before the door
        Face a = f.face(b, away);
        int x = a.px(0, 1), o = a.px(0, 2), z = 2;
        for (int j = 0; j < y; j++) {
            for (int q = 0; q < 4; q++) k.set(x, j + q, z + j, Frame.AIR);
            for (int q = -1; q < j; q++) k.set(x, q, z + j, j < 3 || q < 0 ? l.stone.at(x, q, z + j) : q == j - 1 ? Kit.top(l.boardSlab) : Frame.AIR);
            k.set(x, j, z + j, stair(j < 3 ? l.stoneStair : l.boardStair, Direction.SOUTH, false));
            if (j > 0) k.set(o, j + (j < 2 ? 0 : 1), z + j, l.fence);
            if (j > 1) k.set(o, j, z + j, l.board);
        }
        for (int zz = z + y; zz <= Math.min(z + y + 1, b.z1()); zz++) {
            for (int q = y; q < y + 3; q++) k.set(x, q, zz, Frame.AIR);
            k.set(x, high, zz, l.board);
            k.set(o, high, zz, l.board);
            k.set(o, y, zz, l.fence);
        }
        int ze = Math.min(z + y + 1, b.z1());
        k.put(x, y, ze + 1, l.fence);
        k.put(x, high, ze + 1, l.board);
        for (int q = 0; q < high; q++) if (k.free(o, q, ze)) k.set(o, q, ze, q == 0 ? l.p.dressed() : l.post);
        int i = along(a, z + y);
        sh.clear(a, i, i, y, y + 2);
        a.set(i, y + 2, 0, Frame.log(l.post, Direction.Axis.X));
        f.door(a, i, y, l.door, false);
    }

    /** Doors between street, workshop, room and yard. */
    private void passages(Direction away) {
        switch (plan) {
            case BAY, PORCH, TEE -> door(room, away, along(room.face(away), room.b.z0() + 2));
            case GABLE -> door(room, Direction.NORTH, along(room.face(Direction.NORTH), left ? room.b.x0() + 2 : room.b.x1() - 2));
            case LEAN -> {
                if (k.roll(304) < 0.5) door(room, Direction.NORTH, room.b.w() / 2);
                else door(room, away, along(room.face(away), shop.b.z0() + 2));
            }
            case ELL, COURT -> {
                door(room, away, along(room.face(away), room.b.z0() + 2));
                door(store, away, along(store.face(away), store.b.z0() + 2));
            }
            case TWO -> door(room, away, along(room.face(away), room.b.z0() + 2));
            case HALL -> door(room, k.roll(304) < 0.5 ? away : Direction.NORTH, 2);
            default -> { }
        }
        if (shop.open.isEmpty()) {   // a wide door to the street or the covered place before it
            Face a = shop.face(Direction.NORTH);
            int c = Math.max(2, Math.min(a.n - 3, a.n / 2));
            wide(a, shop.wall, c - 1, a.n > 7 || a.n % 2 == 1 ? c + 1 : c, 3, plan == Plan.TALL);
        }
        // the way in from the street
        if (plan == Plan.COURT) return;
        Wing g = porch != null ? porch : shop;
        int x = court != null ? (court.x0() + court.x1()) / 2 : (g.b.x0() + g.b.x1()) / 2;
        for (int o = 0; o < 4; o++) for (int s = -1; s <= 1; s += 2) if (k.free(x + s * o, 0, 1) && k.free(x + s * o, 1, 1)) { k.doorAt(x + s * o, 0, BuildingCatalogue.DOOR_CART); return; }
        k.doorAt(x, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Index on a side of the cell in row z (or column x) of the plot, kept off its corners. */
    int along(Face a, int at) {
        for (int i = 0; i < a.n; i++) if ((a.out.getAxis() == Direction.Axis.X ? a.pz(i, 0) : a.px(i, 0)) == at) return Math.max(1, Math.min(a.n - 2, i));
        return a.n / 2;
    }

    // ================================================================================================= furnishing

    /** The floor of a part to be furnished; its open sides and doorways stay free. */
    Room floor(Wing g) {
        Room r = in.room(g.inner(), 0, g.high);
        for (Direction q : Frame.SIDES) {
            Face a = g.face(q);
            for (int i = 1; i < a.n - 1; i++) if (a.free(i, 0, 0) && a.free(i, 1, 0)) r.keep(a.px(i, -1), a.pz(i, -1));
        }
        return r;
    }

    /** The room where people sleep, warm in winter where the hearth is; beds as the type promises. */
    Room live(int beds, boolean hearth) {
        int high = plan == Plan.TALL ? floor + 3 : room.high;
        Room r = in.room(room.inner(), floor, high);
        if (hearth && beds > 0) {
            Direction q = plan == Plan.TALL ? back == Direction.SOUTH ? left ? Direction.WEST : Direction.EAST : Direction.SOUTH : Direction.SOUTH;
            Face a = room.face(q);
            int i = a.n / 2;
            for (int o = 0; o < a.n; o++) { int c = i + ((o & 1) == 0 ? o / 2 : -(o + 1) / 2); if (c > 0 && c < a.n - 1 && r.fits(a.px(c, -1), a.pz(c, -1)) && Kit.full(a.at(c, floor + 1, 0))) { i = c; break; } }
            in.hearth(r, a.px(i, -1), a.pz(i, -1), q, high);
        }
        if (beds > 0) in.chamber(r, beds); else in.stores(r);
        return r;
    }

    /** An angled room has a wall where its middle would be: a lamp hangs in each leg, no cell more than seven steps from one. */
    private void corners(Room r) {
        java.util.List<int[]> hung = new java.util.ArrayList<>();
        for (int n = 0; n < 4; n++) {
            int[] best = null;
            double most = n == 0 ? -1e9 : 7;
            for (int x = r.x0; x < r.x0 + r.nx; x++) for (int z = r.z0; z < r.z0 + r.nz; z++) {
                if (!k.free(x, r.y + 1, z) || !k.free(x, r.y + 2, z)) continue;
                int near = 99, open = 0;
                for (int[] h : hung) near = Math.min(near, Math.abs(h[0] - x) + Math.abs(h[1] - z));
                for (Direction s : Frame.SIDES) if (k.free(x + s.getStepX(), r.y + 2, z + s.getStepZ())) open++;
                double q = n == 0 ? open - 0.05 * (Math.abs(2 * (x - r.x0) - r.nx + 1) + Math.abs(2 * (z - r.z0) - r.nz + 1)) : near + 0.1 * open;
                if (q > most) { most = q; best = new int[]{x, z}; }
            }
            if (best == null) {   // too low to hang a lamp anywhere: one or two stand on the floor
                for (int j = 0; n == 0 && j < (r.nx * r.nz > 40 ? 2 : 1); j++) r.anywhere(B("lantern"));
                return;
            }
            r.lamp(best[0], best[1]);
            hung.add(best);
        }
    }

    /** Lanterns for a part: from the ceiling, or where it is open to the roof, from a tie laid across it. */
    void lights(Wing g, Room r) {
        if ((g.ceiling || l.flat) && k.free(r.x0 + r.nx / 2, r.y + 2, r.z0 + r.nz / 2)) { in.lamps(r); return; }
        if (g.ceiling || l.flat) { corners(r); return; }
        int n = Math.max(1, (Math.max(r.nx, r.nz) + 4) / 7);
        boolean x = r.nx >= r.nz;
        for (int i = 0; i < n; i++) {
            int lx = r.x0 + (x ? (2 * i + 1) * r.nx / (2 * n) : r.nx / 2), lz = r.z0 + (x ? r.nz / 2 : (2 * i + 1) * r.nz / (2 * n));
            for (int y = 2; y < g.high + 6; y++) {
                if (k.free(lx, y, lz)) continue;
                if (y > 2 && k.free(lx, y - 1, lz)) k.set(lx, y - 1, lz, Kit.hanging(B("lantern")));
                break;
            }
        }
    }

    /** Open ground to be furnished: the first row, and what lies before doors and open sides, stays free. */
    Room ground(Box b) {
        Room r = in.room(b, 0, 9);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean way = z == b.z0();
            for (Direction q : Frame.SIDES) {
                int a = x + q.getStepX(), c = z + q.getStepZ();
                way |= !b.in(a, c) && a > 0 && c > 0 && a < k.w - 1 && c < k.d - 1 && k.free(a, 0, c) && k.free(a, 1, c);
            }
            if (way) r.keep(x, z);
        }
        return r;
    }

    static BlockState water(int n) { return B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, n); }

    static BlockState toward(String block, Direction q) { return facing(B(block), q); }
}
