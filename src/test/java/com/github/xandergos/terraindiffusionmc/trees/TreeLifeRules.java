package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.village.ClearAir;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

/** Rules of growing trees for checks that lie elsewhere. */
public final class TreeLifeRules {
    private TreeLifeRules() {
    }

    /** {@link TreeLife#free}. */
    public static boolean free(BlockGetter level, BlockPos p, ClearAir.Near near) {
        return TreeLife.free(level, p, near);
    }
}
