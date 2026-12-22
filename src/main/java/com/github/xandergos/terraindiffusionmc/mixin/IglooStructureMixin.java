package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldStructures;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePieceAccessor;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.structures.IglooPieces;
import net.minecraft.world.level.levelgen.structure.structures.IglooStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Every other igloo of the game has a shaft and a laboratory under it. With {@link WorldStructures#REALISTIC} it is a snow house only. */
@Mixin(IglooStructure.class)
public class IglooStructureMixin {
    @Unique
    private static final Identifier TERRAIN_DIFFUSION_MC$HOUSE = Identifier.withDefaultNamespace("igloo/top");

    @Redirect(method = "generatePieces", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/structure/structures/IglooPieces;addPieces(Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Rotation;Lnet/minecraft/world/level/levelgen/structure/StructurePieceAccessor;Lnet/minecraft/util/RandomSource;)V"))
    private static void terrainDiffusionMc$noCellar(StructureTemplateManager templates, BlockPos pos, Rotation rotation,
                                                    StructurePieceAccessor pieces, RandomSource random,
                                                    StructurePiecesBuilder builder, Structure.GenerationContext context) {
        if (WorldStructures.realistic() && SeaLevelShift.isOurs(context.chunkGenerator())) {
            pieces.addPiece(new IglooPieces.IglooPiece(templates, TERRAIN_DIFFUSION_MC$HOUSE, pos, rotation, 0));
        } else {
            IglooPieces.addPieces(templates, pos, rotation, pieces, random);
        }
    }
}
