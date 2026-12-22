package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.JumpControl;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Mobs plan their way over cubes. On a slope the next step up needs no jump, and feet in a cube that is none do not either. */
@Mixin(MoveControl.class)
public abstract class MoveControlSmoothMixin {
    @Shadow
    @Final
    protected Mob mob;
    @Shadow
    protected double wantedX;
    @Shadow
    protected double wantedY;
    @Shadow
    protected double wantedZ;

    @Shadow
    public abstract boolean hasWanted();

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape terrainDiffusion$noCube(BlockState state, BlockGetter level, BlockPos pos, Operation<VoxelShape> original) {
        SurfaceStore store = state.isAir() ? null : SmoothWalk.of(level, mob);
        return store != null && SmoothWalk.shaped(store, state, pos) ? Shapes.empty() : original.call(state, level, pos);
    }

    /** Held up by ground too steep to walk, on the way up: a jump, as the game's own mobs do at every step. */
    @Inject(method = "tick", at = @At("HEAD"))
    private void terrainDiffusion$held(CallbackInfo ci) {
        if (hasWanted() && mob.horizontalCollision && mob.onGround() && wantedY > mob.getY() + 0.1
                && SmoothWalk.of(mob.level(), mob) != null) {
            mob.getJumpControl().jump();
        }
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/control/JumpControl;jump()V"))
    private void terrainDiffusion$walk(JumpControl control, Operation<Void> original) {
        SurfaceStore store = SmoothWalk.of(mob.level(), mob);
        if (store == null || !SmoothWalk.slope(store, mob, wantedX, wantedZ)) {
            original.call(control);
        }
    }
}
