package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.ClosingBrake;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * While a world of this mod is being closed, a chunk is turned into its stored form only when there is room for it: see
 * {@link ClosingBrake}. The light of all chunks stays where it is meanwhile: a chunk that goes takes along the light of the air
 * in its neighbours beside its blocks, on a thread of its own, and a neighbour that had to wait would be stored without it.
 * Not required, because other mods replace the way chunks are saved; the game then saves as they say.
 */
@Mixin(ChunkMap.class)
public class ChunkMapClosingMixin {
    @Shadow @Final private ServerLevel level;
    @Shadow @Final private AtomicInteger activeChunkWrites;
    @Unique private ClosingBrake terrainDiffusionMc$brake;

    @Unique
    private boolean terrainDiffusionMc$closing() {
        return level.getServer().isStopped() && SeaLevelShift.isOurs(level.getChunkSource().getGenerator());
    }

    @WrapOperation(method = "save", require = 0, at = @At(value = "INVOKE", target = "Ljava/util/concurrent/atomic/AtomicInteger;incrementAndGet()I"))
    private int terrainDiffusionMc$waitForRoom(AtomicInteger writes, Operation<Integer> original) {
        if (terrainDiffusionMc$closing()) {
            if (terrainDiffusionMc$brake == null) terrainDiffusionMc$brake = new ClosingBrake(activeChunkWrites::get);
            terrainDiffusionMc$brake.next();
        }
        return original.call(writes);
    }

    @WrapOperation(method = "save", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;handle(Ljava/util/function/BiFunction;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<?> terrainDiffusionMc$afterAFault(CompletableFuture<?> written, BiFunction<?, ?, ?> then, Operation<CompletableFuture<?>> original) {
        ClosingBrake brake = terrainDiffusionMc$brake;
        if (brake != null) written.whenComplete((done, fault) -> {
            if (fault != null) brake.letGo("a chunk could not be written");
        });
        return original.call(written, then);
    }

    @WrapOperation(method = "lambda$scheduleUnload$0", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ThreadedLevelLightEngine;updateChunkStatus(Lnet/minecraft/world/level/ChunkPos;)V"))
    private void terrainDiffusionMc$keepLight(ThreadedLevelLightEngine light, ChunkPos chunk, Operation<Void> original) {
        if (!terrainDiffusionMc$closing()) original.call(light, chunk);
    }
}
