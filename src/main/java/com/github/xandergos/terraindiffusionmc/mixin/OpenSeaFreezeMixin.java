package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldSeaIce;
import com.github.xandergos.terraindiffusionmc.worldgen.SeaWater;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Open seas ({@link WorldSeaIce#openSeas()}): {@code freeze_top_layer} does not freeze the sea surface
 * ({@link SeaWater#isSeaSurface}); lakes, ponds and rivers freeze as before, snow is unchanged. Covers every sea biome
 * that carries the feature (polar sea, polynya, cold sea, ...). Verified against 26.2: {@code SnowAndFreezeFeature.place}
 * calls {@code Biome.shouldFreeze(LevelReader, BlockPos, boolean)} once (the shouldSnow call is redirected by
 * {@link SnowAndFreezeFeatureMixin}; this wraps a different call).
 */
@Mixin(SnowAndFreezeFeature.class)
public class OpenSeaFreezeMixin {
    @WrapOperation(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean terrainDiffusion$openSeaNoFreeze(Biome biome, LevelReader level, BlockPos pos, boolean neighbors,
                                                     Operation<Boolean> original,
                                                     FeaturePlaceContext<NoneFeatureConfiguration> context) {
        boolean freeze = original.call(biome, level, pos, neighbors);
        if (!freeze || !WorldSeaIce.openSeas() || !SeaLevelShift.isOurs(context.chunkGenerator())) return freeze;
        return !SeaWater.isSeaSurface(level, pos, true);
    }
}
