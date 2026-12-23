package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Walls and roofs in the manner of the tradition ({@link Look}): one storey of wall round a box, split into bays with
 * windows; roofs over one or several boxes that run into each other; flat roofs with parapets.
 */
final class Shell {
    final Kit k;
    final Frame f;
    final Look l;

    Shell(Kit k) {
        this.k = k;
        this.f = new Frame(k);
        this.l = new Look(f);
        this.parapet = l.flat ? new int[]{0, 0, 1, 2, 3, 4}[(int) (6 * k.roll(504))] : 0;
        k.vacant = l.repair == 0;
        k.last = () -> Upkeep.run(this);
    }

    // ================================================================================================= walls

    /** Windows two rows high under a low ceiling too, right up to the beam. */
    boolean tall;
    /** Width of a window bay where walls are massive; 0: as the wall has it. */
    double bay;
    /** The flat roofs drawn so far: their walls and the row of the beams. */
    record Flat(Box b, int y) { }
    final List<Flat> flats = new ArrayList<>();

    /** How the windows are spaced (0..3), one habit for the whole house. */
    int rhythm;
    /** A side along a second street, with windows like the front. */
    Direction street;
    /** A lower building against the walls: no windows look into its roof. */
    Box blind;

    /** A side that stands against a neighbour's wall. */
    boolean party(Direction q, Box b) {
        if (q == Direction.SOUTH && k.s.joinBack()) return b.z1() == k.d - 1;
        return b.x0() == 0 && q == Direction.WEST && k.s.joinLeft() || b.x1() == k.w - 1 && q == Direction.EAST && k.s.joinRight();
    }

    /** Which cells of a face look into the open (not into another box of the same house). */
    boolean[] open(Face a, Box self, List<Box> all) {
        boolean[] o = new boolean[a.n];
        for (int i = 0; i < a.n; i++) {
            o[i] = true;
            for (Box b : all) if (b != self && b.in(a.px(i, 1), a.pz(i, 1))) o[i] = false;
        }
        return o;
    }

    /** No windows towards the lower building. */
    void blind(Face a, boolean[] win) {
        if (blind != null) for (int i = 0; i < a.n; i++) win[i] &= !blind.in(a.px(i, 1), a.pz(i, 1));
    }

    /** One storey of wall round a box, rows y0..y1; other boxes of the house are in {@code all}. */
    void storey(Box b, List<Box> all, int y0, int y1, Wall w, boolean windows) {
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            boolean blank = party(q, b);
            boolean[] out = open(a, b, all);
            if (blank) java.util.Arrays.fill(out, false);
            boolean[] win = windows ? windows(a.n, q, out, w, y0 > 1) : new boolean[a.n];
            blind(a, win);
            side(a, y0, y1, w, win, out, blank);
        }
    }

    /**
     * Where the windows stand on a wall of n cells. The front has a long row, the back only a few; hot and cold countries
     * keep their openings small and far apart.
     */
    boolean[] windows(int n, Direction q, boolean[] out, Wall w, boolean upper) {
        boolean[] r = new boolean[n];
        boolean front = q == Direction.NORTH || q == street;
        if (w == Wall.LATTICE && front && upper) {
            for (int i = 1; i < n - 1; i++) {
                int d = Math.min(i, n - 1 - i);
                r[i] = rhythm == 1 ? d % 3 != 1 : rhythm == 2 ? d % 4 > 1 || d > 0 && 2 * d >= n - 2 : d % 2 == 0 && (n % 2 == 1 || d != n / 2 - 1 || n < 8);
            }
        } else if (upper && (l.t == Tradition.COAST || l.t == Tradition.INLAND || l.t == Tradition.WET_HILLS || l.t == Tradition.TROPICS)) {
            for (int i = 1; i < n - 1; i++) {
                int d = Math.min(i, n - 1 - i);
                r[i] = (front || d > 1) && switch (front ? rhythm : 0) {
                    case 1 -> d % 2 == 0;
                    case 2 -> d % 3 == 2 || 2 * d == n - 1;
                    case 3 -> d % 4 > 1;
                    default -> d % 3 != (n % 3 == 1 ? 0 : 1);
                };
            }
        } else {
            int[] p = Frame.posts(n, bay > 0 ? bay : (w == Wall.MUD || w == Wall.STONE || w == Wall.LIME || w == Wall.TURF ? 5 : 4) + (rhythm == 1 ? -0.8 : rhythm == 2 ? 1 : 0));
            for (int j = 0; j + 1 < p.length; j++) {
                int s = p[j] + p[j + 1], c = 2 * j + 1 < p.length - 1 ? s / 2 : (s + 1) / 2;
                r[c] = true;
                if (2 * j + 1 == p.length - 1 && (s & 1) == 1) r[s / 2] = true;   // the middle bay stays symmetric
            }
        }
        if (n <= 5) for (int i = 0; i < n; i++) r[i] = 2 * i == n - 1 || n == 4 && i == 1;
        for (int i = 0; i < n; i++) {
            if (q == Direction.SOUTH && Math.floorDiv(i, 3) % 2 == 1) r[i] = false;
            r[i] &= out[i] && i > 0 && i < n - 1;
        }
        return r;
    }

    /** One storey of one side. {@code win}: window cells; {@code out}: cells that look into the open; {@code blank}: a party wall. */
    void side(Face a, int y0, int y1, Wall w, boolean[] win, boolean[] out, boolean blank) {
        int n = a.n, wy = y0 + 1, wh = y1 - y0 >= (tall ? 2 : 3) && w != Wall.TURF ? 2 : 1;
        if (w == Wall.TURF && l.boardFront && a.out == Direction.NORTH) w = Wall.BOARDS;
        boolean framed = w == Wall.PLASTER || w == Wall.BRICK || w == Wall.WEAVE || w == Wall.BOARDS;
        int[] posts = Frame.posts(n, l.framing == 1 || w == Wall.BOARDS && l.painted() ? n - 1 : w == Wall.BOARDS ? 5 : 3);
        boolean rail = l.framing == 2 && (w == Wall.PLASTER || w == Wall.BRICK) && y1 - y0 > 2;
        for (int i = 0; i < n; i++) {
            boolean corner = i == 0 || i == n - 1, inner = !out[i] && !blank && !corner;
            boolean post = corner && w != Wall.LIME && w != Wall.MUD && w != Wall.TURF || !win[i] && (framed && Frame.has(posts, i) || w == Wall.LATTICE && i % 6 == 3);
            for (int y = y0; y <= y1; y++) {
                if (w == Wall.LOGS) {
                    boolean mine = (y & 1) == (a.out.getAxis() == Direction.Axis.Z ? 0 : 1);
                    if (inner) a.set(i, y, 0, l.board);
                    else if (!corner || mine) a.set(i, y, 0, Frame.log(l.log, Direction.Axis.X));
                    continue;
                }
                if (y == 0 && w == Wall.BOARDS && !inner && l.t == Tradition.NORTH_COAST) a.paint(i, 0, l.plinth);
                else if (inner) a.set(i, y, 0, w == Wall.STONE || w == Wall.LIME || w == Wall.MUD || w == Wall.TURF ? cell(a, i, y, w, y0) : l.board);
                else if (w == Wall.STONE) a.paint(i, y, corner ? l.quoin : y == 0 ? l.plinth : l.stone);
                else if (post) a.set(i, y, 0, l.post);
                else if (blank) a.paint(i, y, l.party);
                else if (rail && y == y0) a.set(i, y, 0, Frame.log(l.post, Direction.Axis.X));
                else a.set(i, y, 0, cell(a, i, y, w, y0));
            }
        }
        if (w == Wall.STONE && l.courses != null && y0 == 0 && y1 > 1) for (int i = 1; i < n - 1; i++) if (out[i] || blank) a.set(i, 2, 0, l.courses.at(a.px(i, 0), 2, a.pz(i, 0)));
        if (w == Wall.BRICK && y1 - y0 >= 3) for (int i = 1; i < n - 1; i++) if (!win[i] && out[i] && !Frame.has(posts, i) && (i == 1 || i == n - 2)) a.set(i, y0 + 2, 0, Frame.log(l.post, Direction.Axis.X));
        if (w == Wall.LOGS && !blank && y0 == 0) for (int y = y0; y <= y1; y++) {   // crossed log ends
            if ((y & 1) != (a.out.getAxis() == Direction.Axis.Z ? 0 : 1)) continue;
            BlockState end = Frame.log(l.log, Direction.Axis.X);
            if (out[0]) a.put(-1, y, 0, end);
            if (out[n - 1]) a.put(n, y, 0, end);
        }
        if (blank) return;
        for (int i = 0; i < n; i++) if (win[i]) for (int y = wy; y < wy + wh; y++) a.set(i, y, 0, l.pane);
        if (w == Wall.LATTICE) { lattice(a, y0, y1, win, out, wy, wh); return; }
        boolean shut = w != Wall.STONE && w != Wall.MUD && w != Wall.WEAVE && w != Wall.TURF || w == Wall.STONE && y0 == 0 && l.single == Wall.STONE;
        for (int i = 0; i < n; i++) {
            if (!win[i]) continue;
            boolean l0 = win[i - 1], r0 = win[i + 1];
            if (shut) for (int y = wy; y < wy + wh; y++) {
                if (!l0 && !(i > 1 && win[i - 2])) a.put(i - 1, y, 1, Kit.shutter(l.shutter, Direction.NORTH));
                if (!r0) a.put(i + 1, y, 1, Kit.shutter(l.shutter, Direction.NORTH));
            }
            if (w == Wall.STONE) a.paint(i, wy + wh, l.lintel);
            if (w == Wall.MUD && wy + wh <= y1) a.set(i, wy + wh, 0, Frame.log(l.post, Direction.Axis.X));
        }
    }

    private BlockState cell(Face a, int i, int y, Wall w, int y0) {
        Paint p = switch (w) {
            case STONE -> y == 0 ? l.plinth : l.stone;
            case LIME, MUD, TURF -> y == 0 && y0 == 0 ? l.foot : l.infill;
            case BOARDS -> l.boards;
            default -> l.infill;
        };
        return p.at(a.px(i, 0), y, a.pz(i, 0));
    }

    private void lattice(Face a, int y0, int y1, boolean[] win, boolean[] out, int wy, int wh) {
        int n = a.n;
        boolean ladder = l.lattice.is(Blocks.LADDER) || y0 < 2;   // the strong grid is a cell deep: beside a yard it would shut the way out
        BlockState lat = ladder ? facing(Blocks.LADDER.defaultBlockState(), Direction.NORTH) : l.lattice;
        for (int i = 0; i < n; i++)
            for (int y = y0; y <= y1; y++) {
                if (win[i] && y >= wy && y < wy + wh || !out[i] && i > 0 && i < n - 1) continue;
                if (ladder && (a.at(i, y, 0).is(l.post.getBlock()) || y > y0 && (win[i] || (i + (wy < 9 ? 0 : 1)) % 4 > 1))) continue;   // a row under the windows, and here and there a strip between them
                a.put(i, y, 1, lat);
            }
        if (!ladder && out[0]) for (int y = y0; y <= y1; y++) a.put(-1, y, 1, lat);
    }

    /** The level course between or above storeys: a beam in timber countries, wall in the others. */
    void course(Box b, int y) {
        for (Direction q : Frame.SIDES) course(f.face(b, q), y);
    }

    void course(Face a, int y) {
        boolean wall = l.above == Wall.LIME || l.above == Wall.MUD, painted = l.painted() && l.above == Wall.BOARDS;
        for (int i = 0; i < a.n; i++) if (wall) a.paint(i, y, l.infill); else if (painted) { if (i == 0 || i == a.n - 1) a.set(i, y, 0, l.post); else a.paint(i, y, l.boards); } else a.set(i, y, 0, Frame.log(l.post, Direction.Axis.X));
    }

    // ================================================================================================= roofs

    /** Roof ends. */
    static final int GABLE = 0, HIP = 1, HALF = 2;

    /**
     * A box to roof: ridge along x or along z, its ends gabled, hipped or half hipped, eaves and gable overhang in blocks.
     * {@code against}: a side that butts against a higher wall (the box ends one cell before that wall), or null.
     */
    record Part(Box b, boolean alongX, int ends, int eave, int verge, Direction against) {
        Part(Box b, boolean alongX, boolean hip, int eave, int verge) { this(b, alongX, hip ? HIP : GABLE, eave, verge, null); }

        Part(Box b, boolean alongX, int ends, int eave, int verge) { this(b, alongX, ends, eave, verge, null); }
    }

    /** What fills the gables. */
    Paint gable = null;

    /**
     * Pitched roofs over boxes whose walls end at row {@code y - 1}; they run into each other. {@code high}: a plate row more
     * and boarded eaves (two-storey houses under a low roof).
     */
    void cover(int y, boolean high, Part... ps) { cover(y, high, List.of(), ps); }

    /** The same with small roofs of their own on top (dormers). */
    void cover(int y, boolean high, List<Roof> more, Part... ps) {
        List<Roof> rs = new ArrayList<>();
        Box[] walls = new Box[ps.length];
        int base = l.pitch == 1 && high ? y : y - 1;
        for (int j = 0; j < ps.length; j++) {
            Part p = ps[j];
            Box b = walls[j] = p.b;
            boolean jl = party(Direction.WEST, b) || p.against == Direction.WEST, jr = party(Direction.EAST, b) || p.against == Direction.EAST;
            boolean jn = p.against == Direction.NORTH, js = p.against == Direction.SOUTH, hip = p.ends == HIP;
            int ex = p.alongX && !hip ? p.verge : p.eave, ez = p.alongX || hip ? p.eave : p.verge;
            int kick = l.pitch == 2 && p.eave == 2 ? 2 : 0, lo = l.pitch == 2 && p.eave > 2 ? base - p.eave + 2 : base;
            Roof r = new Roof(jl ? b.x0() : Math.max(0, b.x0() - ex), jn ? b.z0() : Math.max(0, b.z0() - ez), jr ? b.x1() : Math.min(k.w - 1, b.x1() + ex), js ? b.z1() : Math.min(k.d - 1, b.z1() + ez), lo, l.pitch, kick);
            int half = p.ends == HALF ? halfHip(r, p.alongX) : 0;
            if (!jn && (p.alongX || hip || half > 0)) r.slope(Direction.NORTH, p.alongX ? 0 : half);
            if (!js && (p.alongX || hip || half > 0)) r.slope(Direction.SOUTH, p.alongX ? 0 : half);
            boolean valley = !p.alongX && p.against == null;   // a gable to the street between joined houses: the roof falls to the common walls
            if ((!jl || valley) && (!p.alongX || hip || half > 0)) r.slope(Direction.WEST, p.alongX ? half : 0);
            if ((!jr || valley) && (!p.alongX || hip || half > 0)) r.slope(Direction.EAST, p.alongX ? half : 0);
            if (jl) r.noVerge = Direction.WEST;
            if (jr) r.noVerge = Direction.EAST;
            if (jn) r.noVerge = Direction.NORTH;
            if (js) r.noVerge = Direction.SOUTH;
            rs.add(r);
        }
        List<Roof> all = new ArrayList<>(rs);
        all.addAll(more);
        f.roofs(l.tile, all.toArray(new Roof[0]));
        if (l.turf) turf(rs);
        if (l.pitch == 1 && high) for (Roof r : rs) f.soffit(r, l.tile.soffit(), walls);
        Paint g = gable != null ? gable : gablePaint();
        for (Box b : walls) {
            for (Direction q : Frame.SIDES) f.upToRoof(f.face(b, q), y, party(q, b) ? l.party : g, l.above == Wall.STONE ? l.stoneSlab : l.boardSlab);
        }
    }

    /** Between some joined houses the wall goes up through the roof, a step of stone over the tiles, to keep a fire from the neighbour. */
    void fireWall(Box b) {
        if (!k.s.joinLeft() || b.x0() != 0 || l.flat || l.turf || k.roll(192) > 0.4) return;
        for (int z = 0; z < k.d; z++) {
            int t = k.roofTopY(0, z);
            if (t < 1 || t > 200) continue;
            k.set(0, t, z, l.stone.at(0, t, z));
            k.set(0, t + 1, z, l.stoneSlab);
        }
    }

    /** How high above the eaves a half hip begins: about the middle of the gable; even under a steep roof, so that its stairs meet. */
    private int halfHip(Roof r, boolean alongX) {
        int rows = ((alongX ? r.z1 - r.z0 : r.x1 - r.x0)) / 2, ridge = r.pitch == 1 ? rows : r.kick + 2 * (rows - r.kick);
        int q = (int) Math.round(ridge * 0.55);
        return Math.max(2, r.pitch == 1 ? q : q / 2 * 2);
    }

    /**
     * The single slope of a lean-to that falls away from a higher wall. {@code b}: its walls, the one towards {@code up} being the
     * wall of the house; they end at row {@code y - 1}.
     */
    void pent(Box b, Direction down, int y) {
        Direction up = down.getOpposite();
        int x0 = b.x0() + (up == Direction.WEST ? 1 : -1), x1 = b.x1() + (up == Direction.EAST ? -1 : 1), z0 = b.z0() + (up == Direction.NORTH ? 1 : -1), z1 = b.z1() + (up == Direction.SOUTH ? -1 : 1);
        if (party(Direction.WEST, b)) x0 = b.x0();
        if (party(Direction.EAST, b)) x1 = b.x1();
        Roof r = new Roof(Math.max(0, x0), Math.max(0, z0), Math.min(k.w - 1, x1), Math.min(k.d - 1, z1), y - 1, 1, 0).slope(down, 1);
        r.noVerge = up;
        f.roofs(l.tile, r);
        for (Direction q : Frame.SIDES) if (q != up) f.upToRoof(f.face(b, q), y, l.below == Wall.STONE ? l.boards : l.infill, l.below == Wall.STONE ? l.boardSlab : l.infillSlab);
    }

    /**
     * The roof of a small gabled dormer, three wide, on the slope of a steep roof towards the street; its window stands at
     * {@code z} in row {@code y}, where the main roof has its stair, and goes in with {@link #dormerWindow}.
     */
    Roof dormer(int cx, int z, int y) {
        Roof r = new Roof(cx - 1, z, cx + 1, z + 4, y + 1, 2, 0, Direction.WEST, Direction.EAST);
        r.noVerge = Direction.SOUTH;
        return r;
    }

    void dormerWindow(int cx, int z, int y) {
        k.set(cx, y, z, l.pane);
        for (int s = -1; s <= 1; s += 2) k.set(cx + s, y, z, l.boards.at(cx + s, y, z));
    }

    /** What the ends of a roof look like, by the habit of the region. */
    int ends() {
        double q = k.rnd();
        return q < l.hip ? HIP : q < l.hip + l.half ? HALF : GABLE;
    }

    Paint gablePaint() {
        return switch (l.single) {
            case STONE -> l.stone;
            case LIME, MUD, BRICK -> l.infill;
            case PLASTER -> l.gableBoards ? l.boards : l.infill;
            default -> l.boards;
        };
    }

    /** A small window high in the gables of a pitched roof, where there is room for it. */
    void gableWindows(Box b, int y) {
        for (Direction q : Frame.SIDES) {
            if (party(q, b)) continue;
            Face a = f.face(b, q);
            int c = a.n / 2, y1 = y + 1;
            for (int i = (a.n & 1) == 0 ? c - 1 : c; i <= c; i++) {
                if (!Kit.full(a.at(i, y1, 0)) || !Kit.full(a.at(i, y1 + 1, 0)) || !Kit.full(a.at(i - 1, y1, 0)) || !Kit.full(a.at(i + 1, y1, 0))) continue;
                if (!a.free(i, y1, 1)) continue;
                a.set(i, y1, 0, l.pane);
            }
        }
    }

    /** Living turf over the boards: full sods, the board edge showing at the eaves. */
    private void turf(List<Roof> rs) {
        for (Roof r : rs)
            for (int x = r.x0; x <= r.x1; x++)
                for (int z = r.z0; z <= r.z1; z++) {
                    int t = k.roofTopY(x, z);
                    boolean edge = x == r.x0 || x == r.x1 || z == r.z0 || z == r.z1;
                    if (k.roofTopHalf(x, z) != r.at(x, z)[0] + 1 ) continue;
                    if (edge) { k.set(x, t, z, l.tile.full().at(x, t, z)); k.sod(x, z, t); continue; }
                    double h = k.h(x, 5, z);
                    k.set(x, t, z, B(h < 0.2 ? "moss_block" : "grass_block"));
                    k.sod(x, z, t);
                    if (h > 0.62) k.put(x, t + 1, z, B(h > 0.95 ? "dandelion" : h > 0.9 ? "oxeye_daisy" : h > 0.86 ? "fern" : "short_grass"));
                }
    }

    /** A plank ceiling under a pitched roof. */
    void ceiling(Box b, int y) {
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) if (k.free(x, y, z)) { k.set(x, y, z, bottom(l.boardSlab)); k.loft.put(k.plotX(x, z), k.plotZ(x, z), y + k.vy); }
        if (l.packing == null) return;
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) {
            if (!k.free(x, y + 1, z) || k.loft.get(k.plotX(x, z), k.plotZ(x, z), Integer.MIN_VALUE) != y + k.vy || k.roofUnderY(x, z) == Integer.MAX_VALUE) continue;
            boolean seen = false;   // not behind a window in the gable
            for (Direction q : Frame.SIDES) for (int i = 1; i < 3; i++) seen |= k.at(x + i * q.getStepX(), y + 1, z + i * q.getStepZ()).getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock;
            if (seen) continue;
            k.set(x, y + 1, z, l.packing);
            if (k.free(x, y + 2, z)) k.set(x, y + 2, z, l.covering);   // and so that nothing appears in the dark up there
        }
    }

    /** The edge of a flat roof: horns at the corners, a level coping, merlons, a raised middle, or raised corners. */
    private final int parapet;

    /** A flat roof: beams and clay at row y, a parapet above the walls, beam ends in the outer face. */
    void flat(Box b, List<Box> higher, int y, boolean railOnly) {
        flats.add(new Flat(b, y));
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean in = false;
            for (Box h : higher) in |= h.in(x, z);
            if (!in || b.inside(x, z)) if (!in) k.set(x, y, z, b.inside(x, z) ? l.floor.at(x, y, z) : l.infill.at(x, y, z));
        }
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) {
                boolean in = false;
                for (Box h : higher) in |= h.in(a.px(i, 0), a.pz(i, 0));
                if (in) continue;
                boolean corner = i == 0 || i == a.n - 1;
                if (railOnly && !corner) a.set(i, y + 1, 0, l.fence);
                else a.paint(i, y + 1, l.infill);
                int c = Math.min(i, a.n - 1 - i);
                boolean cap = switch (parapet) { case 1 -> true; case 2 -> c % 2 == 0; case 3 -> corner || Math.abs(2 * i - a.n + 1) < 4; case 4 -> c < 2; default -> corner; };
                if (corner || !railOnly && (cap || parapet == 0 && l.t == Tradition.SAVANNA && i % 3 == 1)) {
                    if (parapet == 3 && !corner && !railOnly || parapet == 4 && corner) { a.paint(i, y + 2, l.infill); a.set(i, y + 3, 0, bottom(l.infillSlab)); }
                    else a.set(i, y + 2, 0, bottom(l.infillSlab));
                }
                if (!party(q, b) && !corner && i % 2 == (a.n % 2 == 0 ? 1 : 0)) a.put(i, y - (l.t == Tradition.SAVANNA ? 1 : 0), 1, facing(B(l.frameWood + "_button"), Direction.NORTH).trySetValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.WALL));
            }
        }
    }

    // ================================================================================================= simple buildings

    /**
     * A plain one-room building on a box: floor, walls of {@code high} rows (on a stone footing when they are of timber),
     * plate, roof and ceiling. Returns the first row above the plate.
     */
    int simple(Box b, int high, Wall w, boolean windows, boolean alongX, int eave) {
        return simple(b, high, w, windows, alongX, eave, k.chance(l.hip) && l.hip > 0.5, true);
    }

    int simple(Box b, int high, Wall w, boolean windows, boolean alongX, int eave, boolean hip, boolean ceiling) {
        List<Box> all = List.of(b);
        boolean timber = w != Wall.STONE && w != Wall.LIME && w != Wall.MUD && w != Wall.TURF;
        f.floor(b, -1, timber ? l.floor : f.mix(Look.name(l.p.rubble()), Look.name(l.p.dressed()), 28));
        f.hollow(b, 0, high);
        if (timber) {
            for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth); }
            storey(b, all, 1, high - 1, w, false);
        } else storey(b, all, 0, high - 1, w, false);
        if (windows) for (Direction q : Frame.SIDES) if (!party(q, b)) {
            Face a = f.face(b, q);
            boolean[] win = windows(a.n, q, open(a, b, all), w, false);
            for (int i = 1; i < a.n - 1; i++) if (win[i]) for (int y = 1; y < (high > 3 ? 3 : 2); y++) {
                a.set(i, y, 0, l.pane);
                if (w == Wall.LATTICE) a.set(i, y, 1, Frame.AIR);
                else if (timber || w == Wall.LIME) { a.put(i - 1, y, 1, Kit.shutter(l.shutter, Direction.NORTH)); a.put(i + 1, y, 1, Kit.shutter(l.shutter, Direction.NORTH)); }
            }
        }
        for (Direction q : Frame.SIDES) plate(f.face(b, q), high, w);
        roof(b, high + 1, alongX, hip, eave, ceiling);
        return high + 1;
    }

    /** The row on top of a wall: a timber plate, or more of the same wall. */
    void plate(Face a, int y, Wall w) {
        for (int i = 0; i < a.n; i++) {
            if (w == Wall.LIME || w == Wall.MUD || w == Wall.TURF && !(l.boardFront && a.out == Direction.NORTH)) a.paint(i, y, l.infill);
            else if (w == Wall.STONE) a.paint(i, y, i == 0 || i == a.n - 1 ? l.quoin : l.stone);
            else if (w == Wall.BOARDS && l.painted()) { if (i == 0 || i == a.n - 1) a.set(i, y, 0, l.post); else a.paint(i, y, l.boards); }
            else a.set(i, y, 0, Frame.log(l.post, Direction.Axis.X));
        }
    }

    /** Pitched or flat roof over a box whose walls end at row y - 1. */
    void roof(Box b, int y, boolean alongX, boolean hip, int eave, boolean ceiling) {
        if (l.flat) { flat(b, List.of(), y - 1, false); return; }
        cover(y, false, new Part(b, alongX, hip, eave, 1));
        if (ceiling) ceiling(b, y - 1);
        if (l.pitch == 2) gableWindows(b, y);
    }

    /** Posts under a plate on stones: the open side of a shed. {@code x} and {@code z} cells of a rectangle's edge. */
    void posts(Face a, int high, double bay, int... skip) {
        for (int i : Frame.posts(a.n, bay)) {
            if (Frame.has(skip, i)) continue;
            a.set(i, 0, 0, l.quoin.at(a.px(i, 0), 0, a.pz(i, 0)));
            for (int y = 1; y < high; y++) a.set(i, y, 0, l.post);
        }
        for (int i = 0; i < a.n; i++) {
            a.set(i, high, 0, Frame.log(l.post, Direction.Axis.X));
        }
    }

    /** Clears shutters, lattice and window panes beside an opening of a face. */
    void clear(Face a, int i0, int i1, int y0, int y1) {
        for (int i = i0 - 1; i <= i1 + 1; i++) for (int y = y0; y <= y1; y++) {
            if (a.plot(i, 1) && (Kit.isShutter(a.at(i, y, 1)) || i >= i0 && i <= i1)) a.set(i, y, 1, Frame.AIR);
            if (i >= 0 && i < a.n && !Kit.full(a.at(i, y, 0)) && !a.free(i, y, 0) && !(a.at(i, y, 0).getBlock() instanceof net.minecraft.world.level.block.DoorBlock)) a.set(i, y, 0, i == 0 || i == a.n - 1 ? l.post : cell(a, i, y, l.single, 0));
        }
    }

    /** Makes one cell of a wall solid: no window, no shutters that belonged to it, {@code s} instead (a chimney breast). {@code out}: the outer side. */
    void solid(int x, int z, Direction out, int y0, int y1, BlockState s) {
        Direction a = out.getClockWise();
        for (int y = y0; y < y1; y++) {
            BlockState now = k.at(x, y, z);
            boolean pane = !Kit.full(now);
            if (!pane && !now.ignitedByLava()) continue;   // plaster and masonry do not burn: no patch of another stone in the front
            BlockState beside = k.at(x + a.getStepX(), y, z + a.getStepZ()), other = k.at(x - a.getStepX(), y, z - a.getStepZ());
            k.set(x, y, z, !pane ? s : Kit.full(beside) && !beside.ignitedByLava() ? beside : Kit.full(other) && !other.ignitedByLava() ? other : s);
            if (!pane) continue;
            for (int i = -1; i <= 1; i += 2) {
                int sx = x + a.getStepX() * i, sz = z + a.getStepZ() * i;
                if (!Kit.isShutter(k.at(sx + out.getStepX(), y, sz + out.getStepZ()))) continue;
                if (k.at(sx + a.getStepX() * i, y, sz + a.getStepZ() * i).getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock) continue;
                k.set(sx + out.getStepX(), y, sz + out.getStepZ(), Frame.AIR);
            }
        }
    }

    /** A cell on the ground beside a door. */
    boolean nearDoor(int x, int z) {
        return k.nearDoor(x, z);
    }

    /** An opening through a wall under a lintel. */
    void opening(Face a, int i0, int i1, int high) {
        clear(a, i0, i1, 0, high);
        for (int i = i0; i <= i1; i++) {
            for (int y = 0; y < high; y++) a.set(i, y, 0, Frame.AIR);
            a.set(i, high, 0, Frame.log(l.post, Direction.Axis.X));
        }
    }

    /** A plank door with a lintel, the wall beside it made whole. */
    void door(Face a, int i, boolean hinge) {
        clear(a, i, i, 0, 2);
        a.set(i, 2, 0, l.single == Wall.LIME ? l.infill.at(a.px(i, 0), 2, a.pz(i, 0)) : Frame.log(l.post, Direction.Axis.X));
        f.door(a, i, 0, l.door, hinge);
    }

    /** A trade sign on a bracket that stands out over the street at row y. */
    void sign(Face a, int i, int y) {
        if (!a.plot(i, 1) || !a.free(i, y, 1) && !Kit.isShutter(a.at(i, y, 1))) return;
        String w = l.frameWood.equals("bamboo") ? "oak" : l.frameWood;
        a.set(i, y, 1, facing(B(w + "_wall_hanging_sign"), Direction.EAST));
    }

    /** Boards of a jutting floor or balcony, seen from below. */
    BlockState deck() { return top(l.boardSlab); }
}
