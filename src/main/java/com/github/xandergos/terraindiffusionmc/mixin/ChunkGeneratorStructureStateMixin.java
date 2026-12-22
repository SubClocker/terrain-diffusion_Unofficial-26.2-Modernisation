package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.WorldStructures;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Leaves the structures that {@link WorldStructures} rules out of a level's list, before any place is drawn for them:
 * they are not built, {@code /locate} and treasure maps know nothing of them, and they cost no time.
 */
@Mixin(ChunkGeneratorStructureState.class)
public class ChunkGeneratorStructureStateMixin {
    @Inject(method = "hasBiomesForStructureSet", at = @At("HEAD"), cancellable = true)
    private static void terrainDiffusionMc$leaveOutUnrealistic(StructureSet set, BiomeSource biomes,
                                                               CallbackInfoReturnable<Boolean> cir) {
        if (!WorldStructures.allows(set, biomes)) cir.setReturnValue(false);
    }
}
