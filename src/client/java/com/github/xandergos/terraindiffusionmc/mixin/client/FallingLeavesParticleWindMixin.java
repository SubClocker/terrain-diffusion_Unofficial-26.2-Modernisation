package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.weather.LeafWind;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.particle.FallingLeavesParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Falling leaves drift and flutter with the wind (#67); in calm air they move as vanilla's. */
@Mixin(FallingLeavesParticle.class)
public abstract class FallingLeavesParticleWindMixin {
    @Unique
    private float td$exposure = -1f;
    @Unique
    private float td$seed = Float.NaN;

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/FallingLeavesParticle;move(DDD)V"))
    private void td$wind(FallingLeavesParticle self, double dx, double dy, double dz, Operation<Void> op) {
        if (!LeafWind.driftOn()) {
            op.call(self, dx, dy, dz);
            return;
        }
        ParticleAccessor p = (ParticleAccessor) self;
        if (Float.isNaN(td$seed)) td$seed = (float) (Math.floorMod(System.identityHashCode(self), 6283) / 1000.0);
        if (td$exposure < 0f || p.td$lifetime() % 10 == 0) {
            td$exposure = LeafWind.exposure(p.td$level(), p.td$x(), p.td$y(), p.td$z());
        }
        // vanilla counts the lifetime down (its age stays 0): the leaf's own clock for its gusts
        LeafWind.drift(p, td$exposure, td$seed, 300 - p.td$lifetime());
        op.call(self, p.td$xd(), p.td$yd(), p.td$zd());
    }
}
