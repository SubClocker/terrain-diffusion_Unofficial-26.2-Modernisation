package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Planet worlds: the decoration and carver seeds of a chunk come from its place within one circumference, so trees,
 * ores and caves of the margin past an edge are those of the ground they copy.
 */
@Mixin(WorldgenRandom.class)
public abstract class PlanetWorldgenRandomMixin {
    @ModifyVariable(method = "setDecorationSeed", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int terrainDiffusion$wrapDecorationX(int minBlockX) {
        return WorldPlanet.wrapBlockX(minBlockX);
    }

    @ModifyVariable(method = "setLargeFeatureSeed", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int terrainDiffusion$wrapLargeFeatureX(int chunkX) {
        return WorldPlanet.active() ? WorldPlanet.wrap(chunkX, WorldPlanet.periodBlocks() >> 4) : chunkX;
    }
}
