package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * The tower of a lighthouse. Every course is a disc, or an even octagon; from the flared foot to the lantern the discs grow smaller
 * in small steps (a disc, the same disc with its shoulders cut, the next smaller disc), and the notches of the outline are filled
 * with wall posts, so that it reads as a round, tapering tower. Within runs a stair round a newel, three cells by three. The plinth
 * of rough stone goes down to the natural ground on every side.
 */
final class Tower {
    /** Outer face: bare stone, limewash, limewash on a stone foot, brick, red or black bands on white, a white belt on stone, boards. */
    enum Skin { STONE, WHITE, HALF, BRICK, RED_BANDS, BLACK_BANDS, BELT, BOARDS }

    /** Cap of the lantern: a cone, a dome, a steep cone. */
    enum Cap { CONE, DOME, SPIRE }

    private final Kit k;
    private final Look l;
    private final Frame f;
    /** An even octagon instead of a round. */
    final boolean eight;
    final Skin skin;
    final Cap cap;
    /** Radius of the foot and under the lantern; height of the lantern's floor above the tower's floor. */
    final int r0, r1, high;
    private final boolean wooden;
    /** Shape of every course (see {@link #in(int, int, int)}). */
    private final int[] form;
    private final Paint body, stone;
    private final BlockState step, tread, trim, trimStair, trimSlab;
    private int cx, cz, base;

    Tower(Shell sh, int r0, int r1, boolean eight, int high, Skin skin, Cap cap) {
        this.k = sh.k;
        this.l = sh.l;
        this.f = sh.f;
        this.r0 = r0;
        this.r1 = r1;
        this.eight = eight;
        this.high = high;
        this.skin = skin;
        this.cap = cap;
        this.wooden = skin == Skin.BOARDS;
        this.form = profile();
        this.stone = l.weathered(Stonework.Use.RUBBLE, Stonework.Form.FULL, 0);
        this.body = body();
        this.step = wooden ? B("spruce_stairs") : l.p.dressedStairs();
        this.tread = wooden ? B("spruce_planks") : l.p.dressed();
        String t = wooden ? "pale_oak" : skin == Skin.STONE && l.p.rock() != Province.LIMESTONE ? l.p.dressedStem() : "smooth_quartz";
        this.trim = B(wooden ? "pale_oak_planks" : Stonework.full(t));
        this.trimStair = B(t + "_stairs");
        this.trimSlab = B(t + "_slab");
    }

    // ================================================================================================= outline

    static final int[] ROUND = {0, 2, 5, 10, 18, 26, 37, 50, 68};

    /** Shape code of the full disc of a radius; one less is the same disc with its shoulders cut. */
    static int full(int r) { return 2 * r + 1; }

    /** Whether a cell off the middle lies in the shape {@code s}. */
    boolean in(int s, int x, int z) {
        x = Math.abs(x);
        z = Math.abs(z);
        int r = s >> 1;
        if (x > r || z > r) return false;
        if (eight) return x + z <= r + (r < 5 ? 1 : 2);
        return (s & 1) == 0 ? x + z <= r + 1 : x * x + z * z <= ROUND[r];
    }

    /** A cell of the shape with the outside beside it. */
    boolean rim(int s, int x, int z) {
        for (Direction d : Frame.SIDES) if (!in(s, x + d.getStepX(), z + d.getStepZ())) return true;
        return false;
    }

    /** The same counting corners, so that these cells form a closed ring that nobody slips through. */
    private boolean ring(int s, int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) if (!in(s, x + i, z + j)) return true;
        return false;
    }

    /** A cell outside the shape in one of its notches: two sides of it touch the shape. */
    private boolean notch(int s, int x, int z) {
        return !in(s, x, z) && in(s, x - Integer.signum(x), z) && in(s, x, z - Integer.signum(z));
    }

    /** Towards the middle, from a cell off it. */
    static Direction inward(int x, int z) {
        return Math.abs(x) >= Math.abs(z) ? x > 0 ? Direction.WEST : Direction.EAST : z > 0 ? Direction.NORTH : Direction.SOUTH;
    }

    /** The way from a cell to the next. */
    static Direction toward(int[] a, int[] b) {
        return b[0] > a[0] ? Direction.EAST : b[0] < a[0] ? Direction.WEST : b[1] > a[1] ? Direction.SOUTH : Direction.NORTH;
    }

    /** The shapes from the foot to the lantern: three courses of the widest, then stages that grow longer upwards. */
    private int[] profile() {
        List<Integer> s = new ArrayList<>();
        for (int c = full(r0); c >= full(r1); c--) if ((c & 1) == 1 || !eight && c / 2 > 3) s.add(c);
        int[] y = new int[high];
        int n = s.size() - 1, flare = Math.min(3, high / 6);
        double sum = 0, at = flare;
        for (int i = 1; i <= n; i++) sum += 1 + 0.45 * i;
        java.util.Arrays.fill(y, s.get(n));
        for (int j = 0; j < flare && n > 0; j++) y[j] = s.get(0);
        for (int i = 1; i <= n; i++) {
            double to = at + (high - flare) * (1 + 0.45 * i) / sum;
            for (int j = (int) Math.round(at); j < Math.min(high, Math.round(to)); j++) y[j] = s.get(i);
            at = to;
        }
        return y;
    }

    // ================================================================================================= skin

    /** Limewash as it stands in the weather: the joints of the stones show through it, it has worn off near the foot and run down in streaks below the gallery. */
    private BlockState wash(int x, int y, int z) {
        int wx = k.worldX(x, z), wz = k.worldZ(x, z);
        double worn = (l.repair == 3 ? 0.1 : l.repair == 1 ? 0.7 : l.repair == 0 ? 0.9 : 0.38) * Math.max(0, 1 - (y - base) / (l.repair < 2 ? 22.0 : 8.0));
        if (Stonework.patch(wx, y, wz, 3, 2, 31) < worn) return stone.at(x, y, z);
        double streak = Stonework.hash(wx, 0, wz, 32);
        if (streak < 0.12 && base + high - y < 3 + 60 * streak) return B("calcite");
        return washed(x, y, z);
    }

    private BlockState washed(int x, int y, int z) { return B(Stonework.patch(k.worldX(x, z), y, k.worldZ(x, z), 3, 2, 33) < 0.62 ? "quartz_bricks" : "smooth_quartz"); }

    private static int parts(int high) { return high < 26 ? 3 : 5; }

    /** Which of the bands of a daymark a course belongs to, 0 at the foot. */
    private int band(int y) { return Math.max(0, Math.min(parts(high) - 1, (y - base) * parts(high) / high)); }

    /** Paint that has seen some winters. */
    private BlockState paint(int x, int y, int z, String... tones) {
        double q = Stonework.patch(k.worldX(x, z), y, k.worldZ(x, z), 4, 3, 34);
        double worn = l.repair == 3 ? 0 : 0.3 * Math.max(0, 1 - (y - base) / 7.0);
        if (Stonework.hash(k.worldX(x, z), y, k.worldZ(x, z), 35) < worn) return stone.at(x, y, z);
        return B(tones[q < 0.6 || l.repair == 3 ? 0 : q < 0.85 ? 1 : tones.length - 1]);
    }

    private Paint body() {
        Paint white = this::wash;
        Palette brick = new Palette(l.p.wood(), l.p.stone(), false, l.p.cold(), l.p.wooded(), Province.SOFT_SEDIMENT, l.p.tradition());
        double age = l.age;
        return switch (skin) {
            case WHITE -> white;
            case STONE -> l.weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0);
            case HALF -> { Paint bare = l.weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0); yield (x, y, z) -> y - base < high * 0.36 ? bare.at(x, y, z) : washed(x, y, z); }
            case BELT -> { Paint bare = l.weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0); yield (x, y, z) -> band(y) == parts(high) / 2 ? washed(x, y, z) : bare.at(x, y, z); }
            case BRICK -> (x, y, z) -> Stonework.block(brick, Stonework.Use.DRESSED, Stonework.Form.FULL, k.worldX(x, z), y, k.worldZ(x, z), y - base, 0.3 * age, 0);
            case RED_BANDS -> (x, y, z) -> band(y) % 2 == 1 ? paint(x, y, z, "cinnabar_bricks", "polished_cinnabar", "cinnabar_bricks") : white.at(x, y, z);
            case BLACK_BANDS -> (x, y, z) -> band(y) % 2 == 1 ? paint(x, y, z, "polished_blackstone_bricks", "polished_blackstone", "polished_blackstone_bricks") : white.at(x, y, z);
            case BOARDS -> Frame.plain(B("pale_oak_planks"));
        };
    }

    /** Stem of the block that fills notches and slopes at a course, to go with the skin there. */
    private String stem(int y) {
        return switch (skin) {
            case STONE -> l.p.dressedStem();
            case BRICK -> "brick";
            case BOARDS -> "pale_oak";
            case HALF -> y - base < high * 0.36 ? l.p.dressedStem() : "white";
            case BELT -> band(y) == parts(high) / 2 ? "white" : l.p.dressedStem();
            case RED_BANDS -> band(y) % 2 == 1 ? "cinnabar_brick" : "white";
            case BLACK_BANDS -> band(y) % 2 == 1 ? "polished_blackstone_brick" : "white";
            default -> "white";
        };
    }

    private BlockState post(int y) {
        String s = stem(y);
        return s.equals(l.p.dressedStem()) ? l.p.dressedWall() : s.equals("brick") ? B("brick_wall") : null;   // painted walls keep their edges
    }

    private BlockState slope(int y) {
        String s = stem(y);
        return s.equals("white") ? B("smooth_quartz_stairs") : B(s + "_stairs");
    }

    // ================================================================================================= building

    /** Whether the gallery is wide enough to walk round. */
    boolean gallery() { return r1 >= 3; }

    /** Radius of all that belongs to the tower on the ground. */
    int reach() { return r0 + 2; }

    /** Draws the tower round (cx, cz) on the natural ground with its floor at row {@code base}, the door looking to {@code door}. */
    void draw(int cx, int cz, int base, Direction door) {
        place(cx, cz, base);
        plinth(door);
        walls(1);
        spiral(door);
    }

    /** The same on a deck one row below its floor: a single step round the foot. */
    void stand(int cx, int cz, int base, Direction door) {
        place(cx, cz, base);
        ledge(door);
        walls(1);
        spiral(door);
    }

    /** A tower of rooms four rows high on such a deck, five cells wide, a flight along one wall and the next along the wall across. */
    void rooms(int cx, int cz, int base, Direction door) {
        place(cx, cz, base);
        ledge(door);
        walls(2);
        int n = high / 4;
        for (int s = 0; s < n; s++) {
            int m = s % 2 == 0 ? 1 : -1, y0 = base + 4 * s, row = s == n - 1 ? m : 2 * m, d = face(4 * s + 1);
            Direction up = m > 0 ? Direction.EAST : Direction.WEST;
            if (s < n - 1) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) k.set(cx + x, y0 + 3, cz + z, B("spruce_planks"));
            for (int j = 0; j < 4; j++) {
                int x = cx + m * (j - 2), z = cz + row;
                if (j < 3) k.set(x, y0 + 3, z, Frame.AIR);
                k.set(x, y0 + j, z, stair(step, up, false));
                if (j > 0) k.set(x, y0 + j - 1, z, stair(step, up.getOpposite(), true));
            }
            if (s > 0) for (int e = -1; e <= 1; e += 2) window(e > 0 ? Direction.EAST : Direction.WEST, 4 * s + 1);
        }
        portal(door, 3);
        // the lantern's floor is open over the last flight
        int m = (n - 1) % 2 == 0 ? 1 : -1;
        List<int[]> floors = new ArrayList<>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (z != m) floors.add(new int[]{x, z});
        lantern(m > 0 ? Direction.EAST : Direction.WEST, floors.toArray(new int[0][]));
        k.set(cx - 2 * m, base + high - 1, cz + m, Frame.AIR);
    }

    private void place(int cx, int cz, int base) {
        this.cx = cx;
        this.cz = cz;
        this.base = base;
    }

    /** The courses, hollow over {@code hollow} cells to each side of the middle; a newel stands in the narrow ones. */
    private void walls(int hollow) {
        for (int j = 0; j < high; j++) {
            int s = form[j], under = j > 0 ? form[j - 1] : s, y = base + j, r = r0 + 1;
            BlockState post = post(y), slope = slope(y);
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                boolean gap = notch(s, x, z) && post != null;
                if (in(s, x, z)) k.set(cx + x, y, cz + z, Math.max(Math.abs(x), Math.abs(z)) > hollow ? body.at(cx + x, y, cz + z) : hollow == 1 && x == 0 && z == 0 ? tread : Frame.AIR);
                else if (gap) k.set(cx + x, y, cz + z, post);
                else if (in(under, x, z) && in(s, x + inward(x, z).getStepX(), z + inward(x, z).getStepZ())) k.set(cx + x, y, cz + z, stair(slope, inward(x, z), false));
            }
        }
    }

    private void spiral(Direction door) {
        stairs(door);
        Direction q = turn(door, high), on = q.getClockWise();
        // the stair comes up through six of the eight cells round the newel, the other two are floor
        lantern(on, new int[][]{{q.getStepX() + on.getStepX(), q.getStepZ() + on.getStepZ()}, {on.getStepX(), on.getStepZ()}});
    }

    /** A step of dressed stone round the foot of a tower on a deck. */
    private void ledge(Direction door) {
        int r = r0 + 1;
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (!in(full(r), x, z)) continue;
            boolean on = in(full(r0), x, z);
            k.set(cx + x, base - 1, cz + z, on ? stone.at(cx + x, base - 1, cz + z) : stair(step, inward(x, z), false));
        }
    }

    static Direction turn(Direction d, int n) {
        for (int i = 0; i < (n & 3); i++) d = d.getClockWise();
        return d;
    }

    /** Radius of the wall in a direction along the axes at a course. */
    private int face(int j) { return form[Math.max(0, Math.min(high - 1, j))] >> 1; }

    /** A flat step in each corner, a rising one on each side; windows at eye height, lamps on the newel. */
    private void stairs(Direction door) {
        for (int n = 0; n < high; n++) {
            Direction q = turn(door, n + 1), on = q.getClockWise();
            int sx = cx + q.getStepX(), sz = cz + q.getStepZ(), y = base + n;
            k.set(sx, y, sz, stair(step, on, false));
            if (n < high - 1) k.set(sx + on.getStepX(), y, sz + on.getStepZ(), tread);
            if (n < 3) for (int j = 0; j < n; j++) {   // solid under the first steps, open again behind the door
                k.set(sx, base + j, sz, tread);
                k.set(sx + on.getStepX(), base + j, sz + on.getStepZ(), tread);
            }
            if (n % 5 == 4 && n + 6 < high) window(q, n + 2);
            else if (n % 3 == 2) k.set(sx, y + 2, sz, facing(B("wall_torch"), q));
        }
        k.set(cx + door.getStepX(), base + 2, cz + door.getStepZ(), facing(B("wall_torch"), door));
        portal(door, 2);
    }

    /** The door in its deep recess, dressed stone round it. */
    private void portal(Direction door, int from) {
        int o0 = face(0), dx = door.getStepX(), dz = door.getStepZ();
        for (int o = from; o <= o0; o++) for (int j = 0; j < 2; j++) k.set(cx + dx * o, base + j, cz + dz * o, Frame.AIR);
        Face a = f.new Face(cx + dx * o0, cz + dz * o0, 1, door);
        f.door(a, 0, base, l.door, false);
        BlockState jamb = wooden ? Frame.log(B("stripped_spruce_log"), Direction.Axis.X) : l.p.dressed();
        for (int s = -1; s <= 1; s++) for (int j = wooden ? 2 : 0; j < 3; j++) if (s != 0 || j == 2) a.set(s, base + j, 0, jamb);
    }

    private void window(Direction q, int j) {
        int d = face(j), y = base + j;
        int in = k.free(cx + q.getStepX() * 2, y, cz + q.getStepZ() * 2) ? 3 : 2;
        for (int o = in; o <= d; o++) k.set(cx + q.getStepX() * o, y, cz + q.getStepZ() * o, o == Math.max(in, d - 1) ? l.pane : Frame.AIR);
        if (wooden) return;
        BlockState s = skin == Skin.BRICK ? trim : l.p.dressed();   // lintel and sill
        k.set(cx + q.getStepX() * d, y + 1, cz + q.getStepZ() * d, s);
        k.set(cx + q.getStepX() * d, y - 1, cz + q.getStepZ() * d, s);
    }

    /** Two steps of rough stone round the foot, going down to the ground on every side, and a flight of steps before the door. */
    private void plinth(Direction door) {
        int a = full(r0 + 1), b = full(r0 + 2), r = r0 + 2;
        BlockState rough = l.p.rubbleStairs();
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (!in(b, x, z)) continue;
            int px = cx + x, pz = cz + z, g = k.ground(px, pz);
            boolean foot = in(full(r0), x, z), upper = in(a, x, z);
            for (int y = Math.max(-30, Math.min(base - 3, g - 2)); y < base; y++) {
                boolean slope = y == base - 1 && upper && !foot || y == base - 2 && !upper;
                if (y == base - 1 && !upper) break;
                k.set(px, y, pz, slope ? stair(rough, inward(x, z), false) : y >= g - 1 || !foot ? stone.at(px, y, pz) : l.p.rubble());
            }
            for (int y = upper ? base : base - 1; y < Math.max(base + 1, g + 1); y++) k.set(px, y, pz, Frame.AIR);
        }
        // ---- a landing three wide, then steps until the ground is reached
        Direction side = door.getClockWise(), in = door.getOpposite();
        for (int s = -1; s <= 1; s++) for (int o = r0 + 1; o < r0 + 12; o++) {
            int px = cx + door.getStepX() * o + side.getStepX() * s, pz = cz + door.getStepZ() * o + side.getStepZ() * s, g = k.ground(px, pz), y = base - (o - r0);
            if (o == r0 + 1) y = base - 1;
            else y = base - (o - r0 - 1);
            if (o > r0 + 2 && g > y) break;
            for (int j = Math.max(-30, Math.min(y - 1, g - 2)); j < y; j++) k.set(px, j, pz, stone.at(px, j, pz));
            k.set(px, y, pz, o == r0 + 1 ? l.p.dressed() : stair(l.p.dressedStairs(), in, false));
            for (int j = y + 1; j < Math.max(base + 1, g + 1); j++) k.set(px, j, pz, Frame.AIR);
        }
    }

    // ================================================================================================= gallery and lantern

    /** Cornice, gallery, glass, light and cap; {@code on}: side of the door to the gallery, {@code floors}: the boarded cells within. */
    private void lantern(Direction on, int[][] floors) {
        int h = base + high, s = form[high - 1], over = r1 == 3 ? 2 : 1, r = r1 + over;
        BlockState rail = wooden ? B("spruce_fence") : B("iron_bars");
        // ---- the wall swells out below the gallery
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.max(Math.abs(x), Math.abs(z)) <= 1) continue;
            boolean flat = gallery() && Math.abs(x) + Math.abs(z) <= r + 2 || !gallery() && in(full(r), x, z);   // the gallery is an even octagon whatever the tower
            if (!flat) continue;
            Direction q = inward(x, z);
            int px = cx + x, pz = cz + z;
            if (gallery()) {
                int mid = full(r - 1);
                if (!in(s, x, z) && in(mid, x, z) || over == 1 && !in(mid, x, z)) k.set(px, h - 2, pz, stair(trimStair, q, true));
                boolean edge = edge(r, x, z);
                k.set(px, h - 1, pz, in(s, x, z) ? tread : in(mid, x, z) ? trim : top(trimSlab));
                if (edge) k.set(px, h, pz, rail);
            } else {
                if (!in(s, x, z)) k.set(px, h - 2, pz, stair(trimStair, q, true));
                k.set(px, h - 1, pz, trim);
                if (!in(s, x, z)) k.set(px, h, pz, rail);
            }
        }
        for (int[] c : floors) k.set(cx + c[0], h - 1, cz + c[1], tread);
        k.set(cx, h - 1, cz, tread);
        // ---- the glass
        BlockState sill = wooden ? B("pale_oak_planks") : B("smooth_quartz"), glass = B("glass");
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (!in(5, x, z) || Math.max(Math.abs(x), Math.abs(z)) <= 1) continue;
            for (int y = 0; y < 4; y++) k.set(cx + x, h + y, cz + z, y == 0 ? sill : glass);
        }
        if (gallery()) f.door(f.new Face(cx + 2 * on.getStepX(), cz + 2 * on.getStepZ(), 1, on), 0, h, l.door, false);
        k.set(cx, h, cz, wooden ? B("spruce_log") : tread);
        k.apart(180, () -> heart(cx, h, cz));
        k.mark(BuildingCatalogue.PLACE_LIGHT, cx, h + 1, cz);
        roof(h + 4);
    }

    private boolean edge(int r, int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) if (Math.max(Math.abs(x + i), Math.abs(z + j)) > r || Math.abs(x + i) + Math.abs(z + j) > r + 2) return true;
        return false;
    }

    /** The light by what the place can pay: a fire of coals with lanterns over it, a ring of oil lamps, a lens that fills the lantern. */
    private void heart(int x, int h, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            boolean mid = i == 0 && j == 0;
            for (int y = 1; y < 4; y++) {
                BlockState b = switch (l.wealth) {
                    case 0 -> mid ? y == 1 ? B("campfire") : null : y == 3 && (i == 0 || j == 0) ? hanging(B("lantern")) : null;
                    case 1 -> mid ? B("ochre_froglight") : y == 3 ? hanging(B("lantern")) : null;
                    default -> mid || y > 1 ? B("ochre_froglight") : null;
                };
                k.set(x + i, h + y, z + j, b);
            }
        }
    }

    private void roof(int y) {
        String m = l.wealth == 2 ? "waxed_weathered_cut_copper" : wooden ? k.roll(154) < 0.5 ? "mangrove" : "dark_oak" : l.wealth == 1 ? "deepslate_tile" : "dark_oak";
        BlockState s = B(m + "_stairs"), b = B(m.equals("deepslate_tile") ? "deepslate_tiles" : m.contains("copper") ? m : m + "_planks"), slab = bottom(B(m + "_slab"));
        disc(7, y, (x, z) -> in(5, x, z) ? b : slab);
        int up = y + 1;
        if (cap == Cap.DOME) { disc(5, up, (x, z) -> b); up++; }
        disc(5, up, (x, z) -> rim(5, x, z) ? stair(s, inward(x, z), false) : b);
        if (cap == Cap.SPIRE) { disc(3, ++up, (x, z) -> b); }
        disc(3, up + 1, (x, z) -> x == 0 && z == 0 ? b : cap == Cap.DOME ? slab : stair(s, inward(x, z), false));
        if (cap == Cap.SPIRE) k.set(cx, ++up + 1, cz, b);
        k.set(cx, up + 2, cz, B(m.equals("deepslate_tile") ? "deepslate_tile_wall" : "cobblestone_wall"));
        k.set(cx, up + 3, cz, B("lightning_rod"));
    }

    private interface Cell { BlockState at(int x, int z); }

    private void disc(int s, int y, Cell c) {
        int r = s >> 1;
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) if (s == 3 || in(s, x, z)) k.set(cx + x, y, cz + z, c.at(x, z));
    }
}
