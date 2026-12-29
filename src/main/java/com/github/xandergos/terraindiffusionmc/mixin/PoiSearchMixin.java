package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.HeldSections;
import com.github.xandergos.terraindiffusionmc.world.PointsWithin;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * A search for beds, places of work or bells within a radius asks only the heights the radius reaches ({@link PointsWithin}). A search in a square, as nether
 * portals make it, knows no limit up and down and still asks all of them. {@code require = 0}: where another mod has its own search, only the time saved is lost.
 */
@Mixin(value = PoiManager.class, priority = 1500)   // (after Lithium, which puts its own getInRange in the place of the game's)
public abstract class PoiSearchMixin {
    @ModifyArg(method = "getInRange", require = 0, index = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/village/poi/PoiManager;getInSquare(Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/stream/Stream;"))
    private Predicate<Holder<PoiType>> terrainDiffusionMc$heights(Predicate<Holder<PoiType>> type, @Local(argsOnly = true) BlockPos middle, @Local(argsOnly = true) int radius) {
        return PointsWithin.of(type, middle, radius);
    }

    @WrapOperation(method = "getInChunk", require = 0, at = @At(value = "INVOKE", target = "Ljava/util/stream/IntStream;rangeClosed(II)Ljava/util/stream/IntStream;"))
    private IntStream terrainDiffusionMc$onlyThese(int lowest, int highest, Operation<IntStream> all, @Local(argsOnly = true) Predicate<Holder<PoiType>> type, @Local(argsOnly = true) ChunkPos column) {
        PointsWithin within = type instanceof PointsWithin w ? w : null;
        // (a tall world has 1,250 sections and knows those that hold something, also for a search in a square; it is one only with the switch for tall worlds)
        IntStream held = (Object) this instanceof HeldSections store ? store.td$held(column) : null;
        if (within == null) return held == null ? all.call(lowest, highest) : held;
        int from = within.from(lowest, highest), to = within.to(lowest, highest);
        return held == null ? all.call(from, to) : held.filter(y -> y >= from && y <= to);
    }
}
