package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Mobs plan their way over cubes. Before a step up the game asks whether there is room for a jump: on a slope the surface leans
 * out over the lower block there, and the way would be given up though the mob can walk it.
 */
@Mixin(WalkNodeEvaluator.class)
public abstract class WalkNodeEvaluatorSmoothMixin extends NodeEvaluator {
    @WrapMethod(method = "hasCollisions")
    private boolean terrainDiffusion$overCubes(AABB box, Operation<Boolean> original) {
        SurfaceStore store = mob == null ? null : SmoothWalk.of(mob.level(), mob);
        if (store == null) {
            return original.call(box);
        }
        store.planning(true);
        try {
            return original.call(box);
        } finally {
            store.planning(false);
        }
    }
}
