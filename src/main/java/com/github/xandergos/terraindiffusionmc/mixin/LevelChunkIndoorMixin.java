package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.indoor.IndoorMeltData;
import com.github.xandergos.terraindiffusionmc.indoor.InsulationTable;
import com.github.xandergos.terraindiffusionmc.indoor.SectionStamps;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Indoor temperature: a block that changes what it does thermally (a wall broken, a door opened, a furnace lit) marks
 * its section changed, so rooms there are measured again. Crops growing or water flowing change nothing thermal and
 * cost two array reads. Snow settling and water flowing under the open sky cool no room either.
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
        // a melting block replaced by something of another kind (broken, melted by light, a cauldron emptied): its
        // booked heat goes with it, so a block placed there later starts from nothing
        if (level instanceof ServerLevel sl && InsulationTable.meltKindChanged(old, state) && sl.getServer().isSameThread()) {
            IndoorMeltData.of(sl).remove(pos.asLong());
        }
        if (InsulationTable.thermallyEqual(old, state)) return;
        // snow settling or water starting to flow under the open sky (at or above the topmost motion-blocking block of
        // the column; getHeight gives that block's own Y): it cools no room (a room's own ice, snow and water are under
        // its roof, the cell just under a ceiling included)
        if (InsulationTable.coolingOnly(old, state)
                && pos.getY() >= ((LevelChunk) (Object) this).getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX() & 15, pos.getZ() & 15)) {
            return;
        }
        SectionStamps.bump(pos.getX(), pos.getY(), pos.getZ(), level.getGameTime());
    }
}
