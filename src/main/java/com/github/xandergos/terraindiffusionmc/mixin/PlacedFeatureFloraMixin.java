package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.WorldFlora;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraGate;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Worlds with plants by species ({@link WorldFlora}, flora version 1+) skip the biomes' own plant features
 * (listed by {@link FloraGate}): the flora feature places the vegetation there. Worlds made before never
 * get past the version check, so their decoration is unchanged. Each feature has its own random seed (set
 * from its index before it runs), so skipping one changes nothing for the others. The flora feature itself
 * runs from here, when the chunk reaches {@code freeze_top_layer}.
 */
@Mixin(PlacedFeature.class)
public class PlacedFeatureFloraMixin {
    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$floraGate(WorldGenLevel level, ChunkGenerator generator, RandomSource random,
                                             BlockPos origin, CallbackInfoReturnable<Boolean> cir) {
        if (!WorldFlora.enabled()) return;
        PlacedFeature self = (PlacedFeature) (Object) this;
        if (FloraGate.isClassicPlant(level, self)) {
            cir.setReturnValue(false);
        } else if (FloraGate.isFreezeTopLayer(level, self)) {
            // plants by species, once per chunk, just before snow and ice (no placed feature of its own, so
            // no feature index moves); the feature draws on its own random streams, never on this one
            FloraFeature.placeChunk(level, generator, origin);
        }
    }
}
