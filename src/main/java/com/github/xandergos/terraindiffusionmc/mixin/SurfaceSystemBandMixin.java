package com.github.xandergos.terraindiffusionmc.mixin;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla picks the terracotta band ("bandlands" surface) as (y + offset + 192) % 192, which is
 * negative below y = -192 - offset: an ArrayIndexOutOfBoundsException during surface generation
 * at the deep terrain of scales 7 and 8. Same bands, with a floor modulo so any y works.
 */
@Mixin(SurfaceSystem.class)
public abstract class SurfaceSystemBandMixin {
    @Shadow @Final private BlockState[] clayBands;
    @Shadow @Final private NormalNoise clayBandsOffsetNoise;

    @Inject(method = "getBand", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$floorModBand(int x, int y, int z, CallbackInfoReturnable<BlockState> cir) {
        int offset = (int) Math.round(this.clayBandsOffsetNoise.getValue(x, 0.0, z) * 4.0);
        cir.setReturnValue(this.clayBands[Math.floorMod(y + offset, this.clayBands.length)]);
    }
}
