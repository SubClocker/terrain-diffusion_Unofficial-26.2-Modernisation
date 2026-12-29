package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.StartProgress;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The first land of a world can take a minute and more: one line at the bottom of the loading screen says what is being done. */
@Mixin(LevelLoadingScreen.class)
public abstract class LevelLoadingScreenMixin extends Screen {
    private LevelLoadingScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void terrainDiffusionMc$progress(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        int seconds = StartProgress.seconds(), waiting = LocalTerrainProvider.tilesWaiting();
        Component line = switch (StartProgress.stage()) {
            case NONE -> null;
            case MODELS -> Component.translatable("terrain-diffusion-mc.loading.models", seconds);
            case PLANET_MAP -> Component.translatable("terrain-diffusion-mc.loading.planet_map", seconds);
            case SPAWN -> Component.translatable("terrain-diffusion-mc.loading.spawn", seconds);
            case LAND -> waiting == 0 ? null : Component.translatable("terrain-diffusion-mc.loading.land", StartProgress.tilesMade(), waiting);
        };
        if (line != null) graphics.centeredText(this.font, line, this.width / 2, this.height - 20, 0xFFAAAAAA);
    }
}
