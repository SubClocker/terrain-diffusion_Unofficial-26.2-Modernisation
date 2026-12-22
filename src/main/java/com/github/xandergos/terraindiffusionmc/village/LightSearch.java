package com.github.xandergos.terraindiffusionmc.village;

/**
 * Where exactly a light of {@link CoastLights} stands: on the finished ground of one coarse cell (7.68 km), at 30 m a
 * pixel. A keeper wants to be seen from far over a wide angle, firm ground back from the edge and out of the surf, and a
 * level spot for the house. A light need not stand high: above a hundred metres fog and low cloud hide it, so it stands
 * as a low tower on a cliff and as a tall one on flat sand.
 */
final class LightSearch {
    private static final int CELL = 256, RIM = 24, RAYS = 32;
    /** Pixels (2.9 km) a ray is followed on the finished ground; the coarse coast says what lies beyond. */
    private static final int FAR = 96;
    /** Blocks from the ground to the light when nothing else says how high it is: what a ray sees over. */
    private static final int EYE = 12;
    /** Height (blocks) of a light above the sea, and the lowest and the tallest tower. */
    private static final int ABOVE = 26, LOW = 10, TALL = 30;
    /** Least view: this share of the whole round over open sea. */
    private static final double VIEW = 0.3;

    private final int s, i0, j0, n;
    private final float[] z, slope, sea;
    private final byte[] wet;
    private final double up;   // blocks for a metre
    private final double[] sin = new double[RAYS], cos = new double[RAYS];

    private LightSearch(int ci, int cj) {
        s = SettlementIndex.scale();
        n = CELL + 2 * RIM;
        i0 = ci * CELL - RIM;
        j0 = cj * CELL - RIM;
        up = s / 30.0;
        SiteSearch.Land l = SiteSearch.land(i0, j0, n, new int[]{ci, cj, ci + 1, cj + 1});
        z = l.elev();
        wet = new byte[n * n];
        for (int k = 0; k < wet.length; k++) wet[k] = (byte) (l.water() != null && l.water()[k] != 0 ? 2 : z[k] <= 0f ? 1 : 0);
        slope = SiteSearch.slope(z, wet, n, 0);
        sea = SiteSearch.distance(wet, n, 1);
        for (int a = 0; a < RAYS; a++) {
            sin[a] = Math.sin(2 * Math.PI * a / RAYS);
            cos[a] = Math.cos(2 * Math.PI * a / RAYS);
        }
    }

    /**
     * The best place, or null when there is none.
     *
     * @param port where the port stands, for a harbour light; else null
     * @param rays the directions in which the sea lies open further out (see {@link CoastLights.Head})
     */
    static CoastLights.Site best(CoastLights.Light l, SettlementIndex.Placed port, int rays) {
        int cb = SettlementIndex.coarseBlocks(), x = port == null ? l.x() : port.s().x(), y = port == null ? l.z() : port.s().z();
        LightSearch q = new LightSearch(Math.floorDiv(y, cb), Math.floorDiv(x, cb));
        return port != null ? q.harbour(l, port.s()) : q.headland(l, rays);
    }

    private double x(int k) {
        return (j0 + k % n + 0.5) * s;
    }

    private double y(int k) {
        return (i0 + k / n + 0.5) * s;
    }

    private boolean inside(int k) {   // (the rim is known only as far as its height)
        int i = k / n, j = k % n;
        return i >= RIM && j >= RIM && i < n - RIM && j < n - RIM;
    }

    /** Share of the round from which a light on pixel k is seen over the sea. */
    private double view(int k, int rays, int far) {
        final double eye = z[k] + EYE / up, step = 1.5;
        double all = 0;
        for (int a = 0; a < RAYS; a++) {
            int water = 0, seen = 0;
            boolean blocked = false, out = false;
            for (double r = 2; r <= far; r += step) {
                int i = (int) Math.floor(k / n + 0.5 + r * sin[a]), j = (int) Math.floor(k % n + 0.5 + r * cos[a]);
                if (i < 0 || j < 0 || i >= n || j >= n) {
                    out = true;
                    break;
                }
                int o = i * n + j;
                if (wet[o] == 0 && z[o] > eye) {
                    blocked = true;
                    break;
                }
                if (r < 6) continue;   // (the ground it stands on)
                seen++;
                if (wet[o] == 1) water++;
            }
            double v = blocked ? 0 : seen == 0 ? 1 : water / (double) seen;
            if (!blocked && rays != -1 && far == FAR) {   // (what lies beyond is known for the middle of the square only)
                double w = 0.3 + 0.7 * (1 - (out ? seen * step / far : 1));
                v = v * (1 - w) + w * ((rays >>> a & 1) != 0 ? 1 : 0) * Math.min(1, 2 * v);
            }
            all += v / RAYS;
        }
        return all;
    }

    private CoastLights.Site headland(CoastLights.Light l, int rays) {
        CoastLights.Site rock = l.kind() == CoastLights.Kind.HEADLAND && l.wealth() > 0.5 && SettlementIndex.unit(SettlementIndex.mix(l.seed(), 5, 6)) < 0.4 ? rock(l, rays) : null;
        if (rock != null) return rock;
        final int may = CoastLights.reach();
        double most = 0;
        int best = -1, house = -1;
        for (int k = 0; k < z.length; k++) {
            if (wet[k] != 0 || !inside(k) || Math.abs(x(k) - l.x()) > may || Math.abs(y(k) - l.z()) > may) continue;
            double high = z[k] * up, d = (sea[k] - 0.5) * s;
            if (d > 90 || slope[k] > 0.5f) continue;
            // back from the edge, the more the higher it is; on low ground out of the surf
            double want = Math.max(18 - 3 * high, Math.min(26, 8 + 0.4 * high));
            double q = 1 - 0.8 * SiteClimate.smooth((float) Math.abs(d - want), (float) (0.4 * want), (float) (2 * want + s));
            q *= SiteClimate.smooth((float) high, 0.4f, 2.5f) * (1 + 0.25 * SiteClimate.smooth(z[k], 10f, 45f)) * (1 - 0.7 * SiteClimate.smooth(z[k], 40f, 150f));
            q *= 1 - 0.5 * SiteClimate.smooth(slope[k], 0.15f, 0.5f);
            q *= 0.95 + 0.05 * SettlementIndex.unit(SettlementIndex.mix(l.seed(), k, 7));
            if (q <= most) continue;
            double v = view(k, rays, FAR);
            if (v < VIEW) continue;
            q *= v * v;
            if (q <= most) continue;
            int h = house(k);
            if (h < 0) q *= 0.4;
            if (q <= most) continue;
            most = q;
            best = k;
            house = h;
        }
        if (best < 0) return null;
        return site(l, l.kind(), best, house, l.kind() == CoastLights.Kind.BEACON ? 5 : tower(best, ABOVE + 10 * l.wealth(), LOW, TALL), 200, path(l, best));
    }

    private int tower(int k, double above, int low, int tall) {
        return (int) Math.round(Math.max(low, Math.min(tall, above - z[k] * up)));
    }

    /** The most level spot near a tower of ten blocks, its middle 10 to 24 blocks away and not nearer to the sea than the tower; -1: none. */
    private int house(int k) {
        int r = (int) Math.ceil(24.0 / s), best = -1;
        double most = 0;
        for (int a = -r; a <= r; a++)
            for (int b = -r; b <= r; b++) {
                int i = k / n + a, j = k % n + b, o = i * n + j;
                double d = Math.hypot(a, b) * s;
                if (i < 1 || j < 1 || i >= n - 1 || j >= n - 1 || d < 10 || d > 24 || wet[o] != 0 || z[o] * up < 1.5) continue;
                double q = (1 - SiteClimate.smooth(slope[o], 0.05f, 0.35f)) * (1 - 0.6 * SiteClimate.smooth((float) Math.abs((z[o] - z[k]) * up), 1.5f, 8f))
                        * (0.6 + 0.4 * SiteClimate.smooth((sea[o] - sea[k]) * s, 0f, 12f));
                if (q > most) {
                    most = q;
                    best = o;
                }
            }
        return most < 0.15 ? -1 : best;
    }

    /** An islet before the coast, open all round, too small for a village; null when there is none. */
    private CoastLights.Site rock(CoastLights.Light l, int rays) {
        final int may = CoastLights.reach(), few = Math.max(1, 260 / (s * s)), many = 6000 / (s * s);
        boolean[] seen = new boolean[n * n];
        int[] queue = new int[n * n];
        int best = -1;
        double most = 0;
        for (int k0 = 0; k0 < z.length; k0++) {
            if (seen[k0] || wet[k0] == 1) continue;
            int top = 0, high = k0;
            boolean edge = false;
            queue[top++] = k0;
            seen[k0] = true;
            for (int q = 0; q < top; q++) {
                int k = queue[q], i = k / n, j = k % n;
                if (z[k] > z[high]) high = k;
                if (i == 0 || j == 0 || i == n - 1 || j == n - 1) {
                    edge = true;
                    continue;
                }
                for (int a = -1; a <= 1; a++)
                    for (int b = -1; b <= 1; b++) {
                        int o = k + a * n + b;
                        if (!seen[o] && wet[o] != 1) {
                            seen[o] = true;
                            queue[top++] = o;
                        }
                    }
            }
            if (edge || top < few || top > many || !inside(high) || wet[high] != 0 || z[high] * up < 1 || Math.abs(x(high) - l.x()) > may || Math.abs(y(high) - l.z()) > may) continue;
            double v = view(high, rays, FAR);
            if (v < 0.6 || v <= most) continue;
            most = v;
            best = high;
        }
        return best < 0 ? null : site(l, CoastLights.Kind.ROCK, best, -1, tower(best, ABOVE + 10 * l.wealth(), 16, 28), 60, false);
    }

    /** On the shore of a port, where the boats come in: open to the sea, not far from the quay and clear of the houses. */
    private CoastLights.Site harbour(CoastLights.Light l, SettlementIndex.Settlement p) {
        final double far = p.radius() - CoastLights.WITHIN, core = p.coreRadius();
        double most = 0;
        int best = -1;
        for (int k = 0; k < z.length; k++) {
            if (wet[k] != 0 || (sea[k] - 0.5) * s > 20) continue;
            double d = Math.hypot(x(k) - p.x(), y(k) - p.z());
            if (d > far || slope[k] > 0.6f || z[k] * up > 12) continue;
            double q = SiteClimate.smooth((float) d, (float) (0.5 * core), (float) (1.1 * core)) * (1 - 0.6 * Math.min(1, Math.hypot(x(k) - p.waterX(), y(k) - p.waterZ()) / (1.5 * far)))
                    * (0.4 + 0.6 * SiteClimate.smooth((float) (z[k] * up), 0f, 1.2f));
            if (q <= most) continue;
            double v = view(k, -1, 48);
            q *= Math.min(1, 0.1 + 1.5 * v);
            if (v < 0.12 || q <= most) continue;
            most = q;
            best = k;
        }
        return best < 0 ? null : site(l, CoastLights.Kind.HARBOUR, best, -1, (int) Math.round(8 + 6 * l.wealth()), 0, true);
    }

    private boolean path(CoastLights.Light l, int k) {
        double dx = l.port().x() - x(k), dz = l.port().s().z() - y(k), d = Math.hypot(dx, dz);
        int cb = SettlementIndex.coarseBlocks(), dry = 0;
        if (d > 2 * cb) return false;   // (15 km: whoever lives further away comes by boat)
        for (int a = 0; a < 16; a++) {
            float[] c = SiteClimate.at(x(k) + dx * a / 15, y(k) + dz * a / 15, cb);
            if (c == null || c[0] > 0f) dry++;
        }
        return dry >= 13;
    }

    /** With a landing on the low shore in the lee, at most {@code far} blocks away. */
    private CoastLights.Site site(CoastLights.Light l, CoastLights.Kind kind, int k, int house, int height, int far, boolean path) {
        int land = -1, r = far / s;
        double most = 0.3;
        for (int a = -r; a <= r; a++)
            for (int b = -r; b <= r; b++) {
                int i = k / n + a, j = k % n + b, o = i * n + j;
                double d = Math.hypot(a, b) * s;
                if (i < 1 || j < 1 || i >= n - 1 || j >= n - 1 || d > far || kind != CoastLights.Kind.ROCK && d < 16 || wet[o] != 0 || sea[o] > 1.5f || z[o] * up > 3 || slope[o] > 0.5f || Math.abs(z[k] - z[o]) * up > 0.6 * d + 1) continue;
                double q = (1 - view(o, -1, 20)) * (1 - 0.4 * d / far);   // (waves need more way over the water than that to grow)
                if (q > most) {
                    most = q;
                    land = o;
                }
            }
        int h = house < 0 ? k : house, e = land < 0 ? k : land;
        return new CoastLights.Site(l, kind, (int) Math.floor(x(k)), (int) Math.floor(y(k)), height, (int) Math.floor(x(h)), (int) Math.floor(y(h)),
                (int) Math.floor(x(e)), (int) Math.floor(y(e)), land >= 0, path);
    }
}
