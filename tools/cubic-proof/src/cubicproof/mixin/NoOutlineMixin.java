package cubicproof.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test-only (-Dtd.run=real): nothing glows there, and copying the empty outline over the whole picture took the software renderer longer than all else. */
@Mixin(LevelRenderer.class)
public class NoOutlineMixin {
    @Inject(method = "doEntityOutline", at = @At("HEAD"), cancellable = true)
    private void cubicproof$none(CallbackInfo ci) {
        if (System.getProperty("td.run", "").equals("real")) ci.cancel();
    }
}
