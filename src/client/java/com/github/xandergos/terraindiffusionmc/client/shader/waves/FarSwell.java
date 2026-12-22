package com.github.xandergos.terraindiffusionmc.client.shader.waves;

/**
 * Swell from storms far from the player, which the local wind sea's memory ({@link SeaStateMemory}) knows nothing of.
 * Pure Java, real units.
 *
 * <ul>
 *   <li><b>Storms of the region.</b> The weather's far page has the simulated winds within some 300 km. Along each of 16
 *       directions the sea is followed upwind from the player over open water, and the energy the winds put into waves
 *       that travel this way adds up (the fetch law's {@code dE/dF = 2.56e-6 U^2 / g}, spread as cos^2 round the
 *       wind); land ends the way. What the wind at the player alone would do over the same water is the local wind sea
 *       (whose fetch reaches as far) and is taken off: only stronger or other winds elsewhere make a swell here.</li>
 *   <li><b>Storms beyond it.</b> An ocean always has some: one is born every {@link #EVERY} days of the weather's time,
 *       1500 to 6000 km away in some direction, Hs 7 to 12 m. Its waves arrive sorted by period: at a time t after it
 *       the period is {@code T = 4 pi R / (g t)} (Barber and Ursell 1948), so a swell begins long and low, peaks and
 *       shortens over days; its height falls with the spreading (Snodgrass et al. 1966). They depend on the world's
 *       time only: all players see the same.</li>
 * </ul>
 * Only what comes over open water arrives: a sea with land on all sides within the region has no ocean swell.
 */
public final class FarSwell {
    /** Days of the weather's time between distant storms. */
    static final double EVERY = 2.2;
    private static final double G = SeaSpectrum.G, DAY = 86400;
    private static final int DIRS = 16;

    /** Waves of height hs (m), period tp (s), going towards dir (rad, x east, z south). */
    public record Swell(double hs, double tp, double dir) {
        public static final Swell NONE = new Swell(0, 0, 0);
    }

    private FarSwell() {
    }

    /** What of a direction is open: {@code open[d]} 0..1 for waves going towards {@code 2 pi d / 16}. */
    public static final class Region {
        final double[] open = new double[DIRS], energy = new double[DIRS], period = new double[DIRS];
    }

    /**
     * Follows the sea upwave in all directions over the far page.
     *
     * @param ox, oz, cell the page's corner and cell (blocks); u, v its winds (m/s); zg its ground (m over the sea)
     */
    public static Region region(double x, double z, double ox, double oz, double cell, int nx, int nz, float[] u, float[] v, float[] zg, double mpb) {
        Region r = new Region();
        double step = 0.8 * cell;
        double[] here = wind(x, z, ox, oz, cell, nx, nz, u, v, zg);
        double hereSpeed = Math.hypot(here[0], here[1]), hereFull = SeaSpectrum.hsFull(hereSpeed);
        for (int d = 0; d < DIRS; d++) {
            double t = 2 * Math.PI * d / DIRS, cx = Math.cos(t), cz = Math.sin(t), e = 0, eu = 0, local = 0;
            double open = 1, alongHere = Math.max(0, here[0] * cx + here[1] * cz);
            for (int k = 1; k < 400 && open > 0.02; k++) {
                double px = (x - cx * step * k - ox) / cell - 0.5, pz = (z - cz * step * k - oz) / cell - 0.5;
                int i = (int) Math.round(px), j = (int) Math.round(pz);
                if (i < 0 || j < 0 || i >= nx || j >= nz) break;
                int c = j * nx + i;
                if (zg != null && zg[c] > 1f) {
                    // the first cells are the shore the player stands on; a small island lets a part by
                    if (k > 2) open *= 0.35;
                    continue;
                }
                double each = 2.56e-6 / G * step * mpb * open * (2.0 / Math.PI) * (2 * Math.PI / DIRS);
                local += each * alongHere * alongHere;
                double speed = Math.hypot(u[c], v[c]);
                if (!(speed > 3)) continue;
                double along = (u[c] * cx + v[c] * cz) / speed;
                if (along <= 0) continue;
                double de = each * speed * speed * along * along;
                e += de;
                eu += de * speed;
            }
            r.open[d] = open;
            r.energy[d] = e;
            if (e > 0) {
                double um = eu / e, full = SeaSpectrum.hsFull(um);
                r.energy[d] = Math.max(0, Math.min(e, 0.4 * full * full) - Math.min(local, 0.4 * hereFull * hereFull));
                if (r.energy[d] < 1e-4) {
                    r.energy[d] = 0;
                    continue;
                }
                // the period of a sea of this energy under that wind (T ~ Hs^0.62 along the fetch law)
                double hs = Math.min(0.98 * full, Math.sqrt(4 * r.energy[d]));
                double chi = Math.pow(G * hs / (um * um) / 0.0016, 2);
                r.period[d] = Math.min(8.134, 0.2857 * Math.cbrt(chi)) * um / G;
            }
        }
        return r;
    }

    /** The wind over the sea next to the player: that of the nearest sea cell within some 20 km, else of his own cell. */
    private static double[] wind(double x, double z, double ox, double oz, double cell, int nx, int nz, float[] u, float[] v, float[] zg) {
        int i0 = (int) Math.floor((x - ox) / cell), j0 = (int) Math.floor((z - oz) / cell), best = -1;
        double near = Double.MAX_VALUE;
        for (int b = -4; b <= 4; b++) {
            for (int a = -4; a <= 4; a++) {
                int i = i0 + a, j = j0 + b, c = j * nx + i;
                if (i < 0 || j < 0 || i >= nx || j >= nz || !Float.isFinite(u[c]) || !Float.isFinite(v[c])) continue;
                double d = a * a + b * b + (zg != null && zg[c] > 1f ? 1000 : 0);
                if (d < near) {
                    near = d;
                    best = c;
                }
            }
        }
        return best < 0 ? new double[2] : new double[]{u[best], v[best]};
    }

    /** The storms beyond the region at the weather's time tau (s): the swell of each that is arriving. */
    static Swell[] ocean(double tau) {
        java.util.List<Swell> out = new java.util.ArrayList<>();
        long now = (long) Math.floor(tau / (EVERY * DAY));
        for (long n = now - 9; n <= now; n++) {
            double born = (n + 0.8 * hash(n, 1)) * EVERY * DAY, age = tau - born;
            if (age <= 0) continue;
            double distance = 1.5e6 + 4.5e6 * hash(n, 2), hs = 7 + 5 * hash(n, 3), tp = 11 + 4.5 * hash(n, 3) + hash(n, 4) - 0.5;
            double f = G * age / (4 * Math.PI * distance), fp = 1 / tp;
            if (f < 0.6 * fp || f > 2.2 * fp) continue;
            double m0 = hs * hs / 16, s = m0 * 5 * Math.pow(fp, 4) * Math.pow(f, -5) * Math.exp(-1.25 * Math.pow(fp / f, 4));
            double width = 0.8e6;
            double band = f * (width / distance + 0.12);   // the storm is wide and lasts: a band of periods at a time
            double here = s * band * (2 / Math.PI) * Math.min(1, width / distance) * 0.8;
            double h = 4 * Math.sqrt(here);
            // it comes on and dies off
            h *= Math.min(1, (f / fp - 0.6) / 0.15);
            if (h > 0.1) out.add(new Swell(h, 1 / f, 2 * Math.PI * hash(n, 5)));
        }
        return out.toArray(new Swell[0]);
    }

    private static double hash(long n, int salt) {
        long h = n * 0x9E3779B97F4A7C15L ^ salt * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 32;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 32;
        return (h >>> 11) / (double) (1L << 53);
    }

    /**
     * The swell at the player: the region's and the ocean's, their energies added; period and direction are those of the
     * strongest.
     */
    public static Swell at(double tau, Region r) {
        double total = 0, best = 0;
        Swell top = Swell.NONE;
        for (int d = 0; d < DIRS; d++) {
            double t = 2 * Math.PI * d / DIRS, en = r.energy[d];
            if (en <= 0) continue;
            total += en;
            if (en > best) {
                best = en;
                top = new Swell(0, r.period[d], t);
            }
        }
        // (the region's directions together make one swell about its strongest)
        double region = total;
        best = region;
        for (Swell s : ocean(tau)) {
            double q = s.dir() / (2 * Math.PI) * DIRS;
            // it bends round land a little: the most open of the directions beside its own
            int d = (int) Math.floor(q);
            double open = 0;
            for (int k = -1; k <= 2; k++) open = Math.max(open, r.open[Math.floorMod(d + k, DIRS)] * Math.pow(Math.cos((q - d - k) * 2 * Math.PI / DIRS), 2));
            double en = s.hs() * s.hs() * open;
            if (en <= 0) continue;
            total += en;
            if (en > best) {
                best = en;
                top = s;
            }
        }
        double hs = Math.sqrt(total);
        return hs < 0.05 ? Swell.NONE : new Swell(hs, Math.max(2, top.tp()), Math.atan2(Math.sin(top.dir()), Math.cos(top.dir())));
    }
}
