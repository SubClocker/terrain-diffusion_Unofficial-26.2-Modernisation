package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.PlanetWrap;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Planet worlds: nothing spawns in the margin past an edge (a copy of the ground on the other side): its mobs would
 * wrap over and double the ones of the real place.
 */
@Mixin(NaturalSpawner.class)
public abstract class PlanetSpawnMixin {
    @Inject(method = "spawnForChunk", at = @At("HEAD"), cancellable = true)
    private static void terrainDiffusion$noSpawnInMargin(ServerLevel level, LevelChunk chunk,
                                                         NaturalSpawner.SpawnState state, List<MobCategory> categories,
                                                         CallbackInfo ci) {
        ChunkPos p = chunk.getPos();
        if (PlanetWrap.chunkInMargin(level, p.x(), p.z())) ci.cancel();
    }

    @Inject(method = "spawnMobsForChunkGeneration", at = @At("HEAD"), cancellable = true)
    private static void terrainDiffusion$noGenSpawnInMargin(ServerLevelAccessor level, Holder<Biome> biome,
                                                            ChunkPos pos, RandomSource random, CallbackInfo ci) {
        if (PlanetWrap.chunkInMargin(level.getLevel(), pos.x(), pos.z())) ci.cancel();
    }
}
