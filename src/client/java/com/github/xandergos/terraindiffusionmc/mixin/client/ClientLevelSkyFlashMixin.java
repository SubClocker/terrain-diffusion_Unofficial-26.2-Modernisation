package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.storm.LightningClient;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla's sky flash, graded: vanilla blends the sky 22 % towards the flash colour and forces a sky-light attribute to
 * full while {@code skyFlashTime > 0}, all or nothing. Both are scaled by {@link LightningClient#vanillaSkyFlash()}:
 * the flashes' brightness and distance under the regional weather, and the photosensitivity setting everywhere (0:
 * no sky flash at all). Verified against 26.2 (javap): {@code lambda$addEnvironmentAttributeLayers$0(int, Integer, int)}
 * holds {@code ldc 0.22f} before {@code ARGB.srgbLerp}, {@code lambda$addEnvironmentAttributeLayers$1(Float, int)}
 * returns 1 while the flash lasts. {@code require = 0}: renamed lambdas leave vanilla's flash as it is.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelSkyFlashMixin {
    @ModifyConstant(method = "lambda$addEnvironmentAttributeLayers$0", constant = @Constant(floatValue = 0.22f), require = 0)
    private float terrainDiffusion$gradedSkyFlash(float amount) {
        return amount * LightningClient.vanillaSkyFlash();
    }

    @Inject(method = "lambda$addEnvironmentAttributeLayers$1", at = @At("RETURN"), cancellable = true, require = 0)
    private void terrainDiffusion$gradedSkyLight(Float original, int ignored, CallbackInfoReturnable<Float> cir) {
        Float flashed = cir.getReturnValue();
        if (original == null || flashed == null || flashed.floatValue() == original.floatValue()) return;
        float k = LightningClient.vanillaSkyFlash();
        cir.setReturnValue(original + (flashed - original) * k);
    }
}
