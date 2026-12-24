package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * The hall of a town on its square. The ground floor opens to the square in an arcade with stalls; behind it lie the entrance hall
 * with the ledger beside the door, the store with the town's scales and the lock-up. A wide stair leads to the council room, which
 * has the large windows and the balcony, and to the clerk; the larger size has an archive and a court room above that. In dry
 * countries the rooms lie before a shaded court and the stair climbs in it.
 *
 * <p>Offsets {@code o} count from the middle axis; {@link #x} lays them to one side or the other, so that the plan exists twice.
 */
final class TownHall {
    /** The five kinds: timber frame on arches; stone with a tower; plaster with a gallery under wide eaves; boards with a turret; clay round a court. */
    private enum Form { FRAME, TOWER, GALLERY, BOARDS, COURT }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Form form;
    private final boolean big;
    /** Row of the pillars: 0 where a covered walk runs along the whole side of a square. */
    private final int line;
    /** A tower out of the front wall instead of a turret on the ridge; it stands at the corner, not in the middle. */
    private final boolean spire, aside;
    /** Middle axis, side of the stair, half the inner width. */
    private final int c, s, half;
    /** Ceiling row of the ground floor, walking level of the first floor, its ceiling, and the plate under the roof. */
    private int ground, first, beam, plate;
    private Box b, up;
    private Wall wall;

    private TownHall(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.big = k.s.variant() > 0;
        this.c = k.w / 2;
        this.s = k.roll(200) < 0.5 ? 1 : -1;
        this.half = c - 2;
        double q = k.roll(202);
        this.form = switch (l.t) {
            case INLAND -> q < 0.62 ? Form.FRAME : Form.TOWER;
            case WET_HILLS -> q < 0.42 ? Form.TOWER : q < 0.78 ? Form.GALLERY : Form.FRAME;
            case HIGHLAND -> q < 0.62 ? Form.TOWER : Form.GALLERY;
            case COAST -> q < 0.5 ? Form.GALLERY : q < 0.78 ? Form.FRAME : Form.TOWER;
            case TROPICS -> Form.GALLERY;
            case BOREAL -> Form.BOARDS;
            case NORTH_COAST -> q < 0.6 ? Form.BOARDS : Form.TOWER;
            case STEPPE -> q < 0.55 ? Form.COURT : q < 0.8 ? Form.GALLERY : Form.TOWER;
            case SAVANNA, DESERT -> Form.COURT;
        };
        this.line = k.s.arcade() && form != Form.COURT ? 0 : 2;
        this.spire = form == Form.TOWER || form == Form.FRAME && k.roll(203) < 0.3;
        this.aside = spire && k.roll(204) < 0.45;
    }

    static void draw(BuildingSite site, BuildingCanvas canvas) {
        TownHall h = new TownHall(new Kit(site, canvas));
        if (h.form == Form.COURT) h.court(); else h.block();
        h.k.flush();
    }

    private int x(int o) { return c + s * o; }

    /** Towards growing offsets. */
    private Direction on() { return s > 0 ? Direction.EAST : Direction.WEST; }

    private Box box(int o0, int z0, int o1, int z1) { return new Box(Math.min(x(o0), x(o1)), z0, Math.max(x(o0), x(o1)), z1); }

    // ================================================================================================= the block with its arcade

    private void block() {
        int w = k.w, d = k.d, deep = big ? 4 : 3, wz = 2 + deep + 1;
        ground = big ? 5 : 4;
        first = ground + 1;
        beam = first + (big ? 5 : 4);
        plate = big ? beam + 4 : beam;
        b = new Box(1, form == Form.FRAME ? line + 1 : line, w - 2, d - 2);   // timber floors jut out over the arcade
        up = form == Form.GALLERY ? new Box(1, line + 2, w - 2, d - 2) : form == Form.FRAME ? new Box(1, line, w - 2, d - 2) : b;
        wall = switch (form) { case FRAME -> l.above == Wall.BRICK ? Wall.BRICK : Wall.PLASTER; case GALLERY -> l.t == Tradition.TROPICS ? l.above : Wall.PLASTER; case BOARDS -> Wall.BOARDS; default -> l.t == Tradition.HIGHLAND || l.t == Tradition.WET_HILLS || l.p.stone().equals("sandstone") ? Wall.STONE : l.t == Tradition.STEPPE || l.t == Tradition.COAST ? Wall.LIME : Wall.BRICK; };
        Box room = new Box(1, wz, w - 2, d - 2);
        k.stage(1);
        f.floor(new Box(1, line, w - 2, d - 2), -1, f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 18));
        f.hollow(b, 0, plate);
        // ---- ground floor
        sh.storey(room, List.of(room), 0, ground - 1, Wall.STONE, false);
        arcade(wz);
        Face front = f.face(room, Direction.NORTH);
        int m = front.n / 2;
        for (int o : big ? new int[]{3, 4, 7, 8} : new int[]{4, 5}) for (int q = -1; q <= 1; q += 2) for (int y = 1; y < 3; y++) front.set(m + q * o, y, 0, l.pane);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) { Face a = f.face(room, q); for (int i = 2; i < a.n - 2; i += 3) a.set(i, 2, 0, l.bars); }
        front.set(m, 2, 0, l.p.dressed());
        f.door(front, m, 0, l.door, false);
        // ---- first floor
        k.stage(2);
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = line; z < b.z1(); z++) k.set(x, ground, z, l.floorUp.at(x, ground, z));
        for (Direction q : Frame.SIDES) if (q != Direction.NORTH) sh.course(f.face(up, q), ground);
        if (form == Form.FRAME) {
            sh.course(f.face(up, Direction.NORTH), ground);
            Face a = f.face(b, Direction.NORTH);
            for (int i : pillars()) f.bracket(a, i, ground - 1, l.bracket);
        }
        storey(up, first, beam - 1, true);
        sh.course(up, beam);
        if (form == Form.GALLERY) gallery();
        balcony();
        Box roofed = form == Form.GALLERY ? b : up;
        if (big) {
            for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = roofed.z0(); z < b.z1(); z++) k.set(x, beam, z, l.floorUp.at(x, beam, z));
            sh.course(roofed, beam);
            storey(roofed, beam + 1, plate - 1, false);
            sh.course(roofed, plate);
        }
        // ---- roof
        k.stage(3);
        int ends = form == Form.GALLERY || form == Form.TOWER && k.roll(205) < 0.6 ? Shell.HIP : form == Form.FRAME && k.roll(201) < 0.5 ? Shell.HALF : Shell.GABLE;
        sh.gable = form == Form.BOARDS ? l.boards : form == Form.TOWER ? wall == Wall.STONE ? l.stone : l.infill : form == Form.FRAME && l.gableBoards ? l.boards : l.infill;
        int mid = (roofed.z0() + roofed.z1()) / 2;
        boolean cross = form == Form.FRAME && !spire || form == Form.BOARDS && big;
        Shell.Part main = new Shell.Part(roofed, true, ends, form == Form.GALLERY ? 2 : 1, 1);
        if (cross) sh.cover(plate + 1, true, main, new Shell.Part(new Box(c - 3, roofed.z0(), c + 3, mid), false, Shell.GABLE, 1, 1)); else sh.cover(plate + 1, true, main);
        if (form == Form.GALLERY && !big) for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < up.z0(); z++) k.set(x, plate, z, l.board);
        sh.ceiling(form == Form.GALLERY && !big ? up : roofed, plate);
        if (l.pitch == 2) sh.gableWindows(roofed, plate + 1);
        if (cross) { k.set(c, plate + 2, roofed.z0(), l.pane); }
        if (spire) belfry(aside ? x(half - 1) : c, roofed.z0() + 2, 5, true, plate + (big ? 8 : 7) + (int) (3 * k.roll(206))); else belfry(c, mid, big ? 5 : 3, false, 0);
        // ---- rooms
        k.stage(4);
        int sw = big ? 3 : 2, sz = b.z1() - sw, start = big ? -1 : 0;
        flight(start, sz, sw, 0, ground);
        if (big) flight(start, sz, sw, first, beam);
        rail(start, sz - 1, first, first);
        if (big) rail(start, sz - 1, beam + 1, beam + 1);
        if (!big) for (int z = sz; z < sz + sw; z++) k.set(x(start), first, z, l.fence);
        else for (int z = sz; z < sz + sw; z++) k.set(x(start - 1), beam + 1, z, l.fence);
        ground(wz, start);
        upstairs(sz, start);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        stalls(wz);
        for (int i : big ? new int[]{-8, -4, 0, 4, 8} : new int[]{-5, 0, 5}) k.set(c + i, ground - 1, (line + 2 + deep) / 2, hanging(B("lantern")));
        flags();
    }

    /** Columns of the pillars along the front (cells of the face). */
    private int[] pillars() { return big ? new int[]{0, 4, 8, 12, 16, 20} : new int[]{0, 5, 9, 14}; }

    /** Round arches on pillars of squared stone, in the north posts with timber heads; the ends of the arcade are open too. */
    private void arcade(int wz) {
        Face a = f.face(b, Direction.NORTH);
        int[] ps = pillars();
        boolean timber = form == Form.BOARDS;
        for (int i = 0; i < a.n; i++) for (int y = 0; y <= ground; y++) {
            boolean pillar = Frame.has(ps, i);
            if (y == ground) { if (timber) a.set(i, y, 0, Frame.log(l.post, Direction.Axis.X)); else a.paint(i, y, l.quoin); }
            else if (!pillar) a.set(i, y, 0, Frame.AIR);
            else if (timber) a.set(i, y, 0, y == 0 ? l.p.dressed() : l.post);
            else a.paint(i, y, l.quoin);
        }
        BlockState arch = timber ? l.bracket : l.p.dressedStairs();
        for (int j = 0; j + 1 < ps.length; j++) {
            a.set(ps[j] + 1, ground - 1, 0, stair(arch, Direction.WEST, true));
            a.set(ps[j + 1] - 1, ground - 1, 0, stair(arch, Direction.EAST, true));
        }
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face e = f.face(new Box(b.x0(), b.z0(), b.x1(), wz), q);
            for (int i = 1; i < e.n - 1; i++) for (int y = 0; y <= ground; y++) {
                if (y == ground) { if (timber) e.set(i, y, 0, Frame.log(l.post, Direction.Axis.X)); else e.paint(i, y, l.quoin); }
                else e.set(i, y, 0, y == ground - 1 && (i == 1 || i == e.n - 2) ? stair(arch, i == 1 ? Direction.WEST : Direction.EAST, true) : Frame.AIR);
            }
        }
    }

    /** One of the upper floors: a row of large windows between the posts on the front, the habit of the country on the other sides. */
    private void storey(Box q, int y0, int y1, boolean hall) {
        for (Direction e : Frame.SIDES) {
            Face a = f.face(q, e);
            boolean[] out = new boolean[a.n], win;
            java.util.Arrays.fill(out, true);
            if (e == Direction.NORTH) {
                win = new boolean[a.n];
                int[] ps = pillars();
                for (int j = 0; j + 1 < ps.length; j++) for (int i = ps[j] + 1; i < ps[j + 1]; i++)
                    win[i] = hall ? ps[j + 1] - ps[j] < 5 || i > ps[j] + 1 && i < ps[j + 1] - 1 : 2 * i == ps[j] + ps[j + 1] || ps[j + 1] - ps[j] == 5 && (i - ps[j] == 2 || i - ps[j] == 3);
            } else win = sh.windows(a.n, e, out, wall, true);
            sh.side(a, y0, y1, wall, win, out, false);
            if (y1 - y0 >= 4) for (int i = 0; i < a.n; i++) if (win[i]) a.set(i, y0 + 3, 0, l.pane);
            if (e == Direction.NORTH) for (int i = 0; i < a.n; i++) for (int y = y0; y <= y1; y++) if (Kit.isShutter(a.at(i, y, 1))) a.set(i, y, 1, Frame.AIR);
            if (e == Direction.NORTH) for (int i : pillars()) for (int y = y0; y <= y1; y++) if (wall != Wall.STONE) a.set(i, y, 0, l.post); else a.paint(i, y, l.quoin);
        }
    }

    /** Open gallery of turned posts over the arcade, under the wide eaves or the floor above. */
    private void gallery() {
        Face a = f.face(b, Direction.NORTH);
        for (int i = 0; i < a.n; i++) {
            boolean post = Frame.has(pillars(), i);
            a.set(i, ground, 0, Frame.log(l.post, Direction.Axis.X));
            a.set(i, first, 0, post ? l.post : l.fence);
            for (int y = first + 1; y < beam; y++) a.set(i, y, 0, post ? l.post : Frame.AIR);
            a.set(i, beam, 0, Frame.log(l.post, Direction.Axis.X));
        }
        int[] ps = pillars();
        for (int j = 0; j + 1 < ps.length; j++) {
            a.set(ps[j] + 1, beam - 1, 0, stair(l.bracket, Direction.WEST, true));
            a.set(ps[j + 1] - 1, beam - 1, 0, stair(l.bracket, Direction.EAST, true));
        }
        int z = line + 1;
        for (int x : new int[]{b.x0(), b.x1()}) {
            k.set(x, ground, z, Frame.log(l.post, Direction.Axis.Z));
            k.set(x, first, z, l.fence);
            for (int y = first + 1; y < beam; y++) k.set(x, y, z, Frame.AIR);
            k.set(x, beam, z, Frame.log(l.post, Direction.Axis.Z));
        }
        for (int x = b.x0() + 1; x < b.x1(); x++) { k.set(x, ground, z, l.floorUp.at(x, ground, z)); if (!big) k.set(x, beam, z, l.board); }
        for (int o = -1; o <= 1; o += 2) k.set(c + o * (big ? 6 : 4), beam - 1, z, hanging(B("lantern")));
    }

    /** The place where decisions are read out: a door in the middle of the front and a balcony before it. */
    private void balcony() {
        Face a = f.face(up, Direction.NORTH);
        int m = a.n / 2, z = up.z0() - 1;
        if (z < 1 && form != Form.GALLERY) {   // no room before the wall: three tall windows
            for (int i = m - 1; i <= m + 1; i++) for (int y = first; y < first + 3; y++) a.set(i, y, 0, l.pane);
            return;
        }
        a.set(m, first + 2, 0, wall == Wall.STONE ? l.p.dressed() : Frame.log(l.post, Direction.Axis.X));
        if (beam - first > 4) a.set(m, first + 3, 0, l.pane);
        f.door(a, m, first, l.door, false);
        if (form == Form.GALLERY) return;
        BlockState slab = wall == Wall.STONE ? l.p.dressedSlab() : l.boardSlab;
        for (int x = c - 2; x <= c + 2; x++) {
            for (int zz = z - 1; zz <= z; zz++) k.set(x, ground, zz, top(slab));
            k.set(x, first, z, Math.abs(x - c) == 2 ? l.fence : Frame.AIR);
            k.set(x, first, z - 1, l.fence);
        }
        for (int o : new int[]{-2, 2}) if (k.free(c + o, ground - 1, z)) k.set(c + o, ground - 1, z, stair(wall == Wall.STONE ? l.p.dressedStairs() : l.bracket, Direction.SOUTH, true));
    }

    private void flags() {
        Face a = f.face(up, Direction.NORTH);
        int m = a.n / 2;
        for (int i : pillars()) if (Math.abs(i - m) > 1 && (big || Math.abs(i - m) == 2)) {
            int y = first + 2;
            if (a.plot(i, 1) && k.free(a.px(i, 1), y, a.pz(i, 1)) && Kit.full(a.at(i, y, 0))) a.set(i, y, 1, facing(B(l.cloth + "_wall_banner"), Direction.NORTH));
        }
    }

    // ================================================================================================= tower and turret

    /** Roof and dome of a rich town's tower are of copper gone green, else of the tiles of the house. */
    private Frame.Cover cap() {
        if (l.wealth < 2 || l.flat) return l.tile;
        return new Frame.Cover(Frame.plain(B("oxidized_cut_copper_slab")), Frame.plain(B("oxidized_cut_copper_stairs")), Frame.plain(B("oxidized_cut_copper")), l.tile.soffit());
    }

    /**
     * A bell turret on the ridge ({@code n} = 3 or 5 wide) or a tower that rises out of the front wall. {@code bell}: floor row of the bell,
     * 0 for a turret, which stands as high as the roof asks.
     */
    private void belfry(int cx, int cz, int n, boolean sheer, int bell) {
        int r = n / 2, open = n == 5 ? 3 : 2;
        int[][] from = new int[n][n];
        int high = 0;
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
            int t = l.flat ? plate + 1 : k.roofTopY(cx + i - r, cz + j - r);
            from[i][j] = sheer && j == 0 || t < plate || t > 90 ? plate + 1 : t - 1;
            high = Math.max(high, from[i][j]);
        }
        if (bell == 0) bell = high + (n == 5 ? 5 : 2); else bell = Math.max(bell, high + 4);
        if (n == 5) bell += 1;   // the dial over the gable of the front
        if (sheer) for (int x = cx - r; x <= cx + r; x++) for (int y = plate; y < plate + 4; y++) if (cz - r > 0) k.set(x, y, cz - r - 1, Frame.AIR);
        boolean stone = wall == Wall.STONE && form == Form.TOWER, clay = form == Form.COURT || form == Form.TOWER && !stone;
        Paint skin = stone ? l.stone : clay ? l.infill : form == Form.BOARDS ? l.boards : n == 5 && form == Form.FRAME ? l.infill : l.boards;
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
            int x = cx + i - r, z = cz + j - r;
            boolean edge = i == 0 || j == 0 || i == n - 1 || j == n - 1, corner = (i == 0 || i == n - 1) && (j == 0 || j == n - 1);
            for (int y = from[i][j]; y < bell; y++) k.set(x, y, z, !edge ? y == bell - 1 ? bottom(l.boardSlab) : Frame.AIR : corner ? stone || clay ? (stone ? l.quoin : l.infill).at(x, y, z) : l.post : skin.at(x, y, z));
            for (int y = bell; y < bell + open; y++) k.set(x, y, z, corner ? stone || clay ? (stone ? l.quoin : l.infill).at(x, y, z) : l.post : edge && y == bell ? l.fence : Frame.AIR);
            k.set(x, bell + open, z, edge ? stone || clay ? (stone ? l.quoin : l.infill).at(x, bell + open, z) : Frame.log(l.post, i == 0 || i == n - 1 ? Direction.Axis.Z : Direction.Axis.X) : i == r && j == r ? l.board : bottom(l.boardSlab));
        }
        if (n == 5) for (Direction q : Frame.SIDES) {
            Face a = f.face(new Box(cx - r, cz - r, cx + r, cz + r), q);
            a.set(1, bell + open - 1, 0, stair(stone ? l.p.dressedStairs() : l.bracket, Direction.WEST, true));
            a.set(3, bell + open - 1, 0, stair(stone ? l.p.dressedStairs() : l.bracket, Direction.EAST, true));
            if (l.wealth == 0) continue;   // the dial
            boolean seen = true;
            for (int i = 1; i < 4; i++) { int t = k.roofTopY(a.px(i, 1), a.pz(i, 1)); seen &= Kit.full(a.at(i, bell - 4, 0)) && k.free(a.px(i, 1), bell - 4, a.pz(i, 1)) && (t < bell - 4 || t > 90); }
            if (!seen) continue;
            for (int i = 1; i < 4; i++) for (int y = bell - 4; y < bell - 1; y++) a.set(i, y, 0, B("polished_blackstone"));   // dark, in a light frame, with hands of copper: that is still a clock from the far side of the square
            for (int i = 0; i < 5; i++) for (int y = bell - 5; y < bell; y += i % 4 == 0 ? 1 : 4) if (Kit.full(a.at(i, y, 0))) a.set(i, y, 0, B("smooth_quartz"));
            // two hands, the hour the same on every side: one up or down, one to the left or right
            boolean up = k.roll(205) < 0.6, right = k.roll(206) < 0.5;
            a.set(2, bell - 3, 1, facing(B("birch_button"), Direction.NORTH).trySetValue(BlockStateProperties.ATTACH_FACE, AttachFace.WALL));
            a.set(2, up ? bell - 2 : bell - 4, 1, hand(up ? 1 : -1, 0));
            a.set(right ? 3 : 1, bell - 3, 1, hand(0, right ? 1 : -1));
        }
        k.set(cx, bell - 2, cz, hanging(B("lantern")));
        k.set(cx, bell + open - 1, cz, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
        int t = bell + open + 1;
        if (l.flat) {
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
                boolean corner = (i == 0 || i == n - 1) && (j == 0 || j == n - 1);
                k.set(cx + i - r, t, cz + j - r, corner ? l.infill.at(cx + i - r, t, cz + j - r) : bottom(l.infillSlab));
            }
            return;
        }
        if (form == Form.BOARDS) f.cone(cx, cz, r + 1.4, t, 2.6, cap());
        else f.roofs(cap(), new Frame.Roof(cx - r - 1, cz - r - 1, cx + r + 1, cz + r + 1, t, 2, 0, Frame.SIDES));
        k.set(cx, k.roofTopY(cx, cz) + 1, cz, B("lightning_rod"));
    }

    // ================================================================================================= stair

    /** A stair {@code wide} cells wide from offset {@code start} away from the axis, up to the floor above row {@code ceiling}. */
    /** A hand of the clock, from the middle up (1) or down (-1), or along the face: a rod of copper, its thick end outwards. */
    private static BlockState hand(int up, int along) {
        return B("waxed_lightning_rod").trySetValue(BlockStateProperties.FACING, up > 0 ? Direction.UP : up < 0 ? Direction.DOWN : along > 0 ? Direction.WEST : Direction.EAST);
    }

    private void flight(int start, int z, int wide, int y, int ceiling) {
        for (int i = 0; i < wide; i++) f.flight(x(start), y, z + i, on().getOpposite(), ceiling + 1 - y, l.boardStair, y == 0 ? l.board : null);
    }

    /** A rail along the open side of the stair well. */
    private void rail(int start, int z, int y, int floor) { for (int j = 1; j <= floor - (big && y > first ? first : 0) - 1 && j < (big ? 6 : 5); j++) k.set(x(start - j), y, z, l.fence); }

    // ================================================================================================= rooms

    private void ground(int wz, int start) {
        int p = 3, z0 = wz + 1, z1 = b.z1() - 1, bars = big ? 12 : 10;
        partition(p, z0, z1, z0 + 1, 0, ground);
        Box side = box(p + 1, z0, half, z1);
        for (int x = side.x0(); x <= side.x1(); x++) for (int y = 0; y < ground; y++) k.set(x, y, bars, y < 3 ? B("iron_bars") : l.board);
        f.door(f.new Face(x(p + 1 + (half - p - 1) / 2), bars, 1, Direction.SOUTH), 0, 0, l.door, false);
        for (int y = 2; y < 3; y++) k.set(x(p + 1 + (half - p - 1) / 2), y, bars, B("iron_bars"));
        // ---- the hall: the ledger on its desk beside the door, the clerk's bench, chests along the wall
        Room hall = in.room(box(-half, z0, p - 1, z1), 0, ground, new int[]{x(start + 1), z1}, new int[]{x(start + 1), z1 - 1}, new int[]{c, z0}, new int[]{c, z0 + 1}, new int[]{x(-1), z0 + 1});
        ledger(hall, z0 + 1);
        if (big) {   // where taxes are paid: a counter, the chests behind it; posts under the beam of the council room, a bench for those who wait
            for (int z = z0; z < z0 + 3; z++) if (hall.put(x(-6), z, top(l.boardSlab)) && z == z0 + 1) hall.on(x(-6), z, B("candle").trySetValue(BlockStateProperties.CANDLES, 2).trySetValue(BlockStateProperties.LIT, true));
            hall.put(x(-half), z0, B("chest"));
            hall.put(x(-half), z0 + 1, B("bookshelf"));
            hall.on(x(-half), z0 + 1, B("bookshelf"));
            hall.put(x(-half + 1), z0, stair(l.boardStair, Direction.NORTH, false));
            hall.keep(x(-half + 1), z0 + 1);
            for (int o : new int[]{-5, 0}) if (hall.put(x(o), z0 + 4, l.post)) for (int y = 1; y < ground; y++) k.set(x(o), y, z0 + 4, l.post);
            for (int o = -4; o < -2; o++) hall.put(x(o), z0, stair(l.boardStair, Direction.NORTH, false));
        }
        hall.anywhere(B("chest"));
        for (int i = 0; i < (big ? 3 : 1); i++) { hall.anywhere(B("bookshelf")); hall.anywhere(stair(l.boardStair, Direction.NORTH, false)); }
        hall.anywhere(k.flowerPot());
        in.lamps(hall);
        if (big) hangings(hall);
        // ---- the scales and the store
        Room store = in.room(new Box(side.x0(), z0, side.x1(), bars - 1), 0, ground);
        scales(store);
        for (int i = 0; i < (big ? 4 : 1); i++) store.anywhere(i == 2 ? B("hay_block") : Inside.barrel());
        in.lamps(store);
        // ---- the lock-up
        Room cell = in.room(new Box(side.x0(), bars + 1, side.x1(), z1), 0, ground);
        cell.anywhere(B("hay_block"));
        cell.anywhere(B("cauldron"));
        in.lamps(cell);
    }

    private void partition(int o, int z0, int z1, int doorZ, int y0, int y1) {
        for (int z = z0; z <= z1; z++) for (int y = y0; y < y1; y++) k.set(x(o), y, z, in.boarding(x(o), y, z));
        f.door(f.new Face(x(o), doorZ, 1, on()), 0, y0, l.door, false);
    }

    /** The town's book on its desk, the first thing beside the door. */
    private void ledger(Room r, int z) {
        int px = x(-2);
        k.job(px, 0, z, facing(B("lectern"), on()), "librarian", px, z + 1);
        r.take(px, z);
        r.keep(px, z + 1);
        r.keep(x(-1), z);
        k.mark(BuildingCatalogue.PLACE_LEDGER, px, 0, z);
    }

    /** A beam on a post with a pan on each side. */
    private void scales(Room r) {
        int cx = x(4 + (half - 4) / 2), z = r.z0 + (r.nz > 3 ? 1 : 0);
        if (!r.fits(cx, z)) return;
        r.put(cx, z, l.fence);
        for (int y = 1; y < 3; y++) k.set(cx, y, z, y == 2 ? Frame.log(l.post, Direction.Axis.X) : l.fence);
        for (int i = -1; i <= 1; i += 2) {
            if (!r.has(cx + i, z)) continue;
            k.set(cx + i, 2, z, Frame.log(l.post, Direction.Axis.X));
            k.set(cx + i, 1, z, B("hopper"));   // the pan
            r.take(cx + i, z);
        }
    }

    private void upstairs(int sz, int start) {
        int p = 2, back = big ? 11 : 8, z1 = b.z1() - 1;
        // ---- the clerk behind the council room
        partition(p, back, z1, back + 1, first, beam);
        for (int o = p; o <= half; o++) for (int y = first; y < beam; y++) k.set(x(o), y, back, in.boarding(x(o), y, back));
        Room clerk = in.room(box(p + 1, back + 1, half, z1), first, beam);
        clerk(clerk);
        Room hall = in.room(new Box(up.x0() + 1, up.z0() + 1, up.x1() - 1, sz - 2), first, beam, new int[]{x(-half), sz - 2}, new int[]{x(p - 1), back + 1}, new int[]{x(p - 1), back}, new int[]{c, up.z0() + 1});
        council(hall, up.z0() + 1, back - 1, true);
        k.set(x(-half), beam - 1, sz, hanging(B("lantern")));
        if (!big) return;
        // ---- above: the archive and the court room
        int y0 = beam + 1;
        Box roofed = form == Form.GALLERY ? b : up;
        partition(p, back, z1, back + 1, y0, plate);
        for (int o = -half; o <= half; o++) for (int y = y0; y < plate; y++) k.set(x(o), y, back, in.boarding(x(o), y, back));
        for (int z = roofed.z0() + 1; z < back; z++) for (int y = y0; y < plate; y++) k.set(x(-2), y, z, in.boarding(x(-2), y, z));
        for (int o : new int[]{-5, 0}) f.door(f.new Face(x(o), back, 1, Direction.SOUTH), 0, y0, l.door, false);
        Room files = in.room(box(-half, roofed.z0() + 1, -3, back - 1), y0, plate), court = in.room(box(-1, roofed.z0() + 1, half, back - 1), y0, plate), room = in.room(box(p + 1, back + 1, half, z1), y0, plate);
        for (int x = files.x0 + 1; x < files.x0 + files.nx - 1; x += 2) for (int z = files.z0 + 1; z < files.z0 + files.nz - 2; z++) if (files.put(x, z, B("bookshelf"))) files.on(x, z, B(k.chance(0.3) ? "chiseled_bookshelf" : "bookshelf"));
        files.anywhere(B("chest"));
        files.anywhere(Inside.barrel());
        in.lamps(files);
        council(court, court.z0, court.z0 + court.nz - 1, false);
        in.stores(room);
        k.set(x(-half), plate - 1, sz, hanging(B("lantern")));
        k.set(x(0), plate - 1, sz, hanging(B("lantern")));
    }

    private void clerk(Room r) {
        int[] a = r.wallSpot(Direction.SOUTH);
        if (a != null) r.job(a[0], a[1], B("cartography_table"), "cartographer");
        for (int i = 0; i < (big ? 4 : 2); i++) r.anywhere(B(i % 2 == 0 ? "bookshelf" : "chest"));
        r.anywhere(stair(l.boardStair, Direction.NORTH, false));
        in.lamps(r);
    }

    /** The long table with seats on both sides and the chair of the head at its end; banners, a fire, plants. */
    private void council(Room r, int z0, int z1, boolean fire) {
        int z = (z0 + z1 + 1) / 2, x0 = r.x0 + (r.nx > 9 ? 3 : 2), x1 = r.x0 + r.nx - (r.nx > 9 ? 4 : 3);
        if (fire && l.smoke) in.hearth(r, x(half), z, on(), plate);
        else if (fire) r.keep(x(half - 1), z);
        for (int x = x0; x <= x1; x++) {
            if (r.put(x, z, l.fence)) r.on(x, z, x == (x0 + x1) / 2 ? B("candle").trySetValue(BlockStateProperties.CANDLES, 3).trySetValue(BlockStateProperties.LIT, true) : B(l.cloth + "_carpet"));
            if (z - 1 > r.z0) r.put(x, z - 1, stair(l.boardStair, Direction.NORTH, false));
            r.put(x, z + 1, stair(l.boardStair, Direction.SOUTH, false));
        }
        int head = s > 0 ? x0 - 1 : x1 + 1;
        r.put(head, z, stair(l.boardStair, on().getOpposite(), false));
        for (int i = 0; i < 2; i++) r.anywhere(k.flowerPot());
        r.anywhere(B("bookshelf"));
        in.lamps(r);
        hangings(r);
    }

    /** Cloth between the windows of the long walls. */
    private void hangings(Room r) {
        for (int x = r.x0, n = 0; x < r.x0 + r.nx && n < 3; x++) {
            for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
                int zz = q == Direction.NORTH ? r.z0 : r.z0 + r.nz - 1, wz = zz + q.getStepZ();
                if ((x - r.x0) % 4 != 1 || !k.free(x, r.y + 2, zz) || !k.free(x, r.y + 1, zz) || !Kit.full(k.at(x, r.y + 2, wz)) || !Kit.full(k.at(x, r.y + 1, wz))) continue;
                k.set(x, r.y + 2, zz, facing(B(l.cloth + "_wall_banner"), q.getOpposite()));
                n++;
            }
        }
    }

    // ================================================================================================= stalls, notices

    /** Traders have their fixed places under the arcade; beside the door hangs the board with the notices. */
    private void stalls(int wz) {
        k.stage(20);
        int z = wz - 1;
        for (int q = -1; q <= 1; q += 2) for (int o = big ? 6 : 4; o <= (big ? 9 : 6); o++) {
            double u = k.rnd();
            BlockState g = u < 0.3 ? Inside.barrel() : u < 0.45 ? B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6) : u < 0.6 ? B("hay_block") : l.board;
            k.set(c + q * o, 0, z, g);
            if (g == l.board) k.set(c + q * o, 1, z, u < 0.8 ? B((k.chance(0.5) ? l.cloth : "white") + "_carpet")
                    : k.chance(0.5) ? B("cake") : B("candle").trySetValue(BlockStateProperties.CANDLES, 3));   // no pots of flowers: these stand where the street goes in
        }
        notices(wz, 2);
    }

    /** Sheets of pale wood on a dark board under a little roof. */
    private void notices(int wz, int o) {
        for (int i = o; i < o + 2; i++) for (int y = 1; y < 3; y++) k.set(x(i), y, wz, B("dark_oak_planks"));
        k.set(x(o), 1, wz - 1, facing(B("pale_oak_wall_sign"), Direction.NORTH));
        k.set(x(o), 2, wz - 1, facing(B("birch_wall_sign"), Direction.NORTH));
        k.set(x(o + 1), 2, wz - 1, facing(B("pale_oak_wall_sign"), Direction.NORTH));
        for (int i = o; i < o + 2; i++) if (k.free(x(i), 3, wz - 1)) k.set(x(i), 3, wz - 1, bottom(l.boardSlab));
    }

    // ================================================================================================= clay round a court

    /** Rooms on the square, the council above them, behind it a walled court with a pergola and the stair. */
    private void court() {
        int w = k.w, d = k.d, za = big ? 9 : 8, hall = big ? 3 : 2;
        ground = big ? 5 : 4;
        first = ground + 1;
        beam = plate = first + (big ? 5 : 4);
        b = up = new Box(1, 2, w - 2, za);
        wall = l.above;
        k.stage(1);
        f.floor(new Box(1, 2, w - 2, d - 2), -1, f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 18));
        f.floor(b, -1, l.floor);
        f.hollow(b, 0, plate);
        sh.storey(b, List.of(b), 0, ground - 1, l.below == Wall.STONE ? Wall.STONE : l.single, false);
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); if (q == Direction.NORTH) for (int i = 2; i < a.n / 2 - 2; i += 3) { a.set(i, 2, 0, l.bars); a.set(a.n - 1 - i, 2, 0, l.bars); } else if (q != Direction.SOUTH) for (int i = 2; i < a.n - 2; i += 3) a.set(i, 2, 0, l.bars); }
        sh.course(b, ground);
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) k.set(x, ground, z, l.floorUp.at(x, ground, z));
        k.stage(2);
        storeyOfCourt();
        // ---- the raised middle of the front with its deep doorway
        Face a = f.face(b, Direction.NORTH);
        int m = a.n / 2;
        BlockState mould = B(Look.name(l.infillSlab).replace("_slab", "_stairs"));
        for (int i = m - 2; i <= m + 2; i++) for (int y = 0; y < ground; y++) if (Math.abs(i - m) == 2 || y >= 3) a.paint(i, y, l.infill);
        for (int o = -1; o <= 1; o += 2) for (int y = 0; y < 3; y++) a.set(m + o, y, 0, y == 0 ? l.p.dressed() : l.pane);
        a.set(m, 2, 0, l.infill.at(c, 2, 2));
        f.door(a, m, 0, l.door, false);
        boolean gate = l.flat && k.roll(207) < 0.5;
        if (k.roll(208) < 0.7) {   // the ground floor in flat niches between piers, a ledge over them
            for (int i = 0; i < m - 3; i++) for (int j : new int[]{i, a.n - 1 - i}) {
                boolean pier = i % 3 == 0;
                for (int y = 0; y < ground - 1 && pier; y++) a.set(j, y, 1, y == 0 ? l.p.dressed() : l.infill.at(a.px(j, 1), y, 1));
                a.set(j, ground - 1, 1, pier ? l.infill.at(a.px(j, 1), ground - 1, 1) : stair(mould, i % 3 == 1 == j < m ? Direction.WEST : Direction.EAST, true));
                a.set(j, ground, 1, bottom(l.infillSlab));
            }
        }
        k.stage(3);
        if (l.flat) {
            sh.flat(b, List.of(), plate, false);
            for (int i = m - 3; i <= m + 3; i++) { a.paint(i, plate + 2, l.infill); a.set(i, plate + 3, 0, Math.abs(i - m) == 3 || Math.abs(i - m) == 1 ? l.infill.at(a.px(i, 0), 9, 2) : bottom(l.infillSlab)); }
            belfry(x(half - 1), b.z1() - 2, big ? 5 : 3, false, big ? 20 : 0);   // over all roofs of the town
        } else {
            sh.cover(plate + 1, true, new Shell.Part(b, true, Shell.HIP, 1, 1));
            sh.ceiling(b, plate);
            belfry(c, (b.z0() + b.z1()) / 2, 3, false, 0);
        }
        // ---- the balcony
        if (gate) portal(a, m, mould); else {
        a.set(m, first + 2, 0, l.infill.at(c, first + 2, 2));
        f.door(a, m, first, l.door, false);
        for (int x = c - 2; x <= c + 2; x++) { for (int z = 0; z < 2; z++) k.set(x, ground, z, top(l.boardSlab)); k.set(x, first, 0, l.fence); k.set(x, first, 1, Math.abs(x - c) == 2 ? l.fence : Frame.AIR); }
        for (int o : new int[]{-2, 2}) for (int z = 0; z < 2; z++) {   // it rests on two piers, an arch between them
            for (int y = 0; y < ground; y++) k.set(c + o, y, z, y == 0 ? l.p.dressed() : l.infill.at(c + o, y, z));
            k.set(c + o / 2, ground - 1, z, stair(mould, o < 0 ? Direction.WEST : Direction.EAST, true));
        }
        }
        // ---- the court: wall, stair, pergola
        k.stage(4);
        for (int x = 1; x <= w - 2; x++) for (int z = za + 1; z <= d - 2; z++) if (x == 1 || x == w - 2 || z == d - 2) for (int y = 0; y < 4; y++) k.set(x, y, z, y == 3 ? bottom(l.infillSlab) : y == 0 ? l.foot.at(x, y, z) : l.infill.at(x, y, z));
        int sw = 2, start = big ? -2 : -1, land = start - ground;
        for (int i = 0; i < sw; i++) f.flight(x(start), 0, za + 1 + i, on().getOpposite(), first, mould, l.infill.at(x(start), 1, za + 1));
        for (int o = land; o >= -half; o--) for (int z = za + 1; z < za + 1 + sw; z++) {
            for (int y = 0; y < ground; y++) k.set(x(o), y, z, l.infill.at(x(o), y, z));
            k.set(x(o), ground, z, l.floorUp.at(x(o), ground, z));
        }
        for (int o = land; o >= -half; o--) k.set(x(o), first, za + 1 + sw, l.fence);
        for (int o = land; o >= -half; o--) for (int y = 0; y <= ground; y++) k.set(x(o), y, za + 1 + sw, y == ground ? Frame.log(l.post, Direction.Axis.X) : l.infill.at(x(o), y, za));
        for (int z = za + 1; z <= za + 1 + sw; z++) { for (int y = 3; y < first; y++) k.set(x(-half - 1), y, z, l.infill.at(x(-half - 1), y, z)); k.set(x(-half - 1), first, z, l.fence); }
        Face back = f.face(b, Direction.SOUTH);
        int di = b.x1() - x(-half);
        sh.clear(back, di, di, first, first + 2);
        back.set(di, first + 2, 0, l.infill.at(0, first + 2, za));
        f.door(back, di, first, l.door, false);
        di = b.x1() - x(1);
        back.set(di, 2, 0, l.infill.at(0, 2, za));
        f.door(back, di, 0, l.door, false);
        int p0 = 2, p1 = half, zp = d - 3;
        for (int o = p0; o <= p1; o++) for (int z = za + 1; z <= zp; z++) if ((z - za) % 2 == 1 || o == p0 || o == p1) k.set(x(o), 3, z, (z - za) % 2 == 1 ? top(l.boardSlab) : Frame.log(l.post, Direction.Axis.Z));
        for (int o : new int[]{p0, p1}) for (int z : new int[]{za + 1, zp}) for (int y = 0; y < 3; y++) k.set(x(o), y, z, y == 0 ? l.p.dressed() : l.fence);
        k.set(x((p0 + p1) / 2), 2, za + 3, hanging(B("lantern")));
        Room yard = in.room(box(-half, za + 1, half, zp), 0, 3, new int[]{x(1), za + 1}, new int[]{x(0), za + 1}, new int[]{x(0), za + 2});
        for (int o = -half; o <= half; o++) for (int z = za + 1; z <= zp; z++) k.set(x(o), -1, z, Math.floorMod(o, 4) == 0 || (z - za) % 4 == 0 ? l.p.dressed() : k.rnd() < 0.8 ? l.infill.at(x(o), 0, z) : l.p.dressed());   // paved in squares
        // a tree in the ground, and in a large court a basin before it
        shade(x(big ? -1 : -half + 2), big ? zp - 1 : zp);
        yard.keep(x(big ? -1 : -half + 2), big ? zp - 1 : zp);
        if (big) for (int o = -half + 2; o < -half + 7; o++) for (int z = zp - 3; z <= zp; z++) {
            boolean rim = o == -half + 2 || o == -half + 6 || z == zp - 3 || z == zp;
            k.set(x(o), -2, z, l.p.dressed());
            k.set(x(o), -1, z, rim ? l.p.dressed() : B("water"));
            if (rim && z == zp) k.set(x(o), 0, z, bottom(l.p.dressedSlab()));
            yard.keep(x(o), z);
        } else yard.anywhere(B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        for (int o = (p0 + p1) / 2 - 1; o <= (p0 + p1) / 2 + 1; o++) if (yard.fits(x(o), zp)) yard.put(x(o), zp, stair(l.boardStair, Direction.SOUTH, false));   // a bench in the shade
        yard.anywhere(Inside.barrel());
        if (!big) for (int o = -half + 3; o < -2; o++) if (yard.fits(x(o), zp)) {   // a bed along the wall
            k.set(x(o), -1, zp, B("grass_block"));
            double u = k.rnd();
            yard.put(x(o), zp, B(u < 0.4 ? "azalea" : u < 0.65 ? "flowering_azalea" : u < 0.85 ? "fern" : "red_tulip"));
        }
        k.set(x(half), 4, zp + 1, B("lantern"));
        k.set(x(-1), 4, zp + 1, B("lantern"));
        // ---- rooms
        k.stage(5);
        partition(hall + 1, 3, za - 1, za - 2, 0, ground);
        partition(-hall - 1, 3, za - 1, za - 2, 0, ground);
        Room r = in.room(box(-hall, 3, hall, za - 1), 0, ground, new int[]{c, 3}, new int[]{c, 4}, new int[]{x(-1), 4});
        ledger(r, 4);
        r.anywhere(B("chest"));
        r.anywhere(k.flowerPot());
        in.lamps(r);
        Room store = in.room(box(hall + 2, 3, half, za - 1), 0, ground), cell = in.room(box(-half, 3, -hall - 2, za - 1), 0, ground);
        store.anywhere(Inside.barrel());
        for (int i = 0; i < (big ? 4 : 2); i++) store.anywhere(i == 1 ? B("hay_block") : Inside.barrel());
        in.lamps(store);
        cell.anywhere(B("hay_block"));
        cell.anywhere(B("cauldron"));
        in.lamps(cell);
        int p = big ? 4 : 3;
        partition(p, 3, za - 1, za - 2, first, beam);
        clerk(in.room(box(p + 1, 3, half, za - 1), first, beam));
        council(in.room(box(-half, 3, p - 1, za - 1), first, beam, new int[]{c, 3}), 3, za - 1, false);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        notices(2, 5);
        flags();
    }

    /** A gateway as high as the house, the door at the back of its niche, over it a lattice as wide as the arch. */
    private void portal(Face a, int m, BlockState mould) {
        int top = plate + 4;
        for (int i = m - 3; i <= m + 3; i++) for (int y = 0; y <= top; y++) for (int out = 1; out <= 2; out++) {
            int o = Math.abs(i - m);
            boolean open = o < 2 && y < beam - 1 || o == 0 && y == beam - 1;
            if (open) continue;
            if (o == 1 && y == beam - 1) a.set(i, y, out, stair(mould, i < m ? Direction.WEST : Direction.EAST, true));
            else if (y == top) { if (o % 2 == 1) a.set(i, y, out, l.infill.at(a.px(i, out), y, a.pz(i, out))); else a.set(i, y, out, bottom(l.infillSlab)); }
            else if (o == 3 && out == 2) continue;   // stepped at the sides
            else if (l.wealth == 2 && (y == beam || y == beam + 2) && o < 3 && out == 2) a.set(i, y, out, B(y == beam ? "prismarine_bricks" : "dark_prismarine"));   // glazed tiles
            else a.set(i, y, out, y == 0 ? l.p.dressed() : o == 2 && y % 3 == 0 && y < beam ? l.p.dressed() : l.infill.at(a.px(i, out), y, a.pz(i, out)));
        }
        for (int i = m - 1; i <= m + 1; i++) for (int y = 3; y < beam; y++) if (y != ground) a.set(i, y, 0, i == m && y == 3 || y == beam - 1 && i != m ? l.infill.at(a.px(i, 0), y, 2) : l.pane);
        for (int i = m - 1; i <= m + 1; i++) a.set(i, ground, 0, Frame.log(l.post, Direction.Axis.X));
        a.set(m, beam - 2, 1, hanging(B("lantern")));
        k.set(a.px(m, 1), beam - 1, a.pz(m, 1), l.infill.at(a.px(m, 1), beam - 1, 1));
    }

    /** A tree with a flat crown over a court. */
    private void shade(int x, int z) {
        k.set(x, -1, z, B("grass_block"));
        if (k.tree(x, 0, z, l.t)) return;
        String kind = l.t == Tradition.STEPPE ? "oak" : "acacia";
        for (int y = 0; y < 4; y++) k.set(x, y, z, B(kind + "_log"));
        for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) for (int y = 3; y < 5; y++) if (Math.abs(i) + Math.abs(j) < (y == 3 ? 4 : 3) && k.free(x + i, y, z + j)) k.put(x + i, y, z + j, B(kind + "_leaves"));
    }

    private void storeyOfCourt() {
        for (Direction e : Frame.SIDES) {
            Face a = f.face(up, e);
            boolean[] out = new boolean[a.n], win = new boolean[a.n];
            java.util.Arrays.fill(out, true);
            if (e == Direction.NORTH) for (int i = 2; i < a.n - 2; i += 2) win[i] = Math.abs(i - a.n / 2) > 1;
            else if (e != Direction.SOUTH) win = sh.windows(a.n, e, out, wall, true);
            else for (int i = 3; i < a.n - 3; i += 3) win[i] = true;
            sh.side(a, first, beam - 1, wall, win, out, false);
            if (big && e == Direction.NORTH) for (int i = 0; i < a.n; i++) if (win[i]) a.set(i, first + 3, 0, l.pane);
        }
        sh.course(up, beam);
    }
}
