package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.BuriedRock;
import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The first other block set in a shared section gives the column a section of its own there. */
@Mixin({LevelChunk.class, ProtoChunk.class})
public abstract class SetBlockTallMixin {
    @ModifyExpressionValue(method = "setBlockState", at = @At(value = "INVOKE", target = "getSection(I)Lnet/minecraft/world/level/chunk/LevelChunkSection;"))
    private LevelChunkSection td$own(LevelChunkSection s, @Local(argsOnly = true) BlockPos pos, @Local(argsOnly = true) BlockState state) {
        if (!(s instanceof SharedSection h) || h.block == state) return s;
        ChunkAccess c = (ChunkAccess) (Object) this;
        LevelChunkSection own = h.own();
        SharedSection.put(c.getSections(), c.getSectionIndex(pos.getY()), own);
        BuriedRock.opened(c, pos);
        return own;
    }

    @WrapOperation(method = "setBlockState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;updateSectionStatus(Lnet/minecraft/core/BlockPos;Z)V"))
    private void td$emptied(LevelLightEngine light, BlockPos pos, boolean empty, Operation<Void> op) {
        ChunkAccess c = (ChunkAccess) (Object) this;
        if (empty && c.getSectionsCount() > SharedSection.GAME_MOST) BuriedRock.emptied(light, c, pos);
        op.call(light, pos, empty);
    }
}
