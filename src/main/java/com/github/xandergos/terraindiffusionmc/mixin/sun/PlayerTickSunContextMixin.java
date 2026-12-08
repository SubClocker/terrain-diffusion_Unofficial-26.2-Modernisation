package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Climate sun (WP2 S0): a sleeping player is woken when the sun rises over the player's own bed (Player.tick asks the
 * bed rule), so players' ticks answer day/night questions for their own position.
 */
@Mixin(Player.class)
public abstract class PlayerTickSunContextMixin {
    @Unique
    private BlockPos terrainDiffusion$prevTickContext;

    @Inject(method = "tick", at = @At("HEAD"))
    private void terrainDiffusion$tickEnter(CallbackInfo ci) {
        Player self = (Player) (Object) this;
        terrainDiffusion$prevTickContext = self.level().isClientSide() ? LocalSun.context()
                : LocalSun.withContext(self.blockPosition());
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void terrainDiffusion$tickLeave(CallbackInfo ci) {
        Player self = (Player) (Object) this;
        if (!self.level().isClientSide()) LocalSun.restoreContext(terrainDiffusion$prevTickContext);
        terrainDiffusion$prevTickContext = null;
    }
}
