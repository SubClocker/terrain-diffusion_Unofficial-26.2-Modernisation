package com.github.xandergos.terraindiffusionmc.mixin.sun;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.ArrayList;
import java.util.List;

/**
 * Climate sun (WP2 S0): when enough players sleep, the overworld clock skips to the latest of the sleepers' local
 * wake times (each at the bed's own latitude and, on a planet world, the bed's local solar time:
 * {@code LocalSun.wakeTick}), instead of to the vanilla wake marker. The clock stays one for everyone; only how far it
 * jumps changes.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelWakeSunMixin {
    @Redirect(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/clock/ServerClockManager;moveToTimeMarker(Lnet/minecraft/core/Holder;Lnet/minecraft/resources/ResourceKey;)Z"))
    private boolean terrainDiffusion$wakeAtLocalSunrise(ServerClockManager clocks, Holder<WorldClock> clock,
                                                        ResourceKey<ClockTimeMarker> marker) {
        ServerLevel self = (ServerLevel) (Object) this;
        if (!LocalSun.active(self) || !clock.is(WorldClocks.OVERWORLD.identifier())) return clocks.moveToTimeMarker(clock, marker);
        List<BlockPos> beds = new ArrayList<>();
        for (ServerPlayer p : self.players()) {
            if (p.isSleeping()) beds.add(p.getSleepingPos().orElse(p.blockPosition()));
        }
        long now = clocks.getTotalTicks(clock);
        if (beds.isEmpty()) return clocks.moveToTimeMarker(clock, marker);
        clocks.setTotalTicks(clock, LocalSun.wakeTick(self, now, beds));
        return true;
    }
}
