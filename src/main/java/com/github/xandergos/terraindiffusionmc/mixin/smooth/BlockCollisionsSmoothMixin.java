package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothShape;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.BiFunction;

/** Ground that is no longer a cube is left out of the blocks to bump into, and its surface is handed over in its place. */
@Mixin(BlockCollisions.class)
public abstract class BlockCollisionsSmoothMixin<T> {
    @Shadow
    @Final
    private AABB box;
    @Shadow
    @Final
    private BlockPos.MutableBlockPos pos;
    @Shadow
    @Final
    private boolean onlySuffocatingBlocks;
    @Shadow
    @Final
    private BiFunction<BlockPos.MutableBlockPos, VoxelShape, T> resultProvider;

    /** Null where all ground in reach is cubes: then this is the game's own search. */
    @Unique
    private @Nullable SurfaceStore terrainDiffusion$store;
    @Unique
    private @Nullable SmoothShape terrainDiffusion$ground;

    @Inject(method = "<init>(Lnet/minecraft/world/level/CollisionGetter;Lnet/minecraft/world/phys/shapes/CollisionContext;Lnet/minecraft/world/phys/AABB;ZLjava/util/function/BiFunction;)V",
            at = @At("TAIL"))
    private void terrainDiffusion$find(CollisionGetter level, CollisionContext context, AABB box, boolean suffocating,
                                       BiFunction<BlockPos.MutableBlockPos, VoxelShape, T> result, CallbackInfo ci) {
        Entity who = SmoothWalk.who(context);
        SurfaceStore store = SmoothWalk.of(level, who);
        SmoothShape ground = store == null ? null : SmoothWalk.shape(store, who, box);
        if (ground != null) {
            terrainDiffusion$store = store;
            terrainDiffusion$ground = suffocating || ground.ground().faces() == 0 ? null : ground;
        }
    }

    @Inject(method = "computeNext", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$surface(CallbackInfoReturnable<T> cir) {
        SmoothShape ground = terrainDiffusion$ground;
        if (ground != null) {
            terrainDiffusion$ground = null;
            if (box.getYsize() < 1.0e-3) {
                // asked for the block that carries someone
                SmoothWalk.under(ground, box, pos);
            }
            cir.setReturnValue(resultProvider.apply(pos, ground));
        }
    }

    @WrapOperation(method = "computeNext", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/CollisionContext;getCollisionShape(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/CollisionGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape terrainDiffusion$noCube(CollisionContext context, BlockState state, CollisionGetter level, BlockPos at,
                                               Operation<VoxelShape> original) {
        SurfaceStore store = terrainDiffusion$store;
        if (store != null && SmoothWalk.gone(store, state, at)
                && !(onlySuffocatingBlocks && store.open(at.getX(), at.getY(), at.getZ()) == 0)) {
            return Shapes.empty();
        }
        return original.call(context, state, level, at);
    }
}
