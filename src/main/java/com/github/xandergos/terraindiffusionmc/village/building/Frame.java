package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.axis;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * The carpenter's and mason's tools of the designs, on top of the {@link Kit}: boxes with four faces that are drawn as if
 * each looked north, facades split into bays by rule, and roofs as sets of sloping planes.
 *
 * <p>The way a house comes about follows the split grammars of Mueller et al. (2006), "Procedural modeling of buildings"
 * (ACM Trans. Graph. 25(3)): a mass model of a few boxes with roofs, each face split into storeys, each storey into bays
 * by absolute and relative sizes ({@link #split}), each bay into post, window and infill. The masses and the rules are those
 * of the regional houses; what the paper does with occlusion queries is done here by drawing order (lower parts first,
 * higher parts over them).
 */
final class Frame {
    final Kit k;

    Frame(Kit k) {
        this.k = k;
    }

    // ================================================================================================= masses

    /** A box of wall lines (inclusive), in the building's frame. */
    record Box(int x0, int z0, int x1, int z1) {
        int w() { return x1 - x0 + 1; }

        int d() { return z1 - z0 + 1; }

        boolean in(int x, int z) { return x >= x0 && x <= x1 && z >= z0 && z <= z1; }

        /** Strictly inside the walls. */
        boolean inside(int x, int z) { return x > x0 && x < x1 && z > z0 && z < z1; }

        Box grow(int n) { return new Box(x0 - n, z0 - n, x1 + n, z1 + n); }
    }

    Face face(Box b, Direction out) {
        return switch (out) {
            case EAST -> new Face(b.x1, b.z0, b.d(), out);
            case SOUTH -> new Face(b.x1, b.z1, b.w(), out);
            case WEST -> new Face(b.x0, b.z1, b.d(), out);
            default -> new Face(b.x0, b.z0, b.w(), Direction.NORTH);
        };
    }

    static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /**
     * One side of a box: cells {@code i} along it (clockwise round the box), height {@code y}, and {@code o} blocks outwards
     * (negative: into the house). States are given as for a wall whose outside looks north.
     */
    final class Face {
        final int x, z, n;
        final Direction out, along;
        private final Rotation r;

        Face(int x, int z, int n, Direction out) {
            this.x = x;
            this.z = z;
            this.n = n;
            this.out = out;
            this.along = out.getClockWise();
            this.r = switch (out) {
                case EAST -> Rotation.CLOCKWISE_90;
                case SOUTH -> Rotation.CLOCKWISE_180;
                case WEST -> Rotation.COUNTERCLOCKWISE_90;
                default -> Rotation.NONE;
            };
        }

        int px(int i, int o) { return x + along.getStepX() * i + out.getStepX() * o; }

        int pz(int i, int o) { return z + along.getStepZ() * i + out.getStepZ() * o; }

        void set(int i, int y, int o, BlockState s) { k.set(px(i, o), y, pz(i, o), s.rotate(r)); }

        /** Only where nothing stands yet and inside the plot. */
        void put(int i, int y, int o, BlockState s) {
            int a = px(i, o), b = pz(i, o);
            if (a >= 0 && b >= 0 && a < k.w && b < k.d + k.garden && k.free(a, y, b)) k.set(a, y, b, s.rotate(r));
        }

        void paint(int i, int y, Paint p) { looks = out; k.set(px(i, 0), y, pz(i, 0), p.at(px(i, 0), y, pz(i, 0)).rotate(r)); looks = null; }

        boolean free(int i, int y, int o) { return k.free(px(i, o), y, pz(i, o)); }

        BlockState at(int i, int y, int o) { return k.at(px(i, o), y, pz(i, o)); }

        /** The step outside cell i lies on the plot. */
        boolean plot(int i, int o) { int a = px(i, o), b = pz(i, o); return a >= 0 && b >= 0 && a < k.w && b < k.d + k.garden; }
    }

    /** What a wall is made of, cell by cell (weathering, mixed stones). */
    interface Paint {
        BlockState at(int x, int y, int z);
    }

    static Paint plain(BlockState s) {
        return (x, y, z) -> s;
    }

    /** The side the cell being painted looks to (in the current view's frame), for {@link Paint}s that weather; null: unknown. */
    Direction looks;

    /** Limewash that has come off the bricks in patches near the ground, where rain splashes: {@code share} per cent there. */
    Paint limed(double share) {
        BlockState m = B("smooth_quartz"), bare = B("quartz_bricks");
        return (x, y, z) -> {
            if (y > 2 || x == 0 && y == 0 && z == 0) return m;   // (the cell 0,0,0 stands for the wall as such)
            int wx = k.worldX(x, z), wy = k.s.groundY() + y, wz = k.worldZ(x, z);
            return Stonework.patch(wx, wy, wz, 4, 2, 61) < share / 100 * (y < 1 ? 1.6 : y < 2 ? 1 : 0.5) * (0.7 + 0.6 * Stonework.hash(wx, wy, wz, 3)) ? bare : m;
        };
    }

    /** A main material with patches of others: {@code share} per cent of each, a few blocks wide, soft at the edges. */
    Paint mix(String main, Object... others) {
        BlockState m = B(main);
        BlockState[] o = new BlockState[others.length / 2];
        double[] q = new double[o.length];
        double s = 0;
        for (int i = 0; i < o.length; i++) {
            o[i] = B((String) others[2 * i]);
            q[i] = s += ((Number) others[2 * i + 1]).doubleValue() / 100;
        }
        return (x, y, z) -> {
            int wx = k.worldX(x, z), wy = k.s.groundY() + y, wz = k.worldZ(x, z);
            for (int i = 0; i < o.length; i++) {
                double share = i == 0 ? q[0] : q[i] - q[i - 1];
                if (Stonework.patch(wx, wy, wz, 4, 2, 61 + 7 * i) < share * (0.7 + 0.6 * Stonework.hash(wx, wy, wz, 3))) return o[i];
            }
            return m;
        };
    }

    // ================================================================================================= split rules

    /**
     * Splits a length into parts: positive sizes are absolute, negative ones relative (they share what is left in proportion),
     * as in the split rules of the paper. Returns the start of each part and the end as last entry.
     */
    static int[] split(int length, double... parts) {
        double fixed = 0, rel = 0;
        for (double p : parts) if (p > 0) fixed += p; else rel -= p;
        double left = Math.max(0, length - fixed), at = 0;
        int[] r = new int[parts.length + 1];
        for (int i = 0; i < parts.length; i++) {
            at += parts[i] > 0 ? parts[i] : rel == 0 ? 0 : left * -parts[i] / rel;
            r[i + 1] = (int) Math.round(at);
        }
        r[parts.length] = length;
        return r;
    }

    /** Post positions on a wall of n cells: both corners and evenly between them, about {@code bay} apart; symmetric. */
    static int[] posts(int n, double bay) {
        int m = Math.max(1, (int) Math.round((n - 1) / bay));
        int[] r = new int[m + 1];
        for (int j = 0; j <= m / 2; j++) {
            r[j] = (int) Math.round(j * (n - 1) / (double) m);
            r[m - j] = n - 1 - r[j];
        }
        return r;
    }

    static boolean has(int[] a, int v) {
        for (int i : a) if (i == v) return true;
        return false;
    }

    // ================================================================================================= roofs

    /** A sloping plane: it rises from the line {@code from} (outermost row) towards {@code up}, starting {@code lift} half blocks above the base. */
    record Plane(Direction up, int from, int lift) {
        int row(int x, int z) {
            return switch (up) {
                case EAST -> x - from;
                case WEST -> from - x;
                case SOUTH -> z - from;
                default -> from - z;
            };
        }
    }

    /** What a roof is covered with. */
    record Cover(Paint slab, Paint stair, Paint full, BlockState soffit, Cover verge) {
        Cover(Paint slab, Paint stair, Paint full, BlockState soffit) { this(slab, stair, full, soffit, null); }
    }

    /**
     * A roof over a rectangle: the lowest of its planes at every column. {@code pitch}: half blocks of rise per row, 1 (about
     * 27 degrees, slabs) or 2 (45 degrees, stairs); {@code kick}: that many rows (even) at the eaves lie at pitch 1 even
     * under a steep roof.
     */
    static final class Roof {
        final int x0, z0, x1, z1, base, pitch, kick;
        final List<Plane> planes = new ArrayList<>();

        /** @param slopes the sides the roof slopes down to; the others end in a gable or against a neighbour */
        Roof(int x0, int z0, int x1, int z1, int base, int pitch, int kick, Direction... slopes) {
            this.x0 = x0; this.z0 = z0; this.x1 = x1; this.z1 = z1;
            this.base = base; this.pitch = pitch; this.kick = pitch == 1 ? 0 : kick;
            for (Direction s : slopes) slope(s, 0);
        }

        /** Another plane; {@code lift} half blocks up makes it a half hip that only cuts the top of the gable. */
        Roof slope(Direction side, int lift) {
            planes.add(new Plane(side.getOpposite(), switch (side) { case WEST -> x0; case EAST -> x1; case NORTH -> z0; default -> z1; }, lift));
            return this;
        }

        /** On the outermost row of a gable end (barge boards). */
        boolean verge(int x, int z) {
            for (Direction s : SIDES) {
                if (s == noVerge) continue;
                boolean edge = switch (s) { case WEST -> x == x0; case EAST -> x == x1; case NORTH -> z == z0; default -> z == z1; };
                if (!edge) continue;
                boolean slopes = false;
                for (Plane p : planes) slopes |= p.up == s.getOpposite() && p.lift == 0;
                if (!slopes) return true;
            }
            return false;
        }

        /** A side without barge boards (against a neighbour or another roof). */
        Direction noVerge;

        boolean over(int x, int z) { return x >= x0 && x <= x1 && z >= z0 && z <= z1; }

        /** {lowest half block (absolute), thickness, upslope direction or -1 at a ridge}. */
        int[] at(int x, int z) {
            int best = Integer.MAX_VALUE, up = -1, th = 1, ties = 0;
            for (Plane p : planes) {
                int r = p.row(x, z), lo, t;
                if (pitch == 1 || r < kick) { lo = r; t = 1; }
                else { lo = kick + (r - kick) * 2; t = 2; }
                lo += p.lift;
                if (lo < best) { best = lo; up = p.up.get2DDataValue(); th = t; ties = 0; }
                else if (lo == best && Direction.from2DDataValue(up) == p.up.getOpposite()) ties = 1;
            }
            if (ties == 1 && th == 2) return new int[]{2 * base + best, 1, -1};
            return new int[]{2 * base + best, th, ties == 1 ? -1 : up};
        }
    }

    /**
     * Draws roofs that belong together: at every column the highest counts, so ridges run into each other and valleys form
     * where they meet; stair corners turn by the game's own rule. Steps between neighbours are closed with full blocks.
     */
    void roofs(Cover cover, Roof... rs) {
        int ax = Integer.MAX_VALUE, az = Integer.MAX_VALUE, bx = Integer.MIN_VALUE, bz = Integer.MIN_VALUE, eave = Integer.MAX_VALUE;
        for (Roof r : rs) { ax = Math.min(ax, r.x0); az = Math.min(az, r.z0); bx = Math.max(bx, r.x1); bz = Math.max(bz, r.z1); eave = Math.min(eave, 2 * r.base); }
        int[][][] f = new int[bx - ax + 3][bz - az + 3][];   // a rim of empty columns round it
        boolean[][] edge = new boolean[bx - ax + 3][bz - az + 3];
        for (Roof r : rs)
            for (int x = r.x0; x <= r.x1; x++)
                for (int z = r.z0; z <= r.z1; z++) {
                    int i = x - ax + 1, j = z - az + 1;
                    int[] c = r.at(x, z), o = f[i][j];
                    if (o != null && c[0] + c[1] <= o[0] + o[1]) continue;
                    f[i][j] = c;
                    edge[i][j] = cover.verge != null && r.verge(x, z);
                }
        for (int x = ax; x <= bx; x++)
            for (int z = az; z <= bz; z++) {
                int i = x - ax + 1, j = z - az + 1;
                int[] c = f[i][j];
                if (c == null) continue;
                int lo = c[0], y = Math.floorDiv(lo, 2), low = lo, higher = 0;
                for (Direction d : SIDES) {
                    int[] nb = f[i + d.getStepX()][j + d.getStepZ()];
                    if (nb == null) continue;
                    low = Math.min(low, nb[0] + nb[1]);
                    if (nb[0] > lo) higher++;
                }
                looks = c[2] < 0 ? null : Direction.from2DDataValue(c[2]).getOpposite();
                // where water runs together or lingers: valleys, the lowest rows
                int row = (lo - eave) / Math.max(1, rs[0].pitch);
                gather = higher > 1 ? 1 : row <= 0 ? 0.9 : row == 1 ? 0.35 : 0.08;
                Cover m = edge[i][j] ? cover.verge : cover;
                rim = f[i - 1][j] == null || f[i + 1][j] == null || f[i][j - 1] == null || f[i][j + 1] == null;
                if (c[1] == 2) k.set(x, y, z, stair(m.stair.at(x, y, z), Direction.from2DDataValue(c[2]), false));
                else k.set(x, y, z, (lo & 1) == 0 ? bottom(m.slab.at(x, y, z)) : top(m.slab.at(x, y, z)));
                for (int yy = y - 1; 2 * yy + 2 > low; yy--) k.set(x, yy, z, m.full.at(x, yy, z));
                k.roofBottom.max(x, z, Math.min(lo, low));
                k.roofTop.max(x, z, lo + c[1]);
            }
        looks = null;
        gather = 0.2;
        rim = false;
    }

    /** The roof cell being painted lies on the edge of the roof. */
    boolean rim;

    /** How much of the rain the roof cell being painted gathers, 0..1. */
    double gather = 0.2;

    /** A round roof: a cone of {@code pitch} half blocks per block over a circle, from its eave at row {@code base}; it rises in even rings. */
    void cone(double cx, double cz, double r, int base, double pitch, Cover m) {
        round(cx, cz, r, base, q -> (int) Math.floor(Math.floor(r - q + 0.3) * pitch), m);
    }

    /** A dome of {@code rise} times its radius in height over a circle, from row {@code base}. */
    void dome(double cx, double cz, double r, int base, double rise, Cover m) {
        round(cx, cz, r, base, q -> (int) Math.floor(2 * rise * Math.sqrt(Math.max(0, r * r - q * q))), m);
    }

    /** A roof over a circle; {@code height}: half blocks above the base by distance from the axis. */
    private void round(double cx, double cz, double r, int base, java.util.function.DoubleToIntFunction height, Cover m) {
        int a = (int) Math.ceil(r), ox = (int) Math.floor(cx) - a - 1, oz = (int) Math.floor(cz) - a - 1, n = 2 * a + 4;
        field(ox + 1, oz + 1, ox + n - 2, oz + n - 2, base, (x, z) -> {
            double q = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz));
            return q > r ? OPEN : 2 * base + height.applyAsInt(q);
        }, m);
    }

    /** No roof over a cell. */
    static final int OPEN = Integer.MAX_VALUE;

    /** A roof of any shape over the cells of a rectangle; {@code height}: its height by cell in half blocks from row 0, or {@link #OPEN}; its eaves lie in row {@code base}. */
    void field(int x0, int z0, int x1, int z1, int base, java.util.function.IntBinaryOperator height, Cover m) {
        int ox = x0 - 1, oz = z0 - 1, nx = x1 - x0 + 3, nz = z1 - z0 + 3, none = OPEN;
        int[][] t = new int[nx][nz];
        for (int i = 0; i < nx; i++) for (int j = 0; j < nz; j++) t[i][j] = i == 0 || j == 0 || i == nx - 1 || j == nz - 1 ? none : height.applyAsInt(ox + i, oz + j);
        for (int i = 1; i < nx - 1; i++) for (int j = 1; j < nz - 1; j++) {
            int lo = t[i][j], low = lo, x = ox + i, z = oz + j;
            if (lo == none) continue;
            int y = Math.floorDiv(lo, 2);
            rim = t[i - 1][j] == none || t[i + 1][j] == none || t[i][j - 1] == none || t[i][j + 1] == none;
            for (Direction d : SIDES) { int q = t[i + d.getStepX()][j + d.getStepZ()]; low = Math.min(low, q != none ? q | 1 : 2 * base + 1); }
            k.set(x, y, z, (lo & 1) == 0 ? bottom(m.slab.at(x, y, z)) : low < lo ? m.full.at(x, y, z) : top(m.slab.at(x, y, z)));   // no slot under an upper slab where the next cell lies deeper
            for (int yy = y - 1; 2 * yy + 2 > low; yy--) k.set(x, yy, z, m.full.at(x, yy, z));
            k.roofBottom.max(x, z, Math.min(lo, low));
            k.roofTop.max(x, z, lo + 1);
        }
        rim = false;
    }

    /** Fills the walls of a box up to the roof above them (gables, wall plates), starting at y0. */
    void upToRoof(Box b, int y0, Paint wall, BlockState slab) {
        for (Direction d : SIDES) upToRoof(face(b, d), y0, wall, slab);
    }

    void upToRoof(Face f, int y0, Paint wall, BlockState slab) {
        for (int i = 0; i < f.n; i++) {
            Integer r = k.roofBottom.get(f.px(i, 0), f.pz(i, 0));
            if (r == null) continue;
            int y = y0;
            for (; 2 * (y + 1) <= r; y++) f.paint(i, y, wall);
            if (2 * y + 1 != r || slab == null) continue;
            // the roof's slab lies in the upper half of this cell: fill the lower half below it
            BlockState at = f.at(i, y, 0);
            if (at.hasProperty(BlockStateProperties.SLAB_TYPE)) f.set(i, y, 0, Kit.slab(at, net.minecraft.world.level.block.state.properties.SlabType.DOUBLE));
            else f.set(i, y, 0, bottom(slab));
        }
    }

    /** Boards under the eaves: from the wall lines of the boxes out to the roof's edge, their underside half a block up. */
    void soffit(Roof r, BlockState slab, Box... walls) {
        for (int x = r.x0; x <= r.x1; x++)
            for (int z = r.z0; z <= r.z1; z++) {
                boolean in = false;
                for (Box b : walls) in |= b.in(x, z);
                if (!in && k.free(x, r.base - 1, z)) k.set(x, r.base - 1, z, top(slab));
            }
    }

    // ================================================================================================= parts

    /** A plank ceiling (bottom slabs: nothing can spawn in the dark roof space above it). */
    void ceiling(Box b, int y, BlockState slab) {
        for (int x = b.x0 + 1; x < b.x1; x++) for (int z = b.z0 + 1; z < b.z1; z++) k.set(x, y, z, bottom(slab));
    }

    void floor(Box b, int y, Paint p) {
        for (int x = b.x0 + 1; x < b.x1; x++) for (int z = b.z0 + 1; z < b.z1; z++) k.set(x, y, z, p.at(x, y, z));
    }

    void hollow(Box b, int y0, int y1) {
        for (int x = b.x0 + 1; x < b.x1; x++) for (int z = b.z0 + 1; z < b.z1; z++) for (int y = y0; y <= y1; y++) k.set(x, y, z, AIR);
    }

    static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

    /** All four walls of a box in one material. */
    void walls(Box b, int y0, int y1, Paint p) {
        for (Direction d : SIDES) {
            Face f = face(b, d);
            for (int i = 0; i < f.n; i++) for (int y = y0; y <= y1; y++) f.paint(i, y, p);
        }
    }

    /** A door in a face; {@code hinge} right when true. Records the cell outside it. */
    void door(Face f, int i, int y, BlockState door, boolean hinge) {
        BlockState s = facing(door, Direction.NORTH).trySetValue(BlockStateProperties.DOOR_HINGE,
                hinge ? net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT : net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT);
        f.set(i, y, 0, s.trySetValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
        f.set(i, y + 1, 0, s.trySetValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        k.doors.add(new int[]{f.px(i, 0), y, f.pz(i, 0), f.out.get2DDataValue()});
        if (y == 0) k.doorAt(f.px(i, 1), f.pz(i, 1), f.out == Direction.NORTH ? BuildingCatalogue.DOOR_FRONT : BuildingCatalogue.DOOR_YARD);
    }

    /** A double door: leaves at i and i + 1. */
    void doubleDoor(Face f, int i, int y, BlockState door) {
        door(f, i, y, door, true);
        door(f, i + 1, y, door, false);
    }

    /** A straight stair of {@code n} steps from (x, y, z) towards {@code up}, with the cells above it cleared. */
    void flight(int x, int y, int z, Direction up, int n, BlockState stairs, BlockState under) {
        for (int j = 0; j < n; j++) {
            int a = x + up.getStepX() * j, b = z + up.getStepZ() * j;
            k.set(a, y + j, b, stair(stairs, up, false));
            for (int h = 1; h <= 3; h++) k.set(a, y + j + h, b, AIR);
            if (under != null) for (int h = y; h < y + j; h++) k.set(a, h, b, under);
        }
    }

    /** A bracket under a jetty or eave: an upturned stair against the wall below it. */
    void bracket(Face f, int i, int y, BlockState stairs) {
        f.put(i, y, 1, stair(stairs, Direction.SOUTH, true));
    }

    static BlockState log(BlockState log, Direction.Axis a) {
        return axis(log, a);
    }

    /**
     * A chimney from row y0 up through the roof: heads as in {@link Look#stack}. {@code n}: height of the head above the
     * masonry.
     */
    void chimney(int x, int z, int y0, Look l, int n) {
        int t = Math.max(k.roofTopY(x, z) + 1, y0 + 2);
        k.stacks.add(new int[]{k.plotX(x, z), k.plotZ(x, z)});
        if (l.stack == 1 || l.stack == 3) t++;
        for (int y = y0; y <= t; y++) k.set(x, y, z, l.chimney.at(x, y, z));
        switch (l.stack) {
            case 1 -> k.set(x, t + 1, z, bottom(l.chimneyCap));
            case 2 -> {   // smoke leaves between the corner stones under the tile
                k.set(x, t + 1, z, l.chimneyShaft);
                k.set(x, t + 2, z, bottom(l.tile.slab().at(x, t, z)));
            }
            case 3 -> k.set(x, t + 1, z, B("flower_pot"));
            default -> {
                for (int y = t + 1; y <= t + n; y++) k.set(x, y, z, l.chimneyShaft);
                k.set(x, t + n + 1, z, bottom(l.chimneyCap));
            }
        }
    }
}
