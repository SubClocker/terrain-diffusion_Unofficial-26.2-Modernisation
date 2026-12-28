package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The mean height of a country for a {@link RockSource}: heights of the cells of 7.68 km the terrain itself is drawn from, evened
 * out over three of them. Whoever asks first has a block of cells worked out; the answers are the same whoever it is.
 */
final class CellHeights implements RockSource.Height {
    static final double CELL = 7680;
    private static final int N = 16;

    /** Heights (m) of 16 x 16 cells, row by row, the first at (col, row). */
    @FunctionalInterface
    interface Cells {
        float[] at(long col, long row);
    }

    private record Block(long col, long row, float[] heights) {
    }

    private final Cells cells;
    /** Cells around the world, 0 if it does not come round. */
    private final long round;
    private final AtomicReferenceArray<Block> blocks = new AtomicReferenceArray<>(256);

    /** @param round whether column {@link WorldPlanet#PERIOD_CELLS} is column 0 again */
    CellHeights(Cells cells, boolean round) {
        this.cells = cells;
        this.round = round ? WorldPlanet.PERIOD_CELLS : 0;
    }

    private Block block(long bc, long br) {
        int slot = (int) (RockDice.mix(bc * 31 + br) & 255);
        Block b = blocks.getAcquire(slot);
        if (b == null || b.col != bc || b.row != br) blocks.setRelease(slot, b = new Block(bc, br, cells.at(bc * N, br * N)));
        return b;
    }

    private double cell(long c, long r) {
        if (round > 0) c = Math.floorMod(c, round);
        return Math.max(-12_000, Math.min(12_000, block(c >> 4, r >> 4).heights[(int) (r & 15) << 4 | (int) (c & 15)]));
    }

    /** The mean over a cell counts at its middle. */
    @Override
    public double at(double x, double z) {
        double fx = x / CELL - 0.5, fz = z / CELL - 0.5;
        long c = (long) Math.floor(fx + 0.5), r = (long) Math.floor(fz + 0.5);
        double u = fx + 0.5 - c, v = fz + 0.5 - r, sum = 0;
        for (int j = -1; j <= 1; j++) {
            double wz = j < 0 ? 0.5 * (1 - v) * (1 - v) : j > 0 ? 0.5 * v * v : 0.75 - (v - 0.5) * (v - 0.5);
            for (int i = -1; i <= 1; i++) sum += wz * (i < 0 ? 0.5 * (1 - u) * (1 - u) : i > 0 ? 0.5 * u * u : 0.75 - (u - 0.5) * (u - 0.5)) * cell(c + i, r + j);
        }
        return sum;
    }
}
