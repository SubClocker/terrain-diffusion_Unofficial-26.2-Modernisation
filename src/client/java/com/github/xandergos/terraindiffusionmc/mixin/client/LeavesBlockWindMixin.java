package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.weather.LeafWind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gusts tear extra leaves off (#67), more in autumn: on top of vanilla's own roll, which runs unchanged, so calm air
 * keeps vanilla's rate. Client only (leaf particles come from animateTick).
 */
@Mixin(LeavesBlock.class)
public abstract class LeavesBlockWindMixin {
    @Shadow
    @Final
    protected float leafParticleChance;

    @Shadow
    protected abstract void spawnFallingLeavesParticle(Level level, BlockPos pos, RandomSource random);

    @Inject(method = "makeFallingLeavesParticles", at = @At("HEAD"))
    private void td$gustRelease(Level level, BlockPos pos, RandomSource random, BlockState below, BlockPos belowPos,
                                CallbackInfo ci) {
        if (!level.isClientSide()) return;
        float extra = LeafWind.extraRelease(level, pos);
        if (extra <= 0f) return;
        float p = leafParticleChance * extra;
        int n = (int) p + (random.nextFloat() < p - (int) p ? 1 : 0);
        if (n == 0 || Block.isFaceFull(below.getCollisionShape(level, belowPos), Direction.UP)) return;
        for (int i = 0; i < Math.min(n, 3); i++) {
            if (!LeafWind.budget()) return;
            spawnFallingLeavesParticle(level, pos, random);
        }
    }
}
