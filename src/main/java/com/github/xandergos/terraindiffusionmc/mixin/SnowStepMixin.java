package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Creatures that look for a way count the snow they would stand on. The game takes the block below a place for its floor and
 * forgets the layers lying on it: from a path a villager jumps at a bank with three layers for ever (1.31 blocks, he reaches
 * 1.25), and he runs against a bank 0.63 higher without jumping, as he is told that it is 0.25. With the snow counted the first
 * is no way, and the second is jumped. Verified against 26.2: both the path finder ({@code WalkNodeEvaluator}) and the walking
 * along the found path ({@code PathNavigation.getGroundY}) take the height from this method. One layer has no height, also
 * where it lies on a full block of snow, whose top is at 7/8; five and more are no place to stand in, and the game takes the
 * place above them.
 */
@Mixin(WalkNodeEvaluator.class)
public class SnowStepMixin {
    @ModifyReturnValue(method = "getFloorLevel(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)D", at = @At("RETURN"))
    private static double terrainDiffusionMc$snow(double floor, BlockGetter level, BlockPos pos) {
        if (!WeatherService.isActive()) return floor;   // (only in this mod's worlds, where snow lies deep)
        BlockState s = level.getBlockState(pos);
        int layers = s.getBlock() instanceof SnowLayerBlock ? s.getValue(SnowLayerBlock.LAYERS) : 1;
        return layers > 1 ? Math.max(floor, pos.getY() + (layers - 1) / 8.0) : floor;
    }
}
