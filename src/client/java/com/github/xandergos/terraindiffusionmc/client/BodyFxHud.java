package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects;
import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects.Stage;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

/**
 * Screen overlays of body temperature (#70), drawn as a HUD layer right after vanilla's camera overlays, so they look
 * the same with and without shaders: frost at the screen's edge when cold (vanilla's powder-snow texture), a warm
 * vignette when hot, a dark tunnel at the severe and critical stages either side, and a faint warm tint during
 * "paradoxical warmth". Each eases toward its stage's strength. The {@code body_effects} setting makes them fainter
 * and steady (reduced) or turns them off; F1 hides them.
 */
public final class BodyFxHud implements HudElement {
    static final Identifier FROST = Identifier.withDefaultNamespace("textures/misc/powder_snow_outline.png");
    static final Identifier VIGNETTE = Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "textures/misc/body_vignette.png");
    private static final int HEAT_RGB = 0xFF6A2A, WARM_RGB = 0xFFB070;

    private float frost, heat, dark, warm;
    private long lastNanos;

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.25f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        ClientSettings.BodyEffects setting = ClientSettings.bodyEffects();
        boolean on = player != null && !mc.gui.hud.isHidden() && setting != ClientSettings.BodyEffects.OFF
                && ClientBody.effectsVisible();
        if (!on) {
            frost = heat = dark = warm = 0f;
            return;
        }
        boolean reduced = setting == ClientSettings.BodyEffects.REDUCED;
        Stage st = ClientBody.stage();
        boolean paradox = (ClientBody.bits() & BodyEffects.BIT_PARADOX) != 0;
        double t = (System.currentTimeMillis() % 3_600_000L) / 1000.0;

        float frostT = switch (st) {
            case MILD_COLD -> 0.15f;
            case MODERATE_COLD -> 0.35f;
            case SEVERE_COLD -> 0.55f;
            case CRITICAL_COLD -> 0.75f;
            default -> 0f;
        };
        float heatT = switch (st) {
            case HEAT_STRESS -> 0.12f;
            case HEAT_EXHAUSTION -> 0.25f + (reduced ? 0f : 0.08f * (float) Math.sin(t * 2 * Math.PI * 0.5));
            case HEAT_STROKE -> 0.40f;
            case CRITICAL_HEAT -> 0.50f;
            default -> 0f;
        };
        float darkT = switch (st) {
            case SEVERE_COLD, HEAT_STROKE -> 0.25f;
            case CRITICAL_COLD, CRITICAL_HEAT -> 0.45f;
            default -> 0f;
        };
        if (darkT > 0 && !reduced) darkT += 0.1f * (float) Math.sin(t * 2 * Math.PI * 0.3);
        float warmT = 0f;
        if (paradox) {
            frostT *= 0.3f;
            if (!reduced) warmT = 0.1f;
        }
        if (reduced) {
            frostT *= 0.5f;
            heatT *= 0.5f;
            darkT *= 0.5f;
        }
        float a = 1f - (float) Math.exp(-dt);   // about 1/s
        frost += (frostT - frost) * a;
        heat += (heatT - heat) * a;
        dark += (darkT - dark) * a;
        warm += (warmT - warm) * Math.min(1f, a * 3f);

        int w = g.guiWidth(), h = g.guiHeight();
        if (dark > 0.005f) blit(g, VIGNETTE, ARGB.color(clamp(dark), 0x000000), w, h);
        if (heat > 0.005f) blit(g, VIGNETTE, ARGB.color(clamp(heat), HEAT_RGB), w, h);
        if (warm > 0.005f) g.fill(0, 0, w, h, ARGB.color(clamp(warm), WARM_RGB));
        if (frost > 0.005f) blit(g, FROST, ARGB.white(clamp(frost)), w, h);
    }

    private static void blit(GuiGraphicsExtractor g, Identifier tex, int argb, int w, int h) {
        g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 0f, 0f, w, h, w, h, argb);
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
