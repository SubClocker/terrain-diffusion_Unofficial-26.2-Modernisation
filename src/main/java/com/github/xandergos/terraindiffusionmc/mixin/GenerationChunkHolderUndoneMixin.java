package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.GenerationChunkHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/** A chunk left undone ({@link LeftUndone}) counts as one that is not loaded any more, not as a crash. */
@Mixin(GenerationChunkHolder.class)
public class GenerationChunkHolderUndoneMixin {
    @WrapOperation(method = "applyStep", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;handle(Ljava/util/function/BiFunction;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Object> terrainDiffusionMc$undone(CompletableFuture<Object> step, BiFunction<Object, Throwable, Object> then,
                                                                Operation<CompletableFuture<Object>> original) {
        BiFunction<Object, Throwable, Object> both = (chunk, e) -> LeftUndone.unwanted(e) ? GenerationChunkHolder.UNLOADED_CHUNK : then.apply(chunk, e);
        return original.call(step, both);
    }
}
