package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

/**
 * Land for the distant view, from what the explorer's map is made of and stores: whichever of the two asks first makes it
 * for both. Every call may take long and gives way to all other ground ({@link LocalTerrainProvider.Wish#background}):
 * {@link LocalTerrainProvider.Unwanted} then, and it can be asked for again.
 */
public final class FarGround {
    /** Points along a side of a tile of finished or smooth ground. */
    public static final int SIDE = ExplorerTiles.T;
    /** The levels there are: finished ground of 1, 2 and 4 points of the model, smooth ground of 8, the coarse cells of 256. */
    public static final int FINISHED = ExplorerTiles.MAX_LEVEL, SMOOTH = 3, COARSE = 8;
    /** Smooth ground is asked for in pieces of so many points a side, so that others get their turn in between. */
    private static final int PIECE = 64;

    private FarGround() {
    }

    public static int side(int level) {
        return level == COARSE ? ExplorerTiles.C : SIDE;
    }

    /** Whether there is ground at all so far out. */
    public static boolean exists(int level, int ti, int tj) {
        return level == COARSE ? ExplorerTiles.validClimateIndex(ti, tj)
                : Math.max(Math.abs((long) ti), Math.abs((long) tj)) * SIDE <= (1L << 24) >> level;
    }

    /** The satellite colour of a biome (sRGB). */
    public static int satellite(int biome) {
        return ExplorerPaint.satBiome(biome, 0);
    }

    /** The tile of a level whose first point is ({@code tj}, {@code ti}) times its side (x, z). */
    public static FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) throws Exception {
        return level == COARSE ? coarse(ti, tj, wish) : level == SMOOTH ? smooth(ti, tj, wish) : finished(level, ti, tj, wish);
    }

    private static FarTile finished(int level, int ti, int tj, LocalTerrainProvider.Wish wish) throws Exception {
        int n = SIDE, s = ExplorerTiles.S, pad = ExplorerTiles.PAD;
        byte[] bytes = ExplorerTiles.quietly("b", level, ti, tj, wish);
        ByteBuffer base = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        byte[] biome = ExplorerTiles.quietly("m", level, ti, tj, wish);
        float[] metres = new float[n * n];
        int[] colour = new int[n * n];
        for (int r = 0, p = 0; r < n; r++) {
            for (int c = 0; c < n; c++, p++) metres[p] = base.getFloat(4 * ((r + pad) * s + c + pad));
        }
        int kind = 4 * s * s + 2 * n * n, has = ExplorerTiles.SURFACE_AT, at = has + n * n / 8, wet = (bytes.length - at) / 3;
        FarTile.Water water = wet <= 0 ? null : new FarTile.Water(new byte[n * n], new short[n * n]);
        for (int p = 0, k = 0; p < n * n; p++) {
            boolean dry = bytes[kind + p] == 0;
            if (water != null && (bytes[has + (p >> 3)] >> (p & 7) & 1) != 0) {
                water.surface()[p] = base.getShort(at + 2 * k);
                water.share()[p] = bytes[at + 2 * wet + k++];
                dry = false;
            }
            colour[p] = metres[p] <= 0 && dry ? -1 : ExplorerPaint.satBiome(biome[p] & 0xff, 0);
        }
        return new FarTile(1 << level, n, metres, water, colour, biome, null);
    }

    /** The ground the decoder adds its detail to: right within a few tens of metres, made by one model instead of two. */
    private static FarTile smooth(int ti, int tj, LocalTerrainProvider.Wish wish) throws Exception {
        int n = SIDE, cells = n * (1 << SMOOTH) / 256;
        float[] metres = new float[n * n];
        for (int i = 0; i < n; i += PIECE) {
            for (int j = 0; j < n; j += PIECE) {
                int li = ti * n + i, lj = tj * n + j;
                float[] piece = LocalTerrainProvider.forWish(wish, () -> LocalTerrainProvider.getLowfreq(li, lj, li + PIECE, lj + PIECE));
                for (int r = 0; r < PIECE; r++) System.arraycopy(piece, r * PIECE, metres, (i + r) * n + j, PIECE);
            }
        }
        // the colour of the coarse cells around, those at sea left out
        int[] at = new int[(cells + 2) * (cells + 2)];
        int ci = ti * cells - 1, cj = tj * cells - 1;
        Map<Long, FarTile> around = new HashMap<>();   // (at most four, asked for a hundred times)
        for (int r = 0; r < cells + 2; r++) {
            for (int c = 0; c < cells + 2; c++) {
                int bi = Math.floorDiv(ci + r, ExplorerTiles.C), bj = Math.floorDiv(cj + c, ExplorerTiles.C);
                FarTile t = around.get((long) bi << 32 ^ bj & 0xffffffffL);
                if (t == null) around.put((long) bi << 32 ^ bj & 0xffffffffL, t = coarse(bi, bj, wish));
                at[r * (cells + 2) + c] = t.colour()[Math.floorMod(ci + r, ExplorerTiles.C) * ExplorerTiles.C + Math.floorMod(cj + c, ExplorerTiles.C)];
            }
        }
        int[] colour = new int[n * n];
        for (int r = 0, p = 0; r < n; r++) {
            for (int c = 0; c < n; c++, p++) {
                double u = (r + 0.5) * cells / n + 0.5, v = (c + 0.5) * cells / n + 0.5;
                int a = (int) u, b = (int) v, k = a * (cells + 2) + b;
                int mix = ExplorerVegetation.blend(at[k], at[k + 1], at[k + cells + 2], at[k + cells + 3], u - a, v - b);
                colour[p] = metres[p] <= 0 ? -1 : mix < 0 ? GREY : mix;
            }
        }
        return new FarTile(1 << SMOOTH, n, metres, null, colour, null, null);
    }

    /** (land where the coarse cells have none) */
    private static final int GREY = 0x8A8F76;

    /** Mean heights of the coarse cells. */
    private static FarTile coarse(int ti, int tj, LocalTerrainProvider.Wish wish) throws Exception {
        int n = ExplorerTiles.C;
        ByteBuffer b = ByteBuffer.wrap(ExplorerTiles.quietly("c", 0, ti, tj, wish)).order(ByteOrder.LITTLE_ENDIAN);
        float[] metres = new float[n * n];
        int[] colour = new int[n * n];
        int sat = channel("sat"), mean = channel("temp"), swing = channel("amp");
        FarTile.Climate climate = new FarTile.Climate(new float[n * n], new float[n * n]);
        for (int p = 0; p < n * n; p++) {
            metres[p] = b.getFloat(4 * p);
            colour[p] = (int) b.getFloat(4 * (sat + p));
            climate.mean()[p] = b.getFloat(4 * (mean + p));
            climate.swing()[p] = b.getFloat(4 * (swing + p));
        }
        return new FarTile(1 << COARSE, n, metres, null, colour, null, climate);
    }

    private static int channel(String name) {
        return java.util.Arrays.asList(ExplorerTiles.CLIMATE_CHANNELS).indexOf(name) * ExplorerTiles.C * ExplorerTiles.C;
    }
}
