package cubicproof.mixin;

import cubicproof.Kill;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;
import java.nio.file.Path;

/** Test-only: ends the whole program in the worst moment of saving a column, once its data is in the file and before the file's table says where. */
@Mixin(RegionFile.class)
public abstract class KillInWriteMixin {
    @Shadow
    @Final
    private Path externalFileDir;

    @Inject(method = "write(Lnet/minecraft/world/level/ChunkPos;Ljava/nio/ByteBuffer;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/RegionFile;writeHeader()V"))
    private void cubicproof$end(ChunkPos pos, ByteBuffer data, CallbackInfo ci) {
        Kill.write(externalFileDir, pos);
    }
}
