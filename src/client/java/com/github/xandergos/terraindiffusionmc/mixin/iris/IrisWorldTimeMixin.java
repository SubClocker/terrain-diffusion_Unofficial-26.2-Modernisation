package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.sun.ClientSky;
import net.irisshaders.iris.uniforms.WorldTimeUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Time zones: Iris's {@code worldTime} and {@code worldDay} are the camera's local solar clock (the overworld clock
 * plus the longitude's offset on a planet world, {@link ClientSky#localClock}): tick 0 at local 06:00, the day count
 * changing at local 06:00 like the calendar. Linear in time, so packs that animate with them (Complementary's synced
 * clouds) keep their pace; packs that use worldTime as the time of day see the local one. Elsewhere unchanged.
 */
@Mixin(value = WorldTimeUniforms.class, remap = false)
public abstract class IrisWorldTimeMixin {
    @Inject(method = "getWorldDayTime", at = @At("HEAD"), cancellable = true, remap = false)
    private static void terrainDiffusion$localTime(CallbackInfoReturnable<Integer> cir) {
        if (ClientSky.active()) cir.setReturnValue((int) Math.floorMod(ClientSky.localClock(), 24000L));
    }

    @Inject(method = "getWorldDay", at = @At("HEAD"), cancellable = true, remap = false)
    private static void terrainDiffusion$localDay(CallbackInfoReturnable<Integer> cir) {
        if (ClientSky.active()) cir.setReturnValue((int) Math.floorDiv(ClientSky.localClock(), 24000L));
    }
}
