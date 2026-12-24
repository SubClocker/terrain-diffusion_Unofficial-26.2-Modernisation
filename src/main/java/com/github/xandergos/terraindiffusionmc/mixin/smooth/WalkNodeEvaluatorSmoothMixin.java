package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Ways are planned from block to block, as over cubes; the smooth ground only matters for where one stands and walks. */
@Mixin(WalkNodeEvaluator.class)
public abstract class WalkNodeEvaluatorSmoothMixin extends NodeEvaluator {
    /**
     * The room for a step up is asked for over the top of the block: seen on the smooth ground, the slope that leads
     * up there would be in the way.
     */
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

    /**
     * Where the ground lies lower than its blocks, as at every shore, the feet are within the block one stands on. With the
     * water beside it one is in water there, and the way would start inside the ground: it starts on that block.
     */
    @ModifyExpressionValue(method = "getStart", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Mob;isInWater()Z"))
    private boolean terrainDiffusion$besideWater(boolean inWater) {
        return inWater && !(mob.onGround() && terrainDiffusion$within(mob, mob.getBlockY()));
    }

    @ModifyExpressionValue(method = "getStart", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;floor(D)I"))
    private int terrainDiffusion$onBlock(int y) {
        return terrainDiffusion$within(mob, y) ? y + 1 : y;
    }

    @Unique
    private static boolean terrainDiffusion$within(Mob mob, int y) {
        SurfaceStore store = SmoothWalk.of(mob.level(), mob);
        BlockPos pos = BlockPos.containing(mob.getX(), y, mob.getZ());
        return store != null && SmoothWalk.shaped(store, mob.level().getBlockState(pos), pos);
    }
}
