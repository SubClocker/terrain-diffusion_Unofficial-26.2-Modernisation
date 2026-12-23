package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The client's light engine hears of a tall column without its buried rock. */
@Mixin(ClientPacketListener.class)
public abstract class ClientLightTallMixin {
    @Inject(method = "enableChunkLight", at = @At("HEAD"))
    private void td$report(LevelChunk chunk, int x, int z, CallbackInfo ci) {
        if (chunk.getSectionsCount() <= SharedSection.GAME_MOST) return;
        LevelLightEngine light = chunk.getLevel().getChunkSource().getLightEngine();
        for (SectionPos p : BuriedRock.column(light, chunk)) light.updateSectionStatus(p, false);
    }

    @WrapOperation(method = "enableChunkLight", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;updateSectionStatus(Lnet/minecraft/core/SectionPos;Z)V"))
    private void td$done(LevelLightEngine light, SectionPos pos, boolean empty, Operation<Void> op, @Local(argsOnly = true) LevelChunk chunk) {
        if (empty || chunk.getSectionsCount() <= SharedSection.GAME_MOST) op.call(light, pos, empty);
    }
}
