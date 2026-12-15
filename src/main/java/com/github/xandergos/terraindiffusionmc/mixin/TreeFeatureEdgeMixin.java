package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Trees grown by the plants-by-species layer (flora worlds only) skip vanilla's update of the block shapes round
 * the finished tree ({@link FloraFeature#growingTree()}); every other tree, and every tree of older worlds, keeps it.
 * The call sits in the lambda that {@code TreeFeature.place} hands the leaf-distance pass; if a later version moves
 * it the injection is skipped and trees are placed as before.
 */
@Mixin(TreeFeature.class)
public class TreeFeatureEdgeMixin {
    @WrapWithCondition(method = "lambda$place$4", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;updateShapeAtEdge(Lnet/minecraft/world/level/LevelAccessor;ILnet/minecraft/world/phys/shapes/DiscreteVoxelShape;III)V"))
    private static boolean terrainDiffusionMc$floraSkipsEdgeUpdate(LevelAccessor level, int flags, DiscreteVoxelShape shape,
                                                                   int x, int y, int z) {
        return !FloraFeature.growingTree();
    }
}
