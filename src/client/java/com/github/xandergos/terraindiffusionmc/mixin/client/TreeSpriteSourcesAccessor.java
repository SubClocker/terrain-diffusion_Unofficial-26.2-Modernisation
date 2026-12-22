package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.renderer.texture.atlas.SpriteSources;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The kinds of atlas sources, to add the one that paints palm leaves out of the resource pack's textures. */
@Mixin(SpriteSources.class)
public interface TreeSpriteSourcesAccessor {
    @Accessor("ID_MAPPER")
    static ExtraCodecs.LateBoundIdMapper<Identifier, MapCodec<? extends SpriteSource>> terrainDiffusion$treeSources() {
        throw new AssertionError();
    }
}
