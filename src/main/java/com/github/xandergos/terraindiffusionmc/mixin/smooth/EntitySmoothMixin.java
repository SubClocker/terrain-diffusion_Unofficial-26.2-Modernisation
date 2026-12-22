package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothShape;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Walking on the smooth ground: up a slope without jumping, down it without leaving it. */
@Mixin(Entity.class)
public abstract class EntitySmoothMixin {
    @Shadow
    public Optional<BlockPos> mainSupportingBlockPos;

    @Shadow
    public abstract Level level();

    @WrapMethod(method = "collide")
    private Vec3 terrainDiffusion$settle(Vec3 movement, Operation<Vec3> original) {
        SurfaceStore store = SmoothWalk.of(level(), (Entity) (Object) this);
        if (store == null) {
            return original.call(movement);
        }
        store.forgetSunk();
        return SmoothWalk.settle(store, (Entity) (Object) this, movement, original.call(movement));
    }

    /** The game tries the edges of the shapes it bumped into; the surface has none, but it knows how high to step. */
    @WrapOperation(method = "collide", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;collectCandidateStepUpHeights(Lnet/minecraft/world/phys/AABB;Ljava/util/List;FF)[F"))
    private float[] terrainDiffusion$slope(AABB box, List<VoxelShape> colliders, float most, float skip, Operation<float[]> original,
                                           @Local(argsOnly = true) Vec3 movement) {
        for (VoxelShape shape : colliders) {
            if (shape instanceof SmoothShape ground) {
                List<VoxelShape> rest = new ArrayList<>(colliders);
                rest.remove(shape);
                float[] steps = original.call(box, rest, most, skip);
                double up = ground.ground().rise(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, movement.x, movement.z, most);
                if (up > 0) {
                    steps = Arrays.copyOf(steps, steps.length + 1);
                    steps[steps.length - 1] = (float) up;
                    Arrays.sort(steps);
                }
                return steps;
            }
        }
        return original.call(box, colliders, most, skip);
    }

    /** The game takes the block a little below the feet: the surface may be up to half a block from its own. */
    @Inject(method = "getOnPos(F)Lnet/minecraft/core/BlockPos;", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$on(float offset, CallbackInfoReturnable<BlockPos> cir) {
        if (mainSupportingBlockPos.isEmpty()) {
            return;
        }
        SurfaceStore store = SmoothWalk.of(level(), (Entity) (Object) this);
        BlockPos on = mainSupportingBlockPos.get();
        if (store != null && SmoothWalk.shaped(store, level().getBlockState(on), on)) {
            cir.setReturnValue(on);
        }
    }

    @ModifyReturnValue(method = "isInWall", at = @At("RETURN"))
    private boolean terrainDiffusion$inWall(boolean in) {
        Entity self = (Entity) (Object) this;
        SurfaceStore store = in ? SmoothWalk.of(level(), self) : null;
        if (store == null) {
            return in;
        }
        double width = self.getBbWidth() * 0.8;
        return SmoothWalk.buried(store, self, AABB.ofSize(self.getEyePosition(), width, 1.0e-6, width));
    }
}
