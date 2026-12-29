package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.BulkSectionAccess;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Ores are the only thing that is set into a section past its column: a shared one gives the column its own first, as in {@link SetBlockTallMixin}. */
@Mixin(OreFeature.class)
public abstract class TallOreMixin {
    @WrapOperation(method = "doPlace", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState td$own(LevelChunkSection s, int x, int y, int z, BlockState ore, boolean lock, Operation<BlockState> op,
                              @Local(argsOnly = true) WorldGenLevel level, @Local BlockPos.MutableBlockPos pos, @Local BulkSectionAccess bulk) {
        if (!(s instanceof SharedSection h) || h.block == ore) return op.call(s, x, y, z, ore, lock);
        ChunkAccess c = level.getChunk(pos);
        int i = c.getSectionIndex(pos.getY());
        LevelChunkSection own = h.own();
        own.acquire(); // the access lets go of all it holds when it is done
        SharedSection.put(c.getSections(), i, own);
        ((BulkSections) bulk).td$held().put(SectionPos.asLong(pos), own);
        ((BulkSections) bulk).td$last(own);
        BuriedRock.opened(c, pos);
        return op.call(own, x, y, z, ore, lock);
    }
}
