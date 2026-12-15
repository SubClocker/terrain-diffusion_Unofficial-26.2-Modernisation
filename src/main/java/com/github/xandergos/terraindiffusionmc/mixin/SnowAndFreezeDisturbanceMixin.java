package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceFeature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vegetation disturbance (disturbance version 1+): what fires, avalanches, storms and landslides leave behind
 * (snags, fallen logs, young trees, chute shrubs, debris, scar ground) is placed once per chunk just before
 * {@code freeze_top_layer} lays its snow and ice. Hooked inside the feature itself, so it always runs after
 * every other vegetation of the chunk, including whatever other hooks place at the head of
 * {@code PlacedFeature.placeWithBiomeCheck}. Uses its own random streams, never this feature's.
 */
@Mixin(SnowAndFreezeFeature.class)
public class SnowAndFreezeDisturbanceMixin {
    @Inject(method = "place", at = @At("HEAD"))
    private void terrainDiffusionMc$disturbance(FeaturePlaceContext<NoneFeatureConfiguration> context,
                                                CallbackInfoReturnable<Boolean> cir) {
        DisturbanceFeature.placeChunk(context.level(), context.chunkGenerator(), context.origin());
    }
}
