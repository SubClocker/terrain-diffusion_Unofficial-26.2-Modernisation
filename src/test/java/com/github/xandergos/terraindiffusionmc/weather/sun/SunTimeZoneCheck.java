package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.io.PrintWriter;
import java.util.Locale;

/**
 * Self-checking test (run its main) of local solar time on planet worlds: the longitude offset, the zones, the date
 * line, the sun across the planet at one moment, sleeping and waking at local time, and the weather's local day phase.
 * With an argument, writes a planet map of the sun's altitude at one moment as CSV (for the terminator plot).
 */
public class SunTimeZoneCheck {
    static int fails = 0;

    static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    static double blockX(double lonDeg) {
        return lonDeg / 360.0 * WorldPlanet.periodBlocks();
    }

    static double blockZ(double latDeg) {
        return WorldPlanet.blockZOf(latDeg);
    }

    public static void main(String[] args) throws Exception {
        ContinentSize.set(ContinentSize.EARTH);
        WorldPlanet.set(WorldPlanet.V1, ContinentSize.EARTH, 8);
        SunModel.setClimateMode(true);
        ok(WorldPlanet.active(), "planet world on (period " + WorldPlanet.periodBlocks() + " blocks)");

        // the offset: lambda / 15, east positive, +-12 at the seam
        ok(Math.abs(SolarTime.offsetHours(0)) < 1e-12, "longitude 0: the clock itself");
        ok(Math.abs(SolarTime.offsetHours(blockX(90)) - 6) < 1e-9 && Math.abs(SolarTime.offsetHours(blockX(-45)) + 3) < 1e-9,
                "90E is 6 h ahead, 45W 3 h behind");
        ok(Math.abs(SolarTime.offsetHours(blockX(180) - 1) - 12) < 1e-3 && Math.abs(SolarTime.offsetHours(blockX(-180)) + 12) < 1e-9,
                "the seam: +12 h just west of it, -12 h at it");
        ok(Math.abs(SolarTime.offsetHours(blockX(30) + WorldPlanet.periodBlocks()) - 2) < 1e-9, "x wraps with the planet");

        // zones: nautical, centred on multiples of 15 deg
        int[][] zones = {{0, 0}, {7, 0}, {8, 1}, {-8, -1}, {172, 11}, {173, 12}, {-173, -12}, {179, 12}, {-179, -12}};
        boolean zOk = true;
        for (int[] z : zones) zOk &= SolarTime.zoneOf(SolarTime.offsetHours(blockX(z[0]))) == z[1];
        ok(zOk, "zones: round(lambda/15), +-7.5 deg wide, UTC-12..UTC+12 split by the date line");
        ok(SolarTime.formatZone(7).equals("UTC+7") && SolarTime.formatZone(-3).equals("UTC-3") && SolarTime.formatZone(0).equals("UTC")
                && SolarTime.formatOffset(7.4).equals("UTC+7:24") && SolarTime.formatOffset(-0.5).equals("UTC-0:30"),
                "zone and offset labels (" + SolarTime.formatOffset(7.4) + ")");
        ok(SolarTime.formatTime(0).equals("06:00") && SolarTime.formatTime(6000).equals("12:00")
                && SolarTime.formatTime(-1000).equals("05:00") && SolarTime.formatTime(17999).equals("23:59"), "time labels");

        // local time: noon at longitude 0 is 18:00 at 90E, midnight at 180, 06:00 at 90W
        long noon0 = 100 * 24000L + 6000;
        ok(SolarTime.formatTime(SolarTime.localClockAt(noon0, blockX(90))).equals("18:00")
                        && SolarTime.formatTime(SolarTime.localClockAt(noon0, blockX(-90))).equals("06:00")
                        && SolarTime.formatTime(SolarTime.localClockAt(noon0, blockX(179.9))).equals("23:59"),
                "noon at 0 = 18:00 at 90E, 06:00 at 90W, midnight at the date line");

        // the date line: the same time of day either side, the date one day apart (a day earlier east of the seam)
        int dateOk = 0, total = 0;
        for (long c = 50 * 24000L; c < 52 * 24000L; c += 250) {
            long w = SolarTime.localClockAt(c, blockX(179.9)), e = SolarTime.localClockAt(c, blockX(-179.9));
            double dh = Math.abs(Season.hourOfDay(w) - Season.hourOfDay(e));
            dh = Math.min(dh, 24 - dh);
            boolean oneDay = Season.dayIndex(w) - Season.dayIndex(e) == 1;
            // in the few ticks between the two sides' 06:00 (0.2 deg of longitude apart) the dates are equal
            boolean edge = Math.floorMod(e, 24000L) < 24000 - (w - e);
            if (dh < 0.02 && (oneDay || edge)) dateOk++;
            total++;
        }
        ok(dateOk == total, "date line at +-180: same hour, date a day apart (" + dateOk + "/" + total + ")");
        // the date changes at local 06:00
        long c6 = 77 * 24000L + 6000 - 12000;   // 00:00 at longitude 0
        long l90 = SolarTime.localClockAt(c6, blockX(90));   // 06:00 at 90E
        ok(Season.dayIndex(l90) == Season.dayIndex(SolarTime.localClockAt(c6 - 6000, blockX(90))) + 1
                && Season.hourOfDay(l90) == 6.0, "the local date changes at local 06:00 (90E at clock 00:00)");

        // the sun across the planet at one moment (equinox, clock noon at 0): the sub-solar point at 0 deg, night at 180
        long eq = 78 * 24000L + 6000;
        SunState at0 = SunModel.at(SolarTime.localClockAt(eq, blockX(0)), 0.0, 0);
        SunState at180 = SunModel.at(SolarTime.localClockAt(eq, blockX(179.99)), 0.0, 0);
        SunState at90e = SunModel.at(SolarTime.localClockAt(eq, blockX(90)), 0.0, 0);
        ok(at0.altitudeDeg() > 88 && at180.altitudeDeg() < -88 && Math.abs(at90e.altitudeDeg()) < 2,
                String.format(Locale.ROOT, "equinox, clock noon: sun %.1f deg at 0, %.1f at 180, %.1f at 90E (setting)",
                        at0.altitudeDeg(), at180.altitudeDeg(), at90e.altitudeDeg()));
        // the sun is continuous along a parallel except at the seam (where it is continuous too: same hour)
        double worstStep = 0;
        double prevAlt = Double.NaN;
        for (double lon = -180; lon <= 180; lon += 0.25) {
            double a = SunModel.at(SolarTime.localClockAt(eq + 3000, blockX(lon)), 45.0, 0).altitudeDeg();
            if (!Double.isNaN(prevAlt)) worstStep = Math.max(worstStep, Math.abs(a - prevAlt));
            prevAlt = a;
        }
        ok(worstStep < 0.25, String.format(Locale.ROOT, "sun height continuous along 45N (max step %.3f deg per 0.25 deg of longitude)", worstStep));

        // the shader phase and the timeline follow local time too
        double phaseHere = SunModel.phaseAngleDeg(Season.doyContinuous(SolarTime.localClockAt(eq, blockX(90))),
                Season.hourOfDay(SolarTime.localClockAt(eq, blockX(90))), 50.0);
        ok(Math.abs(phaseHere - 90.0) < 3.0, String.format(Locale.ROOT, "90E at clock noon (equinox): shader sun angle %.1f (sunset = 90)", phaseHere));

        // sleeping: a bed at 0 (local 22:00) and one at 90E (local 04:00), 45N in March
        long clock = 70 * 24000L + 16000;   // 22:00 at longitude 0
        long wakeA = LocalSun.wakeAt(clock, 45.0, 0.0), wakeB = LocalSun.wakeAt(clock, 45.0, 6.0);
        double hA = Season.hourOfDay(wakeA), hB = Season.hourOfDay(SolarTime.localClock(wakeB, 6.0));
        ok(wakeA > clock && hA > 5.5 && hA < 8, String.format(Locale.ROOT, "bed at 0 (22:00) wakes at local %.2f h", hA));
        ok(wakeB > clock && hB > 5.5 && hB < 8 && wakeB < wakeA,
                String.format(Locale.ROOT, "bed at 90E (04:00) wakes at its local %.2f h, %.1f h of the clock before the other", hB,
                        (wakeA - wakeB) / 1000.0));
        // the shared skip goes to the later of the two: both beds wake in their morning
        long skip = Math.max(wakeA, wakeB);
        double bAfter = Season.hourOfDay(SolarTime.localClock(skip, 6.0));
        ok(skip == wakeA && bAfter > 11 && bAfter < 14, String.format(Locale.ROOT,
                "both asleep: the clock goes to the later wake (bed at 90E then at local %.2f h)", bAfter));
        // who counts for the sleeping percentage: a player in daylight elsewhere is left out (bright), one at night is not
        long lc0 = 70 * 24000L + 18000;                              // 00:00 at 0
        long lc180 = SolarTime.localClockAt(lc0, blockX(179.9));     // noon at 180
        boolean bright180 = LocalSun.brightTick(Math.floorMod(SunModel.localTimelineTicks(lc180, 45.0), 24000L));
        boolean bright0 = LocalSun.brightTick(Math.floorMod(SunModel.localTimelineTicks(lc0, 45.0), 24000L));
        ok(bright180 && !bright0, "sleep count: a player at local noon (180) is bright (left out), one at midnight (0) is dark");
        // waking is bounded everywhere, every offset
        long worst = 0;
        for (double off = -12; off <= 12; off += 1.5)
            for (double phi = -80; phi <= 80; phi += 20)
                for (int d = 0; d < 365; d += 30) {
                    long c = d * 24000L + 16000;
                    worst = Math.max(worst, LocalSun.wakeAt(c, phi, off) - c);
                }
        ok(worst <= 26000, "wake skip with offsets about a day at most (worst " + worst / 1000.0 + " h)");

        // the weather's day phase at the place's local time
        SolarTime.setServerClock(eq);
        float d0 = SolarTime.dayPhaseAtBlock(SolarTime.dayPhase(eq), 0.0);
        float d180 = SolarTime.dayPhaseAtBlock(SolarTime.dayPhase(eq), blockX(179.99));
        ok(Math.abs(d0 - SolarTime.dayPhase(eq)) < 1e-6 && Math.abs(d180 - SolarTime.dayPhase(eq + 12000)) < 1e-3,
                String.format(Locale.ROOT, "weather day phase local (0: %.3f, 180: %.3f)", d0, d180));

        if (args.length > 0) {
            // a map of the sun at one moment: 21 June, 06:00 at longitude 0 (clock tick 0 of day 171)
            long when = 171 * 24000L;
            try (PrintWriter w = new PrintWriter(args[0])) {
                w.println("lon,lat,alt,hour,zone,day");
                for (double lat = -89.5; lat <= 89.5; lat += 1.0)
                    for (double lon = -179.5; lon <= 179.5; lon += 1.0) {
                        long lc = SolarTime.localClockAt(when, blockX(lon));
                        double alt = SunModel.at(lc, lat, 0).altitudeDeg();
                        w.println(String.format(Locale.ROOT, "%.1f,%.1f,%.3f,%.4f,%d,%d", lon, lat, alt, Season.hourOfDay(lc),
                                SolarTime.zoneOf(SolarTime.offsetHours(blockX(lon))), Season.dayIndex(lc)));
                    }
            }
        }

        // endless worlds: no longitude
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 8);
        ok(SolarTime.offsetHours(123456) == 0 && SolarTime.localClockAt(noon0, 1e7) == noon0
                && SolarTime.dayPhaseAtBlock(0.3f, 1e7) == 0.3f, "endless world: local time is the clock everywhere");
        System.exit(fails == 0 ? 0 : 1);
    }
}
