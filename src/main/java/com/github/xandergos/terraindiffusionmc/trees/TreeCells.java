package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.PalmTrunkBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.TrunkBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Walks the wood of living trees in a world: from a cell down to the foot, or up to everything it carries. */
public final class TreeCells {
    /** No tree is bigger; a guard against wood put together by commands. */
    static final int MAX_CELLS = 9000;

    private TreeCells() {
    }

    public static boolean isWood(BlockState s) {
        return s.getBlock() instanceof LivingWoodBlock;
    }

    /** The step from a cell of branch or palm stem to the cell it grew from; -1 for anything else. */
    static int step(BlockGetter level, BlockPos p, BlockState s) {
        if (!(s.getBlock() instanceof LivingWoodBlock b)) return -1;
        if (!(b instanceof PalmTrunkBlock)) return b.from(s);
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        return Wood.dir(Wood.joined((x, y, z) -> LivingWoodBlock.packed(level.getBlockState(q.set(x, y, z))), p.getX(), p.getY(), p.getZ(),
                LivingWoodBlock.packed(s)));
    }

    /** The state of a cell in another wood; the stems of palms, which do not store their way down, become branches. */
    static BlockState inWood(BlockGetter level, BlockPos p, BlockState s, LivingWood w) {
        LivingWoodBlock b = (LivingWoodBlock) s.getBlock();
        if (b instanceof PalmTrunkBlock && w.palm() == null) return LivingBlocks.state(w, Wood.branch(step(level, p, s), b.radius(s, level, p), 0), b.wet(s));
        return b.withWood(s, w);
    }

    /** The foot of the tree the wood at pos belongs to: the cell whose parent is no wood; the core, for a thick trunk. */
    public static BlockPos foot(BlockGetter level, BlockPos pos) {
        BlockPos.MutableBlockPos p = pos.mutable();
        for (int i = 0; i < 400; i++) {
            BlockState s = level.getBlockState(p);
            int d = step(level, p, s);
            if (d >= 0) {
                BlockPos q = p.offset(Dirs.DX[d], Dirs.DY[d], Dirs.DZ[d]);
                if (!isWood(level.getBlockState(q))) return p.immutable();
                p.set(q);
            } else if (s.getBlock() instanceof TrunkBlock) {
                BlockPos c = TrunkBlock.core(s, p);
                BlockPos below = coreNear(level, c.below());
                if (below == null) return c;
                p.set(below);
            } else {
                return p.immutable();
            }
        }
        return p.immutable();
    }

    /** The foot of the tree a cell of wood belonged to that has just gone. */
    static BlockPos footOf(BlockGetter level, BlockPos pos, BlockState was) {
        int d = step(level, pos, was);
        if (d >= 0) {
            BlockPos q = pos.offset(Dirs.DX[d], Dirs.DY[d], Dirs.DZ[d]);
            return isWood(level.getBlockState(q)) ? foot(level, q) : pos;
        }
        if (was.getBlock() instanceof TrunkBlock) {
            BlockPos c = TrunkBlock.core(was, pos), below = coreNear(level, c.below());
            return below == null ? c : foot(level, below);
        }
        return pos;
    }

    /** The trunk core in the layer of pos that carries on straight, or one step aside for leaning trunks; null: none. */
    static BlockPos coreNear(BlockGetter level, BlockPos pos) {
        if (TrunkBlock.coreRadius(level.getBlockState(pos)) > 0) return pos;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                BlockPos q = pos.offset(dx, 0, dz);
                int r = TrunkBlock.coreRadius(level.getBlockState(q));
                if (r > 0 && r <= Wood.MAX_LEANING) return q;
            }
        }
        return null;
    }

    /**
     * Gathers the wood that grew from the cell at {@code pos}, whose state {@code was} may have been taken away
     * already. The other cells of a cut trunk layer are put into {@code cut}, everything above into {@code up}.
     */
    static void above(BlockGetter level, BlockPos pos, BlockState was, Long2ObjectLinkedOpenHashMap<BlockState> cut,
                      Long2ObjectLinkedOpenHashMap<BlockState> up) {
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        if (was.getBlock() instanceof TrunkBlock) {
            BlockPos core = TrunkBlock.core(was, pos);
            layer(level, core, cut);
            cut.putIfAbsent(pos.asLong(), was);
            for (long c : cut.keySet()) branches(level, BlockPos.of(c), cut, up, queue);
            trunkAbove(level, core, cut, up, queue);
        } else {
            branches(level, pos, cut, up, queue);
        }
        while (!queue.isEmpty() && up.size() < MAX_CELLS) {
            BlockPos p = BlockPos.of(queue.dequeueLong());
            BlockState s = up.get(p.asLong());
            branches(level, p, cut, up, queue);
            if (TrunkBlock.coreRadius(s) > 0) trunkAbove(level, p, cut, up, queue);
        }
    }

    /** All cells of the trunk layer round a core. */
    static void layer(BlockGetter level, BlockPos core, Long2ObjectLinkedOpenHashMap<BlockState> out) {
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                BlockPos p = core.offset(dx, 0, dz);
                BlockState s = level.getBlockState(p);
                if (s.getBlock() instanceof TrunkBlock && TrunkBlock.core(s, p).equals(core)) out.put(p.asLong(), s);
            }
        }
    }

    private static void branches(BlockGetter level, BlockPos p, Long2ObjectLinkedOpenHashMap<BlockState> cut,
                                 Long2ObjectLinkedOpenHashMap<BlockState> up, LongArrayFIFOQueue queue) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int d = 0; d < Dirs.COUNT; d++) {
            q.set(p.getX() + Dirs.DX[d], p.getY() + Dirs.DY[d], p.getZ() + Dirs.DZ[d]);
            BlockState s = level.getBlockState(q);
            if (!isWood(s) || step(level, q, s) != Dirs.opposite(d)) continue;
            long k = q.asLong();
            if (cut.containsKey(k) || up.containsKey(k)) continue;
            up.put(k, s);
            queue.enqueue(k);
        }
    }

    private static void trunkAbove(BlockGetter level, BlockPos core, Long2ObjectLinkedOpenHashMap<BlockState> cut,
                                   Long2ObjectLinkedOpenHashMap<BlockState> up, LongArrayFIFOQueue queue) {
        BlockPos next = coreNear(level, core.above());
        if (next == null || up.containsKey(next.asLong())) return;
        if (!next.equals(core.above())) {
            // a leaning trunk; unless that core stands on one of its own
            BlockPos own = next.below();
            if (!own.equals(core) && TrunkBlock.coreRadius(level.getBlockState(own)) > 0 && !cut.containsKey(own.asLong())
                    && !up.containsKey(own.asLong())) return;
        }
        Long2ObjectLinkedOpenHashMap<BlockState> l = new Long2ObjectLinkedOpenHashMap<>();
        layer(level, next, l);
        for (long c : l.keySet()) {
            if (up.putIfAbsent(c, l.get(c)) == null) queue.enqueue(c);
        }
    }

    /**
     * The leaves that hang on the wood given and on no other: those whose own count of steps to the nearest wood is
     * no smaller than the steps from this wood.
     */
    static void leaves(BlockGetter level, Iterable<Long> wood, Long2ObjectLinkedOpenHashMap<BlockState> out) {
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        for (long w : wood) queue.enqueue(w);
        int inLayer = queue.size(), steps = 1;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        while (!queue.isEmpty() && steps < LeavesBlock.DECAY_DISTANCE && out.size() < MAX_CELLS) {
            int next = 0;
            for (; inLayer > 0; inLayer--) {
                BlockPos p = BlockPos.of(queue.dequeueLong());
                for (Direction d : Direction.values()) {
                    q.setWithOffset(p, d);
                    long k = q.asLong();
                    if (out.containsKey(k)) continue;
                    BlockState s = level.getBlockState(q);
                    if (!(s.getBlock() instanceof LeavesBlock) || s.getValue(LeavesBlock.PERSISTENT)
                            || s.getValue(LeavesBlock.DISTANCE) < steps) continue;
                    out.put(k, s);
                    queue.enqueue(k);
                    next++;
                }
            }
            inLayer = next;
            steps++;
        }
    }

    /**
     * Lets the leaves beside cells that have been cleared count anew how far they are from wood: the game then lets those
     * fall that hung on nothing else. (Trees are written without the game's updates of neighbours.)
     */
    static void recount(net.minecraft.server.level.ServerLevel level, Iterable<Long> cleared) {
        for (long k : cleared) recount(level, k);
    }

    static void recount(net.minecraft.server.level.ServerLevel level, long cleared) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (Direction d : Direction.values()) {
            q.set(cleared).move(d);
            BlockState s = level.getBlockState(q);
            if (s.getBlock() instanceof LeavesBlock && !s.getValue(LeavesBlock.PERSISTENT)) level.scheduleTick(q.immutable(), s.getBlock(), 1);
        }
    }

    /** Moves the roots (what ran out from a foot over the ground) from {@code up} to {@code roots}. */
    static void roots(BlockPos foot, Long2ObjectLinkedOpenHashMap<BlockState> cut, Long2ObjectLinkedOpenHashMap<BlockState> up,
                      Long2ObjectLinkedOpenHashMap<BlockState> roots) {
        // parents come before their children in the order of the search
        var it = up.long2ObjectEntrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            BlockPos p = BlockPos.of(e.getLongKey());
            int d = e.getValue().getBlock() instanceof LivingWoodBlock b ? b.from(e.getValue()) : -1;   // palms have no such roots
            if (d < 0 || p.getY() > foot.getY() + 1 || Dirs.DY[d] == -1 && p.getY() > foot.getY() || (Dirs.DX[d] | Dirs.DZ[d]) == 0) continue;
            long parent = BlockPos.asLong(p.getX() + Dirs.DX[d], p.getY() + Dirs.DY[d], p.getZ() + Dirs.DZ[d]);
            if (!roots.containsKey(parent) && !(cut.containsKey(parent) && BlockPos.getY(parent) == foot.getY())) continue;
            roots.put(e.getLongKey(), e.getValue());
            it.remove();
        }
    }

    /** Volume of the wood of one cell in blocks (a full log is 1; a round one a block thick 0.79). */
    static float volume(BlockState s) {
        if (s.getBlock() instanceof CrownBlock || !(s.getBlock() instanceof LivingWoodBlock b)) return 0f;
        int d = b.from(s);
        if (d >= 0) {
            int r = ((LivingWoodBlock) s.getBlock()).radius(s, null, null);
            float len = (float) Math.sqrt(Dirs.DX[d] * Dirs.DX[d] + Dirs.DY[d] * Dirs.DY[d] + Dirs.DZ[d] * Dirs.DZ[d]);
            return (float) Math.PI * r * r * len / 256f;
        }
        int r = TrunkBlock.coreRadius(s);
        return (float) Math.PI * r * r / 256f;
    }
}
