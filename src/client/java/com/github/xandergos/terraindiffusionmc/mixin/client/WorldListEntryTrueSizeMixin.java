package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** What the list says over the picture of a 1:1 world that cannot be played here, in place of "created by an incompatible version". */
@Mixin(targets = "net.minecraft.client.gui.screens.worldselection.WorldSelectionList$WorldListEntry")
public abstract class WorldListEntryTrueSizeMixin {
    @Shadow
    @Final
    private LevelSummary summary;

    @ModifyExpressionValue(method = "extractContent", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/gui/screens/worldselection/WorldSelectionList;INCOMPATIBLE_VERSION_TOOLTIP:Lnet/minecraft/network/chat/Component;"))
    private Component terrainDiffusionMc$why(Component text) {
        return TrueSize.marked(summary.levelVersion().minecraftVersion()) && TrueSize.obstacle() != null ? TrueSize.obstacle() : text;
    }
}
