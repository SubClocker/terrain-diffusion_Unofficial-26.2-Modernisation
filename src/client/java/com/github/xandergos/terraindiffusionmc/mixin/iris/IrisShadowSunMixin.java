package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.sun.ClientSky;
import com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame;
import com.mojang.blaze3d.vertex.PoseStack;
import net.irisshaders.iris.shadows.ShadowMatrices;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Climate sun (WP2 S0, D3): the shadow camera looks from the light Iris's shadowLightPosition names: the local sun (or,
 * while the sun is down, the moon), or with the pack's own sun ("Shader sun &amp; shadows", {@link ClientSky#packSun})
 * Iris's own camera for the pack's sunPathRotation at this frame's shadowAngle ({@link CelestialFrame#shadowCamera}),
 * so shadows fall the way the pack's drawn sun says.
 */
@Mixin(value = ShadowMatrices.class, remap = false)
public abstract class IrisShadowSunMixin {
    @Inject(method = "createBaselineModelViewMatrix", at = @At("TAIL"), remap = false)
    private static void terrainDiffusion$localLight(PoseStack target, float shadowAngle, float sunPathRotation,
                                                    float a, float b, CallbackInfo ci) {
        if (!ClientSky.active()) return;
        // the same day test as Iris's isDay and shadowLightPosition
        CelestialFrame.shadowCamera(ClientSky.sky(), ClientSky.packSun(), sunPathRotation, target.last().pose());
        target.last().normal().set(target.last().pose().get3x3(new org.joml.Matrix3f()));
    }
}
