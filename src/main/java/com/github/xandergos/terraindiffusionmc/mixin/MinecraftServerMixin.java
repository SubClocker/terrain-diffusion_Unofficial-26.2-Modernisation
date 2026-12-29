package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.pipeline.SpawnSelector;
import com.github.xandergos.terraindiffusionmc.world.Opening;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overrides vanilla's spawn-point search so that Terrain Diffusion worlds spawn
 * on land near the origin. Vanilla's default would often dump the player in the
 * ocean, since the AI terrain can produce large seas around (0, 0).
 *
 * <p>26.2 migration: the spawn API changed from
 * {@code ServerLevelData.setSpawnPoint(GlobalPos, float)} to
 * {@code MinecraftServer.setRespawnData(LevelData.RespawnData)}. The
 * {@code setInitialSpawn} static method still exists (private static) but now
 * takes a {@link LevelLoadListener} (renamed from {@code ChunkProgressListener}).
 *
 * <p>This mixin injects at the HEAD of {@code setInitialSpawn}, computes a land
 * spawn via {@link SpawnSelector#findSpawnBlockPos()}, sets it on the server via
 * {@link MinecraftServer#setRespawnData(LevelData.RespawnData)}, and cancels the
 * vanilla spawn search.
 */
@Mixin(MinecraftServer.class)
public class MinecraftServerMixin {

    @Inject(method = "setInitialSpawn", at = @At("HEAD"), cancellable = true)
    private static void terrainDiffusionMc$overrideWorldSpawn(ServerLevel world, ServerLevelData worldProperties,
                                                              boolean bonusChest, boolean debugWorld,
                                                              LevelLoadListener loadProgress, CallbackInfo ci) {
        // only where the ground is this terrain: superflat, default and other worlds keep vanilla's own search
        if (!world.dimension().equals(Level.OVERWORLD) || !SeaLevelShift.isOurs(world.getChunkSource().getGenerator())) {
            return;
        }

        MinecraftServer server = world.getServer();
        BlockPos spawnPos = Opening.search(server, SpawnSelector::findSpawnBlockPos);
        if (spawnPos == null) {   // told to stop meanwhile
            ci.cancel();
            return;
        }
        if (server != null) {
            // 26.2 spawn model: set respawn data (GlobalPos + angle) on the server.
            // RespawnData.of(dimensionKey, pos, yaw, pitch) replaces the old
            // ServerLevelData.setSpawnPoint(GlobalPos, float).
            LevelData.RespawnData respawnData = LevelData.RespawnData.of(
                    Level.OVERWORLD, spawnPos, 0.0F, 0.0F);
            server.setRespawnData(respawnData);
        }
        ci.cancel();
    }

    /** The search was given up: the world counts as new still, so the next time it is opened the place is looked for again. */
    @Inject(method = "createLevels", at = @At("RETURN"))
    private void terrainDiffusionMc$stillNew(CallbackInfo ci) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        if (Opening.gaveUp(server)) server.getWorldData().overworldData().setInitialized(false);
    }

    @Inject(method = "halt", at = @At("HEAD"))
    private void terrainDiffusionMc$stopSearch(boolean wait, CallbackInfo ci) {
        Opening.stop((MinecraftServer) (Object) this);
    }
}
