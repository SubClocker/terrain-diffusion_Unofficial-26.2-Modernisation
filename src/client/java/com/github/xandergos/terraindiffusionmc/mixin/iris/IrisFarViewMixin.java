package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.far.FarView;
import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.irisshaders.iris.gl.shader.StandardMacros;
import net.irisshaders.iris.helpers.StringPair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Tells shader packs of the mod's own distant view, as Iris tells them of other far-land mods: TD_FAR_VIEW is defined while it is on. */
@Mixin(value = StandardMacros.class, remap = false)
public abstract class IrisFarViewMixin {
    @ModifyReturnValue(method = "createStandardEnvironmentDefines", at = @At("RETURN"), remap = false)
    private static ImmutableList<StringPair> terrainDiffusion$farView(ImmutableList<StringPair> defines) {
        if (!FarView.wanted()) return defines;
        return ImmutableList.<StringPair>builder().addAll(defines).add(new StringPair("TD_FAR_VIEW", "")).build();
    }
}
