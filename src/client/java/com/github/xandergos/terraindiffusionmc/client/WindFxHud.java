package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.client.WindHazardClient.Source;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

import java.util.Random;

/**
 * Wind in the eyes (#74): blowing rain, snow, sand or dust in strong wind with an unprotected head. GUI layers drawn
 * right after the body overlays, so they look the same with and without shaders: a haze tinted by what blows, a
 * watery vignette, squinting lids from the top and bottom, streaks (rain), soft flakes (snow) or fast grains (sand,
 * dust) blown across the view or out from its centre when facing into the wind, and a short blink at a sharp gust.
 * The {@code wind_vision} setting makes it fainter and steady with nothing moving (reduced) or turns it off; F1 hides
 * it; vanilla's Distortion Effects scales the moving parts.
 */
public final class WindFxHud implements HudElement {
    static final Identifier VIGNETTE = Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "textures/misc/body_vignette.png");
    static final Identifier SMEAR = Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "textures/misc/wind_smear.png");
    private static final int MAX = 80;

    private final float[] px = new float[MAX], py = new float[MAX], life = new float[MAX], span = new float[MAX],
            size = new float[MAX];
    private final Random rng = new Random();
    private long lastNanos;
    private float blink;
    private int lastBlinkMs = -100000;

    private static int tint(Source s) {
        return switch (s) {
            case RAIN -> 0xCFE3F0;
            case SNOW -> 0xF4F8FF;
            case SAND -> 0xD8B57A;
            case RED_SAND -> 0xC2703A;
            case DUST -> 0xA08A6A;
            case NONE -> 0xDDE6EE;
        };
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        ClientSettings.WindVision setting = ClientSettings.windVision();
        float i = WindHazardClient.intensity();
        if (player == null || mc.gui.hud.isHidden() || setting == ClientSettings.WindVision.OFF || i < 0.02f
                || mc.options.getCameraType() != CameraType.FIRST_PERSON) {
            java.util.Arrays.fill(life, 0f);
            blink = 0f;
            return;
        }
        boolean reduced = setting == ClientSettings.WindVision.REDUCED;
        float motion = reduced ? 0f : mc.options.screenEffectScale().get().floatValue();
        Source src = WindHazardClient.source();
        int rgb = tint(src);
        int w = g.guiWidth(), h = g.guiHeight();
        double t = (System.currentTimeMillis() % 3_600_000L) / 1000.0;
        float k = reduced ? 0.5f : 1f;
        boolean gritty = src == Source.SAND || src == Source.RED_SAND || src == Source.DUST;

        // haze: a flat tint that lowers the contrast
        if (i > 0.05f) g.fill(0, 0, w, h, ARGB.color(clamp((gritty ? 0.22f : 0.10f) * i * k), rgb));
        // watery vignette, shimmering at the edge
        if (i > 0.05f) {
            float shimmer = reduced ? 1f : 1f + 0.15f * (float) Math.sin(t * 2 * Math.PI * 0.5);
            blit(g, VIGNETTE, ARGB.color(clamp(0.45f * i * k * shimmer), 0xE8F2FF), w, h);
            blit(g, SMEAR, ARGB.color(clamp(0.55f * i * k * shimmer), gritty ? rgb : 0xF0F6FF), w, h);
        }
        // streaks, flakes or grains
        if (!reduced && motion > 0.05f && i > 0.1f) particles(g, mc, player, src, rgb, i, motion, dt, w, h);
        // squinting lids (and a short blink at a sharp gust when facing into it)
        float lid = i > 0.15f ? 0.14f * i * h : 0f;
        if (!reduced) {
            lid += 0.04f * h * Math.min(1f, WindHazardClient.gustExcess() * 2f) * i;
            int ms = (int) (now / 1_000_000L);
            if (WindHazardClient.gustOnsetAge() == 0 && i > 0.5f && WindHazardClient.facing(player) > 0.7
                    && ms - lastBlinkMs > 4000) {
                lastBlinkMs = ms;
                blink = 1f;
            }
            if (blink > 0f) {
                lid = Math.max(lid, h * 0.5f * blink);
                blink = Math.max(0f, blink - dt / 0.12f);
            }
        } else {
            lid *= 0.5f;
        }
        if (lid >= 1f) {
            int lh = Math.min(h / 2 + 1, Math.round(lid));
            int dark = ARGB.color(0.92f, 0x0A0806), clear = ARGB.color(0f, 0x0A0806);
            g.fillGradient(0, 0, w, lh, dark, clear);
            g.fillGradient(0, h - lh, w, h, clear, dark);
        }
    }

    /** Screen-space particles: across the view with a side wind, out from the centre facing into it. */
    private void particles(GuiGraphicsExtractor g, Minecraft mc, LocalPlayer p, Source src, int rgb, float i,
                           float motion, float dt, int w, int h) {
        float yaw = p.getYRot() * Mth.DEG_TO_RAD;
        float lx = -Mth.sin(yaw), lz = Mth.cos(yaw);       // look
        float rx = -Mth.cos(yaw), rz = -Mth.sin(yaw);      // right
        float wx = WindHazardClient.dirX(), wz = WindHazardClient.dirZ();
        float side = wx * rx + wz * rz;                     // + blows to the right of the view
        float along = wx * lx + wz * lz;                    // − blows into the face
        float speed = WindHazardClient.windSpeed() / 20f;   // about 1..1.9
        boolean rain = src == Source.RAIN, snow = src == Source.SNOW, grit = !rain && !snow;
        float base = (rain ? 900f : snow ? 420f : 1300f) * speed * motion;
        int n = Math.min(MAX, Math.round(MAX * i));
        float cx = w * 0.5f, cy = h * 0.5f;
        int col = ARGB.color(clamp((rain ? 0.35f : snow ? 0.6f : 0.55f) * Math.min(1f, i * 1.3f)), rgb);
        for (int k = 0; k < MAX; k++) {
            if (k >= n) {
                life[k] = 0f;
                continue;
            }
            if (life[k] <= 0f) {
                px[k] = rng.nextFloat() * w;
                py[k] = rng.nextFloat() * h;
                span[k] = (rain ? 0.12f : snow ? 0.35f : 0.18f) * (0.6f + 0.8f * rng.nextFloat());
                life[k] = span[k];
                size[k] = 0.6f + 0.8f * rng.nextFloat();
            }
            // velocity: sideways with the cross wind, outward from the centre with a head wind, down with gravity
            float ox = px[k] - cx, oy = py[k] - cy, ol = (float) Math.max(1.0, Math.hypot(ox, oy));
            float radial = Math.max(0f, -along);
            float vx = base * (side + radial * ox / ol * 1.2f);
            float vy = base * (radial * oy / ol * 1.2f) + (rain ? 0.6f * base * 0.4f : snow ? 0.15f * base : 0f);
            px[k] += vx * dt;
            py[k] += vy * dt;
            life[k] -= dt;
            float fade = Math.min(1f, Math.min(life[k], span[k] - life[k]) / (span[k] * 0.3f));
            if (fade <= 0f) continue;
            int c = ARGB.color(clamp(ARGB.alphaFloat(col) * fade), rgb);
            float vl = (float) Math.hypot(vx, vy);
            if (rain || (grit && vl > 1f)) {
                float len = rain ? Math.min(40f, 6f + vl * 0.03f) * size[k] : Math.min(6f, 1.5f + vl * 0.004f);
                g.pose().pushMatrix();
                g.pose().translate(px[k], py[k]);
                g.pose().rotate((float) Math.atan2(vy, vx));
                g.fill(0, 0, Math.max(1, Math.round(len)), 1, c);
                g.pose().popMatrix();
            } else {
                int s = snow ? Math.max(1, Math.round(2f * size[k])) : 1;
                int x = Math.round(px[k]), y = Math.round(py[k]);
                g.fill(x, y, x + s, y + s, c);
            }
        }
    }

    private static void blit(GuiGraphicsExtractor g, Identifier tex, int argb, int w, int h) {
        g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 0f, 0f, w, h, w, h, argb);
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
