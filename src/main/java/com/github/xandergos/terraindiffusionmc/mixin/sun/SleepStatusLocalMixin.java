package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Climate sun and time zones: the sleeping rule ({@code playersSleepingPercentage}) counts only the players who could
 * sleep. A player who is awake under a bright local sky (day where they stand: another time zone, or a longer day at
 * another latitude) cannot lie down, so they are left out of the count like a spectator instead of blocking the night
 * for everyone; once their own sky darkens they count again (the count is refreshed whenever someone lies down, gets up,
 * joins or leaves). The skip itself goes to the sleepers' local wake time ({@code ServerLevelWakeSunMixin}).
 */
@Mixin(SleepStatus.class)
public abstract class SleepStatusLocalMixin {
    @Redirect(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"))
    private boolean terrainDiffusion$notCounted(ServerPlayer player) {
        if (player.isSpectator()) return true;
        Level level = player.level();
        return LocalSun.active(level) && !player.isSleeping() && LocalSun.brightAt(level, player.blockPosition());
    }
}
