package com.github.xandergos.terraindiffusionmc.weather;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightning from the thunder field, deterministic and stateless (pure, no game classes).
 *
 * <p>The field is read on a lattice fixed to world coordinates: 1 km cells within {@link #INNER_M} of the listener, 4 km
 * cells out to {@link #RANGE_M} (an outer cell is used whole when its centre lies beyond {@link #INNER_M}, else as its
 * sixteen inner cells: no gaps, no overlap). Time runs in windows of {@link #WINDOW_TICKS} ticks (0.5 s). The flashes of a
 * cell in a window come from a hash of the world seed, the cell and the window alone: every player sees the same flash
 * at the same moment, a re-run sees it again, and nothing is stored or synchronised.
 *
 * <p>Rate: {@link #RATE} flashes per km² per minute at thunder 1, times thunder² above {@link #MIN_THUNDER} (a 300 km²
 * storm: about 6 a minute). Mix: 70 % intra-cloud, 25 % cloud-to-ground, 5 % long cloud-to-cloud discharges (where the
 * thunder is above 0.6; elsewhere intra-cloud). A flash lies anywhere in its cell.
 */
public final class LightningField {
    private LightningField() {}

    public static final int WINDOW_TICKS = 10;
    public static final double INNER_M = 40_000.0, RANGE_M = 150_000.0;
    public static final double INNER_CELL_M = 1_000.0, OUTER_CELL_M = 4_000.0;
    public static final float RATE = 0.02f, MIN_THUNDER = 0.25f;
    /** At most this many flashes per player per window (48 a second), the nearest. */
    public static final int CAP_PER_WINDOW = 24;

    /** The thunder field and the cloud there. */
    public interface ThunderSource {
        /**
         * Fills {@code out}: [0] thunder 0..1, [1] cloud base, [2] cloud top, [3] ground (m above sea level),
         * [4] direction of the upper wind (radians from +x towards +z).
         */
        void sample(double xM, double zM, float[] out);
    }

    /** The active cells (thunder above {@link #MIN_THUNDER}) around a centre. */
    public static final class Lattice {
        public final double centreX, centreZ;
        int n;
        int[] ring = new int[64], ci = new int[64], cj = new int[64];
        float[] thunder = new float[64], base = new float[64], top = new float[64], ground = new float[64], wind = new float[64];

        Lattice(double cx, double cz) {
            centreX = cx;
            centreZ = cz;
        }

        public int size() {
            return n;
        }

        void add(int r, int i, int j, float[] s) {
            if (n == ring.length) {
                int m = n * 2;
                ring = java.util.Arrays.copyOf(ring, m);
                ci = java.util.Arrays.copyOf(ci, m);
                cj = java.util.Arrays.copyOf(cj, m);
                thunder = java.util.Arrays.copyOf(thunder, m);
                base = java.util.Arrays.copyOf(base, m);
                top = java.util.Arrays.copyOf(top, m);
                ground = java.util.Arrays.copyOf(ground, m);
                wind = java.util.Arrays.copyOf(wind, m);
            }
            ring[n] = r;
            ci[n] = i;
            cj[n] = j;
            thunder[n] = s[0];
            base[n] = s[1];
            top[n] = Math.max(s[2], s[1] + 500f);
            ground[n] = Math.min(s[3], s[1]);
            wind[n] = s[4];
            n++;
        }
    }

    /** Reads the field around (cx, cz) metres: every lattice cell within {@link #RANGE_M}, keeping the active ones. */
    public static Lattice build(ThunderSource src, double cx, double cz) {
        Lattice lat = new Lattice(cx, cz);
        float[] s = new float[5];
        int o0 = (int) Math.floor((cx - RANGE_M) / OUTER_CELL_M), o1 = (int) Math.floor((cx + RANGE_M) / OUTER_CELL_M);
        int p0 = (int) Math.floor((cz - RANGE_M) / OUTER_CELL_M), p1 = (int) Math.floor((cz + RANGE_M) / OUTER_CELL_M);
        int per = (int) Math.round(OUTER_CELL_M / INNER_CELL_M);
        for (int j = p0; j <= p1; j++) {
            for (int i = o0; i <= o1; i++) {
                double x = (i + 0.5) * OUTER_CELL_M, z = (j + 0.5) * OUTER_CELL_M;
                double d = Math.hypot(x - cx, z - cz);
                if (d > RANGE_M + OUTER_CELL_M) continue;
                if (d > INNER_M) {
                    src.sample(x, z, s);
                    if (s[0] > MIN_THUNDER) lat.add(1, i, j, s);
                    continue;
                }
                for (int b = 0; b < per; b++) {
                    for (int a = 0; a < per; a++) {
                        int ii = i * per + a, jj = j * per + b;
                        src.sample((ii + 0.5) * INNER_CELL_M, (jj + 0.5) * INNER_CELL_M, s);
                        if (s[0] > MIN_THUNDER) lat.add(0, ii, jj, s);
                    }
                }
            }
        }
        return lat;
    }

    /** Expected flashes in one cell in one window. */
    public static double lambda(float thunder, double cellM, double rateScale) {
        if (thunder <= MIN_THUNDER) return 0.0;
        double km2 = cellM * cellM / 1e6;
        return RATE * rateScale * thunder * thunder * km2 * (WINDOW_TICKS / 20.0 / 60.0);
    }

    /**
     * The flashes beginning in window {@code w} (game ticks [w·10, w·10 + 10)) within {@code rangeM} of the listener,
     * the nearest {@code cap} of them, nearest first. {@code startMs} counts from the window's first tick.
     */
    public static List<LightningEvent> events(long seed, Lattice lat, long w, double lx, double lz, double rangeM,
                                              int cap, double rateScale) {
        List<LightningEvent> out = new ArrayList<>();
        List<Double> dist = new ArrayList<>();
        double r2 = rangeM * rangeM;
        for (int c = 0; c < lat.n; c++) {
            double cell = lat.ring[c] == 0 ? INNER_CELL_M : OUTER_CELL_M;
            double lam = lambda(lat.thunder[c], cell, rateScale);
            if (lam <= 0.0) continue;
            long h = mix(mix(mix(mix(seed, lat.ring[c]), lat.ci[c]), lat.cj[c]), w);
            h = next(h);
            int k = poisson(unit(h), lam);
            for (int e = 0; e < k; e++) {
                long s = mix(h, e + 1);
                s = next(s);
                double x = (lat.ci[c] + unit(s)) * cell;
                s = next(s);
                double z = (lat.cj[c] + unit(s)) * cell;
                double dx = x - lx, dz = z - lz, d2 = dx * dx + dz * dz;
                if (d2 > r2) continue;
                s = next(s);
                float u = unit(s);
                int type = u < 0.70f ? LightningEvent.INTRA_CLOUD : (u < 0.95f ? LightningEvent.CLOUD_TO_GROUND
                        : (lat.thunder[c] > 0.6f ? LightningEvent.CLOUD_TO_CLOUD : LightningEvent.INTRA_CLOUD));
                float base = lat.base[c], top = lat.top[c], span = Math.max(1f, top - base);
                s = next(s);
                float v = unit(s);
                float frac = switch (type) {
                    case LightningEvent.CLOUD_TO_GROUND ->   // the channel's top at 0.4 to 0.6 of the top's height
                            clamp01(((0.4f + 0.2f * v) * top - base) / span);
                    case LightningEvent.CLOUD_TO_CLOUD -> 0.7f + 0.2f * v;
                    default -> 0.3f + 0.4f * v;
                };
                float length = 0f, heading = 0f;
                s = next(s);
                float hv = unit(s);
                if (type == LightningEvent.CLOUD_TO_CLOUD) {
                    s = next(s);
                    length = 10_000f + 40_000f * unit(s);
                    heading = lat.wind[c] + (hv * 2f - 1f) * (float) Math.toRadians(40.0);
                }
                // brightness: log-normal, median 1
                s = next(s);
                float u1 = Math.max(unit(s), 1e-6f);
                s = next(s);
                float u2 = unit(s);
                double gauss = Math.sqrt(-2.0 * Math.log(u1)) * Math.cos(2.0 * Math.PI * u2);
                float peak = (float) Math.max(0.3, Math.min(3.0, Math.exp(0.5 * gauss)));
                s = next(s);
                int startMs = (int) (unit(s) * (WINDOW_TICKS * 50 - 1));
                int id = (int) (s ^ (s >>> 32));
                LightningEvent ev = new LightningEvent(id, type, false, (float) x, (float) z, base, top, frac,
                        lat.ground[c], length, heading, peak, startMs);
                insert(out, dist, ev, Math.sqrt(d2), cap);
            }
        }
        return out;
    }

    private static void insert(List<LightningEvent> out, List<Double> dist, LightningEvent ev, double d, int cap) {
        int at = out.size();
        while (at > 0 && dist.get(at - 1) > d) at--;
        if (at >= cap) return;
        out.add(at, ev);
        dist.add(at, d);
        if (out.size() > cap) {
            out.remove(out.size() - 1);
            dist.remove(dist.size() - 1);
        }
    }

    /** Poisson count for a uniform u (inversion; λ is small). */
    static int poisson(float u, double lam) {
        double p = Math.exp(-lam), f = p;
        int k = 0;
        while (u > f && k < 50) {
            k++;
            p *= lam / k;
            f += p;
        }
        return k;
    }

    // --- hashing (splitmix64) ------------------------------------------------------------------

    static long next(long z) {
        z += 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static long mix(long h, long v) {
        return next(h ^ (v * 0xD6E8FEB86659FD93L + 0x632BE59BD9B4E019L));
    }

    /** 0 (inclusive) .. 1 (exclusive) from the top 24 bits. */
    static float unit(long h) {
        return (h >>> 40) * (1f / (1 << 24));
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : Math.min(1f, v);
    }
}
