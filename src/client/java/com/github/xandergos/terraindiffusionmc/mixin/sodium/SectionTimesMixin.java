package com.github.xandergos.terraindiffusionmc.mixin.sodium;

import com.github.xandergos.terraindiffusionmc.client.cubic.SectionWindow;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Sodium's buffer on the graphics card with a time for every section is made for those it knows, not for the whole height of a tall world (it grows by itself if need be). */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager", remap = false)
public abstract class SectionTimesMixin {
    @ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getMaxSectionY()I", remap = false), remap = false)
    private int td$fewer(int top, @Local(argsOnly = true) ClientLevel level, @Local(argsOnly = true) int renderDistance) {
        return WidePos.on ? Math.min(top, level.getMinSectionY() + SectionWindow.most(renderDistance) - 1) : top;
    }
}
