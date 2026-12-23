package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.curve.WorldCurvature;
import net.minecraft.client.Camera;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * World Curvature "Stronger": chunks are looked for in a view a little wider than the picture, since what stands just
 * above the picture may be drawn sunken into it. Nothing changes with the real curve.
 */
@Mixin(Camera.class)
public abstract class CameraCurveCullingMixin {
    @Inject(method = "createProjectionMatrixForCulling", at = @At("RETURN"))
    private void terrainDiffusionMc$widen(CallbackInfoReturnable<Matrix4f> cir) {
        double angle = WorldCurvature.cullingAngle();
        if (angle <= 0) return;
        Matrix4f m = cir.getReturnValue();
        m.m00(wider(m.m00(), angle));
        m.m11(wider(m.m11(), angle));
    }

    private static float wider(float cotangent, double angle) {
        return (float) (1 / Math.tan(Math.min(1.5, Math.atan(1 / cotangent) + angle)));
    }
}
