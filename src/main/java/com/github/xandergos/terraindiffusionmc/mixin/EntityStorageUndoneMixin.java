package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.LeftUndone;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.ChunkEntities;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The creatures of a chunk that is made anew the next time ({@link LeftUndone}) come with it again. */
@Mixin(EntityStorage.class)
public class EntityStorageUndoneMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @Inject(method = "storeEntities", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$withItsChunk(ChunkEntities<Entity> entities, CallbackInfo ci) {
        if (LeftUndone.refused(this.level, entities.getPos())) ci.cancel();
    }
}
