package com.github.xandergos.terraindiffusionmc.smooth;

/**
 * The smooth surface: every corner of the block grid that lies on the surface is moved a little, and
 * the faces of the blocks are drawn between the moved corners.
 *
 * <p>The blocks are taken as full (1) or empty (0) and blurred. Where that blurred field is one half is
 * the smooth ground. A corner moves straight towards it, by at most half a block along each axis, so it
 * stays inside the cube around its place on the grid. That keeps the surface closed, with one face for
 * each face of a block, and never far from the blocks.
 *
 * <p>Soil is blurred with a tent {@value #REACH} blocks wide to each side: at the steps of a slope the
 * upright faces close up to nothing and the flat ones join into one slope. Rock is blurred less, and its
 * corners go half the way only: ledges and joints stay, with bevelled edges. A corner between both goes
 * between, by the share of rock among the full blocks around it. On walls and under overhangs rock is
 * blurred as soil is, so that a cliff made of steps of one block runs through as a plane, whatever it is
 * made of.
 *
 * <p>All in whole numbers up to a rounding, so that it comes out the same on every machine.
 */
public final class SurfaceShape {
    /** How many blocks away a block still moves a corner. */
    public static final int REACH = 3;
    /** Steps per block of a stored move. */
    public static final int UNIT = 256;
    /** The largest move along one axis. */
    public static final int MOST = UNIT / 2;
    /** Values per corner, see {@link #corner}. */
    public static final int VALUES = 8;
    /** The largest move of a corner of rock: edges get a bevel, and a boulder keeps its height. */
    private static final int ROCK_MOST = UNIT / 4;
    /** How far ground may sink that is level with water within {@link #REACH} blocks: the water's surface lies deeper. */
    static final int SHORE = -UNIT / 13;
    /** How far its edge dips where it touches the water: clearly below the surface, so that the shore is a slope and a line that crosses it once. */
    private static final int DIP_LEAST = -UNIT / 5, DIP_MOST = -UNIT * 3 / 10;
    /** The most a corner moves into ground that is one block thick. */
    private static final int THIN = UNIT / 4;
    /** For leaves: a crown gets round edges and keeps its size, and a single block of leaves stays one. */
    private static final int LEAF_MOST = UNIT * 5 / 16, LEAF_THIN = UNIT / 8;
    /** Weights of the six blocks across a corner along each axis, for soil and for rock, and how the blur changes along the axis. */
    static final int[] SOIL = {1, 2, 3, 3, 2, 1}, SOIL_SLOPE = {-1, -1, -1, 1, 1, 1};
    static final int[] ROCK = {0, 1, 3, 3, 1, 0}, ROCK_SLOPE = {-1, -3, -2, 2, 3, 1};
    private static final int SOIL_HALF = 12 * 12 * 12 / 2, ROCK_HALF = 8 * 8 * 8 / 2;

    /** How far a wall leans at most into a narrow way: a player is 0.6 blocks wide. */
    private static final int SIDE = UNIT * 3 / 16;
    /** Blocks that are no ground but that one bumps one's head on: leaves are walked on, and under, as cubes. */
    static final int ROOF = SmoothCells.LEAF | SmoothCells.PINS;

    /** Whether a block is full. */
    @FunctionalInterface
    interface Full {
        boolean at(int x, int y, int z);
    }

    private SurfaceShape() {
    }

    /** Whether a surface of the kind {@code bits} passes through this corner. */
    public static boolean onSurface(SmoothCells cells, int x, int y, int z, int bits) {
        boolean full = false, open = false;
        for (int i = 0; i < 8; i++) {
            if ((cells.at(x - (i & 1), y - (i >> 1 & 1), z - (i >> 2)) & bits) != 0) {
                full = true;
            } else {
                open = true;
            }
        }
        return full && open;
    }

    /**
     * Moves the corner at the lower north west of the block (x, y, z), a corner on the surface.
     *
     * @param bits what counts as full: {@link SmoothCells#SOLID} for the ground, with {@link SmoothCells#LEAF} for leaves
     * @param out  0 to 2: the move in 1/{@value #UNIT} block. 3 to 5: the direction out of the ground, of length 1000.
     *             6: how deep in a hollow the corner is and what touches it, see {@link #hollow} and {@link #touching}.
     *             7: how much the wider ground here faces up, in thousandths
     */
    public static void corner(SmoothCells cells, int x, int y, int z, int bits, int[] out) {
        int solid = 0, rock = 0;
        boolean pinned = false;
        for (int i = 0; i < 8; i++) {
            int c = cells.at(x - (i & 1), y - (i >> 1 & 1), z - (i >> 2));
            pinned |= (c & SmoothCells.PINS) != 0 || built(cells, x - (i & 1), y - (i >> 1 & 1), z - (i >> 2));
            if ((c & bits) != 0) {
                solid++;
                rock += (c & SmoothCells.ROCK) != 0 ? 1 : 0;
            }
        }
        int[] soil = new int[4], hard = new int[4];
        Full full = (a, b, c) -> (cells.at(a, b, c) & bits) != 0;
        blur(full, x, y, z, SOIL, SOIL_SLOPE, soil);
        if (rock > 0) {
            blur(full, x, y, z, ROCK, ROCK_SLOPE, hard);
        }
        int over = (bits & SmoothCells.LEAF) != 0 ? bits : bits | ROOF;
        finish(full, (a, b, c) -> (cells.at(a, b, c) & over) != 0, (a, b, c) -> cave(full, a, b, c), x, y, z, soil, hard, rock, solid, pinned, out);
        if (out[1] < SHORE && shore(cells, x, y, z)) {
            int water = 0, ground = 0;
            for (int i = 0; i < 16; i++) {
                int a = x - 2 + (i & 3), b = z - 2 + (i >> 2);
                water |= (cells.at(a, y - 1, b) & SmoothCells.WATER) != 0 && (cells.at(a, y, b) & SmoothCells.WATER) == 0 ? 1 << i : 0;
                ground |= full.at(a, y - 1, b) ? 1 << i : 0;
            }
            out[1] = shored(out[1], water, ground);
        }
    }

    /**
     * The move of a corner of ground beside the surface of water, of one that would sink too far.
     *
     * @param water  which of the blocks two around the corner, below it, have water's surface: a bit for each, four for x in each of four for z
     * @param ground which of them are full
     */
    static int shored(int move, int water, int ground) {
        // the four blocks around the corner itself
        if ((water & 0x660) == 0) {
            return SHORE;
        }
        // the corners that touch water, at the lower side of each block
        int wet = water | (water & 0x7777) << 1;
        wet |= wet << 4;
        // a strip one block wide would go under as a whole: each block keeps a corner above
        int whole = wet & wet >> 1 & wet >> 4 & wet >> 5;
        return (whole & ground & 0x660) != 0 ? SHORE : Math.clamp(move, DIP_MOST, DIP_LEAST);
    }

    /**
     * Whether the surface of water lies beside the blocks under a corner. Ground at a shore would sink below it far inland, and the
     * water, cut by ground that is almost level, would end in spikes and puddles. So the shore stays above it, and slopes down in its last block.
     */
    private static boolean shore(SmoothCells cells, int x, int y, int z) {
        for (int a = -REACH; a < REACH; a++) {
            for (int b = -REACH; b < REACH; b++) {
                if ((cells.at(x + a, y - 1, z + b) & SmoothCells.WATER) != 0 && (cells.at(x + a, y, z + b) & SmoothCells.WATER) == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a block that is ground in some places and built in others ({@link SmoothCells#THICK}) is built here: it belongs to
     * no full cube of ground three blocks wide, so to a wall, a floor or a pillar, and is no lump on natural ground either.
     */
    public static boolean built(SmoothCells cells, int x, int y, int z) {
        int own = cells.at(x, y, z);
        if ((own & SmoothCells.THICK) == 0) {
            return false;
        }
        boolean mixed = (own & SmoothCells.MIXED) != 0;
        for (int i = 0; i < 27; i++) {
            boolean full = true, other = !mixed;
            for (int j = 0; j < 27 && full; j++) {
                int c = cells.at(x + i % 3 - 2 + j % 3, y + i / 9 - 2 + j / 9, z + i / 3 % 3 - 2 + j / 3 % 3);
                full = (c & SmoothCells.GROUND) != 0;
                other |= (c & SmoothCells.MIXED) == 0;
            }
            if (full && other) {
                return false;
            }
        }
        int natural = 0, thick = 0;
        for (int j = 0; j < 27; j++) {
            int c = cells.at(x - 1 + j % 3, y - 1 + j / 9, z - 1 + j / 3 % 3);
            if ((c & SmoothCells.THICK) != 0) {
                thick++;
            } else if ((c & SmoothCells.GROUND) != 0) {
                natural++;
            }
        }
        return !lump(natural, thick);
    }

    /** Of the 27 blocks around and including one: whether so much is natural ground, and so little like that one, that it just lies there. */
    static boolean lump(int natural, int thick) {
        return natural >= (thick == 1 ? 4 : 9) && natural > 3 * (thick - 1);
    }

    private static void blur(Full full, int x, int y, int z, int[] weight, int[] slope, int[] sum) {
        for (int j = 0; j < 6; j++) {
            for (int k = 0; k < 6; k++) {
                for (int i = 0; i < 6; i++) {
                    if (full.at(x + i - 3, y + j - 3, z + k - 3)) {
                        sum[0] += weight[i] * weight[j] * weight[k];
                        sum[1] += slope[i] * weight[j] * weight[k];
                        sum[2] += weight[i] * slope[j] * weight[k];
                        sum[3] += weight[i] * weight[j] * slope[k];
                    }
                }
            }
        }
    }

    /**
     * From the blurred fields at the corner (the sum and its slope along x, y and z) to the values {@link #corner} gives.
     *
     * @param roof  what one can bump one's head on
     * @param cave  whether something hangs over open blocks around a corner, see {@link #cave}
     * @param rock  how many of the {@code solid} full blocks around the corner are rock; without any, {@code hard} is not read
     */
    static void finish(Full full, Full roof, Full cave, int x, int y, int z, int[] soil, int[] hard, int rock, int solid, boolean pinned, int[] out) {
        long g2 = square(soil), h2 = rock > 0 ? square(hard) : 0;
        double g = g2 == 0 ? 0 : -1000 / Math.sqrt(g2), h = h2 == 0 ? 0 : -1000 / Math.sqrt(h2);
        int up = (int) Math.round(g * soil[2]);
        // the shares of rock and of all, in thousandths of a block
        int hardly = rock * (g2 == 0 ? 1000 : keeps(up)), all = Math.max(1, solid) * 1000;
        for (int a = 0; a < 3; a++) {
            int move = 0;
            if (!pinned) {
                long s = g2 == 0 || hardly == all ? 0 : part((long) (SOIL_HALF - soil[0]) * UNIT * soil[a + 1], g2, MOST);
                // the slope is taken twice here, so this is half of the way
                long r = h2 == 0 ? 0 : part((long) (ROCK_HALF - hard[0]) * UNIT * hard[a + 1], h2, ROCK_MOST);
                move = limit(full, roof, cave, x, y, z, a, (int) Math.floorDiv(2 * (s * (all - hardly) + r * hardly) + all, 2L * all), THIN);
            }
            out[a] = move;
        }
        double nx = 0, ny = 0, nz = 0;
        if (solid > 0) {
            nx = (g * soil[1] * (all - hardly) + (rock > 0 ? h * hard[1] * hardly : 0)) / all;
            ny = (g * soil[2] * (all - hardly) + (rock > 0 ? h * hard[2] * hardly : 0)) / all;
            nz = (g * soil[3] * (all - hardly) + (rock > 0 ? h * hard[3] * hardly : 0)) / all;
        }
        double n = Math.sqrt(nx * nx + ny * ny + nz * nz);
        n = n == 0 ? 0 : 1000 / n;
        out[3] = (int) Math.round(nx * n);
        out[4] = (int) Math.round(ny * n);
        out[5] = (int) Math.round(nz * n);
        out[6] = (int) (((long) (soil[0] - SOIL_HALF) * UNIT + (long) soil[1] * out[0] + (long) soil[2] * out[1] + (long) soil[3] * out[2]) * 1000 / (2L * SOIL_HALF * UNIT)) << 4 | solid;
        out[7] = up;
    }

    /** Of the value 6 of a corner: how far it is left inside the blurred ground, in thousandths of the whole field, above 0 in a hollow. */
    public static int hollow(int value) {
        return value >> 4;
    }

    /** Of the value 6 of a corner: how many of the eight blocks around it are full. */
    public static int touching(int value) {
        return value & 15;
    }

    /** After {@link #finish}: the move of a corner of a crown, smaller than on the ground and straight towards the surface. */
    static void leafy(Full full, int x, int y, int z, int[] soil, int[] out) {
        long g2 = square(soil);
        if (g2 == 0) {
            return;
        }
        int most = Math.max(Math.abs(soil[1]), Math.max(Math.abs(soil[2]), Math.abs(soil[3])));
        double way = (double) (SOIL_HALF - soil[0]) * UNIT / g2, end = (double) LEAF_MOST / most;
        way = Math.clamp(way, -end, end);
        for (int a = 0; a < 3; a++) {
            out[a] = limit(full, full, NEVER, x, y, z, a, (int) Math.round(way * soil[a + 1]), LEAF_THIN);
        }
    }

    /** How much rock keeps its edges, in thousandths: on level ground and slopes, but not on walls and under overhangs. By how much the wider ground faces up, in thousandths. */
    public static int keeps(int up) {
        return Math.clamp((up - 350) * 4L, 0, 1000);
    }

    private static long square(int[] v) {
        return (long) v[1] * v[1] + (long) v[2] * v[2] + (long) v[3] * v[3];
    }

    private static long part(long a, long b, int most) {
        return Math.max(-most, Math.min(most, Math.floorDiv(2 * a + b, 2 * b)));
    }

    /** Keeps thin ground from vanishing, by moving at most {@code thin} into it, and narrow ways from closing. */
    private static int limit(Full full, Full roof, Full cave, int x, int y, int z, int axis, int move, int thin) {
        if (move == 0) {
            return 0;
        }
        int dir = move > 0 ? 1 : -1, most = Math.abs(move);
        int ux = axis == 0 ? 1 : 0, uy = axis == 1 ? 1 : 0, uz = axis == 2 ? 1 : 0;
        // the layer of blocks the corner moves into, and the one behind it
        int near = dir > 0 ? 0 : -1, back = dir > 0 ? -1 : 0;
        for (int i = 0; i < 4; i++) {
            int a = -(i & 1), b = -(i >> 1);
            int px = axis == 0 ? x : x + a, py = axis == 1 ? y : axis == 0 ? y + a : y + b, pz = axis == 2 ? z : z + b;
            boolean into = full.at(px + ux * near, py + uy * near, pz + uz * near);
            if (into == full.at(px + ux * back, py + uy * back, pz + uz * back)) {
                continue;
            }
            boolean second = full.at(px + ux * (near + dir), py + uy * (near + dir), pz + uz * (near + dir));
            if (into) {
                if (!second) {
                    most = Math.min(most, thin);
                }
            } else if (second || axis == 1 && (dir > 0 ? under(full, roof, x, py + 2, z) : over(full, x, y - 3, z))) {
                // a way two blocks high is no higher than the largest of those who walk in it
                return 0;
            }
        }
        if (axis != 1 && most > SIDE && cave.at(x, y, z)) {
            for (int i = 0; i < 4; i++) {
                int px = axis == 0 ? x + near : x - (i & 1), py = axis == 0 ? y - (i & 1) : y - (i >> 1), pz = axis == 0 ? z - (i >> 1) : z + near;
                if (!full.at(px, py, pz) && narrow(full, px, py, pz, ux * dir, uz * dir)) {
                    return dir * SIDE;
                }
            }
        }
        return dir * most;
    }

    /**
     * Whether something hangs at the height y over the corner or over a block beside its four blocks: who walks there is wider than a
     * point. What stands on the ground, as the hill behind, does not hang.
     */
    private static boolean under(Full full, Full roof, int x, int y, int z) {
        for (int i = 0; i < 16; i++) {
            int a = x - 2 + (i & 3), b = z - 2 + (i >> 2);
            if (roof.at(a, y, b) && !full.at(a, y - 1, b)) {
                return true;
            }
        }
        return false;
    }

    /** Whether one can stand at the height y + 1 below the corner or beside its four blocks: he walks right under it. */
    private static boolean over(Full full, int x, int y, int z) {
        for (int i = 0; i < 16; i++) {
            int a = x - 2 + (i & 3), b = z - 2 + (i >> 2);
            if (full.at(a, y, b) && !full.at(a, y + 1, b)) {
                return true;
            }
        }
        return false;
    }

    private static final Full NEVER = (x, y, z) -> false;

    /** Whether something hangs over open blocks around a corner. Only there ways are narrow: on a hillside one goes over what is in the way. */
    private static boolean cave(Full full, int x, int y, int z) {
        for (int i = 0; i < 16; i++) {
            int a = x - 2 + (i & 3), b = z - 2 + (i >> 2);
            for (int h = y - REACH; h < y + REACH - 1; h++) {
                if (!full.at(a, h, b) && full.at(a, h + 1, b)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether one who walks through this open block, with his feet, his body or his head in it, cannot keep away from the wall
     * behind him: because there is a wall on the side (dx, dz) as well, or because the way goes on aslant between two.
     */
    private static boolean narrow(Full full, int x, int y, int z, int dx, int dz) {
        for (int feet = y; feet >= y - 2; feet--) {
            if (full.at(x, feet, z) || full.at(x, feet + 1, z) || feet == y - 2 && full.at(x, y, z)) {
                continue;
            }
            // where there is room to jump, it is needed to get up a step
            int high = full.at(x, feet + 2, z) ? 2 : 3;
            if (closed(full, x + dx, feet, z + dz, high)) {
                return true;
            }
            boolean one = closed(full, x + dx + dz, feet, z + dz + dx, high), other = closed(full, x + dx - dz, feet, z + dz - dx, high);
            if (one && (other || closed(full, x - dz, feet, z - dx, high)) || other && closed(full, x + dz, feet, z + dx, high)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a block is full among so many from y upwards. */
    private static boolean closed(Full full, int x, int y, int z, int high) {
        return full.at(x, y, z) || full.at(x, y + 1, z) || high > 2 && full.at(x, y + 2, z);
    }
}
