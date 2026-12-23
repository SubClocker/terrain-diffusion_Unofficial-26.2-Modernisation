package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A chunk keeps its mark ({@link LeftUndone}) when it is finished while the server stops. */
@Mixin(LevelChunk.class)
public class LevelChunkUndoneMixin {
    @Inject(method = "<init>(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ProtoChunk;Lnet/minecraft/world/level/chunk/LevelChunk$PostLoadProcessor;)V", at = @At("TAIL"))
    private void terrainDiffusionMc$keepMark(ServerLevel level, ProtoChunk made, LevelChunk.PostLoadProcessor postLoad, CallbackInfo ci) {
        if (((LeftUndone.Mark) made).terrainDiffusionMc$undone()) ((LeftUndone.Mark) this).terrainDiffusionMc$undone(true);
    }
}
