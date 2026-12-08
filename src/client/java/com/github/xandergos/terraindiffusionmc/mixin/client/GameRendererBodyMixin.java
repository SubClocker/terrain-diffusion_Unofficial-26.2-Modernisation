package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.BodyMotion;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Body temperature (#70): shivering tremor, cold sway and heat wobble of the view, next to vanilla's hurt tilt. */
@Mixin(GameRenderer.class)
public abstract class GameRendererBodyMixin {
    @Inject(method = "bobHurt", at = @At("TAIL"))
    private void terrainDiffusion$bodyMotion(CameraRenderState camera, PoseStack pose, CallbackInfo ci) {
        BodyMotion.camera(pose);
        com.github.xandergos.terraindiffusionmc.client.WindFxMotion.camera(pose);
    }
}
