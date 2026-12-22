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
    private static final int CORNERS = 17;
    /** For six blocks in a row as bits: the tent's sum over the full ones, and full ones behind the middle less those before it. */
    private static final int[] SUM = new int[64], SLOPE = new int[64];

    static {
        for (int bits = 0; bits < 64; bits++) {
            for (int i = 0; i < 6; i++) {
                if ((bits >> i & 1) != 0) {
                    SUM[bits] += SurfaceShape.TENT[i];
                    SLOPE[bits] += i < 3 ? -1 : 1;
                }
            }
        }
    }

    /** Full blocks and pinning blocks, a row along x per (y, z). */
    private final int[] full = new int[SIDE * SIDE], pins = new int[SIDE * SIDE];
    private final int[] slot = new int[CORNERS * CORNERS * CORNERS];
    private int[] data = new int[7 * 512];
    private int count;
    private final int[] one = new int[7];

    /** Forgets all blocks. */
    public void clear() {
        Arrays.fill(full, 0);
        Arrays.fill(pins, 0);
    }

    /** Sets a block, in blocks from the section's lowest corner, {@code -EDGE} to {@code 15 + EDGE}. */
    public void put(int x, int y, int z, boolean isFull, boolean isPin) {
        int row = (y + EDGE) * SIDE + z + EDGE, bit = 1 << x + EDGE;
        if (isFull) {
            full[row] |= bit;
        }
        if (isPin) {
            pins[row] |= bit;
        }
    }

    /** Works out the corners after the blocks are set. Returns how many lie on the surface. */
    public int solve() {
        Arrays.fill(slot, 0);
        count = 0;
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

    private void corner(int x, int y, int z, int row, boolean pinned) {
        int s = 0, gx = 0, gy = 0, gz = 0;
        for (int j = 0; j < 6; j++) {
            int plane = 0, planeZ = 0, planeX = 0, r = row + (j - 3) * SIDE - 3;
            for (int k = 0; k < 6; k++) {
                int six = full[r + k] >> x & 63;
                int t = SurfaceShape.TENT[k];
                plane += t * SUM[six];
                planeX += t * SLOPE[six];
                planeZ += k < 3 ? -SUM[six] : SUM[six];
            }
            int t = SurfaceShape.TENT[j];
            s += t * plane;
            gx += t * planeX;
            gz += t * planeZ;
            gy += j < 3 ? -plane : plane;
        }
        SurfaceShape.finish(this::isFull, x, y, z, s, gx, gy, gz, pinned, one);
        if (7 * (count + 1) > data.length) {
            data = Arrays.copyOf(data, data.length * 2);
        }
        System.arraycopy(one, 0, data, 7 * count, 7);
        slot[(y * CORNERS + z) * CORNERS + x] = ++count;
    }

    private boolean isFull(int x, int y, int z) {
        return (full[(y + EDGE) * SIDE + z + EDGE] >> x + EDGE & 1) != 0;
    }

    /** Where the corner's values start in {@link #data()}, or -1 or less for a corner off the surface. */
    public int find(int x, int y, int z) {
        return 7 * slot[(y * CORNERS + z) * CORNERS + x] - 7;
    }

    /** The values of all corners, seven each, in the order of {@link SurfaceShape#corner}. */
    public int[] data() {
        return data;
    }
}
