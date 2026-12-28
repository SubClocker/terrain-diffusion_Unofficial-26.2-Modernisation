package cubicproof.trace.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import cubicproof.trace.Trace;
import cubicproof.trace.Watch;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ChunkGenerator.class, priority = 3000)
public class DecorateTraceMixin {
    @WrapMethod(method = "applyBiomeDecoration")
    private void cubicproof$decorate(WorldGenLevel a, ChunkAccess b, StructureManager c, Operation<Void> go) {
        long t = System.nanoTime();
        Watch.after("the steps before the plants", b, b.getPos().x(), b.getPos().z());
        go.call(a, b, c);
        Trace.step("decorate", b.getPos().x(), b.getPos().z(), t);
        Watch.after("its own plants and features", b, b.getPos().x(), b.getPos().z());
    }
}
