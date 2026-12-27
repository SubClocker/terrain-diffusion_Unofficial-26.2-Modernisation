package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The picture of a texture, for its mean colour (the distant land). */
@Mixin(SpriteContents.class)
public interface SpriteImageAccessor {
    @Accessor("originalImage")
    NativeImage terrainDiffusion$image();
}
