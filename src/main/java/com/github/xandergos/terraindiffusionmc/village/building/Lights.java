package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Lights for ships: the tower on a headland with its keeper's house and yard, the tower on a rock with its rooms one above the other,
 * the small light on a pier's head, the beacon fire of a poor coast, and the landing below them. A tower is a stair round a newel,
 * three cells by three from the ground to the lantern, in walls that are thick below and thin above; it carries a daymark of its
 * own, so that a sailor knows by day which one he sees.
 */
final class Lights {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Yard yard;
    /** Height of the lantern's floor above the ground. */
    private final int high;

    /** Daymarks: the stone as it is, limewash, a red tower, red or black bands on white, a white band on stone. */
    enum Mark { STONE, WHITE, RED, RED_BANDS, BLACK_BANDS, BELT }

    private Lights(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.yard = new Yard(sh);
        boolean pier = k.s.type() == BuildingType.HARBOUR_LIGHT, rock = k.s.type() == BuildingType.ROCK_LIGHT;
        int h = k.s.light() > 0 ? k.s.light() : pier ? 7 + (int) (4 * k.roll(150)) : 10 + (int) (9 * k.roll(150));
        this.high = rock ? 4 * Math.max(3, Math.min(6, (h + 2) / 4)) : Math.max(pier ? 5 : 7, Math.min(pier ? 11 : 25, h));
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Lights b = new Lights(new Kit(s, c));
        switch (s.type()) {
            case HARBOUR_LIGHT -> { if (s.variant() == 0) b.harbour(); else if (s.variant() == 1) b.lanternHouse(); else b.frame(); }
            case ROCK_LIGHT -> b.rock();
            case BEACON -> { if (s.variant() == 0) b.cairn(); else b.fireFrame(); }
            case LANDING -> { if (s.variant() == 0) b.quay(); else b.slip(); }
            default -> { if (s.variant() < 2) b.station(); else if (s.variant() == 2) b.gabled(); else b.lone(); }
        }
        b.k.flush();
    }

    // ================================================================================================= the tower

    private boolean round, wooden;
    private Paint skin, foot;
    private BlockState step, tread;
    private Mark mark;

    /** The daymark of a light, so that a planner can give neighbours different ones. */
    static Mark mark(BuildingSite s, double q) {
        boolean cold = s.palette().tradition() == Tradition.NORTH_COAST || s.palette().tradition() == Tradition.BOREAL;
        return q < 0.14 ? cold ? Mark.RED : Mark.STONE : q < 0.4 ? Mark.WHITE : q < 0.5 ? Mark.RED : q < 0.74 ? Mark.RED_BANDS : q < 0.88 ? Mark.BLACK_BANDS : Mark.BELT;
    }

    private void dress() {
        mark = mark(k.s, k.roll(151));
        Tradition t = l.t;
        wooden = (t == Tradition.BOREAL || t == Tradition.NORTH_COAST) && k.roll(152) < 0.7;
        round = !wooden && k.roll(153) < 0.75;
        BlockState red = B(wooden ? "mangrove_planks" : "red_concrete"), black = B(wooden ? "dark_oak_planks" : "black_concrete");
        Paint white = wooden ? Frame.plain(B("pale_oak_planks")) : f.mix("smooth_quartz", "calcite", l.repair > 1 ? 4 : 25), bare = wooden ? Frame.plain(B("spruce_planks")) : l.stone;
        foot = l.weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0);
        skin = switch (mark) {
            case STONE -> bare;
            case WHITE -> white;
            case RED -> Frame.plain(red);
            case RED_BANDS -> (x, y, z) -> band(y) % 2 == 0 ? red : white.at(x, y, z);
            case BLACK_BANDS -> (x, y, z) -> band(y) % 2 == 0 ? black : white.at(x, y, z);
            case BELT -> (x, y, z) -> band(y) == bands() / 2 ? white.at(x, y, z) : bare.at(x, y, z);
        };
        step = wooden ? B("spruce_stairs") : l.p.dressedStairs();
        tread = wooden ? B("spruce_planks") : l.p.dressed();
    }

    /** The tower is parted into three or five bands; the wall steps back between two of them. */
    private int bands() { return high >= 12 ? 5 : 3; }

    private int band(int y) { return Math.max(0, Math.min(bands() - 1, (y - 1) * bands() / (high - 1))); }

    /** Whether a cell lies in the tower's outline of radius r. */
    private boolean in(int r, int x, int z) {
        if (Math.max(Math.abs(x), Math.abs(z)) > r) return false;
        if (!round) return true;
        int q = x * x + z * z;
        return q <= switch (r) { case 1 -> 2; case 2 -> 5; case 3 -> 10; case 4 -> 20; default -> r * r + 4; };
    }

    private boolean rim(int r, int x, int z) {
        for (Direction d : Frame.SIDES) if (!in(r, x + d.getStepX(), z + d.getStepZ())) return true;
        return false;
    }

    /** Towards the middle, from a cell off it. */
    private static Direction inward(int x, int z) {
        return Math.abs(x) >= Math.abs(z) ? x > 0 ? Direction.WEST : Direction.EAST : z > 0 ? Direction.NORTH : Direction.SOUTH;
    }

    /**
     * A tower round (cx, cz), radius r0 at the foot and r1 under the lantern, its door looking to {@code door}. With a radius of
     * three or more under the lantern a gallery with a railing runs round it.
     */
    private void tower(int cx, int cz, int r0, int r1, Direction door) {
        int[] r = new int[high];
        for (int y = 0; y < high; y++) r[y] = r0 - (r0 - r1 == 0 ? 0 : Math.min(r0 - r1, band(y) * (r0 - r1 + 1) / bands()));
        for (int y = -1; y < high; y++) {
            int q = r[Math.max(0, y)], under = y > 0 ? r[y - 1] : q;
            for (int x = -under; x <= under; x++) for (int z = -under; z <= under; z++) {
                if (!in(under, x, z)) continue;
                if (!in(q, x, z)) { k.set(cx + x, y, cz + z, stair(step, inward(x, z), false)); continue; }   // the weathering where the wall steps back
                boolean inside = Math.max(Math.abs(x), Math.abs(z)) <= 1;
                k.set(cx + x, y, cz + z, inside && y >= 0 ? x == 0 && z == 0 ? tread : Frame.AIR : (y < 2 ? foot : skin).at(cx + x, y, cz + z));
            }
        }
        // ---- the stair: a flat step in each corner, a rising one on each side
        for (int n = 0; n < high; n++) {
            Direction q = turn(door, n + 1), on = q.getClockWise();
            int sx = cx + q.getStepX(), sz = cz + q.getStepZ();
            k.set(sx, n, sz, stair(step, on, false));
            if (n < high - 1) k.set(sx + on.getStepX(), n, sz + on.getStepZ(), tread);
            if (n < 3) for (int y = 0; y < n; y++) {   // solid under the first steps, open again behind the door
                 k.set(sx, y, sz, tread); k.set(sx + on.getStepX(), y, sz + on.getStepZ(), tread); }
            int d = r[Math.min(high - 1, n + 2)];
            if (n % 3 == 1 && n + 2 < high - 2 && !(q == door && n < 3)) {   // a window at eye height
                for (int o = 2; o <= d; o++) k.set(cx + q.getStepX() * o, n + 2, cz + q.getStepZ() * o, o == Math.max(2, d - 1) ? l.pane : Frame.AIR);
            } else if (n % 3 == 2) k.set(sx, n + 2, sz, facing(B("wall_torch"), q));   // on the newel
        }
        k.set(cx + door.getStepX(), 2, cz + door.getStepZ(), facing(B("wall_torch"), door));
        // ---- the door in its deep recess
        Face a = f.new Face(cx + door.getStepX() * r0, cz + door.getStepZ() * r0, 1, door);
        for (int o = 2; o <= r0; o++) for (int y = 0; y < 2; y++) k.set(cx + door.getStepX() * o, y, cz + door.getStepZ() * o, Frame.AIR);
        f.door(a, 0, 0, l.door, false);
        a.set(0, 2, 0, l.p.dressed());
        // the stair comes up through six of the eight cells round the newel (its last turn needs the headroom), the other two are floor
        Direction q = turn(door, high), on = q.getClockWise();
        lantern(cx, cz, r1, on, new int[][]{{q.getStepX() + on.getStepX(), q.getStepZ() + on.getStepZ()}, {on.getStepX(), on.getStepZ()}});
    }

    private static Direction turn(Direction d, int n) {
        for (int i = 0; i < (n & 3); i++) d = d.getClockWise();
        return d;
    }

    /** Floor, gallery, glass, light and roof on top of the tower; {@code on}: side of the door to the gallery, {@code floors}: the boarded cells within. */
    private void lantern(int cx, int cz, int r1, Direction on, int[][] floors) {
        boolean gallery = r1 >= 3;   // wide enough to walk round; otherwise only the railing on the cornice
        int deck = r1 + 1, h = high;
        BlockState floor = wooden ? B("spruce_planks") : l.p.dressed();
        for (int x = -deck; x <= deck; x++) for (int z = -deck; z <= deck; z++) {
            if (!in(deck, x, z)) continue;
            boolean well = Math.max(Math.abs(x), Math.abs(z)) <= 1, edge = rim(deck, x, z);
            if (!well) k.set(cx + x, h - 1, cz + z, gallery || high > 9 || !edge ? floor : top(wooden ? B("spruce_slab") : l.p.dressedSlab()));
            if (edge && (gallery || high > 9)) {
                k.set(cx + x, h, cz + z, wooden ? B("spruce_fence") : B("iron_bars"));
                if (!in(r1, x, z) && ((x + z & 1) == 0 || !round && Math.abs(x) == Math.abs(z))) k.set(cx + x, h - 2, cz + z, stair(step, inward(x, z), true));
            }
        }
        for (int[] c : floors) k.set(cx + c[0], h - 1, cz + c[1], floor);
        k.set(cx, h - 1, cz, floor);
        BlockState sill = wooden ? B("pale_oak_planks") : B("smooth_quartz"), glass = B("glass");
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (!in(2, x, z) || Math.max(Math.abs(x), Math.abs(z)) <= 1) continue;
            boolean post = !round && Math.abs(x) == 2 && Math.abs(z) == 2;
            for (int y = 0; y < 3; y++) k.set(cx + x, h + y, cz + z, y == 0 || post ? sill : glass);
        }
        if (gallery) f.door(f.new Face(cx + 2 * on.getStepX(), cz + 2 * on.getStepZ(), 1, on), 0, h, l.door, false);
        // the light by what the place can pay: a coal fire, oil lamps, lamps behind a lens
        k.set(cx, h, cz, wooden ? B("spruce_log") : l.p.dressed());
        k.apart(180, () -> {
            switch (l.wealth) {
                case 0 -> k.set(cx, h + 1, cz, B("campfire"));
                case 1 -> { k.set(cx, h + 1, cz, B("lantern")); k.set(cx, h + 2, cz, hanging(B("lantern"))); }
                default -> { k.set(cx, h + 1, cz, B("ochre_froglight")); k.set(cx, h + 2, cz, B("ochre_froglight")); }
            }
        });
        k.mark(BuildingCatalogue.PLACE_LIGHT, cx, h + 1, cz);
        roof(cx, cz, h + 3);
    }

    /** A low cone with a vent and a rod. */
    private void roof(int cx, int cz, int y) {
        String m = l.wealth == 2 ? "waxed_weathered_cut_copper" : l.wealth == 1 && !wooden ? "deepslate_tile" : wooden && k.roll(154) < 0.5 ? "mangrove" : "dark_oak";
        BlockState s = B(m + "_stairs"), b = B(m.equals("deepslate_tile") ? "deepslate_tiles" : m.contains("copper") ? m : m + "_planks");
        int eave = wooden || high > 17 ? 3 : 2;
        if (eave == 3) for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) if (in(3, x, z) && !in(2, x, z)) k.set(cx + x, y, cz + z, Kit.bottom(B(m + "_slab")));
        for (int r = 2; r >= 1; r--) for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (!in(r, x, z)) continue;
            k.set(cx + x, y + 2 - r, cz + z, x == 0 && z == 0 || !rim(r, x, z) ? b : stair(s, inward(x, z), false));
        }
        k.set(cx, y + 2, cz, B(m.equals("deepslate_tile") ? "deepslate_tile_wall" : "cobblestone_wall"));
        k.set(cx, y + 3, cz, B("lightning_rod"));
    }

    // ================================================================================================= places

    /** The light at the end of a pier. */
    private void harbour() {
        dress();
        for (int x = 0; x < k.w; x++) for (int z = 0; z < k.d; z++) k.set(x, -1, z, foot.at(x, -1, z));
        tower(k.w / 2, k.d / 2, high > 7 && k.roll(157) < 0.4 ? 3 : 2, 2, Direction.NORTH);
        for (int x : new int[]{0, k.w - 1}) { k.set(x, 0, k.d - 1, l.p.dressedWall()); k.set(x, 0, 0, l.p.dressedWall()); }
    }

    /**
     * A headland light: the tower at the back of the plot towards the sea, the keeper's house before it by the gate, and between
     * them a yard behind a wall with oil store, well, beds and washing line, and a flagpole or a fog bell.
     */
    private void station() {
        int w = k.w, d = k.d;
        boolean large = k.s.variant() == 1, left = k.roll(155) < 0.5;
        int r0 = high >= 20 && large ? 5 : high < 12 && k.roll(157) < 0.6 ? 3 : 4, r1 = r0 == 3 ? 2 : 3, hw = large ? 17 : 10, hd = 9;
        dress();
        yard.grass(0, 0, w - 1, d - 1);
        // ---- the keeper's house, one long house for two families in the large ones
        int hx = left ? w - 1 - hw : 1;
        k.view(hx, 3, hw, hd, Direction.NORTH, () -> Low.part(sh));
        k.stage(30);
        int tx = left ? r0 + 1 : w - 2 - r0, tz = d - 2 - r0, gate = left ? r0 + 2 : w - 3 - r0;
        // ---- wall, gate, paths
        ring(gate);
        Direction in = left ? Direction.EAST : Direction.WEST;
        for (int z = 0; z <= tz - r0 - 1; z++) path(gate, z);
        for (int x = gate; x != (left ? w - 2 : 1); x += in.getStepX()) if (k.free(x, 0, 2)) path(x, 2);
        for (int x = Math.min(gate, tx); x <= Math.max(gate, tx); x++) path(x, tz - r0 - 1);
        tower(tx, tz, r0, r1, Direction.NORTH);
        // ---- oil store, away from the fires
        int ox = left ? w - 6 : 1, oz = d - 6;
        k.view(ox, oz, 5, 5, Direction.NORTH, () -> {
            Box b = new Box(0, 1, 4, 4);
            sh.simple(b, 3, l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE, false, true, 0, false, true);
            sh.door(f.face(b, Direction.NORTH), 2, false);
            Room r = new Inside(sh).room(b.grow(-1), 0, 3);
            r.put(1, 3, Inside.barrel());
            r.put(3, 3, Inside.barrel());
            r.lamp();
        });
        // ---- the yard
        int yz = 3 + hd, x0 = left ? 2 * r0 + 4 : 2, x1 = left ? w - 3 : w - 5 - 2 * r0;
        yard.bed(x0, yz + 2, x1 - 4, yz + 4);
        if (k.roll(158) < 0.5) yard.well(x1 - 1, yz + 3); else cistern(x1 - 2, yz + 2);
        yard.line(x0, x0 + 3, oz + 1);
        int px = left ? 2 : w - 3, pz = yz - 2;
        if (k.roll(156) < 0.5) flag(px, pz); else bell(px, pz);
        k.put(gate + (left ? -1 : 1), 0, 4, B("spruce_fence"));
        k.put(gate + (left ? -1 : 1), 1, 4, B("lantern"));
        k.set(ox + 2, 0, oz - 1, Frame.AIR);
    }

    /** A light for one keeper: the tower stands at the gable of his house, both behind one wall. */
    private void gabled() {
        int w = k.w, d = k.d, r0 = high < 11 ? 3 : 4, r1 = r0 == 3 ? 2 : 3, hw = 10, hd = 9;
        boolean left = k.roll(155) < 0.5;
        dress();
        yard.grass(0, 0, w - 1, d - 1);
        int hx = left ? 1 : w - 1 - hw;
        k.view(hx, 3, hw, hd, Direction.NORTH, () -> Low.part(sh));
        k.stage(30);
        int tx = left ? hx + hw - 1 + r0 : hx - r0, tz = 4 + r0, gate = tx;
        ring(gate);
        for (int z = 0; z < tz - r0; z++) path(gate, z);
        for (int x = 2; x < w - 2; x++) if (k.free(x, 0, 2)) path(x, 2);
        tower(tx, tz, r0, r1, Direction.NORTH);
        int yz = 3 + hd, a = left ? 2 : w - 8;
        yard.bed(a, yz + 1, a + 5, yz + 3);
        if (k.roll(158) < 0.5) yard.well(left ? w - 5 : 4, yz + 2); else cistern(left ? w - 5 : 3, yz + 1);
        yard.line(left ? 9 : 7, left ? 13 : 11, yz + 3);
        int px = left ? w - 3 : 2;
        if (k.roll(156) < 0.5) flag(px, 3); else bell(left ? px - 1 : px + 1, 3);
    }

    /** A tower by itself behind a wall; its keeper comes over from the next houses. */
    private void lone() {
        int w = k.w, d = k.d, r0 = high < 11 ? 3 : 4, r1 = r0 == 3 ? 2 : 3, c = w / 2;
        dress();
        yard.grass(0, 0, w - 1, d - 1);
        ring(c);
        for (int z = 0; z < 4; z++) path(c, z);
        for (int x = 1; x < w - 1; x++) for (int z = 3; z < d - 1; z++) if (k.h(x, 6, z) < 0.35) path(x, z);
        tower(c, 4 + r0, r0, r1, Direction.NORTH);
        boolean left = k.roll(155) < 0.5;
        for (int i = 0; i < 2; i++) k.set(left ? 1 + i : w - 2 - i, 0, 2, Inside.barrel());
        k.set(left ? w - 2 : 1, 0, 2, B("lantern"));
    }

    /** The wall round a station with an open gate at {@code gate}. */
    private void ring(int gate) {
        int w = k.w, d = k.d;
        for (int[] c : new int[][]{{0, 1, gate - 1, 1}, {gate + 1, 1, w - 1, 1}, {0, 2, 0, d - 1}, {w - 1, 2, w - 1, d - 1}, {1, d - 1, w - 2, d - 1}}) yard.wall(c[0], c[1], c[2], c[3], 1);
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 3; y++) k.set(gate + s, y, 1, y < 2 ? l.p.dressed() : l.p.dressedSlab());
        k.set(gate, 0, 1, l.gate.trySetValue(BlockStateProperties.OPEN, true));   // villagers cannot open it
        k.doorAt(gate, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Rain water from the roofs in a stone tank. */
    private void cistern(int x, int z) {
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            boolean mid = i == 1 && j == 1;
            k.set(x + i, 0, z + j, mid ? B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3) : l.p.dressed());
            if (!mid) k.set(x + i, 1, z + j, l.p.dressedSlab());
        }
    }

    // ================================================================================================= small lights on piers

    private void platform() { for (int x = 0; x < k.w; x++) for (int z = 0; z < k.d; z++) k.set(x, -1, z, foot.at(x, -1, z)); }

    /** A lantern house: one room for oil and ropes, on its flat top the lantern behind a railing, reached by a ladder at the back. */
    private void lanternHouse() {
        dress();
        platform();
        int c = k.w / 2, m = k.d / 2, h = 4;
        BlockState deck = wooden ? B("spruce_planks") : l.p.dressed(), rail = wooden ? B("spruce_fence") : B("iron_bars");
        for (int x = c - 2; x <= c + 2; x++) for (int z = m - 2; z <= m + 2; z++) {
            boolean rim = Math.abs(x - c) == 2 || Math.abs(z - m) == 2, corner = Math.abs(x - c) == 2 && Math.abs(z - m) == 2;
            for (int y = 0; y < h; y++) k.set(x, y, z, !rim ? Frame.AIR : y == 0 ? foot.at(x, y, z) : corner && !wooden ? l.quoin.at(x, y, z) : skin.at(x, y, z));
        }
        for (int x = c - 3; x <= c + 3; x++) for (int z = m - 3; z <= m + 3; z++) {
            boolean edge = Math.abs(x - c) == 3 || Math.abs(z - m) == 3;
            k.set(x, h, z, edge ? top(wooden ? B("spruce_slab") : l.p.dressedSlab()) : deck);
            if (edge) k.set(x, h + 1, z, rail);
        }
        for (int y = 0; y <= h; y++) k.set(c, y, m + 3, facing(B("ladder"), Direction.SOUTH));
        k.set(c, h + 1, m + 3, Frame.AIR);
        for (int s = -1; s <= 1; s += 2) { k.set(c + 2 * s, 1, m, l.pane); k.set(c + 2 * s, 2, m, l.pane); }
        f.door(f.new Face(c, m - 2, 1, Direction.NORTH), 0, 0, l.door, false);
        k.set(c - 1, 0, m + 1, Inside.barrel());
        k.set(c + 1, 0, m + 1, Inside.barrel());
        k.set(c + 1, 1, m + 1, B("lantern"));
        k.set(c, 3, m, hanging(B("lantern")));
        lamp(c, h + 1, m);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A small lantern of one pane each side with a cap: the light stands in the middle of three by three cells. */
    private void lamp(int cx, int y, int cz) {
        BlockState sill = wooden ? B("pale_oak_planks") : B("smooth_quartz");
        String m = l.wealth == 2 ? "waxed_weathered_cut_copper" : wooden ? "mangrove" : "deepslate_tile";
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            boolean mid = x == 0 && z == 0;
            k.set(cx + x, y, cz + z, sill);
            k.set(cx + x, y + 1, cz + z, mid ? Frame.AIR : B("glass"));
            k.set(cx + x, y + 2, cz + z, mid ? B(m.equals("mangrove") ? "mangrove_planks" : m.contains("copper") ? m : "deepslate_tiles") : stair(B(m + "_stairs"), inward(x, z), false));
        }
        k.apart(180, () -> k.set(cx, y + 1, cz, l.wealth == 0 ? B("campfire") : B(l.wealth == 1 ? "lantern" : "ochre_froglight")));
        k.set(cx, y + 3, cz, B("lightning_rod"));
        k.mark(BuildingCatalogue.PLACE_LIGHT, cx, y + 1, cz);
    }

    /** A timber frame with a boarded lantern cabin on it, painted in its marks; a ladder goes up inside. */
    private void frame() {
        dress();
        wooden = true;
        platform();
        int c = k.w / 2, h = high;
        BlockState post = B("stripped_spruce_log"), brace = B("spruce_fence"), deck = B("spruce_planks");
        for (int y = 0; y < h; y++) for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) k.set(c + 2 * sx, y, c + 2 * sz, y == 0 ? l.p.dressed() : post);
        for (int y = 2; y < h - 1; y += 3) for (int i = -1; i <= 1; i++) {   // rails between the posts
            for (int s = -1; s <= 1; s += 2) { k.set(c + i, y, c + 2 * s, brace); k.set(c + 2 * s, y, c + i, brace); }
        }
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            k.set(c + x, h, c + z, deck);
            if (Math.max(Math.abs(x), Math.abs(z)) == 2) k.set(c + x, h + 1, c + z, brace);
        }
        // the ladder on a post of its own, up through the deck beside the lantern
        for (int y = 0; y < h; y++) k.set(c, y, c + 1, post);
        for (int y = 0; y <= h; y++) k.set(c, y, c + 2, facing(B("ladder"), Direction.SOUTH));
        k.set(c, h + 1, c + 2, Frame.AIR);
        for (int y = 2; y < h - 1; y += 3) k.set(c, y, c + 2, facing(B("ladder"), Direction.SOUTH));
        // a cabin of boards below the lamp
        lamp(c, h + 1, c);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) k.set(c + x, h + 1, c + z, mark == Mark.RED || mark == Mark.RED_BANDS ? B("mangrove_planks") : mark == Mark.BLACK_BANDS ? B("dark_oak_planks") : B("pale_oak_planks"));
        k.set(c - 1, 0, c, Inside.barrel());
        k.set(c - 1, 1, c, B("lantern"));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    // ================================================================================================= a light on a rock

    /**
     * A tower alone on a skerry: its rooms stand one above the other, five cells wide in walls two thick, store, kitchen, bedroom,
     * more stores, and the stair climbs along the walls from floor to floor. The masonry foot follows the rock down below the water, and
     * steps lead from it to the boat. The ground level lies one block above the water.
     */
    private void rock() {
        dress();
        round = true;
        wooden = false;
        if (mark == Mark.STONE && k.roll(152) < 0.5) mark = Mark.RED_BANDS;
        step = l.p.dressedStairs();
        tread = l.p.dressed();
        int cx = 6, cz = 8, h = high, n = high / 4;
        // ---- foot and landing steps
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
            if (!in(6, x, z)) continue;
            boolean edge = rim(6, x, z);
            for (int y = Math.max(-30, Math.min(-1, k.ground(cx + x, cz + z) - 2)); y < 0; y++) k.set(cx + x, y, cz + z, y == -1 && edge ? l.p.dressed() : foot.at(cx + x, y, cz + z));
            for (int y = 0; y < Math.min(12, k.ground(cx + x, cz + z) + 1); y++) k.set(cx + x, y, cz + z, Frame.AIR);   // the top of the rock is cut away
            if (edge && !(z < 0 && Math.abs(x) < 2)) k.set(cx + x, 0, cz + z, (x + z & 1) == 0 ? l.p.dressedWall() : B("iron_chain").trySetValue(BlockStateProperties.AXIS, Math.abs(x) > Math.abs(z) ? Direction.Axis.Z : Direction.Axis.X));
        }
        for (int z = 0; z < 2; z++) for (int x = cx - 1; x <= cx + 1; x++) {
            int y = z - 2;
            boolean wet = y < -1 && k.ground(x, z) < y + 1;
            k.set(x, y, z, stair(step, Direction.SOUTH, false).trySetValue(BlockStateProperties.WATERLOGGED, wet));
            for (int j = Math.max(-30, Math.min(y - 1, k.ground(x, z) - 2)); j < y; j++) k.set(x, j, z, foot.at(x, j, z));
            for (int j = y + 1; j < 2; j++) if (j > -2) k.set(x, j, z, Frame.AIR);
        }
        for (int s = -1; s <= 1; s += 2) { k.set(cx + 2 * s, 0, 2, l.p.dressedWall()); k.set(cx + 2 * s, 1, 2, B("lantern")); }
        // ---- walls, floors
        for (int y = -1; y < h; y++) {
            int q = y < 4 ? 5 : 4, under = y > 0 && y - 1 < 4 ? 5 : q;
            for (int x = -under; x <= under; x++) for (int z = -under; z <= under; z++) {
                if (!in(under, x, z)) continue;
                if (!in(q, x, z)) { k.set(cx + x, y, cz + z, stair(step, inward(x, z), false)); continue; }
                boolean inside = Math.max(Math.abs(x), Math.abs(z)) <= 2;
                k.set(cx + x, y, cz + z, inside && y >= 0 ? (y + 1) % 4 == 0 && y < h - 1 ? B("spruce_planks") : Frame.AIR : (y < 2 ? foot : skin).at(cx + x, y, cz + z));
            }
        }
        // ---- a flight along one wall, the next along the wall across
        for (int s = 0; s < n; s++) {
            int m = s % 2 == 0 ? 1 : -1, y0 = 4 * s, row = s == n - 1 ? m : 2 * m;
            Direction up = m > 0 ? Direction.EAST : Direction.WEST;
            for (int j = 0; j < 4; j++) {
                int x = cx + m * (j - 2), z = cz + row;
                if (j < 3) k.set(x, y0 + 3, z, Frame.AIR);
                k.set(x, y0 + j, z, stair(step, up, false));
                if (j > 0) k.set(x, y0 + j - 1, z, stair(step, up.getOpposite(), true));
            }
            storey(cx, cz, s, m, y0);
            for (int e = -1; e <= 1; e += 2) for (int o = 3; o <= 5; o++) if (o <= (y0 < 4 ? 5 : 4) && s > 0) k.set(cx + e * o, y0 + 1, cz, o == 3 ? l.pane : Frame.AIR);
        }
        Face a = f.new Face(cx, cz - 5, 1, Direction.NORTH);
        for (int o = 3; o <= 5; o++) for (int y = 0; y < 2; y++) k.set(cx, y, cz - o, Frame.AIR);
        f.door(a, 0, 0, l.door, false);
        a.set(0, 2, 0, l.p.dressed());
        // ---- the lantern: its floor is open over the last flight
        int m = (n - 1) % 2 == 0 ? 1 : -1;
        java.util.List<int[]> floors = new java.util.ArrayList<>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (z != m) floors.add(new int[]{x, z});
        lantern(cx, cz, 4, m > 0 ? Direction.EAST : Direction.WEST, floors.toArray(new int[0][]));
        k.set(cx - 2 * m, h - 1, cz + m, Frame.AIR);
        k.doorAt(cx, 1, BuildingCatalogue.DOOR_FRONT);
    }

    /** What stands in a storey of the rock light; the side away from the stairs ({@code m}) is free. */
    private void storey(int cx, int cz, int s, int m, int y) {
        k.set(cx, y + 2, cz, hanging(B("lantern")));
        int x = cx + 2 * m;
        switch (s) {
            case 0 -> {
                k.set(x, y, cz - 2, Inside.barrel());
                k.set(x, y + 1, cz - 2, Inside.barrel());
                k.set(x, y, cz - 1, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
                k.set(cx - 2 * m, y, cz - 2, B("chest"));
            }
            case 1 -> {
                k.set(x, y, cz + 1, facing(B("furnace"), m > 0 ? Direction.WEST : Direction.EAST).trySetValue(BlockStateProperties.LIT, l.lit));
                k.mark(BuildingCatalogue.PLACE_HEARTH, x, y, cz + 1);
                k.set(x, y + 1, cz + 1, B("bricks"));
                k.set(x, y + 2, cz + 1, B("bricks"));
                k.set(x, y, cz, l.fence);
                k.set(x, y + 1, cz, l.plate);
                k.set(x - m, y, cz, stair(l.boardStair, m > 0 ? Direction.WEST : Direction.EAST, false));
            }
            case 2 -> {
                k.bed(x - m, y, cz + (high == 12 ? 0 : 1), m > 0 ? Direction.EAST : Direction.WEST);
                k.set(x, y, cz + (high == 12 ? 1 : 0), B("bookshelf"));
            }
            default -> {
                k.set(x, y, cz + (s == high / 4 - 1 ? 0 : 1), Inside.barrel());
                k.set(x, y, cz - 1, Inside.barrel());
                if (s % 2 == 0) k.set(x, y + 1, cz - 1, B("candle").trySetValue(BlockStateProperties.LIT, true));
            }
        }
    }

    // ================================================================================================= beacon fires

    /** A drum of rough stones with steps in front and an iron basket of coals on it. */
    private void cairn() {
        dress();
        int c = k.w / 2, z0 = 6, h = 4;
        yard.grass(0, 0, k.w - 1, k.d - 1);
        round = true;
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -1; y < h; y++) if (in(2, x, z)) k.set(c + x, y, z0 + z, l.stone.at(c + x, y, z0 + z));
        for (int z = 0; z < 4; z++) {
            k.set(c, z, z, stair(l.stoneStair, Direction.SOUTH, false));
            for (int y = 0; y < z; y++) k.set(c, y, z, l.stone.at(c, y, z));
            for (int s = -1; s <= 1; s += 2) for (int y = 0; y <= z; y++) k.set(c + s, y, z, y == z ? l.p.rubbleWall() : l.stone.at(c + s, y, z));
        }
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (in(2, x, z) && rim(2, x, z) && !(x == 0 && z == -2)) k.set(c + x, h, z0 + z, l.p.rubbleWall());
        basket(c, h, z0);
        for (int z = 4; z < 8; z++) { k.put(0, 0, z, Frame.log(B("spruce_log"), Direction.Axis.X)); if (z > 4 && z < 7) k.put(0, 1, z, Frame.log(B("spruce_log"), Direction.Axis.X)); }
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
    }

    /** A timber frame with a platform for the fire, a ladder and a shelter for the watch and his wood. */
    private void fireFrame() {
        dress();
        int c = k.w / 2, m = 5, h = 6;
        yard.grass(0, 0, k.w - 1, k.d - 1);
        BlockState post = B(l.p.wood().equals("bamboo") ? "jungle_log" : l.p.wood() + "_log"), brace = l.fence;
        for (int y = -1; y < h; y++) for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) k.set(c + 2 * sx, y, m + 2 * sz, y < 1 ? l.p.dressed() : post);
        for (int i = -1; i <= 1; i++) for (int s = -1; s <= 1; s += 2) { k.set(c + i, 3, m + 2 * s, brace); k.set(c + 2 * s, 3, m + i, brace); }
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            k.set(c + x, h, m + z, Math.max(Math.abs(x), Math.abs(z)) < 2 ? l.stone.at(c + x, h, m + z) : l.board);
            if (Math.max(Math.abs(x), Math.abs(z)) == 2 && !(x == 0 && z == -2)) k.set(c + x, h + 1, m + z, brace);
        }
        for (int s = -1; s <= 1; s += 2) for (int z = m - 2; z <= m + 2; z += 4) k.set(c + s, h - 1, z, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, true));
        for (int y = 0; y < h; y++) k.set(c, y, m - 1, post);
        for (int y = 0; y <= h; y++) k.set(c, y, m - 2, facing(B("ladder"), Direction.NORTH));
        basket(c, h + 1, m);
        for (int x = c - 1; x <= c + 1; x++) for (int y = 0; y < 2; y++) k.put(x, y, m + 1, Frame.log(post, Direction.Axis.Z));
        k.set(c - 1, 0, m, Inside.barrel());
        k.set(c - 1, 1, m, B("lantern"));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Coals in an iron basket: on straw they send up smoke that is seen by day as well. */
    private void basket(int x, int y, int z) {
        k.set(x, y, z, l.p.dressed());
        k.set(x, y - 1, z, B("hay_block"));
        k.set(x, y, z, B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, true));
        for (Direction q : Frame.SIDES) if (q != Direction.NORTH) k.set(x + q.getStepX(), y, z + q.getStepZ(), B("iron_bars"));
        k.mark(BuildingCatalogue.PLACE_LIGHT, x, y, z);
    }

    // ================================================================================================= landings

    /** Whether the bottom of a column lies under water when its top is at row {@code y}. */
    private boolean wet(int x, int z, int y) { return y <= -2 && k.ground(x, z) <= y; }

    /** Masonry from the bed of the sea, or the ground, up to a row. */
    private void pile(int x, int z, int top, Paint p) { for (int y = Math.max(-30, Math.min(top, k.ground(x, z) - 2)); y <= top; y++) k.set(x, y, z, p.at(x, y, z)); }

    /**
     * A short stone quay below a light: the ground level is its deck, one block above the water; steps along its side to the water,
     * a crane, bollards and a lantern at the head.
     */
    private void quay() {
        dress();
        boolean left = k.roll(155) < 0.5;
        int w = k.w, d = k.d, a = left ? 3 : 0, b = left ? w - 1 : w - 4, in = left ? 2 : w - 3, out = left ? 1 : w - 2;   // deck, steps, open water
        for (int z = 0; z < d; z++) for (int x = a; x <= b; x++) {
            boolean edge = x == a || x == b || z == d - 1;
            pile(x, z, -1, edge ? foot : l.stone);
            for (int y = 0; y < Math.max(1, k.ground(x, z) + 1); y++) k.set(x, y, z, Frame.AIR);
            if (!edge && k.h(x, 3, z) < 0.75) k.set(x, -1, z, l.p.rubble());
        }
        for (int z = 0; z < 4; z++) { pile(in, z, -1, foot); pile(out, z, -1, l.stone); for (int x : new int[]{in, out}) for (int y = 0; y < Math.max(1, k.ground(x, z) + 1); y++) k.set(x, y, z, Frame.AIR); }
        for (int j = 0; j < 3; j++) {   // down along the side
            int z = 4 + j, y = -1 - j;
            pile(in, z, y - 1, foot);
            for (int i = y + 1; i < Math.max(1, k.ground(in, z) + 1); i++) if (i > -2 || k.ground(in, z) > i) k.set(in, i, z, Frame.AIR);
            k.set(in, y, z, j == 2 ? top(l.p.dressedSlab()).trySetValue(BlockStateProperties.WATERLOGGED, wet(in, z, y)) : stair(step, Direction.NORTH, false).trySetValue(BlockStateProperties.WATERLOGGED, wet(in, z, y)));
        }
        // ---- crane, bollards, goods
        int px = left ? a + 1 : b - 1, pz = d - 4, dir = left ? -1 : 1;
        for (int y = 0; y < 5; y++) k.set(px, y, pz, y == 0 ? l.p.dressed() : post());
        for (int i = -1; i < 4; i++) k.set(px + dir * i, 5, pz, Frame.log(B("stripped_spruce_log"), Direction.Axis.X));
        k.set(px + dir, 4, pz, stair(B("spruce_stairs"), left ? Direction.EAST : Direction.WEST, true));
        k.set(px - dir, 4, pz, B("cobbled_deepslate"));
        for (int y = 4; y > 1; y--) k.set(px + dir * 3, y, pz, B("iron_chain"));
        k.set(px + dir * 3, 1, pz, Inside.barrel());
        int e = left ? b : a;
        for (int z = 2; z < d - 1; z += 4) k.set(e, 0, z, l.p.dressedWall());
        k.set(a, 0, d - 1, l.p.dressedWall());
        k.set(b, 0, d - 1, l.p.dressedWall());
        k.set(left ? b : a, 1, d - 1, B("lantern"));
        k.set(e, 0, 3, Inside.barrel());
        k.set(e, 0, 5, Inside.barrel());
        k.set(e, 1, 5, B(k.roll(159) < 0.5 ? "lantern" : "decorated_pot"));
        k.set(in, 0, 0, l.p.dressedWall());
        k.set(in, 1, 0, B("lantern"));
        k.animal(out, -1, d - 3, l.p.wood().equals("bamboo") ? "bamboo_raft" : l.p.wood() + "_boat");
        k.doorAt((a + b) / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    private BlockState post() { return B("spruce_log"); }

    /** A slip: skids of timber running down into the water, a boat drawn up on them, a winch at the top. */
    private void slip() {
        dress();
        int w = k.w, d = k.d, c = w / 2;
        BlockState skid = Frame.log(B("stripped_spruce_log"), Direction.Axis.X), hull = B("spruce_stairs"), side = B("spruce_slab");
        for (int z = 0; z < d; z++) {
            int y = z < 5 ? -1 : -1 - (z - 3) / 2;   // one down on two
            for (int x = c - 3; x <= c + 3; x++) {
                boolean rail = Math.abs(x - c) == 3;
                if (rail && z >= 5) { pile(x, z, y + 1, foot); for (int j = y + 2; j < Math.max(1, k.ground(x, z) + 1); j++) if (j > -2) k.set(x, j, z, Frame.AIR); continue; }
                if (y < -4) continue;
                pile(x, z, y, (xx, yy, zz) -> yy == y && zz % 2 == 0 && Math.abs(xx - c) < 3 ? skid : l.stone.at(xx, yy, zz));
                for (int j = y + 1; j < Math.max(1, k.ground(x, z) + 1); j++) if (j > -2 || k.ground(x, z) > j) k.set(x, j, z, Frame.AIR);
            }
        }
        // ---- the boat on the level part, bow to the land
        for (int z = 3; z <= 6; z++) {
            boolean bow = z == 3, stern = z == 6;
            int y = 0;
            if (z >= 5) k.put(c, -1, z, B("spruce_log"));
            k.set(c, y, z, bow ? stair(hull, Direction.NORTH, true) : stern ? stair(hull, Direction.SOUTH, true) : bottom(side));
            if (!bow) { k.set(c - 1, y, z, stair(hull, Direction.WEST, true)); k.set(c + 1, y, z, stair(hull, Direction.EAST, true)); }
            else k.set(c, 1, z, bottom(side));
        }
        k.set(c, 1, 5, bottom(side));
        // ---- the winch and its gear
        for (int s = -1; s <= 1; s += 2) k.set(c + s, 0, 1, l.p.dressed());
        k.set(c, 0, 1, Frame.log(B("stripped_oak_log"), Direction.Axis.X));
        k.set(c, 0, 2, B("iron_chain").trySetValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        k.set(c - 3, 0, 1, Inside.barrel());
        k.set(c + 3, 0, 1, l.p.dressedWall());
        k.set(c + 3, 1, 1, B("lantern"));
        k.doorAt(c + 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    private static BlockState bottom(BlockState s) { return Kit.bottom(s); }

    private void path(int x, int z) { k.set(x, -1, z, k.h(x, 4, z) < 0.7 ? l.p.rubble() : B("gravel")); }

    private void flag(int x, int z) {
        for (int y = 0; y < 8; y++) k.set(x, y, z, y == 0 ? l.p.dressedWall() : B("spruce_fence"));
        k.set(x, 7, z - 1, facing(B((l.cloth.equals("white") ? "red" : l.cloth) + "_wall_banner"), Direction.NORTH));
    }

    /** A bell in a small frame, rung in fog. */
    private void bell(int x, int z) {
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 3; y++) k.set(x + s, y, z, y == 0 ? l.p.dressed() : B("spruce_fence"));
        for (int s = -1; s <= 1; s++) k.set(x + s, 3, z, top(B("spruce_slab")));
        k.set(x, 3, z, B("spruce_planks"));
        k.set(x, 2, z, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
    }
}
