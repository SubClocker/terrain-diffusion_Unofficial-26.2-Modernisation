package com.github.xandergos.terraindiffusionmc.mixin.sun;

import net.minecraft.core.Holder;
import net.minecraft.util.KeyframeTrackSampler;
import net.minecraft.world.attribute.modifier.AttributeModifier;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.timeline.AttributeTrackSampler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read access to a timeline track sampler, so the climate sun can sample it at a local tick (LocalTimelineLayer). */
@Mixin(AttributeTrackSampler.class)
public interface AttributeTrackSamplerAccessor {
    @Accessor("clock")
    Holder<WorldClock> terrainDiffusion$clock();

    @Accessor("modifier")
    AttributeModifier<?, ?> terrainDiffusion$modifier();

    @Accessor("argumentSampler")
    KeyframeTrackSampler<?> terrainDiffusion$argumentSampler();

    @Accessor("clockManager")
    ClockManager terrainDiffusion$clockManager();
}
