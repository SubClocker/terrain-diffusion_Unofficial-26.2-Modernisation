package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.weather.WindHazards;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Wind hazards (#74): boats on open water drift with a strong wind (on the side that simulates the boat). */
@Mixin(AbstractBoat.class)
public abstract class AbstractBoatWindMixin {
    @Shadow
    private AbstractBoat.Status status;

    @Unique
    private WindHazards.Cache terrainDiffusion$wind;

    @Inject(method = "floatBoat", at = @At("TAIL"))
    private void terrainDiffusion$windDrift(CallbackInfo ci) {
        AbstractBoat self = (AbstractBoat) (Object) this;
        if (status != AbstractBoat.Status.IN_WATER || !WindHazards.active(self.level())) return;
        if (terrainDiffusion$wind == null) terrainDiffusion$wind = new WindHazards.Cache();
        WindHazards.boat(self, terrainDiffusion$wind);
    }
}
