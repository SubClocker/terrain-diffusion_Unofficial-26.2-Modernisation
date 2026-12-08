package com.github.xandergos.terraindiffusionmc.indoor.core;

import java.util.function.DoubleUnaryOperator;

/**
 * The room as one thermal node (pure): conductance UA to the outdoor air, G to the ground at depth, U_i through each
 * partition to the air beyond it (a neighbour room's temperature), heat from blocks, bodies and the sun through glass,
 * and a heat capacity C. The room's temperature relaxes toward its steady state with the time constant
 * C / (UA + G + ΣU_i), in game time (one tick is {@value #TICK_SECONDS} physical seconds: a game day is 24 h).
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
    /**
     * The most the sun through glass lifts a room over the rest of its balance (K): a closed glasshouse in full sun runs
     * 15-25 K over the outdoor air, its plants' evaporation and the shell's air films set the rest.
     */
    public static final float SOLAR_MAX_RISE = 20f;
    /**
     * Stack ventilation of one open roof hatch (W/K per sqrt K of the room's excess over the outdoor air): about
     * 0.5 m³/s through a 1 m² opening at 15 K over 3 m of height.
     */
    public static final float VENT_K = 150f;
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
     * The steady state of a room, every partition taken to face the outdoor air.
     *
     * @param tOut    outdoor air (degC)
     * @param tGround ground temperature per depth bin ({@link RoomShell#BIN_DEPTH}; NaN entries take tOut)
     * @param qOther  heat of bodies (W)
     */
    public static Balance balance(RoomShell s, float tOut, float[] tGround, Sun sun, float qOther) {
        return balance(s, tOut, tGround, sun, qOther, null);
    }

    /**
     * The steady state of a room with the air beyond its partitions:
     * T_ss = (UA·T_out + ΣG·T_ground + ΣU_i·T_i + Q) / (UA + G + ΣU_i).
     *
     * @param tPart temperature of the enclosed air beyond each partition group ({@link RoomShell#partCells}); null or NaN
     *              entries: that air is outdoors and the group is an outside face (its conduction, leaks and vents)
     */
    public static Balance balance(RoomShell s, float tOut, float[] tGround, Sun sun, float qOther, float[] tPart) {
        double uaT = outdoorConductance(s, tPart);
        float vents = s.vents;
        double num = 0, den = 0;
        for (int k = 0; k < s.partU.length; k++) {
            if (outdoors(tPart, k)) {
                vents += s.partOutVents[k];
                continue;
            }
            double u = s.partU[k] + s.partInfil[k];
            num += u * tPart[k];
            den += u;
        }
        num += uaT * tOut;
        den += uaT;
        for (int k = 0; k < s.gBins.length; k++) {
            float g = s.gBins[k];
            if (g <= 0f) continue;
            float tg = tGround != null && k < tGround.length && !Float.isNaN(tGround[k]) ? tGround[k] : tOut;
            num += g * tg;
            den += g;
        }
        // the sun lifts the room at most SOLAR_MAX_RISE over its balance without it
        float qSol = (float) Math.min(solar(s, sun), SOLAR_MAX_RISE * den);
        double q = s.qSrc + qOther;
        float passive = clamp(solve(num + qSol, den, vents, tOut));
        float steady = clamp(solve(num + q + qSol, den, vents, tOut));
        double denAt = den + vent(vents, steady - tOut);
        float tau = (float) (s.c / denAt);
        return new Balance(steady, passive, tau, (float) denAt, qSol, s.qSrc);
    }

    private static boolean outdoors(float[] tPart, int k) {
        return tPart == null || k >= tPart.length || Float.isNaN(tPart[k]);
    }

    /** Conductance to the outdoor air (W/K) with the partition groups whose far air is outdoors (NaN in tPart). */
    public static double outdoorConductance(RoomShell s, float[] tPart) {
        double u = s.uaTotal();
        for (int k = 0; k < s.partU.length; k++) {
            if (outdoors(tPart, k)) u += s.partOutUa[k] + s.partOutLeak[k];
            else u -= s.partInfil[k];
        }
        return u;
    }

    /** Conductance through the partition groups to enclosed air beyond them (W/K). */
    public static double partitionConductance(RoomShell s, float[] tPart) {
        double u = 0;
        for (int k = 0; k < s.partU.length; k++) {
            if (!outdoors(tPart, k)) u += s.partU[k] + s.partInfil[k];
        }
        return u;
    }

    /** Stack ventilation (W/K) of {@code vents} openings with the room {@code excess} K over the outdoor air. */
    public static double vent(float vents, double excess) {
        return vents > 0f && excess > 0 ? VENT_K * vents * Math.sqrt(excess) : 0.0;
    }

    /** T with (num - den·T) - vent(T - tOut)·(T - tOut) = 0 (bisection: the left side falls with T). */
    private static float solve(double num, double den, float vents, float tOut) {
        double t0 = num / den;
        if (vents <= 0f || t0 <= tOut) return (float) t0;
        double lo = tOut, hi = t0;
        for (int i = 0; i < 40; i++) {
            double m = 0.5 * (lo + hi);
            double f = num - den * m - vent(vents, m - tOut) * (m - tOut);
            if (f > 0) lo = m;
            else hi = m;
        }
        return (float) (0.5 * (lo + hi));
    }

    /**
     * How much of the outdoor wind reaches the inside of a room (0..1): a tight room has still air (a little seeps
     * through the shell), its leaks, open doors and windows let in a draught that grows with their area against the
     * room's size.
     */
    public static float draught(RoomShell s) {
        return draught(s, null);
    }

    /** {@link #draught(RoomShell)} with the partition groups whose far air is outdoors (NaN in tPart) letting it in. */
    public static float draught(RoomShell s, float[] tPart) {
        double leak = s.leak;
        for (int k = 0; k < s.partU.length; k++) if (outdoors(tPart, k)) leak += s.partOutLeak[k];
        double open = leak / 40.0;   // in open door faces (40 W/K each)
        double f = 0.015 + 0.5 * open / (open + Math.sqrt(s.size()));
        return (float) Math.min(0.4, f);
    }

    /** The room's temperature after {@code dtSeconds} toward the steady state (exact for any step). */
    public static float relax(float t, float steady, float tauSeconds, double dtSeconds) {
        if (Float.isNaN(t) || dtSeconds >= 5 * tauSeconds) return steady;
        if (dtSeconds <= 0) return t;
        return (float) (steady + (t - steady) * Math.exp(-dtSeconds / tauSeconds));
    }

    /**
     * The room's day mean (degC): its temperature now with the outdoor day-night swing taken off, as much of it as
     * reaches the room (the share through the air, damped by the room's thermal mass; a neighbour room beyond a
     * partition is taken to hold its day mean).
     */
    public static float dayMean(float t, float tOut, float tOutMean, RoomShell s, float tauSeconds) {
        return dayMean(t, tOut, tOutMean, s, tauSeconds, null);
    }

    /** {@link #dayMean(float, float, float, RoomShell, float)} with the air beyond the partitions as in {@link #balance}. */
    public static float dayMean(float t, float tOut, float tOutMean, RoomShell s, float tauSeconds, float[] tPart) {
        if (Float.isNaN(tOutMean)) return t;
        double uaT = outdoorConductance(s, tPart), share = uaT / (uaT + s.g() + partitionConductance(s, tPart));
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
