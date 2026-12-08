package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects.Stage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;

/**
 * Camera and hand motion of body temperature (#70), applied to the render's pose only (never the aim or the
 * rotation the server sees): a fast tremor while shivering hard (moderate hypothermia), a slow clumsy sway at
 * severe and critical hypothermia, a slow wobble at heat exhaustion and worse, and hands that shake whenever the body
 * shivers. Scaled by vanilla's Distortion Effects; none at the "reduced" setting (hands at half), none when off.
 */
public final class BodyMotion {
    private BodyMotion() {
    }

    private static float tremor, sway, wobble;
    private static long lastNanos;

    private static double seconds() {
        return (System.nanoTime() / 1_000_000L % 3_600_000L) / 1000.0;
    }

    /** Smooth noise -1..1 near 10 Hz. */
    private static double shake(double t, double phase) {
        return (Math.sin(t * 2 * Math.PI * 9.1 + phase) + 0.7 * Math.sin(t * 2 * Math.PI * 10.7 + 2.1 * phase)
                + 0.5 * Math.sin(t * 2 * Math.PI * 11.3 + 3.7 * phase)) / 2.2;
    }

    /** At the end of GameRenderer#bobHurt: roll and pitch the view. */
    public static void camera(PoseStack pose) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.25f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        boolean on = mc.player != null && ClientSettings.bodyEffects() == ClientSettings.BodyEffects.FULL
                && ClientBody.effectsVisible();
        float scale = on ? mc.options.screenEffectScale().get().floatValue() : 0f;
        Stage st = on ? ClientBody.stage() : Stage.NORMAL;
        float tremorT = st == Stage.MODERATE_COLD ? 0.25f * ClientBody.shiver() : 0f;
        float swayT = st == Stage.SEVERE_COLD || st == Stage.CRITICAL_COLD ? 0.8f : 0f;
        float wobbleT = switch (st) {
            case HEAT_EXHAUSTION -> 1.0f;
            case HEAT_STROKE -> 2.0f;
            case CRITICAL_HEAT -> 2.5f;
            default -> 0f;
        };
        float a = 1f - (float) Math.exp(-dt);
        tremor += (tremorT * scale - tremor) * a;
        sway += (swayT * scale - sway) * a;
        wobble += (wobbleT * scale - wobble) * a;
        if (tremor < 0.002f && sway < 0.002f && wobble < 0.002f) return;
        double t = seconds();
        float roll = (float) (tremor * shake(t, 0) + sway * Math.sin(t * 2 * Math.PI * 0.25)
                + wobble * Math.sin(t * 2 * Math.PI * 0.2));
        float pitch = (float) (tremor * shake(t, 1.3) + wobble * 0.6 * Math.sin(t * 2 * Math.PI * 0.13 + 1.0));
        pose.mulPose(Axis.ZP.rotationDegrees(roll));
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
    }

    /** At the start of ItemInHandRenderer#submitHandsWithItems (the caller pushes the pose): shaking hands. */
    public static void hands(PoseStack pose) {
        ClientSettings.BodyEffects setting = ClientSettings.bodyEffects();
        if (setting == ClientSettings.BodyEffects.OFF || !ClientBody.effectsVisible()) return;
        float shiver = ClientBody.shiver();
        if (shiver <= 0.1f) return;
        double amp = 0.004 * shiver * (setting == ClientSettings.BodyEffects.REDUCED ? 0.5 : 1.0);
        double t = seconds();
        pose.translate(amp * shake(t, 0.4), amp * shake(t, 2.2), 0.0);
    }
}
