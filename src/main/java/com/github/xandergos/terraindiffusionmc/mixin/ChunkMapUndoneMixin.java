package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Chunks that lack something because the server stops are not saved: see {@link LeftUndone}. */
@Mixin(ChunkMap.class)
public class ChunkMapUndoneMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @Inject(method = "save(Lnet/minecraft/world/level/chunk/ChunkAccess;)Z", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$notHalfDone(ChunkAccess chunk, CallbackInfoReturnable<Boolean> cir) {
        if (LeftUndone.is(this.level, chunk.getPos())) cir.setReturnValue(false);
    }
}
