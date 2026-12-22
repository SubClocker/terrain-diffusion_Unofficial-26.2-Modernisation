package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.smooth.SmoothOutline;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** The cracks of a block being broken lie on the smooth ground. */
@Mixin(LevelRenderer.class)
public abstract class SmoothCrackMixin {
    @WrapOperation(method = "submitBlockDestroyAnimation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/dispatch/BlockStateModel;collectParts(Lnet/minecraft/util/RandomSource;Ljava/util/List;)V"))
    private void terrainDiffusion$moved(BlockStateModel model, RandomSource random, List<BlockStateModelPart> parts, Operation<Void> original,
                                        @Local BlockBreakingRenderState state) {
        original.call(model, random, parts);
        if (Minecraft.getInstance().level != null) {
            SmoothOutline.crack(Minecraft.getInstance().level, state.blockState(), state.blockPos(), parts);
        }
    }
}
