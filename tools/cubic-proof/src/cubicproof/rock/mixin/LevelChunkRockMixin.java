package cubicproof.rock.mixin;

import cubicproof.rock.Rock;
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

/** Every change of a block goes through here. */
@Mixin(LevelChunk.class)
public abstract class LevelChunkRockMixin {
    @Shadow
    @Final
    private Level level;

    @Inject(method = "getBlockState", at = @At("HEAD"))
    private void cubicproof$read(BlockPos p, CallbackInfoReturnable<BlockState> cir) {
        Rock r = Rock.of(level);
        if (r != null) r.read((LevelChunk) (Object) this, p.getY());
    }

    @Inject(method = "setBlockState", at = @At("HEAD"))
    private void cubicproof$before(BlockPos p, BlockState s, int flags, CallbackInfoReturnable<BlockState> cir) {
        Rock r = Rock.of(level);
        if (r != null) r.write((LevelChunk) (Object) this, p.getY());
        Rock.light((LevelChunk) (Object) this, p);
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void cubicproof$after(BlockPos p, BlockState s, int flags, CallbackInfoReturnable<BlockState> cir) {
        Rock r = Rock.of(level);
        if (r != null && cir.getReturnValue() != null) r.changed((LevelChunk) (Object) this, p);
    }
}
