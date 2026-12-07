package com.github.xandergos.terraindiffusionmc.indoor.core;

import java.util.function.DoubleUnaryOperator;

/**
 * The room as one thermal node (pure): conductance UA to the outdoor air, G to the ground at depth, heat from blocks,
 * bodies and the sun through glass, and a heat capacity C. The room's temperature relaxes toward its steady state with
 * the time constant C / (UA + G), in game time (one tick is {@value #TICK_SECONDS} physical seconds: a game day is 24 h).
 */
public final class RoomPhysics {
    private RoomPhysics() {
    }

    /** Physical seconds per game tick (24000 ticks = 24 h). */
    public static final double TICK_SECONDS = 3.6;
    /** Damping depth of the yearly wave in the ground (blocks taken as metres). */
    public static final double GROUND_DAMPING = 2.0;
    /** Fraction of the sunlight passed by glass that warms the room. */
    public static final float SOLAR_ABSORB = 0.7f;
    /** Heat of a player (W). */
    public static final float PLAYER_W = 120f;
    /** Limits of the steady state (degC): a campfire in an igloo is hot, not 157 degC. */
    public static final float MIN_C = -60f, MAX_C = 60f;

    /** The sun on the room: altitude, azimuth (degrees clockwise from north), beam normal to the sun and diffuse (W/m²). */
    public record Sun(float altitudeDeg, float azimuthDeg, float beam, float diffuse) {
        public static final Sun NIGHT = new Sun(-10f, 0f, 0f, 0f);
    }

    /** What the room does now. */
    public record Balance(float steadyC, float passiveC, float tauSeconds, float conductance, float solarW, float sourcesW) {
    }

    /**
     * Ground temperature at a depth (degC): the annual mean plus the seasonal wave, damped by e^(-d/D) and delayed by
     * (d/D)·365/2π days.
     *
     * @param tMean           annual mean air temperature there (degC)
     * @param seasonalOffset  the season's offset from the annual mean on a day of the year (degC)
     * @param doy             day of the year now (NaN: no seasons)
     * @param depth           blocks below the surface
     */
    public static float groundTemperature(float tMean, DoubleUnaryOperator seasonalOffset, double doy, double depth) {
        if (Double.isNaN(doy)) return tMean;
        double lag = depth / GROUND_DAMPING * 365.0 / (2 * Math.PI);
        double day = ((doy - lag) % 365.0 + 365.0) % 365.0;
        return (float) (tMean + seasonalOffset.applyAsDouble(day) * Math.exp(-depth / GROUND_DAMPING));
    }

    /** Sunlight through the room's glass that warms it (W). */
    public static float solar(RoomShell s, Sun sun) {
        if (sun == null || sun.altitudeDeg() <= 0f || s.glassFaces == 0) return 0f;
        double alt = Math.toRadians(sun.altitudeDeg()), az = Math.toRadians(sun.azimuthDeg());
        double sinA = Math.sin(alt), cosA = Math.cos(alt);
        double beam = Math.max(0f, sun.beam()), dif = Math.max(0f, sun.diffuse());
        double up = beam * sinA + dif;
        double shx = Math.sin(az), shz = -Math.cos(az);   // toward the sun, x east, z south
        // outward normals of the N, E, S, W faces
        double[] nx = {0, 1, 0, -1}, nz = {-1, 0, 1, 0};
        double q = s.solarUp * up;
        for (int k = 0; k < 4; k++) {
            if (s.solarSide[k] <= 0f) continue;
            q += s.solarSide[k] * (beam * cosA * Math.max(0, nx[k] * shx + nz[k] * shz) + 0.5 * dif);
        }
        q *= SOLAR_ABSORB;
        double cap = SOLAR_ABSORB * (s.floorFaces + 0.5 * s.glassFaces) * (beam + dif);
        return (float) Math.min(q, cap);
    }

    /**
     * The steady state of a room.
     *
     * @param tOut    outdoor air (degC)
     * @param tGround ground temperature per depth bin ({@link RoomShell#BIN_DEPTH}; NaN entries take tOut)
     * @param qOther  heat of bodies (W)
     */
    public static Balance balance(RoomShell s, float tOut, float[] tGround, Sun sun, float qOther) {
        double uaT = s.uaTotal();
        double num = uaT * tOut, den = uaT;
        for (int k = 0; k < s.gBins.length; k++) {
            float g = s.gBins[k];
            if (g <= 0f) continue;
            float tg = tGround != null && k < tGround.length && !Float.isNaN(tGround[k]) ? tGround[k] : tOut;
            num += g * tg;
            den += g;
        }
        float qSol = solar(s, sun);
        double q = s.qSrc + qSol + qOther;
        float passive = clamp((float) ((num + qSol) / den));
        float steady = clamp((float) ((num + q) / den));
        float tau = (float) (s.c / den);
        return new Balance(steady, passive, tau, (float) den, qSol, s.qSrc);
    }

    /** The room's temperature after {@code dtSeconds} toward the steady state (exact for any step). */
    public static float relax(float t, float steady, float tauSeconds, double dtSeconds) {
        if (Float.isNaN(t) || dtSeconds >= 5 * tauSeconds) return steady;
        if (dtSeconds <= 0) return t;
        return (float) (steady + (t - steady) * Math.exp(-dtSeconds / tauSeconds));
    }

    /**
     * The room's day mean (degC): its temperature now with the outdoor day-night swing taken off, as much of it as
     * reaches the room (the share through the air, damped by the room's thermal mass).
     */
    public static float dayMean(float t, float tOut, float tOutMean, RoomShell s, float tauSeconds) {
        if (Float.isNaN(tOutMean)) return t;
        double uaT = s.uaTotal(), share = uaT / (uaT + s.g());
        double k = 1.0 / Math.sqrt(1 + sq(2 * Math.PI * tauSeconds / 86400.0));
        return (float) (t + (tOutMean - tOut) * share * k);
    }

    private static float clamp(float v) {
        return Math.max(MIN_C, Math.min(MAX_C, v));
    }

    private static double sq(double v) {
        return v * v;
    }
}
