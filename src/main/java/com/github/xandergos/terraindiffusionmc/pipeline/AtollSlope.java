package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * The outer side of an atoll, from the reef's edge down to the volcano's flank: a front down to a terrace some 15 m deep, and a slope whose steepness changes
 * round the ring, with ledges, gullies and the scars of slides.
 *
 * <p>Measured at Bikini, on 24 profiles down to 366 m (Emery, Tracey and Ladd 1954): 37.5 degrees on average, 40.2 in the lee and 34.8 to windward, 44.0 off the points of the
 * ring, 53 at most; the steepest 91 m of each 49.2 on average; a terrace 13.7 m deep at its edge, up to 365 m wide in the bends inwards of the windward side and mostly missing off the
 * points and in the lee; a front of 15 degrees above it; slides in the lee that took 8 to 60 m of the reef on a width of 8 to 150 m, with cliffs of more than 30 m. Gullies 170 to 600 m
 * wide and 3 to 30 m deep, below the parts of a rim that let sand through: Xuande Atoll, another paper (Frontiers in Marine Science 2025, 1563511).
 *
 * <p>Ours: how much the steepness spreads (worked out from the mean and the steepest of the 24; 23 profiles redrawn later from the paper's figure 28 spread by 8.8 degrees), over what length it changes, how many gullies and scars there are and where, the ledges and
 * everything deeper than 366 m. Bikini is one atoll; Rongelap's 22 profiles in the same paper have 35.7 degrees on average, a little less than any of 20 atolls made here (36.1 to 38.3).
 * Deeper down, where the slope meets the drowned volcano, the two together were held against the paper's table 26 afterwards: 25, 17, 14 and 14 degrees for each 457 m down to 2,286 m,
 * six real atolls 25, 20, 15 and 14.
 *
 * <p>All in metres; {@code out} is the distance outside the reef's edge. Nothing here changes the edge itself or anything inside it.
 */
final class AtollSlope {
    /** Depth of the terrace's outer edge, and how much deeper that is than its inner end where the terrace is wide. */
    static final double TERRACE = 14.6, FALLS = 3.6;
    /** The profiles were measured down to here. */
    private static final double MEASURED = 366;
    private static final double LEE = 40.2 - 34.8, MEAN = 37.5, POINTS = 6.5, SPREAD = 8.0, WIDEST = 365;
    /** How much steeper than its mean a slope begins, and flatter it ends, as a share of its steepness; and the steepness from {@link #MEASURED} to {@link #DEEP} m (30 degrees), below that 45 degrees. */
    private static final double BEND = 0.45, TALUS = 0.577, DEEP = 2000;
    private static final int GRID = 100;

    private final long seed;
    private final double length, half, cell, gentlest, widest;
    private final float[] steep = new float[GRID * GRID], flat = new float[GRID * GRID];
    /** How far outwards a place on the ring stays the nearest one: what follows the ring's line has to end before that. */
    private final double[] clear;
    /** Along the ring: middle, half the width, depth. And: middle, half the width, how far back. */
    private final double[][] gullies;
    final double[][] scars;

    /** @param exposed 0 in the lee to 1 to windward, one for each point of the ring, @param clear see there */
    AtollSlope(double[] px, double[] pz, double[] exposed, double[] clear, double length, double radius, double ring, double[] passes, long seed) {
        this.seed = seed;
        this.length = length;
        this.clear = clear;
        int n = px.length;
        // ---- how much the ring bends outwards over a tenth of its length: 0 as a circle, over 0 a point, under 0 a bend inwards
        double[] point = new double[n];
        int w = Math.max(1, n / 20);
        double mean = 0;
        for (int i = 0; i < n; i++) {
            int a = (i + n - w) % n, b = (i + w) % n;
            double x1 = px[i] - px[a], z1 = pz[i] - pz[a], x2 = px[b] - px[i], z2 = pz[b] - pz[i];
            point[i] = Math.atan2(x1 * z2 - z1 * x2, x1 * x2 + z1 * z2) * 10 / Math.PI - 1;
            mean += clamp((point[i] - 0.3) / 0.9) / n;
        }
        // (the paper's two means are those of the half of the profiles that lies more open and of the half that lies less)
        double[] order = exposed.clone();
        java.util.Arrays.sort(order);
        double low = 0, high = 0;
        for (int i = 0; i < n / 2; i++) {
            low += order[i] / (n / 2);
            high += order[n - 1 - i] / (n / 2);
        }
        // ---- a slow change round the ring: waves from half its length down to 3 km
        int last = (int) Math.max(4, Math.min(40, length / 3000));
        double[] t = new double[n], wide = new double[n];
        double least = 1e9, most = 0;
        for (int i = 0; i < n; i++) {
            double z = 0;
            for (int k = 2; k <= last; k++) z += Math.cos(2 * Math.PI * (k * (double) i / n + draw(k)));
            z *= Math.sqrt(2.0 / (last - 1));
            double angle = MEAN + LEE * ((low + high) / 2 - exposed[i]) / Math.max(0.1, high - low) + POINTS * (clamp((point[i] - 0.3) / 0.9) - mean) + SPREAD * z;
            t[i] = Math.tan(Math.toRadians(MEAN + 19 * Math.tanh((angle - MEAN) / 19)));
            wide[i] = Math.min(WIDEST, 0.08 * ring) * clamp((exposed[i] - 0.4) / 0.3) * clamp((0.3 - point[i]) / 1.1);
            least = Math.min(least, t[i]);
            most = Math.max(most, wide[i]);
        }
        // a terrace runs out along the reef no faster than this: its side would be a wall
        for (int i = 0; i < 2 * n; i++) wide[(i + 1) % n] = Math.min(wide[(i + 1) % n], wide[i % n] + 0.5 * length / n);
        for (int i = 2 * n; i > 0; i--) wide[(i - 1) % n] = Math.min(wide[(i - 1) % n], wide[i % n] + 0.5 * length / n);
        this.gentlest = least;
        this.widest = most;
        // ---- the same as a function of the place: far out two parts of the ring can be equally near
        this.half = radius + 3000;
        this.cell = 2 * half / (GRID - 1);
        int stride = Math.max(1, n / 200);
        for (int r = 0; r < GRID; r++)
            for (int c = 0; c < GRID; c++) {
                double x = c * cell - half, z = r * cell - half, sum = 0, a = 0, b = 0;
                for (int i = 0; i < n; i += stride) {
                    double d = (px[i] - x) * (px[i] - x) + (pz[i] - z) * (pz[i] - z) + 30_000, g = 1e15 / (d * d * d);
                    sum += g;
                    a += g * t[i];
                    b += g * wide[i];
                }
                steep[r * GRID + c] = (float) (a / sum);
                flat[r * GRID + c] = (float) (b / sum);
            }
        // ---- gullies: one below each pass, others mostly in the lee
        java.util.List<double[]> all = new java.util.ArrayList<>();
        for (double p : passes) all.add(new double[]{p, 300, 30});
        int cells = (int) (length / 900);
        for (int k = 0; k < cells; k++) {
            double s = (k + draw(3000 + 4 * k)) * length / cells, open = exposed[(int) (s / length * n) % n];
            if (draw(3001 + 4 * k) > 0.15 + 0.55 * (1 - open)) continue;
            double size = draw(3002 + 4 * k);
            all.add(new double[]{s, 85 * Math.exp(size * Math.log(600 / 170.0)), 3 * Math.exp(Math.log(10) * (size + draw(3003 + 4 * k)) / 2)});
        }
        this.gullies = all.toArray(new double[0][]);
        all.clear();
        cells = (int) (length / 400);
        for (int k = 0; k < cells; k++) {
            double s = (k + draw(9000 + 4 * k)) * length / cells, open = exposed[(int) (s / length * n) % n];
            if (draw(9001 + 4 * k) > 0.5 * clamp(1 - open / 0.45)) continue;
            double size = 15 * Math.exp(draw(9002 + 4 * k) * Math.log(5));
            all.add(new double[]{s, size, Math.min(60, size * (0.5 + 0.5 * draw(9003 + 4 * k)))});
        }
        this.scars = all.toArray(new double[0][]);
    }

    /** Height over the sea at a place outside the edge. @param x and z from the volcano's middle, @param s metres along the ring, @param edge height of the reef's edge there */
    double height(double x, double z, double out, double s, double edge) {
        double t = read(steep, x, z), wide = read(flat, x, z);
        // ---- what follows the ring's line dies out before another part of the ring is as near
        double free = Math.min(1, (along(clear, s) - out) / 80), at = out;
        if (free > 0) {
            if (out < 700)
                for (double[] i : scars) {
                    double u = apart(s, i[0]) / i[1];
                    if (u < 1) at += free * i[2] * (1 - u * u) * (1 - u * u) * Math.min(1, out / 25) * (out < 200 ? 1 - 1.25 * out / 200 : -0.25 * (700 - out) / 500);   // a cliff, and rubble below it
                }
        }
        double h = profile(at, t, wide, edge), under = -TERRACE - h;
        if (under <= 0) return h;
        double deep = Math.min(1, under / 30);
        if (free > 0 && under > 10)
            for (double[] i : gullies) {
                double u = apart(s, i[0]) / i[1];
                if (u < 1) h -= free * i[2] * (1 - u * u) * (1 - u * u) * Math.min(1, (under - 10) / 60);
            }
        // ledges some 200 m and some 500 m long, neither so high that the ground would rise outwards for long; and coarse blocks here and there
        double coarse = noise(x / 130, 0.5, z / 130, 5);
        h += deep * (6 * noise(x / 200, under / 100, z / 200, 1) + 18 * Math.min(1, under / 200) * noise(x / 500, under / 300, z / 500, 2));
        return coarse > 0 ? h + deep * 2.5 * coarse * noise(x / 20, 0.5, z / 20, 3) : h;
    }

    /** Across an even slope: the front, the terrace where there is one, the slope as measured, and below it. */
    static double profile(double out, double t, double wide, double edge) {
        double inner = -TERRACE + Math.min(FALLS, 0.03 * wide), some = Math.min(1, wide / 60), front = Math.max(4, (edge - inner) / (1.1 * t * (1 - some) + 0.268 * some));
        if (out <= front) return edge + (inner - edge) * out / front;
        out -= front;
        if (out < wide) return inner + (-TERRACE - inner) * out / wide;
        out -= wide;
        double far = (MEASURED - TERRACE) / t;
        if (out < far) return -TERRACE - t * out * (1 + BEND * (1 - out / far));
        double h = -MEASURED - TALUS * (out - far);
        return h > -DEEP ? h : -DEEP + (h + DEEP) / TALUS;
    }

    /** No place {@code out} m or more outside the edge is higher than this. */
    double most(double out) {
        return profile(out, gentlest, widest, 0) + 36;
    }

    /** Whether the front stands above a terrace, 0 to 1: grooves end on it. */
    double terrace(double x, double z) {
        return Math.min(1, read(flat, x, z) / 60);
    }

    private double read(float[] of, double x, double z) {
        double gx = Math.max(0, Math.min(GRID - 1.001, (x + half) / cell)), gz = Math.max(0, Math.min(GRID - 1.001, (z + half) / cell));
        int k = (int) gz * GRID + (int) gx;
        double fx = gx - (int) gx, fz = gz - (int) gz;
        return (1 - fz) * ((1 - fx) * of[k] + fx * of[k + 1]) + fz * ((1 - fx) * of[k + GRID] + fx * of[k + GRID + 1]);
    }

    private double along(double[] of, double s) {
        double at = s / length * of.length;
        int i = (int) at % of.length;
        return of[i] + (at - Math.floor(at)) * (of[(i + 1) % of.length] - of[i]);
    }

    private double apart(double a, double b) {
        double d = Math.abs(a - b);
        return Math.min(d, length - d);
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private double draw(long what) {
        return mix(seed * 0x9E3779B97F4A7C15L + what * 0xBF58476D1CE4E5B9L + 0x632BE59BD9B4E019L);
    }

    private static double mix(long h) {
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return ((h ^ h >>> 31) >>> 11) * 0x1.0p-53;
    }

    /** Smooth between random numbers from -1 to 1 on whole places. */
    double noise(double x, double y, double z, int which) {
        double x0 = Math.floor(x), y0 = Math.floor(y), z0 = Math.floor(z), u = soft(x - x0), v = soft(y - y0), w = soft(z - z0), sum = 0;
        long base = seed * 0x9E3779B97F4A7C15L + which * 0x632BE59BD9B4E019L;
        for (int k = 0; k < 8; k++) {
            int i = k & 1, j = k >> 1 & 1, l = k >> 2;
            double f = (i == 0 ? 1 - u : u) * (j == 0 ? 1 - v : v) * (l == 0 ? 1 - w : w);
            if (f > 0) sum += f * mix(base + ((long) x0 + i) * 0xC2B2AE3D27D4EB4FL + ((long) y0 + j) * 0x165667B19E3779F9L + ((long) z0 + l) * 0x27D4EB2F165667C5L);
        }
        return 2 * sum - 1;
    }

    private static double soft(double t) {
        return t * t * (3 - 2 * t);
    }
}
