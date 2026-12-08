package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.BodyMotion;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Body temperature (#70): hands shake while shivering. The pose is pushed here and popped at every return. */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererBodyMixin {
    @Inject(method = "submitHandsWithItems", at = @At("HEAD"))
    private void terrainDiffusion$bodyTremor(float partial, PoseStack pose, SubmitNodeCollector collector,
                                             LocalPlayer player, int light, CallbackInfo ci) {
        pose.pushPose();
        BodyMotion.hands(pose);
    }

    @Inject(method = "submitHandsWithItems", at = @At("RETURN"))
    private void terrainDiffusion$bodyTremorEnd(float partial, PoseStack pose, SubmitNodeCollector collector,
                                                LocalPlayer player, int light, CallbackInfo ci) {
        pose.popPose();
    }
}
