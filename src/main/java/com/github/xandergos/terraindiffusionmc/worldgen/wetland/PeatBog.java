package com.github.xandergos.terraindiffusionmc.worldgen.wetland;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.periglacial.ColdTerrain;
import com.github.xandergos.terraindiffusionmc.worldgen.periglacial.PatternTemplates;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Peat bogs: the shape of raised bogs and the surface pattern of raised and string bogs, pure functions of world
 * position, the seed and the terrain ({@link ColdTerrain}), seamless across chunks.
 *
 * <p><b>Raised bogs: Ingram's (1982) groundwater mound.</b> A raised bog is the water table of its own peat: rain
 * recharges the catotelm at a rate {@code U}, the water seeps out to the bounding drains (laggs, streams) through
 * peat of hydraulic conductivity {@code K}, and the peat surface follows the mound. Under the Dupuit-Forchheimer
 * assumptions the mound between drains {@code 2L} apart is the hemi-ellipse
 * <pre>   h(x)^2 = (U/K) (L^2 - x^2),  i.e.  h = H sqrt(1 - (x/L)^2),  H = L sqrt(U/K)   </pre>
 * Here the bog is the flat, undrained part of a raised-bog biome (peat bog, black-spruce muskeg) on a lattice of
 * {@link #G_METRES} m; rivers, lakes, slopes and other biomes are its drains. With {@code d} the distance to the
 * nearest drain and {@code L} the half-width (the largest {@code d} within reach), the height above the margin is
 * {@code h = sqrt((U/K)(2 L d - d^2))}, Ingram's ellipse in the coordinate {@code x = L - d} (exact for a strip
 * bog; a round bog of the same width is lower by up to 1/sqrt 2 in the exact solution). {@code U} is the
 * climatic water surplus ({@code P - 20 (T + 7)} mm, the Koppen dryness threshold) of which a share
 * {@link #CATOTELM_SHARE} reaches the catotelm (most leaves through the acrotelm), and {@code K} is a catotelm
 * conductivity ({@link #K_M_PER_YEAR}); half-widths are capped at {@link #L_MAX} m (larger mires are complexes of
 * domes divided by streams). A 1 km wide bog in a surplus of 400 mm then rises about 6 m, as real raised bogs do
 * (3-8 m over 0.5-2 km).
 *
 * <p><b>Surface pattern.</b> The hummock-hollow maze and the strings and flarks across the slope come from
 * {@link MirePatternModel} templates. On a raised bog the strings follow the contours of the dome (the
 * concentric pool systems of the crown) and the pools sit on the crown; the steeper margin (the rand) is drier
 * and carries trees. On a string bog (aapa mire) the strings lie across the ground's fall line, with water in
 * the flarks between them; on level parts they become the maze.
 */
public final class PeatBog {
    private PeatBog() {
    }

    /** Mire types. */
    public static final byte NO_MIRE = 0, RAISED = 1, STRING = 2;
    /** Surface codes. */
    public static final byte NONE = 0, POOL = 1, HOLLOW = 2, LAWN = 3, HUMMOCK = 4, RAND = 5;

    /** Lattice spacing (m) of the mire mask, the model's 30 m pixel. */
    static final double G_METRES = 30.0;
    /** Largest half-width of one dome (m). */
    static final double L_MAX = 600.0;
    /** Share of the water surplus that recharges the catotelm, and catotelm conductivity (m/yr, 1.5e-6 m/s). */
    static final double CATOTELM_SHARE = 0.02, K_M_PER_YEAR = 47.0;
    /** Nodes per region side. */
    static final int RN = 32;

    /** A cached region of the mire lattice. */
    static final class Region {
        final int i0, j0, gBlocks;
        final double mpb;
        final long seed;
        /** (RN+1)^2 nodes: type, dome height (m), distance to the margin (m), half-width (m). */
        final byte[] type;
        final float[] h, d, l;

        Region(int i0, int j0, int gBlocks, double mpb, long seed) {
            this.i0 = i0;
            this.j0 = j0;
            this.gBlocks = gBlocks;
            this.mpb = mpb;
            this.seed = seed;
            int n = (RN + 1) * (RN + 1);
            type = new byte[n];
            h = new float[n];
            d = new float[n];
            l = new float[n];
        }
    }

    private static final ConcurrentHashMap<Long, Region> CACHE = WorldCaches.kept(new ConcurrentHashMap<>());

    /** Lattice spacing in blocks at a scale. */
    static int gBlocks(double mpb) {
        return Math.max(4, (int) Math.round(G_METRES / mpb));
    }

    /** Mire type of a lattice node, from the terrain. */
    static byte nodeType(ColdTerrain t, int x, int z, int g, double mpb) {
        TDBiome b = t.biome(x, z);
        if (b == null) return NO_MIRE;
        byte kind = switch (b) {
            case PEAT_BOG, BLACK_SPRUCE_MUSKEG -> RAISED;
            case STRING_BOG -> STRING;
            default -> NO_MIRE;
        };
        if (kind == NO_MIRE || t.water(x, z)) return NO_MIRE;
        float hE = t.heightM(x + g, z), hW = t.heightM(x - g, z), hS = t.heightM(x, z + g), hN = t.heightM(x, z - g);
        if (Float.isNaN(hE + hW + hS + hN)) return NO_MIRE;
        double slope = Math.hypot(hE - hW, hS - hN) / (2 * g * mpb);
        if (slope > (kind == RAISED ? 0.02 : 0.05)) return NO_MIRE;
        return kind;
    }

    /** The region holding lattice node (i, j), computed on a miss. */
    static Region region(ColdTerrain t, int i, int j) {
        double mpb = t.metresPerBlock();
        long seed = t.seed();
        int g = gBlocks(mpb);
        int ri = Math.floorDiv(i, RN), rj = Math.floorDiv(j, RN);
        long key = (((long) ri) << 32) ^ (rj & 0xffffffffL);
        Region r = CACHE.get(key);
        if (r != null && r.mpb == mpb && r.seed == seed && r.gBlocks == g) return r;
        int world = WorldCaches.number();
        r = compute(t, ri * RN, rj * RN, g, mpb, seed);
        if (CACHE.size() > 512) CACHE.clear();
        WorldCaches.put(CACHE, key, r, world);
        return r;
    }

    /** Computes a region: mask with a halo, distance to the margin, half-width and Ingram's dome. */
    static Region compute(ColdTerrain t, int i0, int j0, int g, double mpb, long seed) {
        Region reg = new Region(i0, j0, g, mpb, seed);
        double gm = g * mpb;
        int R = (int) Math.ceil(L_MAX / gm) + 1;          // reach of d and of the half-width search, nodes
        int halo = 2 * R;
        int W = RN + 1 + 2 * halo;
        byte[] mask = new byte[W * W];
        boolean any = false;
        // only regions near a bog biome are worth the halo
        for (int j = 0; j <= RN && !any; j++)
            for (int i = 0; i <= RN && !any; i++) {
                TDBiome b = t.biome((i0 + i) * g, (j0 + j) * g);
                any = b == TDBiome.PEAT_BOG || b == TDBiome.BLACK_SPRUCE_MUSKEG || b == TDBiome.STRING_BOG;
            }
        if (!any) return reg;
        for (int j = 0; j < W; j++)
            for (int i = 0; i < W; i++)
                mask[j * W + i] = nodeType(t, (i0 - halo + i) * g, (j0 - halo + j) * g, g, mpb);
        // distance (m) to the nearest node that is not the same mire, over the inner region and a reach R around
        int D = RN + 1 + 2 * R;
        float[] dist = new float[D * D];
        for (int j = 0; j < D; j++) {
            for (int i = 0; i < D; i++) {
                int mi = i + R, mj = j + R;   // mask index of this node (halo = 2R)
                byte k = mask[mj * W + mi];
                if (k == NO_MIRE) {
                    dist[j * D + i] = 0f;
                    continue;
                }
                int best = R * R + 1;
                for (int oj = -R; oj <= R; oj++) {
                    for (int oi = -R; oi <= R; oi++) {
                        int q = oi * oi + oj * oj;
                        if (q >= best) continue;
                        if (mask[(mj + oj) * W + mi + oi] != k) best = q;
                    }
                }
                // the margin lies half a node beyond the last mire node
                dist[j * D + i] = (float) Math.max(0.0, Math.min(L_MAX, Math.sqrt(best) * gm - 0.5 * gm));
            }
        }
        // climate of the region (smooth at this scale): the catotelm recharge U over K
        float[] clim = new float[3];
        double uk = 0;
        if (t.climate((i0 + RN / 2) * g, (j0 + RN / 2) * g, clim)) {
            double surplus = Math.max(0.0, clim[2] - 20.0 * (clim[0] + 7.0)) / 1000.0;   // m per year
            uk = CATOTELM_SHARE * surplus / K_M_PER_YEAR;
        }
        for (int j = 0; j <= RN; j++) {
            for (int i = 0; i <= RN; i++) {
                int mi = i + halo, mj = j + halo, di = i + R, dj = j + R;
                byte k = mask[mj * W + mi];
                int o = j * (RN + 1) + i;
                reg.type[o] = k;
                if (k == NO_MIRE) continue;
                float d = dist[dj * D + di];
                // half-width: the largest distance to the margin within reach (the crest of this dome)
                float L = d;
                for (int oj = -R; oj <= R; oj++) {
                    for (int oi = -R; oi <= R; oi++) {
                        if (oi * oi + oj * oj > R * R) continue;
                        if (mask[(mj + oj) * W + mi + oi] != k) continue;
                        L = Math.max(L, dist[(dj + oj) * D + di + oi]);
                    }
                }
                reg.d[o] = d;
                reg.l[o] = L;
                if (k == RAISED) reg.h[o] = (float) Math.sqrt(Math.max(0.0, uk * (2.0 * L * d - (double) d * d)));
            }
        }
        return reg;
    }

    /** The mire at one column. */
    public static final class Column {
        public byte type;
        /** Dome height above the margin (m); distance to the margin and half-width (m). */
        public float h, d, l;
        /** Dome gradient (m per m). */
        public float gx, gz;
    }

    /** Fills {@code c} for column (x, z) (bilinear between lattice nodes; the type of the nearest node). */
    public static void column(ColdTerrain t, int x, int z, Column c) {
        double mpb = t.metresPerBlock();
        int g = gBlocks(mpb);
        int i = Math.floorDiv(x, g), j = Math.floorDiv(z, g);
        Region r = region(t, i, j);
        int li = i - r.i0, lj = j - r.j0;
        float tx = (x - i * g) / (float) g, tz = (z - j * g) / (float) g;
        int o00 = lj * (RN + 1) + li, o10 = o00 + 1, o01 = o00 + RN + 1, o11 = o01 + 1;
        float w00 = (1 - tx) * (1 - tz), w10 = tx * (1 - tz), w01 = (1 - tx) * tz, w11 = tx * tz;
        // in the mire where the interpolated membership passes one half (smooth margins, not node steps); the type
        // of the most weighted mire node
        float mem = (r.type[o00] != NO_MIRE ? w00 : 0) + (r.type[o10] != NO_MIRE ? w10 : 0)
                + (r.type[o01] != NO_MIRE ? w01 : 0) + (r.type[o11] != NO_MIRE ? w11 : 0);
        byte ty = NO_MIRE;
        float bw = -1;
        int[] os = {o00, o10, o01, o11};
        float[] ws = {w00, w10, w01, w11};
        for (int q = 0; q < 4; q++) {
            if (r.type[os[q]] != NO_MIRE && ws[q] > bw) {
                bw = ws[q];
                ty = r.type[os[q]];
            }
        }
        c.type = mem >= 0.5f ? ty : NO_MIRE;
        c.h = w00 * r.h[o00] + w10 * r.h[o10] + w01 * r.h[o01] + w11 * r.h[o11];
        c.d = w00 * r.d[o00] + w10 * r.d[o10] + w01 * r.d[o01] + w11 * r.d[o11];
        c.l = w00 * r.l[o00] + w10 * r.l[o10] + w01 * r.l[o01] + w11 * r.l[o11];
        float gm = (float) (g * mpb);
        c.gx = ((1 - tz) * (r.h[o10] - r.h[o00]) + tz * (r.h[o11] - r.h[o01])) / gm;
        c.gz = ((1 - tx) * (r.h[o01] - r.h[o00]) + tx * (r.h[o11] - r.h[o10])) / gm;
    }

    // ---- surface pattern -------------------------------------------------------------------------------------

    /** Template lookups at one scale and seed. */
    static final class Sampler {
        final PatternTemplates.Template maze, strings;
        final double cMaze, cStr;
        final double ou, ow, ou2, ow2;

        Sampler(double mpb, long seed) {
            maze = PatternTemplates.get(PatternTemplates.Kind.MIRE_MAZE);
            strings = PatternTemplates.get(PatternTemplates.Kind.MIRE_STRINGS);
            cMaze = maze.lambdaCells / Math.max(3.0, PatternTemplates.Kind.MIRE_MAZE.metres / mpb);
            cStr = strings.lambdaCells / Math.max(3.0, PatternTemplates.Kind.MIRE_STRINGS.metres / mpb);
            ou = 128.0 * u01(mix(seed ^ 0x3A11L));
            ow = 128.0 * u01(mix(seed ^ 0x3A12L));
            ou2 = 128.0 * u01(mix(seed ^ 0x3A13L));
            ow2 = 128.0 * u01(mix(seed ^ 0x3A14L));
        }

        float maze(int x, int z) {
            return maze.at(x * cMaze + ou, z * cMaze + ow);
        }

        /** Strings across the flow (fx, fz), quantised to eight directions so equal neighbours join seamlessly. */
        float strings(int x, int z, float fx, float fz) {
            double q = Math.round(Math.atan2(fz, fx) / (Math.PI / 4)) * (Math.PI / 4);
            double ex = Math.cos(q), ez = Math.sin(q);
            return strings.at((x * -ez + z * ex) * cStr + ou2, (x * ex + z * ez) * cStr + ow2);
        }

        /**
         * Strings along the contours of a dome: the coordinate across them is the distance to the margin (smooth),
         * the one along them the position across the quantised gradient.
         */
        float contourStrings(int x, int z, float dBlocks, float fx, float fz) {
            double q = Math.round(Math.atan2(fz, fx) / (Math.PI / 4)) * (Math.PI / 4);
            double ex = Math.cos(q), ez = Math.sin(q);
            return strings.at((x * -ez + z * ex) * cStr + ou2, -dBlocks * cStr + ow2);
        }
    }

    private static volatile Sampler sampler;
    private static volatile double samplerMpb;
    private static volatile long samplerSeed;

    static Sampler sampler(double mpb, long seed) {
        Sampler s = sampler;
        if (s == null || samplerMpb != mpb || samplerSeed != seed) {
            s = new Sampler(mpb, seed);
            samplerMpb = mpb;
            samplerSeed = seed;
            sampler = s;
        }
        return s;
    }

    /**
     * Surface code of a mire column. {@code fallX, fallZ, slope}: the ground's fall line and gradient (string
     * bogs). Codes: pools and flarks, wet hollows, Sphagnum lawns, hummocks and strings, the drier rand.
     */
    public static byte surface(ColdTerrain t, int x, int z, Column c, float fallX, float fallZ, float slope) {
        if (c.type == NO_MIRE) return NONE;
        double mpb = t.metresPerBlock();
        Sampler s = sampler(mpb, t.seed());
        if (c.type == RAISED) {
            float rel = c.l > 0 ? c.d / c.l : 0f;
            if (rel < 0.15f && c.l > 90f) return RAND;
            float grad = (float) Math.hypot(c.gx, c.gz);
            float sw = smooth(grad, 0.002f, 0.008f);
            float m = s.maze(x, z);
            if (sw > 0f) {
                float st = s.contourStrings(x, z, (float) (c.d / mpb), -c.gx, -c.gz);
                m = (1 - sw) * m + sw * st;
            }
            // template values are cover fractions: hummocks ~30 %, lawns ~30 %, hollows, and pools on the crown
            if (m > 0.70f) return HUMMOCK;
            if (m > 0.40f) return LAWN;
            if (m > 0.22f) return HOLLOW;
            return rel > 0.35f ? POOL : HOLLOW;
        }
        float sw = smooth(slope, 0.002f, 0.006f);
        float m = s.maze(x, z);
        if (sw > 0f) m = (1 - sw) * m + sw * s.strings(x, z, fallX, fallZ);
        // strings ~30 % of the area, lawns, and flarks (water where the mire is not at its very edge)
        if (m > 0.70f) return HUMMOCK;
        if (m > 0.45f) return LAWN;
        if (m > 0.35f) return HOLLOW;
        return c.d > 20f ? POOL : HOLLOW;
    }

    /** Whether the peat-bog patterns replace the old noise pools of a biome. */
    public static boolean replacesPools(String biomePath) {
        return switch (biomePath) {
            case "peat_bog", "string_bog", "black_spruce_muskeg" -> true;
            default -> false;
        };
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    static float smooth(float v, float lo, float hi) {
        float t = Math.max(0f, Math.min(1f, (v - lo) / (hi - lo)));
        return t * t * (3 - 2 * t);
    }

    static long mix(long h) {
        h = (h ^ (h >>> 33)) * 0xff51afd7ed558ccdL;
        h = (h ^ (h >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return h ^ (h >>> 33);
    }

    static float u01(long h) {
        return (h >>> 40) / (float) (1L << 24);
    }
}
