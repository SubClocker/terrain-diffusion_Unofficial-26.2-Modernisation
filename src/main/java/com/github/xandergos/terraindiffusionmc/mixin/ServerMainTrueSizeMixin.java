package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.Main;
import net.minecraft.server.WorldStem;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A server without a window makes a 1:1 world where {@code server.properties} asks for one, and nobody asked whether it can be played there. It ends here with the
 * sentence in its log, as it does by itself at a world of another version, before anything of the world is written.
 */
@Mixin(Main.class)
public abstract class ServerMainTrueSizeMixin {
    @Inject(method = "main", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/WorldStem;registries()Lnet/minecraft/core/LayeredRegistryAccess;", ordinal = 0), cancellable = true)
    private static void terrainDiffusionMc$refuse(String[] args, CallbackInfo ci, @Local WorldStem world, @Local LevelStorageSource.LevelStorageAccess folder) {
        if (TrueSize.obstacle() == null || !TrueSize.is(world.worldDataAndGenSettings().genSettings())) return;
        LoggerFactory.getLogger("terrain-diffusion-mc").error(TrueSize.refusal(folder.hasWorldData()).getString());
        world.close();
        ci.cancel();
    }
}
