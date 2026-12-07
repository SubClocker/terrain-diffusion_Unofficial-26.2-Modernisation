package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.FireBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * FINAL_ATMOSPHERE §7.6, gap d: {@code FireBlock.tick} asks {@code ServerLevel.isRaining()} directly twice (26.2 bytecode
 * offsets 83 and 581: rain puts fire out, and fire spreads less in rain), so regional rain never reaches it. Under
 * {@code weather.physics=physical} both calls ask {@code WeatherService.rainingAt(level, pos)} instead; under the
 * default {@code legacy} the original call runs, as today. {@code require = 0}: a changed FireBlock only loses this.
 * The other direct {@code isRaining()} callers ({@code tickPrecipitation}, {@code tickThunder},
 * {@code Level.precipitationAt}) are redirected by ServerLevelWeatherMixin and LevelWeatherMixin.
 */
@Mixin(FireBlock.class)
public abstract class FireBlockWeatherMixin {
    @WrapOperation(method = "tick", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean terrainDiffusion$rainHere(ServerLevel level, Operation<Boolean> original,
                                              @Local(argsOnly = true) BlockPos pos) {
        if (WeatherService.governs(level) && WeatherService.onServerThread() && WeatherService.physicalWorld()) {
            return WeatherService.rainingAt(level, pos);
        }
        return original.call(level);
    }
}
