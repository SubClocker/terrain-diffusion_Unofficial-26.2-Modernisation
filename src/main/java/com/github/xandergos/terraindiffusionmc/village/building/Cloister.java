package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * The ranges of a monastery: long houses one room deep, blank and thick towards the outside, with a covered walk along the
 * yard on every floor. One alone, two in an angle, three round an open yard, four round a closed one, or three round a
 * garth whose fourth side is a walk along the church. Kitchen, dining hall, stores and workshops below, library, sick room
 * and the cells above.
 *
 * <p>Every cell of the plot is known by its distance {@code o} from the outer wall of the nearest range: 0 the wall, 1 to 5
 * the rooms, 6 the wall towards the yard, 7 and 8 the walk, 9 its posts, from 10 on the yard. So the corners come right by
 * themselves. The front looks to the open side of the yard, or to the church.
 */
final class Cloister {
    /** What a room is for. */
    enum Use { REFECTORY, KITCHEN, CHAPTER, WARM, LIBRARY, WRITING, INFIRMARY, DORMITORY, CELL, GUEST, STORES, CELLAR, WORKS, LODGE, PASS, STAIR }

    /** The walk: stone arches below a closed floor, timber galleries on stone or timber posts, arches on every floor. */
    private enum Walk { ARCADE, WOOD, ARCHES }

    /** Which sides are built: front, right, back, left; {@code garth}: the front is only a walk along the church. */
    private record Plan(boolean n, boolean e, boolean s, boolean w, boolean garth) {
    }

    private static final Plan ROW = new Plan(false, false, true, false, false), ANGLE = new Plan(false, false, true, true, false), OPEN = new Plan(false, true, true, true, false),
            CLOSED = new Plan(true, true, true, true, false), GARTH = new Plan(false, true, true, true, true);
    /** By variant, as the sizes in {@link BuildingType#CLOISTER}. */
    private static final Plan[] PLANS = {ROW, ROW, ANGLE, ANGLE, OPEN, OPEN, CLOSED, CLOSED, GARTH, GARTH, GARTH};

    /** Rows from one floor to the next. */
    private static final int H = 5;
    /** Sides as indices. */
    private static final int N = 0, E = 1, S = 2, W = 3;
    private static final Direction[] OUT = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /** A room: cells a..b along its side, its door in cell {@code door}. */
    private record Part(Use use, int side, int floor, int a, int b, int door) {
        int n() { return b - a + 1; }
    }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Plan p;
    private final Walk walk;
    private final int w, d;
    /** Storeys of each side, 0 where nothing stands. */
    private final int[] floors = new int[4];
    private final List<Part> parts = new ArrayList<>();
    private final Paint pave;
    private int want;

    private Cloister(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.p = PLANS[Math.min(k.s.variant(), PLANS.length - 1)];
        this.w = k.w;
        this.d = k.d;
        this.pave = f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 22);
        double q = k.roll(250);
        this.walk = switch (l.t) {
            case INLAND, NORTH_COAST -> p.garth || q < 0.5 ? Walk.ARCADE : Walk.WOOD;
            case HIGHLAND -> q < (p.garth ? 0.6 : 0.2) ? Walk.ARCADE : Walk.WOOD;
            case WET_HILLS, COAST -> q < 0.62 ? Walk.WOOD : q < 0.85 ? Walk.ARCHES : Walk.ARCADE;
            case STEPPE -> q < 0.6 ? Walk.ARCHES : Walk.WOOD;
            case BOREAL, TROPICS -> Walk.WOOD;
            case DESERT, SAVANNA -> Walk.ARCHES;
        };
        int back = k.s.floors() > 0 ? Math.max(2, Math.min(3, k.s.floors())) : p.garth ? 2 : k.roll(251) < 0.45 && l.t != Tradition.BOREAL && l.t != Tradition.DESERT ? 3 : 2;
        int side = back > 1 && k.roll(252) < 0.55 ? back - 1 : back;
        floors[S] = back;
        if (p.e) floors[E] = p.n || k.roll(253) < 0.6 ? side : back;
        if (p.w) floors[W] = p.n ? side : k.roll(254) < 0.6 ? side : back;
        if (p.n) floors[N] = side;
        this.want = k.s.type().beds(k.s.variant());
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Cloister a = new Cloister(new Kit(s, c));
        a.build();
        a.k.flush();
    }

    // ================================================================================================= cells

    /** Distance from the outer wall of the nearest range that has the storey; 99 in the open. */
    private int o(int j, int x, int z) {
        int o = 99;
        if (floors[S] > j) o = Math.min(o, d - 2 - z);
        if (floors[N] > j) o = Math.min(o, z - 1);
        if (floors[W] > j) o = Math.min(o, x - 1);
        if (floors[E] > j) o = Math.min(o, w - 2 - x);
        if (p.garth && j == 0) o = Math.min(o, 5 + z);
        return x < 1 || z < 1 || x > w - 2 || z > d - 2 || o > 9 ? 99 : o;
    }

    private int px(int side, int i, int o) { return switch (side) { case W -> 1 + o; case E -> w - 2 - o; default -> i; }; }

    private int pz(int side, int i, int o) { return switch (side) { case S -> d - 2 - o; case N -> 1 + o; default -> i; }; }

    private static boolean across(int side) { return side == S || side == N; }

    /** A range from its outer wall to the row {@code deep} cells in: 6 the wall towards the yard, 9 the posts. */
    private Box range(int side, int deep) {
        return switch (side) {
            case S -> new Box(1, d - 2 - deep, w - 2, d - 2);
            case N -> new Box(1, 1, w - 2, 1 + deep);
            case W -> new Box(1, 1, 1 + deep, d - 2);
            default -> new Box(w - 2 - deep, 1, w - 2, d - 2);
        };
    }

    /** The first and last cell of the rooms along a side, and those between which a door can open onto the walk. */
    private int first(int side) { return across(side) || !p.n ? 2 : 8; }

    private int last(int side) { return across(side) ? w - 3 : d - 9; }

    private int door0(int side, int j) { return across(side) && floors[W] > j ? 8 : first(side); }

    private int door1(int side, int j) { return across(side) && floors[E] > j ? w - 9 : last(side); }

    /** The cell along a side of cell i of one of its faces. */
    private static int along(Face a, int i, int side) { return across(side) ? a.px(i, 0) : a.pz(i, 0); }

    private static boolean positive(Face a) { return a.along == Direction.EAST || a.along == Direction.SOUTH; }

    private void put(int side, int i, int o, int y, BlockState b) { k.set(px(side, i, o), y, pz(side, i, o), b); }

    // ================================================================================================= the plan of the rooms

    /** Where the stairs are on each side, or -1. */
    private final int[] stairs = {-1, -1, -1, -1};

    private void plan() {
        int a = Math.max(first(S) + 4, door0(S, 0) + 2), b = Math.min(last(S) - 5, door1(S, 0) - 3);
        if (floors[S] > 1) stairs[S] = a + (int) (k.roll(255) * (b - a + 1));
        boolean flip = k.roll(256) < 0.5;
        for (int side : new int[]{S, W, E, N}) for (int j = 0; j < floors[side]; j++) {
            Deque<Use> q = wishes(side, j, flip);
            int from = first(side), to = last(side);
            if (side == N && j == 0) {   // the gate goes through the front range
                int c = w / 2 - 2 + (int) (3 * k.roll(257));
                parts.add(new Part(Use.PASS, side, 0, c, c + 2, c + 1));
                fill(side, j, from, c - 2, q);
                fill(side, j, c + 4, to, q);
                continue;
            }
            int st = stairs[side];
            if (st < 0) { fill(side, j, from, to, q); continue; }
            parts.add(new Part(Use.STAIR, side, j, st, st + 1, st));
            fill(side, j, flip ? st + 3 : from, flip ? to : st - 2, q);
            fill(side, j, flip ? from : st + 3, flip ? st - 2 : to, q);
        }
    }

    /** What the rooms of a side are wanted for, in order; when it is empty, stores below and cells above. */
    private Deque<Use> wishes(int side, int j, boolean flip) {
        Deque<Use> q = new ArrayDeque<>();
        boolean first = side == (flip ? W : E), large = w * d > 900;
        if (j == 0) {
            if (side == S) { q.add(Use.KITCHEN); q.add(Use.REFECTORY); if (p == ROW) q.add(Use.CELLAR); }
            else if (side == N) { q.add(Use.LODGE); q.add(Use.WORKS); q.add(Use.STORES); }
            else if (p.garth && first) { q.add(Use.CHAPTER); q.add(Use.PASS); q.add(Use.WARM); }
            else if (p.garth) { q.add(Use.PASS); q.add(Use.CELLAR); q.add(Use.WORKS); }
            else { q.add(first ? Use.CELLAR : Use.WARM); q.add(first ? Use.WORKS : Use.STORES); }
        } else if (j == 1) {
            if (side == S) q.add(p.garth ? Use.DORMITORY : Use.LIBRARY);
            else if (side == N) q.add(Use.GUEST);
            else if (p.garth) q.add(first ? Use.LIBRARY : Use.GUEST);
            else if (first) q.add(Use.INFIRMARY);
            if (side == S && p.garth && large) q.add(Use.INFIRMARY);
        } else if (side == S && large) q.add(Use.WRITING);
        return q;
    }

    /** Shortest and longest room for a use. */
    private static int[] length(Use u) {
        return switch (u) {
            case REFECTORY, DORMITORY -> new int[]{8, 13};
            case KITCHEN, CELLAR, INFIRMARY -> new int[]{5, 7};
            case CHAPTER, LIBRARY, WRITING -> new int[]{6, 8};
            case CELL -> new int[]{3, 4};
            case PASS -> new int[]{2, 2};
            case GUEST -> new int[]{4, 5};
            default -> new int[]{5, 6};
        };
    }

    /** Fills a stretch with rooms; every one gets a cell where its door opens onto the walk. */
    private void fill(int side, int j, int a, int b, Deque<Use> q) {
        int d0 = Math.max(a, door0(side, j)), d1 = Math.min(b, door1(side, j));
        while (a <= b) {
            int left = b - a + 1;
            Use u = !q.isEmpty() ? q.poll() : j == 0 ? Use.STORES : Use.CELL;
            int[] n = length(u);
            if (left < n[0] && u != Use.CELL && u != Use.KITCHEN) u = j > 0 ? Use.CELL : left < 4 ? Use.STORES : Use.WORKS;
            int len = n[0] + (int) (k.roll(260 + (side * 7 + j * 3 + a) % 20) * (n[1] - n[0] + 1));
            if (a < d0) len = Math.max(len, d0 - a + 2);
            if (left - len - 1 < 3 || a + len + 1 > d1) len = left;
            if (u == Use.PASS && len > 2) u = Use.STORES;
            int c = a + (int) (len * (0.35 + 0.3 * k.roll(280 + (side + a) % 10)));
            parts.add(new Part(u, side, j, a, a + len - 1, Math.max(d0, Math.min(Math.min(d1, a + len - 1), c))));
            a += len + 1;
        }
    }

    // ================================================================================================= building

    private void build() {
        plan();
        k.stage(1);
        for (int x = 1; x < w - 1; x++) for (int z = 1; z < d - 1; z++) {
            int o = o(0, x, z);
            if (o < 99) k.set(x, -1, z, o < 7 ? l.floor.at(x, -1, z) : pave.at(x, -1, z));
        }
        int most = Math.max(Math.max(floors[N], floors[S]), Math.max(floors[E], floors[W]));
        for (int j = 0; j < most; j++) storey(j);
        k.stage(3);
        roof();
        k.stage(4);
        yard();
        k.stage(5);
        for (Part q : parts) if (q.floor < most && switch (q.use) { case INFIRMARY, DORMITORY, CELL, GUEST -> true; default -> false; }) sleeping++;
        for (int j = 0; j < most; j++) for (Part q : parts) if (q.floor == j) furnish(q);
        // (an empty house has less in its rooms: a bed would find a place there that it does not have when people live in it)
        if (l.repair > 0) for (Room r : beds) { if (want <= 0) break; want -= r.beds(want); }
        k.stage(6);
        lanterns();
    }

    /** The outside of a storey; behind the walk no lattice, it would stand in the way. */
    private Wall outer(int j) { return j == 0 ? l.below : l.above; }

    private Wall inner(int j) { return j == 0 ? l.below : l.above == Wall.LATTICE ? Wall.BOARDS : l.above; }

    /** What parts two rooms. */
    private BlockState between(int j, int x, int y, int z) { return j == 0 && l.below == Wall.STONE ? l.stone.at(x, y, z) : in.boarding(x, y, z); }

    private void storey(int j) {
        int y = H * j;
        for (int side = 0; side < 4; side++) if (floors[side] > j) {   // towards the walk
            Face a = f.face(range(side, 6), OUT[side].getOpposite());
            sh.side(a, y, y + 3, inner(j), new boolean[a.n], all(a.n), false);
            sh.course(a, y + 4);
        }
        for (int side = 0; side < 4; side++) if (floors[side] > j) {   // the outside, with a window or two for each room
            Box r = range(side, 6);
            Face a = f.face(r, OUT[side]);
            boolean[] win = new boolean[a.n];
            for (Part q : parts) if (q.side == side && q.floor == j && q.use != Use.PASS) for (int i = 0; i < a.n; i++) {
                int n = q.n(), t = along(a, i, side) - q.a;
                if (t < 0 || t >= n) continue;
                win[i] = n < 6 ? 2 * t == n - 1 || n % 2 == 0 && t == n / 2 : n < 8 ? t == 1 || t == n - 2 : t % 3 == 1 && t < n - 1;
            }
            sh.side(a, y, y + 3, outer(j), j == 0 ? new boolean[a.n] : win, all(a.n), false);
            if (j == 0) for (int i = 1; i < a.n - 1; i++) if (win[i]) a.set(i, 2, 0, l.bars);
            sh.course(a, y + 4);
            if (across(side)) { for (int e : new int[]{W, E}) if (floors[e] <= j) end(r, OUT[e], y, j); }
            else if (floors[N] <= j) end(r, Direction.NORTH, y, j);
        }
        if (j == 0 && p.garth) for (int x = 7; x < w - 7; x++) for (int yy = 0; yy < 5; yy++) k.set(x, yy, 1, l.stone.at(x, yy, 1));
        // ---- hollow, and the floor above
        for (int x = 1; x < w - 1; x++) for (int z = 1; z < d - 1; z++) {
            int o = o(j, x, z);
            if (o > 8 || o == 0 || o == 6 || o < 7 && (z == 1 || x == 1 || x == w - 2)) continue;
            for (int yy = y; yy < y + 4; yy++) if (o < 6 || !Kit.isShutter(k.at(x, yy, z))) k.set(x, yy, z, Frame.AIR);
            if (o(j + 1, x, z) < 99) k.set(x, y + 4, z, l.floorUp.at(x, y + 4, z)); else if (o < 6) k.set(x, y + 4, z, Frame.AIR);
        }
        for (Part q : parts) if (q.floor == j) for (int i : new int[]{q.a - 1, q.b + 1}) if (i >= first(q.side) && i <= last(q.side))
            for (int o = 1; o < 6; o++) for (int yy = y; yy < y + 4; yy++) put(q.side, i, o, yy, between(j, px(q.side, i, o), yy, pz(q.side, i, o)));
        for (int side : new int[]{W, E}) if (floors[side] > j) for (int o = 1; o < 6; o++) for (int yy = y; yy < y + 4; yy++) {   // where two sides meet
            int x = px(side, 0, o);
            if (floors[S] > j) k.set(x, yy, d - 8, between(j, x, yy, d - 8));
            if (floors[N] > j) k.set(x, yy, 7, between(j, x, yy, 7));
        }
        for (Part q : parts) if (q.floor == j) door(q, y);
        posts(j, y);
        if (j == 0) buttresses();
    }

    private static boolean[] all(int n) { boolean[] b = new boolean[n]; java.util.Arrays.fill(b, true); return b; }

    /** The end of a range that stands free. */
    private void end(Box r, Direction q, int y, int j) {
        Face a = f.face(r, q);
        boolean[] win = new boolean[a.n];
        win[a.n / 2] = j > 0;
        sh.side(a, y, y + 3, outer(j), win, all(a.n), false);
        if (j == 0) a.set(a.n / 2, 2, 0, l.bars);
        sh.course(a, y + 4);
    }

    private void door(Part q, int y) {
        if (q.use == Use.STAIR) return;
        Face a = f.face(range(q.side, 6), OUT[q.side].getOpposite());
        if (q.use == Use.PASS) {
            for (Face e : new Face[]{a, f.face(range(q.side, 6), OUT[q.side])}) for (int i = 0; i < e.n; i++) {
                int at = along(e, i, q.side);
                if (at < q.a || at > q.b) continue;
                for (int yy = 0; yy < 3; yy++) e.set(i, yy, 0, Frame.AIR);
                if (q.n() < 3) e.paint(i, 3, l.quoin);
                else e.set(i, 3, 0, at == q.a || at == q.b ? stair(l.p.dressedStairs(), at == q.a == positive(e) ? Direction.WEST : Direction.EAST, true) : Frame.AIR);
            }
            for (int i = q.a; i <= q.b; i++) for (int o = 0; o < 7; o++) put(q.side, i, o, -1, pave.at(px(q.side, i, o), -1, pz(q.side, i, o)));
            int m = (q.a + q.b) / 2;
            k.doorAt(px(q.side, m, -1), pz(q.side, m, -1), q.side == N ? BuildingCatalogue.DOOR_FRONT : BuildingCatalogue.DOOR_YARD);
            put(q.side, m, 3, 3, hanging(B("lantern")));
            return;
        }
        for (int i = 0; i < a.n; i++) {
            int at = along(a, i, q.side), t = at - q.door;
            if (t == 0) {
                a.set(i, y + 2, 0, l.above == Wall.LIME || l.above == Wall.MUD ? l.infill.at(a.px(i, 0), y + 2, a.pz(i, 0)) : Frame.log(l.post, Direction.Axis.X));
                f.door(a, i, y, l.door, (q.a & 1) == 0);
            } else if (Math.abs(t) == 2 && at >= q.a && at <= q.b && o(q.floor, a.px(i, 0), a.pz(i, 0)) == 6 && o(q.floor, a.px(i, 1), a.pz(i, 1)) == 7) a.set(i, y + 1, 0, l.pane);
        }
    }

    /** Low piers against the blank outer wall. */
    private void buttresses() {
        if (l.below != Wall.STONE || k.roll(258) < 0.35) return;
        for (int side = 0; side < 4; side++) if (floors[side] > 0) {
            Face a = f.face(range(side, 6), OUT[side]);
            for (int i : Frame.posts(a.n, 7)) {
                boolean clear = i > 0 && i < a.n - 1 && Kit.full(a.at(i, 2, 0));
                for (Part q : parts) clear &= q.use != Use.PASS || q.side != side || Math.abs(along(a, i, side) - q.door) > 2;
                if (!clear) continue;
                a.put(i, 0, 1, l.quoin.at(a.px(i, 1), 0, a.pz(i, 1)));
                a.put(i, 1, 1, stair(l.p.dressedStairs(), Direction.SOUTH, false));
            }
        }
    }

    // ================================================================================================= the walk

    /** The posts and arches of the walk along every side of a storey, and its open ends. */
    private void posts(int j, int y) {
        for (int side = 0; side < 4; side++) {
            boolean front = side == N && p.garth && j == 0;
            if (floors[side] <= j && !front) continue;
            int from = -1, to = -1;
            for (int i = 1; i < (across(side) ? w : d) - 1; i++) {
                int x = px(side, i, front ? 3 : 9), z = pz(side, i, front ? 3 : 9);
                if (o(j, x, z) == 9) { if (from < 0) from = i; to = i; }
            }
            if (from < 0) continue;
            Face a = f.face(front ? new Box(1, 1, w - 2, 4) : range(side, 9), OUT[side].getOpposite());
            boolean closed = j > 0 && walk == Walk.ARCADE;
            int n = to - from + 1;
            int[] ps = Frame.posts(n, walk == Walk.WOOD ? 4 : 3.4);
            BlockState arch = j == 0 && walk == Walk.ARCADE ? l.p.dressedStairs() : walk == Walk.ARCHES ? l.arch : l.bracket;
            for (int i = 0; i < a.n; i++) {
                int at = along(a, i, side), t = at - from, x = a.px(i, 0), z = a.pz(i, 0);
                if (t < 0 || t >= n) continue;
                boolean blank = blank(side, j, at), post = blank || Frame.has(ps, t), before = !post && Frame.has(ps, t - 1), after = !post && Frame.has(ps, t + 1);
                BlockState beam = l.above == Wall.LIME || l.above == Wall.MUD ? l.infill.at(x, y + 4, z) : j == 0 && walk != Walk.WOOD ? l.quoin.at(x, y + 4, z) : null;
                a.set(i, y + 4, 0, beam != null ? beam : Frame.log(l.post, Direction.Axis.X));
                for (int yy = y; yy < y + 4; yy++) {
                    int h = yy - y;
                    BlockState b;
                    if (closed) b = post && !blank && l.above != Wall.LIME && l.above != Wall.MUD && l.above != Wall.STONE ? l.post : !blank && !post && (h == 1 || h == 2) && t % 2 == (n & 1) ? l.pane : in(j, x, yy, z);
                    else if (blank) b = in(j, x, yy, z);
                    else if (post) b = pillar(j, x, yy, z, h);
                    else if (h == 0) b = j > 0 ? l.fence : p.garth && Math.abs(2 * t - n + 1) > 3 ? bottom(l.p.dressedSlab()) : Frame.AIR;
                    else if (h == 3 && before != after && (walk != Walk.WOOD || l.galleryArch)) b = stair(arch, before == positive(a) ? Direction.WEST : Direction.EAST, true);
                    else b = Frame.AIR;
                    a.set(i, yy, 0, b);
                }
            }
            if (front) { roofOfWalk(); continue; }
            // the open ends of the walk
            for (int i : across(side) ? new int[]{1, w - 2} : new int[]{1}) for (int o = 7; o < 9; o++) {
                int x = px(side, i, o), z = pz(side, i, o);
                if (o(j, x, z) != o || p.garth && j == 0) continue;
                for (int yy = y; yy < y + 4; yy++) k.set(x, yy, z, yy == y && j > 0 ? l.fence : closed ? yy < y + 3 ? l.pane : in(j, x, yy, z) : Frame.AIR);
                k.set(x, y + 4, z, Frame.log(l.post, across(side) ? Direction.Axis.Z : Direction.Axis.X));
            }
        }
    }

    /** Wall that closes the walk of an upper floor. */
    private BlockState in(int j, int x, int y, int z) { return l.above == Wall.STONE ? l.stone.at(x, y, z) : l.above == Wall.BOARDS || l.above == Wall.LOGS || l.above == Wall.LATTICE ? l.boards.at(x, y, z) : l.infill.at(x, y, z); }

    /** Whether the roof of a lower range stands before this cell of the gallery. */
    private boolean blank(int side, int j, int at) {
        return across(side) && (p.w && floors[W] <= j && at < 12 || p.e && floors[E] <= j && at > w - 13);
    }

    private BlockState pillar(int j, int x, int y, int z, int h) {
        if (walk == Walk.WOOD) return j == 0 && (h == 0 || l.below == Wall.STONE && l.t != Tradition.BOREAL && l.t != Tradition.TROPICS) ? l.quoin.at(x, y, z) : l.post;
        if (l.wealth == 2 && (l.t == Tradition.COAST || l.t == Tradition.WET_HILLS)) return B((h & 1) == 0 ? "bricks" : "smooth_quartz");   // courses of brick and white stone
        boolean clay = l.above == Wall.MUD || l.above == Wall.LIME;
        return walk == Walk.ARCADE || j == 0 && !clay ? l.quoin.at(x, y, z) : clay ? h == 0 && j == 0 ? l.p.dressed() : l.infill.at(x, y, z) : l.post;
    }

    /** The lean-to over the walk along the church. */
    private void roofOfWalk() {
        int x0 = 8, x1 = w - 9;
        if (l.flat) {
            for (int x = x0; x <= x1; x++) for (int z = 2; z < 4; z++) k.set(x, 4, z, l.floor.at(x, 4, z));
            for (int x = x0 + 2; x <= x1 - 2; x++) k.set(x, 5, 4, bottom(l.infillSlab));
            return;
        }
        Roof r = new Roof(x0, 2, x1, 5, 4, 1, 0).slope(Direction.SOUTH, 0);
        r.noVerge = Direction.NORTH;
        f.roofs(l.tile, r);
        for (int x = 7; x < w - 7; x++) { k.set(x, 5, 1, l.stone.at(x, 5, 1)); k.set(x, 6, 1, bottom(l.stoneSlab)); }
    }

    private void lanterns() {
        for (int j = 0; j < 3; j++) for (int side = 0; side < 4; side++) {
            boolean front = side == N && p.garth && j == 0;
            if (floors[side] <= j && !front) continue;
            for (int i = across(side) ? 3 : 5; i < (across(side) ? w : d) - 3; i += 6) {
                int x = front ? i : px(side, i, 8), z = front ? 3 : pz(side, i, 8), y = H * j + 3;
                if (o(j, x, z) == 8 && k.free(x, y, z) && !k.free(x, y + 1, z)) k.set(x, y, z, hanging(B("lantern")));
            }
        }
    }

    // ================================================================================================= roofs

    private void roof() {
        if (l.flat) { flat(); return; }
        List<Integer> same = new ArrayList<>(List.of(S)), low = new ArrayList<>();
        for (int side : new int[]{N, E, W}) if (floors[side] > 0) (floors[side] == floors[S] ? same : low).add(side);
        int ends = sh.ends();
        if (p.n && !low.isEmpty()) cover(low, ends, true); else for (int side : low) cover(List.of(side), ends, true);
        cover(same, ends, false);
        for (int side = 0; side < 4; side++) if (floors[side] > 0) sh.ceiling(range(side, 9), H * floors[side] - 1);
        if (l.packing != null) for (int side = 0; side < 4; side++) if (floors[side] > 0) {   // the warm layer over beams and walks as well
            Box b = range(side, 9);
            int y = H * floors[side];
            for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) {
                boolean room = false;   // where a taller range stands at the corner, these are its chambers
                for (int o = 0; o < 4; o++) if (floors[o] > floors[side]) { Box c = range(o, 9); room |= x >= c.x0() && x <= c.x1() && z >= c.z0() && z <= c.z1(); }
                if (room || !Kit.full(k.at(x, y - 1, z)) || !k.free(x, y, z) || !k.free(x, y + 1, z) || k.roofUnderY(x, z) == Integer.MAX_VALUE) continue;
                k.set(x, y, z, l.packing);
                k.set(x, y + 1, z, l.covering);
            }
        }
    }

    private void cover(List<Integer> sides, int ends, boolean lower) {
        int y = H * floors[sides.get(0)];
        Shell.Part[] ps = new Shell.Part[sides.size()];
        for (int i = 0; i < ps.length; i++) {
            int side = sides.get(i);
            Box b = range(side, 9);
            // the sides run into the roofs of the ranges across their ends, or stop at the wall of a higher one
            if (!across(side)) b = new Box(b.x0(), p.n ? 6 : 1, b.x1(), lower ? d - 12 : d - 7);
            ps[i] = new Shell.Part(b, across(side), ends, 1, 1, !across(side) && lower ? Direction.SOUTH : null);
        }
        sh.cover(y, true, ps);
        if (l.pitch == 2 && ends != Shell.HIP) for (Shell.Part q : ps) for (Direction g : q.alongX() ? new Direction[]{Direction.EAST, Direction.WEST} : p.n ? new Direction[0] : new Direction[]{Direction.NORTH}) {
            Face a = f.face(q.b(), g);
            for (int i = a.n / 2 - 1; i <= a.n / 2; i++) if (Kit.full(a.at(i, y + 1, 0)) && Kit.full(a.at(i, y + 2, 0)) && a.free(i, y + 1, 1)) a.set(i, y + 1, 0, l.pane);
        }
    }

    /** Clay roofs one can walk on, with a parapet along every edge. */
    private void flat() {
        for (int j = 1; j <= 3; j++) for (int x = 1; x < w - 1; x++) for (int z = 1; z < d - 1; z++) {
            if (o(j - 1, x, z) > 9 || o(j, x, z) < 99 || p.garth && j == 1 && z < 5 && x > 7 && x < w - 8) continue;
            int open = 0, y = H * j - 1;
            for (Direction q : Frame.SIDES) if (o(j - 1, x + q.getStepX(), z + q.getStepZ()) > 9) open++;
            k.set(x, y, z, open > 0 ? l.infill.at(x, y, z) : l.floor.at(x, y, z));
            if (open == 0) continue;
            k.set(x, y + 1, z, l.infill.at(x, y + 1, z));
            if (open > 1 || l.t == Tradition.SAVANNA && (x + z) % 4 == 0) k.set(x, y + 2, z, bottom(l.infillSlab));
        }
    }

    // ================================================================================================= yard

    /** Garth or closed yard: crossed paths to a well, a basin or a tree in the middle, beds between them. Left alone where the planner lays it out ({@code side} 'C'). */
    private void yard() {
        if (!p.garth && !p.n || k.s.side() == 'C') return;
        int x0 = 11, x1 = w - 12, z0 = p.garth ? 5 : 11, z1 = d - 12, cx = (x0 + x1) / 2, cz = (z0 + z1) / 2, kind = (int) (3 * k.roll(259));
        boolean dry = l.p.arid();
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            boolean path = x == cx || z == cz || x == x0 || x == x1 || z == z0 || z == z1 || Math.max(Math.abs(x - cx), Math.abs(z - cz)) < 3;
            k.set(x, -1, z, path ? pave.at(x, -1, z) : B("grass_block"));
            if (path) continue;
            boolean edge = x == x0 + 1 || z == z0 + 1 || x == x1 - 1 || z == z1 - 1 || Math.abs(x - cx) == 1 || Math.abs(z - cz) == 1;
            double u = k.rnd();
            if (edge ? u < 0.8 : u < 0.55) k.set(x, 0, z, B(edge ? dry ? "azalea" : "oxeye_daisy" : HERBS[(int) (HERBS.length * k.h((x - cx) >> 1, 1, (z - cz) >> 1))]));
        }
        if (kind == 0 && k.tree(cx, 0, cz, l.t)) { k.set(cx, -1, cz, B("grass_block")); return; }
        if (kind == 1) { basin(cx, cz); return; }
        // a well under a little roof
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            boolean mid = x == 0 && z == 0, corner = x != 0 && z != 0;
            for (int y = -2; y < 0; y++) k.set(cx + x, y, cz + z, mid && y == -1 ? B("water") : l.p.dressed());
            if (!mid) k.set(cx + x, 0, cz + z, corner ? l.p.dressed() : bottom(l.p.dressedSlab()));
            for (int y = 1; y < 3 && corner; y++) k.set(cx + x, y, cz + z, l.fence);
            k.set(cx + x, 3, cz + z, mid ? l.board : bottom(l.boardSlab));
        }
        k.set(cx, 4, cz, bottom(l.boardSlab));
        k.set(cx, 2, cz, hanging(B("lantern")));
    }

    private static final String[] HERBS = {"fern", "azure_bluet", "short_grass", "cornflower", "white_tulip", "lily_of_the_valley", "short_grass", "allium"};

    /** An eight-sided basin of stone with a bowl on a stem. */
    private void basin(int cx, int cz) {
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            int m = Math.max(Math.abs(x), Math.abs(z)), s = Math.abs(x) + Math.abs(z);
            if (s == 4) continue;
            k.set(cx + x, -1, cz + z, l.p.dressed());
            k.set(cx + x, 0, cz + z, m == 2 ? s == 3 ? l.p.dressed() : bottom(l.p.dressedSlab()) : s > 0 ? B("water") : l.p.dressed());
        }
        k.set(cx, 1, cz, l.p.dressedWall());
        k.set(cx, 2, cz, bottom(l.p.dressedSlab()));
    }

    // ================================================================================================= rooms

    /** Rooms with place for another bed. */
    private final List<Room> beds = new ArrayList<>();

    private void furnish(Part q) {
        int y = H * q.floor;
        if (q.use == Use.STAIR) { stairway(q, y); return; }
        if (q.use == Use.PASS) return;
        int xa = px(q.side, q.a, 1), xb = px(q.side, q.b, 5), za = pz(q.side, q.a, 1), zb = pz(q.side, q.b, 5);
        Room r = in.room(new Box(Math.min(xa, xb), Math.min(za, zb), Math.max(xa, xb), Math.max(za, zb)), y, y + 4, new int[]{px(q.side, q.door, 5), pz(q.side, q.door, 5)}, new int[]{px(q.side, q.door, 4), pz(q.side, q.door, 4)});
        switch (q.use) {
            case KITCHEN -> { fire(q, r, 3); in.kitchen(r); }
            case WARM -> { fire(q, r, 2); bench(q, r, 5); in.hall(r, false); }
            case LODGE -> { if (l.winter < 5) fire(q, r, 1); works(r, q); }
            case WORKS -> works(r, q);
            case REFECTORY -> refectory(q, r);
            case CHAPTER -> { r.put(px(q.side, (q.a + q.b) / 2, 1), pz(q.side, (q.a + q.b) / 2, 1), l.p.dressed()); bench(q, r, 1); bench(q, r, 5); in.lamps(r); }
            case LIBRARY -> { shelves(q, r); in.lamps(r); }
            case WRITING -> { for (int i = q.a; i <= q.b; i += 2) desk(q, r, i); in.lamps(r); }
            case STORES -> in.stores(r);
            case CELLAR -> casks(q, r);
            case INFIRMARY -> {
                if (l.winter < 5) fire(q, r, 1);
                r.anywhere(B("brewing_stand"));
                sleep(r, 2);
            }
            case DORMITORY -> sleep(r, q.n() / 2);
            default -> {
                sleep(r, 1);
                if (q.use == Use.CELL) k.apart(2000 + parts.indexOf(q), () -> { desk(q, r, q.a + q.n() / 2); r.anywhere(stair(l.boardStair, Direction.NORTH, false)); });
            }
        }
    }

    /** Rooms with beds that are still to be furnished. */
    private int sleeping;

    private void sleep(Room r, int n) {
        want -= in.chamber(r, --sleeping == 0 ? want : Math.min(want, n));   // the last takes in whoever has no bed yet
        beds.add(r);
    }

    /** A hearth on the outer wall of a room; the flue goes up through the rooms above. */
    private void fire(Part q, Room r, int most) {
        in.most = most;
        int i = q.a + (q.n() > 4 ? 2 : 1);
        in.hearth(r, px(q.side, i, 1), pz(q.side, i, 1), OUT[q.side], H * floors[q.side], true);
    }

    /** Seats along a row of the room, those at the outer wall looking to the yard. */
    private void bench(Part q, Room r, int o) {
        for (int i = q.a; i <= q.b; i++) if (Math.abs(i - q.door) > 1) r.put(px(q.side, i, o), pz(q.side, i, o), stair(l.boardStair, o < 3 ? OUT[q.side] : OUT[q.side].getOpposite(), false));
    }

    /** The long table down the middle with benches on both sides, and the desk of the reader. */
    private void refectory(Part q, Room r) {
        int a = q.a + 1, b = q.b - 1, m = (a + b) / 2;
        for (int i = a; i <= b; i++) {
            int x = px(q.side, i, 3), z = pz(q.side, i, 3);
            if (r.put(x, z, l.fence)) r.on(x, z, i == m ? B("candle").trySetValue(BlockStateProperties.CANDLES, 3).trySetValue(BlockStateProperties.LIT, true) : l.plate);
            r.put(px(q.side, i, 2), pz(q.side, i, 2), stair(l.boardStair, OUT[q.side], false));
            if (Math.abs(i - q.door) > 1) r.put(px(q.side, i, 4), pz(q.side, i, 4), stair(l.boardStair, OUT[q.side].getOpposite(), false));
        }
        int e = q.door - q.a > q.b - q.door ? q.a : q.b;
        r.put(px(q.side, e, 5), pz(q.side, e, 5), l.p.dressed());
        in.lamps(r);
    }

    /** A writing desk under the window. */
    private void desk(Part q, Room r, int i) {
        int x = px(q.side, i, 1), z = pz(q.side, i, 1);
        if (!r.fits(x, z)) return;
        r.put(x, z, top(l.boardSlab));
        r.on(x, z, k.chance(0.5) ? B("candle").trySetValue(BlockStateProperties.LIT, true) : l.plate);
        r.put(px(q.side, i, 2), pz(q.side, i, 2), stair(l.boardStair, OUT[q.side].getOpposite(), false));
    }

    /** Book cases that stand out from the outer wall, and the open book. */
    private void shelves(Part q, Room r) {
        int[] j = r.wallSpot(OUT[q.side]);
        if (j != null) r.job(j[0], j[1], facing(B("lectern"), OUT[q.side].getOpposite()), "librarian");
        for (int i = q.a; i <= q.b; i += 2) for (int o = 1; o < 4; o++) {
            int x = px(q.side, i, o), z = pz(q.side, i, o);
            if (i == q.door || !r.fits(x, z)) continue;
            r.put(x, z, B("bookshelf"));
            r.on(x, z, B(k.chance(0.25) ? "chiseled_bookshelf" : "bookshelf"));
        }
    }

    /** Casks along both walls, two high here and there. */
    private void casks(Part q, Room r) {
        for (int i = q.a; i <= q.b; i++) for (int o : new int[]{1, 5}) {
            int x = px(q.side, i, o), z = pz(q.side, i, o);
            if (Math.abs(i - q.door) < 2 && o == 5 || !r.fits(x, z)) continue;
            BlockState c = facing(B("barrel"), o == 1 ? OUT[q.side].getOpposite() : OUT[q.side]);
            if (r.put(x, z, c) && o == 1 && k.chance(0.45)) r.on(x, z, c);
        }
        in.lamps(r);
    }

    private void works(Room r, Part q) {
        r.anywhere(B("crafting_table"));
        int[] j = q.use == Use.WORKS ? r.wallSpot(OUT[q.side]) : null;
        boolean wool = k.chance(0.5);
        if (j != null) r.job(j[0], j[1], B(wool ? "loom" : "cartography_table"), wool ? "shepherd" : "cartographer");
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        in.table(r);
        in.lamps(r);
    }

    // ================================================================================================= stairs

    /** A stair that turns half way: up along one wall of its bay, back along the other, the same on every floor. */
    private void stairway(Part q, int y) {
        int s = q.side, a = q.a, b = q.b;
        Direction up = OUT[s], back = up.getOpposite();
        Face g = f.face(range(s, 6), back);
        for (int i = 0; i < g.n; i++) {
            int at = along(g, i, s);
            if (at < a || at > b) continue;
            for (int yy = y; yy < y + 3; yy++) g.set(i, yy, 0, Frame.AIR);
            g.set(i, y + 3, 0, Frame.log(l.post, Direction.Axis.X));
        }
        if (q.floor > 0) {   // the flight that comes up from below ends here
            for (int i = a; i <= b; i++) for (int o = 1; o < 4; o++) put(s, i, o, y - 1, Frame.AIR);
            put(s, a, 4, y - 1, Frame.AIR);   // room for the head of who climbs below
            put(s, b, 4, y - 1, stair(l.boardStair, back, false));
        }
        if (q.floor == floors[s] - 1) {
            put(s, a, 4, y, l.fence);
            put(s, b, 2, y + 3, hanging(B("lantern")));
            return;
        }
        for (int n = 0; n < 3; n++) {
            put(s, a, 5 - n, y + n, stair(l.boardStair, up, false));
            for (int yy = y; yy < y + n; yy++) put(s, a, 5 - n, yy, l.board);
        }
        for (int i = a; i <= b; i++) for (int o = 1; o < 3; o++) put(s, i, o, y + 2, l.board);
        put(s, b, 1, y + 3, B("lantern"));
        put(s, b, 3, y + 3, stair(l.boardStair, back, false));
        if (q.floor == 0) put(s, b, 3, 0, Inside.barrel());
    }
}
