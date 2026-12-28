package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * River channels: in Terrain Diffusion worlds the fluid picker also fills each river channel up to
 * the river's own surface (see {@link RiverWater}).
 *
 * <p>Vanilla fills every open space below {@code min(-54, seaLevel)} with lava. With the sea
 * lowered below Y -54 (Terrain Diffusion scales 7 and 8) that would turn the deep ocean into
 * lava. For such settings, water fills up to the sea level and lava only the bottom 10
 * blocks of the world, as vanilla does relative to its own floor.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public class NoiseBasedChunkGeneratorMixin {
    @Inject(method = "createFluidPicker", at = @At("HEAD"), cancellable = true)
    private static void terrainDiffusionMc$lowSeaFluids(NoiseGeneratorSettings settings,
                                                        CallbackInfoReturnable<Aquifer.FluidPicker> cir) {
        int sea = settings.seaLevel();
        if (sea >= -54) {
            return;
        }
        int lavaLevel = settings.noiseSettings().minY() + 10;
        Aquifer.FluidStatus lava = new Aquifer.FluidStatus(lavaLevel, Blocks.LAVA.defaultBlockState());
        Aquifer.FluidStatus water = new Aquifer.FluidStatus(sea, settings.defaultFluid());
        Aquifer.FluidPicker picker = (x, y, z) -> y < lavaLevel ? lava : water;
        cir.setReturnValue(RiverWater.isTerrainDiffusion(settings) ? RiverWater.wrap(picker, settings.defaultFluid()) : picker);
    }

    @Inject(method = "createFluidPicker", at = @At("RETURN"), cancellable = true)
    private static void terrainDiffusionMc$riverFluids(NoiseGeneratorSettings settings,
                                                       CallbackInfoReturnable<Aquifer.FluidPicker> cir) {
        // the low-sea case above returns early with its picker already wrapped
        if (RiverWater.isTerrainDiffusion(settings)) {
            cir.setReturnValue(RiverWater.wrap(cir.getReturnValue(), settings.defaultFluid()));
        }
    }

    /** Caves shaped by water in place of the game's caves and canyons, in worlds that have them (see {@link com.github.xandergos.terraindiffusionmc.world.WorldCaves}). */
    @Inject(method = "applyCarvers", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$waterCaves(net.minecraft.server.level.WorldGenRegion region, long seed,
                                             net.minecraft.world.level.levelgen.RandomState random,
                                             net.minecraft.world.level.biome.BiomeManager biomes,
                                             net.minecraft.world.level.StructureManager structures,
                                             net.minecraft.world.level.chunk.ChunkAccess chunk, CallbackInfo ci) {
        if (!com.github.xandergos.terraindiffusionmc.world.WorldCaves.on()
                || !com.github.xandergos.terraindiffusionmc.world.SeaLevelShift.isOurs((NoiseBasedChunkGenerator) (Object) this)) return;
        com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveCarver.carve(chunk);
        ci.cancel();
    }

    /** The caves take a while to work out: that begins with the first chunk near them, not when it is dug. */
    @Inject(method = "fillFromNoise", at = @At("HEAD"))
    private void terrainDiffusion$cavesAhead(net.minecraft.world.level.levelgen.blending.Blender blender,
                                             net.minecraft.world.level.levelgen.RandomState random,
                                             net.minecraft.world.level.StructureManager structures,
                                             net.minecraft.world.level.chunk.ChunkAccess chunk,
                                             CallbackInfoReturnable<java.util.concurrent.CompletableFuture<net.minecraft.world.level.chunk.ChunkAccess>> cir) {
        if (com.github.xandergos.terraindiffusionmc.world.SeaLevelShift.isOurs((NoiseBasedChunkGenerator) (Object) this)) {
            com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveCarver.ahead(chunk);
        }
    }

    /** Before the surface rules: take loose blocks off eroded cliff faces (see {@link com.github.xandergos.terraindiffusionmc.worldgen.LooseBlocks}). */
    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
            at = @At("HEAD"))
    private void terrainDiffusion$looseBlocks(net.minecraft.server.level.WorldGenRegion region,
                                              net.minecraft.world.level.StructureManager structures,
                                              net.minecraft.world.level.levelgen.RandomState random,
                                              net.minecraft.world.level.chunk.ChunkAccess chunk, CallbackInfo ci) {
        // (the Nether and other mods' dimensions use this generator too: their ground is not this terrain)
        if (com.github.xandergos.terraindiffusionmc.world.SeaLevelShift.isOurs((NoiseBasedChunkGenerator) (Object) this)) {
            com.github.xandergos.terraindiffusionmc.worldgen.LooseBlocks.clean(chunk);
        }
    }
}
