package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.mojang.blaze3d.audio.Channel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The number of a channel's sound source, for {@code SoundPhysicsLink}. */
@Mixin(Channel.class)
public interface SoundChannelAccessor {
    @Accessor("source")
    int terrainDiffusion$source();
}
