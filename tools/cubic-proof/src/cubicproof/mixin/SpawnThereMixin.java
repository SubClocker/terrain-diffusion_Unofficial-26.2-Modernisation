package cubicproof.mixin;

import com.github.xandergos.terraindiffusionmc.pipeline.SpawnSelector;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Test-only (-Dtd.spawn=x,z): the world begins there, since only some places are kept of what the terrain models gave. */
@Mixin(value = SpawnSelector.class, remap = false)
public class SpawnThereMixin {
    @Inject(method = "findSpawnBlockPos", at = @At("HEAD"), cancellable = true, remap = false)
    private static void cubicproof$there(CallbackInfoReturnable<BlockPos> cir) {
        String p = System.getProperty("td.spawn");
        if (p == null) return;
        int x = Integer.parseInt(p.split(",")[0]), z = Integer.parseInt(p.split(",")[1]);
        int[] rows = new int[3];
        TerrainDiffusionDensityFunction.column(x, z, rows);
        cir.setReturnValue(new BlockPos(x, Math.max(rows[0], RiverWater.surface(x, z)) + 1, z));
    }
}
