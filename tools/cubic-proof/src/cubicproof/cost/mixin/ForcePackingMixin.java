package cubicproof.cost.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import cubicproof.cost.Meter;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test only: the wide packing in an ordinary world. */
@Mixin(MinecraftServer.class)
public class ForcePackingMixin {
    @Inject(method = "loadLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;createLevels()V"))
    private void cubicproof$force(CallbackInfo ci) {
        if (Meter.wide) WidePos.on = true;
    }
}
