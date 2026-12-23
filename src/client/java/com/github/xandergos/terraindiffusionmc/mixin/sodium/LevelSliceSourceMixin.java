package com.github.xandergos.terraindiffusionmc.mixin.sodium;

import com.github.xandergos.terraindiffusionmc.client.smooth.SectionSource;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.caffeinemc.mods.sodium.client.world.cloned.ChunkRenderContext;
import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSection;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hands the sections a slice is filled from to the smooth ground: the slice itself keeps two blocks around its section. */
@Mixin(value = LevelSlice.class, remap = false)
public abstract class LevelSliceSourceMixin implements SectionSource {
    @Unique
    private ClonedChunkSection @Nullable [] terrainDiffusion$sections;
    @Unique
    private SectionPos terrainDiffusion$origin;
    @Unique
    private int terrainDiffusion$filled;

    @Inject(method = "copyData", at = @At("HEAD"), remap = false)
    private void terrainDiffusion$fill(ChunkRenderContext context, CallbackInfo ci) {
        terrainDiffusion$sections = context.getSections();
        terrainDiffusion$origin = context.getOrigin();
        terrainDiffusion$filled++;
    }

    @Inject(method = "reset", at = @At("HEAD"), remap = false)
    private void terrainDiffusion$forget(CallbackInfo ci) {
        terrainDiffusion$sections = null;
    }

    @Override
    public int terrainDiffusion$filled() {
        return terrainDiffusion$filled;
    }

    @Override
    public int terrainDiffusion$sectionX() {
        return terrainDiffusion$origin.x();
    }

    @Override
    public int terrainDiffusion$sectionY() {
        return terrainDiffusion$origin.y();
    }

    @Override
    public int terrainDiffusion$sectionZ() {
        return terrainDiffusion$origin.z();
    }

    @Override
    public @Nullable PalettedContainerRO<BlockState> terrainDiffusion$states(int dx, int dy, int dz) {
        ClonedChunkSection[] sections = terrainDiffusion$sections;
        ClonedChunkSection s = sections == null ? null : sections[LevelSlice.getLocalSectionIndex(dx + 1, dy + 1, dz + 1)];
        return s == null ? null : s.getBlockData();
    }
}
