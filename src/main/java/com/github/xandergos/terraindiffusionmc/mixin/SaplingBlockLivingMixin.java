package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.trees.TreeLife;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Saplings become living trees in worlds that have them. */
@Mixin(SaplingBlock.class)
public abstract class SaplingBlockLivingMixin {
    @Inject(method = "advanceTree", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusion$living(ServerLevel level, BlockPos pos, BlockState state, RandomSource random, CallbackInfo ci) {
        if (state.getValue(SaplingBlock.STAGE) != 0 && TreeLife.fromSapling(level, pos, state)) ci.cancel();
    }
}
