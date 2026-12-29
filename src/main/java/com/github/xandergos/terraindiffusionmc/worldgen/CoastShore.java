package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.CoastStep;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldCoast;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Shore zones of coast version 1 ({@link CoastStep}) at block columns, and the ground they are made of.
 * Everything here reads the zone grid of the tile, never the biome, so ground, plants and the tree veto
 * agree with the blocks whatever the biome borders do.
 */
public final class CoastShore {
    private CoastShore() {
    }

    /** Whether the tiles of this world may have shore zones: those of beaches, or of atolls. */
    public static boolean on() {
        return WorldCoast.beaches() || com.github.xandergos.terraindiffusionmc.world.WorldReefs.atolls();
    }

    /** Zone word of column (x, z) (see {@link CoastStep}), 0 off the shore or in classic worlds. */
    public static int wordAt(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null || d.shore == null) return 0;
        int t = TerrainDiffusionConfig.tileSize();
        int lx = Math.floorMod(x, t), lz = Math.floorMod(z, t);
        return d.shore[lz * d.width + lx] & 0xffff;
    }

    /** Y of the top ground block of column (x, z) as the terrain tile draws it. */
    public static int topAt(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null) return Integer.MIN_VALUE;
        int t = TerrainDiffusionConfig.tileSize();
        int lx = Math.floorMod(x, t), lz = Math.floorMod(z, t);
        return HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]) - 1;
    }

    /** The tile holding column (x, z) in a world with beaches or atolls, else null. */
    public static LocalTerrainProvider.HeightmapData tile(int x, int z) {
        if (!on()) return null;
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        if (provider == null) return null;
        int t = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(t);
        int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
        return provider.fetchHeightmap(bz, bx, bz + t, bx + t);
    }

    private static final FastNoiseLite PATCH = noise(52_201, 1f / 14f);
    private static final FastNoiseLite WRACK = noise(52_202, 1f / 9f);

    private static FastNoiseLite noise(int seed, float freq) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(2);
        n.SetFrequency(freq);
        return n;
    }

    /** Patch noise (-1..1) of the grey dune and shingle mixes, ~14 blocks. */
    public static float patch(int x, int z) {
        return PATCH.at(x, z);
    }

    /** Where the drift line holds anything (about half of it: real wrack lies in broken lengths). */
    public static boolean wrackPatch(int x, int z) {
        return WRACK.at(x, z) > 0.0f;
    }

    /** A hash in [0, 1) of a column and a salt. */
    public static float hash01(int x, int z, int salt) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ salt * 0x165667B19E3779F9L;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 32;
        return (h >>> 40) / (float) (1L << 24);
    }

    private static final BlockState SAND = Blocks.SAND.defaultBlockState(), SANDSTONE = Blocks.SANDSTONE.defaultBlockState(),
            GRAVEL = Blocks.GRAVEL.defaultBlockState(), GRASS = Blocks.GRASS_BLOCK.defaultBlockState(),
            COARSE = Blocks.COARSE_DIRT.defaultBlockState(), DIRT = Blocks.DIRT.defaultBlockState(),
            COBBLE = Blocks.COBBLESTONE.defaultBlockState(), ANDESITE = Blocks.ANDESITE.defaultBlockState(),
            BLACKSTONE = Blocks.BLACKSTONE.defaultBlockState();

    /**
     * The ground block at depth {@code top - y} of a shore column with zone word {@code word}, or null where
     * the shore does not decide (deeper down, or off the shore): the rest of the surface rule then runs.
     */
    public static BlockState block(int word, int x, int y, int z, int top) {
        int zone = CoastStep.zone(word);
        if (zone == CoastStep.NONE) return null;
        if (ReefGround.isReef(zone)) return ReefGround.block(word, x, y, z, top);
        int d = top - y;
        if (d < 0 || d > 6) return null;
        boolean volc = (word & CoastStep.BIT_VOLCANIC) != 0;
        boolean shingle = (word & CoastStep.BIT_SHINGLE) != 0;
        int clim = CoastStep.climate(word);
        // the old dunes behind a beach are of its sand
        BlockState sand = !volc ? SAND : d == 0 && hash01(x, z, 3) < 0.45f ? BLACKSTONE : GRAVEL, stone = volc ? GRAVEL : SANDSTONE;
        switch (zone) {
            case CoastStep.NEARSHORE:
                if (d > 2) return null;
                if (shingle) return GRAVEL;
                if (volc) return d == 0 && hash01(x, z, 3) < 0.5f ? BLACKSTONE : GRAVEL;
                return SAND;
            case CoastStep.SHINGLE_FACE:
            case CoastStep.SHINGLE_RIDGE:
            case CoastStep.SHINGLE_BACK: {
                if (d > 3) return null;
                if (d == 0) {
                    float h = hash01(x, z, 5);
                    if (zone == CoastStep.SHINGLE_BACK && patch(x, z) > 0.35f) return COARSE;   // vegetated shingle
                    if (volc && h < 0.35f) return BLACKSTONE;
                    if (h < 0.07f) return COBBLE;
                    if (h < 0.13f) return ANDESITE;
                }
                return GRAVEL;
            }
            case CoastStep.FROST_STRAND: {
                // gravel, and in patches the angular stones that the frost has split off the rock behind
                if (d > 3) return null;
                float h = hash01(x, z, 5);
                if (d > 0 || h >= (patch(x, z) > 0.15f ? 0.55f : 0.2f)) return GRAVEL;
                return volc ? BLACKSTONE : hash01(x, z, 11) < 0.6f ? COBBLE : ANDESITE;
            }
            case CoastStep.GREY_DUNE: {
                if (d > 4) return null;
                float n = patch(x, z) + 0.25f * (hash01(x, z, 7) - 0.5f);
                if (d == 0) {
                    if (clim == CoastStep.CL_ARID) return n < -0.5f ? COARSE : sand;
                    if (n > 0.05f) return GRASS;
                    if (n < -0.5f) return COARSE;
                    return sand;
                }
                if (d == 1 && n > 0.05f && clim != CoastStep.CL_ARID) return DIRT;
                return d >= 4 ? stone : sand;
            }
            case CoastStep.SHRUB: {
                if (d > 4) return null;
                float n = patch(x, z) + 0.25f * (hash01(x, z, 7) - 0.5f);
                if (d == 0) {
                    if (clim == CoastStep.CL_ARID) return n < -0.3f ? COARSE : sand;
                    if (n > -0.4f) return GRASS;
                    return sand;
                }
                if (d == 1 && n > -0.4f && clim != CoastStep.CL_ARID) return DIRT;
                return d >= 4 ? stone : sand;
            }
            case CoastStep.WRACK:
                // a few patches of shell grit and pebbles (at most ~15 % of the line)
                if (d == 0 && wrackPatch(x, z) && hash01(x, z, 9) < 0.14f) return volc ? BLACKSTONE : GRAVEL;
                // fall through: sand beach
            default:
                if (d > 6) return null;
                if (volc && d <= 2) return d == 0 && hash01(x, z, 3) < 0.45f ? BLACKSTONE : GRAVEL;
                return d <= 3 ? SAND : SANDSTONE;
        }
    }
}
