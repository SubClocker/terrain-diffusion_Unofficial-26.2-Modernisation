package com.github.xandergos.terraindiffusionmc.mixin.dh;

import com.github.xandergos.terraindiffusionmc.client.curve.DhCurve;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * World Curvature: the radius for the terrain shader that Distant Horizons hands to the game's own renderer: the third
 * float of its first uniform block, as {@link DhCurve#blaze} made sure.
 */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.common.render.blaze.BlazeDhTerrainRenderer", remap = false)
public abstract class DhBlazeTerrainMixin {
    @ModifyArg(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/common/render/blaze/wrappers/uniform/BlazeUniformBufferWrapper;putFloat(F)"
                    + "Lcom/seibel/distanthorizons/common/render/blaze/wrappers/uniform/BlazeUniformBufferWrapper;",
            ordinal = 2, remap = false), remap = false)
    private float terrainDiffusionMc$radius(float value) {
        return DhCurve.blazeRadius(value);
    }
}
