package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.TrueSizeRefusal;
import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import com.mojang.serialization.Dynamic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The one way by which the window opens a world (the list, a world named at the start): a 1:1 world that cannot be played here ends at a sentence, with nothing
 * written yet. It comes before the game's own question for a backup, before old folders are brought up to date and before any data pack is read.
 */
@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsTrueSizeMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "openWorldCheckVersionCompatibility", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$refuse(LevelStorageSource.LevelStorageAccess world, LevelSummary summary, Dynamic<?> levelData, Runnable onCancel, CallbackInfo ci) {
        if (TrueSize.obstacle() == null) return;
        if (!TrueSize.marked(summary.levelVersion().minecraftVersion()) && !TrueSize.is(world.getLevelPath(LevelResource.ROOT))) return;
        world.safeClose();
        minecraft.gui.setScreen(TrueSizeRefusal.screen(minecraft, onCancel));
        ci.cancel();
    }
}
