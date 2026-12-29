package cubicproof.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import cubicproof.Land;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/** The test land, in place of a flat world's layers. */
@Mixin(FlatLevelSource.class)
public class FlatMixin {
    @Inject(method = "fillFromNoise", at = @At("HEAD"), cancellable = true)
    private void cubicproof$land(Blender b, RandomState rs, StructureManager sm, ChunkAccess c, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        Heightmap a = c.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG), w = c.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        if (cubicproof.rock.Rock.ON) { // level ground at 0, below it the stand-in for rock
            for (int i = 0; i < c.getSectionIndexFromSectionY(-1); i++) if (c.getSections()[i] instanceof SharedSection h) c.getSections()[i] = h.of(Blocks.DEEPSLATE.defaultBlockState());
            for (int k = 0; k < 4096; k++) cubicproof$put(c, p.set(c.getPos().getMinBlockX() + (k & 15), (k >> 8) - 16, c.getPos().getMinBlockZ() + (k >> 4 & 15)), (k >> 8 == 15 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), a, w);
            cir.setReturnValue(CompletableFuture.completedFuture(c));
            return;
        }
        boolean tall = c.getMinY() < -10_000;
        // solid rock down to the bottom of a tall world, as the true-size planet will have it; in the cave's strip up to the plain as well
        int x0 = c.getPos().getMinBlockX(), z0 = c.getPos().getMinBlockZ(), st = tall ? Land.strip(x0) : Land.SEA, low = Integer.MAX_VALUE;
        for (int k = 0; k < 256; k++) low = Math.min(low, Land.floor(x0 + (k & 15), z0 + (k >> 4), st));
        int solid = tall ? c.getSectionIndex(low - 6) : 0, roofFrom = c.getSectionIndex(Land.BASE[Land.CAVE] + 64), roofTo = c.getSectionIndex(-48);
        for (int i = 0; tall && i < c.getSectionsCount(); i++)
            if ((i < solid || st == Land.CAVE && i >= roofFrom && i < roofTo) && c.getSections()[i] instanceof SharedSection h) c.getSections()[i] = h.of(Blocks.DEEPSLATE.defaultBlockState());
        int rest = tall ? c.getSectionYFromSectionIndex(solid) << 4 : 0;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int bx = c.getPos().getMinBlockX() + x, bz = c.getPos().getMinBlockZ() + z, strip = tall ? Land.strip(bx) : Land.SEA;
            int f = Land.floor(bx, bz, strip);
            BlockState deep = (strip >= Land.PIT ? Blocks.DEEPSLATE : Blocks.STONE).defaultBlockState();
            BlockState top = (strip == Land.SEA ? Blocks.GRASS_BLOCK : strip == Land.TOP ? Blocks.SNOW_BLOCK : Blocks.DEEPSLATE).defaultBlockState();
            for (int y = tall ? rest : f - 6; y < f; y++) cubicproof$put(c, p.set(bx, y, bz), y == f - 1 ? top : deep, a, w);
            if (strip == Land.CAVE) {
                double r = Math.hypot(Math.floorMod(bx + 512, 1024) - 512, Math.floorMod(bz + 512, 1024) - 512); // a hall of 40 blocks round, closed all about
                int roof = f + (r > 40 ? 0 : (int) (14 - r * r / 160) + (bx * 7 + bz * 5 & 3));
                for (int y = roof; y < Land.BASE[Land.CAVE] + 64; y++) cubicproof$put(c, p.set(bx, y, bz), deep, a, w);
                int g = Land.floor(bx, bz, Land.SEA);
                for (int y = -48; y < g; y++) cubicproof$put(c, p.set(bx, y, bz), (y == g - 1 ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), a, w);
            }
        }
        cir.setReturnValue(CompletableFuture.completedFuture(c));
    }

    private static void cubicproof$put(ChunkAccess c, BlockPos p, BlockState s, Heightmap a, Heightmap w) {
        c.setBlockState(p, s, 0);
        a.update(p.getX() & 15, p.getY(), p.getZ() & 15, s);
        w.update(p.getX() & 15, p.getY(), p.getZ() & 15, s);
    }
}
