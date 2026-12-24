package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.weather.Seasons;
import com.github.xandergos.terraindiffusionmc.weather.WeatherModel;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * The snow around one point of a wide grid ({@link #SPACING_M}): a {@link SnowBand} every {@link #BAND_M} of height, as far
 * up and down as the land asked about reaches. Between points and heights the snow is interpolated ({@link SnowField}).
 *
 * <p><b>Land nobody has seen</b> gets the snow this winter's weather would have left: the model is run from the end of last
 * summer to now with the mod's own weather of those days ({@link WeatherModel#past}), a year more where snow outlives the
 * summer. The same weather then goes on hour by hour while someone is near, so seen and unseen land join. After a long
 * absence the saved snow is run on the same way.
 *
 * <p>All methods that change it lock the node; {@link #view} is an immutable picture for any thread.
 */
public final class SnowNode {
    /** Distance between points (world metres): half a cell of the climate map. */
    public static final double SPACING_M = 3840;
    /** Height between bands (m). */
    public static final int BAND_M = 100;
    /** Bands go no lower and no higher than this ({@code altitude / BAND_M}). */
    static final int K_MIN = 0, K_MAX = 95;
    /** Longest gap run through; after more the snow is worked out anew. */
    static final int GAP_MAX_H = 400 * 24;
    /** Days after the warmest day at which a year's snow is reckoned from: the least of the year lies. */
    private static final float START_AFTER_WARMEST = 50f;
    /** Mean of the warmest day (degC) under which snow may outlive the summer. */
    private static final float PERENNIAL_C = 8f;

    /**
     * The snow at a moment, for bands {@code k0 .. k0 + n - 1}: per band and kind of ground depth (m), cover (0..1), water
     * equivalent (mm) and outflow (mm/h), and per band the snow on the crowns (mm) and what fell since the end of last
     * summer (mm of water, less than 0: not known), with the number of that winter.
     */
    public record View(long hour, int k0, int n, float[] depth, float[] cover, float[] swe, float[] melt, float[] crown,
                       float[] fallen, int winter) {
        boolean has(int lo, int hi) {
            return n > 0 && lo >= k0 && hi < k0 + n;
        }
    }

    final int i, j;
    /** World metres. */
    final double x, z;
    private final WeatherModel.Place place;
    /** Fall of the air temperature with height (K/m, negative), as the weather's. */
    private final float lapse;
    private int k0;
    private SnowBand[] bands = new SnowBand[0];
    private Snow17.Params[][] hourly = new Snow17.Params[0][];
    private long hour;
    private int winter;
    private volatile View view;
    /** Game time at which someone last asked (the service's bookkeeping). */
    volatile long used;

    SnowNode(int i, int j, WeatherModel.Place place) {
        this.i = i;
        this.j = j;
        this.x = place.x();
        this.z = place.z();
        this.place = place;
        this.lapse = Math.max(-9.8f, Math.min(-4f, -6.5f + 0.0015f * place.precip())) / 1000f;
    }

    /** The current picture; null before anything was asked for. */
    public View view() {
        return view;
    }

    /** Mean annual air temperature (degC) at a height (m). */
    float mean(float altitude) {
        return place.temp() + lapse * (altitude - (Float.isNaN(place.h()) ? 0f : place.h()));
    }

    /** Whether it can never snow at a height here: its coldest rainy night stays above the snow line. */
    private boolean snowless(float altitude) {
        return mean(altitude) - place.amplitude() * Seasons.scale() - 15f > 1f;
    }

    static int bandBelow(double altitude) {
        return Math.max(K_MIN, Math.min(K_MAX, (int) Math.floor(altitude / BAND_M)));
    }

    /**
     * Brings the node to {@code now} with bands {@code lo..hi} (and those between them and what it has) and returns its
     * picture.
     *
     * @param sky the weather as it is now for the running hour, or null: the model's own ({@link WeatherModel#past})
     */
    synchronized View bring(WeatherModel model, SnowTime now, int lo, int hi, Sky sky) {
        lo = Math.max(K_MIN, Math.min(K_MAX, lo));
        hi = Math.max(lo, Math.min(K_MAX, hi));
        boolean dirty = false;
        if (bands.length > 0 && hour != now.hour()) {
            if (hour > now.hour() || now.hour() - hour > GAP_MAX_H) {
                bands = new SnowBand[0];   // another time altogether: from the weather of the past
            } else {
                run(model, now, bands, hour, sky);
                dirty = true;
            }
        }
        hour = now.hour();
        if (bands.length == 0) {
            k0 = lo;
            bands = make(model, now, lo, hi, null, 0);
            dirty = true;
        } else {
            if (lo < k0) {
                SnowBand[] add = make(model, now, lo, k0 - 1, bands[0], k0);
                bands = join(add, bands);
                k0 = lo;
                dirty = true;
            }
            int top = k0 + bands.length - 1;
            if (hi > top) {
                bands = join(bands, make(model, now, top + 1, hi, bands[bands.length - 1], top));
                dirty = true;
            }
        }
        if (dirty || view == null) {
            winter = winter(now.clock());
            view = picture();
        }
        return view;
    }

    private static SnowBand[] join(SnowBand[] a, SnowBand[] b) {
        SnowBand[] c = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }

    /**
     * New bands from the past weather. Beside a band that has lived through the weather as it was ({@code near}, at
     * {@code kNear}), their snow is scaled as that band's differs from its own reckoning.
     */
    private SnowBand[] make(WeatherModel model, SnowTime now, int lo, int hi, SnowBand near, int kNear) {
        int n = hi - lo + 1;
        SnowBand[] b = new SnowBand[n + (near != null ? 1 : 0)];
        for (int k = 0; k < n; k++) b[k] = new SnowBand((lo + k) * BAND_M);
        if (near != null) b[n] = new SnowBand(kNear * BAND_M);
        history(model, now, b);
        if (near != null) {
            for (int q = 0; q < SnowBand.KINDS; q++) {
                float was = b[n].s[q].twe, is = near.s[q].twe;
                if (was < 5f || is < 5f) continue;
                float r = Math.max(0.3f, Math.min(3f, is / was));
                for (int k = 0; k < n; k++) {
                    Snow17.State s = b[k].s[q];
                    if (s.twe >= 5f) {
                        Snow17.adjust(s, params(b[k], 1)[q], s.twe * r);
                        s.twe = s.we + s.liqw + s.storge;
                    }
                }
            }
            b = java.util.Arrays.copyOf(b, n);
        }
        return b;
    }

    private Snow17.Params[] params(SnowBand b, int hours) {
        return SnowBand.params(place.phi(), b.altitude, mean(b.altitude), hours);
    }

    /** Runs new bands from the end of last summer (or the one before) to now. */
    private void history(WeatherModel model, SnowTime now, SnowBand[] b) {
        double days = since(WorldPlanet.seasonDoy(SnowTime.doy(now.clock()), z));
        long start = now.hour() - (long) (days * 24);
        java.util.List<SnowBand> cold = new java.util.ArrayList<>(), any = new java.util.ArrayList<>();
        for (SnowBand q : b) {
            if (snowless(q.altitude)) continue;
            any.add(q);
            if (mean(q.altitude) + place.amplitude() * Seasons.scale() < PERENNIAL_C) cold.add(q);
        }
        if (any.isEmpty()) return;
        // the year before for the bands that keep snow through the summer; all start the last year together
        if (!cold.isEmpty()) run(model, now, cold.toArray(new SnowBand[0]), start - 365 * 24, start, null);
        run(model, now, any.toArray(new SnowBand[0]), start, now.hour(), null);
    }

    /** Days since a year's snow began to be reckoned, on a day of the place's own year. */
    private double since(double doy) {
        double days = (doy - Seasons.coldestDoy(place.amplitude()) - 182.5 - START_AFTER_WARMEST) % 365.0;
        return days < 0 ? days + 365.0 : days;
    }

    /** The number of the winter that an overworld clock lies in, from the end of one summer to that of the next. */
    private int winter(long clock) {
        double doy = WorldPlanet.seasonDoy(SnowTime.doy(clock), z);
        return (int) Math.floor((clock / 24000.0 - doy) / 365.0 + 0.37) - (since(doy) > doy ? 1 : 0);   // (never a tie)
    }

    private void run(WeatherModel model, SnowTime now, SnowBand[] b, long from, Sky sky) {
        run(model, now, b, from, now.hour(), sky);
    }

    /** Weather of the hour that is running now (the service's: with what the simulation and commands make of it). */
    interface Sky {
        /** {rain level 0..1, temperature departure from the annual mean (K), wind (m/s)}; false where unknown. */
        boolean at(double xM, double zM, float[] out);
    }

    /** Mean wind of the weather model (m/s), for past weather. */
    private static final float MEAN_WIND = 5f;

    /** Steps bands from hour {@code from} to hour {@code to}: six hours at a time by the clock, single hours at the ends. */
    private void run(WeatherModel model, SnowTime now, SnowBand[] b, long from, long to, Sky sky) {
        if (to <= from || b.length == 0) return;
        final float[] w = new float[4];
        Snow17.Params[][] p1 = null, p6 = null;
        float[] sun = null;
        double sunDay = Double.NaN;
        boolean lagged = false;   // between runs the water on its way through the snow is kept in hourly steps
        for (long h = from; h < to; ) {
            boolean big = to - h > 12 && Math.floorMod(now.clockHour(h), 6) == 0;
            int hours = big ? 6 : 1;
            long clock = now.clockAt(h, hours);
            double doy = WorldPlanet.seasonDoy(SnowTime.doy(clock), z);
            float wind = MEAN_WIND, dT, rain;
            if (sky != null && h == now.hour() - 1 && sky.at(x, z, w)) {
                rain = w[0];
                dT = w[1];
                wind = w[2];
            } else {
                model.past(place, now.secondsAt(h, hours), SnowTime.phase(clock, x), SnowTime.doy(clock), w);
                rain = w[0];
                dT = w[1];
            }
            // the level at and below which nothing falls that anyone sees still counts: the climate's sum needs it
            float px = 8f * rain * rain * hours;
            if (Double.isNaN(sunDay) || Math.abs(doy - sunDay) > 2) {
                sun = SnowBand.sunFactors(doy, place.phi());
                sunDay = doy;
            }
            if (since(doy) < 0.26) for (SnowBand q : b) q.fallen = 0f;   // the count begins anew with every winter
            int idn = Snow17.dayNumber(doy);
            if (big != lagged) {
                for (SnowBand q : b) for (Snow17.State s : q.s) Snow17.changeStep(s);
                lagged = big;
            }
            Snow17.Params[][] p;
            if (big) {
                if (p6 == null) p6 = all(b, 6);
                p = p6;
            } else {
                if (p1 == null) p1 = b == bands ? hourly(b) : all(b, 1);
                p = p1;
            }
            for (int k = 0; k < b.length; k++) {
                b[k].step(p[k], place.temp() + lapse * (b[k].altitude - (Float.isNaN(place.h()) ? 0f : place.h())) + dT,
                        px, idn, sun, wind, hours);
            }
            h += hours;
        }
        if (lagged) for (SnowBand q : b) for (Snow17.State s : q.s) Snow17.changeStep(s);
    }

    private Snow17.Params[][] all(SnowBand[] b, int hours) {
        Snow17.Params[][] p = new Snow17.Params[b.length][];
        for (int k = 0; k < b.length; k++) p[k] = params(b[k], hours);
        return p;
    }

    /** The hourly parameters of the node's own bands, kept: they never change. */
    private Snow17.Params[][] hourly(SnowBand[] b) {
        if (hourly.length != b.length || hourlyK0 != k0) {
            hourly = all(b, 1);
            hourlyK0 = k0;
        }
        return hourly;
    }

    private int hourlyK0 = Integer.MIN_VALUE;

    private View picture() {
        int n = bands.length, m = n * SnowBand.KINDS;
        float[] d = new float[m], c = new float[m], w = new float[m], o = new float[m], cr = new float[n], fell = new float[n];
        for (int k = 0; k < n; k++) {
            SnowBand b = bands[k];
            for (int q = 0; q < SnowBand.KINDS; q++) {
                Snow17.State s = b.s[q];
                int at = k * SnowBand.KINDS + q;
                d[at] = 0.01f * s.sndpt;
                c[at] = s.we > 0f ? s.aesc : 0f;
                w[at] = s.we > 0f ? s.twe : 0f;
                o[at] = b.melt[q];
            }
            cr[k] = b.crown;
            fell[k] = b.fallen;
        }
        return new View(hour, k0, n, d, c, w, o, cr, fell, winter);
    }

    // ------------------------------------------------------------------
    // Saving
    // ------------------------------------------------------------------

    /** Numbers saved per kind of ground. */
    private static final int SAVED = 14;

    /** A node as saved: its place in the grid, the hour it stands at and its state ({@link #pack}). */
    public record Saved(int i, int j, long hour, int[] state) {
    }

    /**
     * The state as float bits: lowest band, count of bands, then per band the crowns' snow and per kind a flag and, where
     * snow lies, its carryover (the lag queue goes into the water in transit); last what fell on each band and the winter's
     * number, which worlds of preview 38 do not have. Null before the node holds anything.
     */
    synchronized Saved pack() {
        if (bands.length == 0) return null;
        float[] a = new float[3 + bands.length * (2 + SnowBand.KINDS * (SAVED + 1))];
        int n = 0;
        a[n++] = k0;
        a[n++] = bands.length;
        for (SnowBand b : bands) {
            a[n++] = b.crown;
            for (Snow17.State s : b.s) {
                if (!(s.we > 0f)) {
                    a[n++] = 0f;
                    continue;
                }
                a[n++] = 1f;
                float lag = s.storge;
                for (float e : s.exlag) lag += e;
                a[n++] = s.we;
                a[n++] = s.neghs;
                a[n++] = s.liqw;
                a[n++] = s.tindex;
                a[n++] = s.accmax;
                a[n++] = s.sb;
                a[n++] = s.sbaesc;
                a[n++] = s.sbws;
                a[n++] = lag;
                a[n++] = s.aeadj;
                a[n++] = s.sndpt;
                a[n++] = s.sntmp;
                a[n++] = s.tprev;
                a[n++] = s.aesc;
            }
        }
        for (SnowBand b : bands) a[n++] = b.fallen;
        a[n++] = winter;
        int[] bits = new int[n];
        for (int q = 0; q < n; q++) bits[q] = Float.floatToRawIntBits(a[q]);
        return new Saved(i, j, hour, bits);
    }

    /** Takes a saved state; false (and the node stays as it was) when it does not read. */
    synchronized boolean unpack(Saved saved) {
        try {
            int[] a = saved.state;
            int n = 0;
            int k = (int) num(a[n++]), count = (int) num(a[n++]);
            if (k < K_MIN || count < 1 || k + count - 1 > K_MAX) return false;
            SnowBand[] b = new SnowBand[count];
            for (int q = 0; q < count; q++) {
                b[q] = new SnowBand((k + q) * BAND_M);
                b[q].crown = num(a[n++]);
                for (Snow17.State s : b[q].s) {
                    if (num(a[n++]) == 0f) continue;
                    s.we = num(a[n++]);
                    s.neghs = num(a[n++]);
                    s.liqw = num(a[n++]);
                    s.tindex = num(a[n++]);
                    s.accmax = num(a[n++]);
                    s.sb = num(a[n++]);
                    s.sbaesc = num(a[n++]);
                    s.sbws = num(a[n++]);
                    s.storge = num(a[n++]);
                    s.aeadj = num(a[n++]);
                    s.sndpt = num(a[n++]);
                    s.sntmp = num(a[n++]);
                    s.tprev = num(a[n++]);
                    s.aesc = num(a[n++]);
                    s.twe = s.we + s.liqw + s.storge;
                }
            }
            boolean told = n < a.length;
            for (SnowBand q : b) q.fallen = told ? num(a[n++]) : -1f;
            winter = told ? (int) num(a[n]) : 0;
            hour = saved.hour;
            k0 = k;
            bands = b;
            view = picture();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static float num(int bits) {
        float v = Float.intBitsToFloat(bits);
        if (!(Math.abs(v) < 1e6f)) throw new IllegalArgumentException("not a snow state");
        return v;
    }
}
