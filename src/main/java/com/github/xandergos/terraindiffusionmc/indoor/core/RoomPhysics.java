package com.github.xandergos.terraindiffusionmc.indoor.core;

import java.util.function.DoubleUnaryOperator;

/**
 * The room as one thermal node (pure): conductance UA to the outdoor air, G to the ground at depth, U_i through each
 * partition to the air beyond it (a neighbour room's temperature), heat from blocks, bodies and the sun through glass,
 * and a heat capacity C. The room's temperature relaxes toward its steady state with the time constant
 * C / (UA + G + ΣU_i), in game time (one tick is {@value #TICK_SECONDS} physical seconds: a game day is 24 h).
 *
 * <p>Coolers are one-sided sinks ({@link Sinks}): a conductance g to a sink temperature Ts that only acts while the room
 * is warmer, {@code -g·max(0, T - Ts)}: melting ice and snow (Ts = 0 degC), evaporating water (Ts = the room air's wet
 * bulb, {@link #evaporation}), other mods' cold blocks. A room can never be cooled below a sink. Open side openings
 * (doors, gates, trapdoors in walls) ventilate both ways ({@link #ventConductance}): an open door at night flushes the
 * day's heat out, by day it lets warm air in.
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
    /** Surface coefficient of a cold or wet block's face open to the room (W/m²K): the inside air film. */
    public static final double H_COLD = 1.0 / RoomScanner.R_SURF_IN;
    /** Psychrometric constant (kPa/K), latent heats of evaporation and of melting (J/kg). */
    public static final double GAMMA = 0.066, L_V = 2.45e6, L_F = 3.34e5;
    /** Seconds in a game day. */
    public static final double DAY_SECONDS = 86400.0;

    /** One-sided sinks: heat {@code -g[k]·max(0, T - t[k])} (W), t in degC, g in W/K. */
    public record Sinks(float[] t, float[] g) {
        public static final Sinks NONE = new Sinks(new float[0], new float[0]);

        public boolean any() {
            for (float v : g) if (v > 0f) return true;
            return false;
        }

        /** The lowest sink temperature (+Inf: none). */
        public double min() {
            double m = Double.POSITIVE_INFINITY;
            for (int k = 0; k < t.length; k++) if (g[k] > 0f) m = Math.min(m, t[k]);
            return m;
        }
    }

    /** One sink (an evaporation sink: the wet bulb and its conductance; g = 0: none). */
    public record Sink(float t, float g) {
        public static final Sink NONE = new Sink(Float.NaN, 0f);
    }

    /** The sun on the room: altitude, azimuth (degrees clockwise from north), beam normal to the sun and diffuse (W/m²). */
    public record Sun(float altitudeDeg, float azimuthDeg, float beam, float diffuse) {
        public static final Sun NIGHT = new Sun(-10f, 0f, 0f, 0f);
    }

    /**
     * What the room does now.
     *
     * @param conductance UA + G + ΣU_i with the vents' and the active sinks' conductance at the steady state (W/K)
     * @param sourcesW    heat of the blocks (positive, W)
     * @param coldW       heat taken up by the sinks at the steady state (W, >= 0)
     * @param ventK       ventilation of open openings at the steady state (W/K)
     * @param qColdW      heat of fixed coolers (W, <= 0)
     */
    public record Balance(float steadyC, float passiveC, float tauSeconds, float conductance, float solarW,
                          float sourcesW, float coldW, float ventK, float qColdW) {
        public Balance(float steadyC, float passiveC, float tauSeconds, float conductance, float solarW, float sourcesW) {
            this(steadyC, passiveC, tauSeconds, conductance, solarW, sourcesW, 0f, 0f, 0f);
        }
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
        return balance(s, tOut, tGround, sun, qOther, tPart, null);
    }

    /**
     * {@link #balance(RoomShell, float, float[], Sun, float, float[])} with one-sided sinks (null: none): the steady
     * state T of {@code num + Q - den·T - V(T - T_out)·(T - T_out) - Σ g_k·max(0, T - t_k) = 0}. Every term falls with
     * T, so one bisection finds it. The passive state leaves out both the heat of blocks and bodies and the sinks (a
     * room just built starts uncooled).
     */
    public static Balance balance(RoomShell s, float tOut, float[] tGround, Sun sun, float qOther, float[] tPart,
                                  Sinks sinks) {
        Sinks k0 = sinks != null ? sinks : Sinks.NONE;
        double uaT = outdoorConductance(s, tPart);
        float vents = s.vents, ventsSide = s.ventsSide;
        double num = 0, den = 0;
        for (int k = 0; k < s.partU.length; k++) {
            if (outdoors(tPart, k)) {
                vents += s.partOutVents[k];
                ventsSide += s.partOutVentsSide[k];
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
        if (s.qCold < 0f) q += s.qCold;
        float passive = clamp(solve(num + qSol, den, vents, ventsSide, tOut, Sinks.NONE));
        float steady = clamp(solve(num + q + qSol, den, vents, ventsSide, tOut, k0));
        double vk = ventConductance(vents, ventsSide, steady - tOut);
        double denAt = den + vk + sinkConductance(k0, steady);
        float tau = (float) (s.c / denAt);
        return new Balance(steady, passive, tau, (float) denAt, qSol, s.qSrc, (float) sinkPower(k0, steady),
                (float) vk, Math.min(0f, s.qCold));
    }

    /** Heat the sinks take up with the room at T (W, >= 0). */
    public static double sinkPower(Sinks k, double t) {
        if (k == null) return 0.0;
        double q = 0;
        for (int i = 0; i < k.g().length; i++) if (k.g()[i] > 0f && t > k.t()[i]) q += k.g()[i] * (t - k.t()[i]);
        return q;
    }

    /** Conductance of the sinks active with the room at T (W/K). */
    public static double sinkConductance(Sinks k, double t) {
        if (k == null) return 0.0;
        double g = 0;
        for (int i = 0; i < k.g().length; i++) if (k.g()[i] > 0f && t > k.t()[i]) g += k.g()[i];
        return g;
    }

    /** The room's vents with the partition groups whose far air is outdoors: {total, side}. */
    public static float[] vents(RoomShell s, float[] tPart) {
        float v = s.vents, vs = s.ventsSide;
        for (int k = 0; k < s.partU.length; k++) {
            if (outdoors(tPart, k)) {
                v += s.partOutVents[k];
                vs += s.partOutVentsSide[k];
            }
        }
        return new float[]{v, vs};
    }

    /**
     * Ventilation (W/K) of open openings with the room {@code excess} K over the outdoor air: every opening vents a
     * warmer room by the stack effect; side openings (doors, gates, trapdoors in walls) also let warmer outdoor air in
     * (a room cooler than outside), roof hatches do not (cold air pools and stays).
     */
    public static double ventConductance(float vents, float ventsSide, double excess) {
        if (excess > 0) return vent(vents, excess);
        if (excess < 0 && ventsSide > 0f) return VENT_K * ventsSide * Math.sqrt(-excess);
        return 0.0;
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

    /**
     * T with f(T) = (num - den·T) - V(T - tOut)·(T - tOut) - Σ g_k·max(0, T - t_k) = 0 (bisection: f falls with T). The
     * root lies in [min(t0, tOut, min t_k), max(t0, tOut)] with t0 = num/den: f is >= 0 at the low end and <= 0 at the
     * high end.
     */
    static float solve(double num, double den, float vents, float ventsSide, float tOut, Sinks k) {
        double t0 = num / den;
        boolean sinks = k != null && k.any();
        if (!sinks && (vents <= 0f || t0 <= tOut && ventsSide <= 0f)) return (float) t0;
        double lo = Math.min(t0, tOut), hi = Math.max(t0, tOut);
        if (sinks) lo = Math.min(lo, k.min());
        for (int i = 0; i < 40; i++) {
            double m = 0.5 * (lo + hi);
            double x = m - tOut;
            double f = num - den * m - ventConductance(vents, ventsSide, x) * x - sinkPower(k, m);
            if (f > 0) lo = m;
            else hi = m;
        }
        return (float) (0.5 * (lo + hi));
    }

    /** Saturation vapour pressure over water (kPa; Magnus, as the weather's). */
    public static double es(double t) {
        return 0.6112 * Math.exp(17.62 * t / (243.12 + t));
    }

    /** d es / dT (kPa/K). */
    private static double esSlope(double t) {
        return es(t) * 17.62 * 243.12 / sq(243.12 + t);
    }

    /** Wet-bulb temperature (degC) of air at t degC with vapour pressure e kPa: es(Tw) = e + GAMMA·(t - Tw), Tw <= t. */
    public static double wetBulb(double t, double e) {
        double tw = t;
        for (int i = 0; i < 20; i++) {
            double f = es(tw) - GAMMA * (t - tw) - e, d = esSlope(tw) + GAMMA;
            tw -= f / d;
        }
        return Math.min(t, tw);
    }

    /**
     * Air the room exchanges with the outdoors (W/K): leaks, infiltration and open vents, not conduction (partition
     * groups whose far air is outdoors: their leaks; enclosed: less their infiltration).
     */
    public static double exchange(RoomShell s, float[] tPart, double ventK) {
        double g = s.leak + s.infil;
        for (int k = 0; k < s.partU.length; k++) {
            if (outdoors(tPart, k)) g += s.partOutLeak[k];
            else g -= s.partInfil[k];
        }
        return Math.max(0.0, g) + ventK;
    }

    /**
     * The evaporation sink of the room's wet surfaces: water at the room air's wet bulb, Tw(T_room, e), where e is the
     * outdoor air's vapour pressure (the room's air is the outdoor air exchanged). The latent heat the exchanged air
     * can carry off is G_v·Δe/γ; as the room's vapour rises by Δe its wet bulb rises by Δe/(γ + s) (s = d es/dT at
     * Tw), so the surface conductance H·A_w acts in series with G_v·(1 + s/γ): a sealed room saturates and stops
     * cooling, a humid climate gives little, a hot dry one several kelvin. {@code tRoom} is the room's last temperature
     * (lagged, as the partitions are): the error is a fraction of a step's change and goes away over the updates. No
     * condensation (one-sided).
     *
     * @param vents   the room's vents, total and side ({@link #vents})
     * @param eOut    outdoor vapour pressure (kPa)
     * @param wetArea wet area open to the room (m²)
     */
    public static Sink evaporation(RoomShell s, float[] tPart, float[] vents, float tRoom, float tOut, double eOut,
                                   float wetArea) {
        if (!(wetArea > 0f) || !(tRoom > 0.5f) || Double.isNaN(eOut)) return Sink.NONE;
        double tw = wetBulb(tRoom, Math.min(Math.max(0.0, eOut), es(tRoom)));
        double slope = esSlope(tw);
        double gv = exchange(s, tPart, ventConductance(vents[0], vents[1], tRoom - tOut));
        double gvp = gv * (1 + slope / GAMMA);
        double ha = H_COLD * wetArea;
        double g = gvp > 0 ? ha * gvp / (ha + gvp) : 0.0;
        return g > 0 ? new Sink((float) tw, (float) g) : Sink.NONE;
    }

    /**
     * The room air's vapour pressure with the water it evaporates (kPa): the outdoor air's plus what the exchange
     * carries, {@code e_out + Q_e·γ/G_v}, at most saturation.
     */
    public static double roomVapour(double eOut, double qEvap, double gv, double tRoom) {
        double sat = es(tRoom);
        if (!(gv > 0)) return qEvap > 0 ? sat : Math.min(eOut, sat);
        return Math.min(sat, eOut + Math.max(0.0, qEvap) * GAMMA / gv);
    }

    /** The sinks with one more (an evaporation sink; g = 0: the same sinks). */
    public static Sinks with(float[] t, float[] g, Sink extra) {
        if (extra == null || !(extra.g() > 0f)) return t.length == 0 ? Sinks.NONE : new Sinks(t, g);
        float[] t2 = java.util.Arrays.copyOf(t, t.length + 1), g2 = java.util.Arrays.copyOf(g, g.length + 1);
        t2[t.length] = extra.t();
        g2[g.length] = extra.g();
        return new Sinks(t2, g2);
    }

    /** Mean of the relaxation T(s) = Tss + (T0 - Tss)·e^(-s/τ) over [0, dt]. */
    public static double meanOver(double t0, double tss, double tau, double dt) {
        if (!(dt > 0) || Double.isNaN(t0)) return t0;
        if (!(tau > 0)) return tss;
        double x = dt / tau;
        double f = x < 1e-6 ? 1 - 0.5 * x : (1 - Math.exp(-x)) / x;
        return tss + (t0 - tss) * f;
    }

    /**
     * The mean of a room's temperature over the last game day: hourly bins of its time integral, each step adding its
     * exact mean ({@link #meanOver}) to the hours it spans; the hour the day is sliding out of counts by the part of it
     * still inside. Unlike an exponential mean it keeps none of the day's swing:
     * what the room did over the day (a door open at night, shut by day) is its mean. Not thread-safe.
     */
    public static final class DayBins {
        /** Game ticks per bin (a game hour), bins kept (a day and the hour the window is sliding out of). */
        public static final long HOUR = 1000L;
        private static final int N = 25;
        private final double[] integ = new double[N], sec = new double[N];
        private long hour = Long.MIN_VALUE;

        /** Adds a step from one tick to another with its mean temperature. */
        public void add(long fromTick, long toTick, double mean) {
            if (toTick <= fromTick || Double.isNaN(mean)) return;
            long h0 = Math.floorDiv(fromTick, HOUR), h1 = Math.floorDiv(toTick - 1, HOUR);
            if (h1 - h0 >= N) {
                h0 = h1 - (N - 1);
                fromTick = h0 * HOUR;
            }
            for (long h = h0; h <= h1; h++) {
                if (hour == Long.MIN_VALUE || h - hour >= N) {
                    java.util.Arrays.fill(integ, 0);
                    java.util.Arrays.fill(sec, 0);
                    hour = h;
                }
                while (hour < h) {
                    hour++;
                    int i = (int) Math.floorMod(hour, (long) N);
                    integ[i] = 0;
                    sec[i] = 0;
                }
                if (hour - h >= N) continue;
                long a = Math.max(fromTick, h * HOUR), b = Math.min(toTick, (h + 1) * HOUR);
                if (b <= a) continue;
                int i = (int) Math.floorMod(h, (long) N);
                double ds = (b - a) * TICK_SECONDS;
                integ[i] += mean * ds;
                sec[i] += ds;
            }
        }

        /** The weight of the oldest bin: the part of its hour still inside the day the newest hour has not filled. */
        private double oldWeight() {
            if (hour == Long.MIN_VALUE) return 0;
            double f = sec[(int) Math.floorMod(hour, (long) N)] / (HOUR * TICK_SECONDS);
            return Math.max(0, 1 - f);
        }

        /** Seconds of history held (at most a day). */
        public double seconds() {
            if (hour == Long.MIN_VALUE) return 0;
            int old = (int) Math.floorMod(hour + 1, (long) N);
            double s = 0;
            for (int i = 0; i < N; i++) s += i == old ? oldWeight() * sec[i] : sec[i];
            return Math.min(DAY_SECONDS, s);
        }

        /** The mean over the history held (NaN: none). */
        public double mean() {
            if (hour == Long.MIN_VALUE) return Double.NaN;
            int old = (int) Math.floorMod(hour + 1, (long) N);
            double w = oldWeight(), s = 0, t = 0;
            for (int i = 0; i < N; i++) {
                double k = i == old ? w : 1;
                s += k * sec[i];
                t += k * integ[i];
            }
            return s > 0 ? t / s : Double.NaN;
        }

        public DayBins copy() {
            DayBins d = new DayBins();
            System.arraycopy(integ, 0, d.integ, 0, N);
            System.arraycopy(sec, 0, d.sec, 0, N);
            d.hour = hour;
            return d;
        }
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
        return dayMean(t, tOut, tOutMean, s, tauSeconds, tPart, 0.0, 0.0);
    }

    /**
     * {@link #dayMean(float, float, float, RoomShell, float, float[])} with open vents (they carry the outdoor swing in,
     * W/K) and active sinks (they hold the room to their own temperature, W/K).
     */
    public static float dayMean(float t, float tOut, float tOutMean, RoomShell s, float tauSeconds, float[] tPart,
                                double ventK, double sinkG) {
        if (Float.isNaN(tOutMean)) return t;
        double uaT = outdoorConductance(s, tPart) + ventK;
        double share = uaT / (uaT + s.g() + partitionConductance(s, tPart) + sinkG);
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
