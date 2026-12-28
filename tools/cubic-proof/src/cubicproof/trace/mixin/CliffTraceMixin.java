package cubicproof.trace.mixin;

import com.github.xandergos.terraindiffusionmc.worldgen.CliffRelief;
import cubicproof.trace.Trace;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = CliffRelief.class, remap = false)
public class CliffTraceMixin {
    @Inject(method = "column", at = @At("HEAD"))
    private static void cubicproof$asked(int x, int z, int surface, CallbackInfoReturnable<?> cir) {
        Trace.asked(x, z);
    }

    @Inject(method = "column", at = @At(value = "FIELD", target = "Lcom/github/xandergos/terraindiffusionmc/worldgen/CliffRelief$ColumnState;x:I", opcode = Opcodes.PUTFIELD))
    private static void cubicproof$made(int x, int z, int surface, CallbackInfoReturnable<?> cir) {
        Trace.column(x, z);
    }

    @Inject(method = "profile", at = @At("HEAD"))
    private static void cubicproof$before(int x, int z, int lo, int hi, float bedPeriod, float bedAmp, CallbackInfoReturnable<float[]> cir) {
        Trace.before(x, z, lo, hi);
    }

    @Inject(method = "profile", at = @At("RETURN"))
    private static void cubicproof$after(int x, int z, int lo, int hi, float bedPeriod, float bedAmp, CallbackInfoReturnable<float[]> cir) {
        Trace.after();
    }
}
