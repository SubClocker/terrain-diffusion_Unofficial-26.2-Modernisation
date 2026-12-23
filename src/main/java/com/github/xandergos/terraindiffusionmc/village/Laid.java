package com.github.xandergos.terraindiffusionmc.village;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What people laid in the chunk that is being decorated: for every column the highest block of a street, wall, lane, stack or
 * house that is no soil. A chunk gets all its decorations in one go on one thread, the settlement first, so the later ones ask
 * here what lies under their plants and pebbles. It knows the columns of its own chunk only, and nobody may ask it about others:
 * what reaches over a chunk's border is decided by the plans ({@link SettlementVeto#vetoed}).
 */
final class Laid {
    private static final ThreadLocal<Laid> HERE = ThreadLocal.withInitial(Laid::new);
    private static final int NONE = Integer.MIN_VALUE;

    private final int[] top = new int[256];
    private int chunkX, chunkZ;
    private boolean any;

    /** An empty note for a chunk, in place of the one before. */
    static Laid begin(int chunkX, int chunkZ) {
        Laid l = HERE.get();
        if (l.any) java.util.Arrays.fill(l.top, NONE);
        l.any = false;
        l.chunkX = chunkX;
        l.chunkZ = chunkZ;
        return l;
    }

    private Laid() {
        java.util.Arrays.fill(top, NONE);
    }

    void set(int x, int y, int z, BlockState s) {
        int i = (z & 15) << 4 | x & 15;
        if (y < top[i] || !built(s)) {
            if (y == top[i]) top[i] = NONE;   // taken away again
            return;
        }
        top[i] = y;
        any = true;
    }

    private static boolean built(BlockState s) {
        return !s.isAir() && s.getFluidState().isEmpty() && s.blocksMotion() && !(s.getBlock() instanceof LeavesBlock)
                && !s.is(BlockTags.SUBSTRATE_OVERWORLD) && !s.is(Blocks.PODZOL) && !s.is(BlockTags.SAND) && !s.is(Blocks.CLAY);
    }

    /** Whether the block at (x, y, z), a column of the chunk that is being decorated on this thread, was laid by people. */
    static boolean at(int x, int y, int z) {
        Laid l = HERE.get();
        return l.any && x >> 4 == l.chunkX && z >> 4 == l.chunkZ && l.top[(z & 15) << 4 | x & 15] == y;
    }
}
