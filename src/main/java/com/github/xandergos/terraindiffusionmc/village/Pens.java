package com.github.xandergos.terraindiffusionmc.village;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.ref.SoftReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Whether the beasts of a village can get out of their pastures, and what closes the way. A chunk sees no other, so nobody
 * can walk round a pasture in the world itself. Instead the part of it that lies in one terrain tile is drawn on paper, with
 * everything else in those chunks and by the same code, and walked over there as a beast would. Where one gets out the last
 * column of the pasture on that way is fenced, until none is left; each chunk then puts up its share when all else stands.
 *
 * <p>At the edge of the tile the pasture goes on: beasts may come from there, and what lies beyond is the next tile's to close.
 * A column is closed by the tile it lies in and by no other, so the answer is the same for all chunks in any order.
 */
final class Pens {
    /** How high a beast jumps and how deep it drops of its own accord. */
    private static final double JUMP = 1.2, DROP = 3;
    /** After so many rounds a pasture is given up and stays empty; each round closes every way out that it finds. */
    private static final int ROUNDS = 40;

    /** What stands in a column of a pasture so that nobody gets through there, from the ground up. */
    record Mend(int x, int z, BlockState[] of) {
    }

    /** The pastures of one tile. */
    static final class Pen {
        private boolean done;
        final List<Mend> mends = new ArrayList<>();
        /** Fields that could not be closed, by number. */
        final TreeSet<Integer> open = new TreeSet<>();
        /** Beasts of herds whose pasture a road has pushed away from under them, in columns of the world where it lies now. */
        final List<Land.Beast> moved = new ArrayList<>();
    }

    private final ConcurrentHashMap<Long, Pen> pens = new ConcurrentHashMap<>();

    /** By chunk of the world: how the fields lay on the paper, kept while there is room until the chunk is drawn. */
    private final ConcurrentHashMap<Long, SoftReference<Fields.Laid>> laid = new ConcurrentHashMap<>();

    /** How the fields of a chunk lie if that has been worked out here; only once, a chunk is seldom drawn again. */
    Fields.Laid laid(int x, int z) {
        SoftReference<Fields.Laid> l = laid.remove(BlockPos.asLong(x >> 4, 0, z >> 4));
        return l == null ? null : l.get();
    }

    /** The pastures of the tile that holds a column of the world, {@code shift} from the plan's own frame. */
    Pen of(SettlementPlan p, int x, int z, int shift) {
        int T = Terrain.size(), tx = Math.floorDiv(x, T) * T, tz = Math.floorDiv(z, T) * T;
        Pen pen = pens.computeIfAbsent(BlockPos.asLong(tx, 0, tz), k -> new Pen());
        synchronized (pen) {
            if (!pen.done) {
                Paper paper = new Paper(p, tx, tz, shift);
                paper.close(pen);
                for (Fields f : paper.fields) if (f != null) laid.put(BlockPos.asLong(f.chunkX(), 0, f.chunkZ()), new SoftReference<>(f.laid()));
                pen.done = true;
            }
        }
        return pen;
    }

    // ================================================================================================= the drawing

    private static final class Paper implements BlockSink {
        private static final BlockState STONE = Blocks.STONE.defaultBlockState(), DIRT = Blocks.DIRT.defaultBlockState(), GRASS = Blocks.GRASS_BLOCK.defaultBlockState(),
                WATER = Blocks.WATER.defaultBlockState(), AIR = Blocks.AIR.defaultBlockState();
        private static final Direction[] AROUND = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

        private final SettlementPlan p;
        private final int x0, z0, w, shift, row;
        private final Terrain t;
        private final Long2ObjectOpenHashMap<BlockState> put = new Long2ObjectOpenHashMap<>();
        /** By chunk: what its columns belong to. */
        private final Fields[] fields;
        private final boolean[] drawn;
        /** Columns with more than the bare ground and what a beast walks through. */
        private final boolean[] built;
        private int chunkX, chunkZ;
        /** Columns where beasts are, or may come from. */
        private final TreeSet<Integer> from = new TreeSet<>();
        /** By column: the lowest and the highest place a beast has stood; NaN where none comes. */
        private final double[] low, high;
        private final TreeSet<Integer> closed = new TreeSet<>();

        Paper(SettlementPlan p, int x0, int z0, int shift) {
            this.p = p;
            this.x0 = x0;
            this.z0 = z0;
            this.shift = shift;
            t = Terrain.tile(x0, z0);
            w = t.w;
            row = w + 15 >> 4;
            fields = new Fields[row * row];
            drawn = new boolean[row * row];
            built = new boolean[w * w];
            low = new double[w * w];
            high = new double[w * w];
        }

        private boolean in(int x, int z) {
            return x >= x0 && z >= z0 && x < x0 + w && z < z0 + w;
        }

        private int i(int x, int z) {
            return (z - z0) * w + x - x0;
        }

        /** The chunk of a column, drawn if it is not yet. */
        private Fields chunk(int x, int z) {
            int k = (z - z0 >> 4) * row + (x - x0 >> 4);
            if (!drawn[k]) {
                drawn[k] = true;
                chunkX = x >> 4;
                chunkZ = z >> 4;
                SettlementPlacer.place(this, chunkX, chunkZ, f -> {
                    if (f.of(p, shift)) fields[k] = f;
                });
            }
            return fields[k];
        }

        /** The number of the pasture that a column belongs to, as its own chunk has it, or -1. */
        private int pasture(int x, int z) {
            Fields f = chunk(x, z);
            return f == null ? -1 : f.herded(x - shift, z);
        }

        // ------------------------------------------------------------------------------------------------- the walk

        void close(Pen pen) {
            for (Land.Beast b : p.land.beasts) if (in(b.x() + shift, b.z())) chunk(b.x() + shift, b.z());
            follow(pen);
            // where a pasture goes on in the next tile somebody may come from there
            for (int k = 0; k < w; k++) {
                rim(x0 + k, z0, 0, -1);
                rim(x0 + k, z0 + w - 1, 0, 1);
                rim(x0, z0 + k, -1, 0);
                rim(x0 + w - 1, z0 + k, 1, 0);
            }
            for (int round = 0; ; round++) {
                TreeSet<Integer> out = walk();
                if (out.isEmpty()) break;
                if (round == ROUNDS) {
                    for (int c : out) pen.open.add(pasture(x0 + c % w, z0 + c / w));
                    break;
                }
                for (int c : out) raise(x0 + c % w, z0 + c / w);
            }
            for (int c : closed) {
                int x = x0 + c % w, z = z0 + c / w, y = surface(x, z);
                List<BlockState> of = new ArrayList<>();
                for (BlockState s; !(s = get(x, y + of.size(), z)).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() && of.size() < 12; ) of.add(s);
                pen.mends.add(new Mend(x, z, of.toArray(new BlockState[0])));
            }
        }

        /** Sends the herds of which nobody has found grass after their pastures. */
        private void follow(Pen pen) {
            TreeSet<Integer> met = new TreeSet<>();
            for (int c : List.copyOf(from)) met.add(pasture(x0 + c % w, z0 + c / w));
            // by number of the pasture: how far off its herd has found it
            Map<Integer, int[]> off = new TreeMap<>();
            for (Land.Beast b : p.land.beasts) {
                int x = b.x() + shift, z = b.z();
                if (!in(x, z)) continue;
                FieldNet.Field home = p.land.net.at(b.x() + 0.5, z + 0.5);
                if (!p.land.herded(home) || met.contains(home.index)) continue;
                int[] by = off.get(home.index), at = grass(home.index, by == null ? x : x + by[0], by == null ? z : z + by[1], by == null ? 72 : 12);
                if (by == null) off.put(home.index, by = at == null ? new int[]{1 << 20, 0} : new int[]{at[0] - x, at[1] - z});
                if (at == null) continue;
                pen.moved.add(new Land.Beast(at[0], at[1], b.type()));
                from.add(i(at[0], at[1]));
            }
        }

        /** The nearest column with grass well inside a pasture, in steps of three; null if there is none within {@code reach}. */
        private int[] grass(int pasture, int x, int z, int reach) {
            int[] best = null;
            double least = reach + 0.5;
            for (int r = 0; r < least; r += 3)
                for (int a = -r; a <= r; a += 3)
                    for (int k = 0; k < (r == 0 ? 1 : 4); k++) {
                        int nx = x + (k == 0 ? a : k == 1 ? r : k == 2 ? -a : -r), nz = z + (k == 0 ? -r : k == 1 ? a : k == 2 ? r : -a);
                        double d = Math.hypot(nx - x, nz - z);
                        if (d >= least || !in(nx, nz) || pasture(nx, nz) != pasture) continue;
                        boolean inside = true;
                        for (Direction e : AROUND) inside &= in(nx + 2 * e.getStepX(), nz + 2 * e.getStepZ()) && pasture(nx + 2 * e.getStepX(), nz + 2 * e.getStepZ()) == pasture;
                        int y = surface(nx, nz);
                        if (!inside || waterSurface(nx, nz) != Integer.MIN_VALUE || !get(nx, y - 1, nz).is(Blocks.GRASS_BLOCK) || get(nx, y, nz).blocksMotion() || get(nx, y + 1, nz).blocksMotion()) continue;
                        least = d;
                        best = new int[]{nx, nz};
                    }
            return best;
        }

        private void rim(int x, int z, int dx, int dz) {
            FieldNet.Field f = p.land.net.at(x - shift + 0.5, z + 0.5);
            if (p.land.herded(f) && p.land.net.at(x - shift + dx + 0.5, z + dz + 0.5) == f) from.add(i(x, z));
        }

        /** Lets the beasts go wherever they can within their pastures; the columns from which one steps out. */
        private TreeSet<Integer> walk() {
            Arrays.fill(low, Double.NaN);
            Arrays.fill(high, Double.NaN);
            TreeSet<Integer> out = new TreeSet<>();
            ArrayDeque<double[]> next = new ArrayDeque<>();
            for (int c : List.copyOf(from)) {
                int x = x0 + c % w, z = z0 + c / w;
                if (!closed.contains(c) && pasture(x, z) >= 0) come(next, x, z, hoof(x, surface(x, z), z));
            }
            while (!next.isEmpty()) {
                double[] q = next.poll();
                int x = (int) q[0], z = (int) q[2], f = pasture(x, z);
                for (Direction d : AROUND) {
                    int nx = x + d.getStepX(), nz = z + d.getStepZ();
                    if (!in(nx, nz)) {
                        if (chunk(x, z).leaves(x - shift, z, d)) out.add(i(x, z));
                        continue;
                    }
                    double y = hoof(nx, q[1], nz);
                    if (Double.isNaN(y)) continue;
                    if (pasture(nx, nz) == f) come(next, nx, nz, y);
                    else out.add(i(x, z));
                }
            }
            return out;
        }

        private void come(ArrayDeque<double[]> next, int x, int z, double y) {
            int c = i(x, z);
            if (Double.isNaN(y) || y >= low[c] && y <= high[c]) return;
            low[c] = Double.isNaN(low[c]) ? y : Math.min(low[c], y);
            high[c] = Double.isNaN(high[c]) ? y : Math.max(high[c], y);
            next.add(new double[]{x, y, z});
        }

        /** How high a beast stands in a column that it comes to from {@code from}; NaN if it cannot. */
        private double hoof(int x, double from, int z) {
            int c = i(x, z);
            if (!built[c]) return t.wy[c] == Terrain.DRY && t.g[c] <= from + JUMP && t.g[c] >= from - DROP ? t.g[c] : Double.NaN;
            for (int y = (int) Math.floor(from + JUMP); y >= from - DROP - 1; y--) {
                BlockState b = get(x, y, z);
                if (b.isAir()) continue;
                if (!b.getFluidState().isEmpty()) return Double.NaN;
                var s = b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
                if (s.isEmpty()) continue;
                double top = y + s.max(Direction.Axis.Y);
                if (top > from + JUMP || top < from - DROP) return Double.NaN;
                for (int a = y + 1; a < top + 1.3; a++) if (!get(x, a, z).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) return Double.NaN;
                return top;
            }
            return Double.NaN;
        }

        /** Puts up what stands there higher, or a new piece of what stands round the pastures, so that nobody comes into the column from beside it. */
        private void raise(int x, int z) {
            int c = i(x, z), y = surface(x, z);
            double most = high[c];
            for (Direction d : AROUND) {
                int nx = x + d.getStepX(), nz = z + d.getStepZ();
                if (in(nx, nz) && high[i(nx, nz)] > most) most = high[i(nx, nz)];
            }
            BlockState of = null;
            for (BlockState b; !(b = get(x, y, z)).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty(); y++) of = b;
            if (of == null || !(of.getBlock() instanceof LeavesBlock || of.getBlock() instanceof FenceBlock || of.getBlock() instanceof FenceGateBlock || of.getBlock() instanceof WallBlock))
                of = Fields.boundary(p, x - shift, y, z);
            int top = (int) Math.floor(most + (of.getBlock() instanceof LeavesBlock ? JUMP - 1 : JUMP - 1.5)) + 1;
            do put.put(BlockPos.asLong(x, y, z), of); while (++y <= top);
            built[c] = true;
            closed.add(c);
        }

        // ------------------------------------------------------------------------------------------------- the paper

        @Override
        public boolean writable(int x, int z) {
            return x >> 4 == chunkX && z >> 4 == chunkZ;
        }

        @Override
        public BlockState get(int x, int y, int z) {
            BlockState s = put.get(BlockPos.asLong(x, y, z));
            if (s != null) return s;
            if (!in(x, z)) return AIR;
            int c = i(x, z), g = t.g[c];
            return y < g - 4 ? STONE : y < g - 1 ? DIRT : y < g ? GRASS : t.wy[c] != Terrain.DRY && y < t.wy[c] ? WATER : AIR;
        }

        @Override
        public void set(int x, int y, int z, BlockState state) {
            if (!writable(x, z)) return;
            put.put(BlockPos.asLong(x, y, z), state);
            int c = i(x, z);
            if (!built[c]) built[c] = y < t.g[c] ? !state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
                    : !state.getFluidState().isEmpty() || !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
        }

        @Override
        public int surface(int x, int z) {
            return in(x, z) ? t.g[i(x, z)] : 0;
        }

        @Override
        public int waterSurface(int x, int z) {
            return !in(x, z) || t.wy[i(x, z)] == Terrain.DRY ? Integer.MIN_VALUE : t.wy[i(x, z)];
        }

        @Override
        public int minY() {
            return Integer.MIN_VALUE / 2;
        }

        @Override
        public int maxY() {
            return Integer.MAX_VALUE / 2;
        }

        @Override
        public void spawnVillager(double x, double y, double z, String profession) {
        }

        @Override
        public void spawnAnimal(double x, double y, double z, String type) {
            if (in((int) Math.floor(x), (int) Math.floor(z))) from.add(i((int) Math.floor(x), (int) Math.floor(z)));
        }
    }
}
