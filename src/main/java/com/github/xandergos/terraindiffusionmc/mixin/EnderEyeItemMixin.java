package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.EnderEyeItem;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * A located stronghold is reported at Y 0, which is about stronghold depth for a sea level of 63. With a lowered
 * sea level (scales 7 and 8) strongholds lie hundreds of blocks deeper, so an eye of ender near one flew up into
 * the sky towards Y 0: the target is moved down by the same shift as the strongholds.
 */
@Mixin(EnderEyeItem.class)
public class EnderEyeItemMixin {
    @Redirect(method = "use", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;findNearestMapStructure(Lnet/minecraft/tags/TagKey;Lnet/minecraft/core/BlockPos;IZ)Lnet/minecraft/core/BlockPos;"))
    private BlockPos terrainDiffusionMc$strongholdDepth(ServerLevel level, TagKey<Structure> tag, BlockPos from, int radius, boolean skipKnown) {
        BlockPos pos = level.findNearestMapStructure(tag, from, radius, skipKnown);
        if (pos == null) return null;
        int shift = SeaLevelShift.forGenerator(level.getChunkSource().getGenerator());
        return shift == 0 ? pos : pos.offset(0, shift, 0);
    }
}
