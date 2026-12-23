package cubicproof.cubes.mixin;

import cubicproof.cubes.Cubes;
import cubicproof.cubes.SleepingSection;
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

@Mixin(LevelChunk.class)
public abstract class LevelChunkCubesMixin {
    @Shadow @Final private Level level;

    private boolean cubicproof$sleeps(BlockPos p) {
        LevelChunk c = (LevelChunk) (Object) this;
        return !c.isOutsideBuildHeight(p) && c.getSections()[c.getSectionIndex(p.getY())] instanceof SleepingSection;
    }

    @Inject(method = "getBlockState", at = @At("HEAD"))
    private void cubicproof$read(BlockPos p, CallbackInfoReturnable<BlockState> cir) {
        Cubes c = Cubes.of(level);
        if (c != null && cubicproof$sleeps(p)) c.sleepingRead();
    }

    @Inject(method = "setBlockState", at = @At("HEAD"), cancellable = true)
    private void cubicproof$write(BlockPos p, BlockState s, int flags, CallbackInfoReturnable<BlockState> cir) {
        if (cubicproof$sleeps(p)) {
            Cubes c = Cubes.of(level);
            if (c != null) c.sleepingWrite(p);
            else cubicproof.cubes.CubesClient.refused++;
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void cubicproof$written(BlockPos p, BlockState s, int flags, CallbackInfoReturnable<BlockState> cir) {
        Cubes c = Cubes.of(level);
        if (c != null && cir.getReturnValue() != null) c.changed(p);
    }
}
