package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.smooth.SectionSource;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Hands the copied sections to the smooth ground. A region is made for one section and never filled again. */
@Mixin(RenderSectionRegion.class)
public abstract class RenderSectionRegionSourceMixin implements SectionSource {
    @Shadow
    @Final
    private int minSectionX;
    @Shadow
    @Final
    private int minSectionY;
    @Shadow
    @Final
    private int minSectionZ;
    @Shadow
    @Final
    private SectionCopy[] sections;

    @Override
    public int terrainDiffusion$filled() {
        return 0;
    }

    @Override
    public int terrainDiffusion$sectionX() {
        return minSectionX + 1;
    }

    @Override
    public int terrainDiffusion$sectionY() {
        return minSectionY + 1;
    }

    @Override
    public int terrainDiffusion$sectionZ() {
        return minSectionZ + 1;
    }

    @Override
    public @Nullable PalettedContainerRO<BlockState> terrainDiffusion$states(int dx, int dy, int dz) {
        return ((SectionCopyAccessor) sections[RenderSectionRegion.index(0, 0, 0, dx + 1, dy + 1, dz + 1)]).terrainDiffusion$section();
    }
}
