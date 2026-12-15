package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldSeaIce;
import net.minecraft.world.level.levelgen.feature.BlueIceFeature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.IcebergFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Open seas ({@link WorldSeaIce#openSeas()}, new Terrain Diffusion worlds): icebergs and blue-ice clusters are not
 * placed. In the mod's biomes they occur only on the sea (polar sea, pack ice, multiyear ice, Iceberg Alley).
 * Skipping a feature consumes no randomness of the others (each placed feature is seeded by its own index).
 * Older worlds ({@code sea_ice} 0) and other generators: unchanged.
 */
@Mixin({IcebergFeature.class, BlueIceFeature.class})
public class OpenSeaFeaturesMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$openSeas(FeaturePlaceContext<?> context, CallbackInfoReturnable<Boolean> cir) {
        if (WorldSeaIce.openSeas() && SeaLevelShift.isOurs(context.chunkGenerator())) cir.setReturnValue(false);
    }
}
