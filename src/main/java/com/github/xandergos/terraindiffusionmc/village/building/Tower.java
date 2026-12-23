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
 * The tower of a lighthouse. Every course is a disc, or an even octagon or hexagon; from the flared foot to the lantern the discs grow
 * smaller in small steps (a disc, the same disc with its shoulders cut, the next smaller disc), each side at a height of its own, and
 * the notches of the outline are filled with wall posts, so that it reads as a round, tapering tower. Within runs a stair round a
 * newel, three cells by three. The plinth of rough stone goes down to the natural ground on every side.
 */
final class Tower {
    /** Outer face: bare stone, limewash, limewash on a stone foot, brick, red or black bands on white, a white belt on stone, boards white or red, shingles, rough stone, clay. */
    enum Skin { STONE, WHITE, HALF, BRICK, RED_BANDS, BLACK_BANDS, BELT, BOARDS, RED_BOARDS, SHINGLES, ROUGH, CLAY, OCHRE }

    /** What stands on top: a glazed lantern under a cone, a dome, a steep cone; an open cupola on posts; an iron basket with a fire. */
    enum Cap { CONE, DOME, SPIRE, CUPOLA, BASKET }

    /**
     * How it is built: a tapering round, an even octagon or hexagon, a drum that hardly tapers, a round that swells at the foot like the
     * trunk of an oak (for a rock in the surf, solid up to a door high above the water), a tube with a stair between leaning iron legs.
     */
    enum Make { ROUND, EIGHT, SIX, DRUM, TRUNK, FRAME }

    private final Kit k;
    private final Look l;
    private final Frame f;
    final Make make;
    final Skin skin;
    final Cap cap;
    /** Radius of the foot and under the lantern; height of the lantern's floor above the tower's floor. */
    final int r0, r1, high;
    /** Radius of the lantern and of the gallery round it, rows of the lantern, whether the gallery is wide enough to walk on, radius of the iron legs at the ground. */
    private final int rl, g, tall, legs;
    private final boolean walk, wooden;
    /** A low and thin tower carries a low lantern without eaves. */
    private final boolean small;
    /** Colour of lantern and cap, 0 to 4: red, dark, green, white, grey. */
    private final int mark;
    /** Courses of solid masonry below the door. */
    private int solid;
    private final int late;
    /** Shape of every course (see {@link #in(int, int, int)}). */
    private final int[] form;
    private final Paint body, stone;
    private final BlockState step, tread, trim, trimStair, trimSlab;
    private int cx, cz, base;

    Tower(Shell sh, Make make, int r0, int r1, int high, Skin skin, Cap cap, int mark) {
        this.k = sh.k;
        this.l = sh.l;
        this.f = sh.f;
        boolean frame = make == Make.FRAME;
        this.make = make;
        this.legs = frame ? r0 : 0;
        this.r0 = frame ? 2 : r0;
        this.r1 = frame ? 2 : r1;
        this.high = high;
        this.mark = mark;
        this.rl = r1 >= 4 && !frame && cap.ordinal() < 3 ? 3 : 2;
        this.small = !frame && r1 == 2 && high <= 22;
        this.tall = rl == 3 ? 5 : small ? 3 : 4;
        this.g = frame ? 4 : r1 == 2 ? 3 : r1 == 3 ? high <= 12 ? 4 : 5 : r1 + 1;
        this.walk = g - rl > 1;
        this.late = (int) (8 * k.roll(174));
        this.skin = skin;
        this.cap = cap;
        this.wooden = skin == Skin.BOARDS || skin == Skin.RED_BOARDS || skin == Skin.SHINGLES;
        this.form = profile();
        this.stone = l.weathered(Stonework.Use.RUBBLE, Stonework.Form.FULL, 0);
        this.body = body();
        this.step = wooden ? B("spruce_stairs") : l.p.dressedStairs();
        this.tread = wooden ? B("spruce_planks") : l.p.dressed();
        String t = wooden ? "pale_oak" : skin == Skin.STONE && l.p.rock() != Province.LIMESTONE ? bareStem() : skin == Skin.ROUGH ? l.p.dressedStem() : skin == Skin.CLAY ? "mud_brick" : "smooth_quartz";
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
        if (make == Make.EIGHT) return x + z <= r + (r < 5 ? 1 : 2);
        if (make == Make.SIX) return z <= Math.round(0.866 * r) && x + 0.577 * z <= r + 0.35;   // two sides face front and back, two corners the sides
        return (s & 1) == 0 ? x + z <= r + 1 : x * x + z * z <= ROUND[r];
    }

    /** Whether a cell lies in the round of the lantern and its roof, the same for every tower. */
    private static boolean disc(int s, int x, int z) {
        int r = s >> 1;
        return Math.max(Math.abs(x), Math.abs(z)) <= r && ((s & 1) == 0 ? Math.abs(x) + Math.abs(z) <= r + 1 : x * x + z * z <= ROUND[r]);
    }

    private static boolean lip(int s, int x, int z) {
        for (Direction d : Frame.SIDES) if (!disc(s, x + d.getStepX(), z + d.getStepZ())) return true;
        return false;
    }

    /** By how many courses each eighth of the round moves in later than the first. */
    private static final int[] LATE = {0, 2, 1, 3, 0, 3, 1, 2};

    /** Shape of a course as it counts for one of its cells: a set-off goes round the tower in steps, so that no ring shows. */
    private int shape(int j, int x, int z) {
        j = Math.max(0, Math.min(high - 1, j));
        int flare = Math.min(3, high / 6);
        if (make != Make.ROUND || j <= flare || high < 16) return form[j];
        int eighth = (int) Math.floor(Math.atan2(z, x) / (Math.PI / 4) + 8.5) + late & 7;
        return form[Math.max(flare, j - LATE[eighth])];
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
        for (int c = full(r0); c >= full(r1); c--) if ((c & 1) == 1 || make != Make.EIGHT && make != Make.SIX && c / 2 > 3) s.add(c);
        int[] y = new int[high];
        if (make == Make.TRUNK) {
            for (int j = 0; j < high; j++) {
                int c = (int) Math.round(2 * (r1 + (r0 - r1) * Math.exp(-j / (0.2 * high))) + 1);
                y[j] = Math.max(full(r1), c / 2 > 3 ? c : c | 1);
            }
            return y;
        }
        if (make == Make.DRUM) {
            for (int j = 0; j < high; j++) y[j] = j < 2 || r1 == r0 && j < 0.45 * high ? full(r0) : r1 < r0 ? full(r1) : 2 * r0;
            return y;
        }
        int n = s.size() - 1, flare = Math.min(3, high / 6);
        double sum = 0, at = flare;
        for (int i = 1; i <= n; i++) sum += 1 + 0.45 * i;
        java.util.Arrays.fill(y, s.get(n));
        if (n == 1 && high > 15) at = flare = (int) (0.42 * high);   // a slim one has a single set-off, half way up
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

    /** Squared stone for a tower: of the stones of the land the lightest that masons would take, dark only where the land has no other. */
    private String bareStem() {
        return switch (l.p.rock()) {
            case GRANITE -> "polished_diorite";
            case LIMESTONE, SANDSTONE, VOLCANIC -> l.p.dressedStem();
            default -> l.p.arid() ? l.p.dressedStem() : "polished_andesite";
        };
    }

    private Paint bare() {
        Paint old = l.weathered(Stonework.Use.DRESSED, Stonework.Form.FULL, 0);
        String[] m = switch (l.p.rock()) {
            case GRANITE -> new String[]{"polished_diorite", "polished_diorite", "diorite"};
            case LIMESTONE, SANDSTONE, VOLCANIC -> null;
            default -> l.p.arid() ? null : new String[]{"polished_andesite", "andesite", "polished_andesite"};
        };
        if (m == null) return old;
        return (x, y, z) -> {
            int wx = k.worldX(x, z), wz = k.worldZ(x, z);
            if (Stonework.hash(wx, y, wz, 36) < (l.repair < 2 ? 0.5 : 0.25) * Math.max(0, 1 - (y - base) / 6.0)) return old.at(x, y, z);
            double q = Stonework.patch(wx, y, wz, 3, 2, 37);
            return B(m[q < 0.55 ? 0 : q < 0.82 ? 1 : 2]);
        };
    }

    private Paint body() {
        Paint white = this::wash;
        Palette brick = new Palette(l.p.wood(), l.p.stone(), false, l.p.cold(), l.p.wooded(), Province.SOFT_SEDIMENT, l.p.tradition());
        double age = l.age;
        return switch (skin) {
            case WHITE -> white;
            case STONE -> bare();
            case ROUGH -> stone;
            case HALF -> { Paint bare = bare(); yield (x, y, z) -> y - base < high * 0.36 ? bare.at(x, y, z) : washed(x, y, z); }
            case BELT -> { Paint bare = bare(); yield (x, y, z) -> band(y) == parts(high) / 2 ? washed(x, y, z) : bare.at(x, y, z); }
            case BRICK -> (x, y, z) -> Stonework.block(brick, Stonework.Use.DRESSED, Stonework.Form.FULL, k.worldX(x, z), y, k.worldZ(x, z), y - base, 0.3 * age, 0);
            case RED_BANDS -> (x, y, z) -> band(y) % 2 == 1 ? paint(x, y, z, "cinnabar_bricks", "polished_cinnabar", "cinnabar_bricks") : white.at(x, y, z);
            case BLACK_BANDS -> (x, y, z) -> band(y) % 2 == 1 ? paint(x, y, z, "polished_blackstone_bricks", "polished_blackstone", "polished_blackstone_bricks") : white.at(x, y, z);
            case BOARDS -> Frame.plain(B("pale_oak_planks"));
            case RED_BOARDS -> Frame.plain(B("mangrove_planks"));
            case SHINGLES -> (x, y, z) -> B(Stonework.patch(k.worldX(x, z), y, k.worldZ(x, z), 2, 1, 38) < 0.7 ? "spruce_planks" : "stripped_spruce_wood");
            case OCHRE -> (x, y, z) -> { BlockState w = wash(x, y, z); return w.is(net.minecraft.world.level.block.Blocks.QUARTZ_BRICKS) || w.is(net.minecraft.world.level.block.Blocks.SMOOTH_QUARTZ) ? B("smooth_sandstone") : w.is(net.minecraft.world.level.block.Blocks.CALCITE) ? B("cut_sandstone") : w; };
            case CLAY -> (x, y, z) -> B(Stonework.patch(k.worldX(x, z), y, k.worldZ(x, z), 3, 2, 38) < (y - base < 3 ? 0.2 : 0.7) ? "packed_mud" : "mud_bricks");
        };
    }

    /** Corner post of a wooden tower. */
    private BlockState corner() { return B(skin == Skin.BOARDS ? "stripped_pale_oak_log" : skin == Skin.RED_BOARDS ? "stripped_mangrove_log" : "spruce_log"); }

    /** Painted frame of its door and windows. */
    private BlockState casing(Direction.Axis a) { return Frame.log(B(skin == Skin.BOARDS ? "stripped_spruce_log" : "stripped_pale_oak_log"), a); }

    /** Stem of the block that fills notches and slopes at a course, to go with the skin there. */
    private String stem(int y) {
        return switch (skin) {
            case STONE -> bareStem();
            case ROUGH -> l.p.rubbleStem();
            case CLAY -> "mud_brick";
            case OCHRE -> "smooth_sandstone";
            case BRICK -> "brick";
            case BOARDS -> "pale_oak";
            case RED_BOARDS -> "mangrove";
            case SHINGLES -> "spruce";
            case HALF -> y - base < high * 0.36 ? bareStem() : "white";
            case BELT -> band(y) == parts(high) / 2 ? "white" : bareStem();
            case RED_BANDS -> band(y) % 2 == 1 ? "cinnabar_brick" : "white";
            case BLACK_BANDS -> band(y) % 2 == 1 ? "polished_blackstone_brick" : "white";
            default -> "white";
        };
    }

    private BlockState post(int y) {
        String s = stem(y);
        if (s.equals("polished_andesite")) return B("andesite_wall");
        if (s.equals("polished_diorite")) return B("diorite_wall");
        return skin == Skin.ROUGH ? l.p.rubbleWall() : s.equals(l.p.dressedStem()) ? l.p.dressedWall() : s.equals("brick") || s.equals("mud_brick") ? B(s + "_wall") : null;   // painted walls keep their edges
    }

    private BlockState slope(int y) {
        String s = stem(y);
        return s.equals("white") ? B("smooth_quartz_stairs") : B(s + "_stairs");
    }

    // ================================================================================================= building

    /** Whether the gallery is wide enough to walk round. */
    boolean gallery() { return walk; }

    /** Radius of all that belongs to the tower on the ground. */
    int reach() { return make == Make.FRAME ? legs + 1 : r0 + 2; }

    /** Draws the tower round (cx, cz) on the natural ground with its floor at row {@code base}, the door looking to {@code door}. */
    void draw(int cx, int cz, int base, Direction door) {
        place(cx, cz, base);
        plinth(door);
        walls(1);
        if (make == Make.FRAME) frame();
        spiral(door);
    }

    /** The same on the bare rock: the masonry goes down to it as wide as its foot, the door lies {@code up} rows higher, rungs lead to it. */
    void rock(int cx, int cz, int base, Direction door, int up) {
        solid = up;
        place(cx, cz, base);
        for (int x = -r0; x <= r0; x++) for (int z = -r0; z <= r0; z++) {
            if (!in(form[0], x, z)) continue;
            for (int y = Math.max(-30, Math.min(base - 1, k.ground(cx + x, cz + z) - 3)); y < base; y++) k.set(cx + x, y, cz + z, body.at(cx + x, y, cz + z));
        }
        walls(2);
        chambers(door);
        for (int y = 0; y < up; y++) {
            int o = face(door, y) + 1;
            k.set(cx + door.getStepX() * o, base + y, cz + door.getStepZ() * o, facing(B("ladder"), door));
        }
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
        chambers(door);
    }

    private void chambers(Direction door) {
        int n = (high - solid) / 4;
        for (int s = 0; s < n; s++) {
            int m = s % 2 == 0 ? 1 : -1, y0 = base + solid + 4 * s, row = s == n - 1 ? m : 2 * m;
            Direction up = m > 0 ? Direction.EAST : Direction.WEST;
            if (s < n - 1) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) k.set(cx + x, y0 + 3, cz + z, B("spruce_planks"));
            for (int j = 0; j < 4; j++) {
                int x = cx + m * (j - 2), z = cz + row;
                if (j < 3) k.set(x, y0 + 3, z, Frame.AIR);
                k.set(x, y0 + j, z, stair(step, up, false));
                if (j > 0) k.set(x, y0 + j - 1, z, stair(step, up.getOpposite(), true));
            }
            if (s > 0) for (int e = -1; e <= 1; e += 2) window(e > 0 ? Direction.EAST : Direction.WEST, solid + 4 * s + 1);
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
            int y = base + j, r = r0 + 1;
            BlockState post = post(y), slope = slope(y);
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                int s = shape(j, x, z), under = j > 0 ? shape(j - 1, x, z) : s;
                if (j < solid && in(s, x, z)) { k.set(cx + x, y, cz + z, body.at(cx + x, y, cz + z)); continue; }
                if (make == Make.SIX && vertex(s, x, z)) { k.set(cx + x, y, cz + z, corner()); continue; }
                boolean gap = notch(s, x, z) && post != null;
                if (in(s, x, z)) k.set(cx + x, y, cz + z, Math.max(Math.abs(x), Math.abs(z)) > hollow ? body.at(cx + x, y, cz + z) : hollow == 1 && x == 0 && z == 0 ? tread : Frame.AIR);
                else if (gap) k.set(cx + x, y, cz + z, post);
                else if (in(under, x, z) && in(s, x + inward(x, z).getStepX(), z + inward(x, z).getStepZ())) k.set(cx + x, y, cz + z, stair(slope, inward(x, z), false));
            }
        }
    }

    /** A corner of the hexagon. */
    private boolean vertex(int s, int x, int z) {
        int a = (int) Math.round(0.866 * (s >> 1));
        return in(s, x, z) && (z == 0 && !in(s, x + Integer.signum(x), 0) || Math.abs(z) == a && !in(s, x + Integer.signum(x), z));
    }

    /**
     * Eight iron legs that lean in from stone footings to the gallery, tied by a ring of girders every few rows; four girders hold the tube in the middle.
     */
    private void frame() {
        String iron = mark == 0 ? "cinnabar_brick" : mark == 1 ? "polished_blackstone" : "diorite";
        BlockState leg = B(iron + "_wall"), lean = B(iron + "_stairs"), bar = B("iron_bars");
        int last = high - 2, bay = 5;
        int[] was = null;
        for (int j = 0; j <= last; j++) {
            int y = base + j, p = (int) Math.round(legs - (legs - 3.0) * j / last), a = arm(p);
            int[][] now = legs(p, a);
            for (int i = 0; i < 8; i++) {
                k.set(cx + now[i][0], y, cz + now[i][1], leg);
                if (was != null && (was[0] != p || was[1] != a)) {   // a step inwards: half a block below it, half a block above the old one, so that the leg leans
                    int[] o = legs(was[0], was[1])[i], m = {now[i][0], o[1]};
                    if (o[0] != m[0]) { join(o, m, y, lean); if (o[1] != now[i][1]) k.set(cx + m[0], y, cz + m[1], leg); }
                    if (o[1] != now[i][1]) join(m, now[i], y, lean);
                }
            }
            was = new int[]{p, a};
            if (j == 0) for (int[] q : now) {
                int px = cx + q[0], pz = cz + q[1], g = k.ground(px, pz);
                for (int i = Math.max(-30, Math.min(base - 1, g - 3)); i < Math.max(base, g + 1); i++) k.set(px, i, pz, l.p.dressed());
                for (Direction d : Frame.SIDES) {
                    int ex = px + d.getStepX(), ez = pz + d.getStepZ(), e = k.ground(ex, ez);
                    if (k.free(ex, e, ez)) k.set(ex, e, ez, stair(l.p.dressedStairs(), d.getOpposite(), false));
                }
            }
            boolean girder = j % bay == bay - 1 && j < last - 2;
            for (int i = 0; i < 8; i++) {
                int[] m = now[i], n = now[(i + 1) % 8];
                if (girder) line(m, n, (x, z) -> { if (k.free(cx + x, y, cz + z)) k.set(cx + x, y, cz + z, bar); });
            }
            if (girder) for (Direction d : Frame.SIDES) for (int o = 3; o < p; o++) k.set(cx + d.getStepX() * o, y, cz + d.getStepZ() * o, bar);
        }
    }

    /** The leg's way from one column to the next: a stair that rises to it on the old one, one upside down below the new one. */
    private void join(int[] from, int[] to, int y, BlockState lean) {
        Direction d = toward(from, to);
        k.set(cx + from[0], y, cz + from[1], stair(lean, d, false));
        if (k.free(cx + to[0], y - 1, cz + to[1])) k.set(cx + to[0], y - 1, cz + to[1], stair(lean, d.getOpposite(), true));
    }

    private static int arm(int p) { return Math.max(1, (int) Math.round(0.42 * p)); }

    private static int[][] legs(int p, int a) { return new int[][]{{p, a}, {a, p}, {-a, p}, {-p, a}, {-p, -a}, {-a, -p}, {a, -p}, {p, -a}}; }

    private interface Spot { void at(int x, int z); }

    /** The cells between two cells, side by side all the way. */
    private static void line(int[] a, int[] b, Spot s) {
        int x = a[0], z = a[1], dx = b[0] - x, dz = b[1] - z, n = Math.abs(dx) + Math.abs(dz);
        s.at(x, z);
        for (int i = 0, ix = 0, iz = 0; i < n; i++) {
            if (dz == 0 || dx != 0 && (ix + 1) * Math.abs(dz) <= (iz + 1) * Math.abs(dx)) { x += Integer.signum(dx); ix++; } else { z += Integer.signum(dz); iz++; }
            s.at(x, z);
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

    /** Distance of the wall's outer cell in a direction along the axes at a course. */
    private int face(Direction q, int j) {
        int o = r0;
        while (o > 1 && !in(shape(j, q.getStepX() * o, q.getStepZ() * o), q.getStepX() * o, q.getStepZ() * o)) o--;
        return o;
    }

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
            else if (n % 3 == 2 && n + 3 < high) k.set(sx, y + 2, sz, facing(B("wall_torch"), q));
        }
        k.set(cx + door.getStepX(), base + 2, cz + door.getStepZ(), facing(B("wall_torch"), door));
        portal(door, 2);
    }

    /** The door in its deep recess, dressed stone round it. */
    private void portal(Direction door, int from) {
        int o0 = face(door, solid), base = this.base + solid, dx = door.getStepX(), dz = door.getStepZ();
        for (int o = from; o <= o0 + (solid > 0 ? 1 : 0); o++) for (int j = 0; j < 2; j++) k.set(cx + dx * o, base + j, cz + dz * o, Frame.AIR);
        Face a = f.new Face(cx + dx * o0, cz + dz * o0, 1, door);
        f.door(a, 0, base, l.door, false);
        BlockState jamb = wooden ? casing(Direction.Axis.X) : skin == Skin.CLAY ? Frame.log(l.post, Direction.Axis.X) : skin == Skin.STONE ? B(Stonework.full(bareStem())) : l.p.dressed();
        for (int s = -1; s <= 1; s++) for (int j = wooden ? 2 : 0; j < 3; j++) if (s != 0 || j == 2) a.set(s, base + j, 0, jamb);
    }

    private void window(Direction q, int j) {
        int d = face(q, j), y = base + j;
        int in = k.free(cx + q.getStepX() * 2, y, cz + q.getStepZ() * 2) ? 3 : 2;
        for (int o = in; o <= d; o++) k.set(cx + q.getStepX() * o, y, cz + q.getStepZ() * o, o == Math.max(in, d - 1) ? l.pane : Frame.AIR);
        BlockState s = wooden ? casing(q.getClockWise().getAxis()) : skin == Skin.BRICK || skin == Skin.STONE ? trim : skin == Skin.CLAY ? Frame.log(l.post, q.getClockWise().getAxis()) : l.p.dressed();   // lintel and sill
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

    /** What its wall is built of or painted with. */
    Paint face() { return body; }

    static BlockState capFull(String m) { return B(m.contains("copper") ? m : m.equals("deepslate_tile") ? "deepslate_tiles" : B(m + "_planks").isAir() ? Stonework.full(m) : m + "_planks"); }

    /** Stem of the blocks of a lantern's cap: painted boards or sheet metal, clay or stone, in one of five colours. */
    static String capStem(Look l, int mark, boolean boards) {
        if (boards) return switch (mark) { case 0 -> "mangrove"; case 2 -> "warped"; case 3 -> "pale_oak"; case 4 -> "spruce"; default -> "dark_oak"; };
        return switch (mark) { case 0 -> "cinnabar_brick"; case 2 -> l.wealth == 2 ? "waxed_weathered_cut_copper" : "waxed_oxidized_cut_copper"; case 3 -> "smooth_quartz"; case 4 -> "polished_tuff"; default -> "deepslate_tile"; };
    }

    /** Cornice, gallery, glass, light and cap; {@code on}: side of the door to the gallery, {@code floors}: the boarded cells within. */
    private void lantern(Direction on, int[][] floors) {
        if (cap.ordinal() > 2) { open(floors); return; }
        int h = base + high, s = form[high - 1], r = g;
        BlockState rail = wooden ? B("spruce_fence") : B("iron_bars");
        // ---- the wall swells out below the gallery
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.max(Math.abs(x), Math.abs(z)) <= 1) continue;
            boolean flat = walk && Math.abs(x) + Math.abs(z) <= r + 2 || !walk && disc(full(r), x, z);   // the gallery is an even octagon whatever the tower
            if (!flat) continue;
            Direction q = inward(x, z);
            int px = cx + x, pz = cz + z;
            if (walk) {
                int mid = full(r - 1);
                boolean inner = disc(mid, x, z), wide = r - r1 > 1;
                if (!in(s, x, z) && inner || !wide && !inner) k.set(px, h - 2, pz, stair(trimStair, q, true));
                boolean edge = edge(r, x, z);
                k.set(px, h - 1, pz, in(s, x, z) ? tread : inner ? trim : top(trimSlab));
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
        String c = capStem(l, mark, wooden || l.wealth == 0);
        BlockState sill = wooden || l.wealth == 0 ? B(mark == 0 ? "mangrove_planks" : "pale_oak_planks") : mark == 0 ? B("polished_cinnabar") : mark == 1 ? B("polished_deepslate") : B("smooth_quartz"), glass = B(k.s.type() != BuildingType.HARBOUR_LIGHT || k.s.light() % 1000 < 100 ? "glass" : mark == 0 ? "red_stained_glass" : mark == 2 ? "green_stained_glass" : "glass");   // red and green tell the two sides of a harbour mouth
        for (int x = -rl; x <= rl; x++) for (int z = -rl; z <= rl; z++) {
            if (!disc(full(rl), x, z)) continue;
            boolean out = lip(full(rl), x, z) || rl > 2 && hidden(x, z);   // in the narrow lantern the stair comes up through its corners
            if (!out) { if (Math.max(Math.abs(x), Math.abs(z)) > 1) for (int y = 0; y < tall; y++) k.set(cx + x, h + y, cz + z, Frame.AIR); continue; }
            for (int y = 0; y < tall; y++) k.set(cx + x, h + y, cz + z, y == 0 ? sill : glass);
        }
        if (walk) f.door(f.new Face(cx + rl * on.getStepX(), cz + rl * on.getStepZ(), 1, on), 0, h, l.door, false);
        k.set(cx, h, cz, wooden ? B("spruce_log") : tread);
        k.apart(180, () -> heart(cx, h, cz));
        k.mark(BuildingCatalogue.PLACE_LIGHT, cx, h + 1, cz);
        roof(h + tall, c);
    }

    /** Cells at the shoulders of the lantern that close it off between two of its sides. */
    private boolean hidden(int x, int z) {
        for (int i = -1; i <= 1; i += 2) for (int j = -1; j <= 1; j += 2) if (!disc(full(rl), x + i, z + j)) return true;
        return false;
    }

    private boolean edge(int r, int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) if (Math.max(Math.abs(x + i), Math.abs(z + j)) > r || Math.abs(x + i) + Math.abs(z + j) > r + 2) return true;
        return false;
    }

    /** The light by what the place can pay: a fire of coals with lanterns over it, a ring of oil lamps, a lens that fills the lantern. */
    private void heart(int x, int h, int z) {
        int lamp = k.s.type() == BuildingType.HARBOUR_LIGHT && k.s.light() % 1000 >= 100 ? k.s.light() / 100 % 10 - 1 : 1;
        BlockState glow = B(lamp == 0 ? "shroomlight" : lamp == 2 ? "verdant_froglight" : "ochre_froglight");   // behind red or green glass the light has that colour too
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            boolean mid = i == 0 && j == 0;
            for (int y = 1; y < tall; y++) {
                boolean last = y == tall - 1;
                BlockState b = switch (l.wealth) {
                    case 0 -> lamp != 1 && mid ? glow : mid ? y == 1 ? B("campfire") : null : last && (i == 0 || j == 0) ? hanging(B("lantern")) : null;
                    case 1 -> mid ? glow : last ? hanging(B("lantern")) : null;
                    default -> mid || y > 1 ? glow : null;
                };
                k.set(x + i, h + y, z + j, b);
            }
        }
    }

    /**
     * A tower that is open above: a floor behind a parapet, on it a cupola on eight posts over the lamp, or only an iron basket for a
     * fire on a pillar.
     */
    private void open(int[][] floors) {
        int h = base + high, s = form[high - 1];
        String t = skin == Skin.CLAY ? "mud_brick" : skin == Skin.ROUGH ? l.p.rubbleStem() : skin == Skin.WHITE ? "smooth_quartz" : bareStem();
        BlockState full = B(Stonework.full(t)), slab = B(t + "_slab"), slope = B(t + "_stairs");
        for (int x = -r1; x <= r1; x++) for (int z = -r1; z <= r1; z++) {
            if (!in(s, x, z)) continue;
            int px = cx + x, pz = cz + z;
            if (Math.max(Math.abs(x), Math.abs(z)) > 1) k.set(px, h - 1, pz, skin == Skin.ROUGH ? stone.at(px, h - 1, pz) : tread);
            if (!ring(s, x, z)) continue;
            k.set(px, h, pz, body.at(px, h, pz));
            if (rim(s, x, z)) k.set(px, h + 1, pz, skin == Skin.ROUGH ? k.h(px, 7, pz) < 0.45 ? l.p.rubbleSlab() : null : (x + z & 1) == 0 ? bottom(slab) : null);
        }
        for (int[] c : floors) k.set(cx + c[0], h - 1, cz + c[1], tread);
        k.set(cx, h - 1, cz, tread);
        if (cap == Cap.BASKET) {
            k.set(cx, h, cz, tread);
            k.set(cx, h + 1, cz, l.p.dressed());
            k.set(cx, h + 2, cz, l.p.dressed());
            k.set(cx, h + 3, cz, B("campfire").trySetValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.SIGNAL_FIRE, true));
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (x != 0 || z != 0) k.set(cx + x, h + 3, cz + z, B("iron_bars"));
            k.mark(BuildingCatalogue.PLACE_LIGHT, cx, h + 3, cz);
            return;
        }
        BlockState post = B(t.equals("smooth_quartz") ? "quartz_pillar" : t + "_wall");
        if (post.isAir()) post = l.p.dressedWall();
        for (int i = -1; i <= 1; i += 2) for (int j = -1; j <= 1; j += 2) for (int y = 0; y < 3; y++) { k.set(cx + 2 * i, h + y, cz + j, post); k.set(cx + i, h + y, cz + 2 * j, post); }
        disc(5, h + 3, (x, z) -> lip(5, x, z) ? x == 0 || z == 0 ? top(slab) : full : Frame.AIR);
        k.set(cx, h, cz, tread);
        k.apart(180, () -> heart(cx, h, cz));
        k.mark(BuildingCatalogue.PLACE_LIGHT, cx, h + 1, cz);
        String m = l.wealth == 2 && l.p.tradition() != Tradition.STEPPE ? "waxed_oxidized_cut_copper" : skin == Skin.CLAY ? "mud_brick" : t;
        BlockState shell = B(m.contains("copper") ? m : Stonework.full(m)), rise = B(m + "_stairs"), low = bottom(B(m + "_slab"));
        disc(7, h + 4, (x, z) -> disc(5, x, z) ? shell : low);
        disc(5, h + 5, (x, z) -> lip(5, x, z) ? stair(rise, inward(x, z), false) : shell);
        disc(3, h + 6, (x, z) -> x == 0 && z == 0 ? shell : low);
        k.set(cx, h + 7, cz, B("lightning_rod"));
    }

    private void roof(int y, String m) {
        BlockState s = B(m + "_stairs"), b = capFull(m), slab = bottom(B(m + "_slab"));
        int in = 2 * rl + 1;
        if (!small) disc(in + 2, y, (x, z) -> disc(in, x, z) ? b : slab);
        int up = small ? y : y + 1;
        if (cap == Cap.DOME && !small) { disc(in, up, (x, z) -> b); up++; }
        for (int r = in; r > 3; r -= 2, up++) { int e = r; disc(r, up, (x, z) -> lip(e, x, z) ? stair(s, inward(x, z), false) : b); }
        if (cap == Cap.SPIRE) disc(3, up++, (x, z) -> b);
        disc(3, up, (x, z) -> x == 0 && z == 0 ? b : cap == Cap.DOME ? slab : stair(s, inward(x, z), false));
        if (cap == Cap.SPIRE) k.set(cx, ++up, cz, b);
        BlockState ball = B(m + "_wall");
        k.set(cx, up + 1, cz, ball.isAir() ? B("cobblestone_wall") : ball);
        k.set(cx, up + 2, cz, B("lightning_rod"));
    }

    private interface Cell { BlockState at(int x, int z); }

    private void disc(int s, int y, Cell c) {
        int r = s >> 1;
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) if (s == 3 || disc(s, x, z)) k.set(cx + x, y, cz + z, c.at(x, z));
    }
}
