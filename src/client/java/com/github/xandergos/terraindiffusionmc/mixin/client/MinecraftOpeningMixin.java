package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.world.Opening;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import com.mojang.blaze3d.platform.Window;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The window's close button while a world is opened: the game looks at it only once the world is open. The search for the
 * place to start at ends at once, so the world is open, and closed again, a moment later.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftOpeningMixin {
    @Shadow
    @Final
    private Window window;
    @Shadow
    @Nullable
    private IntegratedServer singleplayerServer;

    @Shadow
    public abstract void stop();

    @Inject(method = "doWorldLoad", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;renderFrame(Z)V"))
    private void terrainDiffusionMc$closeButton(CallbackInfo ci) {
        if (!this.window.shouldClose() || this.singleplayerServer == null) return;
        Opening.stop(this.singleplayerServer);
        this.stop();
    }
}
