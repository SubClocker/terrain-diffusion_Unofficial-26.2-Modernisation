package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.weather.core.Grid2;
import com.github.xandergos.terraindiffusionmc.weather.core.TerrainIndices;
import com.github.xandergos.terraindiffusionmc.weather.core.WaterKind;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

/**
 * The Minecraft side of L4 MicroTerrain (FINAL_ATMOSPHERE §6.1): fills a {@link TerrainIndices.Input} for a tile of
 * 32×32 fine cells plus a halo of ≥ 5 km from the terrain model's cached tiles ({@code peekTile}, natural ground with
 * biomes, water and flow; 8×8 sub-samples per fine cell), else from the coarse ground of the legacy climate blend.
 * Also the water kind per 4×4 blocks for {@code MicroField.waterKind} and the TERRAIN page. Any thread; never starts
 * terrain generation. Owner WP3.
 */
final class MicroTerrain {
    private MicroTerrain() {}

    /** Fine cells per tile side (§6.1). */
    static final int TILE = 32;
    /** Sub-samples per fine cell side. */
    private static final int SUB = 8;

    private static final byte LAND = (byte) WaterKind.LAND.ordinal(), SEA = (byte) WaterKind.SEA.ordinal(),
            LAKE = (byte) WaterKind.LAKE.ordinal(), RIVER = (byte) WaterKind.RIVER.ordinal(),
            BANK = (byte) WaterKind.BANK.ordinal(), SHORE = (byte) WaterKind.SHORE.ordinal(),
            WETLAND = (byte) WaterKind.WETLAND.ordinal();

    /** Halo (fine cells) that reaches 5 km. */
    static int halo(double cellM) {
        return (int) Math.ceil(5000.0 / cellM);
    }

    /** The tile's own grid in metres. */
    static Grid2 tileGrid(int tx, int tz, int cellBlocks, double mpb) {
        double cellM = cellBlocks * mpb;
        return new Grid2(TILE, TILE, (double) tx * TILE * cellM, (double) tz * TILE * cellM, cellM);
    }

    /** A built input and how many of its fine cells fell back to the coarse ground (or are unknown). */
    record Built(TerrainIndices.Input input, int coarseCells, int unknownCells) {}

    /** The input of tile (tx, tz); null when more than a quarter of the cells have no ground at all yet. */
    static Built input(int tx, int tz, int cellBlocks, double mpb) {
        double cellM = cellBlocks * mpb;
        int halo = halo(cellM), n = TILE + 2 * halo;
        int bx0 = (tx * TILE - halo) * cellBlocks, bz0 = (tz * TILE - halo) * cellBlocks;
        Grid2 g = new Grid2(n, n, (double) bx0 * mpb, (double) bz0 * mpb, cellM);
        float[] ground = g.newField(), forest = g.newField(), canopy = g.newField();
        byte[] kind = new byte[g.size()];
        boolean[] coarseMask = new boolean[g.size()];
        Reader rd = new Reader();
        int stride = Math.max(1, cellBlocks / SUB), coarse = 0, unknown = 0;
        int[] counts = new int[WaterKind.values().length];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int k = g.idx(i, j), cx = bx0 + i * cellBlocks, cz = bz0 + j * cellBlocks;
                java.util.Arrays.fill(counts, 0);
                double sum = 0, waterSurf = 0, trees = 0;
                int got = 0, wet = 0;
                for (int b = 0; b < SUB; b++) {
                    for (int a = 0; a < SUB; a++) {
                        int x = cx + a * stride + stride / 2, z = cz + b * stride + stride / 2;
                        HeightmapData t = rd.tile(x, z);
                        if (t == null) continue;
                        int r = Math.floorMod(z, t.height), c = Math.floorMod(x, t.width);
                        byte kd = columnKind(t, r, c);
                        counts[kd]++;
                        sum += t.heightmap[r][c];
                        if (kd == LAKE || kd == RIVER) {
                            waterSurf += t.water[r][c];
                            wet++;
                        }
                        trees += forestOf(t, r, c);
                        got++;
                    }
                }
                if (got == 0) {
                    float cg = WeatherGridService.legacyGround(cx * mpb + cellM / 2, cz * mpb + cellM / 2);
                    if (Float.isNaN(cg)) {
                        unknown++;
                        cg = 0f;
                    }
                    coarse++;
                    coarseMask[k] = true;
                    ground[k] = cg;
                    kind[k] = cg <= 0f ? SEA : LAND;
                    continue;
                }
                int best = 0;
                for (int q = 1; q < counts.length; q++) if (counts[q] > counts[best]) best = q;
                byte kd = (byte) best;
                double gm = sum / got;
                if (kd == SEA) gm = 0.0;                               // the sea at its surface
                else if (kd == LAKE && wet > 0) gm = waterSurf / wet;   // lakes at their surface
                ground[k] = (float) gm;
                kind[k] = kd;
                forest[k] = (float) (trees / got);
                canopy[k] = 20f * forest[k];
            }
        }
        if (unknown > g.size() / 4) return null;
        TerrainIndices.Input in = new TerrainIndices.Input();
        in.grid = g;
        in.groundM = ground;
        in.waterKind = kind;
        in.forestFraction = forest;
        in.canopyM = canopy;
        in.coarseSource = coarse > 0;
        in.coarse = coarseMask;
        in.beyond = MicroTerrain::openSea;
        return new Built(in, coarse, unknown);
    }

    /**
     * How far (m) the sea goes on from a place in a direction, on the coarse climate cells, up to {@link TerrainIndices#OPEN_SEA_M}.
     * The cell it starts in counts as sea (a coastal cell is land on average), and so does what is not known.
     */
    static double openSea(double xM, double zM, double ux, double uz) {
        double step = WeatherGridService.CLIMATE_CELL_M;
        for (double s = step; s < TerrainIndices.OPEN_SEA_M; s += step) {
            float[] c = LocalTerrainProvider.peekClimate((int) Math.floor((zM + uz * s) / step), (int) Math.floor((xM + ux * s) / step));
            if (c != null && c[0] > 0f) return s - 0.5 * step;
        }
        return TerrainIndices.OPEN_SEA_M;
    }

    /** WaterKind of the 4×4 blocks holding block (bx, bz): the majority of its columns, BANK/SHORE near water; LAND if unknown. */
    static byte waterKindAt(int bx, int bz) {
        int x0 = bx & ~3, z0 = bz & ~3;
        HeightmapData t = LocalTerrainProvider.peekTile(x0, z0);
        if (t == null) return LAND;
        int[] counts = new int[WaterKind.values().length];
        for (int b = 0; b < 4; b++) {
            for (int a = 0; a < 4; a++) {
                int r = Math.floorMod(z0 + b, t.height), c = Math.floorMod(x0 + a, t.width);
                counts[columnKind(t, r, c)]++;
            }
        }
        int best = 0;
        for (int q = 1; q < counts.length; q++) if (counts[q] > counts[best]) best = q;
        if (best != LAND && best != WETLAND) return (byte) best;
        // land: a bank within 2 blocks of river or lake water, a shore within 3 blocks of the sea (same tile only)
        boolean bank = false, shore = false;
        for (int b = -3; b < 7 && !(bank && shore); b++) {
            for (int a = -3; a < 7; a++) {
                int z = z0 + b, x = x0 + a;
                if (Math.floorDiv(z, t.height) != Math.floorDiv(z0, t.height) || Math.floorDiv(x, t.width) != Math.floorDiv(x0, t.width)) continue;
                byte kd = columnKind(t, Math.floorMod(z, t.height), Math.floorMod(x, t.width));
                boolean near2 = a >= -2 && a < 6 && b >= -2 && b < 6;
                if ((kd == LAKE || kd == RIVER) && near2) bank = true;
                if (kd == SEA) shore = true;
            }
        }
        if (shore) return SHORE;
        if (bank) return BANK;
        return (byte) best;
    }

    /**
     * Mean water depth (m) over the water columns of the cell of {@code cellBlocks} blocks whose north-west corner is
     * (bx0, bz0): the sea floor below sea level, a lake's or river's bed below its surface; 4×4 sub-samples. 0 when no
     * sample is water, NaN when the terrain there is not loaded (never starts generation).
     */
    static float waterDepthAt(int bx0, int bz0, int cellBlocks) {
        Reader rd = new Reader();
        int sub = 4, stride = Math.max(1, cellBlocks / sub);
        double sum = 0;
        int got = 0, wet = 0;
        for (int b = 0; b < sub; b++) {
            for (int a = 0; a < sub; a++) {
                int x = bx0 + a * stride + stride / 2, z = bz0 + b * stride + stride / 2;
                HeightmapData t = rd.tile(x, z);
                if (t == null) continue;
                got++;
                int r = Math.floorMod(z, t.height), c = Math.floorMod(x, t.width);
                byte kd = columnKind(t, r, c);
                float bed = t.heightmap[r][c];
                if (kd == SEA) {
                    sum += Math.max(0f, -bed);
                    wet++;
                } else if (kd == LAKE || kd == RIVER) {
                    sum += Math.max(0f, t.water[r][c] - bed);
                    wet++;
                }
            }
        }
        if (got == 0) return Float.NaN;
        return wet == 0 ? 0f : (float) (sum / wet);
    }

    /** The kind of one column of a model tile. */
    static byte columnKind(HeightmapData t, int r, int c) {
        if (t.water != null && t.water[r][c] != HeightmapData.NO_WATER) {
            int strength = t.flow != null ? t.flow[r][c] & 0xff : 0;
            return strength == 0 ? LAKE : RIVER;
        }
        if (t.heightmap[r][c] < 0) return SEA;
        TDBiome b = t.biomeIds != null ? TDBiome.byId(t.biomeIds[r][c]) : null;
        return b != null && b.group == TDBiome.Group.WETLAND ? WETLAND : LAND;
    }

    /** Forest fraction of a column's biome (closed forests 1, open woodland 0.3). */
    private static double forestOf(HeightmapData t, int r, int c) {
        if (t.biomeIds == null) return 0.0;
        TDBiome b = TDBiome.byId(t.biomeIds[r][c]);
        if (b == null || b.ocean) return 0.0;
        switch (b) {
            case SEMI_EVERGREEN_FOREST: return 0.9;
            case MOUNTAIN_BIRCH_WOODLAND, DRY_DIPTEROCARP_WOODLAND, STEPPE_PINE_BOR, MOUNTAIN_FOREST_STEPPE: return 0.6;
            case SEMI_DESERT_GRASSLAND, CHENOPOD_SHRUBLAND, DESERT_STEPPE, GIBBER_PLAIN, MESQUITE_COPPICE_DUNES,
                 BOWAL_IRONSTONE_GRASSLAND: return 0.0;
            default: break;
        }
        return switch (b.group) {
            case FOREST, TEMPERATE_RAINFOREST -> 1.0;
            case SAVANNA, MEDITERRANEAN, TRANSITIONAL -> 0.3;
            case WETLAND -> 0.2;
            default -> 0.0;
        };
    }

    /** Remembers the last model tile so the sub-samples of a cell cost one map lookup per tile, not per column. */
    private static final class Reader {
        private int x0 = Integer.MIN_VALUE, z0 = Integer.MIN_VALUE, size;
        private HeightmapData last;
        private boolean missing;

        HeightmapData tile(int x, int z) {
            if (size > 0 && x >= x0 && x < x0 + size && z >= z0 && z < z0 + size) return missing ? null : last;
            HeightmapData t = LocalTerrainProvider.peekTile(x, z);
            int s = t != null ? t.width : com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.tileSize();
            size = s;
            x0 = Math.floorDiv(x, s) * s;
            z0 = Math.floorDiv(z, s) * s;
            last = t;
            missing = t == null;
            return t;
        }
    }
}
