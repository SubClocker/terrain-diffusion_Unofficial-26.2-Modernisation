package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The sky's rotations for the climate sun (WP2 S0, D3), shared by the vanilla sky renderer and the Iris uniforms and
 * shadow camera so that the drawn sun, the shader pack's sun and its shadows agree.
 *
 * <p>Vanilla draws a celestial body at (0, 100, 0) after {@code Ry(-90) · Rx(angle)}. The real sky is the celestial
 * sphere tilted by the latitude: in the frame after {@code Ry(-90)} (x' = south, y = up, z' = west) the sun is at
 * {@code Rz(−φ) · Rx(ω) · Rz(δ) · (0, 1, 0)} with φ the effective latitude, ω the hour angle (afternoon positive) and δ
 * the declination, which equals {@link SunModel}'s direction. The moon is placed opposite the sun's hour angle with the
 * opposite declination (a full-moon sky, as vanilla's moon is opposite the sun); the stars turn with sidereal time.
 * Position-in-sky and Minecraft axes: +x east, +y up, +z south.
 */
public final class CelestialFrame {
    private CelestialFrame() {}

    /** One frame's rotations and directions (world axes). */
    public static final class Sky {
        public final Quaternionf sun = new Quaternionf(), moon = new Quaternionf(), stars = new Quaternionf();
        public final Vector3f sunDir = new Vector3f(), moonDir = new Vector3f();
        public double phiDeg, sunAzimuthDeg, sunAltitudeDeg;
        /** The sun angle shader packs get ({@link SunModel#phaseAngleDeg}, vanilla's convention, degrees). */
        public double phaseDeg;
        /** Whether it is day for the shader packs: the phase's day half, the real sun's centre above the horizon. */
        public boolean day;
    }

    /** Fills {@code out} for the overworld clock (fractional ticks allowed) and an effective latitude. */
    public static Sky compute(double clock, double phiEffDeg, Sky out) {
        long whole = (long) Math.floor(clock);
        double frac = clock - whole;
        double doy = Season.doyContinuous(whole) + frac / Season.TICKS_PER_DAY;
        double hour = Season.hourOfDay(whole) + frac * 24.0 / Season.TICKS_PER_DAY;
        return computeAt(doy, hour, phiEffDeg, out);
    }

    /** Fills {@code out} for a continuous day of year and a solar hour. */
    public static Sky computeAt(double doy, double hour, double phiEffDeg, Sky out) {
        double phi = SunModel.clampPhi(phiEffDeg);
        double dec = SunModel.declinationDeg(doy);
        double omega = (hour - 12.0) * 15.0;
        float p = (float) Math.toRadians(-phi);
        out.sun.rotationZ(p).rotateX((float) Math.toRadians(omega)).rotateZ((float) Math.toRadians(dec));
        out.moon.rotationZ(p).rotateX((float) Math.toRadians(omega + 180.0)).rotateZ((float) Math.toRadians(-dec));
        out.stars.rotationZ(p).rotateX((float) Math.toRadians(omega + 360.0 * doy / Season.DAYS_PER_YEAR));
        worldDir(out.sun, out.sunDir);
        worldDir(out.moon, out.moonDir);
        SunState s = SunModel.atHour(doy, hour, phi, 0);
        out.phiDeg = phi;
        out.sunAzimuthDeg = s.azimuthDeg();
        out.sunAltitudeDeg = s.altitudeDeg();
        out.phaseDeg = SunModel.phaseAngleDeg(doy, hour, phi);
        out.day = SunModel.angleIsDay(out.phaseDeg);
        return out;
    }

    private static final Quaternionf RY_M90 = new Quaternionf().rotationY((float) Math.toRadians(-90));

    /** World direction of a body drawn at (0, 1, 0) after {@code Ry(-90) · q}. */
    public static Vector3f worldDir(Quaternionf q, Vector3f out) {
        out.set(0, 1, 0);
        q.transform(out);
        RY_M90.transform(out);
        return out;
    }

    /** Vanilla's sunrise-fan Z rotation (degrees) that points the fan at a sun azimuth (clockwise from north). */
    public static float fanRotationDeg(double azimuthDeg) {
        return (float) (azimuthDeg + 180.0);
    }

    // ------------------------------------------------------------------
    // What a shader pack is given ("Shader sun & shadows", ShaderSunMode)
    // ------------------------------------------------------------------

    /** Which body a vanilla sky rotation is for ({@link #packSkyAngleDeg}). */
    public static final int SUN = 0, MOON = 1, STARS = 2;

    /**
     * The direction (world axes, unit) Iris gives a shader pack for a body at a vanilla-convention angle (degrees, 0 at
     * the zenith) on a pack whose {@code sunPathRotation} is {@code spr}: Iris's own construction
     * ({@code CelestialUniforms.getCelestialPositionInWorldSpace}): {@code Ry(-90) · Rz(spr) · Rx(angle) · (0, 100, 0)}.
     * This is also the sun OptiFine-convention packs rebuild from sunAngle (Complementary's {@code GetSunVector}).
     */
    public static Vector3f packSunDir(double vanillaAngleDeg, float sunPathRotation, Vector3f out) {
        Matrix4f m = new Matrix4f()
                .rotate(new Quaternionf().rotationY((float) Math.toRadians(-90.0)))
                .rotate(new Quaternionf().rotationZ((float) Math.toRadians(sunPathRotation)))
                .rotate(new Quaternionf().rotationX((float) Math.toRadians((float) vanillaAngleDeg)));
        org.joml.Vector4f v = m.transform(new org.joml.Vector4f(0f, 100f, 0f, 0f));
        return out.set(v.x, v.y, v.z).normalize();
    }

    /**
     * Iris's own shadow camera rotation for a {@code shadowAngle} (0..1, OptiFine's convention) and a pack's
     * {@code sunPathRotation} ({@code ShadowMatrices.createBaselineModelViewMatrix}, overworld):
     * {@code Rx(90) · Rz(−360 · (shadowAngle − 0.25)) · Rx(spr)}. Its view +z is {@link #packSunDir} of the same angle.
     */
    public static void packShadowRotation(float shadowAngle, float sunPathRotation, Matrix4f pose) {
        float skyAngle = shadowAngle < 0.25f ? shadowAngle + 0.75f : shadowAngle - 0.25f;
        pose.identity()
                .rotate(new Quaternionf().rotationX((float) Math.toRadians(90f)))
                .rotate(new Quaternionf().rotationZ((float) Math.toRadians(skyAngle * -360.0f)))
                .rotate(new Quaternionf().rotationX((float) Math.toRadians(sunPathRotation)));
    }

    /** Iris's shadowAngle for this frame: sunAngle by day, the moon's (sunAngle − 0.5) by night ({@link Sky#day}). */
    public static float shadowAngle(Sky sky) {
        return (float) SunModel.optifineSunAngle(sky.phaseDeg + (sky.day ? 0.0 : 180.0));
    }

    /**
     * The sun's or moon's direction (world axes, unit) a shader pack gets as sunPosition / moonPosition (and, by the
     * day test, shadowLightPosition): the real one, or with {@code packSun} the pack's own ({@link #packSunDir} of the
     * phase; the moon opposite).
     */
    public static Vector3f lightDir(Sky sky, boolean packSun, boolean sun, float sunPathRotation, Vector3f out) {
        if (!packSun) return out.set(sun ? sky.sunDir : sky.moonDir);
        return packSunDir(sky.phaseDeg + (sun ? 0.0 : 180.0), sunPathRotation, out);
    }

    /**
     * The shadow camera's rotation: from the real sun (by night the moon, {@link #shadowRotation}), or with
     * {@code packSun} Iris's own from the pack's sunPathRotation and this frame's shadowAngle
     * ({@link #packShadowRotation}).
     */
    public static void shadowCamera(Sky sky, boolean packSun, float sunPathRotation, Matrix4f pose) {
        if (packSun) packShadowRotation(shadowAngle(sky), sunPathRotation, pose);
        else shadowRotation(sky.day ? sky.sunDir : sky.moonDir, sky.phiDeg, pose);
    }

    /**
     * The vanilla-convention angle (degrees) at which the vanilla sky draws a body in a pack's own convention: the
     * phase for the sun and the stars, opposite for the moon (as the SUN/MOON/STAR_ANGLE attributes carry it).
     */
    public static double packSkyAngleDeg(Sky sky, int body) {
        return sky.phaseDeg + (body == MOON ? 180.0 : 0.0);
    }

    /**
     * The rotation the vanilla sky renderer applies to a body (after {@code Ry(-90)} and, with a shader pack, Iris's
     * {@code Rz(sunPathRotation)}) to draw it at the real place: the body's sky rotation with Iris's tilt undone, so
     * the drawn disc stays where sunPosition says.
     */
    public static Quaternionf realSkyRotation(Sky sky, int body, float irisTiltDeg, Quaternionf out) {
        Quaternionf q = body == SUN ? sky.sun : body == MOON ? sky.moon : sky.stars;
        if (irisTiltDeg == 0f) return out.set(q);
        return out.rotationZ((float) Math.toRadians(-irisTiltDeg)).mul(q);
    }

    /**
     * The shadow camera's rotation for a light direction {@code l} (world axes): view +z toward the light, view x along
     * the celestial equator (pole × l), so the shadow map turns with the sky like Iris's own matrix does.
     */
    public static void shadowRotation(Vector3f l, double phiDeg, Matrix4f pose) {
        double pr = Math.toRadians(phiDeg);
        Vector3f pole = new Vector3f(0, (float) Math.sin(pr), (float) -Math.cos(pr));
        Vector3f z = new Vector3f(l).normalize();
        Vector3f x = new Vector3f(pole).cross(z);
        if (x.lengthSquared() < 1e-8f) x.set(1, 0, 0).cross(z);
        x.normalize();
        Vector3f y = new Vector3f(z).cross(x);
        pose.identity()
                .m00(x.x).m10(x.y).m20(x.z)
                .m01(y.x).m11(y.y).m21(y.z)
                .m02(z.x).m12(z.y).m22(z.z);
    }
}
