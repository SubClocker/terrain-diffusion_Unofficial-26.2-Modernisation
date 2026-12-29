package cubicproof.cost.mixin;

import cubicproof.cost.Meter;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ThreadedLevelLightEngine.class)
public class LightMeterMixin {
    @Inject(method = "runUpdate", at = @At("HEAD"))
    private void cubicproof$begin(CallbackInfo ci) {
        Meter.begin();
    }

    @Inject(method = "runUpdate", at = @At("RETURN"))
    private void cubicproof$end(CallbackInfo ci) {
        Meter.endLight();
    }
}
