package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Arrows stick in the smooth ground, not in the air where a cube was. */
@Mixin(AbstractArrow.class)
public abstract class AbstractArrowSmoothMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape terrainDiffusion$noCube(BlockState state, BlockGetter level, BlockPos pos, Operation<VoxelShape> original) {
        Entity self = (Entity) (Object) this;
        SurfaceStore store = SmoothWalk.of(level, self);
        return store != null && SmoothWalk.shaped(store, state, pos) && !SmoothWalk.under(level, self.getX(), self.getY(), self.getZ())
                ? Shapes.empty() : original.call(state, level, pos);
    }

    @WrapOperation(method = "shouldFall", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/phys/AABB;)Z"))
    private boolean terrainDiffusion$held(Level level, AABB box, Operation<Boolean> original) {
        Entity self = (Entity) (Object) this;
        return SmoothWalk.of(level, self) != null ? level.noCollision(self, box) : original.call(level, box);
    }
}
