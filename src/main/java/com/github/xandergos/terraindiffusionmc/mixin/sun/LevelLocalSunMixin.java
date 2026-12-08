package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Climate sun (WP2 S0): the sky darkening of light tests and day/night questions is local.
 * <ul>
 *   <li>{@code getMaxLocalRawBrightness(pos)} and {@code getEffectiveSkyBrightness(pos)} (mob spawning, saplings,
 *   slimes, bats, daylight sensors, light predicates) use the darkening at pos, 15 − SKY_LIGHT_LEVEL(pos).</li>
 *   <li>{@code isBrightOutside()} answers for the context position of this thread (the entity being ticked, the bed
 *   being used), else for the world spawn (the level-wide value).</li>
 * </ul>
 */
@Mixin(Level.class)
public abstract class LevelLocalSunMixin implements LevelReader {
    @Override
    public int getMaxLocalRawBrightness(BlockPos pos) {
        Level self = (Level) (Object) this;
        int darken = LocalSun.active(self) ? LocalSun.skyDarken(self, pos) : self.getSkyDarken();
        return self.getMaxLocalRawBrightness(pos, darken);
    }

    @Override
    public int getEffectiveSkyBrightness(BlockPos pos) {
        Level self = (Level) (Object) this;
        int darken = LocalSun.active(self) ? LocalSun.skyDarken(self, pos) : self.getSkyDarken();
        return self.getBrightness(LightLayer.SKY, pos) - darken;
    }

    @Inject(method = "isBrightOutside", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$localBright(CallbackInfoReturnable<Boolean> cir) {
        Level self = (Level) (Object) this;
        BlockPos ctx = LocalSun.context();
        if (ctx != null && LocalSun.active(self)) cir.setReturnValue(LocalSun.brightAt(self, ctx));
    }
}
