package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpreadingSnowyBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Grass lives through the winter under the snowpack: vanilla lets it under one layer only and turns it to dirt under two,
 * which vanilla's own snowfall never makes. Only where the snowpack runs. Verified against 26.2:
 * {@code private static boolean SpreadingSnowyBlock.canStayAlive(BlockState, LevelReader, BlockPos)}.
 */
@Mixin(SpreadingSnowyBlock.class)
public class SpreadingSnowyBlockSnowMixin {
    @Inject(method = "canStayAlive", at = @At("HEAD"), cancellable = true)
    private static void terrainDiffusion$underSnow(BlockState state, LevelReader level, BlockPos pos,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if (level instanceof Level l && Snowpack.governs(l) && level.getBlockState(pos.above()).is(Blocks.SNOW)) {
            cir.setReturnValue(true);
        }
    }
}
