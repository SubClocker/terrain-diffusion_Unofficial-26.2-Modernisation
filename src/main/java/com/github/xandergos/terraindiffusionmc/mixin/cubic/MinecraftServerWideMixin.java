package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.server.MinecraftServer;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every server start sets the packing, wide or not, before its first level exists. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerWideMixin {
    @Inject(method = "loadLevel", at = @At("HEAD"))
    private void td$choosePacking(CallbackInfo ci) {
        SharedSection.forget();
        WidePos.on = WidePos.needed(((MinecraftServer) (Object) this).getWorldGenSettings().dimensions().dimensions().values());
        LoggerFactory.getLogger("terrain-diffusion-mc").info("Block positions are packed {}", WidePos.on ? "wide: a world of up to " + WidePos.HEIGHT + " blocks" : "as usual");
    }
}
