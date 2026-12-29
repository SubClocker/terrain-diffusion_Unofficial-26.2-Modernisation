package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.worldgen.CoastVeto;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveWays;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Coast version 1: the biomes' plants and trees stay off the beach and dunes ({@link CoastVeto}). What grows in the running
 * world (a sapling, bone meal) must not hold the server's thread until terrain is made again for the question.
 */
@Mixin(ConfiguredFeature.class)
public class ConfiguredFeatureCoastMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$shoreVeto(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin,
                                              CallbackInfoReturnable<Boolean> cir) {
        if (level instanceof ServerLevel && !CoastVeto.known(generator, origin)) {
            if (CoastVeto.waits((ConfiguredFeature<?, ?>) (Object) this)) cir.setReturnValue(false);
            return;
        }
        if (CoastVeto.vetoed(level, generator, (ConfiguredFeature<?, ?>) (Object) this, origin)) {
            cir.setReturnValue(false);
            return;
        }
        // settlements: no trees or plants on streets, plots and gardens, no trees, bamboo or needles of rock in the yards and fields
        if (com.github.xandergos.terraindiffusionmc.world.SeaLevelShift.isOurs(generator)
                && (CoastVeto.settled((ConfiguredFeature<?, ?>) (Object) this, origin)
                || !(level instanceof ServerLevel) && CoastVeto.onWayIntoCave((ConfiguredFeature<?, ?>) (Object) this, origin))) cir.setReturnValue(false);
    }

    /** What a tree that is made with the land hangs low over a way into a cave. (Those of the plants-by-species layer: a chunk at a time, there.) */
    @Inject(method = "place", at = @At("RETURN"))
    private void terrainDiffusionMc$overWays(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValue() && !(level instanceof ServerLevel) && com.github.xandergos.terraindiffusionmc.world.WorldCaves.on()
                && !com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature.growingTree()
                && com.github.xandergos.terraindiffusionmc.world.SeaLevelShift.isOurs(generator) && CoastVeto.waits((ConfiguredFeature<?, ?>) (Object) this))
            CaveWays.clear(level, origin.getX() - 8, origin.getZ() - 8, origin.getX() + 8, origin.getZ() + 8);
    }
}
