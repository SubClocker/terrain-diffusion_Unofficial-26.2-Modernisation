package com.github.xandergos.terraindiffusionmc.worldgen.periglacial;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;

/**
 * Where cold ground is patterned and how: a pure function of world position, the seed and the terrain
 * ({@link ColdTerrain}), seamless across chunks.
 *
 * <ul>
 *   <li><b>Sorted patterned ground</b> (Kessler and Werner 2003, {@link SortedGroundModel}): where the ground
 *   freezes and thaws every year and is moist (mean annual air temperature below about +1 deg C, a thaw season,
 *   at least ~150 mm of precipitation) in the open biomes of the tundra, the polar deserts and above the
 *   treeline. The stone concentration of the regolith (rock province, a slowly varying share and the slope)
 *   picks the flat-ground pattern: stone islands, labyrinths, or soil circles inside stone borders; above about
 *   2-4 degrees they give way to stone stripes down the fall line, and above ~15 degrees the slope is scree or
 *   solifluction ground instead.</li>
 *   <li><b>Ice-wedge polygons</b> (Plug and Werner 2002, {@link IceWedgeModel}): on flat permafrost ground (mean
 *   annual air temperature below about -4.5 deg C, fading in from -3 deg C; Pewe 1966 gives -6 deg C for active
 *   wedges) of fine-grained lowlands; on the wet ones the polygon centres hold ponds (low-centred polygons).</li>
 * </ul>
 *
 * <p><b>Scale.</b> The templates are scaled from their emergent wavelength to the real one (sorted circles about
 * 3 m centre to centre, stripes 2 m, ice-wedge polygons 20 m across, at least {@link #MIN_WEDGE_BLOCKS} blocks) in
 * the world's metres per block. Sorted forms smaller than {@link #MIN_BLOCKS} blocks cannot be drawn in blocks;
 * they are drawn at that size, an exaggeration (x4 at 3.75 m per block), so the ground reads as a mosaic of stone
 * borders and fine centres a block or two wide.
 */
public final class PatternedGround {
    private PatternedGround() {
    }

    /** Surface codes of a column. */
    public static final byte NONE = 0, STONE = 1, FINE = 2, TROUGH = 3, RIM = 4, POND = 5;
    /** Smallest drawn wavelength (blocks). */
    static final double MIN_BLOCKS = 3.0;
    /** Smallest drawn mean ice-wedge polygon diameter (blocks): a one-block trough needs a few blocks of centre. */
    static final double MIN_WEDGE_BLOCKS = 6.0;
    /** Anchor cells for slope, aspect, wetness and stone supply (blocks). */
    static final int ANCHOR = 16;
    /** Spacing (blocks) of the patches that decorrelate the periodic sorted-ground templates. */
    static final int PATCH = 40;

    // ---- biome affinities -------------------------------------------------------------------------------

    /** How readily the biome's ground sorts (0..1): open, stony, cold ground. */
    static float sortedAffinity(TDBiome b) {
        if (b == null) return 0f;
        return switch (b) {
            case POLYGON_GROUND, ALPINE_FELLFIELD, POLAR_DESERT -> 1f;
            case HIGH_ARCTIC_TUNDRA -> 0.9f;
            case ALPINE_TUNDRA -> 0.45f;   // stone rings in closed turf; bare centres too make it fellfield (plants under half the ground)
            case NUNATAKS -> 0.7f;
            case AFROALPINE_MOORLAND -> 0.5f;   // needle-ice sorting, small
            case KOBRESIA_MEADOW, ALPINE_STEPPE, PUNA_DESERT, SHRUB_TUNDRA -> 0.4f;
            case DRY_VALLEY -> 0.3f;
            case TUSSOCK_TUNDRA, WET_SEDGE_TUNDRA -> 0.2f;
            default -> 0f;
        };
    }

    /** How readily the biome's ground forms ice-wedge (or sand-wedge) polygons (0..1): flat permafrost lowlands. */
    static float wedgeAffinity(TDBiome b) {
        if (b == null) return 0f;
        return switch (b) {
            case POLYGON_GROUND, WET_SEDGE_TUNDRA, DRY_VALLEY -> 1f;
            case HIGH_ARCTIC_TUNDRA -> 0.9f;
            case TUSSOCK_TUNDRA, POLAR_DESERT -> 0.8f;
            case SHRUB_TUNDRA -> 0.5f;
            case PALSA_MIRE, FOREST_TUNDRA -> 0.3f;
            case ALPINE_TUNDRA, ALPINE_FELLFIELD -> 0.2f;
            default -> 0f;
        };
    }

    /** Whether any biome could carry patterned ground (cheap pre-test). */
    public static boolean anyAffinity(TDBiome b) {
        return sortedAffinity(b) > 0f || wedgeAffinity(b) > 0f;
    }

    // ---- climate gates --------------------------------------------------------------------------------------

    /** Freeze-thaw sorting climate (0..1) from mean annual temperature, monthly sd and precipitation. */
    static float sortingClimate(float t, float sd, float p) {
        float warm = t + 1.414f * sd;   // warmest month of a sinusoidal year
        return (1f - smooth(t, -1f, 3f)) * smooth(warm, 0f, 4f) * smooth(p, 100f, 300f);
    }

    /** Permafrost cold enough for thermal-contraction cracking (0..1). */
    static float wedgeClimate(float t) {
        return 1f - smooth(t, -6f, -3f);
    }

    // ---- per-chunk plan -------------------------------------------------------------------------------------

    /** Inputs of one anchor cell. */
    static final class Anchor {
        float slope, fx, fz, wet, stone;
    }

    /** The plan of one chunk: a surface code per column ({@code codes[dz * 16 + dx]}), or null if none. */
    public static byte[] plan(ColdTerrain t, int cx, int cz) {
        float[] clim = new float[3];
        if (!t.climate(cx + 8, cz + 8, clim)) return null;
        float sortC = sortingClimate(clim[0], clim[1], clim[2]);
        float wedgeC = wedgeClimate(clim[0]);
        if (sortC <= 0.01f && wedgeC <= 0.01f) return null;
        // biome affinity per 4 x 4 cell (classifier biomes are smooth at that scale)
        float[] aS = new float[16], aW = new float[16];
        boolean any = false;
        for (int j = 0; j < 4; j++) {
            for (int i = 0; i < 4; i++) {
                TDBiome b = t.biome(cx + 4 * i + 2, cz + 4 * j + 2);
                aS[j * 4 + i] = sortedAffinity(b) * sortC;
                aW[j * 4 + i] = wedgeAffinity(b) * wedgeC;
                any |= aS[j * 4 + i] > 0.05f || aW[j * 4 + i] > 0.05f;
            }
        }
        if (!any) return null;
        double mpb = t.metresPerBlock();
        long seed = t.seed();
        // anchors: the chunk's own 16-block cell and its eight neighbours, centres at +8
        int ax0 = Math.floorDiv(cx, ANCHOR) - 1, az0 = Math.floorDiv(cz, ANCHOR) - 1;
        Anchor[] an = new Anchor[9];
        for (int j = 0; j < 3; j++)
            for (int i = 0; i < 3; i++) an[j * 3 + i] = anchor(t, (ax0 + i) * ANCHOR + ANCHOR / 2, (az0 + j) * ANCHOR + ANCHOR / 2, mpb, seed);

        Sampler s = new Sampler(mpb, seed);
        byte[] out = new byte[256];
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = cx + dx, z = cz + dz;
                // bilinear weights of the four anchors around the column
                float fxA = (float) ((x - ANCHOR / 2.0) / ANCHOR - ax0), fzA = (float) ((z - ANCHOR / 2.0) / ANCHOR - az0);
                int i0 = (int) Math.floor(fxA), j0 = (int) Math.floor(fzA);
                float tx = fxA - i0, tz = fzA - j0;
                Anchor a00 = an[j0 * 3 + i0], a10 = an[j0 * 3 + i0 + 1], a01 = an[(j0 + 1) * 3 + i0], a11 = an[(j0 + 1) * 3 + i0 + 1];
                float w00 = (1 - tx) * (1 - tz), w10 = tx * (1 - tz), w01 = (1 - tx) * tz, w11 = tx * tz;
                float slope = w00 * a00.slope + w10 * a10.slope + w01 * a01.slope + w11 * a11.slope;
                float stone = w00 * a00.stone + w10 * a10.stone + w01 * a01.stone + w11 * a11.stone;
                float wet = w00 * a00.wet + w10 * a10.wet + w01 * a01.wet + w11 * a11.wet;
                int k = (dz >> 2) * 4 + (dx >> 2);
                float strS = aS[k] * (1f - smooth(slope, 0.20f, 0.35f));
                float strW = aW[k] * (1f - smooth(slope, 0.03f, 0.06f)) * (1f - 0.6f * smooth(stone, 0.5f, 0.8f));
                byte code = NONE;
                if (strW > 0.15f && strW >= 0.8f * strS) {
                    // the trough is about a block wide (the columns within 0.45 block of the wedge), the rim the next
                    float dw = s.wedgeBlocks(x, z);
                    float half = 0.45f;
                    if (dw < half) code = TROUGH;
                    else if (dw < half + 1f && mpb < 2.0) code = RIM;   // rims are sub-block at coarser scales
                    else if (wet > 0.6f && dw > half + 1.4f && strW > 0.5f) code = POND;
                } else if (strS > 0.2f) {
                    // one pattern at a time (averaging two self-organised patterns gives neither): stripes above
                    // a gradient of 5 % (~3 degrees), along the fall line of the nearest anchor
                    float v;
                    if (slope > 0.05f) {
                        Anchor near = tx < 0.5f ? (tz < 0.5f ? a00 : a01) : (tz < 0.5f ? a10 : a11);
                        v = s.stripes(x, z, near);
                    } else {
                        v = s.flat(x, z, stone);
                    }
                    if (v > 1f - 0.5f * strS) code = STONE;
                    // bare fine centres where stone borders enclose them (circles, labyrinths); around stone islands
                    // the fine matrix keeps its cover
                    else if (strS > 0.45f && stone > 0.45f && v < 0.3f) code = FINE;
                }
                out[dz * 16 + dx] = code;
            }
        }
        return out;
    }

    /**
     * The ground's gradient around a chunk, from the anchors of the chunk's cell and its neighbours, interpolated
     * per column (so it varies smoothly across chunk borders).
     */
    public static final class Slopes {
        final int ax0, az0;
        final float[] gx = new float[9], gz = new float[9];

        Slopes(ColdTerrain t, int cx, int cz) {
            ax0 = Math.floorDiv(cx, ANCHOR) - 1;
            az0 = Math.floorDiv(cz, ANCHOR) - 1;
            double mpb = t.metresPerBlock();
            for (int j = 0; j < 3; j++) {
                for (int i = 0; i < 3; i++) {
                    Anchor a = anchor(t, (ax0 + i) * ANCHOR + ANCHOR / 2, (az0 + j) * ANCHOR + ANCHOR / 2, mpb, t.seed());
                    gx[j * 3 + i] = -a.fx * a.slope;
                    gz[j * 3 + i] = -a.fz * a.slope;
                }
            }
        }

        /** Writes the fall direction (x, z) and the gradient magnitude at column (x, z) of the chunk into out. */
        public void at(int x, int z, float[] out) {
            float fxA = (float) ((x - ANCHOR / 2.0) / ANCHOR - ax0), fzA = (float) ((z - ANCHOR / 2.0) / ANCHOR - az0);
            int i0 = Math.max(0, Math.min(1, (int) Math.floor(fxA))), j0 = Math.max(0, Math.min(1, (int) Math.floor(fzA)));
            float tx = fxA - i0, tz = fzA - j0;
            int o = j0 * 3 + i0;
            float w00 = (1 - tx) * (1 - tz), w10 = tx * (1 - tz), w01 = (1 - tx) * tz, w11 = tx * tz;
            float x1 = w00 * gx[o] + w10 * gx[o + 1] + w01 * gx[o + 3] + w11 * gx[o + 4];
            float z1 = w00 * gz[o] + w10 * gz[o + 1] + w01 * gz[o + 3] + w11 * gz[o + 4];
            float m = (float) Math.hypot(x1, z1);
            out[0] = m > 1e-6f ? -x1 / m : 0f;
            out[1] = m > 1e-6f ? -z1 / m : 1f;
            out[2] = m;
        }
    }

    /** The ground's gradient around the chunk at (cx, cz). */
    public static Slopes slopes(ColdTerrain t, int cx, int cz) {
        return new Slopes(t, cx, cz);
    }

    /** Slope, fall direction, wetness and stone supply at an anchor centre. */
    static Anchor anchor(ColdTerrain t, int x, int z, double mpb, long seed) {
        Anchor a = new Anchor();
        int r = 12;
        float hE = t.heightM(x + r, z), hW = t.heightM(x - r, z), hS = t.heightM(x, z + r), hN = t.heightM(x, z - r);
        float h0 = t.heightM(x, z);
        if (Float.isNaN(hE + hW + hS + hN + h0)) {
            a.stone = 0.5f;
            return a;
        }
        float gx = (float) ((hE - hW) / (2 * r * mpb)), gz = (float) ((hS - hN) / (2 * r * mpb));
        a.slope = (float) Math.hypot(gx, gz);
        if (a.slope > 1e-4f) {
            a.fx = -gx / a.slope;
            a.fz = -gz / a.slope;
        } else {
            a.fx = 0;
            a.fz = 1;
        }
        // topographic position on a ring of ~60 m: hollows are wet (TODO: the topographic wetness index of
        // FloraFields once the soil-wetness work is merged)
        int rr = Math.max(3, (int) Math.round(60.0 / mpb));
        float m = 0;
        int n = 0;
        for (int k = 0; k < 8; k++) {
            double ang = k * Math.PI / 4;
            float h = t.heightM(x + (int) Math.round(rr * Math.cos(ang)), z + (int) Math.round(rr * Math.sin(ang)));
            if (!Float.isNaN(h)) {
                m += h;
                n++;
            }
        }
        float tpi = n == 0 ? 0f : h0 - m / n;
        a.wet = (1f - smooth(tpi, -1.5f, 1.0f)) * (1f - smooth(a.slope, 0.01f, 0.04f));
        // stone supply: the rock province, a share that varies over a few hundred metres, more on slopes
        BiomeClassifier.Province prov = RockCountry.at(x * mpb, Float.isNaN(h0) ? 0 : h0, z * mpb);
        float base = switch (prov) {
            case GRANITE, VOLCANIC -> 0.62f;
            case ORDINARY -> 0.5f;
            case SANDSTONE, LIMESTONE -> 0.42f;
            case SOFT_SEDIMENT -> 0.3f;
        };
        float vary = 0.45f * (valueNoise(seed, x * mpb / 350.0, z * mpb / 350.0, 0x51) - 0.5f);
        a.stone = clamp(base + vary + 0.6f * Math.min(0.25f, a.slope), 0f, 1f);
        return a;
    }

    /** Template lookups at one world scale and seed. */
    static final class Sampler {
        final double mpb;
        final long seed;
        final PatternTemplates.Template isl, lab, cir, str, wed;
        final double cIsl, cLab, cCir, cStr, cWed;
        final double[] off = new double[2];

        Sampler(double mpb, long seed) {
            this.mpb = mpb;
            this.seed = seed;
            isl = PatternTemplates.get(PatternTemplates.Kind.SORTED_ISLANDS);
            lab = PatternTemplates.get(PatternTemplates.Kind.SORTED_LABYRINTH);
            cir = PatternTemplates.get(PatternTemplates.Kind.SORTED_CIRCLES);
            str = PatternTemplates.get(PatternTemplates.Kind.SORTED_STRIPES);
            wed = PatternTemplates.get(PatternTemplates.Kind.ICE_WEDGE);
            cIsl = cellsPerBlock(isl, PatternTemplates.Kind.SORTED_ISLANDS);
            cLab = cellsPerBlock(lab, PatternTemplates.Kind.SORTED_LABYRINTH);
            cCir = cellsPerBlock(cir, PatternTemplates.Kind.SORTED_CIRCLES);
            cStr = cellsPerBlock(str, PatternTemplates.Kind.SORTED_STRIPES);
            cWed = wed.lambdaCells / Math.max(MIN_WEDGE_BLOCKS, PatternTemplates.Kind.ICE_WEDGE.metres / mpb);
            for (int i = 0; i < off.length; i++) off[i] = 128.0 * u01(mix(seed ^ (0x7F4A7C15L * (i + 1))));
        }

        double cellsPerBlock(PatternTemplates.Template t, PatternTemplates.Kind k) {
            double blocks = Math.max(MIN_BLOCKS, k.metres / mpb);
            return t.lambdaCells / blocks;
        }

        /**
         * The patch of a column: the nearest of the jittered points of a {@link #PATCH}-block lattice. Each patch
         * samples the (periodic) sorted templates at its own offset and orientation, so that their period (some 20 to
         * 70 blocks) does not show as wallpaper; patch borders are seams like those between pattern types, which
         * the busy block mosaic hides.
         */
        long patch(int x, int z) {
            int pi = Math.floorDiv(x, PATCH), pj = Math.floorDiv(z, PATCH);
            long best = 0;
            double bd = Double.MAX_VALUE;
            for (int j = pj - 1; j <= pj + 1; j++) {
                for (int i = pi - 1; i <= pi + 1; i++) {
                    double px = (i + hash2(seed, i, j, 0x5A1)) * PATCH, pz = (j + hash2(seed, i, j, 0x5A2)) * PATCH;
                    double d = (px - x) * (px - x) + (pz - z) * (pz - z);
                    if (d < bd) {
                        bd = d;
                        best = mix(seed ^ (i * 0x9E3779B97F4A7C15L) ^ (j * 0xC2B2AE3D27D4EB4FL) ^ 0x7A7CL);
                    }
                }
            }
            return best;
        }

        /** Flat-ground stone concentration: stone islands, labyrinths or circles, by the stone supply. */
        float flat(int x, int z, float stone) {
            long p = patch(x, z);
            // one of the eight symmetries of the square lattice, and an offset
            int sym = (int) (p & 7);
            int a = (sym & 1) == 0 ? x : z, b = (sym & 1) == 0 ? z : x;
            if ((sym & 2) != 0) a = -a;
            if ((sym & 4) != 0) b = -b;
            double ou = 128.0 * u01(p), ow = 128.0 * u01(mix(p));
            if (stone < 0.4f) return isl.at(a * cIsl + ou, b * cIsl + ow);
            if (stone < 0.55f) return lab.at(a * cLab + ou, b * cLab + ow);
            return cir.at(a * cCir + ou, b * cCir + ow);
        }

        /** Stripes along the anchor's fall line (quantised to eight directions, so equal anchors join seamlessly). */
        float stripes(int x, int z, Anchor an) {
            double ang = Math.atan2(an.fz, an.fx);
            double q = Math.round(ang / (Math.PI / 4)) * (Math.PI / 4);
            double fx = Math.cos(q), fz = Math.sin(q);
            long p = patch(x, z);
            double u = (x * -fz + z * fx) * cStr + 128.0 * u01(p), w = (x * fx + z * fz) * cStr + 128.0 * u01(mix(p));
            return str.at(u, w);
        }

        /**
         * Distance from the column to the nearest ice wedge, in blocks (the template's distance field scaled). The
         * scale is constant: a scale that varied with position would multiply the (large) world coordinates and
         * scramble the network; the template's own spread of polygon sizes (about x0.5 to x2 of the mean) gives the
         * variety.
         */
        float wedgeBlocks(int x, int z) {
            return (float) (wed.at(x * cWed + off[0], z * cWed + off[1]) * PatternTemplates.WEDGE_DIST / cWed);
        }
    }

    // ---- ground ice for the soil profile ---------------------------------------------------------------------

    private static volatile Sampler shared;

    /**
     * Whether (x, z) lies on an ice wedge of the polygon network (the same network the surface troughs follow), for
     * the permafrost soil profile.
     */
    public static boolean onIceWedge(int x, int z, double mpb, long seed) {
        Sampler s = shared;
        if (s == null || s.mpb != mpb || s.seed != seed) shared = s = new Sampler(mpb, seed);
        return s.wedgeBlocks(x, z) < 0.5f;
    }

    // ---- small helpers --------------------------------------------------------------------------------------

    static float smooth(float v, float lo, float hi) {
        float t = clamp((v - lo) / (hi - lo), 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    static long mix(long h) {
        h = (h ^ (h >>> 33)) * 0xff51afd7ed558ccdL;
        h = (h ^ (h >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return h ^ (h >>> 33);
    }

    static float u01(long h) {
        return (h >>> 40) / (float) (1L << 24);
    }

    static float hash2(long seed, long i, long j, int salt) {
        return u01(mix(seed ^ (i * 0x9E3779B97F4A7C15L) ^ (j * 0xC2B2AE3D27D4EB4FL) ^ (salt * 0x165667B19E3779F9L)));
    }

    /** Smooth value noise (0..1) on a unit lattice. */
    static float valueNoise(long seed, double fx, double fz, int salt) {
        long ix = (long) Math.floor(fx), iz = (long) Math.floor(fz);
        float tx = (float) (fx - ix), tz = (float) (fz - iz);
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        float a = hash2(seed, ix, iz, salt), b = hash2(seed, ix + 1, iz, salt);
        float c = hash2(seed, ix, iz + 1, salt), d = hash2(seed, ix + 1, iz + 1, salt);
        float top = a + (b - a) * tx, bot = c + (d - c) * tx;
        return top + (bot - top) * tz;
    }
}
