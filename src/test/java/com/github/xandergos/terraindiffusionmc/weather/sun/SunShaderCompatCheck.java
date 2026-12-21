package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import org.joml.Vector3f;

import java.io.PrintWriter;
import java.util.Locale;

/**
 * Self-checking test (run its main) of what shader packs see of the climate sun: over whole days at mid and high
 * latitudes, in polar day and polar night, the sun direction Iris gives as sunPosition ({@link CelestialFrame}) and the
 * scalar uniforms derived from the sun angle (sunAngle, shadowAngle, the day test that picks shadowLightPosition) must
 * agree and move smoothly:
 * <ul>
 *   <li>sunPosition moves along its path at 15°/h · cos δ;</li>
 *   <li>sunAngle is below 0.5 exactly while sunPosition is above the horizon, and runs at one rate by day
 *   (0.5 / day length) and one by night, with a single step at local midnight in polar day (noon in polar night);</li>
 *   <li>shadowAngle is sunAngle by day and sunAngle − 0.5 by night (Iris: the moon's angle);</li>
 *   <li>a pack that rebuilds the sun from sunAngle and its own sunPathRotation (OptiFine's convention) puts it above
 *   its horizon exactly when the real sun is up.</li>
 * </ul>
 * The old sun angle (the real direction projected on the east-west plane) is measured alongside: its rate swings by
 * the factors printed. With an argument, writes the samples as CSV (for the comparison plots).
 */
public class SunShaderCompatCheck {
    static int fails = 0;

    static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    record Case(String name, double phi, double doy) {}

    public static void main(String[] args) throws Exception {
        ContinentSize.set(ContinentSize.EARTH);
        WorldPlanet.set(WorldPlanet.V1, ContinentSize.EARTH, 8);
        PrintWriter csv = args.length > 0 ? new PrintWriter(args[0]) : null;
        if (csv != null) csv.println("case,phi,doy,hour,sx,sy,sz,alt,az,old_angle,new_angle,old_sunAngle,new_sunAngle,shadowAngle,isDay");
        Case[] cases = {
                new Case("50N midsummer", 50, 171.25), new Case("50N midwinter", 50, 354.25),
                new Case("50N equinox", 50, 78.25), new Case("75N late April", 75, 115.25),
                new Case("75N equinox", 75, 78.25), new Case("80N polar day", 80, 171.25),
                new Case("75N polar night", 75, 354.25), new Case("90N polar day", 90, 171.25),
                new Case("40S December", -40, 354.25), new Case("0 equinox", 0, 78.25)};
        double dt = 0.01;                        // hours
        int n = (int) Math.round(24.0 / dt);
        CelestialFrame.Sky sky = new CelestialFrame.Sky();
        for (Case c : cases) {
            double dec = SunModel.declinationDeg(c.doy);
            double[] newA = new double[n + 1], oldA = new double[n + 1];
            Vector3f[] dir = new Vector3f[n + 1];
            boolean[] day = new boolean[n + 1];
            int dayMismatch = 0, shadowBad = 0, packMismatch = 0;
            for (int i = 0; i <= n; i++) {
                double h = i * dt;
                CelestialFrame.computeAt(c.doy, h, c.phi, sky);
                dir[i] = new Vector3f(sky.sunDir);
                day[i] = sky.day;
                newA[i] = SunModel.optifineSunAngle(sky.phaseDeg);
                oldA[i] = SunModel.optifineSunAngle(SunModel.vanillaSunAngleDeg(SunModel.atHour(c.doy, h, c.phi, 0)));
                boolean up = sky.sunDir.y > 0;
                if (Math.abs(sky.sunDir.y) > 1e-5 && up != (newA[i] < 0.5)) dayMismatch++;
                if (Math.abs(sky.sunDir.y) > 1e-5 && up != sky.day) dayMismatch++;
                // Iris: shadowAngle = (day ? sun : moon angle) / 360, the moon opposite the sun
                double shadow = sky.day ? newA[i] : SunModel.optifineSunAngle(sky.phaseDeg + 180.0);
                double expect = newA[i] < 0.5 ? newA[i] : newA[i] - 0.5;
                if (Math.abs(shadow - expect) > 1e-9 || shadow < 0 || shadow >= 0.5) shadowBad++;
                // an OptiFine-convention pack: sun = Rx(sunPathRotation) (cos 2πa, sin 2πa, 0): up iff sin 2πa > 0
                for (double rot : new double[]{0, -25, -40, 40}) {
                    double y = Math.sin(2 * Math.PI * newA[i]) * Math.cos(Math.toRadians(rot));
                    if (Math.abs(sky.sunDir.y) > 1e-5 && Math.abs(y) > 1e-9 && (y > 0) != up) packMismatch++;
                }
                if (csv != null) csv.println(String.format(Locale.ROOT,
                        "%s,%.2f,%.2f,%.3f,%.6f,%.6f,%.6f,%.4f,%.4f,%.5f,%.5f,%.6f,%.6f,%.6f,%d",
                        c.name, c.phi, c.doy, h, sky.sunDir.x, sky.sunDir.y, sky.sunDir.z, sky.sunAltitudeDeg,
                        sky.sunAzimuthDeg, SunModel.vanillaSunAngleDeg(SunModel.atHour(c.doy, h, c.phi, 0)),
                        sky.phaseDeg, oldA[i], newA[i], shadow, sky.day ? 1 : 0));
            }
            ok(dayMismatch == 0, c.name + ": sunAngle < 0.5 and isDay exactly while sunPosition is up (" + dayMismatch + " off)");
            ok(shadowBad == 0, c.name + ": shadowAngle = sunAngle by day, sunAngle - 0.5 by night (" + shadowBad + " off)");
            ok(packMismatch == 0, c.name + ": an OptiFine-style pack sun (sunPathRotation 0, -25, +-40) rises and sets with the real sun");

            // sunPosition's angular speed along its path: 15 deg/h cos(dec) (measured over quarter hours: the directions
            // are floats; the chord of the small circle is 2 asin(cos(dec) sin(dw/2)))
            double want = 15.0 * Math.cos(Math.toRadians(dec)), worst = 0;
            int k = 25;
            double chord = Math.toDegrees(2 * Math.asin(Math.cos(Math.toRadians(dec)) * Math.sin(Math.toRadians(7.5 * k * dt))));
            for (int i = 0; i + k <= n; i++) {
                double ang = Math.toDegrees(dir[i].angle(dir[i + k]));
                worst = Math.max(worst, Math.abs(ang - chord) / chord);
            }
            ok(worst < 0.01, String.format(Locale.ROOT, "%s: sunPosition speed 15 cos(dec) = %.3f deg/h within %.2f %%",
                    c.name, want, worst * 100));

            // sunAngle's rate: one value by day, one by night; steps only at polar noon/midnight
            double dayLo = 1e9, dayHi = -1e9, nightLo = 1e9, nightHi = -1e9, oldLo = 1e9, oldHi = -1e9;
            int steps = 0;
            for (int i = 0; i < n; i++) {
                double r = newA[i + 1] - newA[i];
                if (r < -0.5) r += 1;
                if (r > 0.5) r -= 1;
                r /= dt;                                   // per hour
                double ro = oldA[i + 1] - oldA[i];
                if (ro < -0.5) ro += 1;
                if (ro > 0.5) ro -= 1;
                ro /= dt;
                // skip the sample straddling sunrise/sunset (a kink between the two rates)
                if (day[i] != day[i + 1]) continue;
                if (Math.abs(r * dt) > 0.05) { steps++; continue; }
                if (day[i]) { dayLo = Math.min(dayLo, r); dayHi = Math.max(dayHi, r); }
                else { nightLo = Math.min(nightLo, r); nightHi = Math.max(nightHi, r); }
                if (Math.abs(ro * dt) < 0.05) { oldLo = Math.min(oldLo, Math.abs(ro)); oldHi = Math.max(oldHi, Math.abs(ro)); }
            }
            double len = SunModel.halfHoursAbove(0.0, c.phi, dec) * 2;
            boolean dayUniform = dayHi < 0 || (dayHi - dayLo) <= 1e-6 * Math.max(1, dayHi);
            boolean nightUniform = nightHi < 0 || (nightHi - nightLo) <= 1e-6 * Math.max(1, nightHi);
            boolean polar = len >= 24 || len <= 0;
            ok(dayUniform && nightUniform && dayLo > 0 && (nightHi < 0 || nightLo > 0),
                    String.format(Locale.ROOT, "%s: sunAngle rate %.5f/h by day (%s), %.5f/h by night; old rate "
                                    + "ranged %.4f..%.4f/h (x%.1f)", c.name, dayHi < 0 ? 0 : dayHi,
                            polar ? "polar: one even sweep a day"
                                    : String.format(Locale.ROOT, "0.5/%.2f h = %.5f", len, 0.5 / len),
                            nightHi < 0 ? 0 : nightHi, oldLo, oldHi, oldHi / Math.max(1e-9, oldLo)));
            ok(polar ? steps <= 1 : steps == 0, c.name + ": steps in sunAngle within the day: " + steps
                    + (polar ? " (polar: at most the one at local midnight or noon)" : ""));
        }
        if (csv != null) csv.close();

        // the per-attribute sun angle (LocalSun, through SUN_ANGLE) is the same phase as the frame's
        double maxDiff = 0;
        for (double h = 0; h < 24; h += 0.25) {
            CelestialFrame.computeAt(171.25, h, 63.0, sky);
            maxDiff = Math.max(maxDiff, Math.abs(sky.phaseDeg - SunModel.phaseAngleDeg(171.25, h, 63.0)));
        }
        ok(maxDiff < 1e-9, "frame phase = SunModel.phaseAngleDeg (" + maxDiff + ")");
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 8);
        System.exit(fails == 0 ? 0 : 1);
    }
}
