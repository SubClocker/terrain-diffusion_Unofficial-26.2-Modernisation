package com.github.xandergos.terraindiffusionmc.smooth;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;

/**
 * Keeps the moved corners of the sections in which something moves, for collision. A section is worked
 * out when it is first asked for and forgotten when a block in it or within {@link SurfaceShape#REACH}
 * blocks of it changes. For one level and one thread.
 */
public final class SurfaceStore extends SurfaceView {
    /** Sections kept, at most; the ones not asked for the longest go first. */
    private static final int MOST = 1024;
    private static final long[] NO_BITS = new long[64];
    private static final short[] NO_COUNTS = new short[64];
    private static final Corners NONE = new Corners(NO_BITS, NO_COUNTS, new int[0], NO_BITS, NO_COUNTS, new byte[0], false, false);

    /**
     * What is known of a section. Bits go by y, z and x.
     *
     * @param on     the corners that moved
     * @param before how many of them come before each run of 64
     * @param move   their moves
     * @param shaped the ground blocks that are no longer cubes
     * @param first  how many of them come before each run of 64
     * @param open   their sides that show
     * @param snowy  whether snow lies in the section or near it
     * @param deep   whether a block full of it does
     */
    private record Corners(long[] on, short[] before, int[] move, long[] shaped, short[] first, byte[] open, boolean snowy, boolean deep) {
        /** The same with one block, on which snow lies, more or less among those that are no longer cubes. */
        Corners with(int i, boolean in, int sides, boolean full) {
            long[] s = shaped.clone();
            s[i >> 6] ^= 1L << i;
            int at = first[i >> 6] + Long.bitCount(shaped[i >> 6] & (1L << i) - 1);
            byte[] o = new byte[open.length + (in ? 1 : -1)];
            System.arraycopy(open, 0, o, 0, at);
            if (in) {
                o[at] = (byte) sides;
            }
            System.arraycopy(open, in ? at : at + 1, o, in ? at + 1 : at, open.length - at - (in ? 0 : 1));
            short[] f = first.clone();
            for (int w = (i >> 6) + 1; w < f.length; w++) {
                f[w] += (short) (in ? 1 : -1);
            }
            return new Corners(on, before, move, s, f, o, true, deep || full);
        }
    }

    private final SmoothCells cells;
    private final Reader reader;
    private final SurfaceSection work = new SurfaceSection();
    private final Long2ObjectLinkedOpenHashMap<Corners> kept = new Long2ObjectLinkedOpenHashMap<>();
    private long lastKey;
    private Corners last;
    /** How deep a box was in the ground when it last tried to move down; for whoever moves it, who sets it back to 0. */
    double sunk;
    /** While a mob plans its way, which goes over cubes: they are what it asks for then. */
    private boolean planning;
    /** Goes up with each change of the ground anywhere in the level. */
    private int version;

    /** Reads the blocks of a section and those around it. */
    @FunctionalInterface
    public interface Reader {
        void read(SurfaceSection to, int sectionX, int sectionY, int sectionZ);
    }

    public SurfaceStore(SmoothCells cells) {
        this(cells, (to, x, y, z) -> to.read(cells, x << 4, y << 4, z << 4));
    }

    public SurfaceStore(SmoothCells cells, Reader reader) {
        this.cells = cells;
        this.reader = reader;
    }

    @Override
    public int cell(int x, int y, int z) {
        return cells.at(x, y, z);
    }

    @Override
    public int corner(int x, int y, int z) {
        Corners c = section(x >> 4, y >> 4, z >> 4);
        int i = (y & 15) << 8 | (z & 15) << 4 | x & 15;
        long word = c.on[i >> 6];
        return (word >> i & 1) == 0 ? 0 : c.move[c.before[i >> 6] + Long.bitCount(word & (1L << i) - 1)];
    }

    @Override
    public int open(int x, int y, int z) {
        Corners c = section(x >> 4, y >> 4, z >> 4);
        int i = (y & 15) << 8 | (z & 15) << 4 | x & 15;
        long word = c.shaped[i >> 6];
        return (word >> i & 1) == 0 ? -1 : c.open[c.first[i >> 6] + Long.bitCount(word & (1L << i) - 1)];
    }

    @Override
    boolean snowy(int x, int y, int z) {
        return section(x >> 4, y >> 4, z >> 4).snowy;
    }

    @Override
    void each(int x0, int y0, int z0, int x1, int y1, int z1, Shaped to) {
        for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
            for (int sz = z0 >> 4; sz <= z1 >> 4; sz++) {
                for (int sx = x0 >> 4; sx <= x1 >> 4; sx++) {
                    Corners c = section(sx, sy, sz);
                    if (c.open.length == 0) {
                        continue;
                    }
                    int bx = sx << 4, by = sy << 4, bz = sz << 4;
                    int from = Math.max(x0 - bx, 0), row = (2 << Math.min(x1 - bx, 15)) - (1 << from);
                    for (int y = Math.max(y0 - by, 0), yEnd = Math.min(y1 - by, 15); y <= yEnd; y++) {
                        for (int z = Math.max(z0 - bz, 0), zEnd = Math.min(z1 - bz, 15); z <= zEnd; z++) {
                            int i = y << 8 | z << 4;
                            long word = c.shaped[i >> 6];
                            for (long bits = word & (long) row << i; bits != 0; bits &= bits - 1) {
                                int at = Long.numberOfTrailingZeros(bits);
                                int open = c.open[c.first[i >> 6] + Long.bitCount(word & (1L << at) - 1)];
                                if (open != 0) {
                                    to.block(bx + (at & 15), by + y, bz + z, open);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** How far above the ground blocks their faces may lie within these bounds: half a block, and the snow on them. */
    double reach(double minX, double minY, double minZ, double maxX, double maxZ) {
        int sy = (int) Math.floor(minY - 2.4) >> 4;
        for (int sz = (int) Math.floor(minZ - 0.5) >> 4; sz <= (int) Math.floor(maxZ + 0.5) >> 4; sz++) {
            for (int sx = (int) Math.floor(minX - 0.5) >> 4; sx <= (int) Math.floor(maxX + 0.5) >> 4; sx++) {
                if (section(sx, sy, sz).deep) {
                    return 2.4;
                }
            }
        }
        return 1.4;
    }

    /** Whether a block within these bounds is no longer a cube. */
    public boolean anyShaped(int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
            for (int sz = z0 >> 4; sz <= z1 >> 4; sz++) {
                for (int sx = x0 >> 4; sx <= x1 >> 4; sx++) {
                    Corners c = section(sx, sy, sz);
                    if (c.open.length == 0) {
                        continue;
                    }
                    int bx = sx << 4, by = sy << 4, bz = sz << 4;
                    long row = (2L << Math.min(x1 - bx, 15)) - (1L << Math.max(x0 - bx, 0));
                    for (int y = Math.max(y0 - by, 0), yEnd = Math.min(y1 - by, 15); y <= yEnd; y++) {
                        for (int z = Math.max(z0 - bz, 0), zEnd = Math.min(z1 - bz, 15); z <= zEnd; z++) {
                            int i = y << 8 | z << 4;
                            if ((c.shaped[i >> 6] & row << i) != 0) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private Corners section(int x, int y, int z) {
        long key = key(x, y, z);
        Corners c = last;
        if (c == null || key != lastKey) {
            c = kept.getAndMoveToFirst(key);
            if (c == null) {
                c = make(x, y, z);
                kept.putAndMoveToFirst(key, c);
                if (kept.size() > MOST) {
                    kept.removeLast();
                }
            }
            last = c;
            lastKey = key;
        }
        return c;
    }

    private static long key(int x, int y, int z) {
        return (long) (x & 0x3FFFFF) << 42 | (long) (z & 0x3FFFFF) << 20 | y & 0xFFFFF;
    }

    /** A block has changed. */
    public void changed(int x, int y, int z) {
        version++;
        if (kept.isEmpty()) {
            return;
        }
        int r = SurfaceShape.REACH;
        // a corner looks at the blocks from three before it to two behind it
        for (int sx = x - r >> 4; sx <= x + r >> 4; sx++) {
            for (int sy = y - r >> 4; sy <= y + r >> 4; sy++) {
                for (int sz = z - r >> 4; sz <= z + r >> 4; sz++) {
                    kept.remove(key(sx, sy, sz));
                }
            }
        }
        last = null;
    }

    /** The snow in a block has changed, and nothing else: the corners of the ground stay where they are. */
    void changedSnow(int x, int y, int z, int bits) {
        version++;
        int snow = SmoothCells.snow(bits), r = SurfaceShape.REACH;
        if (kept.isEmpty()) {
            return;
        }
        if (snow == 0) {
            slope(x, y, z);
            return;
        }
        for (int sx = x - r >> 4; sx <= x + r >> 4; sx++) {
            for (int sy = y - r >> 4; sy <= y + r >> 4; sy++) {
                for (int sz = z - r >> 4; sz <= z + r >> 4; sz++) {
                    long key = key(sx, sy, sz);
                    Corners c = kept.get(key);
                    if (c != null && c.open.length > 0 && (!c.snowy || snow == SmoothCells.FULL && !c.deep)) {
                        kept.put(key, new Corners(c.on, c.before, c.move, c.shaped, c.first, c.open, true, c.deep || snow == SmoothCells.FULL));
                    }
                }
            }
        }
        last = null;
        slope(x, y, z);
    }

    /** After a change of snow: whether it slopes on the ground blocks around, which are then no longer cubes to those who walk there. */
    private void slope(int x, int y, int z) {
        // snow on a block full of snow counts with that one
        int below = SmoothCells.snow(cells.at(x, y - 1, z)) == SmoothCells.FULL ? 2 : 1;
        for (int gz = z - 1; gz <= z + 1; gz++) {
            for (int gx = x - 1; gx <= x + 1; gx++) {
                long key = key(gx >> 4, y - below >> 4, gz >> 4);
                Corners c = kept.get(key);
                if (c == null || c.on.length == 0) {
                    continue;
                }
                int gy = y - below, i = (gy & 15) << 8 | (gz & 15) << 4 | gx & 15;
                boolean was = (c.shaped[i >> 6] >> i & 1) != 0;
                if (was && moved(gx, gy, gz) || (cells.at(gx, gy, gz) & SmoothCells.GROUND) == 0) {
                    continue;
                }
                boolean now = drift(gx, gy, gz) && !SurfaceShape.built(cells, gx, gy, gz);
                if (now != was) {
                    kept.put(key, c.with(i, now, now ? sides(gx, gy, gz) : 0, full(gx, gy + 1, gz)));
                    last = null;
                }
            }
        }
    }

    /** Whether a block full of snow lies here or beside it. */
    private boolean full(int x, int y, int z) {
        for (int i = 0; i < 9; i++) {
            if (SmoothCells.snow(cells.at(x - 1 + i % 3, y, z - 1 + i / 3)) == SmoothCells.FULL) {
                return true;
            }
        }
        return false;
    }

    /** Whether one of the corners of a block moved. */
    private boolean moved(int x, int y, int z) {
        for (int i = 0; i < 8; i++) {
            if (corner(x + (i & 1), y + (i >> 1 & 1), z + (i >> 2)) != 0) {
                return true;
            }
        }
        return false;
    }

    /** All blocks of a chunk have come, gone or changed. */
    public void changedChunk(int x, int z) {
        version++;
        for (LongIterator keys = kept.keySet().iterator(); keys.hasNext(); ) {
            long key = keys.nextLong();
            if (Math.abs((int) (key >> 42) - x) <= 1 && Math.abs((int) (key << 22 >> 42) - z) <= 1) {
                keys.remove();
            }
        }
        last = null;
    }

    /** Before a move, see {@link SmoothWalk#settle}. */
    public void forgetSunk() {
        sunk = 0;
    }

    /** Forgets everything. */
    public void clear() {
        version++;
        kept.clear();
        last = null;
    }

    /** Whether a mob plans its way now, see {@link SmoothWalk#of}. */
    boolean planning() {
        return planning;
    }

    public void planning(boolean planning) {
        this.planning = planning;
    }

    int version() {
        return version;
    }

    /** Sections kept now. */
    public int size() {
        return kept.size();
    }

    private Corners make(int sx, int sy, int sz) {
        reader.read(work, sx, sy, sz);
        if (work.solve() == 0) {
            return NONE;
        }
        long[] on = new long[64], shaped = new long[64];
        short[] before = new short[64], first = new short[64];
        int moves = 0, blocks = 0;
        for (int i = 0; i < 4096; i += 16) {
            int y = i >> 8, z = i >> 4 & 15;
            on[i >> 6] |= (long) (work.moved(y, z) & 0xFFFF) << i;
            shaped[i >> 6] |= (long) work.shaped(y, z) << i;
        }
        for (int w = 0; w < 64; w++) {
            before[w] = (short) moves;
            first[w] = (short) blocks;
            moves += Long.bitCount(on[w]);
            blocks += Long.bitCount(shaped[w]);
        }
        if (moves == 0 && blocks == 0) {
            return NONE;
        }
        int[] move = new int[moves], d = work.data();
        byte[] open = new byte[blocks];
        int m = 0, b = 0;
        for (int w = 0; w < 64; w++) {
            for (long bits = on[w]; bits != 0; bits &= bits - 1) {
                int i = w << 6 | Long.numberOfTrailingZeros(bits), at = work.find(i & 15, i >> 8, i >> 4 & 15);
                move[m++] = pack(d[at], d[at + 1], d[at + 2]);
            }
            for (long bits = shaped[w]; bits != 0; bits &= bits - 1) {
                int i = w << 6 | Long.numberOfTrailingZeros(bits);
                open[b++] = (byte) work.open(i & 15, i >> 8, i >> 4 & 15);
            }
        }
        return new Corners(on, before, move, shaped, first, open, work.snowy(), work.deep());
    }
}
