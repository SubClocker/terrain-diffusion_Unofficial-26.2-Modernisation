package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.SunWorld;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.CompletableFuture;

/** The first moment at which the game knows where a player will arrive: the sun of that place is worked out from here on. */
@Mixin(targets = "net.minecraft.server.network.config.PrepareSpawnTask$Preparing")
public abstract class PrepareSpawnSunMixin {
    @Shadow
    @Final
    private ServerLevel spawnLevel;
    @Shadow
    @Final
    private CompletableFuture<Vec3> spawnPosition;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void terrainDiffusion$sunAhead(CallbackInfo ci) {
        SunWorld.ahead(spawnLevel, spawnPosition);
    }
}
