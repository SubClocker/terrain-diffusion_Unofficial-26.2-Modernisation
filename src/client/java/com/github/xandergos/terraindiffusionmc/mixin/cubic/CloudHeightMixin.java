package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.MetreClouds;
import net.minecraft.client.renderer.CloudRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The first float of {@code render} is the height of the sheet: see {@link MetreClouds}. */
@Mixin(CloudRenderer.class)
public abstract class CloudHeightMixin {
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float td$height(float height) {
        return MetreClouds.height(height);
    }
}
