package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalTimelineLayer;
import net.minecraft.core.Holder;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeLayer;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.level.Level;
import net.minecraft.world.timeline.AttributeTrackSampler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Climate sun (WP2 S0): every track of a timeline on the overworld clock becomes a positional layer that samples the
 * track at the local sun's tick ({@link LocalTimelineLayer}); timelines of other clocks are untouched.
 */
@Mixin(EnvironmentAttributeSystem.Builder.class)
public abstract class EnvironmentAttributeSystemBuilderMixin {
    @Unique
    private Level terrainDiffusion$level;

    @Inject(method = "addDefaultLayers", at = @At("HEAD"))
    private void terrainDiffusion$rememberLevel(Level level, CallbackInfoReturnable<EnvironmentAttributeSystem.Builder> cir) {
        terrainDiffusion$level = level;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Redirect(method = "addTimelineLayerForAttribute", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/attribute/EnvironmentAttributeSystem$Builder;addTimeBasedLayer(Lnet/minecraft/world/attribute/EnvironmentAttribute;Lnet/minecraft/world/attribute/EnvironmentAttributeLayer$TimeBased;)Lnet/minecraft/world/attribute/EnvironmentAttributeSystem$Builder;"))
    private EnvironmentAttributeSystem.Builder terrainDiffusion$localTimeline(EnvironmentAttributeSystem.Builder self,
            EnvironmentAttribute attribute, EnvironmentAttributeLayer.TimeBased layer) {
        Level level = terrainDiffusion$level;
        if (level != null && layer instanceof AttributeTrackSampler sampler) {
            Holder<?> clock = ((AttributeTrackSamplerAccessor) sampler).terrainDiffusion$clock();
            if (clock.is(WorldClocks.OVERWORLD.identifier())) {
                return self.addPositionalLayer(attribute, new LocalTimelineLayer(level, attribute, sampler));
            }
        }
        return self.addTimeBasedLayer(attribute, layer);
    }
}
