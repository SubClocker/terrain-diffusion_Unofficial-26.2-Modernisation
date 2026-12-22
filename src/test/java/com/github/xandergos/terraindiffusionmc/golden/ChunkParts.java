package com.github.xandergos.terraindiffusionmc.golden;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;

/** What a chunk is filled with at scale 8: the ground's density and the water and air over it, asked for in the game's order. */
final class ChunkParts implements DensityFunction.FunctionContext, DensityFunction.ContextProvider {
    private static final int BOTTOM = -784, HEIGHT = 2816, SEA = -656;

    private int cellX, cellY, cellZ, index;

    /** One number per chunk for n x n chunks from chunk (cx, cz) on. */
    static long[] run(int cx, int cz, int n) {
        // (what the loading of a world sets: its limits, and that its rivers are ours)
        HeightConverter.setWorldLimits(SEA, BOTTOM + HEIGHT - 1);
        RiverWater.setActive(true);
        long[] out = new long[n * n];
        for (int k = 0; k < out.length; k++) out[k] = new ChunkParts().chunk((cx + k % n) * 16, (cz + k / n) * 16);
        return out;
    }

    private long chunk(int x0, int z0) {
        Aquifer.FluidStatus sea = new Aquifer.FluidStatus(SEA, Blocks.WATER.defaultBlockState());
        Aquifer.FluidPicker fluids = RiverWater.wrap((x, y, z) -> sea, Blocks.WATER.defaultBlockState());
        TerrainDiffusionDensityFunction ground = new TerrainDiffusionDensityFunction();
        double[] cell = new double[4 * 8 * 4];
        long h = 0;
        for (cellX = x0; cellX < x0 + 16; cellX += 4)
            for (cellZ = z0; cellZ < z0 + 16; cellZ += 4)
                for (cellY = BOTTOM + HEIGHT - 8; cellY >= BOTTOM; cellY -= 8) {
                    ground.fillArray(cell, this);
                    for (index = 0; index < cell.length; index++) {
                        long d = Double.doubleToRawLongBits(cell[index]);
                        h = (h ^ d ^ d >>> 32) * 0x100000001B3L;
                        if (cell[index] > 0) continue;
                        BlockState s = fluids.computeFluid(blockX(), blockY(), blockZ()).at(blockY());
                        h = (h ^ Block.getId(s)) * 0x100000001B3L;
                    }
                }
        return h;
    }

    @Override
    public int blockX() {
        return cellX + (index >> 2 & 3);
    }

    @Override
    public int blockY() {
        return cellY + 7 - (index >> 4);
    }

    @Override
    public int blockZ() {
        return cellZ + (index & 3);
    }

    @Override
    public DensityFunction.FunctionContext forIndex(int i) {
        index = i;
        return this;
    }

    @Override
    public void fillAllDirectly(double[] output, DensityFunction function) {
        for (index = 0; index < output.length; index++) output[index] = function.compute(this);
    }

    /**
     * Makes the tiles around a chunk steep, with rivers in the hollows, so that there are cliffs whatever ground the models
     * drew. (The tiles are changed in the provider's cache: for a place that no other part looks at.)
     */
    static void steepen(int cx, int cz) {
        for (int k = 0; k < 9; k++) {
            int bx = ((cx * 16 >> 8) + k % 3 - 1) * 256, bz = ((cz * 16 >> 8) + k / 3 - 1) * 256;
            LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(bz, bx, bz + 256, bx + 256);
            for (int j = 0; j < 256; j++)
                for (int i = 0; i < 256; i++) {
                    double x = bx + i, z = bz + j, v = 6 * Math.abs(Math.sin(x / 37) * Math.cos(z / 53 + Math.sin(x / 90)));
                    d.heightmap[j][i] = (short) (400 + 130 * (Math.floor(v) + Math.pow(v - Math.floor(v), 6)));
                    if (d.water != null && v < 0.36) d.water[j][i] = (short) (420 + (bz + j) / 64 % 3 * 12);
                }
        }
    }
}
