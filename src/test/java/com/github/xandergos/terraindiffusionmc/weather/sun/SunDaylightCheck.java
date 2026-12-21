package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * Self-checking test of the climate sun at high latitudes (run its main): polar day and night against NOAA's
 * algorithm, both hemispheres, the timeline mapping and the sky frame up to the poles, bounded wake-up skips.
 */
public class SunDaylightCheck {
    static int fails = 0;

    static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    static int[] polarDays(double phi) {
        int pd = 0, pn = 0;
        for (int d = 0; d < 365; d++) {
            double h = SunModel.dayLengthHours(phi, d + 0.25);
            if (h >= 24) pd++;
            if (h <= 0) pn++;
        }
        return new int[]{pd, pn};
    }

    public static void main(String[] a) {
        ContinentSize.set(ContinentSize.EARTH);
        WorldPlanet.set(WorldPlanet.V1, ContinentSize.EARTH, 8);
        ok(WorldPlanet.active(), "planet world on");

        // polar day / night (days a year by the noon sun) against NOAA's solar calculator for 2026, 0.833 deg refraction
        double[][] ref = {{90, 190, 175}, {80, 138, 121}, {75, 109, 91}, {70, 72, 52}, {68, 52, 25}, {66.5, 30, 0},
                {-66.5, 28, 0}, {-70, 67, 55}, {-75, 103, 97}, {-80, 131, 129}, {-90, 183, 182}};
        for (double[] r : ref) {
            int[] p = polarDays(r[0]);
            ok(Math.abs(p[0] - r[1]) <= 2 && Math.abs(p[1] - r[2]) <= 2,
                    "polar day/night at " + r[0] + ": " + p[0] + "/" + p[1] + " d (NOAA 2026 " + (int) r[1] + "/" + (int) r[2] + ")");
        }
        ok(polarDays(60)[0] == 0 && polarDays(60)[1] == 0, "no polar day or night at 60");

        // southern hemisphere: the same sky with the declination's sign turned
        double worst = 0;
        for (double phi = 0; phi <= 90; phi += 2.5)
            for (double dec = -23.4; dec <= 23.4; dec += 1.3)
                for (double h : new double[]{SunModel.H0_DEG, SunModel.CIVIL_DEG, SunModel.ASTRONOMICAL_DEG})
                    worst = Math.max(worst, Math.abs(SunModel.halfHoursAbove(h, -phi, dec) - SunModel.halfHoursAbove(h, phi, -dec)));
        ok(worst < 1e-9, "hemispheres mirror (max diff " + worst + " h)");
        ok(SunModel.dayLengthHours(-60, 171.25) < 6 && SunModel.dayLengthHours(-60, 354.25) > 18, "southern seasons opposite");

        // the timeline mapping: finite, in range, forward-only, through every latitude and the year
        boolean finite = true, forward = true;
        int jumps = 0;
        for (double phi = -90; phi <= 90; phi += 2.5) {
            long prev = Long.MIN_VALUE;
            for (long clock = 0; clock < 365L * 24000; clock += 200) {
                double tod = SunModel.vanillaTickOfDay(Season.doyContinuous(clock), Season.hourOfDay(clock), phi);
                if (!(tod >= 0 && tod < 24000)) finite = false;
                long t = SunModel.localTimelineTicks(clock, phi);
                if (Math.abs(t - clock) > 12000) finite = false;
                // at a pole the time of day is the sun's height alone, which drifts a tick or so back as the date moves,
                // and the whole day enters astronomical night at once (a step back within vanilla's flat night)
                if (prev != Long.MIN_VALUE && t < prev - 50 && Math.abs(phi) < 90) forward = false;
                if (prev != Long.MIN_VALUE && t - prev > 2000) jumps++;
                prev = t;
            }
        }
        ok(finite, "timeline tick finite and within half a day of the clock everywhere");
        ok(forward, "local timeline never runs backward off the poles (" + jumps + " forward jumps at polar noon/midnight)");

        // twilight onto vanilla's dusk: continuous at the horizon and at astronomical night
        ok(Math.abs(SunModel.vanillaEquivalentAltitude(-1e-9)) < 1e-6
                        && Math.abs(SunModel.vanillaEquivalentAltitude(SunModel.ASTRONOMICAL_DEG) - SunModel.ALT_NIGHT) < 1e-9,
                "twilight mapping continuous (0 -> 0, -18 -> " + String.format("%.2f", SunModel.ALT_NIGHT) + ")");
        ok(SunModel.twilight(-3) == SunModel.Twilight.CIVIL && SunModel.twilight(-9) == SunModel.Twilight.NAUTICAL
                && SunModel.twilight(-15) == SunModel.Twilight.ASTRONOMICAL && SunModel.twilight(-20) == SunModel.Twilight.NIGHT,
                "twilight classes");
        // 75N at the winter solstice: noon in nautical twilight, not night (timeline tick before vanilla's night, 13670)
        double noon75 = SunModel.vanillaTickOfDay(354.25, 12.0, 75.0);
        ok(noon75 > 12500 && noon75 < 13670, "75N midwinter noon is twilight on the timeline (tick " + Math.round(noon75) + ")");

        // the drawn sky equals the model's sun at every latitude, poles included
        double dmax = 0;
        CelestialFrame.Sky sky = new CelestialFrame.Sky();
        for (double phi : new double[]{90, 80, 66.56, 30, 0, -45, -80, -90})
            for (double h = 0; h < 24; h += 0.5) {
                CelestialFrame.computeAt(171.25, h, phi, sky);
                SunState s = SunModel.atHour(171.25, h, phi, 0);
                dmax = Math.max(dmax, Math.abs(sky.sunDir.x - s.dirX()) + Math.abs(sky.sunDir.y - s.dirY())
                        + Math.abs(sky.sunDir.z - s.dirZ()));
                if (!Double.isFinite(s.azimuthDeg()) || !Double.isFinite(SunModel.vanillaSunAngleDeg(s))) dmax = 99;
            }
        ok(dmax < 1e-4, "sky frame = model sun up to the poles (max |diff| " + dmax + ")");

        // 80N midsummer: the sun circles, 13-33 deg high, due north at midnight
        SunState mid = SunModel.atHour(171.25, 0.0, 80.0, 0), noon = SunModel.atHour(171.25, 12.0, 80.0, 0);
        double azN = Math.min(mid.azimuthDeg(), 360 - mid.azimuthDeg());
        ok(mid.altitudeDeg() > 12 && mid.altitudeDeg() < 15 && azN < 1e-6,
                String.format("80N midnight sun %.1f deg, az %.0f", mid.altitudeDeg(), mid.azimuthDeg()));
        ok(Math.abs(noon.azimuthDeg() - 180) < 1e-6 && noon.altitudeDeg() > 32, String.format("80N noon %.1f deg due south", noon.altitudeDeg()));
        SunState sNoon = SunModel.atHour(354.25, 12.0, -80.0, 0);
        ok(Math.abs(sNoon.azimuthDeg()) < 1e-6 || Math.abs(sNoon.azimuthDeg() - 360) < 1e-6, "80S noon sun due north in December");

        // the clock is solar time: weather time runs at the clock's pace day and night
        SunState pd = SunModel.atHour(171.25, 0.0, 85.0, 0);
        ok(pd.kDay() == 1.0 && pd.kNight() == 1.0, "climate sun kDay = kNight = 1 (polar day too)");

        // wake-up: bounded, and by the clock or civil dawn in polar night
        long worstSkip = 0;
        for (double phi = -90; phi <= 90; phi += 5)
            for (int d = 0; d < 365; d += 7)
                for (long c0 : new long[]{16000, 5000}) {
                    long c = d * 24000L + c0, t = LocalSun.nextWake(c, phi);
                    worstSkip = Math.max(worstSkip, t - c);
                }
        ok(worstSkip <= 27000, "wake skip about a day at most (worst " + worstSkip / 1000.0 + " h; hard cap 36 h)");
        long c = 354 * 24000L + 16000;   // 22:00 on 21 December
        double w75 = Season.hourOfDay(LocalSun.nextWake(c, 75.0)), w70 = Season.hourOfDay(LocalSun.nextWake(c, 70.0));
        ok(Math.abs(w75 - 6.0) < 1e-6, "75N polar night wakes at the clock's 06:00 (" + w75 + ")");
        ok(w70 > 8 && w70 < 11, String.format("70N polar night wakes at civil dawn (%.2f)", w70));

        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 8);
        ok(SunModel.clampPhi(85) == 85 && SunModel.clampPhi(-20) == 0, "endless world: effective latitude 0..90");
        System.exit(fails == 0 ? 0 : 1);
    }
}
