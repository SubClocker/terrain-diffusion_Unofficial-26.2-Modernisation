package com.github.xandergos.terraindiffusionmc.smooth;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.Arrays;

/**
 * Keeps the moved corners of the sections in which something moves, for collision. A section is worked
 * out when it is first asked for and forgotten when a block in it or within {@link SurfaceShape#REACH}
 * blocks of it changes. For one level and one thread.
 */
public final class SurfaceStore {
    private static final int MOST = 1024;
    private static final Corners NONE = new Corners(new long[64], new short[64], new int[0]);

    /** A section's corners: which lie on the surface, how many do before each run of 64, and their moves. */
    private record Corners(long[] on, short[] before, int[] move) {
    }

    private final SmoothCells cells;
    private final SurfaceSection work = new SurfaceSection();
    private final Long2ObjectLinkedOpenHashMap<Corners> kept = new Long2ObjectLinkedOpenHashMap<>();
    private long lastKey;
    private Corners last;

    public SurfaceStore(SmoothCells cells) {
        this.cells = cells;
    }

    /** What the block at (x, y, z) is, see {@link SmoothCells}. */
    public int cell(int x, int y, int z) {
        return cells.at(x, y, z);
    }

    /** The move of a corner of the grid, packed: see {@link #x}, {@link #y}, {@link #z}. No move off the surface. */
    public int corner(int x, int y, int z) {
        long key = key(x >> 4, y >> 4, z >> 4);
        Corners c = last;
        if (c == null || key != lastKey) {
            c = kept.getAndMoveToFirst(key);
            if (c == null) {
                c = make(x >> 4, y >> 4, z >> 4);
                kept.putAndMoveToFirst(key, c);
                if (kept.size() > MOST) {
                    kept.removeLast();
                }
            }
            last = c;
            lastKey = key;
        }
        int i = (y & 15) << 8 | (z & 15) << 4 | x & 15;
        long word = c.on[i >> 6];
        return (word >> i & 1) == 0 ? 0 : c.move[c.before[i >> 6] + Long.bitCount(word & (1L << i) - 1)];
    }

    /** The parts of a packed move, in blocks. */
    static float x(int move) {
        return (move << 22 >> 22) / (float) SurfaceShape.UNIT;
    }

    static float y(int move) {
        return (move << 12 >> 22) / (float) SurfaceShape.UNIT;
    }

    static float z(int move) {
        return (move << 2 >> 22) / (float) SurfaceShape.UNIT;
    }

    private static int pack(int x, int y, int z) {
        return x & 1023 | (y & 1023) << 10 | (z & 1023) << 20;
    }

    private static long key(int x, int y, int z) {
        return (long) (x & 0x3FFFFF) << 42 | (long) (z & 0x3FFFFF) << 20 | y & 0xFFFFF;
    }

    /** A block has changed. */
    public void changed(int x, int y, int z) {
        if (kept.isEmpty()) {
            return;
        }
        int r = SurfaceShape.REACH;
        // a corner looks at the blocks from three before it to two behind it
        for (int sx = x - r + 1 >> 4; sx <= x + r >> 4; sx++) {
            for (int sy = y - r + 1 >> 4; sy <= y + r >> 4; sy++) {
                for (int sz = z - r + 1 >> 4; sz <= z + r >> 4; sz++) {
                    kept.remove(key(sx, sy, sz));
                }
            }
        }
        last = null;
    }

    /** Forgets everything. */
    public void clear() {
        kept.clear();
        last = null;
    }

    private Corners make(int sx, int sy, int sz) {
        int n = work.read(cells, sx << 4, sy << 4, sz << 4).solve();
        if (n == 0) {
            return NONE;
        }
        long[] on = new long[64];
        short[] before = new short[64];
        int[] move = new int[n];
        int k = 0;
        for (int i = 0; i < 4096; i++) {
            if ((i & 63) == 0) {
                before[i >> 6] = (short) k;
            }
            int at = work.find(i & 15, i >> 8, i >> 4 & 15);
            if (at >= 0) {
                int[] d = work.data();
                on[i >> 6] |= 1L << i;
                move[k++] = pack(d[at], d[at + 1], d[at + 2]);
            }
        }
        return new Corners(on, before, k == n ? move : Arrays.copyOf(move, k));
    }
}
