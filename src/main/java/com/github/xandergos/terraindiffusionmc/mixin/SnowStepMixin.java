package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Creatures that look for a way count the snow they would stand on. The game takes the block below a place for its floor and
 * forgets the layers lying on it: from a path a villager jumps at a bank with three layers for ever (1.31 blocks, he reaches
 * 1.25), and he runs against a bank 0.63 higher without jumping, as he is told that it is 0.25. With the snow counted the first
 * is no way, and the second is jumped. Verified against 26.2: both the path finder ({@code WalkNodeEvaluator}) and the walking
 * along the found path ({@code PathNavigation.getGroundY}) take the height from this method. One layer has no height, also
 * where it lies on a full block of snow, whose top is at 7/8; five and more are no place to stand in, and the game takes the
 * place above them.
 *
 * <p>The game finds a way up to 1.125 blocks and no higher, though a jump reaches 1.25. While it forgot the snow, creatures
 * climbed the steps between the two all the same, from a path onto a block with two layers for one (1.19). So that counting it
 * takes no way from them, a step onto snow may be as high as they jump.
 */
@Mixin(WalkNodeEvaluator.class)
public abstract class SnowStepMixin extends NodeEvaluator {
    /** How high a creature gets with a jump (1.2522), in whole layers. */
    @Unique
    private static final double terrainDiffusionMc$JUMP = 1.25;

    @ModifyReturnValue(method = "getFloorLevel(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)D", at = @At("RETURN"))
    private static double terrainDiffusionMc$snow(double floor, BlockGetter level, BlockPos pos) {
        if (!WeatherService.isActive()) return floor;   // (only in this mod's worlds, where snow lies deep)
        BlockState s = level.getBlockState(pos);
        int layers = s.getBlock() instanceof SnowLayerBlock ? s.getValue(SnowLayerBlock.LAYERS) : 1;
        return layers > 1 ? Math.max(floor, pos.getY() + (layers - 1) / 8.0) : floor;
    }

    @ModifyExpressionValue(method = "findAcceptedNode", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/WalkNodeEvaluator;getMobJumpHeight()D"))
    private double terrainDiffusionMc$ontoSnow(double most, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int y,
                                               @Local(argsOnly = true, ordinal = 2) int z, @Local(argsOnly = true) double from, @Local(ordinal = 1) double floor) {
        double up = floor - from;
        if (up <= most || up > terrainDiffusionMc$JUMP + 1e-6 || !WeatherService.isActive()) return most;   // (nearly always)
        BlockGetter level = currentContext.level();
        boolean snow = level.getBlockState(new BlockPos(x, y, z)).getBlock() instanceof SnowLayerBlock
                || level.getBlockState(new BlockPos(x, y - 1, z)).getBlock() instanceof SnowLayerBlock;
        return snow ? up : most;
    }
}
