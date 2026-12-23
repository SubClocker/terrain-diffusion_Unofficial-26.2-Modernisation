package com.github.xandergos.terraindiffusionmc.mixin.dh;

import com.github.xandergos.terraindiffusionmc.client.curve.DhCurve;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** World Curvature: the terrain shader that Distant Horizons hands to the game's own renderer ({@link DhCurve}). */
@Mixin(ShaderManager.class)
public abstract class ShaderManagerDhMixin {
    /** At the call that reads the file, not at the variable: the same slot holds an exception further on. */
    @ModifyExpressionValue(method = "loadShader", at = @At(value = "INVOKE",
            target = "Lorg/apache/commons/io/IOUtils;toString(Ljava/io/Reader;)Ljava/lang/String;", remap = false))
    private static String terrainDiffusionMc$curve(String source, @Local(argsOnly = true) Identifier location) {
        boolean ours = location.getNamespace().equals("distanthorizons") && location.getPath().endsWith("terrain/blaze/vert.vsh");
        return ours ? DhCurve.blaze(source) : source;
    }
}
