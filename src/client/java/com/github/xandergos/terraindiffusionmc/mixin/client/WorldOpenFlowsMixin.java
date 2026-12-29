package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.world.RecreatedWorld;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** "Re-create": the new world starts with the choices of the old one, which only this mod's own files know. */
@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsMixin {
    @Inject(method = "recreateWorldData", at = @At("HEAD"))
    private void terrainDiffusionMc$readChoices(LevelStorageSource.LevelStorageAccess world, CallbackInfoReturnable<com.mojang.datafixers.util.Pair<LevelSettings, WorldCreationContext>> cir) {
        RecreatedWorld.read(world.getLevelPath(LevelResource.ROOT));
    }
}
