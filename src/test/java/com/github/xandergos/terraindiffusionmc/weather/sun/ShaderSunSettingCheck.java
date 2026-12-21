package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.PrintWriter;
import java.util.Locale;

/**
 * Self-checking test (run its main) of the "Shader sun &amp; shadows" setting ({@link ShaderSunMode}): over whole days
 * at 50°N and 75°N (equinox, midsummer, midwinter) and for the sunPathRotation values Complementary offers, compares
 * the sun a Complementary-style pack draws (rebuilt from the sunAngle uniform and its own sunPathRotation, below) with
 * what the mod gives the pack in each mode: shadowLightPosition, sunPosition, the shadow camera's light axis and the
 * vanilla sky's sun disc (with Iris's sunPathRotation tilt).
 * <ul>
 *   <li>Pack's sun: shadowLightPosition, sunPosition, the shadow camera and the sky disc agree with the pack's drawn sun
 *   (within the ≤ 1° of the pack's own remapping of sunAngle).</li>
 *   <li>Real sun: the shadow camera, shadowLightPosition and the sky disc are the real sun (by night the moon); the
 *   pack's drawn sun is off by the measured amount.</li>
 *   <li>Auto: real for the mod's packs, the pack's own for any other; no shader pack: always real.</li>
 * </ul>
 * With an argument, writes the samples as CSV (for the plots).
 */
public class ShaderSunSettingCheck {
    static int fails = 0;

    static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    /**
     * The sun direction (world axes) a pack in Complementary's style computes from the sunAngle uniform {@code s} and
     * its sunPathRotation {@code rot}, re-derived from its documented behaviour: s is remapped piecewise to a time of day
     * t (a linear stretch about the 0.0333 sunrise offset, then a smoothstep blend per half day), the vanilla-style
     * easing w(r) = r + (½ − ½ cos πr − r)/3 is applied to r = fract(t − ¼), and the direction is
     * (−sin a, cos a · cos rot, −cos a · sin rot) with a = 2π w.
     */
    static Vector3f complementarySun(double s, double rot) {
        double m = frac(s - 0.033333333);
        double lin = m < 0.433333333 ? m * 1.15384615385 : m * 0.882352941176 + 0.117647058824;
        double half = lin > 0.5 ? 1.0 : 0.0;
        double f = frac(lin * 2.0);
        double sm = f * f * (3.0 - 2.0 * f);
        double mix = half < 0.5 ? 0.3 : -0.1;
        double t = (f * (1.0 - mix) + sm * mix + half) * 0.5;
        double r = frac(t - 0.25);
        double a = (r + (Math.cos(r * Math.PI) * -0.5 + 0.5 - r) / 3.0) * 2.0 * Math.PI;
        double cr = Math.cos(Math.toRadians(rot)), sr = -Math.sin(Math.toRadians(rot));
        return new Vector3f((float) -Math.sin(a), (float) (Math.cos(a) * cr), (float) (Math.cos(a) * sr)).normalize();
    }

    static double frac(double x) {
        return x - Math.floor(x);
    }

    /** Angle between two directions, degrees (robust near 0). */
    static double ang(Vector3f a, Vector3f b) {
        Vector3f c = new Vector3f(a).cross(b);
        return Math.toDegrees(Math.atan2(c.length(), a.dot(b)));
    }

    /** Angle between two axes (sign ignored: a shadow map from d or −d casts along the same line). */
    static double axisAng(Vector3f a, Vector3f b) {
        double d = ang(a, b);
        return Math.min(d, 180.0 - d);
    }

    /** The world direction the shadow camera looks from: its view +z (the third row of the rotation). */
    static Vector3f cameraLight(Matrix4f pose) {
        return new Vector3f(pose.m02(), pose.m12(), pose.m22()).normalize();
    }

    /** Where the vanilla sky draws a body after Ry(−90) · Iris's Rz(tilt) · q. */
    static Vector3f skyDisc(Quaternionf q, float tilt) {
        Vector3f v = new Vector3f(0, 1, 0);
        q.transform(v);
        new Quaternionf().rotationZ((float) Math.toRadians(tilt)).transform(v);
        new Quaternionf().rotationY((float) Math.toRadians(-90)).transform(v);
        return v;
    }

    record Case(String name, double phi, double doy) {}

    public static void main(String[] args) throws Exception {
        // the modes
        for (ShaderSunMode m : ShaderSunMode.values()) {
            ok(!m.packSun(false, false) && !m.packSun(false, true), m + ": without a shader pack the real sun");
        }
        ok(!ShaderSunMode.REAL.packSun(true, false) && !ShaderSunMode.REAL.packSun(true, true), "Real sun: always real");
        ok(ShaderSunMode.PACK.packSun(true, false) && ShaderSunMode.PACK.packSun(true, true), "Pack's sun: always the pack's");
        ok(!ShaderSunMode.AUTO.packSun(true, true) && ShaderSunMode.AUTO.packSun(true, false),
                "Auto: real for the mod's packs, the pack's own for any other");

        PrintWriter csv = args.length > 0 ? new PrintWriter(args[0]) : null;
        if (csv != null) csv.println("case,rot,hour,day,alt,cx,cy,cz,rx,ry,rz,px,py,pz,qx,qy,qz");
        Case[] cases = {new Case("50N equinox", 50, 78.25), new Case("50N midsummer", 50, 171.25),
                new Case("50N midwinter", 50, 354.25), new Case("75N equinox", 75, 78.25),
                new Case("75N midsummer (polar day)", 75, 171.25), new Case("75N midwinter (polar night)", 75, 354.25)};
        float[] rots = {-40f, 0f, 30f, -25f};
        double dt = 1.0 / 30.0;                         // two minutes
        int n = (int) Math.round(24.0 / dt);
        CelestialFrame.Sky sky = new CelestialFrame.Sky();
        Matrix4f pose = new Matrix4f();
        for (Case c : cases) {
            for (float rot : rots) {
                double packLightMax = 0, packSunMax = 0, packCamMax = 0, packDiscMax = 0, packMoonDiscMax = 0;
                double realCamMax = 0, realLightMax = 0, realDiscMax = 0, realMoonDiscMax = 0, vanillaDiscMax = 0;
                double realVsPackSum = 0, realVsPackMax = 0;
                int dayN = 0;
                for (int i = 0; i < n; i++) {
                    double h = i * dt;
                    CelestialFrame.computeAt(c.doy, h, c.phi, sky);
                    // what Iris gives the pack as sunAngle (degrees / 360, float as in the uniform)
                    float sunAngle = (float) SunModel.optifineSunAngle(sky.phaseDeg);
                    Vector3f comp = complementarySun(sunAngle, rot);
                    Vector3f compLight = sky.day ? comp : new Vector3f(comp).negate();

                    // ---- Pack's sun
                    Vector3f light = CelestialFrame.lightDir(sky, true, sky.day, rot, new Vector3f());
                    Vector3f sunPos = CelestialFrame.lightDir(sky, true, true, rot, new Vector3f());
                    CelestialFrame.shadowCamera(sky, true, rot, pose);
                    Vector3f cam = cameraLight(pose);
                    Vector3f disc = skyDisc(new Quaternionf().rotationX((float) Math.toRadians(
                            CelestialFrame.packSkyAngleDeg(sky, CelestialFrame.SUN))), rot);
                    Vector3f moonDisc = skyDisc(new Quaternionf().rotationX((float) Math.toRadians(
                            CelestialFrame.packSkyAngleDeg(sky, CelestialFrame.MOON))), rot);
                    packLightMax = Math.max(packLightMax, ang(light, compLight));
                    packSunMax = Math.max(packSunMax, ang(sunPos, comp));
                    packCamMax = Math.max(packCamMax, ang(cam, light));
                    packDiscMax = Math.max(packDiscMax, ang(disc, sunPos));
                    packMoonDiscMax = Math.max(packMoonDiscMax,
                            ang(moonDisc, CelestialFrame.lightDir(sky, true, false, rot, new Vector3f())));
                    Vector3f packCam = cam;

                    // ---- Real sun
                    Vector3f realLight = sky.day ? sky.sunDir : sky.moonDir;
                    Vector3f rl = CelestialFrame.lightDir(sky, false, sky.day, rot, new Vector3f());
                    CelestialFrame.shadowCamera(sky, false, rot, pose);
                    Vector3f rcam = cameraLight(pose);
                    Vector3f rdisc = skyDisc(CelestialFrame.realSkyRotation(sky, CelestialFrame.SUN, rot, new Quaternionf()), rot);
                    Vector3f rmoon = skyDisc(CelestialFrame.realSkyRotation(sky, CelestialFrame.MOON, rot, new Quaternionf()), rot);
                    Vector3f vdisc = skyDisc(CelestialFrame.realSkyRotation(sky, CelestialFrame.SUN, 0f, new Quaternionf()), 0f);
                    realLightMax = Math.max(realLightMax, ang(rl, realLight));
                    realCamMax = Math.max(realCamMax, ang(rcam, realLight));
                    realDiscMax = Math.max(realDiscMax, ang(rdisc, sky.sunDir));
                    realMoonDiscMax = Math.max(realMoonDiscMax, ang(rmoon, sky.moonDir));
                    vanillaDiscMax = Math.max(vanillaDiscMax, ang(vdisc, sky.sunDir));
                    if (sky.day) {
                        double d = ang(rcam, comp);       // the pack's drawn sun vs the real shadows
                        realVsPackSum += d;
                        realVsPackMax = Math.max(realVsPackMax, d);
                        dayN++;
                    }
                    if (csv != null) csv.println(String.format(Locale.ROOT,
                            "%s,%.0f,%.4f,%d,%.4f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f",
                            c.name, rot, h, sky.day ? 1 : 0, sky.sunAltitudeDeg, comp.x, comp.y, comp.z,
                            rcam.x, rcam.y, rcam.z, packCam.x, packCam.y, packCam.z,
                            sky.sunDir.x, sky.sunDir.y, sky.sunDir.z));
                }
                String tag = String.format(Locale.ROOT, "%s, sunPathRotation %.0f", c.name, rot);
                ok(packLightMax < 1.0 && packSunMax < 1.0, String.format(Locale.ROOT,
                        "%s: Pack's sun: shadowLightPosition vs the pack's drawn light %.3f deg, sunPosition vs its sun %.3f deg (max)",
                        tag, packLightMax, packSunMax));
                ok(packCamMax < 0.01 && packDiscMax < 0.01 && packMoonDiscMax < 0.01, String.format(Locale.ROOT,
                        "%s: Pack's sun: shadow camera vs shadowLightPosition %.4f deg, sky sun disc %.4f, moon disc %.4f",
                        tag, packCamMax, packDiscMax, packMoonDiscMax));
                ok(realCamMax < 0.01 && realLightMax < 1e-6 && realDiscMax < 0.01 && realMoonDiscMax < 0.01 && vanillaDiscMax < 0.01,
                        String.format(Locale.ROOT, "%s: Real sun: shadow camera vs the real sun/moon %.4f deg, sky disc "
                                        + "(Iris tilt undone) %.4f, moon %.4f, no pack %.4f; the pack's drawn sun is off by "
                                        + "%.1f deg mean, %.1f max by day",
                                tag, realCamMax, realDiscMax, realMoonDiscMax, vanillaDiscMax,
                                dayN == 0 ? 0 : realVsPackSum / dayN, realVsPackMax));
            }
        }
        if (csv != null) csv.close();
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
