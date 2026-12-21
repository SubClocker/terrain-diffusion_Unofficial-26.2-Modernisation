package com.github.xandergos.terraindiffusionmc.client;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.weather.sun.LocalSun;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * A small calendar in a top corner: the day, the month and the year of the world, counted from
 * the 1st of the world's start month in year 1 when the world began (a day is a game day, sleeping
 * through the night included; a year has 365 of them). The server's calendar offset (start month,
 * {@code /td-date}) comes in through {@link Season}. Shown unless switched off in the settings or the HUD is
 * hidden (F1); below the weather display when that is in the same corner.
 *
 * <p>On a planet world (time zones, {@code LocalSun.longitudeOffsetHours}) the date is the local date where the
 * player stands (it changes at local 06:00; the date line is at ±180°) and a second line gives the time: the zone
 * time a clock there would show, the zone, and the local solar time the sun keeps (which the day, the light and the
 * mobs follow):
 *
 * <pre>  14 Mar, Year 1
 *  09:56 UTC+7 · sun 09:32  </pre>
 */
public final class CalendarHud implements HudElement {
    private static final int PAD = 2, WHITE = 0xFFFFFFFF, GREY = 0xFFD0D0D0;
    /** How long the calendar waits for a remote server's offset (a server without the mod never sends one). */
    private static final long OFFSET_WAIT_MS = 3000;
    /** 0 once the offset is known; otherwise when the wait for it began. */
    private static volatile long awaitingSince;

    /** On joining a remote server: hide the calendar until its offset arrives (or the wait runs out). */
    static void awaitOffset() { awaitingSince = Math.max(1L, System.currentTimeMillis()); }
    /** The server's calendar offset has been received (or is shared with the integrated server). */
    static void markOffsetKnown() { awaitingSince = 0L; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (!ClientSettings.calendar() || level == null || mc.player == null || mc.gui.hud.isHidden()) return;
        long since = awaitingSince;
        if (since != 0L) {   // not 1 January for a moment on a world that starts in July
            if (System.currentTimeMillis() - since < OFFSET_WAIT_MS) return;
            awaitingSince = 0L;
        }
        long clock = level.getOverworldClockTime();
        double px = mc.player.getX();
        long local = LocalSun.localClock(level, px, clock);   // the clock itself off planet worlds
        String text = Season.format(Season.dayIndex(local));
        String time = null;
        if (WorldPlanet.active() && LocalSun.active(level)) {
            int zone = LocalSun.zoneOffsetHours(level, px);
            time = SolarTime.formatTime(SolarTime.localClock(clock, zone)) + " " + SolarTime.formatZone(zone)
                    + " \u00b7 sun " + SolarTime.formatTime(local);
        }

        Font font = mc.font;
        int lines = time == null ? 1 : 2;
        int w = PAD + Math.max(font.width(text), time == null ? 0 : font.width(time)) + PAD, h = PAD + 10 * lines - 1 + PAD - 1;
        float scale = ClientSettings.hudScale() / 100f;
        float sw = w * scale;
        boolean right = ClientSettings.calendarPosition() == ClientSettings.CalendarPosition.TOP_RIGHT;
        float x = right ? g.guiWidth() - sw - 2 : 2;
        float y = 2 + (right ? WeatherHud.topRightBottom : WeatherHud.topLeftBottom);

        g.pose().pushMatrix();
        g.pose().translate(Math.round(x), Math.round(y));
        if (scale != 1f) g.pose().scale(scale, scale);
        int alpha = Math.round(ClientSettings.hudBackground() * 2.55f);
        if (alpha > 0) g.fill(0, 0, w, h, alpha << 24);
        g.text(font, text, PAD, PAD, WHITE, true);
        if (time != null) g.text(font, time, PAD, PAD + 10, GREY, true);
        g.pose().popMatrix();
    }
}
