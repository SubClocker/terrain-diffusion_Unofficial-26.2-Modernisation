package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * While the server stops, a chunk may never be finished ({@link LeftUndone}). Should something still ask for one on the
 * server's thread, it is given empty air instead of waiting for ever; that air belongs to no world and is not saved.
 *
 * <p>The mod Lithium has its own {@code getChunk}, which waits in a method {@code getChunkBlocking}. So this comes after it, and
 * looks for the wait in either.
 */
@Mixin(value = ServerChunkCache.class, priority = 1500)
public abstract class ServerChunkCacheUndoneMixin {
    @Shadow
    @Final
    private ServerLevel level;
    @Shadow
    @Final
    private Thread mainThread;

    @Shadow
    private ChunkHolder getVisibleChunkIfPresent(long pos) {
        throw new AssertionError();
    }

    @ModifyArg(method = {"getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", "getChunkFuture", "getChunkBlocking"}, require = 2,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V"))
    private BooleanSupplier terrainDiffusionMc$notForEver(BooleanSupplier done, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z) {
        return () -> done.getAsBoolean() || terrainDiffusionMc$never(ChunkPos.pack(x, z));
    }

    /** Whether nobody makes this chunk any more. */
    private boolean terrainDiffusionMc$never(long pos) {
        if (!LocalTerrainProvider.worldDropped()) return false;
        ChunkHolder h = getVisibleChunkIfPresent(pos);
        return h != null && ((GenerationChunkHolderAccessor) h).terrainDiffusionMc$task().get() == null;
    }

    @WrapOperation(method = {"getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", "getChunkBlocking"},
            at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;join()Ljava/lang/Object;"))
    private Object terrainDiffusionMc$air(CompletableFuture<?> chunk, Operation<Object> original, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z) {
        if (chunk.isDone() || Thread.currentThread() != this.mainThread || !LocalTerrainProvider.worldDropped()) return original.call(chunk);
        return ChunkResult.of(new EmptyLevelChunk(this.level, new ChunkPos(x, z), this.level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS)));
    }
}
