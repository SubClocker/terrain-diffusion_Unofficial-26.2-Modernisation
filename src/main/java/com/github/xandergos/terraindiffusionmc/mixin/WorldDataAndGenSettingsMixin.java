package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.storage.LevelDataAndDimensions;
import net.minecraft.world.level.storage.WorldData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Every way to a running world, made or opened, in a window or on a server, puts what goes into {@code level.dat} together with the world's
 * dimensions here, before the first is written: from here on {@code level.dat} knows whether it belongs to a 1:1 world.
 */
@Mixin(LevelDataAndDimensions.WorldDataAndGenSettings.class)
public abstract class WorldDataAndGenSettingsMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void terrainDiffusionMc$trueSize(WorldData data, WorldGenSettings settings, CallbackInfo ci) {
        if (data instanceof TrueSize.LevelData level) level.terrainDiffusionMc$setTrueSize(TrueSize.is(settings));
    }
}
