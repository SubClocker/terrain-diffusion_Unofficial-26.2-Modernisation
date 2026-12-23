package cubicproof.mixin;

import com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test-only (-Dtd.nomodels=true, or -Dnomodels=true with kept windows of the models): no terrain models (a flat world; they need more heap than the test may use). */
@Mixin(value = PipelineModels.class, remap = false)
public class NoModelsMixin {
    @Inject(method = "load", at = @At("HEAD"), cancellable = true, remap = false)
    private static void cubicproof$skipLoad(CallbackInfo ci) {
        if (Boolean.getBoolean("td.nomodels") || Boolean.getBoolean("nomodels")) ci.cancel();
    }
}
