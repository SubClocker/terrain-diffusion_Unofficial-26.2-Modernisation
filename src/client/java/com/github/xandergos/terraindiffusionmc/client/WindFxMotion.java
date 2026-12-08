package com.github.xandergos.terraindiffusionmc.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

/**
 * Wind in the eyes (#74): a small flinch of the view (a roll of at most 0.6° times the sting) at the onset of each
 * gust, applied to the render's pose only (never the aim). Full setting only, scaled by vanilla's Distortion Effects.
 */
public final class WindFxMotion {
    private WindFxMotion() {
    }

    private static float flinch;
    private static float sign = 1f;
    private static long lastNanos;
    private static int lastAge = Integer.MAX_VALUE;

    /** At the end of GameRenderer#bobHurt (after the body motion). */
    public static void camera(PoseStack pose) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.25f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        boolean on = mc.player != null && ClientSettings.windVision() == ClientSettings.WindVision.FULL
                && mc.options.getCameraType() == CameraType.FIRST_PERSON && !mc.gui.hud.isHidden();
        float scale = on ? mc.options.screenEffectScale().get().floatValue() : 0f;
        int age = WindHazardClient.gustOnsetAge();
        if (on && age < lastAge && age == 0) {
            flinch = Math.max(flinch, 0.6f * WindHazardClient.intensity() * scale);
            sign = WindHazardClient.dirX() * mc.player.getLookAngle().z - WindHazardClient.dirZ() * mc.player.getLookAngle().x > 0 ? 1f : -1f;
        }
        lastAge = age;
        flinch = Math.max(0f, flinch - flinch * Math.min(1f, dt * 3f) - 0.0005f);
        if (flinch < 0.005f) return;
        pose.mulPose(Axis.ZP.rotationDegrees(sign * flinch));
    }
}
