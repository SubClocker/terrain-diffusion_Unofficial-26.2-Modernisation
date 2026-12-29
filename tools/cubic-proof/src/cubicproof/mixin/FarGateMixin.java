package cubicproof.mixin;

import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import cubicproof.FarGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Test-only: the distant view's tiles wait at {@link FarGate}. */
@Mixin(value = FarGround.class, remap = false)
public class FarGateMixin {
    @Inject(method = "tile", at = @At("HEAD"), remap = false)
    private static void cubicproof$gate(int level, int ti, int tj, LocalTerrainProvider.Wish wish, CallbackInfoReturnable<FarTile> cir) {
        FarGate.pass(level);
    }
}
