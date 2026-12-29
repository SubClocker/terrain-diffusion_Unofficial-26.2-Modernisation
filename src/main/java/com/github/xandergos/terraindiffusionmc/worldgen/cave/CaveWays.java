package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldCaves;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What keeps off the ways into a cave that one walks: the canyons that lead down into a cave that falls, and the mouths of passages.
 * On the last {@link #IN} blocks of such a way and the first {@link #OUT} in front of it no plant stands and no leaf hangs lower than
 * {@link #HEAD} blocks over it, and no trunk stands within {@link #TRUNK} blocks of its sides, whatever tree it is.
 *
 * <p>It is settled by the place of a tree, before it grows, from the caves and the finished ground alone, so it does not matter which
 * chunk is made first. Only asked while land is made: what a player plants and what grows later is left alone.
 */
public final class CaveWays {
    /** Blocks of a way inside and in front of its opening, free height over it, and how far trunks keep from its sides. */
    static final int IN = 12, OUT = 6, HEAD = 3, TRUNK = 4;
    /** How far (blocks) out of its region any of this may reach. */
    private static final int MARGIN = 16;
    private static final int NONE = Integer.MIN_VALUE;

    /** A way, from its outer end inwards; (dx, dz) leads out of it. */
    record In(List<Piece> pieces, double dx, double dz) {
    }

    static final CaveWays NOTHING = new CaveWays(List.of(), (x, z) -> NONE);

    /** By column, in blocks of the cell and heights over the sea: the lowest block a leaf may fill; and the ground where no trunk may stand. */
    private final Long2IntOpenHashMap boughs = new Long2IntOpenHashMap(), trunks = new Long2IntOpenHashMap();
    /** What the ways fill: {lowest x, z, highest x, z}. */
    private final List<int[]> boxes = new ArrayList<>();
    /** For checks: is told the places of trees that were left out. */
    public static volatile LongConsumer left;
    /** For checks: made-up ways in place of the world's. */
    static volatile CaveBook.Ways planted;

    interface Ground {
        /** The first block over the ground. */
        int top(int x, int z);

        /** Where one stands in a passage whose lowest open block is {@code floor}: a heap may lie on it. */
        default int stands(int x, int z, int floor) {
            return floor;
        }
    }

    CaveWays(List<In> ways, Ground ground) {
        boughs.defaultReturnValue(NONE);
        trunks.defaultReturnValue(NONE);
        for (In way : ways) add(way, ground);
    }

    private void add(In way, Ground finished) {
        // (the finished ground takes longer to ask than all the rest, and most columns are asked for a dozen times)
        Long2IntOpenHashMap tops = new Long2IntOpenHashMap();
        Ground ground = (x, z) -> tops.computeIfAbsent(key(x, z), k -> finished.top(x, z));
        // the middle of the way, half a block at a time: {x, z, piece, or -1 in front of it}
        List<double[]> line = new ArrayList<>();
        Piece first = way.pieces.get(0);
        for (double t = OUT; t > 0; t -= 0.5) line.add(new double[]{first.ax() + t * way.dx, first.az() + t * way.dz, -1});
        double gone = 0;
        for (int i = 0; i < way.pieces.size() && gone < IN; i++) {
            Piece p = way.pieces.get(i);
            double l = Math.sqrt((p.bx() - p.ax()) * (p.bx() - p.ax()) + (p.bz() - p.az()) * (p.bz() - p.az()));
            for (double t = 0; t <= l && gone + t <= IN; t += 0.5) line.add(new double[]{p.ax() + t / Math.max(l, 1e-6) * (p.bx() - p.ax()), p.az() + t / Math.max(l, 1e-6) * (p.bz() - p.az()), i});
            gone += l;
        }
        int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, NONE, NONE};
        for (double[] q : line) {
            Piece p = q[2] < 0 ? first : way.pieces.get((int) q[2]);
            double wide = Math.max(CaveShape.wide(p), 1), far = wide + TRUNK;
            int px = (int) Math.floor(q[0]), pz = (int) Math.floor(q[1]), floor = q[2] < 0 ? ground.top(px, pz) : floor(p, q[0], q[1]);
            int over = q[2] < 0 ? floor : finished.stands(px, pz, floor);
            for (int z = (int) Math.floor(q[1] - far); z <= q[1] + far; z++)
                for (int x = (int) Math.floor(q[0] - far); x <= q[0] + far; x++) {
                    double ex = x + 0.5 - q[0], ez = z + 0.5 - q[1], d = ex * ex + ez * ez;
                    if (d > far * far) continue;
                    long key = key(x, z);
                    int top = ground.top(x, z), stands = q[2] < 0 ? top : finished.stands(x, z, floor);
                    // (a tree on the rock over a mouth is out of the way)
                    if (top <= Math.max(floor, over) + HEAD + TRUNK) trunks.put(key, top);
                    if (d <= wide * wide) boughs.put(key, Math.max(boughs.get(key), stands + HEAD));
                    box = new int[]{Math.min(box[0], x), Math.min(box[1], z), Math.max(box[2], x), Math.max(box[3], z)};
                }
        }
        boxes.add(box);
    }

    /** The lowest block that a piece leaves open in its middle. */
    private static int floor(Piece p, double x, double z) {
        return (int) Math.ceil(CaveShape.height(p, x, z) - (p.kind() == CaveNet.Kind.TUBE ? p.high() : 1.2) - 0.5);
    }

    private static long key(int x, int z) {
        return (long) x << 32 | z & 0xffffffffL;
    }

    /** Whether the ways of this region have anything to do with these columns of the cell. */
    boolean near(int x0, int z0, int x1, int z1) {
        for (int[] b : boxes) if (b[0] <= x1 && b[2] >= x0 && b[1] <= z1 && b[3] >= z0) return true;
        return false;
    }

    /** Whether no trunk may stand on this column of the cell. */
    boolean noTrunk(int x, int z) {
        return trunks.containsKey(key(x, z));
    }

    /** Lowest block over the sea that a leaf may fill over this column of the cell, or {@link Integer#MIN_VALUE}. */
    int lowest(int x, int z) {
        return boughs.get(key(x, z));
    }

    int columns() {
        return trunks.size();
    }

    // ------------------------------------------------------------------
    // Asked by what grows, in blocks of the world. Waits for the caves: not for the server's thread
    // ------------------------------------------------------------------

    /** The ways of the regions that may reach to these columns, one after the other; {@code what} says whether that is enough. */
    private static boolean ask(int x0, int z0, int x1, int z1, java.util.function.Predicate<CaveBook.Ways> what) {
        if (!WorldCaves.on()) return false;
        CaveBook.Ways[] had = new CaveBook.Ways[4];
        for (int i = 0; i < 4; i++) {
            CaveBook.Ways w = planted != null ? planted : CaveBook.ways(i % 2 == 0 ? x0 - MARGIN : x1 + MARGIN, i < 2 ? z0 - MARGIN : z1 + MARGIN);
            if (w == null) continue;   // (the world was closed while waiting)
            boolean again = false;
            for (int j = 0; j < i; j++) again |= had[j] != null && had[j].ways() == w.ways();
            if (again) continue;
            had[i] = w;
            if (what.test(w)) return true;
        }
        return false;
    }

    /** Waits for all caves that the plants of the chunk at (x0, z0) may ask for. False when the server stopped before they were there. */
    public static boolean ready(int x0, int z0) {
        int far = 34 + MARGIN;   // (a tree of the next chunk, and as far as its boughs look)
        for (int i = 0; i < 4 && WorldCaves.on() && planted == null; i++)
            if (CaveBook.ways(i % 2 == 0 ? x0 - far : x0 + 15 + far, i < 2 ? z0 - far : z0 + 15 + far) == null) return false;
        return true;
    }

    /** Whether a way runs near these columns; few do. */
    public static boolean any(int x0, int z0, int x1, int z1) {
        return ask(x0, z0, x1, z1, w -> w.ways().near(x0 - w.x0(), z0 - w.z0(), x1 - w.x0(), z1 - w.z0()));
    }

    /** Whether no tree, dead trunk or anything else as high may stand at (x, z). */
    public static boolean trunk(int x, int z) {
        return ask(x, z, x, z, w -> w.ways().noTrunk(x - w.x0(), z - w.z0()));
    }

    /** Whether a tree does not grow at (x, z), or a bush: that may stand beside a way, not on it. */
    public static boolean bars(int x, int z, boolean bush) {
        return bush ? bough(x, z) != NONE : trunk(x, z);
    }

    /** The lowest block a leaf may fill over column (x, z); {@link Integer#MIN_VALUE} where no way runs. */
    public static int bough(int x, int z) {
        int[] y = {NONE};
        ask(x, z, x, z, w -> {
            y[0] = Math.max(y[0], w.ways().lowest(x - w.x0(), z - w.z0()));
            return false;
        });
        return y[0] == NONE ? NONE : y[0] + HeightConverter.seaLevel();
    }

    /** Whether a plant at (x, y, z) would stand on a way. */
    public static boolean on(int x, int y, int z) {
        int b = bough(x, z);
        return b != NONE && y < b && y >= b - HEAD - 3;
    }

    /** Trees made of blocks are written whole: their leaves low over a way go again, whichever was made first. */
    public static void clear(WorldGenLevel level, int x0, int z0, int x1, int z1) {
        if (!any(x0, z0, x1, z1)) return;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int z = z0; z <= z1; z++)
            for (int x = x0; x <= x1; x++) {
                int b = bough(x, z);
                for (int y = b - 1; b != NONE && y >= b - HEAD - 1; y--) {
                    BlockState s = level.getBlockState(p.set(x, y, z));
                    if (s.is(Blocks.VINE) || s.getBlock() instanceof LeavesBlock && !s.getValue(LeavesBlock.PERSISTENT)) level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                }
            }
    }
}
