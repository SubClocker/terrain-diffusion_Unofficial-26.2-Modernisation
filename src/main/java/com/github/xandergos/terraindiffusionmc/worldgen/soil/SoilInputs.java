package com.github.xandergos.terraindiffusionmc.worldgen.soil;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;

/**
 * The terrain inputs of the soil model, read across heightmap tiles (no clamping at tile edges):
 * ground height, river and lake water level and the classifier biome. Every read goes through here,
 * so a change to where water levels live (the rivers job) is one method.
 */
public final class SoilInputs {
    private SoilInputs() {
    }

    /** Small per-thread cache of the last tiles read. */
    private static final class Tiles {
        final int[] bx = new int[4], bz = new int[4];
        final long[] stamp = new long[4];
        final LocalTerrainProvider.HeightmapData[] data = new LocalTerrainProvider.HeightmapData[4];
        int next;
    }

    private static final ThreadLocal<Tiles> TILES = ThreadLocal.withInitial(Tiles::new);

    static LocalTerrainProvider.HeightmapData tile(int x, int z) {
        int size = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(size);
        int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
        long st = LocalTerrainProvider.cacheStamp();
        Tiles t = TILES.get();
        for (int i = 0; i < 4; i++) {
            if (t.data[i] != null && t.bx[i] == bx && t.bz[i] == bz && t.stamp[i] == st) return t.data[i];
        }
        LocalTerrainProvider p = LocalTerrainProvider.getInstance();
        if (p == null) return null;
        LocalTerrainProvider.HeightmapData d = p.fetchHeightmap(bz, bx, bz + size, bx + size);
        if (d == null || d.heightmap == null) return null;
        int i = t.next;
        t.next = (i + 1) & 3;
        t.bx[i] = bx;
        t.bz[i] = bz;
        t.stamp[i] = st;
        t.data[i] = d;
        return d;
    }

    private static int col(LocalTerrainProvider.HeightmapData d, int x) {
        return Math.floorMod(x, TerrainDiffusionConfig.tileSize());
    }

    /** Ground height (block y of the top surface) at (x, z), or Integer.MIN_VALUE when unknown. */
    public static int height(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null) return Integer.MIN_VALUE;
        int c = Math.min(d.width - 1, col(d, x)), r = Math.min(d.height - 1, col(d, z));
        return HeightConverter.convertToMinecraftHeight(d.heightmap[r][c]);
    }

    /** River or lake water surface (block y) at (x, z), or Integer.MIN_VALUE where there is none. */
    public static int water(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null || d.water == null) return Integer.MIN_VALUE;
        int c = Math.min(d.width - 1, col(d, x)), r = Math.min(d.height - 1, col(d, z));
        short w = d.water[r][c];
        return w == LocalTerrainProvider.HeightmapData.NO_WATER ? Integer.MIN_VALUE : HeightConverter.convertToMinecraftHeight(w);
    }

    /** Whether the tile holding (x, z) has any river or lake water. */
    public static boolean tileHasWater(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        return d != null && d.water != null;
    }

    /** Classifier biome id at (x, z) (before the border warp), or -1. */
    public static int biome(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null || d.biomeIds == null) return -1;
        int c = Math.min(d.width - 1, col(d, x)), r = Math.min(d.height - 1, col(d, z));
        return d.biomeIds[r][c];
    }

    /** World metres per block at the current scale (30 m model pixels divided by the scale). */
    public static double metresPerBlock() {
        return com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution()
                / (double) com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.getCurrentScale();
    }

    /**
     * Annual mean air temperature (deg C) at (x, z) from the planet climate, NaN when no climate model
     * is available to world generation (then the biome decides permafrost). Hook for the planet-climate job.
     */
    public static float annualMeanTempC(int x, int z) {
        return Float.NaN;
    }

    /**
     * Whether (x, z) was glaciated (till parent material). Hook for the glacial job; until then the
     * biome decides (podzol and permafrost soils get till).
     */
    public static boolean glaciated(int x, int z, SoilOrder order) {
        return order == SoilOrder.PODZOL || order == SoilOrder.CRYOSOL;
    }

    /**
     * Whether (x, z) was freed from ice only recently (bare till or a thin stony soil, no podzol yet).
     * Hook for the glacial job; false until then.
     */
    public static boolean freshlyDeglaciated(int x, int z) {
        return false;
    }
}
