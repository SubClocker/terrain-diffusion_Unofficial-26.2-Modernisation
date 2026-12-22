package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.farming.FarmGrowth;
import com.github.xandergos.terraindiffusionmc.trees.Hangings;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Farming: soil and climate scale the chance of {@code CocoaBlock.randomTick}'s one growth roll
 * ({@code RandomSource.nextInt(I)I}, 0 means grow; checked against the 26.2 bytecode) and may set it back in a hard frost (Realistic).
 * See {@code farming.FarmGrowth}. Pods also hold on the stems of living jungle trees.
 */
@Mixin(CocoaBlock.class)
public abstract class CocoaBlockFarmingMixin {
    /** Realistic: a hard frost may set the crop back a stage instead of letting it grow. */
    @Inject(method = "randomTick", at = @At("HEAD"), cancellable = true, require = 0)
    private void terrainDiffusion$frost(BlockState state, ServerLevel level, BlockPos pos, RandomSource random,
                                        CallbackInfo ci) {
        if (FarmGrowth.frostDamage(state, level, pos, random)) ci.cancel();
    }

    @WrapOperation(method = "randomTick", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextInt(I)I"))
    private int terrainDiffusion$growthRoll(RandomSource random, int bound, Operation<Integer> original,
                                            @Local(argsOnly = true) BlockState state,
                                            @Local(argsOnly = true) ServerLevel level,
                                            @Local(argsOnly = true) BlockPos pos) {
        return FarmGrowth.roll(original, random, bound, state, level, pos);
    }

    /** Cocoa bears its pods on the stem: living jungle wood of a log's width carries them as a log does. */
    @Inject(method = "canSurvive", at = @At("HEAD"), cancellable = true, require = 0)
    private void terrainDiffusion$livingStem(BlockState state, LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (Hangings.bearsPods(level.getBlockState(pos.relative(state.getValue(CocoaBlock.FACING))))) cir.setReturnValue(true);
    }
}
