package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.weather.PrecipSlant;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Rain splashes follow the slanted rain (#67): none where walls or roofs upwind keep the slanted rain off, and the
 * rest take a small downwind push.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelRainSplashMixin {
    @WrapOperation(method = "tickWeatherEffects", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
    private void td$splash(ClientLevel self, ParticleOptions particle, double x, double y, double z,
                           double dx, double dy, double dz, Operation<Void> op) {
        if (particle != ParticleTypes.RAIN || !PrecipSlant.on()) {
            op.call(self, particle, x, y, z, dx, dy, dz);
            return;
        }
        if (!PrecipSlant.reaches(x, y, z)) return;
        PrecipSlant.splashKick = true;
        try {
            op.call(self, particle, x, y, z, dx, dy, dz);
        } finally {
            PrecipSlant.splashKick = false;
        }
    }
}
