package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * The tenement of a crowded town: shops on the street, above them two to four floors of flats round one common stair. A flat has a
 * kitchen with its own fire towards the yard and a bedchamber towards the street; in wide houses two flats lie on a floor, one on
 * each side of the stair. Timber fronts step out floor by floor, stone and plaster houses have an open gallery at the back, clay
 * houses roof terraces before the top flats. Behind lies a small yard with well, privy, woodshed and washing lines.
 */
final class Tenement {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final boolean joinL, joinR;

    /** Walls of every floor above the ground, its first row and the beam over it. */
    private final List<Box> boxes = new ArrayList<>();
    private final List<int[]> rows = new ArrayList<>();
    private static final int GROUND = 4;
    private int x0, x1, z0, z1;
    /** The common hall: the lane of the stair and the lane beside it, the walls between hall and flats, the row of the landing. */
    private int stairLane, walk, landing;
    private final List<int[]> flats = new ArrayList<>();   // {wall to the hall, first and last column within, 1 when it lies on the right}
    private boolean gallery, terrace;
    private int want;

    private Tenement(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.joinL = k.s.joinLeft();
        this.joinR = k.s.joinRight();
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Tenement t = new Tenement(new Kit(s, c));
        t.build();
        t.k.flush();
    }

    private void build() {
        k.stage(1);
        masses();
        k.stage(2);
        walls();
        k.stage(3);
        covering();
        k.stage(4);
        stairs();
        front();
        k.stage(5);
        rooms();
        k.stage(6);
        outside();
        yard();
    }

    // ================================================================================================= masses

    private void masses() {
        int w = k.w, d = k.d, v = k.s.variant();
        x0 = joinL ? 0 : 1;
        x1 = w - 1 - (joinR ? 0 : 1);
        z0 = BuildingType.TENEMENT.frontWall;
        boolean porches = !l.flat && (l.t == Tradition.COAST || l.t == Tradition.WET_HILLS || l.t == Tradition.TROPICS || l.t == Tradition.HIGHLAND || l.t == Tradition.INLAND);
        gallery = porches && d >= 15 && k.roll(180) < 0.65;
        z1 = d - (gallery ? 4 : 2);
        boolean framed = l.above == Wall.PLASTER || l.above == Wall.BRICK || l.above == Wall.BOARDS || l.above == Wall.WEAVE || l.above == Wall.LATTICE;
        double q = k.roll(181);
        int jut = l.flat || !framed ? 0 : q < 0.45 ? 2 : q < 0.7 ? 1 : 0;
        int n = v + 2 - (v == 2 ? 1 : 0);
        if (v == 2 && k.roll(182) < 0.4) n++;
        if (v == 0 && k.roll(182) < 0.3 && k.s.settlementSize() > 60) n++;
        terrace = l.flat;
        for (int i = 0; i < n; i++) {
            int floor = GROUND + 1 + 4 * i;
            rows.add(new int[]{floor, floor + 3});
            boxes.add(new Box(x0, z0 - Math.min(jut, i + 1), x1, z1));
        }
        // ---- hall and flats
        landing = z0 + 7;
        if (v == 2) {
            int c = (x0 + x1) / 2;
            boolean turn = k.roll(183) < 0.5;
            stairLane = turn ? c : c + 1;
            walk = turn ? c + 1 : c;
            flats.add(new int[]{c - 1, x0 + 1, c - 2, 0});
            flats.add(new int[]{c + 2, c + 3, x1 - 1, 1});
        } else if (k.roll(183) < 0.5) {
            stairLane = x0 + 1;
            walk = x0 + 2;
            flats.add(new int[]{x0 + 3, x0 + 4, x1 - 1, 1});
        } else {
            stairLane = x1 - 1;
            walk = x1 - 2;
            flats.add(new int[]{x1 - 3, x0 + 1, x1 - 4, 0});
        }
        want = BuildingType.TENEMENT.beds(v);
        sh.rhythm = k.ri(0, 3);
        sh.gable = switch (l.above) { case BOARDS, LATTICE, LOGS -> l.boards; case PLASTER -> l.gableBoards ? l.boards : l.infill; case WEAVE -> l.infill; default -> null; };
    }

    private int top() { return rows.get(rows.size() - 1)[1]; }

    /** First row of the front of the top flats, which stand back behind their terrace. */
    private int back() { return z0 + 4; }

    private void walls() {
        Box low = new Box(x0, z0, x1, z1);
        f.floor(low, -1, l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? l.floor : f.mix("stone_bricks", "andesite", 25, "cobblestone", 20));
        f.hollow(low, 0, GROUND);
        sh.storey(low, List.of(low), 0, GROUND - 1, l.below, false);
        sh.course(low, GROUND);
        for (int i = 0; i < boxes.size(); i++) {
            Box b = boxes.get(i);
            int floor = rows.get(i)[0], beam = rows.get(i)[1];
            f.floor(b, floor - 1, l.floorUp);
            Box under = i == 0 ? low : boxes.get(i - 1);
            if (under.z0() != b.z0()) {
                sh.course(f.face(under, Direction.NORTH), floor - 1);
                sh.course(f.face(b, Direction.NORTH), floor - 1);
                Face a = f.face(under, Direction.NORTH);
                for (int j : Frame.posts(a.n, 3)) f.bracket(a, j, floor - 2, l.bracket);
                for (int x : new int[]{b.x0(), b.x1()}) for (int z = b.z0(); z < under.z0(); z++) k.set(x, floor - 1, z, Frame.log(l.post, Direction.Axis.Z));
            } else if (i == 0) sh.course(b, floor - 1);
            f.hollow(b, floor, beam);
            if (terrace && i == boxes.size() - 1 && i > 0) {   // the top flats stand back, the stair hall does not
                List<Box> all = new ArrayList<>();
                all.add(hall(b));
                for (int[] a : flats) all.add(a[3] == 1 ? new Box(a[0], back(), b.x1(), b.z1()) : new Box(b.x0(), back(), a[0], b.z1()));
                for (Box q : all) { sh.storey(q, all, floor, beam - 1, l.above, true); sh.course(q, beam); }
                for (int[] a : flats) {
                    Box t = a[3] == 1 ? new Box(a[0], b.z0(), b.x1(), back()) : new Box(b.x0(), b.z0(), a[0], back());
                    sh.flat(t, all, floor - 1, false);
                }
            } else {
                sh.storey(b, List.of(b), floor, beam - 1, l.above, true);
                sh.course(b, beam);
            }
            for (int[] a : flats) {   // hall walls, meeting the front in a post
                for (int z = b.z0(); z <= b.z1(); z++) for (int y = floor; y < beam; y++) {
                    if (z > b.z0() && z < b.z1()) { if (!(terrace && i == boxes.size() - 1 && i > 0 && z < back())) k.set(a[0], y, z, in.boarding(a[0], y, z)); }
                    else post(a[0], y, z);
                }
            }
        }
        for (int[] a : flats) for (int z = z0 + 1; z < z1; z++) for (int y = 0; y < GROUND; y++) k.set(a[0], y, z, l.below == Wall.STONE || l.flat ? l.party.at(a[0], y, z) : in.boarding(a[0], y, z));
        // brick or stone chimney breasts and flues follow with the fires
        if (gallery) gallery();
    }

    private void post(int x, int y, int z) {
        BlockState s = k.at(x, y, z);
        if (Kit.full(s) || s.isAir() || s.getBlock() instanceof DoorBlock) return;
        k.set(x, y, z, l.above == Wall.LIME || l.above == Wall.MUD || l.above == Wall.STONE ? l.infill.at(x, y, z) : l.above == Wall.LOGS ? l.board : l.post);
    }

    private Box hall(Box b) {
        if (flats.size() == 2) return new Box(flats.get(0)[0], b.z0(), flats.get(1)[0], b.z1());
        int[] a = flats.get(0);
        return a[3] == 1 ? new Box(b.x0(), b.z0(), a[0], b.z1()) : new Box(a[0], b.z0(), b.x1(), b.z1());
    }

    /** Open galleries along the back of the flats, reached from the stair. */
    private void gallery() {
        int g = z1 + 2;
        Face a = f.face(new Box(x0, z0, x1, g), Direction.SOUTH);
        int[] ps = Frame.posts(a.n, 3.6);
        for (int[] r : rows) {
            for (int x = x0; x <= x1; x++) for (int z = z1 + 1; z <= g; z++) k.set(x, r[0] - 1, z, z == g ? Frame.log(l.post, Direction.Axis.X) : l.board);
            for (int x = x0; x <= x1; x++) k.set(x, r[0], g, l.fence);
            for (int s : new int[]{x0, x1}) {
                boolean party = s == 0 && joinL || s == k.w - 1 && joinR;
                for (int y = r[0]; y < r[0] + (party ? 4 : 1); y++) for (int z = z1 + 1; z <= g; z++) k.set(s, y, z, party ? l.party.at(s, y, z) : l.fence);
            }
            for (int x = x0; x <= x1; x++) if (Kit.isShutter(k.at(x, r[0] + 1, z1 + 1))) for (int y = r[0]; y < r[1]; y++) if (Kit.isShutter(k.at(x, y, z1 + 1))) k.set(x, y, z1 + 1, Frame.AIR);
        }
        for (int i : ps) for (int y = 0; y <= top(); y++) a.set(i, y, 0, y == 0 ? l.p.dressed() : (y + 4 - GROUND) % 4 == 0 && y >= GROUND ? Frame.log(l.post, Direction.Axis.X) : l.post);
        for (int x = x0; x <= x1; x++) k.set(x, top(), g, Frame.log(l.post, Direction.Axis.X));
    }

    // ================================================================================================= roof

    private void covering() {
        Box b = boxes.get(boxes.size() - 1);
        int y = top();
        if (l.flat) {
            if (boxes.size() > 1) {
                List<Box> all = new ArrayList<>();
                all.add(hall(b));
                for (int[] a : flats) all.add(a[3] == 1 ? new Box(a[0], back(), b.x1(), b.z1()) : new Box(b.x0(), back(), a[0], b.z1()));
                for (Box q : all) { List<Box> rest = new ArrayList<>(all); rest.remove(q); sh.flat(q, List.of(), y, false); }
            } else sh.flat(b, List.of(), y, false);
            return;
        }
        Box r = gallery ? new Box(b.x0(), b.z0(), b.x1(), b.z1() + 2) : b;
        int ends = joinL || joinR ? Shell.GABLE : sh.ends();
        List<Frame.Roof> more = new ArrayList<>();
        List<int[]> dormers = new ArrayList<>();
        if (l.pitch == 2 && !l.turf && k.roll(184) < 0.75) {
            int n = b.w() < 12 ? 2 : 3;
            for (int i = 0; i < n; i++) dormers.add(new int[]{b.x0() + (int) Math.round((2 * i + 1) * (b.w() - 1) / (2.0 * n)), b.z0() + 1, y + 2});
            for (int[] q : dormers) more.add(sh.dormer(q[0], q[1], q[2]));
        }
        sh.cover(y + 1, true, more, new Shell.Part(r, true, ends, gallery ? 1 : l.eave, 1));
        sh.fireWall(b);
        for (int[] q : dormers) sh.dormerWindow(q[0], q[1], q[2]);
        if (gallery) f.upToRoof(f.face(b, Direction.SOUTH), y + 1, sh.gablePaint(), l.boardSlab);
        if (l.pitch == 2) sh.gableWindows(b, y + 1);
        sh.ceiling(b, y);
    }

    // ================================================================================================= the common stair

    private void stairs() {
        int from = 0;
        for (int i = 0; i < rows.size(); i++) {
            int floor = rows.get(i)[0], n = floor - from;
            f.flight(stairLane, from, landing - n, Direction.SOUTH, n, l.boardStair, null);
            from = floor;
        }
        int last = rows.get(rows.size() - 1)[0];
        k.set(stairLane, last, landing - 4, l.fence);   // nobody falls down the well on the top floor
        k.set(stairLane, 0, landing - 1, Inside.barrel());
        k.set(stairLane, 0, landing - 2, Inside.barrel());
        // ---- doors: from the street, to the yard, to the galleries
        Face s = f.face(new Box(x0, z0, x1, z1), Direction.NORTH);
        s.set(walk - x0, 2, 0, Frame.log(l.post, Direction.Axis.X));
        f.door(s, walk - x0, 0, l.door, false);
        Face b = f.face(new Box(x0, z0, x1, z1), Direction.SOUTH);
        int i = x1 - walk;
        sh.clear(b, i, i, 0, 2);
        b.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
        f.door(b, i, 0, l.door, false);
        for (int[] r : rows) if (gallery) {
            sh.clear(b, i, i, r[0], r[0] + 1);
            b.set(i, r[0] + 2, 0, l.above == Wall.LIME || l.above == Wall.MUD ? l.infill.at(0, 0, 0) : Frame.log(l.post, Direction.Axis.X));
            f.door(b, i, r[0], l.door, true);
        }
        for (int j = -1; j < rows.size(); j++) {
            int y = j < 0 ? 0 : rows.get(j)[0], c = j < 0 ? GROUND : rows.get(j)[1];
            k.set(walk, c - 1, z0 + 1, hanging(B("lantern")));
            k.set(walk, c - 1, landing + 1 <= z1 - 1 ? landing + 1 : landing, hanging(B("lantern")));
        }
    }

    // ================================================================================================= rooms

    private void rooms() {
        List<Runnable> later = new ArrayList<>();
        int p = z0 + (z1 - z0 > 10 ? 6 : 5), n = rows.size();
        int left = 2 * 0 + flats.size() * n;
        for (int i = n - 1; i >= 0; i--) for (int[] a : flats) {
            int floor = rows.get(i)[0], beam = rows.get(i)[1];
            Box b = boxes.get(i);
            boolean high = terrace && i == n - 1 && i > 0;
            Direction to = a[3] == 1 ? Direction.EAST : Direction.WEST;
            Face w = f.new Face(a[0], landing, 1, to);
            f.door(w, 0, floor, l.door, false);
            Box all = new Box(a[1], (high ? back() : b.z0()) + 1, a[2], b.z1() - 1);
            int sleepers = (int) Math.ceil(want / (double) left--), own = sleepers;
            Box kitchen = all;
            if (!high) {
                in.partition(all, false, p, a[3] == 1 ? a[1] + 1 : a[2] - 1, floor, beam);
                for (int y = floor; y < beam; y++) post(a[3] == 1 ? b.x1() : b.x0(), y, p);
                kitchen = new Box(a[1], p + 1, a[2], all.z1());
                Room r = in.room(new Box(a[1], all.z0(), a[2], p - 1), floor, beam);
                own -= in.chamber(r, Math.min(own, 4));
            } else {
                Face t = f.new Face(a[3] == 1 ? a[1] + 1 : a[2] - 1, back(), 1, Direction.NORTH);
                sh.clear(t, 0, 0, floor, floor + 2);
                t.set(0, floor + 2, 0, l.infill.at(0, floor + 2, 0));
                f.door(t, 0, floor, l.door, false);
                Room out = in.room(new Box(a[1], b.z0() + 1, a[2], back() - 1), floor, floor + 3);
                out.anywhere(k.flowerPot());
                if (k.chance(0.7)) out.anywhere(stair(l.boardStair, Direction.NORTH, false));
                out.anywhere(k.flowerPot());
                k.set(a[3] == 1 ? b.x1() : b.x0(), floor + 1, b.z0(), B("lantern"));
            }
            Room r = in.room(kitchen, floor, beam);
            Direction hw = a[3] == 1 ? Direction.EAST : Direction.WEST;
            in.hearth(r, a[3] == 1 ? a[2] : a[1], Math.min(kitchen.z1() - 1, Math.max(p + 2, landing)), hw, top());
            if (own > 0) own -= r.beds(own);
            want -= sleepers - own;
            later.add(() -> in.hall(r, false));
        }
        // ---- shops and stores at the street
        int s = 0;
        for (int[] a : flats) {
            in.partition(new Box(a[1], z0 + 1, a[2], z1 - 1), false, p, a[3] == 1 ? a[1] + 1 : a[2] - 1, 0, GROUND);
            Room r = in.room(new Box(a[1], z0 + 1, a[2], p - 1), 0, GROUND), t = in.room(new Box(a[1], p + 1, a[2], z1 - 1), 0, GROUND);
            shop(r, s++);
            if (want > 0) want -= t.beds(want);
            in.stores(t);
        }
        for (Runnable r : later) r.run();
    }

    private void shop(Room g, int n) {
        String[][] trades = {{"loom", "shepherd"}, {"cartography_table", "cartographer"}, {"cauldron", "leatherworker"}, {"smoker", "butcher"}, {"fletching_table", "fletcher"}, {"lectern", "librarian"}, {"smithing_table", "toolsmith"}};
        String[] t = trades[(k.r.nextInt(trades.length) + 3 * n) % trades.length];
        int[] c = g.wallSpot(Direction.SOUTH);
        if (c == null) c = g.wallSpot(Direction.EAST);
        if (c == null) c = g.wallSpot(Direction.WEST);
        if (c != null) g.job(c[0], c[1], facing(B(t[0]), Direction.NORTH), t[1]);
        g.anywhere(Inside.barrel());
        g.anywhere(B("chest"));
        g.anywhere(Inside.barrel());
        in.lamps(g);
    }

    // ================================================================================================= the street front

    /** Shop doors with a hinged counter beside them; balconies of rich houses, boxes of flowers. */
    private void front() {
        Face s = f.face(new Box(x0, z0, x1, z1), Direction.NORTH);
        for (int[] a : flats) {
            int from = a[1] - x0, to = a[2] - x0, door = a[3] == 1 ? from + 1 : to - 1;
            s.set(door, 2, 0, Frame.log(l.post, Direction.Axis.X));
            f.door(s, door, 0, l.door, a[3] == 1);
            for (int i = from; i <= to; i++) {
                if (Math.abs(i - door) < 2) continue;
                s.set(i, 0, 0, l.board);
                s.set(i, 1, 0, B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM));
                s.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            }
            sh.sign(s, a[3] == 1 ? door - 1 : door + 1, 2);
        }
        if (boxes.get(0).z0() == z0 && !l.flat && k.roll(185) < 0.6) for (int i = 0; i < rows.size(); i++) for (int[] a : flats) {   // narrow balconies with an iron rail
            int c = (a[1] + a[2]) / 2, y = rows.get(i)[0];
            for (int x = c - 1; x <= c + 1; x++) {
                k.set(x, y - 1, z0 - 1, Kit.top(l.p.dressedSlab()));
                k.set(x, y, z0 - 1, l.wealth > 0 ? B("iron_bars") : l.fence);
                if (Kit.isShutter(k.at(x, y, z0 - 1))) k.set(x, y, z0 - 1, l.fence);
            }
        }
    }

    private void outside() {
        for (int[] a : flats) {
            int x = a[3] == 1 ? a[2] : a[1];
            if (k.chance(0.6)) k.put(x, 0, z0 - 1, k.flowerPot());
        }
        new Life(sh).dress(new Box(x0, z0, x1, z1), walk, boxes.get(0), rows.get(0)[0] + 1, false);
    }

    // ================================================================================================= the yard

    /** Behind the house: paved ground, a well, a privy, wood under a roof, washing across the whole width. */
    private void yard() {
        k.stage(30);
        int g = k.garden, w = k.w, y0 = k.d, y1 = k.d + g - 1;
        if (g < 4) return;
        Yard y = new Yard(sh);
        for (int x = 1; x < w - 1; x++) for (int z = y0; z < y1; z++) {
            int gy = k.ground(x, z);
            if (Math.abs(gy) > 2) continue;
            double q = k.h(x, 6, z);
            k.set(x, gy - 1, z, q < 0.45 ? l.p.rubble() : q < 0.7 ? B("gravel") : q < 0.85 ? B("coarse_dirt") : null);
        }
        boolean left = k.chance(0.5);
        int px = left ? 1 : w - 4, wx = left ? w - 4 : 3;
        if (g >= 6) privy(px, y1 - 4);
        y.well(wx, y0 + 2);
        y.woodpile(left ? w - 2 : 1, y1 - 2, Math.min(3, g - 3), left ? Direction.WEST : Direction.EAST);
        if (g >= 6) y.line(Math.min(px + 4, w / 2 - 2), Math.min(w - 3, w / 2 + 2), y1 - 1);
        if (g >= 7) y.line(3, w - 4, y0 + 5);
    }

    /** A hut of boards, one seat. */
    private void privy(int x, int z) {
        int y = k.ground(x + 1, z);
        if (Math.abs(y) > 2) return;
        k.lift(y, () -> {
            for (int i = 0; i < 3; i++) for (int j = 0; j < 4; j++) {
                k.set(x + i, -1, z + j, l.p.rubble());
                boolean wall = i != 1 || j == 0 || j == 3;
                for (int h = 0; h < 3; h++) k.set(x + i, h, z + j, wall ? l.board : Frame.AIR);
                k.set(x + i, 3, z + j, bottom(l.boardSlab));
            }
            f.door(f.new Face(x + 1, z, 1, Direction.NORTH), 0, 0, l.door, false);
            k.set(x + 1, 0, z + 2, B("composter"));
            k.set(x + 1, 2, z + 2, hanging(B("lantern")));
        });
    }
}
