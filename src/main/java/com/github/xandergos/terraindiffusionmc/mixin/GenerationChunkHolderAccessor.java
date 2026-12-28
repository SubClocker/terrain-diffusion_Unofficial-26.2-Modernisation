package com.github.xandergos.terraindiffusionmc.mixin;

import net.minecraft.server.level.ChunkGenerationTask;
import net.minecraft.server.level.GenerationChunkHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.atomic.AtomicReference;

/** The task that is making a chunk; empty when none is. */
@Mixin(GenerationChunkHolder.class)
public interface GenerationChunkHolderAccessor {
    @Accessor("task")
    AtomicReference<ChunkGenerationTask> terrainDiffusionMc$task();
}
