package com.github.xandergos.terraindiffusionmc.worldgen.soil;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The soil profile of one column: order, horizons (the solum, each horizon at least one block, at
 * most three), the regolith below at its true thickness, and a rubbly transition into the strata.
 * A pure function of world position, the world seed and the terrain tiles; the biome comes from the
 * surface rule that asks (the biome the column's ground was given).
 *
 * <p>Depth {@code k} counts blocks below the column's top block (k = 0). {@link #blockAt} returns
 * null where the profile says rock, so the strata rule (with its ores) shows there.
 *
 * <p>No falling block is ever placed below the top: caves and river carving cut under the ground
 * after the surface rules run, so sand and gravel look-alikes that hold (sandstone, tuff) stand in.
 */
public final class SoilColumn {
    // ---- inputs ----
    final int x, z;
    /** Block y of the column's top block, set by the first top-layer call of the pass. */
    int topY = Integer.MIN_VALUE;
    /** True once a biome layer that is not generic soil was seen: the biome keeps its own ground here. */
    boolean foreign;
    /** True once the under layer was asked (the ground is gentle enough to hold soil). */
    boolean underSeen;

    // ---- profile ----
    SoilOrder order = SoilOrder.NONE;
    SoilCatalogue.Entry entry;
    int solum, regolith;
    boolean granite, limestone, humid, wetPeat, ice;
    long seed;
    float metres;

    SoilColumn(int x, int z) {
        this.x = x;
        this.z = z;
    }

    // -------------------------------------------------------------------------------------------
    // Building
    // -------------------------------------------------------------------------------------------

    /** Decides the order and thicknesses for a column whose biome entry is {@code e}. */
    void build(SoilCatalogue.Entry e, SoilLattice.Values v) {
        entry = e;
        seed = LocalTerrainProvider.getSeed();
        if (e == null || e.order() == SoilOrder.NONE) {
            order = SoilOrder.NONE;
            return;
        }
        double res = SoilInputs.metresPerBlock();
        float ground = WorldRock.history() ? SoilInputs.heightM(x, z) : 0f;
        BiomeClassifier.Province prov = RockCountry.at(x * res, Float.isNaN(ground) ? 0f : ground, z * res);
        granite = prov == BiomeClassifier.Province.GRANITE;
        limestone = prov == BiomeClassifier.Province.LIMESTONE;
        humid = e.humid();
        SoilOrder o = e.order();
        boolean zonal = true;

        // parent rock
        if ((prov == BiomeClassifier.Province.VOLCANIC || v.volcanic > 0.5f) && humid
                && (o == SoilOrder.FERRALSOL || o == SoilOrder.ACRISOL || o == SoilOrder.CAMBISOL
                || o == SoilOrder.PODZOL || o == SoilOrder.CHERNOZEM)) {
            o = SoilOrder.ANDOSOL;
        } else if (limestone && (o == SoilOrder.CAMBISOL || o == SoilOrder.KASTANOZEM || o == SoilOrder.CHERNOZEM)) {
            o = e.mediterranean() ? SoilOrder.TERRA_ROSSA : SoilOrder.RENDZINA;
        }
        // permafrost by the climate where a climate model gives one
        float tAnn = SoilInputs.annualMeanTempC(x, z);
        if (!Float.isNaN(tAnn)) {
            if (tAnn <= -2f && (o == SoilOrder.PODZOL || o == SoilOrder.CAMBISOL || o == SoilOrder.HISTOSOL)) o = SoilOrder.CRYOSOL;
            else if (tAnn > -2f && o == SoilOrder.CRYOSOL) o = SoilOrder.PODZOL;
        }
        boolean fresh = SoilInputs.freshlyDeglaciated(x, z);
        if (fresh && o == SoilOrder.PODZOL) o = SoilOrder.LEPTOSOL;

        // drainage: floodplain alluvium, then gley and peat in wet hollows
        float handM = v.hand * (float) res;
        boolean flood = v.hand <= 1f + 1.5f / (float) res && v.dist <= 24f;
        if (flood && o != SoilOrder.CRYOSOL && o != SoilOrder.HISTOSOL) {
            o = SoilOrder.FLUVISOL;
            zonal = false;
        } else {
            // saturation (TOPMODEL): ground whose wetness index ln(a / tan b) is high, or that stands little above water
            float w = 0.75f * smooth(v.twi, TWI_WET_LO, TWI_WET_HI)
                    + 0.4f * (1f - smooth(handM, 1f, 6f)) + (o.arid || !humid ? -0.6f : 0.2f);
            if (w > 0.65f && humid && o != SoilOrder.HISTOSOL && o != SoilOrder.GLEYSOL && o != SoilOrder.CRYOSOL) {
                o = w > 0.85f && e.cold() ? SoilOrder.HISTOSOL : SoilOrder.GLEYSOL;
                zonal = false;
            }
            wetPeat = o == SoilOrder.CRYOSOL && w > 0.6f;
        }
        order = o;

        // regolith thickness: soil production and hillslope transport (see regolith()), scaled to the zone, capped
        float zone = zonal ? v.zone : Math.max(v.zone, o.zoneMetres);
        if (o == SoilOrder.ANDOSOL || o == SoilOrder.TERRA_ROSSA || o == SoilOrder.RENDZINA) zone = o.zoneMetres;
        float parent = switch (prov) {
            case GRANITE -> 1.3f;
            case LIMESTONE -> 0.4f;
            case SANDSTONE -> 0.8f;
            case SOFT_SEDIMENT -> 1.2f;
            default -> 1f;
        };
        double p0 = P0_REF * (zone / 3.0) * parent;
        double age = fresh ? T_FRESH : SoilInputs.lgmIce(x, z) > 0.5f ? T_GLACIATED : T_SOIL;
        age *= 1.0 - STRIP * smooth(v.s16, TAN_PHI * (1f - RHO_W_S), TAN_PHI);   // landslides keep steep ground stripped
        double h = regolith(p0, transport(v.lap, v.s16), age), href = regolith(p0, 0.0, T_SOIL);
        metres = (float) Math.min(40.0, Math.min(MAX_GAIN, h / href) * zone * parent);
        float n = metres / (float) res;
        int nominal = nominalSolum(o);
        // whole blocks by ordered dithering on 3-block cells: a mantle of 0.4 blocks covers 40 % of a nose in patches
        // and leaves the rest bare rock, 1.5 blocks in a hollow is one or two blocks deep, and the mean is the model's
        int nb = (int) Math.floor(n + cell(x, 0, z, 3, 131));
        if (!zonal && n >= 0.15f) nb = Math.max(1, nb);   // alluvium, gley and peat keep their horizon
        solum = Math.min(nominal, nb);
        regolith = Math.max(0, nb - solum);
        if (v.s16 > 0.5f) {   // steep: a thin stony soil on rock
            solum = Math.min(solum, 1);
            regolith = 0;
        }
        // no ground ice next to water, at or below sea level (no ice in the coast), or in a wet bank
        ice = o == SoilOrder.CRYOSOL && v.hand >= 1f;
    }

    // -------------------------------------------------------------------------------------------
    // Soil production and hillslope transport
    // -------------------------------------------------------------------------------------------

    /** Soil production on bare rock P0 (m/yr): 77 m/Myr, Heimsath, Dietrich, Nishiizumi and Finkel 1997 (Nature 388). */
    static final double P0_REF = 7.7e-5;
    /** Decay depth h* of soil production (m): 0.020 per cm, Heimsath et al. 1997. */
    static final double H_STAR = 0.5;
    /** Bulk density of rock over soil, rho_r / rho_s (about 2, Heimsath et al. 1997). */
    static final double RHO_RATIO = 2.0;
    /** Hillslope diffusivity K (m^2/yr) and critical slope Sc: Roering, Kirchner and Dietrich 1999 (Water Resour. Res. 35). */
    static final double K_HILL = 0.0032, S_C = 1.25;
    /**
     * Time over which the mantle has built up since it was last stripped (yr): hollows refill over 10^3-10^4 yr
     * between landslides (Dietrich et al. 1995, Reneau and Dietrich 1991); ground the LGM ice left; glacier forefields.
     */
    static final double T_SOIL = 20_000, T_GLACIATED = 12_000, T_FRESH = 1_000;
    /**
     * Shallow landsliding (Montgomery and Dietrich 1994, SHALSTAB): soil on ground steeper than tan phi slides whatever
     * the water, on ground gentler than tan phi (1 - rho_w / rho_s) never; between, the steeper the more often. The time
     * the mantle has had to build up shrinks over that range, by up to {@link #STRIP}. phi = 40 deg, rho_w / rho_s = 0.5.
     */
    static final float TAN_PHI = 0.84f, RHO_W_S = 0.5f;
    static final double STRIP = 0.97;
    /** Most regolith as a multiple of the zone's nominal thickness (filled hollows, footslopes). */
    static final float MAX_GAIN = 3.5f;
    /** Wetness index range over which ground goes from drained to saturated (gley, peat). */
    static final float TWI_WET_LO = 8f, TWI_WET_HI = 12.5f;

    /**
     * Rate (m/yr) at which hillslope transport adds soil to a column, K' &nabla;&sup2;z: linear creep (Culling) where the
     * ground is gentle, the nonlinear transport of Roering et al. 1999 where it is steep, in its one-dimensional form
     * &part;z/&part;t = K &nabla;&sup2;z (1 + (S/Sc)&sup2;) / (1 - (S/Sc)&sup2;)&sup2; (S held below 0.9 Sc). Negative on convex ground.
     */
    static double transport(float lap, float slope) {
        double r = Math.min(0.9, slope / S_C), r2 = r * r;
        return K_HILL * lap * (1 + r2) / ((1 - r2) * (1 - r2));
    }

    /**
     * Mobile regolith thickness (m) after {@code t} years from bare rock, under exponential soil production
     * P = P0 exp(-h / h*) (Heimsath et al. 1997) and transport {@code c} ({@link #transport}): the mass balance of
     * Dietrich et al. 1995 (Hydrol. Process. 9), dh/dt = (rho_r / rho_s) P0 exp(-h / h*) + c, in closed form
     * (u = exp(h / h*) obeys a linear equation). On convex ground (c &lt; 0) it tends to the steady state
     * h* ln((rho_r / rho_s) P0 / -c), or bare rock where transport outpaces production; in hollows and on footslopes
     * (c &gt; 0) colluvium keeps filling at the rate c.
     */
    static double regolith(double p0, double c, double t) {
        double b = RHO_RATIO * p0;
        double u = Math.abs(c) < 1e-12 ? 1 + b * t / H_STAR : (1 + b / c) * Math.exp(c * t / H_STAR) - b / c;
        return u <= 1 ? 0 : H_STAR * Math.log(u);
    }

    static int nominalSolum(SoilOrder o) {
        return switch (o) {
            case NONE -> 0;
            case RENDZINA, LEPTOSOL, FLUVISOL -> 1;
            case TERRA_ROSSA, CALCISOL, ANDOSOL, HISTOSOL -> 2;
            case CRYOSOL -> 1;
            default -> 3;
        };
    }

    // -------------------------------------------------------------------------------------------
    // Blocks
    // -------------------------------------------------------------------------------------------

    /** Whether the profile reaches depth k (solum, regolith or the rubbly transition). */
    boolean reaches(int k) {
        return order != SoilOrder.NONE && k >= 1 && k <= solum + regolith + 3;
    }

    /** The block at height y, depth k below the top; null for rock (the strata shows). */
    public BlockState blockAt(int y, int k) {
        if (order == SoilOrder.NONE || k < 1) return null;
        if (k <= solum) return horizon(k - 1, y);
        int r = k - solum - 1;
        if (r < regolith) return regolithAt(r, y);
        int j = r - regolith;
        if (j >= 3) return null;
        float rock = 0.35f + 0.3f * j + 0.25f * (cell(x, y, z, 2, 11) - 0.5f);
        if (u(x, y, z, 12) < rock) return null;
        return matrix(y);
    }

    /** The bare top for a generic dirt or coarse dirt top: always a block a hoe can till. */
    BlockState bareTop(BlockState inner) {
        return switch (order) {
            case CHERNOZEM, ANDOSOL, HISTOSOL, GLEYSOL, VERTISOL -> Blocks.ROOTED_DIRT.defaultBlockState();
            case CAMBISOL, FERRALSOL, ACRISOL, FLUVISOL, TERRA_ROSSA -> Blocks.DIRT.defaultBlockState();
            case NONE -> inner;
            default -> Blocks.COARSE_DIRT.defaultBlockState();
        };
    }

    private BlockState horizon(int i, int y) {
        switch (order) {
            case FERRALSOL:
                if (i == 0) return Blocks.DIRT.defaultBlockState();
                if (i == 1) return Blocks.DYED_TERRACOTTA.red().defaultBlockState();
                return mottle(y, Blocks.DYED_TERRACOTTA.red(), Blocks.DYED_TERRACOTTA.yellow(), Blocks.DYED_TERRACOTTA.pink());
            case ACRISOL:
                if (i == 0) return Blocks.DIRT.defaultBlockState();
                return Blocks.DYED_TERRACOTTA.orange().defaultBlockState();
            case VERTISOL:
                return streak(Blocks.MUD, Blocks.CLAY, i == 0 ? 0.12f : 0.3f);
            case PODZOL:
                if (i == 0) return Blocks.DYED_TERRACOTTA.white().defaultBlockState();
                if (i == 1) return Blocks.DYED_TERRACOTTA.brown().defaultBlockState();
                return Blocks.DYED_TERRACOTTA.orange().defaultBlockState();
            case CAMBISOL:
                return i == 0 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.DIRT.defaultBlockState();
            case TERRA_ROSSA:
                return i == 0 ? Blocks.DIRT.defaultBlockState() : Blocks.DYED_TERRACOTTA.red().defaultBlockState();
            case RENDZINA, LEPTOSOL:
                return i == 0 && order == SoilOrder.RENDZINA ? Blocks.ROOTED_DIRT.defaultBlockState()
                        : Blocks.COARSE_DIRT.defaultBlockState();
            case CHERNOZEM:
                return i < 2 ? Blocks.MUD.defaultBlockState() : Blocks.ROOTED_DIRT.defaultBlockState();
            case KASTANOZEM:
                if (i == 0) return Blocks.ROOTED_DIRT.defaultBlockState();
                if (i == 1) return Blocks.DIRT.defaultBlockState();
                return nodule(y, 0.25f, Blocks.PACKED_MUD);
            case CALCISOL:
                if (i == 0) return Blocks.COARSE_DIRT.defaultBlockState();
                return u(x, 0, z, 21) < 0.7f ? lime() : Blocks.COARSE_DIRT.defaultBlockState();
            case GLEYSOL:
                if (i == 0) return Blocks.MUD.defaultBlockState();
                return u(x, y, z, 22) < 0.15f ? Blocks.DYED_TERRACOTTA.orange().defaultBlockState() : Blocks.CLAY.defaultBlockState();
            case HISTOSOL:
                return i == 0 && entry.cold() ? Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState() : Blocks.MUD.defaultBlockState();
            case CRYOSOL:
                if (wetPeat) return Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState();
                return Blocks.COARSE_DIRT.defaultBlockState();
            case ANDOSOL:
                return i == 0 ? Blocks.MUD.defaultBlockState() : Blocks.DIRT.defaultBlockState();
            case FLUVISOL:
                return Blocks.DIRT.defaultBlockState();
            default:
                return null;
        }
    }

    private BlockState regolithAt(int r, int y) {
        switch (order) {
            case FERRALSOL:
                if (regolith >= 4 && r >= regolith - 2) return Blocks.DYED_TERRACOTTA.white().defaultBlockState();   // pallid zone
                return mottle(y, Blocks.DYED_TERRACOTTA.red(), Blocks.DYED_TERRACOTTA.pink(), Blocks.DYED_TERRACOTTA.yellow());
            case ACRISOL:
                return mottle(y, Blocks.DYED_TERRACOTTA.yellow(), Blocks.DYED_TERRACOTTA.red(), Blocks.DYED_TERRACOTTA.orange());
            case VERTISOL:
                return streak(Blocks.MUD, Blocks.CLAY, 0.3f);
            case GLEYSOL, HISTOSOL:
                return Blocks.CLAY.defaultBlockState();
            case PODZOL, LEPTOSOL:
                return till(y);
            case CAMBISOL:
                if (granite && pocket(y, 0.18f)) return null;   // granite corestones in the grus
                return Blocks.COARSE_DIRT.defaultBlockState();
            case TERRA_ROSSA:
                return Blocks.DYED_TERRACOTTA.red().defaultBlockState();
            case RENDZINA:
                return Blocks.COARSE_DIRT.defaultBlockState();
            case CHERNOZEM:
                return r < 2 ? nodule(y, 0.10f, Blocks.PACKED_MUD) : Blocks.PACKED_MUD.defaultBlockState();
            case KASTANOZEM:
                return r < 1 ? nodule(y, 0.25f, Blocks.PACKED_MUD) : Blocks.PACKED_MUD.defaultBlockState();
            case CALCISOL:
                return bed(y, 31) < 0.5f ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
            case CRYOSOL: {
                if (ice && y > HeightConverter.seaLevel() + 1) {
                    if (r < 3 && wedge()) return Blocks.PACKED_ICE.defaultBlockState();
                    if (cell(x, y, z, 2, 41) < 0.25f) return Blocks.PACKED_ICE.defaultBlockState();
                }
                return wetPeat ? Blocks.MUD.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
            }
            case ANDOSOL:
                // tephra: ash beds alternating with buried soils, laterally continuous
                return Math.floorMod(y + (int) (2 * bedNoise(51)), 3) == 0 ? Blocks.TUFF.defaultBlockState()
                        : Blocks.DIRT.defaultBlockState();
            case FLUVISOL: {
                float f = regolith <= 1 ? 1f : r / (float) (regolith - 1);   // 0 top .. 1 base
                float u = bed(y, 61);
                float gravel = 0.05f + 0.45f * f, sand = 0.15f + 0.25f * f, clay = 0.25f * (1f - f);
                if (u < gravel) return Blocks.TUFF.defaultBlockState();          // gravel bed (holds over caves)
                if (u < gravel + sand) return Blocks.SANDSTONE.defaultBlockState(); // sand bed
                if (u < gravel + sand + clay) return Blocks.MUD.defaultBlockState(); // clay bed
                return Blocks.DIRT.defaultBlockState();                          // silt
            }
            default:
                return null;
        }
    }

    /** The weathered matrix between rock blocks in the rubbly transition. */
    private BlockState matrix(int y) {
        return switch (order) {
            case FERRALSOL -> u(x, y, z, 71) < 0.5f ? Blocks.DYED_TERRACOTTA.pink().defaultBlockState() : Blocks.DYED_TERRACOTTA.white().defaultBlockState();
            case ACRISOL -> Blocks.DYED_TERRACOTTA.yellow().defaultBlockState();
            case VERTISOL, GLEYSOL, HISTOSOL -> Blocks.CLAY.defaultBlockState();
            case CHERNOZEM, KASTANOZEM -> Blocks.PACKED_MUD.defaultBlockState();
            case TERRA_ROSSA -> Blocks.DYED_TERRACOTTA.red().defaultBlockState();
            case ANDOSOL, FLUVISOL -> Blocks.TUFF.defaultBlockState();
            case CRYOSOL -> wetPeat ? Blocks.MUD.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
            default -> Blocks.COARSE_DIRT.defaultBlockState();
        };
    }

    private BlockState lime() {
        return limestone ? Blocks.DYED_TERRACOTTA.white().defaultBlockState() : Blocks.CALCITE.defaultBlockState();
    }

    private BlockState nodule(int y, float share, Block base) {
        return u(x, y, z, 81) < share ? lime() : base.defaultBlockState();
    }

    private BlockState mottle(int y, Block a, Block b, Block c) {
        float m = cell(x, y, z, 3, 91);
        return (m < 0.5f ? a : m < 0.78f ? b : c).defaultBlockState();
    }

    private BlockState streak(Block base, Block streak, float share) {
        // vertical slickenside streaks: thin columns on a 2-block lattice
        return u(x >> 1, 0, z, 101) < share ? streak.defaultBlockState() : base.defaultBlockState();
    }

    private BlockState till(int y) {
        if (pocket(y, 0.2f)) {
            return humid ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
        }
        return Blocks.COARSE_DIRT.defaultBlockState();
    }

    /** Ice wedges under the troughs of the ice-wedge polygon network (Plug and Werner 2002; see PatternedGround). */
    private boolean wedge() {
        return com.github.xandergos.terraindiffusionmc.worldgen.periglacial.PatternedGround.onIceWedge(
                x, z, SoilInputs.metresPerBlock(), seed);
    }

    /** Laterally continuous bed value at height y (beds dip gently over tens of blocks). */
    private float bed(int y, int salt) {
        int b = (int) Math.floor(y + 0.6f * bedNoise(salt));
        return u(0, b, 0, salt);
    }

    private float bedNoise(int salt) {
        return 2f * smoothValue(ExactPlaces.of(x / 40.0), ExactPlaces.of(z / 40.0), salt) - 1f;
    }

    private boolean pocket(int y, float share) {
        return cell(x, y, z, 2, 121) < share;
    }

    // -------------------------------------------------------------------------------------------
    // Hashes
    // -------------------------------------------------------------------------------------------

    static long mix(long h) {
        h = (h ^ (h >>> 33)) * 0xff51afd7ed558ccdL;
        h = (h ^ (h >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return h ^ (h >>> 33);
    }

    private float u(int a, int b, int c, int salt) {
        long h = mix(seed ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0xC2B2AE3D27D4EB4FL) ^ (c * 0x165667B19E3779F9L) ^ salt * 0x27D4EB2F165667C5L);
        return (h >>> 40) / (float) (1L << 24);
    }

    private float cell(int a, int b, int c, int size, int salt) {
        return u(Math.floorDiv(a, size), Math.floorDiv(b, size), Math.floorDiv(c, size), salt);
    }

    private float cell2(int a, int c, int size, int salt) {
        return u(Math.floorDiv(a, size), 0, Math.floorDiv(c, size), salt);
    }

    private float smoothValue(double fx, double fz, int salt) {
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        float tx = (float) (fx - ix), tz = (float) (fz - iz);
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        float a = u(ix, 0, iz, salt), b = u(ix + 1, 0, iz, salt), c = u(ix, 0, iz + 1, salt), d = u(ix + 1, 0, iz + 1, salt);
        return (a + (b - a) * tx) + ((c + (d - c) * tx) - (a + (b - a) * tx)) * tz;
    }

    static float smooth(float v, float lo, float hi) {
        float t = clamp((v - lo) / (hi - lo), 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    // -------------------------------------------------------------------------------------------
    // Public reads (farming, disturbance scars)
    // -------------------------------------------------------------------------------------------

    public SoilOrder order() {
        return order;
    }

    /** Regolith thickness in metres (before rounding to blocks). */
    public float metres() {
        return metres;
    }

    /**
     * The soil order and profile at (x, z) for a biome entry, built outside the surface rules (for
     * farming, maps and other features, e.g. landslide scars exposing the lower horizons through
     * {@link #blockAt}). Not cached. It waits for terrain that is not at hand: the server's thread asks {@link #known} first.
     */
    public static SoilColumn at(int x, int z, SoilCatalogue.Entry e) {
        SoilColumn c = new SoilColumn(x, z);
        c.build(e, SoilLattice.values(x, z));
        return c;
    }

    /** Whether {@link #at} answers at (x, z) without waiting; if not, the terrain it needs is made in the background. */
    public static boolean known(int x, int z) {
        return com.github.xandergos.terraindiffusionmc.world.Loaded.terrain((x & ~15) + 8, (z & ~15) + 8, 8 + SoilLattice.reach());
    }
}
