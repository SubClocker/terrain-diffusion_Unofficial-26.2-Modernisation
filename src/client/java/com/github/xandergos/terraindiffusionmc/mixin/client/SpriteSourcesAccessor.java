package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.renderer.texture.atlas.SpriteSources;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The kinds of atlas sources, to add those that paint the short grass, the tufts of leaves and the palm leaves out of the resource pack's textures. */
@Mixin(SpriteSources.class)
public interface SpriteSourcesAccessor {
    @Accessor("ID_MAPPER")
    static ExtraCodecs.LateBoundIdMapper<Identifier, MapCodec<? extends SpriteSource>> terrainDiffusion$mapper() {
        throw new AssertionError();
    }
}
