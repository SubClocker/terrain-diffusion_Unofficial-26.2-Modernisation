package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.TallWorlds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * What the game strews over the whole height of the rock stays out of a tall world: 11 km of it would be opened for a few geodes and
 * dungeons, and what comes out depends on which chunk was made first. Such things come with the rock itself, later. The list is the tag
 * {@code not_in_tall_worlds}. Each feature has a random seed of its own, so leaving one out changes nothing for the others.
 */
@Mixin(PlacedFeature.class)
public abstract class TallFeaturesMixin {
    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"), cancellable = true)
    private void td$out(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin, CallbackInfoReturnable<Boolean> cir) {
        if (TallWorlds.tall(level) && level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).wrapAsHolder((PlacedFeature) (Object) this).is(TallWorlds.OUT)) cir.setReturnValue(false);
    }
}
