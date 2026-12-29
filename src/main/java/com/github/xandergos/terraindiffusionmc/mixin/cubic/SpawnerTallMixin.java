package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.TallWorlds;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Animals and monsters that come while the world runs: for every try the game draws a height between the world's floor and the highest
 * block of the column. Over 11,000 m of rock nearly every try would end inside it, and the land would stay empty. Tall worlds draw from the
 * upper {@link TallWorlds#SPAWN_DEPTH} blocks only, about as many as lie under the grass of an ordinary world.
 */
@Mixin(NaturalSpawner.class)
public abstract class SpawnerTallMixin {
    @ModifyExpressionValue(method = "getRandomPosWithin", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getMinY()I"))
    private static int td$nearTheSurface(int floor, Level level, LevelChunk chunk, @Local(ordinal = 2) int top) {
        return TallWorlds.tall(level) ? Math.max(floor, top - TallWorlds.SPAWN_DEPTH) : floor;
    }
}
