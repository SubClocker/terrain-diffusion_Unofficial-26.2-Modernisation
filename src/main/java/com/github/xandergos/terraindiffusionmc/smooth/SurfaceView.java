package com.github.xandergos.terraindiffusionmc.smooth;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;

/** The moved corners of some place in a world, and which blocks they give another shape than the cube. */
public abstract class SurfaceView {
    /** What the block at (x, y, z) is, see {@link SmoothCells}. */
    public abstract int cell(int x, int y, int z);

    /** The move of a corner of the grid, packed: see {@link #moveX}, {@link #moveY}, {@link #moveZ}. 0 off the surface. */
    public abstract int corner(int x, int y, int z);

    /**
     * For a ground block that is no longer a cube, its sides that show: a bit for each, by the ordinal of
     * its direction. Below 0 for every other block, a cube of ground included, unless uneven snow slopes on it.
     */
    public abstract int open(int x, int y, int z);

    /** Whether snow may lie on the ground near this block. */
    boolean snowy(int x, int y, int z) {
        return true;
    }

    /** Snow on the ground in eighths of a block, as feet find it. A full block of it may carry more. */
    private int snowOn(int x, int y, int z, int bits) {
        int snow = SmoothCells.snow(bits), over = snow == SmoothCells.FULL ? SmoothCells.snow(cell(x, y + 1, z)) : 0;
        return over == 0 ? snow : SmoothCells.FULL + 1 + over;
    }

    /** How high the snow is at a corner on top of the ground, in blocks: the mean of the blocks around it that have ground below. */
    float snow(int x, int y, int z) {
        int sum = 0, n = 0;
        for (int i = 0; i < 4; i++) {
            int cx = x - (i & 1), cz = z - (i >> 1), c = cell(cx, y, cz);
            if ((c & SmoothCells.SOLID) == 0 && (cell(cx, y - 1, cz) & SmoothCells.SOLID) != 0) {
                sum += snowOn(cx, y, cz, c);
                n++;
            }
        }
        return n == 0 ? 0 : sum / (8f * n);
    }

    /** Whether the snow at a corner is not of the same height in all blocks around it that have ground below. */
    private boolean uneven(int x, int y, int z) {
        int first = -1;
        for (int i = 0; i < 4; i++) {
            int cx = x - (i & 1), cz = z - (i >> 1), c = cell(cx, y, cz);
            if ((c & SmoothCells.SOLID) == 0 && (cell(cx, y - 1, cz) & SmoothCells.SOLID) != 0) {
                int snow = snowOn(cx, y, cz, c);
                if (first >= 0 && snow != first) {
                    return true;
                }
                first = snow;
            }
        }
        return false;
    }

    /** Whether the snow on a block slopes, because at one of the block's corners it is not of the same height all around. */
    boolean drift(int x, int y, int z) {
        return uneven(x, y + 1, z) || uneven(x + 1, y + 1, z) || uneven(x, y + 1, z + 1) || uneven(x + 1, y + 1, z + 1);
    }

    /** The sides of a block that no other full block covers, a bit for each. */
    int sides(int x, int y, int z) {
        int open = 0;
        for (int side = 0; side < 6; side++) {
            if ((cell(x + SurfaceCollider.SX[side], y + SurfaceCollider.SY[side], z + SurfaceCollider.SZ[side])
                    & (SmoothCells.SOLID | SmoothCells.SOFT)) != SmoothCells.SOLID) {
                open |= 1 << side;
            }
        }
        return open;
    }

    /** Hands over all blocks within these bounds that are no longer cubes and have a side that shows. */
    void each(int x0, int y0, int z0, int x1, int y1, int z1, Shaped to) {
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    int open = open(x, y, z);
                    if (open > 0) {
                        to.block(x, y, z, open);
                    }
                }
            }
        }
    }

    /** Takes a block and its open sides. */
    @FunctionalInterface
    interface Shaped {
        void block(int x, int y, int z, int open);
    }

    /** The parts of a packed move, in blocks. */
    public static float moveX(int move) {
        return (move << 22 >> 22) / (float) SurfaceShape.UNIT;
    }

    public static float moveY(int move) {
        return (move << 12 >> 22) / (float) SurfaceShape.UNIT;
    }

    public static float moveZ(int move) {
        return (move << 2 >> 22) / (float) SurfaceShape.UNIT;
    }

    static int pack(int x, int y, int z) {
        return x & 1023 | (y & 1023) << 10 | (z & 1023) << 20;
    }

    /** A view that works out its answers one by one: for a few questions at a time when nothing changes, on any thread. */
    static SurfaceView direct(SmoothCells cells) {
        return new SurfaceView() {
            private final int[] out = new int[SurfaceShape.VALUES];
            private final Long2IntOpenHashMap known = new Long2IntOpenHashMap();

            @Override
            public int cell(int x, int y, int z) {
                return cells.at(x, y, z);
            }

            @Override
            public int corner(int x, int y, int z) {
                long key = BlockPos.asLong(x, y, z);
                if (known.containsKey(key)) {
                    return known.get(key);
                }
                int move = 0;
                if (SurfaceShape.onSurface(cells, x, y, z, SmoothCells.SOLID)) {
                    SurfaceShape.corner(cells, x, y, z, SmoothCells.SOLID, out);
                    move = pack(out[0], out[1], out[2]);
                }
                known.put(key, move);
                return move;
            }

            @Override
            public int open(int x, int y, int z) {
                if ((cells.at(x, y, z) & SmoothCells.GROUND) == 0 || SurfaceShape.built(cells, x, y, z)) {
                    return -1;
                }
                int open = sides(x, y, z);
                for (int i = 0; i < 8; i++) {
                    if (corner(x + (i & 1), y + (i >> 1 & 1), z + (i >> 2)) != 0) {
                        return open;
                    }
                }
                return drift(x, y, z) ? open : -1;
            }
        };
    }
}
