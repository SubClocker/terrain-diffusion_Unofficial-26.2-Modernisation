package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.indoor.InsulationTable;
import com.github.xandergos.terraindiffusionmc.indoor.SectionStamps;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Indoor temperature: a block that changes what it does thermally (a wall broken, a door opened, a furnace lit) marks
 * its section changed, so rooms there are measured again. Crops growing or water flowing change nothing thermal and
 * cost two array reads.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkIndoorMixin {
    @Shadow
    @Final
    private Level level;

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void terrainDiffusion$indoorDirty(BlockPos pos, BlockState state, int flags,
                                              CallbackInfoReturnable<BlockState> cir) {
        BlockState old = cir.getReturnValue();
        if (old == null || level.isClientSide() || level.dimension() != Level.OVERWORLD) return;
        if (InsulationTable.thermallyEqual(old, state)) return;
        SectionStamps.bump(pos.getX(), pos.getY(), pos.getZ(), level.getGameTime());
    }
}
