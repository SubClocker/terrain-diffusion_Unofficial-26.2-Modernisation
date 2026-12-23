package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.smooth.SmoothOutline;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The round shadow under a mob or an item lies on the smooth ground. */
@Mixin(EntityRenderer.class)
public abstract class SmoothShadowMixin {
    @WrapOperation(method = "extractShadowPiece", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;getShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape terrainDiffusion$moved(BlockState state, BlockGetter chunk, BlockPos pos, Operation<VoxelShape> original,
                                              @Local(argsOnly = true) Level level) {
        return SmoothOutline.shadow(level, state, pos, original.call(state, chunk, pos));
    }
}
