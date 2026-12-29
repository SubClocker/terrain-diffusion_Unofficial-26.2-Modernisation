package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.NativeWater;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.RockToday;

import java.util.ArrayList;
import java.util.List;

/**
 * The land of a cell of the river network as the terrain model's own pixels (30 m) and the rivers of this cell give it
 * ({@link com.github.xandergos.terraindiffusionmc.hydro.RiverRouter#sketch}). No tile is made, and nothing depends on which
 * tiles there are already. The model's ground of the cells beside is read, though: rivers are led to where they enter, and ice
 * is followed upstream. The finished ground has more detail, some metres up or down; what is carved keeps its roof under it.
 */
public final class CaveLand implements CaveGround {
    private static final int CELL = HydroNetwork.CELL, PAD = 1, W = CELL + 2 * PAD;

    private final int row, column, scale;
    private final float[] metres;
    private final List<double[]> water = new ArrayList<>();

    /** Waits for the terrain model: never on the server's thread. */
    public static CaveLand of(int row, int column) throws Exception {
        return new CaveLand(row, column, LocalTerrainProvider.getCellGround(row, column, PAD));
    }

    CaveLand(int row, int column, NativeWater ground) {
        this.row = row;
        this.column = column;
        this.scale = WorldScaleManager.getCurrentScale();
        this.metres = ground.elev();
        for (int i = 0; i < CELL; i++)
            for (int j = 0; j < CELL; j++) {
                int p = (i + PAD) * W + j + PAD;
                double x = (j + 0.5) * scale, z = (i + 0.5) * scale;
                if (metres[p] < 0) {
                    if (metres[p - 1] >= 0 || metres[p + 1] >= 0 || metres[p - W] >= 0 || metres[p + W] >= 0) water.add(new double[]{x, z, 0});
                } else if (ground.kind() != null && ground.kind()[p] != 0 && ground.surface()[p] != NativeWater.NONE) {
                    water.add(new double[]{x, z, Math.floor(HeightConverter.blocksOverSea(ground.surface()[p], scale))});
                }
            }
    }

    @Override
    public int size() {
        return CELL * scale;
    }

    @Override
    public double metresPerBlock() {
        return WorldPipelineModelConfig.nativeResolution() / (double) scale;
    }

    @Override
    public double originX() {
        return column * (double) CELL * WorldPipelineModelConfig.nativeResolution();
    }

    @Override
    public double originZ() {
        return row * (double) CELL * WorldPipelineModelConfig.nativeResolution();
    }

    /** Metres over the sea, between the middles of the pixels. */
    double metres(double x, double z) {
        double j = Math.max(0, Math.min(W - 1.001, x / scale - 0.5 + PAD)), i = Math.max(0, Math.min(W - 1.001, z / scale - 0.5 + PAD));
        int i0 = (int) i, j0 = (int) j, p = i0 * W + j0;
        double fi = i - i0, fj = j - j0;
        return (1 - fi) * ((1 - fj) * metres[p] + fj * metres[p + 1]) + fi * ((1 - fj) * metres[p + W] + fj * metres[p + W + 1]);
    }

    /** The heights that today's rock layers are laid by: here, and the mean within about 1 km as far as the cell goes. */
    RockToday.Ground heights() {
        double res = metresPerBlock();
        int every = 32, n = size() / every, r = (int) Math.max(1, Math.round(1080 / (every * res)));
        // (sums along both axes, so that the reach costs nothing)
        double[] sums = new double[(n + 1) * (n + 1)];
        for (int z = 0; z < n; z++)
            for (int x = 0; x < n; x++)
                sums[(z + 1) * (n + 1) + x + 1] = metres((x + 0.5) * every, (z + 0.5) * every) + sums[z * (n + 1) + x + 1] + sums[(z + 1) * (n + 1) + x] - sums[z * (n + 1) + x];
        double[] mean = new double[n * n];
        for (int z = 0; z < n; z++)
            for (int x = 0; x < n; x++) {
                int xa = Math.max(0, x - r), za = Math.max(0, z - r), xb = Math.min(n, x + r + 1), zb = Math.min(n, z + r + 1);
                mean[z * n + x] = (sums[zb * (n + 1) + xb] - sums[za * (n + 1) + xb] - sums[zb * (n + 1) + xa] + sums[za * (n + 1) + xa]) / ((xb - xa) * (zb - za));
            }
        long x0 = column * (long) size(), z0 = row * (long) size();
        return (x, z, out) -> {
            double u = Math.max(0, Math.min(n - 1.001, (x - x0 + 0.5) / every - 0.5)), v = Math.max(0, Math.min(n - 1.001, (z - z0 + 0.5) / every - 0.5));
            int i = (int) u, j = (int) v;
            double a = u - i, b = v - j;
            out[0] = (float) metres(x - x0 + 0.5, z - z0 + 0.5);
            out[1] = (float) ((1 - b) * ((1 - a) * mean[j * n + i] + a * mean[j * n + i + 1]) + b * ((1 - a) * mean[(j + 1) * n + i] + a * mean[(j + 1) * n + i + 1]));
        };
    }

    @Override
    public double top(double x, double z) {
        return HeightConverter.blocksOverSea(metres(x, z), scale) + 0.5;
    }

    @Override
    public List<double[]> water() {
        return water;
    }
}
