package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.TrueSizeRefusal;
import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import com.github.xandergos.terraindiffusionmc.world.RecreatedWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.RegistryLayer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.storage.LevelDataAndDimensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * A new world-creation screen starts from the defaults: the Terrain Diffusion choices of an
 * earlier, cancelled creation (scale, rivers, biome switches, continent size, planet, start month, ...) are
 * forgotten, so they cannot slip silently into the next world.
 */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void terrainDiffusionMc$clearPendingChoices(CallbackInfo ci) {
        RecreatedWorld.forget();
    }

    /** No new 1:1 world where none can be opened again, whatever way it was chosen: before its folder is made. */
    @Inject(method = "createWorldAndCleanup", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$refuse(LayeredRegistryAccess<RegistryLayer> registries, LevelDataAndDimensions.WorldDataAndGenSettings world, Optional<GameRules> rules, CallbackInfo ci) {
        if (TrueSize.obstacle() == null || !TrueSize.is(world.genSettings())) return;
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.gui.setScreen(TrueSizeRefusal.notMade(minecraft, () -> minecraft.gui.setScreen((CreateWorldScreen) (Object) this)));
        ci.cancel();
    }

    /** "Re-create": the world type of the old world, which the game does not find by itself. */
    @WrapOperation(method = "createFromExisting", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/presets/WorldPresets;fromSettings(Lnet/minecraft/world/level/levelgen/WorldDimensions;)Ljava/util/Optional;"))
    private static Optional<ResourceKey<WorldPreset>> terrainDiffusionMc$sameWorldType(WorldDimensions old, Operation<Optional<ResourceKey<WorldPreset>>> found) {
        return RecreatedWorld.worldType(old, found.call(old));
    }

    /** "Re-create": the screen has just forgotten everything; now it gets the choices of the world it repeats. */
    @Inject(method = "createFromExisting", at = @At("RETURN"))
    private static void terrainDiffusionMc$sameChoices(CallbackInfoReturnable<CreateWorldScreen> cir) {
        RecreatedWorld.choose();
    }
}
