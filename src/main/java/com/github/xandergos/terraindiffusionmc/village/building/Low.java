package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Houses of one storey under a big roof: the long whitewashed house of the steppe with its porch, the northern log house,
 * the herdsman's hut, the mud-brick house with a roof terrace, the house on stilts with a veranda; and the croft with house
 * and byre in line. Plans: a single range, or a gabled wing standing forward with the porch in the angle.
 */
final class Low {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final BuildingType type;
    /** Floor level (stilts), wall rows, first row above the plate. */
    private int F, high, top;
    private Box main, wing;
    private boolean alongX, veranda, porch;
    private int doorX;

    private Low(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.type = k.s.type();
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Low h = new Low(new Kit(s, c));
        if (s.type() == BuildingType.CROFT) h.croft();
        else if (s.palette().tradition() == Tradition.SAVANNA && (s.type() == BuildingType.HUT || s.type() == BuildingType.COTTAGE) && !h.k.s.joinLeft() && !h.k.s.joinRight() && !h.l.flat) h.round();
        else h.build();
        new Yard(h.sh).garden();
        h.k.flush();
    }

    private void build() {
        int w = k.w, d = k.d;
        boolean small = type == BuildingType.COTTAGE || type == BuildingType.HUT;
        boolean jl = k.s.joinLeft(), jr = k.s.joinRight();
        F = l.t == Tradition.TROPICS && !jl && !jr ? small ? 1 : w >= 16 ? 3 : 2 : 0;
        high = small ? 3 : 4;
        top = F + high + 1;
        int e = w >= 13 && l.eave > 1 ? 2 : 1, fr = type.frontWall;
        int x0 = jl ? 0 : e, x1 = w - 1 - (jr ? 0 : e), z1 = d - 1 - (d >= 13 ? 2 : 1);
        veranda = d >= 11 && !l.flat && switch (l.t) {
            case STEPPE -> k.chance(0.75);
            case TROPICS -> true;
            case SAVANNA -> k.chance(0.5);
            case BOREAL, HIGHLAND -> k.chance(0.3);
            default -> k.chance(0.25);
        };
        boolean wings = w >= 16 && !jl && !jr && k.chance(0.55);
        int z0 = fr + (veranda || wings ? 2 : 0) + (wings && d >= 14 ? 1 : 0);
        main = new Box(x0, z0, x1, z1);
        boolean left = k.chance(0.5);
        if (wings) wing = left ? new Box(x0, fr, x0 + 6, z1) : new Box(x1 - 6, fr, x1, z1);
        alongX = wings || jl || jr || l.t != Tradition.BOREAL && l.t != Tradition.HIGHLAND || main.w() > main.d() + 2 || k.chance(0.5);
        if (l.t == Tradition.TROPICS && !small && !wings && !jl && !jr && k.chance(0.3)) alongX = false;
        porch = !veranda && !wings && !l.flat && !small && z0 >= 2 && k.chance(0.7);
        int free0 = wing != null && left ? wing.x1() + 1 : main.x0() + 1, free1 = wing != null && !left ? wing.x0() - 1 : main.x1() - 1;
        doorX = small || wing != null ? (free0 + free1) / 2 : free0 + (free1 - free0) * (k.chance(0.5) ? 1 : 2) / 3;
        if (small) doorX = k.chance(0.5) ? free0 + 1 : free1 - 1;

        if (F > 0) stilts();
        List<Box> all = wing == null ? List.of(main) : List.of(main, wing);
        for (Box b : all) {
            if (F == 0) f.floor(b, -1, small && l.t != Tradition.STEPPE && l.wealth == 0 ? f.mix("coarse_dirt", Look.name(l.p.rubble()), 45) : l.floor);
            f.hollow(b, F, F + high);
        }
        for (Box b : all) walls(b, all);
        if (l.flat) {
            sh.flat(main, List.of(), F + high, false);
            if (wing != null) sh.flat(wing, List.of(), F + high, false);
        } else {
            Box roofed = veranda || wing != null ? new Box(main.x0(), main.z0() - 2, main.x1(), main.z1()) : main;
            boolean hip = k.chance(l.hip);
            int eave = roofed != main ? 1 : l.pitch == 1 ? l.eave : e == 2 ? 2 : 1;
            Shell.Part a = new Shell.Part(roofed, alongX, hip, eave, 1);
            if (wing == null) sh.cover(top, false, a);
            else sh.cover(top, false, a, new Shell.Part(wing, false, hip, eave, 1));
            if (roofed != main) f.upToRoof(f.face(main, Direction.NORTH), top, sh.gablePaint(), l.boardSlab);
            for (Box b : all) { sh.ceiling(b, F + high); if (l.pitch == 2) sh.gableWindows(b, top); }
        }
        door();
        rooms(all);
        if (roofline()) verandaPosts();
        if (porch) porch();
        outside();
    }

    private boolean roofline() { return (veranda || wing != null) && !l.flat; }

    private void walls(Box b, List<Box> all) {
        boolean stone = l.single == Look.Wall.LOGS || l.single == Look.Wall.BOARDS || l.single == Look.Wall.PLASTER || l.single == Look.Wall.BRICK || l.single == Look.Wall.LATTICE;
        if (F == 0 && stone) {   // a stone footing keeps the timber dry
            for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) { a.paint(i, 0, l.plinth); a.paint(i, -1, l.plinth); } }
            sh.storey(b, all, 1, high - 1, l.single, false);
            for (Direction q : Frame.SIDES) if (!sh.party(q, b)) windows(f.face(b, q), b, all, q);
        } else {
            sh.storey(b, all, F, F + high - 1, l.single, true);
        }
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            if (l.single == Look.Wall.LIME || l.single == Look.Wall.MUD) for (int i = 0; i < a.n; i++) a.paint(i, F + high, l.infill);
            else if (l.single == Look.Wall.STONE && l.t != Tradition.HIGHLAND) for (int i = 0; i < a.n; i++) a.paint(i, F + high, l.stone);
            else for (int i = 0; i < a.n; i++) a.set(i, F + high, 0, Frame.log(l.post, Direction.Axis.X));
        }
    }

    /** Small windows one row above the footing, with shutters. */
    private void windows(Face a, Box b, List<Box> all, Direction q) {
        boolean[] out = sh.open(a, b, all), win = sh.windows(a.n, q, out, l.single, false);
        int wh = high >= 4 ? 2 : 1;
        for (int i = 1; i < a.n - 1; i++) {
            if (!win[i]) continue;
            for (int y = 1; y < 1 + wh; y++) {
                a.set(i, y, 0, l.pane);
                if (l.single == Look.Wall.LATTICE) { a.set(i, y, 1, Frame.AIR); continue; }
                if (!win[i - 1]) a.put(i - 1, y, 1, Kit.shutter(l.shutter, Direction.NORTH));
                if (!win[i + 1]) a.put(i + 1, y, 1, Kit.shutter(l.shutter, Direction.NORTH));
            }
        }
    }

    // ================================================================================================= door, porch, stilts

    private void door() {
        Face a = f.face(main, Direction.NORTH);
        int i = doorX - main.x0();
        for (int j = i - 1; j <= i + 1; j++) for (int y = F; y < F + 3; y++) if (Kit.isShutter(a.at(j, y, 1)) || j == i) a.set(j, y, 1, Frame.AIR);
        a.set(i, F + 2, 0, l.single == Look.Wall.LIME ? l.infill.at(i, F + 2, 0) : Frame.log(l.post, Direction.Axis.X));
        f.door(a, i, F, l.door, i > a.n / 2);
        if (F == 0) return;
        // steps up to the veranda
        int z = main.z0() - (roofline() ? 2 : 0), n = F;
        for (int j = 0; j < n; j++) {
            int zz = z - n + j;
            if (zz < 0) continue;
            k.set(doorX, j, zz, stair(l.boardStair, Direction.SOUTH, false));
            for (int y = 0; y < j; y++) k.set(doorX, y, zz, l.board);
        }
        if (z - n < 0) side(z);
        k.doorAt(doorX, Math.max(0, z - n - 1), BuildingCatalogue.DOOR_FRONT);
    }

    /** Not room enough for steps straight ahead: they run along the front. */
    private void side(int z) {
        for (int j = 0; j < F; j++) {
            int zz = z - 1;
            int s = doorX - F + 1 + j;
            for (int q = Math.max(0, z - F); q < z; q++) k.set(doorX, j, q, Frame.AIR);
            k.set(s, j, zz, stair(l.boardStair, Direction.EAST, false));
            for (int y = 0; y < j; y++) k.set(s, y, zz, l.board);
        }
        k.set(doorX + 1, F - 1, z - 1, l.board);
        for (int y = 0; y < F - 1; y++) k.set(doorX + 1, y, z - 1, l.fence);
        k.set(doorX + 1, F, z - 1, l.fence);
    }

    private void stilts() {
        Box b = roofline() || veranda ? new Box(main.x0(), main.z0() - 2, main.x1(), main.z1()) : main;
        for (Box q : wing == null ? new Box[]{b} : new Box[]{b, wing}) {
            for (int x = q.x0(); x <= q.x1(); x++) for (int z = q.z0(); z <= q.z1(); z++) {
                boolean ex = x == q.x0() || x == q.x1(), ez = z == q.z0() || z == q.z1();
                k.set(x, F - 1, z, ez ? Frame.log(l.post, Direction.Axis.X) : ex ? Frame.log(l.post, Direction.Axis.Z) : l.board);
            }
            for (int i : Frame.posts(q.w(), 4)) for (int j : Frame.posts(q.d(), 4)) {
                k.set(q.x0() + i, -1, q.z0() + j, l.p.rubble());
                for (int y = 0; y < F - 1; y++) k.set(q.x0() + i, y, q.z0() + j, y == 0 && F > 2 ? l.stoneWall : l.fence);
            }
            if (F > 2) for (int x = q.x0() + 2; x < q.x1(); x += 5) for (int z = q.z0() + 2; z < q.z1(); z += 5) k.put(x, F - 2, z, Kit.hanging(B("lantern")));
        }
    }

    /** Posts and rail along the open side under the roof; a bench on it. */
    private void verandaPosts() {
        int z = main.z0() - 2, x0 = main.x0(), x1 = main.x1();
        if (wing != null) { if (wing.x0() == main.x0()) x0 = wing.x1() + 1; else x1 = wing.x0() - 1; }
        if (F == 0) for (int x = x0; x <= x1; x++) for (int zz = z; zz < main.z0(); zz++) k.set(x, -1, zz, l.t == Tradition.STEPPE || l.t == Tradition.SAVANNA ? l.p.dressed() : l.board);
        int n = x1 - x0 + 1;
        int[] ps = Frame.posts(n, 3);
        for (int i = 0; i < n; i++) {
            int x = x0 + i;
            boolean post = Frame.has(ps, i) && x != doorX;
            Integer r = k.roofBottom.get(x, z);
            int t = r == null ? F + 3 : Math.floorDiv(r, 2);
            if (post) for (int y = F; y < t; y++) k.set(x, y, z, l.fence);
            else if (Math.abs(x - doorX) > 1 || F > 0 && x != doorX) k.set(x, F, z, l.fence);
        }
        for (int zz = z + 1; zz < main.z0(); zz++) for (int x : new int[]{main.x0(), main.x1()}) if (k.free(x, F, zz) && (wing == null || !wing.in(x, zz))) k.set(x, F, zz, l.fence);
        int bx = doorX + (doorX > (x0 + x1) / 2 ? -3 : 3);
        if (bx > x0 && bx < x1 && k.free(bx, F, main.z0() - 1)) k.set(bx, F, main.z0() - 1, stair(l.boardStair, Direction.SOUTH, false));
        k.put(doorX + (doorX > (x0 + x1) / 2 ? 1 : -1), F, main.z0() - 1, k.flowerPot());
    }

    /** A little gabled porch before the door. */
    private void porch() {
        int z = main.z0();
        f.roofs(l.tile, new Roof(doorX - 2, z - 2, doorX + 2, z - 1, 2, 1, 0, Direction.WEST, Direction.EAST));
        for (int s = -1; s <= 1; s += 2) {
            for (int y = 0; y < 2; y++) k.set(doorX + s, y, z - 2, l.fence);
            if (k.free(doorX + s, 2, z - 2)) k.set(doorX + s, 2, z - 2, l.fence);
        }
        k.set(doorX, -1, z - 1, l.p.dressed());
        for (int s = -1; s <= 1; s += 2) if (Kit.isShutter(k.at(doorX + s, 1, z - 1))) for (int y = 0; y < 3; y++) if (Kit.isShutter(k.at(doorX + s, y, z - 1))) k.set(doorX + s, y, z - 1, Frame.AIR);
    }

    // ================================================================================================= rooms

    private void rooms(List<Box> all) {
        int want = type.beds(k.s.variant()), y = F, c = F + high;
        Box m = main.grow(-1);
        if (wing != null) {
            boolean left = wing.x0() == main.x0();
            int wx = left ? wing.x1() : wing.x0();
            m = left ? new Box(wx + 1, m.z0(), m.x1(), m.z1()) : new Box(m.x0(), m.z0(), wx - 1, m.z1());
            for (int z = main.z0(); z <= main.z1(); z++) for (int yy = y; yy < c; yy++) if (z > main.z0() && z < main.z1()) k.set(wx, yy, z, l.board);
            for (int z = main.z0(); z <= main.z1(); z++) k.set(left ? main.x0() : main.x1(), y, z, k.at(left ? main.x0() : main.x1(), y, z));
            Face p = f.new Face(wx, m.z0() + 1, 1, left ? Direction.EAST : Direction.WEST);
            f.door(p, 0, y, l.door, false);
            Box wi = wing.grow(-1);
            for (int x = wi.x0(); x <= wi.x1(); x++) for (int yy = y; yy < c; yy++) if (!k.free(x, yy, main.z0())) k.set(x, yy, main.z0(), Frame.AIR);
            int half = wi.z0() + wi.d() / 2;
            if (wi.d() >= 9 && want >= 3) {   // two chambers
                in.partition(wi, false, half, left ? wi.x1() - 1 : wi.x0() + 1, y, c);
                want -= in.chamber(in.room(new Box(wi.x0(), wi.z0(), wi.x1(), half - 1), y, c), (want + 1) / 2);
                want -= in.chamber(in.room(new Box(wi.x0(), half + 1, wi.x1(), wi.z1()), y, c), want);
            } else want -= in.chamber(in.room(wi, y, c), want);
        } else if (m.w() >= 9 || m.w() >= 7 && want == 1) {
            boolean right = doorX <= (m.x0() + m.x1()) / 2;
            int cw = m.w() >= 11 ? 4 : m.w() >= 9 ? 3 : 2, px = right ? m.x1() - cw : m.x0() + cw;
            if (Math.abs(px - doorX) < 1) px += right ? 1 : -1;
            in.partition(m, true, px, m.z1() - (m.d() > 4 ? 1 : 0), y, c);
            for (int s = 0; s < 1; s++) clearPane(px);
            Box ch = right ? new Box(px + 1, m.z0(), m.x1(), m.z1()) : new Box(m.x0(), m.z0(), px - 1, m.z1());
            m = right ? new Box(m.x0(), m.z0(), px - 1, m.z1()) : new Box(px + 1, m.z0(), m.x1(), m.z1());
            want -= in.chamber(in.room(ch, y, c), want);
        }
        Room h = in.room(m, y, c);
        boolean east = doorX <= (m.x0() + m.x1()) / 2 && wing == null;
        if (wing != null) east = wing.x0() == main.x0();
        // the hearth on the partition or the end wall, the chimney near the ridge
        int hx = east ? m.x1() : m.x0(), hz = m.z0() + (m.d() - 1) / 2;
        in.hearth(h, hx, hz, east ? Direction.EAST : Direction.WEST, l.flat ? c + 1 : c);
        if (want > 0) h.beds(want);
        if (type == BuildingType.TAVERN) in.taproom(h);
        else in.hall(h, false);
    }

    /** A partition that meets the front in a window: a post instead of the pane. */
    private void clearPane(int x) {
        for (int z : new int[]{main.z0(), main.z1()}) for (int y = F; y < F + high; y++) if (!Kit.full(k.at(x, y, z)) && !k.free(x, y, z)) k.set(x, y, z, l.single == Look.Wall.LIME || l.single == Look.Wall.MUD ? l.infill.at(x, y, z) : l.post);
    }

    private void outside() {
        Face a = f.face(main, Direction.NORTH);
        int i = doorX - main.x0();
        if (roofline() || F > 0) return;
        int bench = i > a.n / 2 ? i - 3 : i + 3;
        if (bench > 0 && bench < a.n - 1 && k.chance(0.6)) a.put(bench, 0, 1, stair(l.boardStair, Direction.SOUTH, false));
        if (k.chance(0.6)) a.put(i > a.n / 2 ? i + 1 : i - 1, 0, 1, k.flowerPot());
        if (l.flat && !k.s.joinLeft() && !k.s.joinRight()) {   // ladder to the terrace
            Face s = f.face(main, Direction.EAST);
            for (int y = 0; y <= F + high; y++) s.put(2, y, 1, Kit.facing(B("ladder"), Direction.NORTH));
            s.set(2, F + high + 1, 0, Frame.AIR);
            k.put(main.x0() + 1, F + high + 1, main.z0() + 1, B("decorated_pot"));
            k.put(main.x1() - 1, F + high + 1, main.z1() - 1, k.flowerPot());
            k.put(main.x0() + main.w() / 2, F + high + 1, main.z0() + 1, B("lantern"));
        }
    }

    // ================================================================================================= round house

    /** Round earthen house under a cone of thatch. */
    private void round() {
        int cx = k.w / 2, cz = k.d / 2, r = Math.min(k.w, k.d) / 2 - 1;
        double q = (r + 0.35) * (r + 0.35), qi = (r - 0.75) * (r - 0.75);
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
            double s = (x - cx) * (x - cx) + (z - cz) * (z - cz);
            if (s > q) continue;
            k.set(x, -1, z, l.floor.at(x, -1, z));
            for (int y = 0; y < 3; y++) k.set(x, y, z, s > qi ? (y == 0 ? l.foot : l.infill).at(x, y, z) : Frame.AIR);
            k.set(x, 3, z, s > qi ? l.infill.at(x, 3, z) : bottom(l.boardSlab));
        }
        f.cone(cx, cz, r + 1.45, 3, 2, l.tile);
        for (int y = 3; y < 5; y++) for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
            double s = (x - cx) * (x - cx) + (z - cz) * (z - cz);
            if (s <= q && s > qi && k.free(x, y, z)) k.set(x, y, z, l.infill.at(x, y, z));
        }
        Face a = f.new Face(cx, cz - r, 1, Direction.NORTH);
        f.door(a, 0, 0, l.door, false);
        k.set(cx - r, 1, cz, l.bars);
        k.set(cx + r, 1, cz, l.bars);
        Room h = new Inside(sh).room(new Box(cx - r + 1, cz - r + 1, cx + r - 1, cz + r - 1), 0, 3);
        h.keep(cx, cz - r + 1);
        int want = type.beds(k.s.variant());
        h.beds(want);
        h.anywhere(B("chest"));
        h.anywhere(B("furnace"));
        h.anywhere(B("decorated_pot"));
        h.lamp();
        if (k.w >= 9) for (int i = 0; i < 2; i++) k.put(cx + (i == 0 ? -2 : 2), 0, Math.max(0, cz - r - 0), i == 0 ? B("decorated_pot") : k.flowerPot());
    }

    // ================================================================================================= croft

    /** House and byre in line under one roof, the gable to the street, doors on the yard side. */
    private void croft() {
        int w = k.w, d = k.d;
        high = 3;
        top = 4;
        main = new Box(1, 1, w - 3, d - 2);
        int split = 1 + (int) Math.round(main.d() * 0.55);
        List<Box> all = List.of(main);
        f.hollow(main, 0, 3);
        walls(main, all);
        for (int z = 2; z <= d - 3; z++) for (int x = 2; x < w - 3; x++) k.set(x, -1, z, z < split ? l.floor.at(x, -1, z) : B(k.h(x, 0, z) < 0.6 ? "coarse_dirt" : "gravel"));
        if (l.flat) sh.flat(main, List.of(), 3, false);
        else {
            sh.cover(top, false, new Shell.Part(main, false, false, 1, 1));
            sh.ceiling(main, 3);
            if (l.pitch == 2) sh.gableWindows(main, top);
        }
        for (int x = 2; x < w - 3; x++) for (int y = 0; y < 3; y++) k.set(x, y, split, l.stone.at(x, y, split));
        Face yard = f.face(main, Direction.EAST);
        int di = split - 4 - 1, bi = split + 2 - 1;
        for (int i : new int[]{di - 1, di, di + 1, bi - 1, bi, bi + 1, bi + 2}) for (int y = 0; y < 3; y++) if (Kit.isShutter(yard.at(i, y, 1))) yard.set(i, y, 1, Frame.AIR);
        for (int j = di - 1; j <= di + 1; j += 2) for (int y = 1; y < 3; y++) if (!Kit.full(yard.at(j, y, 0))) yard.set(j, y, 0, l.post);
        yard.set(di, 2, 0, Frame.log(l.post, Direction.Axis.X));
        f.door(yard, di, 0, l.door, false);
        // the byre: a wide opening with a gate
        for (int i = bi; i <= bi + 1; i++) {
            for (int y = 0; y < 2; y++) yard.set(i, y, 0, Frame.AIR);
            yard.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            yard.set(i, 0, 0, Kit.facing(l.gate, Direction.NORTH));
        }
        k.doorAt(yard.px(bi, 1), yard.pz(bi, 1), BuildingCatalogue.DOOR_CART);
        Box hs = new Box(2, 2, w - 4, split - 1), by = new Box(2, split + 1, w - 4, d - 3);
        Room h = in.room(hs, 0, 3);
        in.hearth(h, hs.x0() + (hs.w() - 1) / 2, split - 1, Direction.SOUTH, 3);
        int want = type.beds(k.s.variant());
        h.beds(want);
        in.hall(h, false);
        Room b = in.room(by, 0, 3, new int[]{w - 4, yard.pz(bi, 0)}, new int[]{w - 4, yard.pz(bi + 1, 0)});
        in.byre(b, by.x0(), by.z1(), "cow", "sheep", "goat");
        k.animal(by.x0() + by.w() / 2, 0, by.z0() + 1, k.pick("cow", "sheep"));
        b.anywhere(B("hay_block"));
        in.lamps(b);
        // yard side: paving, woodpile
        Yard y = new Yard(sh);
        y.paving(w - 2, 1, w - 1, d - 2);
        y.woodpile(w - 2, 1, 2, Direction.EAST);
    }
}
