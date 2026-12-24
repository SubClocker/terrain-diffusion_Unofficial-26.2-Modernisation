package com.github.xandergos.terraindiffusionmc.smooth;

import java.util.Arrays;

/**
 * The moved corners of one chunk section (16 blocks a side, so 17 corners), worked out in one go.
 * The result is the same as {@link SurfaceShape#corner} gives corner by corner; blocks are held as
 * bits, so that a row of six of them is one look into a table.
 *
 * <p>One object is made for many sections, one after the other. It is for one thread at a time.
 */
public final class SurfaceSection {
    /** Blocks needed around the section. */
    public static final int EDGE = SurfaceShape.REACH;
    /** Blocks along a side with the ones around the section. */
    public static final int SIDE = 16 + 2 * EDGE;
    private static final int CORNERS = 17, N = SurfaceShape.VALUES;
    /** For six blocks in a row as bits: the weighted sum of the full ones and how it changes along the row, for soil and rock. */
    private static final int[] SOIL = new int[64], SOIL_SLOPE = new int[64], ROCK = new int[64], ROCK_SLOPE = new int[64];

    static {
        for (int bits = 0; bits < 64; bits++) {
            for (int i = 0; i < 6; i++) {
                if ((bits >> i & 1) != 0) {
                    SOIL[bits] += SurfaceShape.SOIL[i];
                    SOIL_SLOPE[bits] += SurfaceShape.SOIL_SLOPE[i];
                    ROCK[bits] += SurfaceShape.ROCK[i];
                    ROCK_SLOPE[bits] += SurfaceShape.ROCK_SLOPE[i];
                }
            }
        }
    }

    /** Full blocks, ground, rock, soft and pinning blocks, ground that may be built, a row along x per (y, z). */
    private final int[] full = new int[SIDE * SIDE], ground = new int[SIDE * SIDE], rock = new int[SIDE * SIDE], soft = new int[SIDE * SIDE], pins = new int[SIDE * SIDE],
            thick = new int[SIDE * SIDE], mixed = new int[SIDE * SIDE], water = new int[SIDE * SIDE], roof = new int[SIDE * SIDE];
    private final int[] cubes = new int[SIDE * SIDE], others = new int[SIDE * SIDE], natural = new int[SIDE * SIDE];
    /** The three bits of the snow in a block, a row along x per (bit, y, z). */
    private final int[] snow = new int[3 * SIDE * SIDE];
    /** The corners that moved, a row along x per (y, z), and those where snow of different height meets. */
    private final int[] moved = new int[CORNERS * CORNERS], uneven = new int[CORNERS * CORNERS];
    private final int[] slot = new int[CORNERS * CORNERS * CORNERS];
    private int[] data = new int[N * 512];
    private int count;
    /** Whether something hangs over open blocks around the corner that is worked out now: 1 yes, -1 no, 0 not looked up yet. */
    private int cave;
    private boolean snowy, deep, drifts, hangs, anyThick, anyMixed, anyWater, leaves;
    private final int[] one = new int[N], soil = new int[4], hard = new int[4];

    /** Forgets all blocks. */
    public void clear() {
        if (snowy) {
            Arrays.fill(snow, 0);
        }
        snowy = deep = anyThick = anyMixed = anyWater = false;
        Arrays.fill(full, 0);
        Arrays.fill(ground, 0);
        Arrays.fill(rock, 0);
        Arrays.fill(soft, 0);
        Arrays.fill(pins, 0);
        Arrays.fill(thick, 0);
        Arrays.fill(mixed, 0);
        Arrays.fill(water, 0);
        Arrays.fill(roof, 0);
    }

    /** Sets a block, in blocks from the section's lowest corner, {@code -EDGE} to {@code 15 + EDGE}, to {@link SmoothCells} bits. */
    public void put(int x, int y, int z, int bits) {
        int row = (y + EDGE) * SIDE + z + EDGE, bit = 1 << x + EDGE;
        if ((bits & SmoothCells.SOLID) != 0) {
            full[row] |= bit;
            if ((bits & SmoothCells.GROUND) != 0) {
                ground[row] |= bit;
            }
            if ((bits & SmoothCells.ROCK) != 0) {
                rock[row] |= bit;
            }
            if ((bits & SmoothCells.SOFT) != 0) {
                soft[row] |= bit;
            }
            if ((bits & SmoothCells.THICK) != 0) {
                thick[row] |= bit;
                anyThick = true;
            }
            if ((bits & SmoothCells.MIXED) != 0) {
                mixed[row] |= bit;
                anyMixed = true;
            }
        }
        if ((bits & SmoothCells.PINS) != 0) {
            pins[row] |= bit;
        }
        if ((bits & (SmoothCells.SOLID | SurfaceShape.ROOF)) != 0) {
            roof[row] |= bit;
        }
        if ((bits & SmoothCells.WATER) != 0) {
            water[row] |= bit;
            anyWater = true;
        }
        int layers = SmoothCells.snow(bits);
        if (layers != 0) {
            snowy = true;
            deep |= layers == SmoothCells.FULL;
            for (int plane = 0; plane < 3; plane++) {
                snow[plane * SIDE * SIDE + row] |= (layers >> plane & 1) << x + EDGE;
            }
        }
    }

    /** Whether snow lies in or near the section. */
    boolean snowy() {
        return snowy;
    }

    /** Whether blocks full of snow lie in or near the section: they hide what is beside them, and may carry more. */
    public boolean deep() {
        return deep;
    }

    /** Whether full blocks lie close below the section: what stands on them may reach into it. */
    public boolean near() {
        for (int row = 0; row < EDGE * SIDE; row++) {
            if (full[row] != 0) {
                return true;
            }
        }
        return false;
    }

    /** Reads all blocks of the section whose lowest block is (bx, by, bz), and those around it. */
    public SurfaceSection read(SmoothCells cells, int bx, int by, int bz) {
        clear();
        for (int y = -EDGE; y < 16 + EDGE; y++) {
            for (int z = -EDGE; z < 16 + EDGE; z++) {
                for (int x = -EDGE; x < 16 + EDGE; x++) {
                    int bits = cells.at(bx + x, by + y, bz + z);
                    if (bits != 0) {
                        put(x, y, z, bits);
                    }
                }
            }
        }
        return this;
    }

    /** Works out the corners after the blocks are set. Returns how many lie on the surface. */
    public int solve() {
        return solve(false);
    }

    /** @param leaves whether the blocks are the ones of the surface of the leaves */
    public int solve(boolean leaves) {
        this.leaves = leaves;
        Arrays.fill(slot, 0);
        Arrays.fill(moved, 0);
        count = 0;
        if (anyThick) {
            sort();
        }
        drifts = snowy && !leaves && drift();
        hangs = !leaves && hang();
        for (int y = 0; y < CORNERS; y++) {
            for (int z = 0; z < CORNERS; z++) {
                int r = (y + EDGE) * SIDE + z + EDGE;
                int a = full[r], b = full[r - 1], c = full[r - SIDE], d = full[r - SIDE - 1];
                int any = a | b | c | d, all = a & b & c & d;
                // bit x + EDGE: some, but not all, of the eight blocks around corner x are full
                int mixed = (any | any << 1) & ~(all & all << 1) & (1 << CORNERS) - 1 << EDGE;
                if (mixed == 0) {
                    continue;
                }
                int p = pins[r] | pins[r - 1] | pins[r - SIDE] | pins[r - SIDE - 1];
                p |= p << 1;
                for (; mixed != 0; mixed &= mixed - 1) {
                    int x = Integer.numberOfTrailingZeros(mixed) - EDGE;
                    corner(x, y, z, r, (p >> x + EDGE & 1) != 0);
                }
            }
        }
        return count;
    }

    /** Whether something hangs over open blocks anywhere. */
    private boolean hang() {
        int any = 0;
        for (int r = 0; r < SIDE * (SIDE - 1); r++) {
            any |= ~full[r] & full[r + SIDE];
        }
        return any != 0;
    }

    /** Finds the corners at which the snow on the ground is not of the same height in all blocks, as {@link SurfaceView#drift} does. */
    private boolean drift() {
        int found = 0;
        for (int y = 1; y < CORNERS; y++) {
            for (int z = 0; z < CORNERS; z++) {
                int r = (y + EDGE) * SIDE + z + EDGE, differ = 0;
                // the tops of the ground north and south of the corner
                int a = full[r - SIDE - 1] & ~full[r - 1], b = full[r - SIDE] & ~full[r];
                for (int upper = 0; upper < 2 && (upper == 0 || deep); upper++) {
                    int lower = r;
                    for (int plane = 0; plane < 3; plane++, lower += SIDE * SIDE) {
                        int up = lower + upper * SIDE;
                        int set = a & snow[up - 1] | b & snow[up], clear = a & ~snow[up - 1] | b & ~snow[up];
                        differ |= (set | set << 1) & (clear | clear << 1);
                    }
                }
                found |= uneven[y * CORNERS + z] = differ >> EDGE & (1 << CORNERS) - 1;
            }
        }
        return found != 0;
    }

    /** Finds the blocks for which {@link SurfaceShape#built} holds, and takes them from the ground to the built ones. */
    private void sort() {
        cubes(false);
        if (anyMixed) {
            // cobblestone and the like by the cubes that hold something else as well
            System.arraycopy(natural, 0, others, 0, natural.length);
            cubes(true);
            for (int r = 0; r < natural.length; r++) {
                natural[r] = natural[r] & mixed[r] | others[r] & ~mixed[r];
            }
        }
        for (int y = 2; y < SIDE - 2; y++) {
            for (int z = 2; z < SIDE - 2; z++) {
                int r = y * SIDE + z, built = 0;
                for (int left = thick[r] & ~natural[r] & (1 << SIDE - 2) - 4; left != 0; left &= left - 1) {
                    int three = Integer.lowestOneBit(left) * 7 >>> 1, all = 0, like = 0;
                    for (int dy = -SIDE; dy <= SIDE; dy += SIDE) {
                        for (int dz = -1; dz <= 1; dz++) {
                            all += Integer.bitCount(ground[r + dy + dz] & three);
                            like += Integer.bitCount(thick[r + dy + dz] & three);
                        }
                    }
                    if (!SurfaceShape.lump(all - like, like)) {
                        built |= Integer.lowestOneBit(left);
                    }
                }
                cubes[r] = built;
            }
        }
        for (int y = 2; y < SIDE - 2; y++) {
            for (int z = 2; z < SIDE - 2; z++) {
                int r = y * SIDE + z;
                ground[r] &= ~cubes[r];
                pins[r] |= cubes[r];
            }
        }
    }

    /** Marks in {@link #natural} the blocks that belong to a full cube of ground three wide; with {@code other} only cubes with a block in it that is not mixed. */
    private void cubes(boolean other) {
        Arrays.fill(natural, 0);
        int end = SIDE - 2;
        for (int y = 0; y < end; y++) {
            for (int z = 0; z < end; z++) {
                int r = y * SIDE + z, all = -1, any = 0;
                for (int dy = 0; dy < 3 * SIDE && all != 0; dy += SIDE) {
                    int a = ground[r + dy] & ground[r + dy + 1] & ground[r + dy + 2];
                    all &= a & a >> 1 & a >> 2;
                    if (other) {
                        int b = ~(mixed[r + dy] & mixed[r + dy + 1] & mixed[r + dy + 2]);
                        any |= b | b >> 1 | b >> 2;
                    }
                }
                if (other) {
                    all &= any;
                }
                if (all != 0) {
                    all |= all << 1 | all << 2;
                    for (int dy = 0; dy < 3 * SIDE; dy += SIDE) {
                        natural[r + dy] |= all;
                        natural[r + dy + 1] |= all;
                        natural[r + dy + 2] |= all;
                    }
                }
            }
        }
    }

    private void corner(int x, int y, int z, int row, boolean pinned) {
        blur(row, x, SurfaceShape.SOIL, SurfaceShape.SOIL_SLOPE, SOIL, SOIL_SLOPE, soil);
        int solids = around(full, row, x), rocks = around(rock, row, x);
        if (rocks > 0) {
            blur(row, x, SurfaceShape.ROCK, SurfaceShape.ROCK_SLOPE, ROCK, ROCK_SLOPE, hard);
        }
        cave = 0;
        SurfaceShape.finish(this::isFull, this::isRoof, this::isCave, x, y, z, soil, hard, rocks, solids, pinned, one);
        if (leaves) {
            SurfaceShape.leafy(this::isFull, x, y, z, soil, one);
        }
        if (anyWater && one[1] < SurfaceShape.SHORE && shore(row, x)) {
            int wet = 0, solid = 0;
            for (int i = 0; i < 4; i++) {
                int r = row + i - 2;
                wet |= ((water[r - SIDE] & ~water[r]) >> x + EDGE - 2 & 15) << 4 * i;
                solid |= (full[r - SIDE] >> x + EDGE - 2 & 15) << 4 * i;
            }
            one[1] = SurfaceShape.shored(one[1], wet, solid);
        }
        if (N * (count + 1) > data.length) {
            data = Arrays.copyOf(data, data.length * 2);
        }
        System.arraycopy(one, 0, data, N * count, N);
        slot[(y * CORNERS + z) * CORNERS + x] = ++count;
        if ((one[0] | one[1] | one[2]) != 0) {
            moved[y * CORNERS + z] |= 1 << x;
        }
    }

    /** As {@link SurfaceShape} asks for a corner beside the surface of water. */
    private boolean shore(int row, int x) {
        int any = 0;
        for (int r = row - EDGE; r < row + EDGE; r++) {
            any |= water[r - SIDE] & ~water[r];
        }
        return (any >> x & 63) != 0;
    }

    /** The corners of a row that moved: a bit for each x from 0 to 16. */
    public int moved(int y, int z) {
        return moved[y * CORNERS + z];
    }

    /** The ground blocks of a row that are no longer cubes, for having a corner that moved or uneven snow on them: a bit for each x from 0 to 15. */
    public int shaped(int y, int z) {
        int i = y * CORNERS + z, m = moved[i] | moved[i + 1] | moved[i + CORNERS] | moved[i + CORNERS + 1];
        if (drifts) {
            // snow of different height slopes on level ground as well
            m |= uneven[i + CORNERS] | uneven[i + CORNERS + 1];
        }
        return m == 0 ? 0 : (m | m >> 1) & ground[(y + EDGE) * SIDE + z + EDGE] >> EDGE & 0xFFFF;
    }

    /** The sides of a block that are not held up by another, a bit for each by the ordinal of its direction (down, up, north, south, west, east). */
    public int open(int x, int y, int z) {
        int r = (y + EDGE) * SIDE + z + EDGE, b = x + EDGE;
        return ~(firm(r - SIDE) >> b & 1 | (firm(r + SIDE) >> b & 1) << 1 | (firm(r - 1) >> b & 1) << 2 | (firm(r + 1) >> b & 1) << 3
                | (firm(r) >> b - 1 & 1) << 4 | (firm(r) >> b + 1 & 1) << 5) & 63;
    }

    private int firm(int row) {
        return full[row] & ~soft[row];
    }

    /** How many of the eight blocks around a corner are set. */
    private static int around(int[] rows, int row, int x) {
        int two = 3 << x + EDGE - 1;
        return Integer.bitCount(rows[row] & two) + Integer.bitCount(rows[row - 1] & two)
                + Integer.bitCount(rows[row - SIDE] & two) + Integer.bitCount(rows[row - SIDE - 1] & two);
    }

    private void blur(int row, int x, int[] weight, int[] slope, int[] sums, int[] slopes, int[] out) {
        int s = 0, gx = 0, gy = 0, gz = 0;
        for (int j = 0; j < 6; j++) {
            int plane = 0, planeX = 0, planeZ = 0, r = row + (j - 3) * SIDE - 3;
            for (int k = 0; k < 6; k++) {
                int six = full[r + k] >> x & 63, sum = sums[six];
                plane += weight[k] * sum;
                planeX += weight[k] * slopes[six];
                planeZ += slope[k] * sum;
            }
            s += weight[j] * plane;
            gx += weight[j] * planeX;
            gy += slope[j] * plane;
            gz += weight[j] * planeZ;
        }
        out[0] = s;
        out[1] = gx;
        out[2] = gy;
        out[3] = gz;
    }

    private boolean isFull(int x, int y, int z) {
        return (full[(y + EDGE) * SIDE + z + EDGE] >> x + EDGE & 1) != 0;
    }

    private boolean isRoof(int x, int y, int z) {
        return (roof[(y + EDGE) * SIDE + z + EDGE] >> x + EDGE & 1) != 0;
    }

    /** As {@link SurfaceShape} asks for something that hangs over open blocks around a corner. */
    private boolean isCave(int x, int y, int z) {
        if (!hangs || cave != 0) {
            return cave > 0;
        }
        int any = 0;
        for (int r = (y + EDGE - 3) * SIDE + z + EDGE - 2, end = r + 5 * SIDE; r < end; r += SIDE) {
            any |= ~full[r] & full[r + SIDE] | ~full[r + 1] & full[r + SIDE + 1] | ~full[r + 2] & full[r + SIDE + 2] | ~full[r + 3] & full[r + SIDE + 3];
        }
        cave = (any >> x + EDGE - 2 & 15) != 0 ? 1 : -1;
        return cave > 0;
    }

    /** Where the corner's values start in {@link #data()}, or -1 or less for a corner off the surface. */
    public int find(int x, int y, int z) {
        return N * slot[(y * CORNERS + z) * CORNERS + x] - N;
    }

    /** The values of all corners, {@link SurfaceShape#VALUES} each, in the order of {@link SurfaceShape#corner}. */
    public int[] data() {
        return data;
    }
}
