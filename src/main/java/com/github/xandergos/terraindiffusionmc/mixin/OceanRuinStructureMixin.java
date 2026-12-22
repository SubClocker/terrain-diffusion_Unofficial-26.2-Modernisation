package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldStructures;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.structures.OceanRuinStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Towns sink at the coast, not in the deep ocean: with {@link WorldStructures#REALISTIC} the ruins lie in shallow water only. */
@Mixin(OceanRuinStructure.class)
public class OceanRuinStructureMixin {
    @Inject(method = "findGenerationPoint", at = @At("RETURN"), cancellable = true)
    private void terrainDiffusionMc$shallowOnly(Structure.GenerationContext context,
                                                CallbackInfoReturnable<Optional<Structure.GenerationStub>> cir) {
        Optional<Structure.GenerationStub> stub = cir.getReturnValue();
        if (stub == null || stub.isEmpty() || !WorldStructures.realistic() || !SeaLevelShift.isOurs(context.chunkGenerator())) {
            return;
        }
        BlockPos p = stub.get().position();
        int floor = context.chunkGenerator().getBaseHeight(p.getX(), p.getZ(), Heightmap.Types.OCEAN_FLOOR_WG,
                context.heightAccessor(), context.randomState());
        if (context.chunkGenerator().getSeaLevel() - floor > WorldStructures.sunkenDepth()) {
            cir.setReturnValue(Optional.empty());
        }
    }
}
