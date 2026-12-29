package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The server's light engine hears of a tall column without its buried rock. */
@Mixin(ThreadedLevelLightEngine.class)
public abstract class ServerLightTallMixin extends LevelLightEngine {
    private ServerLightTallMixin(LightChunkGetter columns, boolean block, boolean sky) {
        super(columns, block, sky);
    }

    @Inject(method = "lambda$initializeLight$0", at = @At("HEAD"), cancellable = true)
    private void td$report(ChunkAccess chunk, ChunkPos pos, CallbackInfo ci) {
        if (chunk.getSectionsCount() <= SharedSection.GAME_MOST) return;
        for (SectionPos p : BuriedRock.column(this, chunk)) super.updateSectionStatus(p, false);
        ci.cancel();
    }
}
