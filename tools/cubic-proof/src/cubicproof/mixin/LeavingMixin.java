package cubicproof.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Test-only: on leaving a world the window's thread waits for the server to do one more thing (send the guests away). Under the game tests both threads go
 * from phase to phase together, so a server that has noticed the player's leaving and stopped for itself waits for the window, and the window for it, for ever.
 * That happens when something, here Distant Horizons closing its data, holds up the window between the two. A stopped server has nobody to send away.
 */
@Mixin(IntegratedServer.class)
public abstract class LeavingMixin {
    @WrapOperation(method = "halt", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/server/IntegratedServer;executeBlocking(Ljava/lang/Runnable;)V"))
    private void cubicproof$doNotWaitForAStoppedServer(IntegratedServer self, Runnable guests, Operation<Void> original) {
        if (self.isSameThread()) {
            original.call(self, guests);
            return;
        }
        var done = self.submit(guests);
        while (!done.isDone() && self.isRunning()) {
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
