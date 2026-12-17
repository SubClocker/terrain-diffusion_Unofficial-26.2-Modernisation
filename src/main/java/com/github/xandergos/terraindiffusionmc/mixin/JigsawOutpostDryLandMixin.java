package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Pillager outposts snap their start to the world surface, which on a shallow sea is the water top: the
 * biome there can still be a land biome, so outposts were raised on stilts over the sea. On our worlds an
 * outpost start whose solid ground lies below sea level is dropped.
 */
@Mixin(JigsawStructure.class)
public class JigsawOutpostDryLandMixin {
    @Shadow @Final private Holder<StructureTemplatePool> startPool;

    @Inject(method = "findGenerationPoint", at = @At("RETURN"), cancellable = true)
    private void terrainDiffusionMc$outpostNeedsDryLand(Structure.GenerationContext context,
                                                        CallbackInfoReturnable<Optional<Structure.GenerationStub>> cir) {
        Optional<Structure.GenerationStub> stub = cir.getReturnValue();
        if (stub == null || stub.isEmpty() || !SeaLevelShift.isOurs(context.chunkGenerator())) {
            return;
        }
        boolean outpost = startPool.unwrapKey()
                .map(k -> k.identifier().getPath().startsWith("pillager_outpost"))
                .orElse(false);
        if (!outpost) {
            return;
        }
        BlockPos p = stub.get().position();
        int floor = context.chunkGenerator().getBaseHeight(p.getX(), p.getZ(), Heightmap.Types.OCEAN_FLOOR_WG,
                context.heightAccessor(), context.randomState());
        if (floor < context.chunkGenerator().getSeaLevel()) {
            cir.setReturnValue(Optional.empty());
        }
    }
}
