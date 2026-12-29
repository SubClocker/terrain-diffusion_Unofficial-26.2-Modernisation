package cubicproof.rock.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import cubicproof.rock.Pauses;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;

/** The server's thread stands still: no packets are read and nothing ticks, while the window goes on. */
@Mixin(MinecraftServer.class)
public class ServerPauseMixin {
    @WrapMethod(method = "processPacketsAndTick")
    private void cubicproof$pause(boolean sprint, Operation<Void> op) {
        if (Pauses.serverOut > 0) Pauses.serverOut--;
        else op.call(sprint);
    }
}
