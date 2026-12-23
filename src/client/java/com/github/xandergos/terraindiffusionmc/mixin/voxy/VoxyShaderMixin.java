package com.github.xandergos.terraindiffusionmc.mixin.voxy;

import com.github.xandergos.terraindiffusionmc.client.curve.VoxyCurve;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** World Curvature: each of Voxy's programs that sinks the ground gets the curve as it is put to use ({@link VoxyCurve}). */
@Pseudo
@Mixin(targets = "me.cortex.voxy.client.core.gl.shader.Shader", remap = false)
public abstract class VoxyShaderMixin {
    @Shadow(remap = false)
    @Final
    private int id;

    /** Where this program keeps the curve; -1: it has none; -2: not looked up yet. */
    @Unique
    private int terrainDiffusionMc$curve = -2;

    @Inject(method = "bind()V", at = @At("TAIL"), remap = false)
    private void terrainDiffusionMc$sendCurve(CallbackInfo ci) {
        if (terrainDiffusionMc$curve == -2) terrainDiffusionMc$curve = VoxyCurve.find(id);
        if (terrainDiffusionMc$curve >= 0) VoxyCurve.send(terrainDiffusionMc$curve);
    }
}
