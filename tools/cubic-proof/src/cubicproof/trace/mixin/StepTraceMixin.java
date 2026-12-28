package cubicproof.trace.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import cubicproof.trace.Trace;
import cubicproof.trace.Watch;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;

/** Late, so that the mod's own hooks lie inside. */
@Mixin(value = NoiseBasedChunkGenerator.class, priority = 3000)
public class StepTraceMixin {
    @WrapMethod(method = "doFill")
    private ChunkAccess cubicproof$fill(Blender a, StructureManager b, RandomState c, ChunkAccess d, int e, int f, Operation<ChunkAccess> go) {
        long t = System.nanoTime();
        ChunkAccess r = go.call(a, b, c, d, e, f);
        Trace.step("fill", d.getPos().x(), d.getPos().z(), t);
        Watch.after("the fill", r, d.getPos().x(), d.getPos().z());
        return r;
    }

    @WrapMethod(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V")
    private void cubicproof$surface(WorldGenRegion a, StructureManager b, RandomState c, ChunkAccess d, Operation<Void> go) {
        long t = System.nanoTime();
        Watch.after("the steps before the surface", d, d.getPos().x(), d.getPos().z());
        go.call(a, b, c, d);
        Trace.step("surface", d.getPos().x(), d.getPos().z(), t);
        Watch.after("the surface", d, d.getPos().x(), d.getPos().z());
    }
}
