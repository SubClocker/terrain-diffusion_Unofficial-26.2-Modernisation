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
 * <p>With a shader pack, Iris tilts these bodies by the pack's sunPathRotation; with the real sun that tilt is undone
 * so the disc a pack draws from the vanilla sky stays where sunPosition says. With the pack's own sun ("Shader sun &amp;
 * shadows", {@link ClientSky#packSun}) the bodies turn by the phase of the local day as Iris turns them in any world,
 * the glow stays vanilla's. Without a shader pack nothing changes: the real sky.
 */
@Mixin(SkyRenderer.class)
public abstract class SkyRendererClimateSunMixin {
    private static Quaternionf terrainDiffusion$body(Axis axis, float angle, int body) {
        if (!ClientSky.active()) return axis.rotation(angle);
        CelestialFrame.Sky sky = ClientSky.sky();
        if (ClientSky.packSun()) return axis.rotation((float) Math.toRadians(CelestialFrame.packSkyAngleDeg(sky, body)));
        return CelestialFrame.realSkyRotation(sky, body, ClientSky.irisSkyTilt(), new Quaternionf());
    }

    @Redirect(method = "renderSunMoonAndStars", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotation(F)Lorg/joml/Quaternionf;", ordinal = 0))
    private Quaternionf terrainDiffusion$sun(Axis axis, float angle) {
        return terrainDiffusion$body(axis, angle, CelestialFrame.SUN);
    }

    @Redirect(method = "renderSunMoonAndStars", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotation(F)Lorg/joml/Quaternionf;", ordinal = 1))
    private Quaternionf terrainDiffusion$moon(Axis axis, float angle) {
        return terrainDiffusion$body(axis, angle, CelestialFrame.MOON);
    }

    @Redirect(method = "renderSunMoonAndStars", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotation(F)Lorg/joml/Quaternionf;", ordinal = 2))
    private Quaternionf terrainDiffusion$stars(Axis axis, float angle) {
        return terrainDiffusion$body(axis, angle, CelestialFrame.STARS);
    }

    @Redirect(method = "renderSunriseAndSunset", at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;", ordinal = 1))
    private Quaternionf terrainDiffusion$fan(Axis axis, float deg) {
        return ClientSky.active() && !ClientSky.packSun()
                ? axis.rotationDegrees(CelestialFrame.fanRotationDeg(ClientSky.sky().sunAzimuthDeg)) : axis.rotationDegrees(deg);
    }
}
