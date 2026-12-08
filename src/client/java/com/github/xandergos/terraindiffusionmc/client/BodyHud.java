package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.body.BodyPayload;
import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

import java.util.Locale;

/**
 * The body temperature meter: a small thermometer lying above the hearts (and the armour row), from a bulb in the
 * colour of the state through a tube filled from 31 to 42 degC, cold blue to hot red, ticks at 32, 35, 37, 38.5 and
 * 40, and a chevron for the trend (two when it moves fast). Below 32 or above 40 the bulb pulses. Hidden in creative
 * and spectator, when the server does not run body temperature, or when switched off in the settings.
 *
 * <pre>
 *   (●)[███████████|··········] ▼
 *   ♥♥♥♥♥♥♥♥♥♥
 * </pre>
 */
public final class BodyHud implements HudElement {
    static final float LO = 31f, HI = 42f;
    private static final int TUBE = 64, FRAME = 0xFF1E1E1E, INNER = 0x90000000, TICK = 0xFF000000;
    private static final int UP = 0xFFFF5A1F, DOWN = 0xFF3FB6F5;
    private static final float[][] STOPS = {
            {31f, 0x1E, 0x3C, 0xFF}, {33.5f, 0x2F, 0x7B, 0xFF}, {35f, 0x3F, 0xB6, 0xF5}, {36.5f, 0xBF, 0xE6, 0xFF},
            {37f, 0xE8, 0xF2, 0xE8}, {37.5f, 0xFF, 0xE9, 0xA0}, {38.5f, 0xFF, 0xB0, 0x30}, {40f, 0xFF, 0x5A, 0x1F},
            {42f, 0xD0, 0x10, 0x10}};
    /** Band colours (SEVERE_HYPO .. HEAT_STROKE) for the bulb. */
    private static final float[] BAND_T = {31.5f, 33.5f, 35.8f, 37f, 38f, 39.3f, 41.5f};

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.gui.hud.isHidden() || ClientSettings.bodyMeter() == ClientSettings.BodyMeter.OFF
                || !ClientBody.visible()) {
            return;
        }
        float core = ClientBody.smoothedCore();
        if (Float.isNaN(core)) return;
        int gw = g.guiWidth(), gh = g.guiHeight();
        // vanilla's health and armour geometry (Gui#extractPlayerHealth)
        int left = gw / 2 - 91, healthTop = gh - 39;
        float maxHealth = Math.max(player.getMaxHealth(), 1f);
        int absorption = Mth.ceil(player.getAbsorptionAmount());
        int rows = Mth.ceil((maxHealth + absorption) / 2f / 10f);
        int rowH = Math.max(10 - (rows - 2), 3);
        int top = healthTop - (rows - 1) * rowH - (player.getArmorValue() > 0 ? 10 : 0);
        int y = top - 9, x = left;

        float pulse = 1f;
        if (core < 32f || core > 40f) {
            double t = (System.currentTimeMillis() % 800L) / 800.0;
            pulse = (float) (0.6 + 0.4 * Math.sin(t * 2 * Math.PI));
        }
        // bulb 7×7 and tube 64×5 with a 1 px frame
        int bulb = colour(BAND_T[Math.min(BAND_T.length - 1, Math.max(0, ClientBody.band()))]);
        g.fill(x + 1, y, x + 6, y + 7, FRAME);
        g.fill(x, y + 1, x + 7, y + 6, FRAME);
        g.fill(x + 1, y + 1, x + 6, y + 6, withAlpha(bulb, pulse));
        int tx = x + 6, ty = y + 1;
        g.fill(tx, ty, tx + TUBE + 2, ty + 5, FRAME);
        g.fill(tx + 1, ty + 1, tx + 1 + TUBE, ty + 4, INNER);
        float frac = Mth.clamp((core - LO) / (HI - LO), 0f, 1f);
        int fillW = Math.round(frac * TUBE);
        // the fill in its colour by position (a gradient up to the core), drawn per 2 px
        for (int i = 0; i < fillW; i += 2) {
            float t = LO + (HI - LO) * (i + 1f) / TUBE;
            g.fill(tx + 1 + i, ty + 1, tx + 1 + Math.min(fillW, i + 2), ty + 4, colour(Math.min(t, core)));
        }
        for (float m : new float[]{32f, 35f, 38.5f, 40f}) {
            int px = tx + 1 + Math.round((m - LO) / (HI - LO) * TUBE);
            g.fill(px, ty + 1, px + 1, ty + 4, TICK);
        }
        int p37 = tx + 1 + Math.round((37f - LO) / (HI - LO) * TUBE);
        g.fill(p37, ty - 1, p37 + 1, ty + 6, TICK);

        // trend chevrons
        float trend = ClientBody.value(BodyPayload.TREND);
        int cx = tx + TUBE + 4;
        if (!Float.isNaN(trend) && Math.abs(trend) >= 0.03f) {
            boolean up = trend > 0;
            int col = up ? UP : DOWN;
            int n = Math.abs(trend) >= 0.5f ? 2 : 1;
            int y0 = n == 2 ? y : y + 2;
            for (int k = 0; k < n; k++) chevron(g, cx, y0 + k * 4, up, col);
        }
        if (ClientSettings.bodyLabel() && ClientBody.effectsVisible()) {
            int ly = y;
            boolean air = player.getAirSupply() < player.getMaxAirSupply() || player.isUnderWater();
            if (air || player.getVehicle() instanceof net.minecraft.world.entity.LivingEntity) ly -= 10;
            label(g, mc, cx + 8, ly, pulse);
        }
        if (ClientSettings.bodyMeter() == ClientSettings.BodyMeter.BAR_NUMBER) {
            ClientSettings.TemperatureUnit u = ClientSettings.temperatureUnit();
            String s = String.format(Locale.ROOT, "%.1f%s", u.convert(core), "°");
            g.text(mc.font, s, x - 2 - mc.font.width(s), y, 0xFFFFFFFF, true);
        }
    }

    // 7×7 icons: snowflake, drop, sun, flame
    private static final String[] SNOW = {"#..#..#", ".#.#.#.", "..###..", "#######", "..###..", ".#.#.#.", "#..#..#"};
    private static final String[] DROP = {"...#...", "...#...", "..###..", ".#####.", ".#####.", ".#####.", "..###.."};
    private static final String[] SUN = {"#..#..#", ".#...#.", "..###..", "#.###.#", "..###..", ".#...#.", "#..#..#"};
    private static final String[] FLAME = {"...#...", "..##...", "..###..", ".####.#", ".######", "#######", ".#####."};

    /** The effect stage's icon and word right of the trend chevrons (#70). */
    private static void label(GuiGraphicsExtractor g, Minecraft mc, int x, int y, float pulse) {
        BodyEffects.Stage st = ClientBody.stage();
        float shiver = ClientBody.shiver();
        String text;
        String[] icon;
        int col;
        if (st == BodyEffects.Stage.NORMAL) {
            if (shiver <= 0.25f) return;
            text = "Shivering";
            icon = DROP;
            col = 0xFF9FD8FF;
        } else if (st.cold()) {
            text = st.shortLabel;
            icon = SNOW;
            col = switch (st) {
                case MILD_COLD -> 0xFFA8DCFF;
                case MODERATE_COLD -> 0xFF6FB8FF;
                case SEVERE_COLD -> 0xFF4A8BFF;
                default -> 0xFF7FA0FF;
            };
        } else {
            text = st.shortLabel;
            icon = st.ordinal() >= BodyEffects.Stage.HEAT_STROKE.ordinal() ? FLAME
                    : st == BodyEffects.Stage.HEAT_STRESS ? SUN : DROP;
            col = switch (st) {
                case HEAT_STRESS -> 0xFFFFC860;
                case HEAT_EXHAUSTION -> 0xFFFF9A3A;
                case HEAT_STROKE -> 0xFFFF5A2A;
                default -> 0xFFFF3020;
            };
        }
        int ic = st.critical() ? withAlpha(col, pulse) : col;
        for (int r = 0; r < 7; r++) {
            for (int c = 0; c < 7; c++) {
                if (icon[r].charAt(c) == '#') g.fill(x + c, y + r, x + c + 1, y + r + 1, ic);
            }
        }
        g.text(mc.font, text, x + 9, y, col, true);
        if (ClientBody.mode() == 1) {
            g.text(mc.font, " (visual)", x + 9 + mc.font.width(text), y, 0xFFA0A0A0, true);
        }
    }

    /** A 5×3 chevron pointing up or down at (x, y). */
    private static void chevron(GuiGraphicsExtractor g, int x, int y, boolean up, int c) {
        int a = up ? y : y + 2, b = y + 1, e = up ? y + 2 : y;
        g.fill(x + 2, a, x + 3, a + 1, c);
        g.fill(x + 1, b, x + 4, b + 1, c);
        g.fill(x, e, x + 1, e + 1, c);
        g.fill(x + 4, e, x + 5, e + 1, c);
    }

    private static int withAlpha(int argb, float a) {
        return (Math.round(Mth.clamp(a, 0f, 1f) * 255f) << 24) | (argb & 0xFFFFFF);
    }

    /** The meter's colour at a core temperature. */
    static int colour(float t) {
        if (t <= STOPS[0][0]) return argb(STOPS[0]);
        for (int i = 1; i < STOPS.length; i++) {
            if (t <= STOPS[i][0]) {
                float f = (t - STOPS[i - 1][0]) / (STOPS[i][0] - STOPS[i - 1][0]);
                float[] c = new float[4];
                for (int k = 1; k < 4; k++) c[k] = STOPS[i - 1][k] + (STOPS[i][k] - STOPS[i - 1][k]) * f;
                return argb(c);
            }
        }
        return argb(STOPS[STOPS.length - 1]);
    }

    private static int argb(float[] c) {
        return 0xFF000000 | ((int) c[1] << 16) | ((int) c[2] << 8) | (int) c[3];
    }
}
