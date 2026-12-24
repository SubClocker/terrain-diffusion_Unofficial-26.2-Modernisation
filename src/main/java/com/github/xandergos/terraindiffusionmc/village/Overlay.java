package com.github.xandergos.terraindiffusionmc.village;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Everything a plan or a tile of roads puts on the ground, drawn once with full knowledge of its surroundings and then
 * copied out chunk by chunk: because no chunk decides anything itself, there are no seams and the order in which chunks
 * are drawn cannot matter.
 *
 * <p>Two layers: <b>columns</b> bring the ground to a level (fill below, clear above, one top block), <b>blocks</b> are set
 * after them. Blocks below a column's water level are waterlogged where they can be, and air never replaces water.
 */
final class Overlay implements Things.Put {
    static final BlockState AIR = Blocks.AIR.defaultBlockState();

    Terrain t;
    private final Long2ObjectOpenHashMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    private final List<Sign> signs = new ArrayList<>();

    /** One graded column: {@code level} is the first free block above {@code top} (null: the ground's own surface block); {@code dry}: no river, lake or sea there when it was planned. */
    record Column(int x, int z, int level, BlockState top, BlockState fill, int clear, boolean dry) {
    }

    /** A sign with its lines of text. */
    record Sign(int x, int y, int z, BlockState state, String[] lines) {
    }

    Overlay(Terrain t) {
        this.t = t;
    }

    // ------------------------------------------------------------------------------------------------- writing

    /** Brings column (x, z) to {@code level}: {@code top} just below it, {@code fill} down to the ground, {@code clear} blocks of air (below 0: what stands above it stays). */
    void column(int x, int z, int level, BlockState top, BlockState fill, int clear) {
        if (!t.in(x, z)) return;
        columns.put(BlockPos.asLong(x, 0, z), new Column(x, z, level, top == null ? null : Paving.laid(top), Paving.laid(fill), clear, t.wy[t.i(x, z)] == Terrain.DRY));
    }

    /** What a house has over a way that leads through it stays: nothing is cleared at {@code y} or above over column (x, z). */
    void under(int x, int z, int y) {
        Column c = columnAt(x, z);
        if (c != null && c.clear > 0 && c.level + c.clear >= y) columns.put(BlockPos.asLong(x, 0, z), new Column(x, z, c.level, c.top, c.fill, Math.max(0, y - 1 - c.level), c.dry));
    }

    /** Boughs of trees stay at {@code y} or above over column (x, z), so that people and wagons pass under them. */
    void crown(int x, int z, int y) {
        if (!t.in(x, z)) return;
        short[] c = crowns.get(key(x >> 4, z >> 4));
        if (c == null) {
            crowns.put(key(x >> 4, z >> 4), c = new short[256]);
            Arrays.fill(c, OPEN);
        }
        c[(z & 15) << 4 | x & 15] = (short) y;
    }

    /** By chunk, for the columns of ways: the lowest block a bough may fill. */
    private final Long2ObjectOpenHashMap<short[]> crowns = new Long2ObjectOpenHashMap<>();
    private static final short OPEN = Short.MIN_VALUE;

    /** Who looks at the single blocks of a drawing. */
    interface Sight {
        void block(int x, int y, int z, BlockState s);
    }

    /** Shows every single block of the drawing, in no order. */
    void each(Sight to) {
        for (var e : blocks.long2ObjectEntrySet()) to.block(BlockPos.getX(e.getLongKey()), BlockPos.getY(e.getLongKey()), BlockPos.getZ(e.getLongKey()), e.getValue());
    }

    /** Where every lantern of the drawing hangs or stands. */
    void lanterns(List<int[]> to) {
        for (var e : blocks.long2ObjectEntrySet())
            if (e.getValue().getBlock() instanceof net.minecraft.world.level.block.LanternBlock) to.add(new int[]{BlockPos.getX(e.getLongKey()), BlockPos.getY(e.getLongKey()), BlockPos.getZ(e.getLongKey())});
    }

    void dropColumn(int x, int z) {
        columns.remove(BlockPos.asLong(x, 0, z));
    }

    Column columnAt(int x, int z) {
        return columns.get(BlockPos.asLong(x, 0, z));
    }

    public void set(int x, int y, int z, BlockState s) {
        if (!t.in(x, z)) return;
        s = Paving.laid(s);
        short wl = t.wy[t.i(x, z)];
        if (wl != Terrain.DRY && y < wl) {
            if (s.isAir()) return;
            if (s.hasProperty(BlockStateProperties.WATERLOGGED)) s = s.setValue(BlockStateProperties.WATERLOGGED, true);
        }
        put(BlockPos.asLong(x, y, z), s);
    }

    /** Sets a block as it is, in water or not. */
    void raw(int x, int y, int z, BlockState s) {
        if (t.in(x, z)) put(BlockPos.asLong(x, y, z), Paving.laid(s));
    }

    /**
     * The step of a large work that is being drawn (1, 2, 3...; 0 for everything else). Bridges and quays are written in
     * the order in which they are built, so that builders can later put them up in the same order.
     */
    int stage;
    private final Long2ByteOpenHashMap stages = new Long2ByteOpenHashMap();

    private void put(long k, BlockState s) {
        blocks.put(k, s);
        if (stage > 0) stages.put(k, (byte) stage);
        else if (!stages.isEmpty()) stages.remove(k);
    }

    /** Sets a block only where nothing has been put yet. */
    public void soft(int x, int y, int z, BlockState s) {
        if (blocks.get(BlockPos.asLong(x, y, z)) == null) set(x, y, z, s);
    }

    BlockState get(int x, int y, int z) {
        return blocks.get(BlockPos.asLong(x, y, z));
    }

    void remove(int x, int y, int z) {
        blocks.remove(BlockPos.asLong(x, y, z));
    }

    /** Solid pillar from {@code top} down to two blocks below the ground (or bed). */
    void pillar(int x, int z, int top, BlockState s) {
        if (!t.in(x, z)) return;
        for (int y = Math.min(top, t.g[t.i(x, z)] - 1) - 2; y <= top; y++) set(x, y, z, s);
    }

    /** Every tree of a village or a road comes through here. */
    void tree(Things.Planting p) {
        Things.tree(this, p);
    }

    /** Every tree of a village or a road in a world with living trees. */
    void tree(KeptTree k) {
        if (k != null) kept.add(k);
    }

    private final List<KeptTree> kept = new ArrayList<>();

    /** What stands in the way of the living trees' crowns, now that everything stands, and which of them grow side by side. */
    private void clearings() {
        Long2IntOpenHashMap top = new Long2IntOpenHashMap(columns.size() + 1024);
        top.defaultReturnValue(Integer.MIN_VALUE);
        for (long k : blocks.keySet()) {
            long c = BlockPos.asLong(BlockPos.getX(k), 0, BlockPos.getZ(k));
            int y = BlockPos.getY(k);
            if (y > top.get(c)) top.put(c, y);
        }
        final int R = KeptTree.R;
        for (KeptTree t : kept) {
            int fx = t.p.x(), fy = t.p.y(), fz = t.p.z();
            for (int dz = -R; dz <= R; dz++)
                for (int dx = -R; dx <= R; dx++) {
                    int y = top.get(BlockPos.asLong(fx + dx, 0, fz + dz)), i = KeptTree.i(dx, dz);
                    if (y == Integer.MIN_VALUE) continue;
                    int g = fy + t.ground[i];
                    if (y >= g - 1) t.soil[i] = y == g - 1 && KeptTree.earth(blocks.get(BlockPos.asLong(fx + dx, y, fz + dz)));
                    if (y < g) continue;
                    // a wall, a lamp or a stall: two blocks free over it, one beside it
                    t.raise(dx, dz, y - fy + 3);
                    for (int s = 0; s < 4; s++) t.raise(dx + (s == 0 ? 1 : s == 1 ? -1 : 0), dz + (s == 2 ? 1 : s == 3 ? -1 : 0), y - fy + 2);
                }
        }
        for (KeptTree t : kept) {
            List<KeptTree.Near> near = new ArrayList<>();
            for (KeptTree o : kept) {
                int dx = o.p.x() - t.p.x(), dz = o.p.z() - t.p.z();
                if (o == t || (dx | dz) == 0 || Math.abs(dx) > 2 * R || Math.abs(dz) > 2 * R) continue;
                if (Math.abs(dx) <= 8 && Math.abs(dz) <= 8 || KeptTrees.touch(t, o, Math.sqrt(dx * dx + dz * dz))) near.add(new KeptTree.Near(dx, o.p.y() - t.p.y(), dz, o));
            }
            t.near = near.toArray(new KeptTree.Near[0]);
        }
    }

    void sign(int x, int y, int z, BlockState s, String... lines) {
        if (!t.in(x, z)) return;
        set(x, y, z, s);
        signs.add(new Sign(x, y, z, s, lines));
    }

    boolean isEmpty() {
        return blocks.isEmpty() && columns.isEmpty() && kept.isEmpty();
    }

    // ------------------------------------------------------------------------------------------------- chunks

    /** The finished overlay, sorted into chunks. */
    static final class Baked {
        static final Baked NONE = new Baked();
        private static final class Part {
            Column[] columns = new Column[0];
            long[] pos = new long[0];
            BlockState[] states = new BlockState[0];
            Sign[] signs = new Sign[0];
            KeptTree[] trees = new KeptTree[0];
        }

        private final Long2ObjectOpenHashMap<Part> parts = new Long2ObjectOpenHashMap<>();
        int blockCount;
        /** The step of the work in which a block of a bridge or quay is set; 0 for all others. */
        Long2ByteOpenHashMap stages = new Long2ByteOpenHashMap();

        private Long2ObjectOpenHashMap<short[]> crowns = new Long2ObjectOpenHashMap<>();

        /** The lowest block a bough of a tree may fill over column (x, z), {@link Integer#MIN_VALUE} where no way runs. */
        int crownFloor(int x, int z) {
            short[] c = crowns.get(key(x >> 4, z >> 4));
            int y = c == null ? OPEN : c[(z & 15) << 4 | x & 15];
            return y == OPEN ? Integer.MIN_VALUE : y;
        }

        /** Whether a way runs through a box. */
        boolean ways(int minX, int minZ, int maxX, int maxZ) {
            if (crowns.isEmpty()) return false;
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++)
                for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                    short[] c = crowns.get(key(cx, cz));
                    if (c == null) continue;
                    for (int z = Math.max(minZ, cz << 4); z <= Math.min(maxZ, (cz << 4) + 15); z++)
                        for (int x = Math.max(minX, cx << 4); x <= Math.min(maxX, (cx << 4) + 15); x++) if (c[(z & 15) << 4 | x & 15] != OPEN) return true;
                }
            return false;
        }

        /** Copies the blocks of chunk (chunkX, chunkZ) into the world. */
        void draw(BlockSink sink, int chunkX, int chunkZ) {
            for (int d = 0; d < 4; d++) {   // a way close to the edge of the next chunk
                Part q = parts.get(key(chunkX + SIDE[d], chunkZ + SIDE[d + 1]));
                if (q != null) for (Column c : q.columns) if (sink.writable(c.x - SIDE[d], c.z - SIDE[d + 1])) bank(sink, c, -SIDE[d], -SIDE[d + 1]);
            }
            Part p = parts.get(key(chunkX, chunkZ));
            if (p == null) return;
            for (Column c : p.columns) grade(sink, c);
            for (Column c : p.columns) for (int d = 0; d < 4; d++) bank(sink, c, SIDE[d], SIDE[d + 1]);
            for (int i = 0; i < p.pos.length; i++) {
                long k = p.pos[i];
                int x = BlockPos.getX(k), y = BlockPos.getY(k), z = BlockPos.getZ(k);
                BlockState s = p.states[i];
                if (s.isAir() && !sink.get(x, y, z).getFluidState().isEmpty()) continue;
                if ((s.getBlock() instanceof LeavesBlock || s.getBlock() instanceof VineBlock) && !sink.get(x, y, z).canBeReplaced()) continue;   // crowns leave roofs whole
                sink.set(x, y, z, s);
            }
            for (Sign s : p.signs) sink.sign(s.x, s.y, s.z, s.state, s.lines);
            for (KeptTree t : p.trees) sink.plant(t);
        }

        /** Whether a tree of this overlay stands so close that its crown and that of {@code k} meet; k stands {@code shift} blocks further west in this frame. */
        boolean meets(KeptTree k, int shift) {
            int x = k.p.x() + shift, z = k.p.z(), r = 2 * KeptTree.R;
            for (int cz = z - r >> 4; cz <= z + r >> 4; cz++)
                for (int cx = x - r >> 4; cx <= x + r >> 4; cx++) {
                    Part q = parts.get(key(cx, cz));
                    if (q == null) continue;
                    for (KeptTree t : q.trees) if (KeptTrees.touch(k, t, Math.hypot(t.p.x() - x, t.p.z() - z))) return true;
                }
            return false;
        }

        /** Whether a tree of this overlay stands so close to column (x, z) that a crown reaching {@code r} blocks from there would meet its own. */
        boolean meets(int x, int z, float r) {
            int far = KeptTree.R + (int) Math.ceil(r) + 1;
            for (int cz = z - far >> 4; cz <= z + far >> 4; cz++)
                for (int cx = x - far >> 4; cx <= x + far >> 4; cx++) {
                    Part q = parts.get(key(cx, cz));
                    if (q == null) continue;
                    for (KeptTree t : q.trees) if (Math.hypot(t.p.x() - x, t.p.z() - z) < r + KeptTrees.choose(t).radius() + 1) return true;
                }
            return false;
        }

        boolean touches(int chunkX, int chunkZ) {
            return parts.containsKey(key(chunkX, chunkZ));
        }

        private static final int[] SIDE = {1, 0, -1, 0, 1};

        /** Where a way lies lower than the pool of a bog beside it, the pool ends one block earlier, on its own bed; else it would run onto the way. */
        private static void bank(BlockSink sink, Column c, int dx, int dz) {
            int x = c.x + dx, z = c.z + dz;
            if (c.clear < 0 || !c.dry || !sink.writable(x, z)) return;
            int water = sink.waterSurface(x, z);
            if (water <= c.level || water != sink.surface(x, z) + 1 || !sink.get(x, water - 1, z).is(Blocks.WATER)) return;
            sink.set(x, water - 1, z, sink.get(x, water - 2, z));
        }

        private static void grade(BlockSink sink, Column c) {
            if (!sink.writable(c.x, c.z)) return;
            int s = sink.surface(c.x, c.z);
            int water = sink.waterSurface(c.x, c.z);
            // rivers, lakes and the sea are known when a way is planned; the pool of a bog, a block deep, is not, and the way goes over it
            if (water != Integer.MIN_VALUE && (!c.dry || water != s + 1 || Math.abs(c.level - water) > 1)) return;
            BlockState natural = c.top != null ? c.top : sink.get(c.x, s - 1, c.z);
            for (int y = Math.min(s - 1, c.level - 2); y < c.level - 1; y++) if (y >= s - 1) sink.set(c.x, y, c.z, c.fill);
            sink.set(c.x, c.level - 1, c.z, natural);
            // under a front: the ground there went when the house was built, what is left above the paving is the house's own
            if (c.clear < 0) return;
            int top = Math.max(s + 1, c.level + c.clear), crown = KeptTree.living() ? c.level + (c.clear > 2 ? 4 : 2) : Integer.MAX_VALUE;
            for (int y = c.level; y <= top; y++) {
                BlockState b = sink.get(c.x, y, c.z);
                // boughs of a tree in the chunk beside this one, made before it, hang over the way as they would if made after it
                if (!b.isAir() && !(y >= crown && (b.getBlock() instanceof LeavesBlock || b.getBlock() instanceof LivingWoodBlock))) sink.set(c.x, y, c.z, AIR);
            }
        }
    }

    static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xffffffffL);
    }

    Baked bake() {
        Baked b = new Baked();
        if (isEmpty()) return b;
        stages.trim();
        b.stages = stages;
        b.crowns = crowns;
        Long2ObjectOpenHashMap<LongArrayList> by = new Long2ObjectOpenHashMap<>();
        for (long k : blocks.keySet())
            by.computeIfAbsent(key(BlockPos.getX(k) >> 4, BlockPos.getZ(k) >> 4), q -> new LongArrayList()).add(k);
        for (var e : by.long2ObjectEntrySet()) {
            // bottom up, so that what stands on a block is set after it
            Long[] ks = e.getValue().toArray(new Long[0]);
            Arrays.sort(ks, (p, q) -> {
                int c = Integer.compare(BlockPos.getY(p), BlockPos.getY(q));
                return c != 0 ? c : Long.compare(p, q);
            });
            Baked.Part p = b.parts.computeIfAbsent(e.getLongKey(), q -> new Baked.Part());
            p.pos = new long[ks.length];
            p.states = new BlockState[ks.length];
            for (int i = 0; i < ks.length; i++) {
                p.pos[i] = ks[i];
                p.states[i] = blocks.get((long) ks[i]);
            }
            b.blockCount += ks.length;
        }
        Long2ObjectOpenHashMap<List<Column>> cs = new Long2ObjectOpenHashMap<>();
        // a trodden path does not last under a post, a wall or a barrel
        for (var e : columns.entrySet()) {
            Column c = e.getValue();
            if (c.top == null || !c.top.is(Blocks.DIRT_PATH)) continue;
            BlockState on = blocks.get(BlockPos.asLong(c.x, c.level, c.z));
            if (on != null && on.isSolid()) e.setValue(new Column(c.x, c.z, c.level, Blocks.COARSE_DIRT.defaultBlockState(), c.fill, c.clear, c.dry));
        }
        for (Column c : columns.values()) cs.computeIfAbsent(key(c.x >> 4, c.z >> 4), q -> new ArrayList<>()).add(c);
        for (var e : cs.long2ObjectEntrySet())
            b.parts.computeIfAbsent(e.getLongKey(), q -> new Baked.Part()).columns = e.getValue().toArray(new Column[0]);
        Long2ObjectOpenHashMap<List<Sign>> ss = new Long2ObjectOpenHashMap<>();
        for (Sign s : signs) ss.computeIfAbsent(key(s.x >> 4, s.z >> 4), q -> new ArrayList<>()).add(s);
        for (var e : ss.long2ObjectEntrySet())
            b.parts.computeIfAbsent(e.getLongKey(), q -> new Baked.Part()).signs = e.getValue().toArray(new Sign[0]);
        if (!kept.isEmpty()) clearings();
        Long2ObjectOpenHashMap<List<KeptTree>> ts = new Long2ObjectOpenHashMap<>();
        for (KeptTree t : kept) ts.computeIfAbsent(key(t.p.x() >> 4, t.p.z() >> 4), q -> new ArrayList<>()).add(t);
        for (var e : ts.long2ObjectEntrySet())
            b.parts.computeIfAbsent(e.getLongKey(), q -> new Baked.Part()).trees = e.getValue().toArray(new KeptTree[0]);
        return b;
    }
}
