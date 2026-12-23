package com.github.xandergos.terraindiffusionmc.mixin.dh;

import com.github.xandergos.terraindiffusionmc.client.curve.DhCurve;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** World Curvature: Distant Horizons' OpenGL terrain shader as it reads it ({@link DhCurve}). */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.render.openGl.glObject.shader.GlShader", remap = false)
public abstract class DhGlShaderMixin {
    @Inject(method = "loadFile(Ljava/lang/String;Z)Ljava/lang/String;", at = @At("RETURN"), cancellable = true, remap = false)
    private static void terrainDiffusionMc$curve(String path, boolean absolute, CallbackInfoReturnable<String> cir) {
        if (path.endsWith("terrain/gl/vert.vert")) cir.setReturnValue(DhCurve.openGl(cir.getReturnValue()));
    }
}
