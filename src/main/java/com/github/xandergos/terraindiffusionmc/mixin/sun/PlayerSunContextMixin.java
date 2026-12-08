package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import com.mojang.datafixers.util.Either;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Climate sun (WP2 S0): getting into a bed asks whether it is dark at the bed (BedRule when_dark), not at the spawn.
 */
@Mixin(ServerPlayer.class)
public abstract class PlayerSunContextMixin {
    @Unique
    private BlockPos terrainDiffusion$prevContext;

    @Inject(method = "startSleepInBed", at = @At("HEAD"))
    private void terrainDiffusion$bedEnter(BlockPos pos, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
        terrainDiffusion$prevContext = LocalSun.withContext(pos);
    }

    @Inject(method = "startSleepInBed", at = @At("RETURN"))
    private void terrainDiffusion$bedLeave(BlockPos pos, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
        LocalSun.restoreContext(terrainDiffusion$prevContext);
        terrainDiffusion$prevContext = null;
    }
}
