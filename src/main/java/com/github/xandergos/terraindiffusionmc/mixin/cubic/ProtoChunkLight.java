package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ProtoChunk.class)
public interface ProtoChunkLight {
    @Accessor("lightEngine")
    LevelLightEngine td$light();
}
