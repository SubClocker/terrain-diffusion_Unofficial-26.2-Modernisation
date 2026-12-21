package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.sun.ClientSky;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.sun.CelestialFrame;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.CelestialUniforms;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Climate sun (WP2 S0, D3): every sun, moon and shadow uniform Iris gives a shader pack describes the one local sky
 * ({@link CelestialFrame}, computed once per frame at the camera, {@link ClientSky}):
 * <ul>
 *   <li>{@code sunPosition}, {@code moonPosition}, {@code shadowLightPosition} (view and world space): the real
 *   directions on the sky tilted by the latitude;</li>
 *   <li>{@code sunAngle}, {@code shadowAngle} and Iris's day test ({@code isDay}, which picks the shadow light and feeds
 *   {@code shadowFade}): the phase of the local day ({@link SunModel#phaseAngleDeg}): uniform in time by day and by
 *   night, below 0.5 exactly while the real sun is up. Iris reads them from the SUN_ANGLE / MOON_ANGLE attributes at
 *   the camera, which carry the same phase, but at whole ticks and interpolated between them (an interpolation across
 *   the polar day's midnight step would pass through the zenith for a frame); here they come from the frame's own
 *   clock, the same instant as sunPosition.</li>
 * </ul>
 * A pack's {@code sunPathRotation} is a constant in its own source; packs that rebuild a sun direction from it and
 * sunAngle (Complementary) get a sun that rises and sets with the real one and moves at an even pace on the pack's own
 * tilted path. The shadow camera follows the real sun ({@code IrisShadowSunMixin}).
 */
@Mixin(value = CelestialUniforms.class, remap = false)
public abstract class IrisCelestialSunMixin {
    @Inject(method = "getCelestialPosition", at = @At("HEAD"), cancellable = true, remap = false)
    private void terrainDiffusion$viewPos(boolean sun, float y, CallbackInfoReturnable<Vector4f> cir) {
        if (!ClientSky.active()) return;
        Vector3f d = sun ? ClientSky.sky().sunDir : ClientSky.sky().moonDir;
        Vector4f v = new Vector4f(d.x * 100f, d.y * 100f, d.z * 100f, 1f);
        new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).transform(v);
        cir.setReturnValue(v);
    }

    @Inject(method = "getCelestialPositionInWorldSpace", at = @At("HEAD"), cancellable = true, remap = false)
    private void terrainDiffusion$worldPos(boolean sun, float y, CallbackInfoReturnable<Vector4f> cir) {
        if (!ClientSky.active()) return;
        Vector3f d = sun ? ClientSky.sky().sunDir : ClientSky.sky().moonDir;
        cir.setReturnValue(new Vector4f(d.x * 100f, d.y * 100f, d.z * 100f, 1f));
    }

    /** OptiFine's convention in degrees (0 sunrise, 90 noon, 180 sunset); Iris divides by 360 for the uniforms. */
    @Inject(method = "getSunAngle", at = @At("HEAD"), cancellable = true, remap = false)
    private static void terrainDiffusion$sunAngle(boolean sun, CallbackInfoReturnable<Float> cir) {
        if (!ClientSky.active()) return;
        double v = ClientSky.sky().phaseDeg + (sun ? 0.0 : 180.0);
        cir.setReturnValue((float) (SunModel.optifineSunAngle(v) * 360.0));
    }

    @Inject(method = "isDay", at = @At("HEAD"), cancellable = true, remap = false)
    private static void terrainDiffusion$isDay(CallbackInfoReturnable<Boolean> cir) {
        if (ClientSky.active()) cir.setReturnValue(ClientSky.sky().day);
    }
}
