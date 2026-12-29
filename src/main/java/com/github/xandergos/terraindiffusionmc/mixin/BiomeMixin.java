package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.RiverIce;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherRuntime;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.weather.WorldHooks;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiomeMembership;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Altitude and precipitation tweaks for tall Terrain Diffusion worlds.
 *
 * <ul>
 *   <li>For the mod's own biomes, vanilla's altitude cooling is switched off:
 *   the classifier already picks alpine, subalpine and glacier biomes from
 *   elevation and a real lapse rate, so cooling a second time would bury
 *   temperate valleys and mid slopes in snow. Snow, ice and rain then follow
 *   the biome's own temperature (including the {@code frozen} modifier).</li>
 *   <li>For every other biome the old behaviour stays: biomes with a base
 *   temperature of at least 0.15 get rain rather than altitude snow.</li>
 *   <li>While regional weather (see {@code WeatherService}) runs, the mod's biomes take their
 *   temperature from the real air temperature with the season: snow falls and water freezes at
 *   about 1 degC and below, so winters bring snow where they are cold and the snow line agrees with
 *   the weather display. Permanent ice and sea ice are never warmer than the air. Still water freezes
 *   only on cold days (a day's mean of -2 degC or a hard frost).</li>
 *   <li>Under {@code weather.physics=physical} (FINAL_ATMOSPHERE §7.6; dormant under the default {@code legacy}):
 *   the mod's biomes take {@code Thermo.mcTemperature(Tw)} at the position (server: {@code mcTemperature(pos)};
 *   client: the client hooks when they know it), precipitation follows the physics' type even in biomes without
 *   precipitation, and still water freezes where {@code iceAt} says.</li>
 * </ul>
 * Verified against 26.2: {@code private float getHeightAdjustedTemperature(BlockPos, int)},
 * {@code private float getTemperature(BlockPos, int)}
 * and {@code public Biome.Precipitation getPrecipitationAt(BlockPos, int)}.
 */
@Mixin(value = Biome.class, priority = 1500)   // (after Lithium, which puts its own getTemperature in the place of the game's)
public abstract class BiomeMixin {
    private static final int LOW_ALTITUDE_Y = -2048;

    @Shadow
    public abstract float getBaseTemperature();

    @Shadow
    public abstract boolean hasPrecipitation();

    /**
     * For the mod's biomes, evaluate the temperature as if at a low altitude:
     * the temperature modifier (frozen oceans) still applies, the lapse rate does not.
     */
    @ModifyVariable(method = "getHeightAdjustedTemperature", at = @At("HEAD"), argsOnly = true)
    private BlockPos terrainDiffusion$noAltitudeCooling(BlockPos pos) {
        if (TDBiomeMembership.contains((Biome) (Object) this)) {
            return new BlockPos(pos.getX(), LOW_ALTITUDE_Y, pos.getZ());
        }
        return pos;
    }

    /**
     * Today's weather and season set the snow line of the mod's biomes (on the server for snow
     * cover and ice, from the air temperature at the block; on the client for whether the player
     * sees rain or snow, from the temperature where the player stands; never during world
     * generation). Added after the per-position cache, so cached values stay the climate's own.
     */
    @Inject(method = "getTemperature", at = @At("RETURN"), cancellable = true)
    private void terrainDiffusion$weather(BlockPos pos, int seaLevel, CallbackInfoReturnable<Float> cir) {
        boolean server = WeatherService.onServerThread();
        if (!server && !ClientWeather.onClientThread()) return;
        Biome self = (Biome) (Object) this;
        if (!TDBiomeMembership.contains(self)) return;
        if (server && WeatherService.physicalWorld()) {
            float t = WeatherService.mcTemperature(pos);
            if (!Float.isNaN(t)) {
                cir.setReturnValue(t);
                return;
            }
            // not known there (an unloaded chunk): the seasons' rule below, not vanilla's climate value
        }
        if (!server) {
            // NaN unless a physical regional view (source <= 2) feeds the client: legacy falls through to the seasons.
            float t = WeatherRuntime.client().mcTemperature(pos.getX(), pos.getY(), pos.getZ());
            if (!Float.isNaN(t)) {
                cir.setReturnValue(t);
                return;
            }
        }
        float vanilla = cir.getReturnValueF();
        float value;
        if (server) {
            value = WeatherService.weatherMcTemperature(self, pos, vanilla);
        } else {
            value = WeatherService.combineMc(self, ClientWeather.mcTemperature(), vanilla, ClientWeather.temperatureShift());
        }
        if (value != vanilla) cir.setReturnValue(value);
    }

    /**
     * Lakes and rivers of the mod's biomes freeze only on a cold day (mean at or below -2 degC) or in a hard frost
     * ({@link WeatherService#mayFreezeAt}); a frosty night in a mild winter lets snow fall but leaves the water open.
     * The salt water of a sea that has no ice in winter never does. Vanilla's own test (air below the snow line) still applies after this.
     */
    @Inject(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z",
            at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$freezeOnColdDays(LevelReader level, BlockPos pos, boolean checkNeighbors,
                                                    CallbackInfoReturnable<Boolean> cir) {
        if (!WeatherService.onServerThread() || WeatherService.physicalWorld()) return;   // physical: iceAt decides
        Biome self = (Biome) (Object) this;
        if (!TDBiomeMembership.contains(self) || self.getBaseTemperature() <= 0f || TDBiomeMembership.isSeaIce(self)) return;
        if (TDBiomeMembership.isOpenSea(self) || !WeatherService.mayFreezeAt(pos)) cir.setReturnValue(false);
    }

    /** Fast water never freezes ({@link RiverIce}), nor does that of a hot spring: when the world is made ({@code freeze_top_layer}) and in play, legacy and physical weather alike. */
    @Inject(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z",
            at = @At("RETURN"), cancellable = true)
    private void terrainDiffusion$fastWaterStaysOpen(LevelReader level, BlockPos pos, boolean checkNeighbors,
                                                     CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() || !TDBiomeMembership.contains((Biome) (Object) this)) return;
        if (RiverIce.at(level, pos) != RiverIce.State.MAY_FREEZE
                || com.github.xandergos.terraindiffusionmc.pipeline.HotSprings.warmth(pos.getX(), pos.getZ()) > 0) cir.setReturnValue(false);
    }

    @Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
    private void preventHighAltitudeSnow(BlockPos pos, int seaLevel, CallbackInfoReturnable<Biome.Precipitation> cir) {
        if (TDBiomeMembership.contains((Biome) (Object) this)) {
            int type = WeatherService.precipTypeAt(pos);   // -1 unless weather.physics=physical on the server thread
            if (type >= 0) {
                cir.setReturnValue(WorldHooks.precipitation(type));
                return;
            }
        }
        if (!this.hasPrecipitation()) {
            cir.setReturnValue(Biome.Precipitation.NONE);
            return;
        }
        if (TDBiomeMembership.contains((Biome) (Object) this)) {
            return;  // vanilla now sees the un-cooled temperature, so let it decide rain vs snow
        }
        // Base temperature >= 0.15 means this is NOT a snowy biome.
        if (this.getBaseTemperature() >= 0.15F) {
            cir.setReturnValue(Biome.Precipitation.RAIN);
        }
    }

    /**
     * Under the physics, still water freezes where {@code iceAt} says (vanilla's light, height and edge rules stay). A
     * MixinExtras wrapper, not a redirect, so it chains with other mods' hooks on the same call (season and climate mods
     * target it), and optional: dormant under {@code weather.physics=legacy}, it must never stop the game from starting.
     */
    @WrapOperation(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;warmEnoughToRain(Lnet/minecraft/core/BlockPos;I)Z"))
    private boolean terrainDiffusion$iceAt(Biome self, BlockPos pos, int seaLevel, Operation<Boolean> original) {
        if (WeatherService.onServerThread() && WeatherService.physicalWorld()) return !WeatherService.iceAt(pos);
        return original.call(self, pos, seaLevel);
    }
}
