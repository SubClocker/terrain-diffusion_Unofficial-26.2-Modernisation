package cubicproof.cubes.mixin;

import cubicproof.cubes.Cubes;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerChunkSender.class)
public abstract class PlayerChunkSenderCubesMixin {
    @Inject(method = "markChunkPendingToSend", at = @At("HEAD"))
    private void cubicproof$again(LevelChunk chunk, CallbackInfo ci) {
        Cubes c = Cubes.of(chunk.getLevel());
        if (c != null) c.columnToSend(chunk.getPos());
    }
}
