package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Climate sun (WP2 S0): while an entity ticks, day/night questions answer for its own position. */
@Mixin(ServerLevel.class)
public abstract class EntityTickSunContextMixin {
    @Unique
    private static final ThreadLocal<BlockPos> TERRAIN_DIFFUSION$PREV = new ThreadLocal<>();

    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void terrainDiffusion$enter(Entity entity, CallbackInfo ci) {
        TERRAIN_DIFFUSION$PREV.set(LocalSun.withContext(entity.blockPosition()));
    }

    @Inject(method = "tickNonPassenger", at = @At("RETURN"))
    private void terrainDiffusion$leave(Entity entity, CallbackInfo ci) {
        LocalSun.restoreContext(TERRAIN_DIFFUSION$PREV.get());
        TERRAIN_DIFFUSION$PREV.remove();
    }
}
