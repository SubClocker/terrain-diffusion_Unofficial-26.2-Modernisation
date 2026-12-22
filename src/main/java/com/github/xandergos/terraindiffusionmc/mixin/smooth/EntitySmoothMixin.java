package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothShape;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalker;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceCollider;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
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
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Walking on the smooth ground: up a slope without jumping, down it without leaving it. */
@Mixin(Entity.class)
public abstract class EntitySmoothMixin implements SmoothWalker {
    @Unique
    private @Nullable SurfaceCollider terrainDiffusion$ground;

    @Override
    public @Nullable SurfaceCollider terrainDiffusion$ground() {
        return terrainDiffusion$ground;
    }

    @Override
    public void terrainDiffusion$ground(@Nullable SurfaceCollider ground) {
        terrainDiffusion$ground = ground;
    }

    @Shadow
    public Optional<BlockPos> mainSupportingBlockPos;

    @Shadow
    public abstract Level level();

    @Shadow
    public abstract float maxUpStep();

    @WrapMethod(method = "collide")
    private Vec3 terrainDiffusion$settle(Vec3 movement, Operation<Vec3> original) {
        SurfaceStore store = SmoothWalk.of(level(), (Entity) (Object) this);
        if (store == null) {
            return original.call(movement);
        }
        store.forgetSunk();
        return SmoothWalk.settle(store, (Entity) (Object) this, movement, original.call(movement));
    }

    /** Where there is nothing but the surface, it answers at once: the search for blocks is most of the cost of a move. */
    @WrapOperation(method = "collide", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 terrainDiffusion$move(Entity self, Vec3 movement, AABB box, Level level, List<VoxelShape> others, Operation<Vec3> original) {
        SurfaceStore store = others.isEmpty() ? SmoothWalk.of(level, self) : null;
        SurfaceCollider ground = SmoothWalk.alone(store, self, box.expandTowards(movement));
        return ground == null ? original.call(self, movement, box, level, others) : SmoothWalk.move(store, ground, movement, box);
    }

    @WrapOperation(method = "collide", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;collectCollidersIgnoringWorldBorder(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/Level;Ljava/util/List;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
    private List<VoxelShape> terrainDiffusion$step(Entity self, Level level, List<VoxelShape> others, AABB box, Operation<List<VoxelShape>> original) {
        SurfaceStore store = others.isEmpty() ? SmoothWalk.of(level, self) : null;
        SurfaceCollider ground = SmoothWalk.alone(store, self, box);
        return ground == null ? original.call(self, level, others, box) : List.of(new SmoothShape(ground, store, box));
    }

    @WrapOperation(method = "checkSupportingBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;findSupportingBlock(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/Optional;"))
    private Optional<BlockPos> terrainDiffusion$carrier(Level level, Entity self, AABB box, Operation<Optional<BlockPos>> original) {
        SurfaceStore store = SmoothWalk.of(level, self);
        SurfaceCollider ground = SmoothWalk.alone(store, self, box);
        if (ground == null) {
            return original.call(level, self, box);
        }
        return ground.faces() == 0 ? Optional.empty() : Optional.of(ground.carrier((box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2));
    }

    @ModifyExpressionValue(method = "collide", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;maxUpStep()F"))
    private float terrainDiffusion$high(float step) {
        return step >= 0.5f && step < SurfaceCollider.STEP && SmoothWalk.of(level(), (Entity) (Object) this) != null ? SurfaceCollider.STEP : step;
    }

    /** The game tries the edges of the shapes it bumped into; the surface has none, but it knows how high to step. */
    @WrapOperation(method = "collide", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;collectCandidateStepUpHeights(Lnet/minecraft/world/phys/AABB;Ljava/util/List;FF)[F"))
    private float[] terrainDiffusion$slope(AABB box, List<VoxelShape> colliders, float most, float skip, Operation<float[]> original,
                                           @Local(argsOnly = true) Vec3 movement) {
        // onto blocks as high as ever
        float own = Math.min(most, maxUpStep());
        for (VoxelShape shape : colliders) {
            if (shape instanceof SmoothShape ground) {
                List<VoxelShape> rest = new ArrayList<>(colliders);
                rest.remove(shape);
                float[] steps = original.call(box, rest, own, skip);
                double up = ground.rise(box, movement.x, movement.z, most);
                if (up > 0) {
                    steps = Arrays.copyOf(steps, steps.length + 1);
                    steps[steps.length - 1] = (float) up;
                    Arrays.sort(steps);
                }
                return steps;
            }
        }
        return original.call(box, colliders, own, skip);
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
