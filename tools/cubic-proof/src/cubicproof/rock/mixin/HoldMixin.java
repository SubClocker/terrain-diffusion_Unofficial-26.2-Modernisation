package cubicproof.rock.mixin;

import cubicproof.rock.Pauses;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
public class HoldMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void cubicproof$hold(CallbackInfo ci) {
        if (Pauses.hold((LocalPlayer) (Object) this)) ci.cancel();
    }
}
