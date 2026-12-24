package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.KnownSearch;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.loot.functions.ExplorationMapFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The maps of the cartographers lead to places on known ground, and without one there is no such trade, as in the game when
 * nothing is found. The map in a wreck's chest leads to known ground too if there is a treasure in it; if not, the search
 * goes on in land nobody has seen, because the chest is opened once and the map is what it is for. But the game stands still
 * while the terrain there is made, and with no beach near the game's own search would ask for some forty tiles: it ends after
 * a few, and then the map stays blank, as in the game when there is no treasure.
 */
@Mixin(ExplorationMapFunction.class)
public class ExplorationMapWaitMixin {
    /** Tiles of new terrain for the search of one chest. The shores drawn on its map can ask for four more. */
    @Unique private static final int CHEST_TILES = 12;

    /** Set for the trades of the game, not for its chests. */
    @Shadow @Final private boolean skipKnownStructures;

    @WrapOperation(method = "run", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;findNearestMapStructure(Lnet/minecraft/tags/TagKey;Lnet/minecraft/core/BlockPos;IZ)Lnet/minecraft/core/BlockPos;"))
    private BlockPos terrainDiffusionMc$knownFirst(ServerLevel level, TagKey<Structure> tag, BlockPos from, int radius, boolean skipKnown, Operation<BlockPos> original) {
        BlockPos pos = KnownSearch.of(level, () -> original.call(level, tag, from, radius, skipKnown));
        if (pos != null || skipKnownStructures || !SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) return pos;
        return KnownSearch.of(level, CHEST_TILES, () -> original.call(level, tag, from, radius, skipKnown));
    }

    /** The shores drawn on a cartographer's map: only if the terrain of the whole sheet is at hand. They appear when the player gets there. */
    @WrapOperation(method = "run", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/MapItem;renderBiomePreviewMap(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/item/ItemStack;)V"))
    private void terrainDiffusionMc$knownShores(ServerLevel level, ItemStack map, Operation<Void> original) {
        MapItemSavedData sheet = MapItem.getSavedData(map, level);
        if (skipKnownStructures && sheet != null && SeaLevelShift.isOurs(level.getChunkSource().getGenerator())) {
            int half = (64 << sheet.scale) + 8;
            if (!LocalTerrainProvider.atHand(sheet.centerX - half, sheet.centerZ - half, sheet.centerX + half, sheet.centerZ + half)) return;
        }
        original.call(level, map);
    }
}
