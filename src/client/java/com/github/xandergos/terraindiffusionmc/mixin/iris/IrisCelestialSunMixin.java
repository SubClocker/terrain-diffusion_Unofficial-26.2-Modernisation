package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.sun.ClientSky;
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
 * Climate sun (WP2 S0, D3): Iris's sunPosition, moonPosition and shadowLightPosition (view and world space) come from
 * the same celestial sphere the vanilla sky draws ({@link CelestialFrame}); the pack's sunPathRotation is replaced by
 * the real tilt of the sky at the camera's effective latitude.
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
}
