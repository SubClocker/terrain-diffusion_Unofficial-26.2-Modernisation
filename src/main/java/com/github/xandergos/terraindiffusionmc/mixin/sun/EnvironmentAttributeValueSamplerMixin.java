package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalTimelineLayer;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeLayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Climate sun (WP2 S0): position-free reads ({@code getDimensionValue}, e.g. the level-wide sky darkening) of an
 * attribute driven by the overworld day evaluate the local timeline at the world spawn instead of skipping it (vanilla
 * skips positional layers there, which would drop the day cycle).
 */
@Mixin(targets = "net.minecraft.world.attribute.EnvironmentAttributeSystem$ValueSampler")
public abstract class EnvironmentAttributeValueSamplerMixin {
    @Shadow @Final private EnvironmentAttribute<Object> attribute;
    @Shadow @Final private Object baseValue;
    @Shadow @Final private List<EnvironmentAttributeLayer<Object>> layers;
    @Shadow private int cacheTickId;

    @Unique
    private int terrainDiffusion$local = -1;   // -1 unknown, 0 no local timeline layer, 1 has one

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Inject(method = "computeValueNotPositional", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$dimensionValue(CallbackInfoReturnable<Object> cir) {
        if (terrainDiffusion$local == 0) return;
        if (terrainDiffusion$local < 0) {
            int has = 0;
            for (EnvironmentAttributeLayer<Object> l : layers) if (l instanceof LocalTimelineLayer) { has = 1; break; }
            terrainDiffusion$local = has;
            if (has == 0) return;
        }
        Object v = baseValue;
        for (EnvironmentAttributeLayer<Object> l : layers) {
            if (l instanceof EnvironmentAttributeLayer.Constant c) v = c.applyConstant(v);
            else if (l instanceof EnvironmentAttributeLayer.TimeBased t) v = t.applyTimeBased(v, cacheTickId);
            else if (l instanceof LocalTimelineLayer local) v = local.atReference(v);
        }
        cir.setReturnValue(attribute.sanitizeValue(v));
    }
}
