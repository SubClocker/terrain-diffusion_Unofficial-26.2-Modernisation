package com.github.xandergos.terraindiffusionmc.mixin.dh;

import com.github.xandergos.terraindiffusionmc.client.curve.DhCurve;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** World Curvature: the radius for Distant Horizons' OpenGL terrain shader ({@link DhCurve}). */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.render.openGl.terrain.GlDhTerrainShaderProgram", remap = false)
public abstract class DhGlTerrainMixin {
    @Shadow(remap = false)
    public int uEarthRadius;

    @ModifyArg(method = "fillUniformData", at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/common/render/openGl/terrain/GlDhTerrainShaderProgram;setUniform(IF)V", remap = false),
            index = 1, remap = false)
    private float terrainDiffusionMc$radius(int location, float value) {
        return location == uEarthRadius ? DhCurve.openGlRadius(value) : value;
    }
}
