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

    private Low(Kit k) { this(new Shell(k)); }

    private Low(Shell sh) {
        this.k = sh.k;
        this.sh = sh;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.type = k.s.type();
    }

    /** One low house in the current view of a larger plot (a keeper's house). */
    static void part(Shell sh) { new Low(sh).build(); }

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
        k.stage(1);
        left = k.chance(0.5);
        F = l.t == Tradition.TROPICS && !jl && !jr && type != BuildingType.LIGHTHOUSE ? small ? 1 : w >= 16 ? k.ri(2, 3) : k.ri(1, 2) : 0;
        high = small || k.chance(0.15) ? 3 : 4;
        top = F + high + 1;
        int e = w >= 13 && l.eave > 1 ? 2 : 1, fr = type.frontWall;
        int x0 = jl ? 0 : e, x1 = w - 1 - (jr ? 0 : e), z1 = d - 1 - (d >= 13 ? 2 : 1);
        double v = k.rnd(), lots = switch (l.t) { case STEPPE -> 0.55; case TROPICS -> 0.8; case SAVANNA -> 0.4; case BOREAL, HIGHLAND -> 0.25; default -> 0.25; };
        boolean sods = l.single == Look.Wall.TURF;
        veranda = d >= 11 && !l.flat && !sods && v < lots;
        boolean portico = d >= 11 && !l.flat && !sods && !veranda && !small && v < lots + (F > 0 ? 1 : 0.25);
        // ---- the body: a range, a gabled wing to the street, or a lower building at one end or at the back
        double body = k.rnd();
        boolean wings = w >= 16 && !jl && !jr && !sods && body < 0.35;
        boolean annexed = !wings && F == 0 && w >= 13 && !jl && !jr && !small && body < 0.8, rear = annexed && body > 0.68 && d >= 13 && !veranda && !portico;
        int z0 = fr + (veranda || wings || portico ? 2 : 0) + (wings && d >= 14 ? 1 : 0);
        main = new Box(x0, z0, x1, z1);
        if (wings) wing = left ? new Box(x0, fr, x0 + 6, z1) : new Box(x1 - 6, fr, x1, z1);
        double stuff = k.rnd();
        int use = k.ri(0, 2), n = main.w() > 13 ? k.ri(3, 5) : 3, fore = k.ri(0, 2), back = k.ri(0, 1);
        if (rear) {
            main = new Box(x0, z0, x1, z1 - 3);
            Box b = left ? new Box(x0, z1 - 3, x1 - fore - 1, z1) : new Box(x0 + fore + 1, z1 - 3, x1, z1);
            annex = new Annex(sh, b, Direction.SOUTH, 3, use == 1 ? Annex.Use.KITCHEN : Annex.Use.values()[use], Annex.wall(l, stuff), false);
        } else if (annexed) {
            boolean own = body < 0.55 && n > 3 && !l.flat;
            if (left) { x0 = Math.min(x0, 1); main = new Box(x0 + n, z0, x1, z1); } else { x1 = Math.max(x1, w - 2); main = new Box(x0, z0, x1 - n, z1); }
            Box b = left ? new Box(x0, z0 + fore, x0 + n, z1 - back) : new Box(x1 - n, z0 + fore, x1, z1 - back);
            annex = new Annex(sh, b, left ? Direction.WEST : Direction.EAST, 3, own ? k.chance(0.5) ? Annex.Use.BYRE : Annex.Use.KITCHEN : Annex.Use.values()[use], Annex.wall(l, stuff), own);
        }
        if (annex != null) sh.blind = annex.b;
        double turn = k.rnd();
        alongX = wings || jl || jr || annex != null && !rear || l.t != Tradition.BOREAL && l.t != Tradition.HIGHLAND || main.w() > main.d() + 2 || turn < 0.5;
        if (!wings && !jl && !jr && annex == null && main.w() <= main.d() + 3 && turn > (l.t == Tradition.TROPICS ? 0.65 : 0.85)) alongX = false;
        gables = sods && main.w() >= 9 && turn < 0.75 ? (int) Math.round(main.w() / 5.5) : 0;
        if (gables > 0 && !jl && !jr) alongX = false;
        porch = !veranda && !portico && !wings && !sods && !l.flat && !small && z0 >= 2 && k.chance(0.6);
        int free0 = wing != null && left ? wing.x1() + 1 : main.x0() + 1, free1 = wing != null && !left ? wing.x0() - 1 : main.x1() - 1;
        double spot = k.rnd();
        doorX = small || wing != null ? (free0 + free1) / 2 : free0 + (free1 - free0) * (annex != null && !rear ? left ? 1 : 2 : spot < 0.5 ? 1 : 2) / 3;
        if (small) doorX = spot < 0.5 ? free0 + 1 : free1 - 1;
        vx0 = main.x0();
        vx1 = main.x1();
        if (portico) { int half = main.w() > 12 && k.chance(0.5) ? 3 : 2; vx0 = Math.max(main.x0(), doorX - half); vx1 = Math.min(main.x1(), doorX + half); }
        open = veranda || portico;
        sh.rhythm = k.ri(0, 3);

        k.stage(2);
        if (F > 0) stilts();
        List<Box> all = wing == null ? List.of(main) : List.of(main, wing);
        if (annex != null) annex.walls(l.floor);
        for (Box b : all) {
            if (F == 0) f.floor(b, -1, small && l.t != Tradition.STEPPE && l.wealth == 0 ? f.mix("coarse_dirt", Look.name(l.p.rubble()), 45) : l.floor);
            f.hollow(b, F, F + high);
        }
        for (Box b : all) walls(b, all);
        k.stage(3);
        if (annex != null) annex.roof(rear ? doorX : House.NONE);
        if (l.flat) {
            sh.flat(main, List.of(), F + high, false);
            if (wing != null) sh.flat(wing, List.of(), F + high, false);
        } else {
            boolean deep = veranda || wing != null;
            Box roofed = deep ? new Box(main.x0(), main.z0() - 2, main.x1(), main.z1()) : main;
            int ends = sh.ends(), eave = deep ? 1 : l.pitch == 1 ? l.eave : e == 2 ? 2 : 1;
            List<Shell.Part> ps = new java.util.ArrayList<>();
            if (gables > 1) for (int i = 0; i < gables; i++) {   // a row of gables side by side, one long house behind them
                int a0 = main.x0() + i * (main.w() - 1) / gables, a1 = main.x0() + (i + 1) * (main.w() - 1) / gables;
                ps.add(new Shell.Part(new Box(a0, main.z0(), a1, main.z1()), false, Shell.GABLE, 1, 1));
            }
            else ps.add(new Shell.Part(roofed, alongX, ends, eave, 1));
            if (wing != null) ps.add(new Shell.Part(wing, false, ends, eave, 1));
            if (portico) ps.add(new Shell.Part(new Box(vx0, main.z0() - 2, vx1, main.z0() + (vx1 - vx0) / 2 + 1), false, ends == Shell.HIP ? Shell.HIP : Shell.GABLE, 1, 1));
            List<int[]> dormers = new java.util.ArrayList<>();
            List<Roof> more = new java.util.ArrayList<>();
            if (l.pitch == 2 && !l.turf && alongX && !portico && main.d() >= 7 && l.t != Tradition.SAVANNA && k.chance(0.3)) {
                int m = main.w() < 11 ? 1 : 2, a0 = wing != null && left ? wing.x1() + 1 : main.x0(), a1 = wing != null && !left ? wing.x0() - 1 : main.x1();
                for (int i = 0; i < m; i++) dormers.add(new int[]{a0 + (int) Math.round((2 * i + 1) * (a1 - a0) / (2.0 * m)), roofed.z0() + 1 + (deep ? 1 : 0), top - 1 + 2 + (deep ? 1 : 0)});
                for (int[] q : dormers) more.add(sh.dormer(q[0], q[1], q[2]));
            }
            sh.cover(top, false, more, ps.toArray(new Shell.Part[0]));
            for (int[] q : dormers) sh.dormerWindow(q[0], q[1], q[2]);
            if (deep || portico) f.upToRoof(f.face(main, Direction.NORTH), top, sh.gablePaint(), l.boardSlab);
            for (Box b : all) { sh.ceiling(b, F + high); if (l.pitch == 2) sh.gableWindows(b, top); }
        }
        k.stage(4);
        door(rear);
        if (annex != null) annex.openings(k.garden > 0);
        k.stage(5);
        rooms(all);
        k.stage(6);
        if (roofline()) verandaPosts();
        if (porch) porch();
        outside();
        k.stage(30);
    }

    private Annex annex;
    private boolean left, open;
    private int gables;
    /** Columns of the open porch before the front. */
    private int vx0, vx1;

    private boolean roofline() { return (open || wing != null) && !l.flat; }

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
            if (l.single == Look.Wall.LIME || l.single == Look.Wall.MUD || l.single == Look.Wall.TURF && !(l.boardFront && q == Direction.NORTH)) for (int i = 0; i < a.n; i++) a.paint(i, F + high, l.infill);
            else if (l.single == Look.Wall.STONE && l.t != Tradition.HIGHLAND) for (int i = 0; i < a.n; i++) a.paint(i, F + high, l.stone);
            else for (int i = 0; i < a.n; i++) if (l.painted() && i > 0 && i < a.n - 1) a.paint(i, F + high, l.boards); else a.set(i, F + high, 0, Frame.log(l.post, Direction.Axis.X));
        }
    }

    /** Small windows one row above the footing, with shutters. */
    private void windows(Face a, Box b, List<Box> all, Direction q) {
        boolean[] out = sh.open(a, b, all), win = sh.windows(a.n, q, out, l.single, false);
        sh.blind(a, win);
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

    private void door(boolean rear) {
        if (rear) {   // through to the back building
            Face b = f.face(main, Direction.SOUTH);
            int j = main.x1() - doorX;
            sh.clear(b, j, j, 0, 2);
            b.set(j, 2, 0, Frame.log(l.post, Direction.Axis.X));
            f.door(b, j, 0, l.door, false);
        }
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
        Box b = veranda || wing != null ? new Box(main.x0(), main.z0() - 2, main.x1(), main.z1()) : main;
        Box second = wing != null ? wing : open && b == main ? new Box(vx0, main.z0() - 2, vx1, main.z0()) : null;
        for (Box q : second == null ? new Box[]{b} : new Box[]{b, second}) {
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
        int z = main.z0() - 2, x0 = vx0, x1 = vx1;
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
        for (int zz = z + 1; zz < main.z0(); zz++) for (int x : new int[]{vx0, vx1}) if (k.free(x, F, zz) && (wing == null || !wing.in(x, zz))) k.set(x, F, zz, l.fence);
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
            Box wi = wing.grow(-1);
            boolean two = wi.d() >= 9 && want >= 3;
            int half = wi.z0() + wi.d() / 2;
            Face p = f.new Face(wx, two && m.z0() + 1 == half ? half + 1 : m.z0() + 1, 1, left ? Direction.EAST : Direction.WEST);
            f.door(p, 0, y, l.door, false);
            for (int x = wi.x0(); x <= wi.x1(); x++) for (int yy = y; yy < c; yy++) if (!k.free(x, yy, main.z0())) k.set(x, yy, main.z0(), Frame.AIR);
            if (two) {   // two chambers
                in.partition(wi, false, half, left ? wi.x1() - 1 : wi.x0() + 1, y, c);
                want -= in.chamber(in.room(new Box(wi.x0(), wi.z0(), wi.x1(), half - 1), y, c), (want + 1) / 2);
                want -= in.chamber(in.room(new Box(wi.x0(), half + 1, wi.x1(), wi.z1()), y, c), want);
            } else want -= in.chamber(in.room(wi, y, c), want);
        } else if (m.w() >= 9 || m.w() >= 7 && want == 1) {
            boolean right = annex != null && annex.to != Direction.SOUTH ? left : doorX <= (m.x0() + m.x1()) / 2;
            int cw = m.w() >= 11 ? 4 : m.w() >= 9 ? 3 : 2, px = right ? m.x1() - cw : m.x0() + cw;
            if (Math.abs(px - doorX) < 1) px += right ? 1 : -1;
            in.partition(m, true, px, m.z1() - (m.d() > 4 ? 1 : 0), y, c);
            for (int s = 0; s < 1; s++) clearPane(px);
            Box ch = right ? new Box(px + 1, m.z0(), m.x1(), m.z1()) : new Box(m.x0(), m.z0(), px - 1, m.z1());
            m = right ? new Box(m.x0(), m.z0(), px - 1, m.z1()) : new Box(px + 1, m.z0(), m.x1(), m.z1());
            want -= in.chamber(in.room(ch, y, c), want);
        }
        if (annex != null && annex.to != Direction.SOUTH && annex.use != Annex.Use.WOOD) {
            Face p = f.new Face(left ? main.x0() : main.x1(), annex.b.z0() + 2, 1, annex.to);
            f.door(p, 0, 0, l.door, false);
            p.set(0, 2, 0, Frame.log(l.post, Direction.Axis.X));
        }
        Room h = in.room(m, y, c);
        boolean east = wing != null ? wing.x0() == main.x0() : annex != null && annex.to != Direction.SOUTH ? left : doorX <= (m.x0() + m.x1()) / 2;
        // the hearth on the partition or the end wall, the chimney near the ridge
        int hx = east ? m.x1() : m.x0(), hz = m.z0() + (m.d() - 1) / 2;
        in.hearth(h, hx, hz, east ? Direction.EAST : Direction.WEST, l.flat ? c + 1 : c);
        in.most = in.fires(h) - 3;
        if (in.most > 0 && !l.stove && m.w() > 7) in.hearth(h, east ? m.x0() : m.x1(), hz, east ? Direction.WEST : Direction.EAST, c);   // a long room is heated from both ends
        in.most = 3;
        if (want > 0) h.beds(want);
        if (type == BuildingType.TAVERN) in.taproom(h);
        else in.hall(h, false);
        if (annex != null) annex.furnish(in);
    }

    /** A partition that meets the front in a window: a post instead of the pane. */
    private void clearPane(int x) {
        for (int z : new int[]{main.z0(), main.z1()}) for (int y = F; y < F + high; y++) if (!Kit.full(k.at(x, y, z)) && !k.free(x, y, z)) k.set(x, y, z, l.single == Look.Wall.LIME || l.single == Look.Wall.MUD ? l.infill.at(x, y, z) : l.post);
    }

    private void outside() {
        Face a = f.face(main, Direction.NORTH);
        int i = doorX - main.x0();
        if (l.single == Look.Wall.TURF) banks();
        new Life(sh).dress(main, doorX, main, F + 1, annex == null || annex.use != Annex.Use.WOOD);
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

    /** Turf walls are as thick as they are high: a second course outside, grown over, let down before a window. */
    private void banks() {
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) {
            if (sh.party(q, main) || annex != null && q == annex.to) continue;
            Face a = f.face(main, q);
            for (int i = 0; i < a.n; i++) {
                if (!a.plot(i, 1) || k.nearDoor(a.px(i, 1), a.pz(i, 1)) || k.nearDoor(a.px(i, 0), a.pz(i, 0))) continue;
                boolean window = a.at(i, 1, 0).getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock;
                int h = window ? 1 : high - 1 - (k.h(a.px(i, 1), 5, a.pz(i, 1)) < 0.3 ? 1 : 0);
                for (int y = 0; y < h && a.free(i, y, 1); y++) a.put(i, y, 1, y == h - 1 ? B("grass_block") : y == 0 ? l.foot.at(a.px(i, 1), 0, a.pz(i, 1)) : l.infill.at(a.px(i, 1), y, a.pz(i, 1)));
            }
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
        sh.clear(yard, di, di, 0, 2);
        sh.clear(yard, bi, bi + 1, 0, 2);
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
