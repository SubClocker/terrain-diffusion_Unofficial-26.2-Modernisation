package com.github.xandergos.terraindiffusionmc.worldgen.soil;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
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
    /** Identity of the surface pass (the chunk's rule context) this column belongs to. */
    Object pass;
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
        BiomeClassifier.Province prov = BiomeClassifier.province(x * res, z * res);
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
        if (SoilInputs.freshlyDeglaciated(x, z) && o == SoilOrder.PODZOL) o = SoilOrder.LEPTOSOL;

        // drainage: floodplain alluvium, then gley and peat in wet hollows
        float handM = v.hand * (float) res;
        boolean flood = v.hand <= 1f + 1.5f / (float) res && v.dist <= 24f;
        if (flood && o != SoilOrder.CRYOSOL && o != SoilOrder.HISTOSOL) {
            o = SoilOrder.FLUVISOL;
            zonal = false;
        } else {
            float w = 0.5f * smooth(-v.tpi, 1f, 8f) + 0.3f * (1f - smooth(v.s16, 0.02f, 0.08f))
                    + 0.4f * (1f - smooth(handM, 1f, 6f)) + (o.arid || !humid ? -0.6f : 0.2f);
            if (w > 0.65f && humid && o != SoilOrder.HISTOSOL && o != SoilOrder.GLEYSOL && o != SoilOrder.CRYOSOL) {
                o = w > 0.85f && e.cold() ? SoilOrder.HISTOSOL : SoilOrder.GLEYSOL;
                zonal = false;
            }
            wetPeat = o == SoilOrder.CRYOSOL && w > 0.6f;
        }
        order = o;

        // regolith thickness: zone x parent x slope x hollow, true metres, capped
        float zone = zonal ? v.zone : Math.max(v.zone, o.zoneMetres);
        if (o == SoilOrder.ANDOSOL || o == SoilOrder.TERRA_ROSSA || o == SoilOrder.RENDZINA) zone = o.zoneMetres;
        float parent = switch (prov) {
            case GRANITE -> 1.3f;
            case LIMESTONE -> 0.4f;
            case SANDSTONE -> 0.8f;
            case SOFT_SEDIMENT -> 1.2f;
            default -> 1f;
        };
        float hollow = clamp(1f + 0.08f * Math.max(0f, -v.tpi) - 0.03f * Math.max(0f, v.tpi), 0.4f, 3f);
        metres = Math.min(40f, zone * parent * (float) Math.exp(-v.s16 / 0.35f) * hollow);
        float n = metres / (float) res;
        int nominal = nominalSolum(o);
        if (n < 0.15f) {
            solum = 0;
            regolith = 0;
        } else {
            int nb = Math.round(n);
            solum = Math.min(nominal, Math.max(1, nb));
            regolith = Math.max(0, nb - solum);
        }
        if (v.s16 > 0.5f) {   // steep: a thin stony soil on rock
            solum = Math.min(solum, 1);
            regolith = 0;
        }
        // no ground ice next to water, at or below sea level (no ice in the coast), or in a wet bank
        ice = o == SoilOrder.CRYOSOL && v.hand >= 1f;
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

    /** Ice wedges on a polygon net of ~20 m cells: one block wide where the column is on a cell edge. */
    private boolean wedge() {
        double res = SoilInputs.metresPerBlock();
        float cellBlocks = Math.max(4f, (float) (20.0 / res));
        // jittered square net, edges where the fractional cell coordinate is near 0
        float jx = 0.35f * (cell2(x, z, 64, 111) - 0.5f) * cellBlocks;
        float jz = 0.35f * (cell2(x, z, 64, 112) - 0.5f) * cellBlocks;
        float fx = Math.floorMod((int) Math.floor(x + jx), (int) cellBlocks);
        float fz = Math.floorMod((int) Math.floor(z + jz), (int) cellBlocks);
        return fx == 0 || fz == 0;
    }

    /** Laterally continuous bed value at height y (beds dip gently over tens of blocks). */
    private float bed(int y, int salt) {
        int b = (int) Math.floor(y + 0.6f * bedNoise(salt));
        return u(0, b, 0, salt);
    }

    private float bedNoise(int salt) {
        return 2f * smoothValue(x / 40f, z / 40f, salt) - 1f;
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

    private float smoothValue(float fx, float fz, int salt) {
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        float tx = fx - ix, tz = fz - iz;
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
     * {@link #blockAt}). Not cached.
     */
    public static SoilColumn at(int x, int z, SoilCatalogue.Entry e) {
        SoilColumn c = new SoilColumn(x, z);
        c.build(e, SoilLattice.values(x, z));
        return c;
    }
}
