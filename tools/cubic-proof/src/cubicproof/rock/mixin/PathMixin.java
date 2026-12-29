package cubicproof.rock.mixin;

import cubicproof.rock.Pauses;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
public class PathMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleMovePlayer", at = @At("HEAD"))
    private void cubicproof$path(ServerboundMovePlayerPacket m, CallbackInfo ci) {
        if (player.level().getServer().isSameThread()) Pauses.path(player, m.getX(player.getX()), m.getY(player.getY()), m.getZ(player.getZ()));
    }
}
