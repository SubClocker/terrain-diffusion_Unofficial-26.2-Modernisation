package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Local time, time zones and the day at a place, for the maps.
 *
 * <p>The convention (shared with the game's planet sun): on a planet the local solar time is the world clock's time
 * plus {@code longitude / 15} hours (east positive; longitude 0 keeps the clock's time). Nautical time zones are 15
 * degrees wide and centred on multiples of 15 degrees: the zone offset is {@code round(longitude / 15)} hours, +12 and
 * -12 meeting at the date line (+-180 degrees). The date changes at local 06:00, where Minecraft's day starts (tick 0).
 * An endless world has no longitude: one shared clock, no offset.
 *
 * <p>The sun is {@link SunModel}'s (declination, hour angle, refraction at sunrise and sunset; no equation of time, so
 * solar noon is 12:00 local solar time).
 */
final class ExplorerTime {
    private ExplorerTime() {}

    private static final double D2R = Math.PI / 180, R2D = 180 / Math.PI;
    private static final String[] MON = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    static boolean planet() {
        return ExplorerPlanet.active();
    }

    /** Hours to add to the world clock for local solar time at a longitude (0 on endless worlds). */
    static double solarOffsetHours(double lonDeg) {
        return planet() && Double.isFinite(lonDeg) ? lonDeg / 15.0 : 0.0;
    }

    /** The nautical zone offset (hours, -12..12) at a longitude; 0 on endless worlds. */
    static int zone(double lonDeg) {
        return planet() && Double.isFinite(lonDeg) ? (int) Math.round(Math.max(-180, Math.min(180, lonDeg)) / 15.0) : 0;
    }

    static long ticks(double hours) {
        return Math.round(hours * 1000.0);
    }

    static String zoneName(int z) {
        return z == 0 ? "UTC" : (z > 0 ? "UTC+" : "UTC\u2212") + Math.abs(z);
    }

    /**
     * The sun at a place: {east, north, up (unit vector), altitude in degrees}. On a planet at its latitude and its
     * local solar time; on an endless world at the effective latitude and the world clock.
     */
    static double[] sun(double phi, double lonDeg, long clock) {
        long local = clock + ticks(solarOffsetHours(lonDeg));
        SunState s = SunModel.at(local, phi, 0, SunModel.climateMode());
        return new double[]{s.dirX(), -s.dirZ(), s.dirY(), s.altitudeDeg()};
    }

    /** Hours from solar noon to the sun's centre crossing altitude h0 (degrees): 12 never below, 0 never above. */
    static double halfDay(double phi, double decDeg, double h0) {
        double f = SunModel.clampPhi(phi) * D2R, d = decDeg * D2R;
        double c = (Math.sin(h0 * D2R) - Math.sin(f) * Math.sin(d)) / (Math.cos(f) * Math.cos(d));
        if (c <= -1) return 12;
        if (c >= 1) return 0;
        return Math.acos(c) * R2D / 15.0;
    }

    static String hhmm(double h) {
        long m = Math.round(h * 60);
        m = Math.floorMod(m, 24 * 60);
        return String.format("%02d:%02d", m / 60, m % 60);
    }

    private static String clockAt(double zoneHour) {
        String s = hhmm(zoneHour);
        if (zoneHour < 0) s += " (day before)";
        else if (zoneHour >= 24) s += " (next day)";
        return s;
    }

    /**
     * The day at a place now, as readout rows [label, value]: local time and zone (planets), date, sunrise, sunset,
     * day length or polar day / night (day n of m), civil dawn and dusk, the sun's altitude and phase.
     *
     * @param phi latitude for the sun (planet: the true one; endless: SunField's effective one)
     * @param lonDeg longitude (NaN on endless worlds)
     */
    static Map<String, Object> day(double phi, double lonDeg, long clock) {
        boolean planet = planet() && Double.isFinite(lonDeg);
        double off = solarOffsetHours(lonDeg);
        int zone = zone(lonDeg);
        long solarClock = clock + ticks(off), zoneClock = clock + ticks(zone);
        double solarHour = Season.hourOfDay(solarClock);
        double zoneHour = Season.hourOfDay(zoneClock);
        // the zone's clock minus local solar time: a sun event at solar time S shows at S + shift on the zone's clock
        double shift = zone - off;
        Map<String, Object> m = new LinkedHashMap<>();
        List<List<String>> rows = new ArrayList<>();
        m.put("planet", planet);
        m.put("phi", Math.round(phi * 100) / 100.0);
        if (planet) {
            m.put("zone", zone);
            m.put("zone_name", zoneName(zone));
            m.put("zone_time", hhmm(zoneHour));
            m.put("solar_time", hhmm(solarHour));
            rows.add(List.of("Local time", hhmm(zoneHour) + " " + zoneName(zone) + " (solar " + hhmm(solarHour) + ")"));
        } else {
            rows.add(List.of("Time", hhmm(zoneHour) + " (one clock: an endless world has no time zones)"));
        }
        int doyZ = Season.dayOfYear(zoneClock);
        int mon = Season.monthOfDoy(doyZ);
        String date = (doyZ - Season.monthStartDoy(mon) + 1) + " " + MON[mon];
        m.put("date", date);
        rows.add(List.of("Date", date + ", year " + Season.year(zoneClock)));

        // today's sun: the declination at local solar noon of today's local date
        int doyS = Season.dayOfYear(solarClock);
        // Season's day starts at 06:00: the calendar day of this solar instant runs 06:00..06:00; its noon is +6 h in
        double noonDoy = doyS + 0.25;
        double dec = SunModel.declinationDeg(noonDoy);
        boolean vanilla = !SunModel.climateMode();
        double half = halfDay(phi, dec, SunModel.H0_DEG);
        double civ = halfDay(phi, dec, -6);
        double dayLen = 2 * half;
        m.put("day_length_h", Math.round(dayLen * 100) / 100.0);
        if (vanilla) {
            rows.add(List.of("Daylight", "vanilla day (weather.sun = vanilla): sunrise 06:00, sunset 18:00 solar"));
        } else if (half >= 12 || half <= 0) {
            boolean polarDay = half >= 12;
            int back = 0, fwd = 0;
            while (back < 365 && polar(phi, noonDoy - back - 1, polarDay)) back++;
            while (fwd < 365 && polar(phi, noonDoy + fwd + 1, polarDay)) fwd++;
            int len = Math.min(365, back + fwd + 1);
            String what = (polarDay ? "polar day" : "polar night") + " (day " + (back + 1) + " of " + len + ")";
            m.put("polar", what);
            rows.add(List.of("Daylight", polarDay ? "24 h: " + what : "0 h: " + what));
            if (!polarDay && civ > 0)
                rows.add(List.of("Civil twilight", clockAt(12 - civ + shift) + " to " + clockAt(12 + civ + shift)));
            else if (!polarDay) rows.add(List.of("Civil twilight", "none today"));
        } else {
            rows.add(List.of("Sunrise / sunset", clockAt(12 - half + shift) + " / " + clockAt(12 + half + shift)));
            rows.add(List.of("Day length", String.format("%d:%02d", (int) Math.floor(dayLen), Math.round((dayLen - Math.floor(dayLen)) * 60) % 60)
                    + (planet ? "" : " (at the climate latitude " + Math.round(phi) + "°)")));
            rows.add(List.of("Civil twilight", civ >= 12 ? "all night (white night)"
                    : "dawn " + clockAt(12 - civ + shift) + ", dusk " + clockAt(12 + civ + shift)));
            m.put("sunrise", hhmm(12 - half + shift));
            m.put("sunset", hhmm(12 + half + shift));
        }
        double[] s = sun(phi, lonDeg, clock);
        m.put("sun_alt", Math.round(s[3] * 10) / 10.0);
        rows.add(List.of("Sun now", Math.round(s[3] * 10) / 10.0 + "° · " + ExplorerApi.phase(s[3])));
        m.put("rows", rows);
        return m;
    }

    private static boolean polar(double phi, double doy, boolean day) {
        double h = halfDay(phi, SunModel.declinationDeg(Math.floorMod((long) Math.floor(doy), 365) + (doy - Math.floor(doy))), SunModel.H0_DEG);
        return day ? h >= 12 : h <= 0;
    }

    /** The zone of every 15 degrees with its clock now, for the page's labels: [[offset, "hh:mm", "d Mon"], ...]. */
    static List<List<Object>> zones(long clock) {
        List<List<Object>> out = new ArrayList<>();
        for (int z = -12; z <= 12; z++) {
            long zc = clock + ticks(z);
            int doy = Season.dayOfYear(zc), mon = Season.monthOfDoy(doy);
            out.add(List.of(z, hhmm(Season.hourOfDay(zc)), (doy - Season.monthStartDoy(mon) + 1) + " " + MON[mon]));
        }
        return out;
    }

    /** Degrees of longitude a pixel spans at a latitude, for lines one pixel wide. */
    static double pixelDegLon(double pixelM, double latDeg) {
        double r = WorldPlanet.periodMetres() / (2 * Math.PI);
        return pixelM / (r * Math.max(0.02, Math.cos(latDeg * D2R))) * R2D;
    }
}
