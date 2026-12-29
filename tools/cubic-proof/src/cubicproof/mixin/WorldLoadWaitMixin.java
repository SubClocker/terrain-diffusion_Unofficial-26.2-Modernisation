package cubicproof.mixin;

import net.fabricmc.fabric.impl.client.gametest.util.ClientGameTestImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** Test-only: a fresh world on CPU inference takes longer than the default 1200 ticks to load. */
@Mixin(value = ClientGameTestImpl.class, remap = false)
public class WorldLoadWaitMixin {
    @ModifyConstant(method = "waitForWorldLoad", constant = @Constant(intValue = 1200), remap = false)
    private static int cubicproof$longerWait(int ticks) {
        return Integer.getInteger("td.wait", 36000);
    }
}
