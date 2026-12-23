package com.github.xandergos.terraindiffusionmc.mixin.client;

import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The blocks of a copied section. */
@Mixin(SectionCopy.class)
public interface SectionCopyAccessor {
    @Accessor("section")
    @Nullable PalettedContainer<BlockState> terrainDiffusion$section();
}
