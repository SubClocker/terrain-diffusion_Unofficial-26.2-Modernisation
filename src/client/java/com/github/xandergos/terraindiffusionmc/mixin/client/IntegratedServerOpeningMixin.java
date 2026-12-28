package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.world.Opening;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Before it stops, the game waits for a turn of the server's thread, which may still be looking for the place to start at. */
@Mixin(IntegratedServer.class)
public class IntegratedServerOpeningMixin {
    @Inject(method = "halt", at = @At("HEAD"))
    private void terrainDiffusionMc$stopSearch(boolean wait, CallbackInfo ci) {
        Opening.stop((IntegratedServer) (Object) this);
    }
}
