package com.github.xandergos.terraindiffusionmc.worldgen.disturbance;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceRegimes.Regime;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The vegetation disturbance field: for each column, which disturbance last opened the forest there
 * (avalanche path, its runout fan, a fire, a windthrow gap, a landslide), how long ago, how hard, and in which
 * direction. A pure function of the world seed and the terrain tiles: no per-chunk randomness.
 *
 * <p><b>Reach rule.</b> Every terrain read for a chunk stays inside the chunk and {@link #R} blocks round it
 * (the chunk's 3x3 neighbourhood, whose tiles exist when it is decorated). Large objects (a 15 km fire, a
 * 600 m avalanche path) are sparse kernels: a seed point from a hash lattice plus a shape, tested with the
 * terrain at the column, never at the seed. Stencils are budgeted so that no lookup leaves the window
 * (coarse fall line: box radius {@link #RC} plus a central difference; marches of at most {@link #MARCH}
 * blocks; regime smoothing radius {@link #RS}); {@link Window#box} throws if one ever does. Sums are exact
 * integers (heights in whole metres, regimes quantized), so a column gets the same value from every chunk
 * that computes it.
 *
 * <p><b>Sizes.</b> Landscape patterns (path lengths, spacings, fire sizes) are in metres and converted with the
 * world's metres per block; patch widths have floors in blocks (a chute at least {@link #CHUTE_MIN_W}, a gap
 * at least 10x10, a slide at least 6), so at coarse scales no patch is narrower than one vanilla tree crown.
 */
public final class DisturbanceField {
    public static final byte NONE = 0, CHUTE = 1, FAN = 2, BURN = 3, WINDTHROW = 4, SCAR = 5, SLIDE = 6, DEPOSIT = 7, SURFACE = 8;
    public static final byte SEV_SURFACE = 0, SEV_CROWN = 1, SEV_MODERATE = 2;
    /** Regimes with a mean fire interval below this (years) are a continuous surface-fire state, not fires. */
    public static final float FRI_MIN = 15f;
    /** Fire history horizon (years): older stands are mature. */
    static final float H = 120f;

    public static final int R = 16, W = 16 + 2 * R;
    static final int RC = 7, RF = 2, RS = 8, RH = 8, MARCH = 8;
    static final int CHUTE_MIN_W = 12, SLIDE_MIN_W = 6, GAP_MIN_AREA = 100;
    /** Calibration of seed acceptance (see the design: chutes 8-20 % of steep forest at aval 1, gaps 1-5 %). */
    static final double K_CHUTE = 0.75, K_SLIDE = 0.8, K_WIND = 0.22;

    private static final long S_CHUTE = 0xC4073L, S_SLIDE = 0x511DEL, S_GAP = 0x6A9L, S_FIRE = 0xF14EL,
            S_DITHER = 0xD17L, S_ISLAND = 0x15AL, S_MOD = 0x30DL, S_EDGE = 0xED6EL;

    /** Fire size classes (ha) and the share of burned area per class for the three profiles. */
    static final double[] A_K = {2, 10, 50, 250, 1250, 6000};
    static final double[][] SHARE = {
            {0.005, 0.015, 0.03, 0.10, 0.25, 0.60},
            {0.02, 0.06, 0.17, 0.35, 0.40, 0.00},
            {0.10, 0.30, 0.40, 0.20, 0.00, 0.00}};
    static final double[] SHARE_MAX = new double[6];

    static {
        for (int k = 0; k < 6; k++) for (double[] p : SHARE) SHARE_MAX[k] = Math.max(SHARE_MAX[k], p[k]);
    }

    /** Terrain for a window of columns (heights in whole metres, biome ids, river/lake water, 1 km mean elevation). */
    public interface Terrain {
        /**
         * Fills {@code w x w} columns from (x0, z0), row-major by z: heights (m), biome ids, water flags and the
         * regional mean elevation (m, {@code NaN} where unknown).
         */
        void fill(int x0, int z0, int w, int[] hm, short[] biome, boolean[] water, float[] regional);
    }

    /** The field over one chunk (16x16 columns, index {@code lz * 16 + lx}). */
    public static final class Sample {
        public final int x0, z0;
        final long stamp;
        public boolean any;
        public final byte[] type = new byte[256];
        public final short[] age = new short[256];
        public final byte[] sev = new byte[256];
        /** 0..100: 100 inside, falling at ragged edges. */
        public final byte[] strength = new byte[256];
        /** Direction (chute axis or wind), 256 steps from +X towards +Z. */
        public final byte[] dir = new byte[256];
        public final short[] biome = new short[256];
        /** Top block y of the terrain tile for the whole window (blocks), for the feature's ground search. */
        final int[] tileY;
        public final float[] slope = new float[256];
        /** Downslope direction of the coarse fall line, radians (NaN on flat ground). */
        public final float[] down = new float[256];
        public final float mpb;

        Sample(int x0, int z0, long stamp, float mpb, int[] tileY) {
            this.x0 = x0;
            this.z0 = z0;
            this.stamp = stamp;
            this.mpb = mpb;
            this.tileY = tileY;
        }

        public int idx(int x, int z) {
            return (z - z0) * 16 + (x - x0);
        }

        public boolean contains(int x, int z) {
            return x >= x0 && z >= z0 && x < x0 + 16 && z < z0 + 16;
        }

        /** The tile's top block at (x, z) when within {@link #R} of the chunk, else {@code Integer.MIN_VALUE}. */
        public int tileTop(int x, int z) {
            if (tileY == null) return Integer.MIN_VALUE;
            int i = x - (x0 - R), j = z - (z0 - R);
            if (i < 0 || j < 0 || i >= W || j >= W) return Integer.MIN_VALUE;
            return tileY[j * W + i];
        }
    }

    // ------------------------------------------------------------------------------------------------ cache

    private static final ConcurrentHashMap<Long, Sample> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final int CACHE_MAX = 8192;
    private static final ConcurrentHashMap<FireKey, Fire[]> FIRE_CELLS = WorldCaches.kept(new ConcurrentHashMap<>());

    private record FireKey(long seed, long stamp, int k, long ci, long cj) {
    }

    private DisturbanceField() {
    }

    public static void clearCaches() {
        CACHE.clear();
        STRIP_CELLS.clear();
        FIRE_CELLS.clear();
    }

    /** The cached sample of the chunk holding (x, z), computed on first use. {@code stamp} names the world. */
    public static Sample chunk(long seed, long stamp, int x, int z, Terrain terrain, float mpb) {
        int x0 = x & ~15, z0 = z & ~15;
        long key = ((long) (x0 >> 4) << 32) ^ ((z0 >> 4) & 0xFFFFFFFFL);
        Sample s = CACHE.get(key);
        if (s != null && s.stamp == stamp) return s;
        int world = WorldCaches.number();
        s = compute(seed, stamp, x0, z0, terrain, mpb);
        if (CACHE.size() > CACHE_MAX) CACHE.clear();
        if (FIRE_CELLS.size() > 4096) FIRE_CELLS.clear();
        WorldCaches.put(CACHE, key, s, world);
        return s;
    }

    // ------------------------------------------------------------------------------------------------ window

    /** Terrain and regimes of the chunk's window, with exact integer box sums. */
    static final class Window {
        final int wx0, wz0;
        final float mpb;
        final int[] hm = new int[W * W];
        final short[] bio = new short[W * W];
        final boolean[] water = new boolean[W * W];
        final float[] regional = new float[W * W];
        final long[] satH = new long[(W + 1) * (W + 1)];
        /** Regime channels, quantized to integers, each with its own box sums. */
        static final int C_AVAL = 0, C_WIND = 1, C_SLIDE = 2, C_RATE = 3, C_RSEV = 4, C_RS0 = 5, C_CONT = 11, NC = 12;
        final long[][] satR = new long[NC][];
        boolean anyRegime, anyFire, anyOcean;

        Window(int wx0, int wz0, float mpb) {
            this.wx0 = wx0;
            this.wz0 = wz0;
            this.mpb = mpb;
        }

        /** Quantized regime channels per biome id (null: no regime), built once. */
        private static final int[][] CHANNELS = new int[TDBiome.count() + 1][];
        private static final boolean[] OCEAN = new boolean[TDBiome.count() + 1];

        static {
            for (int id = 1; id <= TDBiome.count(); id++) {
                OCEAN[id] = TDBiome.byId(id).ocean;
                Regime r = DisturbanceRegimes.of(id);
                if (r == null) continue;
                int[] ch = new int[NC];
                ch[C_AVAL] = Math.round(r.aval() * 1000);
                ch[C_WIND] = Math.round(r.wind() * 1000);
                ch[C_SLIDE] = Math.round(r.slide() * 1000);
                if (r.fri() >= FRI_MIN && !Float.isInfinite(r.fri())) {
                    int rate = Math.round(1e6f / r.fri());
                    ch[C_RATE] = rate;
                    ch[C_RSEV] = Math.round(rate * r.sev());
                    for (int k = 0; k < 6; k++) ch[C_RS0 + k] = (int) Math.round(rate * SHARE[r.profile()][k]);
                } else if (r.fri() < FRI_MIN) {
                    ch[C_CONT] = 1000;
                }
                CHANNELS[id] = ch;
            }
        }

        /** Largest value of each channel in the window (for cheap upper bounds). */
        final int[] maxCh = new int[NC];
        boolean anyWater;

        void build() {
            sat(satH, hm);
            boolean[] nz = new boolean[NC];
            for (int c = 0; c < W * W; c++) {
                int id = bio[c];
                if (water[c]) anyWater = true;
                if (id <= 0 || id >= CHANNELS.length) continue;
                if (OCEAN[id]) anyOcean = true;
                int[] ch = CHANNELS[id];
                if (ch == null) continue;
                anyRegime = true;
                for (int k = 0; k < NC; k++) if (ch[k] > maxCh[k]) maxCh[k] = ch[k];
            }
            if (!anyRegime) return;
            anyFire = maxCh[C_RATE] > 0;
            for (int k = 0; k < NC; k++) {
                if (maxCh[k] == 0) continue;
                long[] st = satR[k] = new long[(W + 1) * (W + 1)];
                for (int j = 0; j < W; j++) {
                    long row = 0;
                    for (int i = 0; i < W; i++) {
                        int id = bio[j * W + i];
                        int[] ch = id > 0 && id < CHANNELS.length ? CHANNELS[id] : null;
                        if (ch != null) row += ch[k];
                        st[(j + 1) * (W + 1) + i + 1] = st[j * (W + 1) + i + 1] + row;
                    }
                }
            }
        }

        private static void sat(long[] s, int[] v) {
            for (int j = 0; j < W; j++) {
                long row = 0;
                for (int i = 0; i < W; i++) {
                    row += v[j * W + i];
                    s[(j + 1) * (W + 1) + i + 1] = s[j * (W + 1) + i + 1] + row;
                }
            }
        }

        /** Sum over window cells [i0, i1) x [j0, j1); throws if the box leaves the window (reach rule). */
        static long box(long[] s, int i0, int j0, int i1, int j1) {
            if (i0 < 0 || j0 < 0 || i1 > W || j1 > W) throw new IllegalStateException("disturbance stencil outside the window");
            return s[j1 * (W + 1) + i1] - s[j0 * (W + 1) + i1] - s[j1 * (W + 1) + i0] + s[j0 * (W + 1) + i0];
        }

        double meanH(int i, int j, int r) {
            int n = (2 * r + 1) * (2 * r + 1);
            return box(satH, i - r, j - r, i + r + 1, j + r + 1) / (double) n;
        }

        /** Smoothed gradient (rise over run) at window cell (i, j), box radius r: {gx, gz}. */
        void grad(int i, int j, int r, double[] g) {
            int n = (2 * r + 1) * (2 * r + 1);
            long xp = box(satH, i + 1 - r, j - r, i + 2 + r, j + r + 1), xm = box(satH, i - 1 - r, j - r, i + r, j + r + 1);
            long zp = box(satH, i - r, j + 1 - r, i + r + 1, j + 2 + r), zm = box(satH, i - r, j - 1 - r, i + r + 1, j + r);
            g[0] = (xp - xm) / (2.0 * n * mpb);
            g[1] = (zp - zm) / (2.0 * n * mpb);
        }

        /** Box mean of a regime channel (radius {@link #RS}), in channel units. */
        double reg(int ch, int i, int j) {
            if (satR[ch] == null) return 0;
            int n = (2 * RS + 1) * (2 * RS + 1);
            return box(satR[ch], i - RS, j - RS, i + RS + 1, j + RS + 1) / (double) n;
        }
    }

    // ------------------------------------------------------------------------------------------------ objects

    /** A sparse kernel along the fall line: avalanche path or landslide. */
    static final class Strip {
        double px, pz, ex, ez, len, up, taper, w, acc, lee;
        long key;
        int age;
    }

    static final class Gap {
        double px, pz, ca, sa, a, b, acc, axis;
        long key;
        int age;
    }

    static final class Fire {
        double cx, cz, ca, sa, a, b, acc, sev, axis, reach;
        long key;
        int age, k;
    }

    // ------------------------------------------------------------------------------------------------ compute

    /** Per-point terrain in the region of interest (chunk plus {@link #MARCH}): coarse and fine slope, hollowness. */
    private static final int ROI = 16 + 2 * MARCH, ROI0 = R - MARCH;

    public static Sample compute(long seed, long stamp, int x0, int z0, Terrain terrain, float mpb) {
        Window win = new Window(x0 - R, z0 - R, mpb);
        terrain.fill(win.wx0, win.wz0, W, win.hm, win.bio, win.water, win.regional);
        int[] tileY = new int[W * W];
        Sample s = new Sample(x0, z0, stamp, mpb, tileY);
        for (int c = 0; c < W * W; c++) tileY[c] = topY(win.hm[c]);
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) s.biome[lz * 16 + lx] = win.bio[(lz + R) * W + lx + R];
        win.build();
        if (!win.anyRegime) return s;

        // fall line, fine slope and hollowness over the region of interest
        double[] cgx = new double[ROI * ROI], cgz = new double[ROI * ROI], fs = new double[ROI * ROI], hol = new double[ROI * ROI];
        double[] g = new double[2];
        for (int j = 0; j < ROI; j++) for (int i = 0; i < ROI; i++) {
            int wi = i + ROI0, wj = j + ROI0, k = j * ROI + i;
            win.grad(wi, wj, RC, g);
            cgx[k] = g[0];
            cgz[k] = g[1];
            win.grad(wi, wj, RF, g);
            fs[k] = hyp(g[0], g[1]);
            hol[k] = (win.meanH(wi, wj, RH) - win.hm[wj * W + wi]) / mpb;
        }
        Ctx cx = new Ctx(seed, win, mpb, cgx, cgz, fs, hol);
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int k = (lz + MARCH) * ROI + lx + MARCH;
            int c = lz * 16 + lx;
            s.slope[c] = (float) fs[k];
            double sc = hyp(cgx[k], cgz[k]);
            s.down[c] = sc > 0.05 ? (float) Math.atan2(-cgz[k], -cgx[k]) : Float.NaN;
        }

        // object lists near the chunk
        cx.chutes = strips(seed, S_CHUTE, x0, z0, mpb, 325, 2, true);
        cx.slides = strips(seed, S_SLIDE, x0, z0, mpb, 220, 3, false);
        // drop seeds that no column of the window can accept (the smoothed regime is a box mean, so it never exceeds
        // the window's maximum; 1.25 is the largest dither, 1.2 the fan's extra reach, 1.6 the hollow weight)
        double avalMax = win.maxCh[Window.C_AVAL] / 1000.0 * 1.25, slideMax = win.maxCh[Window.C_SLIDE] / 1000.0 * 1.25;
        cx.chutes.removeIf(st -> st.acc >= avalMax * st.lee * K_CHUTE * 1.2);
        cx.slides.removeIf(st -> st.acc >= slideMax * K_SLIDE * 1.6);
        cx.gaps = gaps(seed, x0, z0, mpb);
        cx.fires = win.anyFire ? fires(seed, stamp, x0, z0, mpb) : List.of();
        if (!cx.fires.isEmpty()) {
            double[] keepMax = new double[6];
            for (int k = 0; k < 6; k++) keepMax[k] = FRI_MIN * 1e-6 * win.maxCh[Window.C_RS0 + k] / SHARE_MAX[k] * 1.26;
            cx.fires.removeIf(f -> f.acc >= keepMax[f.k]);
        }
        if (cx.fires.size() > 1) cx.fires.sort((p, q) -> p.age != q.age ? Integer.compare(p.age, q.age) : Long.compare(p.key, q.key));

        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            int c = lz * 16 + lx;
            int wi = lx + R, wj = lz + R;
            if (win.water[wj * W + wi]) continue;
            if (DisturbanceRegimes.of(win.bio[wj * W + wi]) == null && win.reg(Window.C_AVAL, wi, wj) + win.reg(Window.C_WIND, wi, wj)
                    + win.reg(Window.C_SLIDE, wi, wj) + win.reg(Window.C_RATE, wi, wj) + win.reg(Window.C_CONT, wi, wj) <= 0) continue;
            column(cx, s, c, lx + MARCH, lz + MARCH);
            if (s.type[c] != NONE) s.any = true;
        }
        return s;
    }

    static double hyp(double a, double b) {
        return Math.sqrt(a * a + b * b);
    }

    /** Top block y of a column from its height in metres (as the terrain generator places it). */
    static int topY(int metres) {
        return com.github.xandergos.terraindiffusionmc.world.HeightConverter.convertToMinecraftHeight((short) metres) - 1;
    }

    private static final class Ctx {
        final long seed;
        final Window win;
        final float mpb;
        final double[] cgx, cgz, fs, hol;
        List<Strip> chutes, slides;
        List<Gap> gaps;
        List<Fire> fires;
        /** Memo per region point: dither (NaN = not yet), index+1 of the chute / slide whose body holds it (0 = not yet, -1 = none). */
        final double[] dith = new double[ROI * ROI];
        final int[] chuteAt = new int[ROI * ROI], slideAt = new int[ROI * ROI];

        {
            java.util.Arrays.fill(dith, Double.NaN);
        }

        Ctx(long seed, Window win, float mpb, double[] cgx, double[] cgz, double[] fs, double[] hol) {
            this.seed = seed;
            this.win = win;
            this.mpb = mpb;
            this.cgx = cgx;
            this.cgz = cgz;
            this.fs = fs;
            this.hol = hol;
        }

        int wx(int ri) {
            return win.wx0 + ri + ROI0;
        }

        int wz(int rj) {
            return win.wz0 + rj + ROI0;
        }

        /** Dither of regime thresholds (+-25 %), so patches fray at regime edges instead of following them. */
        double dither(int ri, int rj) {
            int k = rj * ROI + ri;
            double d = dith[k];
            if (Double.isNaN(d)) dith[k] = d = 1 + 0.25 * DHash.noise(seed, S_DITHER, wx(ri), wz(rj), 24);
            return d;
        }

        /** Whether any region point within {@link #MARCH} (same row/column cross) is on a chute track. */
        boolean anyChuteNear(int ri, int rj) {
            for (int t = 2; t <= MARCH; t += 2) {
                if (ri - t >= 0 && chuteAt(ri - t, rj) != null || ri + t < ROI && chuteAt(ri + t, rj) != null
                        || rj - t >= 0 && chuteAt(ri, rj - t) != null || rj + t < ROI && chuteAt(ri, rj + t) != null) return true;
                if (ri - t >= 0 && rj - t >= 0 && chuteAt(ri - t, rj - t) != null || ri + t < ROI && rj + t < ROI && chuteAt(ri + t, rj + t) != null
                        || ri - t >= 0 && rj + t < ROI && chuteAt(ri - t, rj + t) != null || ri + t < ROI && rj - t >= 0 && chuteAt(ri + t, rj - t) != null) return true;
            }
            return false;
        }

        boolean anySlideNear(int ri, int rj) {
            for (int t = 2; t <= MARCH; t += 2) {
                if (ri - t >= 0 && slideAt(ri - t, rj) != null || ri + t < ROI && slideAt(ri + t, rj) != null
                        || rj - t >= 0 && slideAt(ri, rj - t) != null || rj + t < ROI && slideAt(ri, rj + t) != null) return true;
                if (ri - t >= 0 && rj - t >= 0 && slideAt(ri - t, rj - t) != null || ri + t < ROI && rj + t < ROI && slideAt(ri + t, rj + t) != null
                        || ri - t >= 0 && rj + t < ROI && slideAt(ri - t, rj + t) != null || ri + t < ROI && rj - t >= 0 && slideAt(ri + t, rj - t) != null) return true;
            }
            return false;
        }

        /** The chute whose track holds region point (ri, rj), or null (memoized). */
        Strip chuteAt(int ri, int rj) {
            int k = rj * ROI + ri;
            if (chuteAt[k] == 0) {
                chuteAt[k] = -1;
                double gx = cgx[k], gz = cgz[k];
                if (gx * gx + gz * gz >= 0.12 * 0.12 && fs[k] >= 0.15) {
                    double aval = win.reg(Window.C_AVAL, ri + ROI0, rj + ROI0) / 1000.0 * dither(ri, rj);
                    if (aval > 0) for (int i = 0; i < chutes.size(); i++) {
                        if (chuteTrack(this, chutes.get(i), ri, rj, aval) > 0) { chuteAt[k] = i + 1; break; }
                    }
                }
            }
            return chuteAt[k] > 0 ? chutes.get(chuteAt[k] - 1) : null;
        }

        /** The slide whose body (scar or track) holds region point (ri, rj), or null (memoized). */
        Strip slideAt(int ri, int rj) {
            int k = rj * ROI + ri;
            if (slideAt[k] == 0) {
                slideAt[k] = -1;
                if (fs[k] >= 0.45) {
                    double sl = win.reg(Window.C_SLIDE, ri + ROI0, rj + ROI0) / 1000.0 * dither(ri, rj);
                    if (sl > 0) for (int i = 0; i < slides.size(); i++) {
                        if (slideBody(this, slides.get(i), ri, rj, sl) != 0) { slideAt[k] = i + 1; break; }
                    }
                }
            }
            return slideAt[k] > 0 ? slides.get(slideAt[k] - 1) : null;
        }
    }

    private static void column(Ctx cx, Sample s, int c, int ri, int rj) {
        Window win = cx.win;
        int wi = ri + ROI0, wj = rj + ROI0;
        int k = rj * ROI + ri;
        double dith = cx.dither(ri, rj);

        // 1. avalanche paths and their fans
        double aval = win.reg(Window.C_AVAL, wi, wj) / 1000.0 * dith;
        if (aval > 0 && !cx.chutes.isEmpty()) {
            Strip on = cx.chuteAt(ri, rj);
            if (on != null) {
                set(s, c, CHUTE, on.age, chuteTrack(cx, on, ri, rj, aval), Math.atan2(on.ez, on.ex));
                return;
            }
            if (cx.fs[k] < 0.27 && cx.anyChuteNear(ri, rj)) {
                for (Strip st : cx.chutes) {
                    double str = fan(cx, st, ri, rj, aval);
                    if (str > 0) {
                        set(s, c, FAN, st.age, str, Math.atan2(st.ez, st.ex));
                        return;
                    }
                }
            }
        }
        // 2. landslides: scar, track and deposit
        double slide = win.reg(Window.C_SLIDE, wi, wj) / 1000.0 * dith;
        if (slide > 0 && !cx.slides.isEmpty()) {
            Strip on = cx.slideAt(ri, rj);
            if (on != null) {
                set(s, c, (byte) slideBody(cx, on, ri, rj, slide), on.age, 1, Math.atan2(on.ez, on.ex));
                return;
            }
            if (cx.fs[k] < 0.45 && cx.anySlideNear(ri, rj)) {
                for (Strip st : cx.slides) {
                    if (deposit(cx, st, ri, rj, slide)) {
                        set(s, c, DEPOSIT, st.age, 1, Math.atan2(st.ez, st.ex));
                        return;
                    }
                }
            }
        }
        // 3. windthrow and fire: the youngest wins
        int bestAge = Integer.MAX_VALUE;
        double wind = win.reg(Window.C_WIND, wi, wj) / 1000.0 * dith;
        if (wind > 0) {
            double e = exposure(cx, ri, rj);
            double x = cx.wx(ri) + 0.5, z = cx.wz(rj) + 0.5;
            for (Gap gp : cx.gaps) {
                if (gp.acc >= K_WIND * wind * e) continue;
                double dx = x - gp.px, dz = z - gp.pz;
                double u = (dx * gp.ca + dz * gp.sa) / gp.a, v = (-dx * gp.sa + dz * gp.ca) / gp.b;
                double rr = Math.sqrt(u * u + v * v);
                double edge = 1 + 0.2 * DHash.noise(cx.seed, S_EDGE ^ gp.key, x, z, 4);
                if (rr < edge && gp.age < bestAge) {
                    bestAge = gp.age;
                    set(s, c, WINDTHROW, gp.age, Math.min(1, (edge - rr) * 4), gp.axis);
                }
            }
        }
        // fire regimes read at a noise-displaced point (+-8 blocks, chunk columns only: still inside the window),
        // so burns fray across biome borders instead of following them
        int fi = wi + (int) Math.round(8 * DHash.noise(cx.seed, S_DITHER + 1, cx.wx(ri), cx.wz(rj), 18));
        int fj = wj + (int) Math.round(8 * DHash.noise(cx.seed, S_DITHER + 2, cx.wx(ri), cx.wz(rj), 18));
        double rate = win.reg(Window.C_RATE, fi, fj);
        if (rate > 0 && com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.forestFires()
                && !nearWater(win, wi, wj)) {
            Fire f = youngestFire(cx, ri, rj, fi, fj, dith);
            if (f != null && f.age < bestAge && !island(cx, ri, rj)) {
                double sevQ = win.reg(Window.C_RSEV, fi, fj) / rate;
                byte sv = f.sev < sevQ ? SEV_CROWN : SEV_SURFACE;
                if (sv == SEV_CROWN && DHash.noise(cx.seed, S_MOD ^ f.key, cx.wx(ri), cx.wz(rj), 12) > 0.45) sv = SEV_MODERATE;
                set(s, c, BURN, f.age, 1, f.axis);
                s.sev[c] = sv;
                return;
            }
        }
        if (bestAge != Integer.MAX_VALUE) return;
        if (win.reg(Window.C_CONT, wi, wj) * dith > 500) {
            set(s, c, SURFACE, 3, 1, 0);
            s.sev[c] = SEV_SURFACE;
        }
    }

    private static void set(Sample s, int c, byte type, int age, double str, double dir) {
        s.type[c] = type;
        s.age[c] = (short) Math.min(Short.MAX_VALUE, age);
        s.strength[c] = (byte) Math.round(Math.max(0, Math.min(1, str)) * 100);
        s.dir[c] = (byte) Math.round(dir / (2 * Math.PI) * 256);
    }

    // ------------------------------------------------------------------------------------------------ chutes

    private record CellKey(long seed, long salt, int mpbBits, long ci, long cj) {
    }

    private static final ConcurrentHashMap<CellKey, Strip[]> STRIP_CELLS = WorldCaches.kept(new ConcurrentHashMap<>());

    private static List<Strip> strips(long seed, long salt, int x0, int z0, float mpb, double cellM, int perCell, boolean chute) {
        int cell = Math.max(24, (int) Math.round(cellM / mpb));
        double maxLen = (chute ? 600 * 1.4 : 250) / mpb, maxUp = chute ? 300 / mpb : 0, maxW = chute ? Math.max(CHUTE_MIN_W, 100 / mpb) * 1.5 : 40 / mpb;
        double reach = Math.max(maxLen, maxUp) + maxW + MARCH + 24;
        List<Strip> out = new ArrayList<>();
        long ci0 = Math.floorDiv((long) (x0 - reach), cell), ci1 = Math.floorDiv((long) (x0 + 16 + reach), cell);
        long cj0 = Math.floorDiv((long) (z0 - reach), cell), cj1 = Math.floorDiv((long) (z0 + 16 + reach), cell);
        double mx = x0 + 8, mz = z0 + 8;
        if (STRIP_CELLS.size() > 20000) STRIP_CELLS.clear();
        for (long ci = ci0; ci <= ci1; ci++) for (long cj = cj0; cj <= cj1; cj++) {
            Strip[] cellStrips = STRIP_CELLS.computeIfAbsent(new CellKey(seed, salt, Float.floatToIntBits(mpb), ci, cj),
                    k -> stripCell(seed, salt, k.ci(), k.cj(), cell, perCell, chute, mpb));
            for (Strip st : cellStrips) {
                // the strip's farthest extent from its seed
                double ext = Math.max(st.len + st.taper, st.up) + st.w + MARCH + 2;
                double dx = Math.max(0, Math.abs(mx - st.px) - 8), dz = Math.max(0, Math.abs(mz - st.pz) - 8);
                if (dx * dx + dz * dz > ext * ext) continue;
                out.add(st);
            }
        }
        return out;
    }

    private static Strip[] stripCell(long seed, long salt, long ci, long cj, int cell, int perCell, boolean chute, float mpb) {
        List<Strip> out = new ArrayList<>(perCell);
        for (int n = 0; n < perCell; n++) {
            long h = DHash.h(seed, salt, ci, cj, n);
            Strip st = new Strip();
            st.key = h;
            st.px = (ci + DHash.u(h, 0)) * cell;
            st.pz = (cj + DHash.u(h, 1)) * cell;
            double th = 2 * Math.PI * DHash.u(h, 2);
            st.ex = Math.cos(th);
            st.ez = Math.sin(th);
            st.acc = DHash.u(h, 5);
            if (chute) {
                st.len = 150 * Math.pow(4, DHash.u(h, 3)) / mpb;
                st.up = 300 / mpb;
                st.taper = 0.4 * st.len;
                double wm = Math.max(20, Math.min(100, 40 * Math.exp(0.45 * DHash.gauss(h, 6))));
                st.w = Math.max(CHUTE_MIN_W, wm / mpb);
                st.age = (int) (30 * DHash.u(h, 8));
                // wind-loaded lee slopes (facing downwind) release more often
                st.lee = 1 + 0.3 * Math.cos(th - WindField.dirAt(seed, st.px, st.pz));
            } else {
                st.len = 50 * Math.pow(5, DHash.u(h, 3)) / mpb;
                st.up = 0;
                st.taper = 0;
                st.w = Math.max(SLIDE_MIN_W, (10 + 20 * DHash.u(h, 6)) / mpb);
                st.age = (int) (-15 * Math.log(Math.max(1e-9, DHash.u(h, 8))));
                if (st.age > 50) continue;
                st.lee = 1;
            }
            out.add(st);
        }
        return out.toArray(new Strip[0]);
    }

    /** cos(35 degrees): a column belongs to a seed's path only if its fall line is within 35 degrees of the seed's. */
    private static final double ASPECT_COS = 0.819;

    /** Strength (0 = outside) of the avalanche track of {@code st} at region point (ri, rj). */
    private static double chuteTrack(Ctx cx, Strip st, int ri, int rj, double aval) {
        if (st.acc >= aval * st.lee * K_CHUTE) return 0;
        int k = rj * ROI + ri;
        double gx = cx.cgx[k], gz = cx.cgz[k], sc = hyp(gx, gz);
        if (sc < 0.12) return 0;
        double dx = -gx / sc, dz = -gz / sc;
        if (dx * st.ex + dz * st.ez < ASPECT_COS) return 0;            // other face of a ridge, or a side slope
        double rx = cx.wx(ri) + 0.5 - st.px, rz = cx.wz(rj) + 0.5 - st.pz;
        double a = rx * dx + rz * dz, cAcross = Math.abs(rx * dz - rz * dx);
        if (a < -st.up || a > st.len + st.taper) return 0;
        double fs = cx.fs[k];
        if (fs < (a < 0 ? 0.15 : 0.27)) return 0;
        double wq = st.w * (1 + 0.3 * DHash.noise1(st.key, a, 150 / cx.mpb)) * Math.max(0.6, Math.min(1.5, 1 + 0.12 * cx.hol[k]));
        if (a > st.len) wq *= 1 - (a - st.len) / st.taper;
        double half = wq / 2, edge = half - cAcross;
        if (edge <= 0) return 0;
        return Math.min(1, edge / 3);
    }

    /** Strength of the runout fan of {@code st} at a gentle region point: a track lies up to {@link #MARCH} blocks upslope. */
    private static double fan(Ctx cx, Strip st, int ri, int rj, double aval) {
        if (st.acc >= aval * st.lee * K_CHUTE * 1.2) return 0;
        double x = cx.wx(ri) + 0.5, z = cx.wz(rj) + 0.5;
        double rx = x - st.px, rz = z - st.pz;
        if (rx * rx + rz * rz > Math.pow(st.len + st.taper + MARCH + st.w, 2)) return 0;
        int k = rj * ROI + ri;
        double sc = hyp(cx.cgx[k], cx.cgz[k]);
        double ex = sc >= 0.05 ? -cx.cgx[k] / sc : st.ex, ez = sc >= 0.05 ? -cx.cgz[k] / sc : st.ez;
        if (ex * st.ex + ez * st.ez < 0.5) { ex = st.ex; ez = st.ez; }
        for (int t = 2; t <= MARCH; t += 2) {
            int pi = (int) Math.floor(ri + 0.5 - t * ex), pj = (int) Math.floor(rj + 0.5 - t * ez);
            if (pi < 0 || pj < 0 || pi >= ROI || pj >= ROI) throw new IllegalStateException("disturbance march outside the window");
            if (cx.chuteAt(pi, pj) == st) {
                // the fan widens to 1.6 track widths and thins out with distance
                double across = Math.abs(rx * st.ez - rz * st.ex);
                if (across > 0.8 * st.w + t) continue;
                return 1 - t / (double) (MARCH + 2);
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------------------------------------ slides

    /** SCAR or SLIDE (track) if region point (ri, rj) is in the body of slide {@code st}, else 0. */
    private static int slideBody(Ctx cx, Strip st, int ri, int rj, double slide) {
        int k = rj * ROI + ri;
        double fs = cx.fs[k];
        if (fs < 0.45) return 0;
        double gx = cx.cgx[k], gz = cx.cgz[k], sc = hyp(gx, gz);
        if (sc < 0.12) return 0;
        double dx = -gx / sc, dz = -gz / sc;
        if (dx * st.ex + dz * st.ez < ASPECT_COS) return 0;
        // shallow landslides start mostly in hollows (convergent, soil-filled)
        double hw = Math.max(0.4, Math.min(1.6, 1 + 0.25 * cx.hol[k]));
        if (st.acc >= slide * K_SLIDE * hw) return 0;
        double rx = cx.wx(ri) + 0.5 - st.px, rz = cx.wz(rj) + 0.5 - st.pz;
        double a = rx * dx + rz * dz, across = Math.abs(rx * dz - rz * dx);
        if (a < 0 || a > st.len) return 0;
        double f = a / st.len;
        double wq = st.w * (f < 0.4 ? 0.7 + 0.75 * f : 1.0 - 0.3 * (f - 0.4) / 0.6);
        if (across >= wq / 2) return 0;
        return f < 0.4 && fs >= 0.58 ? SCAR : SLIDE;
    }

    private static boolean deposit(Ctx cx, Strip st, int ri, int rj, double slide) {
        double x = cx.wx(ri) + 0.5, z = cx.wz(rj) + 0.5;
        double rx = x - st.px, rz = z - st.pz;
        if (rx * rx + rz * rz > Math.pow(st.len * 1.3 + MARCH + st.w, 2)) return false;
        int k = rj * ROI + ri;
        double sc = hyp(cx.cgx[k], cx.cgz[k]);
        double ex = sc >= 0.05 ? -cx.cgx[k] / sc : st.ex, ez = sc >= 0.05 ? -cx.cgz[k] / sc : st.ez;
        if (ex * st.ex + ez * st.ez < 0.5) { ex = st.ex; ez = st.ez; }
        for (int t = 2; t <= MARCH; t += 2) {
            int pi = (int) Math.floor(ri + 0.5 - t * ex), pj = (int) Math.floor(rj + 0.5 - t * ez);
            if (pi < 0 || pj < 0 || pi >= ROI || pj >= ROI) throw new IllegalStateException("disturbance march outside the window");
            if (cx.slideAt(pi, pj) == st) {
                double across = Math.abs(rx * st.ez - rz * st.ex);
                return across < 0.65 * st.w + t * 0.5;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------ windthrow

    private static List<Gap> gaps(long seed, int x0, int z0, float mpb) {
        int cell = Math.max(24, (int) Math.round(120 / mpb));
        double reach = 60;
        List<Gap> out = new ArrayList<>();
        long ci0 = Math.floorDiv((long) (x0 - reach), cell), ci1 = Math.floorDiv((long) (x0 + 16 + reach), cell);
        long cj0 = Math.floorDiv((long) (z0 - reach), cell), cj1 = Math.floorDiv((long) (z0 + 16 + reach), cell);
        double aMin = Math.pow(300, -0.5), aMax = Math.pow(20000, -0.5);
        for (long ci = ci0; ci <= ci1; ci++) for (long cj = cj0; cj <= cj1; cj++) {
            long h = DHash.h(seed, S_GAP, ci, cj);
            int age = (int) (-15 * Math.log(Math.max(1e-9, DHash.u(h, 6))));
            if (age > 50) continue;
            Gap gp = new Gap();
            gp.key = h;
            gp.age = age;
            gp.px = (ci + DHash.u(h, 0)) * cell;
            gp.pz = (cj + DHash.u(h, 1)) * cell;
            double am2 = Math.pow(aMin - DHash.u(h, 2) * (aMin - aMax), -2);
            double area = Math.max(GAP_MIN_AREA, am2 / (mpb * mpb));
            double lb = 1.3 + 0.7 * DHash.u(h, 3);
            gp.a = Math.sqrt(area * lb / Math.PI);
            gp.b = Math.max(5, gp.a / lb);
            gp.axis = WindField.dirAt(seed, gp.px, gp.pz) + 0.35 * (2 * DHash.u(h, 4) - 1);
            gp.ca = Math.cos(gp.axis);
            gp.sa = Math.sin(gp.axis);
            gp.acc = DHash.u(h, 5);
            double ext = gp.a * 1.2 + 2;
            double dx = Math.max(0, Math.abs(x0 + 8 - gp.px) - 8), dz = Math.max(0, Math.abs(z0 + 8 - gp.pz) - 8);
            if (dx * dx + dz * dz > ext * ext) continue;
            out.add(gp);
        }
        return out;
    }

    /**
     * Storm exposure 0..1.3: upper slopes and ridges above the 1 km mean (topographic position), windward faces,
     * and low, open coasts (only near sea biomes).
     */
    private static double exposure(Ctx cx, int ri, int rj) {
        Window win = cx.win;
        int wi = ri + ROI0, wj = rj + ROI0, c = wj * W + wi;
        double h = win.hm[c];
        double reg = win.regional[c];
        double tpi = Float.isNaN((float) reg) ? (h - win.meanH(wi, wj, RH)) * 3 : h - reg;
        double t = Math.max(0, Math.min(1, tpi / 120.0));
        t = t * t * (3 - 2 * t);
        int k = rj * ROI + ri;
        double sc = hyp(cx.cgx[k], cx.cgz[k]);
        double windward = 0;
        if (sc > 0.05) {
            double w = WindField.dirAt(cx.seed, cx.wx(ri), cx.wz(rj));
            // a face looks into the wind when its downslope direction points against the wind
            windward = Math.max(0, -((-cx.cgx[k] / sc) * Math.cos(w) + (-cx.cgz[k] / sc) * Math.sin(w)));
        }
        double e = t * (0.6 + 0.4 * windward);
        if (win.anyOcean && h < 15 && (Float.isNaN((float) reg) || reg < 10)) e += 0.3;
        return e;
    }

    // ------------------------------------------------------------------------------------------------ fire

    /** Fires (all size classes) whose outline may touch the chunk. */
    private static List<Fire> fires(long seed, long stamp, int x0, int z0, float mpb) {
        List<Fire> out = new ArrayList<>();
        for (int k = 0; k < 6; k++) {
            double reach = fireReach(k, mpb);
            long cell = Math.max(64, (long) Math.ceil(reach));
            long ci0 = Math.floorDiv((long) (x0 - reach), cell), ci1 = Math.floorDiv((long) (x0 + 16 + reach), cell);
            long cj0 = Math.floorDiv((long) (z0 - reach), cell), cj1 = Math.floorDiv((long) (z0 + 16 + reach), cell);
            for (long ci = ci0; ci <= ci1; ci++) for (long cj = cj0; cj <= cj1; cj++) {
                Fire[] cellFires = FIRE_CELLS.computeIfAbsent(new FireKey(seed, stamp, k, ci, cj), key -> fireCell(seed, key.k(), key.ci(), key.cj(), mpb));
                for (Fire f : cellFires) {
                    double dx = Math.max(0, Math.abs(x0 + 8 - f.cx) - 8), dz = Math.max(0, Math.abs(z0 + 8 - f.cz) - 8);
                    if (dx * dx + dz * dz <= f.reach * f.reach) out.add(f);
                }
            }
        }
        return out;
    }

    /** Largest distance (blocks) from a class-k fire's centre to its outline: area cap 3 A_k, LB 3.5, warp, upslope stretch. */
    static double fireReach(int k, float mpb) {
        double area = 3 * A_K[k] * 1e4 / (mpb * mpb);
        return Math.sqrt(area * 3.5 / Math.PI) * 1.15 * 1.2 * 1.6 + 4;
    }

    /**
     * The fires of one lattice cell over the horizon: a Poisson number generated at the most fire-prone rate
     * ({@link #FRI_MIN}) and size share; each column then keeps a fire with probability
     * {@code (FRI_MIN / FRI) * share / maxShare}, so the point burn rate is exactly 1 / FRI there and one fire stays
     * one coherent fire across columns of the same regime.
     */
    private static Fire[] fireCell(long seed, int k, long ci, long cj, float mpb) {
        double reach = fireReach(k, mpb);
        long cell = Math.max(64, (long) Math.ceil(reach));
        double cellHa = cell * (double) cell * mpb * mpb / 1e4;
        double meanA = A_K[k] * (1 - Math.exp(-3));
        double lambda = cellHa * H * SHARE_MAX[k] / (FRI_MIN * meanA) / 0.92;   // /0.92: unburned islands
        long h0 = DHash.h(seed, S_FIRE + k, ci, cj);
        // Poisson by inversion (normal approximation for large means)
        int n;
        double u = DHash.u(h0, 0);
        if (lambda < 30) {
            double p = Math.exp(-lambda), cdf = p;
            n = 0;
            while (u > cdf && n < 500) {
                n++;
                p *= lambda / n;
                cdf += p;
            }
        } else {
            n = (int) Math.max(0, Math.round(lambda + Math.sqrt(lambda) * DHash.gauss(h0, 1)));
        }
        Fire[] out = new Fire[n];
        for (int i = 0; i < n; i++) {
            long h = DHash.h(seed, S_FIRE + k, ci, cj, i + 1);
            Fire f = new Fire();
            f.key = h;
            f.k = k;
            f.cx = (ci + DHash.u(h, 0)) * cell;
            f.cz = (cj + DHash.u(h, 1)) * cell;
            f.age = (int) (H * DHash.u(h, 2));
            double areaHa = A_K[k] * Math.min(3, -Math.log(Math.max(1e-9, DHash.u(h, 3))));
            double area = areaHa * 1e4 / (mpb * mpb);
            double lb = 1.5 + 2 * DHash.u(h, 4);
            f.a = Math.sqrt(area * lb / Math.PI);
            f.b = f.a / lb;
            f.axis = WindField.dirAt(seed, f.cx, f.cz) + Math.toRadians(25) * (2 * DHash.u(h, 5) - 1);
            f.ca = Math.cos(f.axis);
            f.sa = Math.sin(f.axis);
            f.acc = DHash.u(h, 6);
            f.sev = DHash.u(h, 7);
            f.reach = f.a * 1.15 * 1.2 * 1.6 + 4;
            out[i] = f;
        }
        return out;
    }

    private static Fire youngestFire(Ctx cx, int ri, int rj, int wi, int wj, double dith) {
        Window win = cx.win;
        int k = rj * ROI + ri;
        double x = cx.wx(ri) + 0.5, z = cx.wz(rj) + 0.5;
        double gx = cx.cgx[k], gz = cx.cgz[k], sc = hyp(gx, gz);
        double stretch = 1 + 0.6 * Math.min(1, sc * sc);
        double[] keep = new double[6];
        for (int c = 0; c < 6; c++) keep[c] = FRI_MIN * 1e-6 * win.reg(Window.C_RS0 + c, wi, wj) / SHARE_MAX[c] * dith;
        for (Fire f : cx.fires) {   // sorted youngest first: the first fire that covers the column wins
            if (f.acc >= keep[f.k]) continue;
            double dx = x - f.cx, dz = z - f.cz;
            if (dx * dx + dz * dz > f.reach * f.reach) continue;
            double u = dx * f.ca + dz * f.sa, v = -dx * f.sa + dz * f.ca;
            // head downwind (ignition behind the centre), outline stretched uphill
            double ua = u / (f.a * (u > 0 ? 1.15 : 0.85)), vb = v / f.b;
            double r2 = ua * ua + vb * vb;
            if (sc > 0.05) {
                double up = -(dx * (-gx / sc) + dz * (-gz / sc));   // > 0 when the column lies uphill of the centre
                if (up > 0) r2 /= stretch * stretch;
            }
            if (r2 >= 1.3225) continue;
            if (r2 > 0.7225) {
                double edge = 1 + 0.15 * DHash.noise(cx.seed, S_FIRE ^ f.key, x, z, Math.max(6, f.b * 0.3));
                if (r2 >= edge * edge) continue;
            }
            return f;
        }
        return null;
    }

    /** Unburned islands inside fires (about 8 %), more in hollows and on north-facing slopes. */
    private static boolean island(Ctx cx, int ri, int rj) {
        int k = rj * ROI + ri;
        double x = cx.wx(ri), z = cx.wz(rj);
        double n = 0.65 * DHash.noise(cx.seed, S_ISLAND, x, z, 60 / cx.mpb) + 0.35 * DHash.noise(cx.seed, S_ISLAND + 1, x, z, 25 / cx.mpb);
        double sc = hyp(cx.cgx[k], cx.cgz[k]);
        double north = sc > 0.05 ? Math.max(0, cx.cgz[k] / sc) * Math.min(1, sc / 0.3) : 0;   // downslope towards -Z
        double hollow = Math.max(0, Math.min(1, cx.hol[k] / 2));
        return n > 0.5 - 0.15 * hollow - 0.12 * north;
    }

    /** River and lake columns and a 3-block riparian strip stop fires. */
    private static boolean nearWater(Window win, int wi, int wj) {
        if (!win.anyWater) return false;
        for (int dj = -3; dj <= 3; dj++) for (int di = -3; di <= 3; di++) if (win.water[(wj + dj) * W + wi + di]) return true;
        return false;
    }
}
