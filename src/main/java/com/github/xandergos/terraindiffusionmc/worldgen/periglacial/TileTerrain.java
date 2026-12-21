package com.github.xandergos.terraindiffusionmc.worldgen.periglacial;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.FloraGrid;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

/**
 * {@link ColdTerrain} read from the terrain tiles (heights, water, classifier biomes and the classifier's climate
 * grid), across tile edges, with a small per-thread cache of the last tiles. The climate is the one the vegetation
 * reads ({@link BiomeClassifier#floraClimate}), corrected to the column's height with the standard lapse rate.
 */
public final class TileTerrain implements ColdTerrain {
    private static final float LAPSE = -0.0065f;
    private static final ThreadLocal<TileTerrain> INSTANCE = ThreadLocal.withInitial(TileTerrain::new);

    private final int[] bx = new int[4], bz = new int[4];
    private final long[] stamp = new long[4];
    private final LocalTerrainProvider.HeightmapData[] data = new LocalTerrainProvider.HeightmapData[4];
    private int next;
    private final float[] tmp = new float[4];

    private TileTerrain() {
    }

    /** This thread's reader. */
    public static TileTerrain get() {
        return INSTANCE.get();
    }

    private LocalTerrainProvider.HeightmapData tile(int x, int z) {
        int size = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(size);
        int tx = (x >> shift) << shift, tz = (z >> shift) << shift;
        long st = LocalTerrainProvider.cacheStamp();
        for (int i = 0; i < 4; i++) {
            if (data[i] != null && bx[i] == tx && bz[i] == tz && stamp[i] == st) return data[i];
        }
        LocalTerrainProvider p = LocalTerrainProvider.getInstance();
        if (p == null) return null;
        LocalTerrainProvider.HeightmapData d = p.fetchHeightmap(tz, tx, tz + size, tx + size);
        if (d == null || d.heightmap == null) return null;
        int i = next;
        next = (i + 1) & 3;
        bx[i] = tx;
        bz[i] = tz;
        stamp[i] = st;
        data[i] = d;
        return d;
    }

    private static int local(int v) {
        return Math.floorMod(v, TerrainDiffusionConfig.tileSize());
    }

    @Override
    public float heightM(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null) return Float.NaN;
        return d.heightmap[Math.min(d.height - 1, local(z))][Math.min(d.width - 1, local(x))];
    }

    @Override
    public boolean water(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null || d.water == null) return false;
        return d.water[Math.min(d.height - 1, local(z))][Math.min(d.width - 1, local(x))]
                != LocalTerrainProvider.HeightmapData.NO_WATER;
    }

    @Override
    public TDBiome biome(int x, int z) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null || d.biomeIds == null) return null;
        return TDBiome.byId(d.biomeIds[Math.min(d.height - 1, local(z))][Math.min(d.width - 1, local(x))]);
    }

    @Override
    public boolean climate(int x, int z, float[] out) {
        LocalTerrainProvider.HeightmapData d = tile(x, z);
        if (d == null || d.flora == null) return false;
        FloraGrid g = d.flora;
        int gx = Math.min(g.nx - 1, Math.round(local(x) / (float) FloraGrid.STEP));
        int gz = Math.min(g.nz - 1, Math.round(local(z) / (float) FloraGrid.STEP));
        double res = metresPerBlock();
        BiomeClassifier.floraClimate(g.at(FloraGrid.T, gx, gz), g.at(FloraGrid.TSTD, gx, gz), g.at(FloraGrid.P, gx, gz),
                g.at(FloraGrid.PCV, gx, gz), x * res, z * res, tmp);
        float eCol = heightM(x, z), eGrid = g.at(FloraGrid.ELEV, gx, gz);
        out[0] = tmp[0] + LAPSE * (Math.max(0f, eCol) - Math.max(0f, eGrid));
        out[1] = tmp[1];
        out[2] = tmp[2];
        return true;
    }

    @Override
    public double metresPerBlock() {
        return WorldPipelineModelConfig.nativeResolution() / (double) WorldScaleManager.getCurrentScale();
    }

    @Override
    public long seed() {
        return LocalTerrainProvider.getSeed();
    }
}
