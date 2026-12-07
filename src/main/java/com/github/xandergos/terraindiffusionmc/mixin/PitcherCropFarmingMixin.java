package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.farming.FarmGrowth;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Farming: soil and climate scale the chance of {@code PitcherCropBlock.randomTick}'s one growth roll
 * ({@code RandomSource.nextInt(I)I}, 0 means grow; checked against the 26.2 bytecode) (a two-block crop: frost only pauses it).
 * See {@code farming.FarmGrowth}.
 */
@Mixin(PitcherCropBlock.class)
public abstract class PitcherCropFarmingMixin {
    @WrapOperation(method = "randomTick", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextInt(I)I"))
    private int terrainDiffusion$growthRoll(RandomSource random, int bound, Operation<Integer> original,
                                            @Local(argsOnly = true) BlockState state,
                                            @Local(argsOnly = true) ServerLevel level,
                                            @Local(argsOnly = true) BlockPos pos) {
        return FarmGrowth.roll(original, random, bound, state, level, pos);
    }
}
