package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.sun.ClientSky;
import com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SkyRenderer;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Climate sun (WP2 S0, D3): the vanilla sky draws the sun, moon and stars on the tilted celestial sphere of the
 * camera's effective latitude, and points the sunrise/sunset glow at the sun's azimuth.
 */
@Mixin(SkyRenderer.class)
public abstract class SkyRendererClimateSunMixin {
    @Redirect(method = "renderSunMoonAndStars", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotation(F)Lorg/joml/Quaternionf;", ordinal = 0))
    private Quaternionf terrainDiffusion$sun(Axis axis, float angle) {
        return ClientSky.active() ? new Quaternionf(ClientSky.sky().sun) : axis.rotation(angle);
    }

    @Redirect(method = "renderSunMoonAndStars", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotation(F)Lorg/joml/Quaternionf;", ordinal = 1))
    private Quaternionf terrainDiffusion$moon(Axis axis, float angle) {
        return ClientSky.active() ? new Quaternionf(ClientSky.sky().moon) : axis.rotation(angle);
    }

    @Redirect(method = "renderSunMoonAndStars", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotation(F)Lorg/joml/Quaternionf;", ordinal = 2))
    private Quaternionf terrainDiffusion$stars(Axis axis, float angle) {
        return ClientSky.active() ? new Quaternionf(ClientSky.sky().stars) : axis.rotation(angle);
    }

    @Redirect(method = "renderSunriseAndSunset", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;", ordinal = 1))
    private Quaternionf terrainDiffusion$fan(Axis axis, float deg) {
        return ClientSky.active() ? axis.rotationDegrees(CelestialFrame.fanRotationDeg(ClientSky.sky().sunAzimuthDeg)) : axis.rotationDegrees(deg);
    }
}
