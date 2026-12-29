package cubicproof.mixin;

import com.github.xandergos.terraindiffusionmc.pipeline.ModelAssetManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test-only (-Dtd.nomodels=true, -Dnomodels=true with kept windows of the models, or -Dtd.standin=true with arithmetic in their place): skip checking the model files. */
@Mixin(value = ModelAssetManager.class, remap = false)
public class NoAssetsMixin {
    @Inject(method = "ensureAssetsReady", at = @At("HEAD"), cancellable = true, remap = false)
    private static void cubicproof$skipAssets(CallbackInfo ci) {
        if (Boolean.getBoolean("td.nomodels") || Boolean.getBoolean("nomodels") || Boolean.getBoolean("td.standin")) ci.cancel();
    }
}
