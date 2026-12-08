package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.weather.WindHazards;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Wind hazards (#74, opt-in {@code wind_hazards.items}): dropped items blow about in gales (server only). */
@Mixin(ItemEntity.class)
public abstract class ItemEntityWindMixin {
    @Unique
    private WindHazards.Cache terrainDiffusion$wind;

    @Inject(method = "tick", at = @At("HEAD"))
    private void terrainDiffusion$windBlow(CallbackInfo ci) {
        if (!WindHazards.ACTIVE_SERVER) return;
        ItemEntity self = (ItemEntity) (Object) this;
        if (self.level().isClientSide()) return;
        if (terrainDiffusion$wind == null) terrainDiffusion$wind = new WindHazards.Cache();
        WindHazards.item(self, terrainDiffusion$wind);
    }
}
