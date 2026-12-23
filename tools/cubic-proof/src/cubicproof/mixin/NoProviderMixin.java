package cubicproof.mixin;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test-only (-Dtd.nomodels=true): no terrain provider (a flat world: the weather's climate falls back to its defaults). */
@Mixin(value = LocalTerrainProvider.class, remap = false)
public class NoProviderMixin {
    @Inject(method = {"init", "startWorld"}, at = @At("HEAD"), cancellable = true, remap = false)
    private static void cubicproof$skipInit(long seed, CallbackInfo ci) {
        if (Boolean.getBoolean("td.nomodels")) ci.cancel();
    }
}
