package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.body.BodyEffectsApplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Body temperature (#70): natural healing is slower at the cold and heat stages. Undoes some ticks of the healing
 * timer, so it runs at the stage's rate; only when well fed (food 18+) and hurt, so starvation is untouched.
 */
@Mixin(FoodData.class)
public abstract class FoodDataBodyMixin {
    @Shadow
    private int tickTimer;

    @Shadow
    public abstract int getFoodLevel();

    @Inject(method = "tick", at = @At("HEAD"))
    private void terrainDiffusion$bodyRegen(ServerPlayer player, CallbackInfo ci) {
        if (getFoodLevel() >= 18 && player.isHurt()) tickTimer -= BodyEffectsApplier.regenSkip(player);
    }
}
