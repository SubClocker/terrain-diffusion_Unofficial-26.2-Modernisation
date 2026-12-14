package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SurfaceBiomeWarp;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.Function;

/**
 * In worlds with natural biome borders ({@link com.github.xandergos.terraindiffusionmc.world.WorldBiomes#ecotones()}),
 * the surface rules read the biome of a block a few blocks away along a smooth displacement field, so
 * soils, sand and snow meet along curved edges instead of vanilla's 4-block biome cells. Only
 * Terrain Diffusion's biomes are displaced (see {@link SurfaceBiomeWarp}).
 */
@Mixin(SurfaceSystem.class)
public abstract class SurfaceBiomeWarpMixin {
    @ModifyArg(method = "buildSurface", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$Context;<init>(Lnet/minecraft/world/level/levelgen/SurfaceSystem;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/NoiseChunk;Ljava/util/function/Function;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;Ljava/util/Set;)V"),
            index = 4)
    private Function<BlockPos, Holder<Biome>> terrainDiffusion$warpSurfaceBiomes(Function<BlockPos, Holder<Biome>> getter) {
        return SurfaceBiomeWarp.wrap(getter);
    }

    /** The same for the top block a carver exposes (canyon and cave floors open to the sky). */
    @ModifyArg(method = "topMaterial", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$Context;<init>(Lnet/minecraft/world/level/levelgen/SurfaceSystem;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/NoiseChunk;Ljava/util/function/Function;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;Ljava/util/Set;)V"),
            index = 4)
    private Function<BlockPos, Holder<Biome>> terrainDiffusion$warpCarverTopBiomes(Function<BlockPos, Holder<Biome>> getter) {
        return SurfaceBiomeWarp.wrap(getter);
    }
}
