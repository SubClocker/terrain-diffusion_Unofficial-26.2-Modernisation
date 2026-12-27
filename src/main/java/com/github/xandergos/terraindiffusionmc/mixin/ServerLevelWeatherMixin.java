package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.RiverIce;
import com.github.xandergos.terraindiffusionmc.weather.WeatherConfig;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiomeMembership;
import com.github.xandergos.terraindiffusionmc.weather.WorldHooks;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Regional weather on the server: snow settles and lightning strikes where the weather of that
 * place calls for it, and vanilla's world-wide weather cycle is set aside (a {@code /weather}
 * command still applies everywhere for its duration). Snow and ice the seasons brought melt again
 * where it is warm ({@link #terrainDiffusion$thaw}). Verified against 26.2:
 * {@code public void tickPrecipitation(BlockPos)}, {@code public void tickThunder(LevelChunk)} and
 * {@code private void advanceWeatherCycle()}.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelWeatherMixin {
    /** Under {@code weather.physics=physical}: snow layers follow the snow depth, ice the physics (§7.6). Dormant otherwise. */
    @Inject(method = "tickPrecipitation", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$physicalPrecipitation(BlockPos pos, CallbackInfo ci) {
        if (WorldHooks.tickPrecipitation((ServerLevel) (Object) this, pos)) ci.cancel();
    }

    @Redirect(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean terrainDiffusion$snowHere(ServerLevel self, BlockPos pos) {
        if (WeatherService.governs(self)) return WeatherService.rainingAt(self, pos);
        return self.isRaining();
    }

    /** Air temperature (degC) at and above which snow layers and ice melt: 2 K above the snow line. */
    private static final float THAW_C = WeatherService.SNOW_LINE_C + 2f;

    /**
     * Thaw: vanilla only melts snow and ice by block light, so winter snow and lake ice would stay all year. Where the
     * air at the ground is at least {@link #THAW_C}, the column vanilla picks for snowfall loses one snow layer, or its
     * ice (what freezing made) turns back to water once the day's mean is above 0 degC as well. Same columns, same rate as
     * snowfall: no extra block scans. Only the mod's biomes that are neither permanent ice nor sea ice, only plain snow
     * layers, and only plain ice lying on water or beside it (as freezing makes it): ice a player set on dry ground stays.
     */
    @Inject(method = "tickPrecipitation", at = @At("HEAD"))
    private void terrainDiffusion$thaw(BlockPos pos, CallbackInfo ci) {
        ServerLevel self = (ServerLevel) (Object) this;
        if (!WeatherService.governs(self) || !WeatherService.onServerThread()) return;
        BlockPos top = self.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos);
        BlockPos below = top.below();
        Biome biome = self.getBiome(top).value();
        BlockPos ice = self.getBlockState(below).is(Blocks.SNOW) ? below.below() : below;
        if (self.getBlockState(ice).is(Blocks.ICE) && TDBiomeMembership.contains(biome) && onWater(self, ice)
                && RiverIce.at(self, ice) == RiverIce.State.STAYS_OPEN) {
            // a river too fast for ice, frozen by an earlier version: it opens in any frost
            if (ice != below) self.setBlockAndUpdate(below, Blocks.AIR.defaultBlockState());
            self.setBlockAndUpdate(ice, Blocks.WATER.defaultBlockState());
            return;
        }
        if (biome.getBaseTemperature() <= 0f || !TDBiomeMembership.contains(biome) || TDBiomeMembership.isSeaIce(biome)) return;
        float t = WeatherService.temperatureAt(top);
        if (Float.isNaN(t) || t < THAW_C) return;
        BlockPos snowPos = top;
        BlockState s = self.getBlockState(top);
        if (!s.is(Blocks.SNOW)) {
            snowPos = below;
            s = self.getBlockState(below);
        }
        if (s.is(Blocks.SNOW)) {
            if (SnowBlocks.lies(self, snowPos)) return;   // the snowpack melts its own
            int n = s.getValue(SnowLayerBlock.LAYERS);
            self.setBlockAndUpdate(snowPos, n > 1 ? s.setValue(SnowLayerBlock.LAYERS, n - 1) : Blocks.AIR.defaultBlockState());
            if (n == 1) SnowBlocks.bare(self, snowPos);
        } else if (s.is(Blocks.ICE) && onWater(self, below) && WeatherService.iceThawsAt(top, THAW_C)) {
            self.setBlockAndUpdate(below, Blocks.WATER.defaultBlockState());
        }
    }

    /** Whether ice at pos lies on water or has water beside it: ice that freezing made, not a player's on dry ground. */
    private static boolean onWater(ServerLevel level, BlockPos pos) {
        if (level.getFluidState(pos.below()).is(Fluids.WATER)) return true;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (level.getFluidState(pos.relative(d)).is(Fluids.WATER)) return true;
        }
        return false;
    }

    @Redirect(method = "tickThunder", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean terrainDiffusion$stormRain(ServerLevel self, LevelChunk chunk) {
        // vanilla asks this before isThundering() and for nothing else: with scheduled lightning that answer is always no,
        // so the weather need not be worked out for every chunk in every tick
        if (WeatherService.governs(self)) return !WeatherConfig.lightningScheduled() && stormOver(self, chunk);
        return self.isRaining();
    }

    @Redirect(method = "tickThunder", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;isThundering()Z"))
    private boolean terrainDiffusion$storm(ServerLevel self, LevelChunk chunk) {
        // scheduled lightning (the default) strikes its own bolts where the thunder field's flashes fall
        // (LightningService): vanilla's random strikes would double the rate
        if (WeatherService.governs(self)) return !WeatherConfig.lightningScheduled() && stormOver(self, chunk);
        return self.isThundering();
    }

    private static boolean stormOver(ServerLevel level, LevelChunk chunk) {
        ChunkPos p = chunk.getPos();
        return WeatherService.thunderAt(level, p.getMinBlockX() + 8, p.getMinBlockZ() + 8);
    }

    @Inject(method = "advanceWeatherCycle", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$regionalWeather(CallbackInfo ci) {
        ServerLevel self = (ServerLevel) (Object) this;
        if (!WeatherService.governs(self)) return;
        self.setRainLevel(WeatherService.worldwideRain(self.getGameTime()));
        self.setThunderLevel(WeatherService.worldwideThunder(self.getGameTime()));
        ci.cancel();
    }
}
