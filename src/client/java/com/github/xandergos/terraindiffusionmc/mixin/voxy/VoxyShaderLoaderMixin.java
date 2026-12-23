package com.github.xandergos.terraindiffusionmc.mixin.voxy;

import com.github.xandergos.terraindiffusionmc.client.curve.VoxyCurve;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** World Curvature: Voxy's shaders as it reads them, with the far ground sinking ({@link VoxyCurve}). */
@Pseudo
@Mixin(targets = "me.cortex.voxy.client.core.gl.shader.ShaderLoader", remap = false)
public abstract class VoxyShaderLoaderMixin {
    @Inject(method = "parse(Ljava/lang/String;)Ljava/lang/String;", at = @At("RETURN"), cancellable = true, remap = false)
    private static void terrainDiffusionMc$curve(String id, CallbackInfoReturnable<String> cir) {
        String source = cir.getReturnValue(), out = VoxyCurve.shader(id, source);
        if (out != source) cir.setReturnValue(out);
    }
}
