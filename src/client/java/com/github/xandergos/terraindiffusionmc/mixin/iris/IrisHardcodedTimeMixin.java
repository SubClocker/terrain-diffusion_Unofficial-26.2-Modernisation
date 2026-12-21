package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.sun.ClientSky;
import net.irisshaders.iris.uniforms.HardcodedCustomUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Climate sun: Iris's hard-coded compatibility uniforms for some packs ({@code timeAngle}, {@code timeBrightness},
 * {@code moonBrightness}, {@code day}, {@code night}, {@code dawnDusk}) derive the time of day from a day tick; with
 * the climate sun they get the tick of the local day's phase ({@link ClientSky#phaseTick}: 0 at the real sunrise,
 * 6000 at local noon, 12000 at the real sunset), so they agree with sunAngle and sunPosition.
 */
@Mixin(value = HardcodedCustomUniforms.class, remap = false)
public abstract class IrisHardcodedTimeMixin {
    @Inject(method = "getWorldDayTime", at = @At("HEAD"), cancellable = true, remap = false)
    private static void terrainDiffusion$phaseTick(CallbackInfoReturnable<Integer> cir) {
        if (ClientSky.active()) cir.setReturnValue(ClientSky.phaseTick());
    }
}
