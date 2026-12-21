package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.sun.ClientSky;
import com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame;
import com.mojang.blaze3d.vertex.PoseStack;
import net.irisshaders.iris.shadows.ShadowMatrices;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Climate sun (WP2 S0, D3): the shadow camera looks from the local sun (or, while the sun is down, the moon), so
 * shadows fall the way the drawn sun and Iris's shadowLightPosition say.
 */
@Mixin(value = ShadowMatrices.class, remap = false)
public abstract class IrisShadowSunMixin {
    @Inject(method = "createBaselineModelViewMatrix", at = @At("TAIL"), remap = false)
    private static void terrainDiffusion$localLight(PoseStack target, float shadowAngle, float sunPathRotation,
                                                    float a, float b, CallbackInfo ci) {
        if (!ClientSky.active()) return;
        CelestialFrame.Sky sky = ClientSky.sky();
        Vector3f l = sky.day ? sky.sunDir : sky.moonDir;   // the same test as Iris's isDay and shadowLightPosition
        CelestialFrame.shadowRotation(l, sky.phiDeg, target.last().pose());
        target.last().normal().set(target.last().pose().get3x3(new org.joml.Matrix3f()));
    }
}
