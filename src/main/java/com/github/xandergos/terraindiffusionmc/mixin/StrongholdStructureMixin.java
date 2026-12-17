package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Vanilla sinks a stronghold below sea level. In a Terrain Diffusion world the ground can lie below sea level
 * (ocean floors, deep basins), so the stronghold is sunk below the lowest ground over its footprint as well, with
 * a margin, and never under the bottom of the world.
 */
@Mixin(StrongholdStructure.class)
public class StrongholdStructureMixin {
    @Unique
    private static final int TERRAIN_DIFFUSION_MC$COVER = 8;

    @Redirect(method = "generatePieces", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/structure/pieces/StructurePiecesBuilder;moveBelowSeaLevel(IILnet/minecraft/util/RandomSource;I)I"))
    private static int terrainDiffusionMc$belowGround(StructurePiecesBuilder builder, int seaLevel, int minY, RandomSource random,
                                                      int offset, StructurePiecesBuilder same, Structure.GenerationContext context) {
        ChunkGenerator gen = context.chunkGenerator();
        if (!SeaLevelShift.isOurs(gen)) return builder.moveBelowSeaLevel(seaLevel, minY, random, offset);
        BoundingBox box = builder.getBoundingBox();
        int ground = Integer.MAX_VALUE;
        for (int a = 0; a <= 2; a++) {
            for (int b = 0; b <= 2; b++) {
                int x = box.minX() + (box.maxX() - box.minX()) * a / 2, z = box.minZ() + (box.maxZ() - box.minZ()) * b / 2;
                ground = Math.min(ground, gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG,
                        context.heightAccessor(), context.randomState()));
            }
        }
        return builder.moveBelowSeaLevel(Math.min(seaLevel, ground - TERRAIN_DIFFUSION_MC$COVER), minY, random, offset);
    }
}
