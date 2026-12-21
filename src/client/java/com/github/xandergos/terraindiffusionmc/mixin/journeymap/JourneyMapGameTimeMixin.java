package com.github.xandergos.terraindiffusionmc.mixin.journeymap;

import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * JourneyMap's minimap "game time" and "day" info slots ({@code journeymap.client.data.WorldData}, e.g.
 * "09:56:00 Sunset": JourneyMap shows the minutes and seconds of the 20-minute day since 06:00, or with "offset" the
 * same from midnight) with the climate sun: they count from the local solar clock where the player stands (the
 * overworld clock plus the longitude's offset on a planet world, {@link LocalSun#localClock}), the day is the local
 * day, and
 * the Sunrise / Day / Sunset / Night label comes from the local sun (its tick on vanilla's day timeline,
 * {@link LocalSun#localTicks}), not from fixed hours. Without the climate sun nothing changes. Optional: applied only
 * when JourneyMap is installed, and a changed JourneyMap only loses this (no injection is required).
 */
@Mixin(targets = "journeymap.client.data.WorldData", remap = false)
public abstract class JourneyMapGameTimeMixin {
    @org.spongepowered.asm.mixin.Unique
    private static long terrainDiffusion$local(ClientLevel level, long clock) {
        Minecraft mc = Minecraft.getInstance();
        if (level == null || mc.player == null || !LocalSun.active(level)) return clock;
        return LocalSun.localClock(level, mc.player.getX(), clock);
    }

    @Redirect(method = {"getGameTime", "getRealGameTime", "getDay"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getDefaultClockTime()J"), remap = false, require = 0)
    private static long terrainDiffusion$defaultClock(ClientLevel level) {
        return terrainDiffusion$local(level, level.getDefaultClockTime());
    }

    @Redirect(method = {"getGameTime", "getRealGameTime", "getDay"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getOverworldClockTime()J"), remap = false, require = 0)
    private static long terrainDiffusion$overworldClock(ClientLevel level) {
        return terrainDiffusion$local(level, level.getOverworldClockTime());
    }

    /** The label's tick: where the local sun stands on vanilla's day (12000-13800 Sunset, 22200-24000 Sunrise...). */
    @ModifyArg(method = {"getGameTime", "getRealGameTime"}, at = @At(value = "INVOKE",
            target = "Ljourneymap/client/data/WorldData;getContextTime(J)Ljava/lang/String;"), remap = false, require = 0)
    private static long terrainDiffusion$label(long tick) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || !LocalSun.active(level)) return tick;
        Vec3 p = mc.player.position();
        return Math.floorMod(LocalSun.localTicks(level, level.getOverworldClockTime(), p.x, p.z), 24000L);
    }
}
