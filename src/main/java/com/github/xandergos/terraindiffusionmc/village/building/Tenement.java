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
 * houses roof terraces before the top flats. Others have wooden galleries across the whole front, glazed or latticed oriels, a covered
 * walk along the square, or turn their gable to the street. Behind lies a small yard with well, privy, woodshed and washing lines.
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
    private boolean gallery, terrace, arcade, gabled;
    /** What the front does above the shops: step out, carry small balconies or whole galleries, oriels, or nothing. */
    private enum Front { JUT, BALCONIES, LOGGIA, ORIELS, PLAIN }
    private Front face;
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
        boolean framed = l.above == Wall.PLASTER || l.above == Wall.BRICK || l.above == Wall.BOARDS || l.above == Wall.WEAVE || l.above == Wall.LATTICE || l.above == Wall.LOGS || l.t == Tradition.BOREAL;   // red boards there are laid over the logs of poorer years
        double q = k.roll(181);
        arcade = k.s.arcade();
        double front = k.roll(186), over = switch (l.t) { case COAST, WET_HILLS, TROPICS -> 0.38; case HIGHLAND, STEPPE -> 0.25; default -> 0; };
        face = arcade ? Front.PLAIN : !l.flat && front < over ? Front.LOGGIA : front < over + (l.t == Tradition.HIGHLAND || l.t == Tradition.SAVANNA ? 0.12 : 0.34) ? Front.ORIELS : null;
        int jut = arcade ? 2 : face != null || l.flat || !framed ? 0 : q < 0.7 ? 1 : 0;   // the shutters need the row before it
        if (face == null) face = jut > 0 ? Front.JUT : (!l.flat || l.t == Tradition.SAVANNA) && k.roll(185) < 0.6 ? Front.BALCONIES : Front.PLAIN;
        gabled = !l.flat && !l.turf && w < 14 && k.roll(187) < (l.t == Tradition.INLAND || l.t == Tradition.NORTH_COAST || l.t == Tradition.HIGHLAND || l.t == Tradition.BOREAL ? 0.45 : 0.22);
        int n = v + 2 - (v == 2 ? 1 : 0);
        if (v == 2 && k.roll(182) < 0.4 && k.s.settlementSize() >= 80) n++;   // five storeys only in the heart of a large town
        if (v == 0 && k.roll(182) < 0.3 && k.s.settlementSize() > 60) n++;
        if (k.s.floors() > 0) n = Math.max(2, Math.min(4, k.s.floors() - 1));   // beds for six families need two floors of flats
        if (l.flat || l.t == Tradition.SAVANNA || l.t == Tradition.STEPPE) n = Math.min(n, 3);   // four storeys: the tower of the clay hall stays above them
        terrace = l.flat;
        for (int i = 0; i < n; i++) {
            int floor = GROUND + 1 + 4 * i;
            rows.add(new int[]{floor, floor + 3});
            boxes.add(new Box(x0, z0 - (arcade ? 2 : Math.min(jut, i + 1)), x1, z1));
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
        rhythm = k.ri(0, 3);
        windows(0);
        sh.bay = 4;
        sh.gable = switch (l.above) { case BOARDS, LATTICE, LOGS -> l.boards; case PLASTER -> l.gableBoards ? l.boards : l.infill; case WEAVE -> l.infill; default -> null; };
    }

    /** The wall of a floor of flats: a tall front changes its stuff once on the way up, stone below or boards under the roof. */
    private Wall wall(int i) {
        int n = rows.size();
        if (n < 2 || l.flat || l.above == Wall.LIME || l.above == Wall.MUD || k.roll(241) > 0.8) return l.above;
        boolean low = face != Front.JUT && l.above != Wall.STONE && k.roll(241) < 0.4;
        if (low) return i > 0 ? l.above : l.above == Wall.BOARDS && l.t == Tradition.BOREAL ? Wall.LOGS : Wall.STONE;
        return i < n - 1 ? l.above : l.above == Wall.BOARDS ? l.t == Tradition.BOREAL ? Wall.LOGS : l.above : Wall.BOARDS;
    }

    /** The windows of a floor: large ones where the best flats are, one flight up, small ones under the roof, on the same axes or on fewer. */
    private void windows(int i) {
        int n = rows.size();
        double q = k.roll(184);
        sh.tall = i == 0 ? q < (l.winter < 5 ? 0.6 : 0.9) : (i < n - 1 || n < 3 && !(face == Front.PLAIN || face == Front.JUT)) && q < (l.winter < 5 ? 0.35 : 0.5);
        sh.rhythm = i > 0 && i == n - 1 && k.roll(243) < 0.6 ? (rhythm + 2) % 4 : rhythm;
        sh.bay = i == 0 || k.roll(243) >= 0.6 ? 4 : i == n - 1 ? 5 : 4;
    }

    private int rhythm;

    /** The floor whose chambers have an oriel each, of a tall front that is otherwise plain; -1 for none. */
    private int oriels() {
        int n = rows.size();
        return arcade || n < 3 || terrace || face != Front.JUT && face != Front.PLAIN || k.roll(244) > 0.7 ? -1 : k.roll(244) < 0.3 ? 0 : 1;
    }

    private Wall wallAt(int y) {
        for (int i = 0; i < rows.size(); i++) if (y <= rows.get(i)[1]) return wall(i);
        return l.above;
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
                if (!arcade || i > 0) for (int j : Frame.posts(a.n, 3)) f.bracket(a, j, floor - 2, l.bracket);
                for (int x : new int[]{b.x0(), b.x1()}) for (int z = b.z0(); z < under.z0(); z++) k.set(x, floor - 1, z, Frame.log(l.post, Direction.Axis.Z));
            } else if (i == 0) sh.course(b, floor - 1);
            f.hollow(b, floor, beam);
            windows(i);
            if (terrace && i == boxes.size() - 1 && i > 0) {   // the top flats stand back, the stair hall does not
                List<Box> all = new ArrayList<>();
                all.add(hall(b));
                for (int[] a : flats) all.add(a[3] == 1 ? new Box(a[0], back(), b.x1(), b.z1()) : new Box(b.x0(), back(), a[0], b.z1()));
                for (Box q : all) { sh.storey(q, all, floor, beam - 1, wall(i), true); sh.course(q, beam); }
                for (int[] a : flats) {
                    Box t = a[3] == 1 ? new Box(a[0], b.z0(), b.x1(), back()) : new Box(b.x0(), b.z0(), a[0], back());
                    sh.flat(t, all, floor - 1, false);
                }
            } else {
                sh.storey(b, List.of(b), floor, beam - 1, wall(i), true);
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
        if (arcade) arcade();
        if (face == Front.LOGGIA) loggia();
        if (face == Front.ORIELS) for (int i = 0; i < rows.size() - (terrace && rows.size() > 1 || rows.size() > 2 ? 1 : 0); i++) for (int[] a : flats) oriel((a[1] + a[2]) / 2, i);
        if (oriels() >= 0) for (int[] a : flats) oriel((a[1] + a[2]) / 2, oriels());
    }

    private void post(int x, int y, int z) {
        BlockState s = k.at(x, y, z);
        if (Kit.full(s) || s.isAir() || s.getBlock() instanceof DoorBlock) return;
        Wall w = wallAt(y);
        k.set(x, y, z, w == Wall.STONE && l.above != w ? l.stone.at(x, y, z) : w == Wall.LIME || w == Wall.MUD || w == Wall.STONE ? l.infill.at(x, y, z) : w == Wall.LOGS ? l.board : l.post);
    }

    private Box hall(Box b) {
        if (flats.size() == 2) return new Box(flats.get(0)[0], b.z0(), flats.get(1)[0], b.z1());
        int[] a = flats.get(0);
        return a[3] == 1 ? new Box(b.x0(), b.z0(), a[0], b.z1()) : new Box(a[0], b.z0(), b.x1(), b.z1());
    }

    /** Piers along the edge of the square carry the upper floors over a covered walk that runs on to the houses beside. */
    private void arcade() {
        Face a = f.face(new Box(x0, z0 - 2, x1, z1), Direction.NORTH);
        boolean stone = l.below == Wall.STONE || l.flat;
        BlockState pier = stone ? l.p.dressed() : l.post, arch = stone ? step() : l.bracket;
        List<Integer> doors = new ArrayList<>(List.of(walk - x0)), at = new ArrayList<>();
        for (int[] q : flats) doors.add((q[3] == 1 ? q[1] + 1 : q[2] - 1) - x0);
        for (int i : Frame.posts(a.n, 3.6)) {
            if (i == 0 && joinL) continue;
            while (doors.contains(i) && i > 1) i--;
            if (!at.contains(i)) at.add(i);
        }
        for (int x = 0; x < a.n; x++) for (int o = -1; o <= 0; o++) k.set(a.px(x, o), -1, a.pz(x, o), k.h(x, 2, o) < 0.75 ? l.p.dressed() : l.p.rubble());
        for (int i : at) {
            for (int y = 0; y < GROUND; y++) a.set(i, y, 0, y == 0 ? l.p.dressed() : pier);
            for (int s = -1; s <= 1; s += 2) if (i + s >= 0 && i + s < a.n && !at.contains(i + s)) a.set(i + s, GROUND - 1, 0, stair(arch, s > 0 ? Direction.EAST : Direction.WEST, true));
        }
        for (int i = 3; i < a.n - 1; i += 6) k.set(a.px(i, -1), GROUND - 1, a.pz(i, -1), hanging(B("lantern")));
    }

    private BlockState step() { return l.p.dressedStairs(); }

    /** Wooden galleries before all flats, two rows deep, with a turned rail and braces under each deck. */
    private void loggia() {
        int g = z0 - 2;
        Face low = f.face(new Box(x0, z0, x1, z1), Direction.NORTH), a = f.face(new Box(x0, g, x1, z1), Direction.NORTH);
        int[] ps = Frame.posts(a.n, 3.6);
        for (int j : Frame.posts(a.n, 3)) f.bracket(low, j, GROUND - 1, l.bracket);
        for (int[] r : rows) {
            for (int x = x0; x <= x1; x++) for (int z = g; z < z0; z++) k.set(x, r[0] - 1, z, z == g ? Frame.log(l.post, Direction.Axis.X) : l.board);
            for (int x = x0; x <= x1; x++) for (int y = r[0]; y < r[1]; y++) if (Kit.isShutter(k.at(x, y, z0 - 1))) k.set(x, y, z0 - 1, Frame.AIR);
            for (int x = x0; x <= x1; x++) k.set(x, r[0], g, l.fence);
            for (int x : new int[]{x0, x1}) for (int y = r[0]; y < r[0] + (x == x0 && joinL || x == x1 && joinR ? 3 : 1); y++) k.set(x, y, z0 - 1, y == r[0] ? l.fence : l.board);
            for (int i : ps) for (int y = r[0]; y < r[1]; y++) a.set(i, y, 0, i == 0 || i == a.n - 1 ? l.post : l.fence);   // slender posts between the corners
            for (int i : ps) for (int s = -1; s <= 1; s += 2) if (i + s > 0 && i + s < a.n - 1 && !Frame.has(ps, i + s)) a.set(i + s, r[1] - 1, 0, stair(l.bracket, s > 0 ? Direction.EAST : Direction.WEST, true));
            for (int x = x0; x <= x1; x++) k.set(x, r[1], g, Frame.log(l.post, Direction.Axis.X));
            for (int x = x0 + 3; x < x1; x += 7) k.set(x, r[1] - 1, z0 - 1, hanging(B("lantern")));
        }
    }

    /** An oriel three wide before the bedchamber of a flat: glass in timber or stone, turned lattice in hot countries; a seat in it. */
    private void oriel(int c, int i) {
        int y0 = rows.get(i)[0], y1 = rows.get(i)[1], z0 = boxes.get(i).z0(), z = z0 - 1;
        boolean single = face != Front.ORIELS, top = i == rows.size() - 1 || single || rows.size() > 2 && i == rows.size() - 2;
        boolean screen = l.flat || l.t == Tradition.TROPICS, stone = l.above == Wall.LIME && !screen || l.above == Wall.STONE;
        for (int x = c - 1; x <= c + 1; x++) {
            if (i == 0 || single) k.set(x, y0 - 1, z, stair(stone ? step() : l.bracket, x < c ? Direction.EAST : x > c ? Direction.WEST : Direction.SOUTH, true));
            k.set(x, y0, z, stone ? l.infill.at(x, y0, z) : screen ? l.board : l.boards.at(x, y0, z));
            for (int y = y0 + 1; y < y1; y++) k.set(x, y, z, screen ? l.fence : l.pane);
            k.set(x, y1, z, stone ? l.p.dressed() : Frame.log(l.post, Direction.Axis.X));
            for (int y = y0 + 1; y < y1; y++) if (x != c && Kit.isShutter(k.at(x + x - c, y, z))) k.set(x + x - c, y, z, Frame.AIR);
        }
        for (int y = y0; y < y1; y++) {
            for (int s = -1; s <= 1; s += 2) k.set(c + s, y, z0, stone ? l.infill.at(c + s, y, z0) : l.post);
            k.set(c, y, z0, y == y0 ? stair(l.boardStair, Direction.NORTH, false) : Frame.AIR);
        }
        if (i == rows.size() - 1 - (terrace && rows.size() > 1 ? 1 : 0) && terrace) for (int x = c - 1; x <= c + 1; x++) k.set(x, y1 + 1, z, bottom(l.boardSlab));
        else if (top && i < rows.size() - 1) for (int x = c - 1; x <= c + 1; x++) k.put(x, y1 + 1, z, bottom(l.boardSlab));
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
            if (l.t == Tradition.DESERT && k.roll(189) < 0.5) windTower(hall(b), y + 1);
            return;
        }
        Box r = new Box(b.x0(), b.z0() - (face == Front.LOGGIA ? 2 : 0), b.x1(), b.z1() + (gallery ? 2 : 0));
        if (gabled) { gable(b, r, y + 1); return; }
        int ends = joinL || joinR ? Shell.GABLE : sh.ends();
        List<Frame.Roof> more = new ArrayList<>();
        List<int[]> dormers = new ArrayList<>();
        List<Shell.Part> parts = new ArrayList<>(List.of(new Shell.Part(r, true, ends, gallery ? 1 : l.eave, 1)));
        boolean cross = b.w() >= 11 && !l.turf && face != Front.LOGGIA && k.roll(242) < 0.6;
        if (cross) {   // a gable over the middle of a wide front
            int half = b.w() < 15 ? 3 : 4, c = (b.x0() + b.x1()) / 2;
            parts.add(new Shell.Part(new Box(c - half, b.z0(), c + half, b.z0() + half + 1), false, Shell.GABLE, 1, 1));
        }
        if (l.pitch == 2 && !l.turf && !cross && k.roll(184) < 0.75) {
            int n = b.w() < 12 ? 2 : 3;
            for (int i = 0; i < n; i++) dormers.add(new int[]{b.x0() + (int) Math.round((2 * i + 1) * (b.w() - 1) / (2.0 * n)), b.z0() + 1, y + 2});
            for (int[] q : dormers) more.add(sh.dormer(q[0], q[1], q[2]));
        }
        sh.cover(y + 1, true, more, parts.toArray(new Shell.Part[0]));
        sh.fireWall(b);
        for (int[] q : dormers) sh.dormerWindow(q[0], q[1], q[2]);
        if (gallery) f.upToRoof(f.face(b, Direction.SOUTH), y + 1, sh.gablePaint(), l.boardSlab);
        if (face == Front.LOGGIA) f.upToRoof(f.face(b, Direction.NORTH), y + 1, sh.gablePaint(), l.boardSlab);
        if (l.pitch == 2) sh.gableWindows(b, y + 1);
        sh.ceiling(b, y);
    }

    /** The roof turned with its gable to the street: plain with a hoist under the ridge, or a wall that climbs over it in steps. */
    private void gable(Box b, Box r, int y) {
        boolean stepped = (l.above == Wall.LIME || l.above == Wall.STONE || l.t == Tradition.INLAND) && face != Front.LOGGIA && k.roll(184) < 0.6;
        int eL = b.x0() == 0 ? 0 : 1, eR = b.x1() == k.w - 1 ? 0 : 1, verge = stepped || r.z0() == 0 ? 0 : 1;
        Frame.Roof q = new Frame.Roof(r.x0() - eL, r.z0() - verge, r.x1() + eR, Math.min(k.d - 1, r.z1() + 1), l.pitch == 1 ? y : y - 1, l.pitch, 0, Direction.WEST, Direction.EAST);
        f.roofs(l.tile, q);
        if (l.pitch == 1) f.soffit(q, l.tile.soffit(), r);
        Frame.Paint g = stepped ? l.above == Wall.STONE ? l.stone : l.infill : sh.gable != null ? sh.gable : sh.gablePaint();
        for (Direction d : Frame.SIDES) f.upToRoof(f.face(b, d), y, sh.party(d, b) ? l.party : g, l.above == Wall.STONE ? l.stoneSlab : l.boardSlab);
        if (r.z0() < b.z0()) f.upToRoof(f.face(r, Direction.NORTH), y, l.boards, l.boardSlab);
        Face a = f.face(r.z0() < b.z0() ? r : b, Direction.NORTH);
        int c = a.n / 2, ridge = k.roofUnderY(a.px(c, 0), a.pz(c, 0));
        for (int row = y + 1, half = c - 2; row + 1 < ridge && half > 0; row += 3, half -= l.pitch == 1 ? 5 : 2) for (int i = c - half / 2 * 2; i <= c + half; i += 2) if (i > 1 && i < a.n - 2 && row + 1 < k.roofUnderY(a.px(i, -1), a.pz(i, -1)) && Kit.full(a.at(i, row, 0)) && Kit.full(a.at(i, row + 1, 0))) a.set(i, row, 0, l.pane);
        if (stepped) for (int i = 0; i < a.n; i++) {
            int m = Math.min(i, a.n - 1 - i) / 2 * 2 + 1, col = Math.min(m, a.n / 2), t = Math.max(k.roofTopY(a.px(col, 0), a.pz(col, 0)), y);
            for (int j = y; j <= t + 1; j++) if (j > k.roofUnderY(a.px(i, 0), a.pz(i, 0)) || j == t + 1) a.paint(i, j, g);
            a.set(i, t + 2, 0, bottom(l.p.dressedSlab()));
        } else if (verge > 0 && ridge < 200) { a.set(c, ridge - 1, 1, Frame.log(l.post, Direction.Axis.Z)); if (a.free(c, ridge - 2, 1)) a.set(c, ridge - 2, 1, B("iron_chain")); }
        sh.ceiling(b, y - 1);
    }

    /** A tower that catches the wind for the rooms below: slits on four sides, beam ends sticking out. */
    private void windTower(Box h, int y) {
        int c = (h.x0() + h.x1()) / 2, z = h.z1() - 2;
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) for (int n = 0; n < 7; n++) {
            if (i == 0 && j == 0) { if (n < 2 || n == 6) k.set(c, y + n, z, l.infill.at(c, y + n, z)); continue; }
            boolean slit = n > 1 && n < 5 && (i == 0 || j == 0);
            k.set(c + i, y + n, z + j, slit ? l.fence : l.infill.at(c + i, y + n, z + j));
        }
        k.set(c, y + 7, z, bottom(l.infillSlab));
        for (int s = -1; s <= 1; s += 2) if (c + 2 * s >= 0 && c + 2 * s < k.w) k.put(c + 2 * s, y + 5, z, Frame.log(l.post, Direction.Axis.X));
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
        int left = flats.size() * n;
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
                if (face == Front.LOGGIA) {   // from the chamber out onto the gallery
                    Face w1 = f.face(b, Direction.NORTH);
                    int i1 = (a[3] == 1 ? a[1] : a[2]) - b.x0();
                    sh.clear(w1, i1, i1, floor, floor + 1);
                    f.door(w1, i1, floor, l.door, a[3] == 1);
                }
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
            // the flues of the flats below run in the wall behind the hearths above them, under one chimney
            boolean last = i == n - 1;
            in.most = 1;   // one fire keeps a flat warm among others: 1500 watts hold 20 to 24 degrees in the middle, 15 to 18 under the roof
            in.mild = i > 0 && !last;
            in.hearth(r, a[3] == 1 ? a[2] : a[1], Math.min(kitchen.z1() - 1, Math.max(p + 2, landing)), hw, last ? top() : beam, last);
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
            boolean glass = k.roll(188) < 0.4 && !l.flat;
            for (int i = from; i <= to; i++) {
                if (Math.abs(i - door) < 2) continue;
                if (glass) {   // a glazed shop front over a panelled sill
                    s.set(i, 0, 0, l.board);
                    for (int y = 1; y < 3; y++) s.set(i, y, 0, l.pane);
                    s.set(i, 3, 0, Frame.log(l.post, Direction.Axis.X));
                    continue;
                }
                s.set(i, 0, 0, l.board);
                s.set(i, 1, 0, B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM));
                s.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            }
            sh.sign(s, a[3] == 1 ? door - 1 : door + 1, 2);
        }
        if (l.t == Tradition.SAVANNA && l.flat) shaded();
        if (face == Front.BALCONIES) for (int i = 0; i < rows.size() - (terrace && rows.size() > 1 || rows.size() > 2 ? 1 : 0); i++) for (int[] a : flats) {   // narrow balconies with an iron rail
            int mid = (a[1] + a[2]) / 2, y = rows.get(i)[0], c = mid;
            for (int o = 0; o < 3; o++) {   // before the window nearest to the middle
                boolean m = !Kit.full(k.at(mid + o, y + 1, z0)), n = !Kit.full(k.at(mid - o, y + 1, z0));
                if (m || n) { c = Math.max(x0 + 1, Math.min(x1 - 1, m ? mid + o : mid - o)); break; }
            }
            for (int x = c - 1; x <= c + 1; x++) {
                k.set(x, y - 1, z0 - 1, Kit.top(l.p.dressedSlab()));
                k.set(x, y, z0 - 1, l.wealth > 0 ? B("iron_bars") : l.fence);
                if (Kit.isShutter(k.at(x, y, z0 - 1))) k.set(x, y, z0 - 1, l.fence);
            }
        }
    }

    /** Of a clay front in the hot plains: boards beside the windows against the sun, and mats on poles over the terrace of the top flats. */
    private void shaded() {
        int n = rows.size();
        BlockState leaf = Kit.shutter(B(l.frameWood + "_trapdoor"), Direction.NORTH);
        for (int i = 0; i < n - (n > 1 ? 1 : 0); i++) for (int x = x0 + 1; x < x1; x++) for (int y = rows.get(i)[0]; y < rows.get(i)[1]; y++) {
            if (!(k.at(x, y, z0).getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock)) continue;
            for (int s = -1; s <= 1; s += 2) if (Kit.full(k.at(x + s, y, z0)) && k.free(x + s, y, z0 - 1)) k.set(x + s, y, z0 - 1, leaf);
        }
        if (n < 2) return;
        int floor = rows.get(n - 1)[0];
        for (int[] a : flats) {
            int from = a[3] == 1 ? a[1] : x0, to = a[3] == 1 ? x1 : a[2];
            for (int x = from; x <= to; x++) for (int z = z0; z < back(); z++) if (k.free(x, floor + 3, z)) k.set(x, floor + 3, z, bottom(l.boardSlab));
            for (int x : new int[]{from, to}) for (int y = floor; y < floor + 3; y++) if (k.free(x, y, z0)) k.set(x, y, z0, l.fence);
        }
    }

    private void outside() {
        if (!arcade) new Life(sh).dress(new Box(x0, z0, x1, z1), walk, boxes.get(0), face == Front.LOGGIA || face == Front.ORIELS ? 999 : rows.get(0)[0] + 1, false);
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
