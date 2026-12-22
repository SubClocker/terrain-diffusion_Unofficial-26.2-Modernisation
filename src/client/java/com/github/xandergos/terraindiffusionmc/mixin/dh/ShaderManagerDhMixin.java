package com.github.xandergos.terraindiffusionmc.mixin.dh;

import com.github.xandergos.terraindiffusionmc.client.curve.DhCurve;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** World Curvature: the terrain shader that Distant Horizons hands to the game's own renderer ({@link DhCurve}). */
@Mixin(ShaderManager.class)
public abstract class ShaderManagerDhMixin {
    @ModifyVariable(method = "loadShader", at = @At("STORE"), ordinal = 0)
    private static String terrainDiffusionMc$curve(String source, Identifier location) {
        boolean ours = location.getNamespace().equals("distanthorizons") && location.getPath().endsWith("terrain/blaze/vert.vsh");
        return ours ? DhCurve.blaze(source) : source;
    }
}
