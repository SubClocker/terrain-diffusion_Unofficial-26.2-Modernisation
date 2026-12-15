package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.PlanetWrap;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Planet worlds: after each root entity's tick (players and vehicles included), wrap it over the edge it crossed; and
 * what is dropped, thrown or shot while already in the margin (not placed there by the generator) crosses too.
 */
@Mixin(value = ServerLevel.class, priority = 1100)
public abstract class PlanetEntityTickMixin {
    @Inject(method = "tickNonPassenger", at = @At("RETURN"))
    private void terrainDiffusion$planetWrap(Entity entity, CallbackInfo ci) {
        if (WorldPlanet.active()) PlanetWrap.afterTick((ServerLevel) (Object) this, entity);
    }

    @Inject(method = "addFreshEntity", at = @At("HEAD"))
    private void terrainDiffusion$planetFreshEntity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (WorldPlanet.active()) PlanetWrap.onFreshEntity((ServerLevel) (Object) this, entity);
    }
}
