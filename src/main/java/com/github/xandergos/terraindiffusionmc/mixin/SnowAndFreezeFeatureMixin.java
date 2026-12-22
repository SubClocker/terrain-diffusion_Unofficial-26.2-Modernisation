package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.weather.snow.SnowBlocks;
import com.github.xandergos.terraindiffusionmc.weather.snow.Snowpack;
import com.github.xandergos.terraindiffusionmc.worldgen.SnowSlope;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code freeze_top_layer} lays no snow on steep ground in Terrain Diffusion worlds ({@link SnowSlope}); the
 * ground below then also stays un-snowy. Water still freezes. Reads only the column's own slope (from the
 * Terrain Diffusion heightmap, not the chunk), so it is chunk-local. Verified against 26.2:
 * {@code SnowAndFreezeFeature.place(FeaturePlaceContext)} calls {@code Biome.shouldSnow(LevelReader, BlockPos)} once.
 */
@Mixin(SnowAndFreezeFeature.class)
public class SnowAndFreezeFeatureMixin {
    @Redirect(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldSnow(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean terrainDiffusion$noSnowOnSteep(Biome biome, LevelReader level, BlockPos pos,
                                                   FeaturePlaceContext<NoneFeatureConfiguration> context) {
        if (terrainDiffusion$snowpack(context)) return false;   // laid at the end, as deep as it lies today
        if (!biome.shouldSnow(level, pos)) return false;
        return !(SeaLevelShift.isOurs(context.chunkGenerator()) && SnowSlope.tooSteepTerrain(pos.getX(), pos.getZ()));
    }

    /** The snow of the place and date, once everything else of the chunk stands ({@link SnowBlocks#generate}). */
    @Inject(method = "place", at = @At("RETURN"))
    private void terrainDiffusion$snowOfTheDay(FeaturePlaceContext<NoneFeatureConfiguration> context,
                                               CallbackInfoReturnable<Boolean> cir) {
        if (terrainDiffusion$snowpack(context)) SnowBlocks.generate(context.level(), context.origin());
    }

    @Unique
    private static boolean terrainDiffusion$snowpack(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        return Snowpack.on() && SeaLevelShift.isOurs(context.chunkGenerator())
                && context.level().getLevel().dimension() == Level.OVERWORLD;
    }
}
