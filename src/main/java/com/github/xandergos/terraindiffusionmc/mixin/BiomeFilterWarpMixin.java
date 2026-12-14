package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SurfaceBiomeWarp;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.placement.BiomeFilter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * In worlds with natural biome borders the surface rules read the biome along a small displacement
 * ({@link SurfaceBiomeWarp}); a feature's biome check reads it the same way, so trees and plants
 * belong to the biome of the soil they stand on instead of failing on a neighbour's sand or soil
 * along the border. Classic worlds are unchanged.
 */
@Mixin(BiomeFilter.class)
public abstract class BiomeFilterWarpMixin {
    @WrapOperation(method = "shouldPlace", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/WorldGenLevel;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"))
    private Holder<Biome> terrainDiffusion$warpedBiome(WorldGenLevel level, BlockPos pos, Operation<Holder<Biome>> original) {
        return SurfaceBiomeWarp.at(p -> original.call(level, p), pos);
    }
}
