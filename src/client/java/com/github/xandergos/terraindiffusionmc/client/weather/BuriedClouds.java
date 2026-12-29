package com.github.xandergos.terraindiffusionmc.client.weather;

import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Cells of the game's cloud layer that lie in the ground. The game draws its clouds as one flat layer, through mountains as well, so
 * every hollow at that height, a cave, a mine or a cellar, had sheets of cloud in it.
 *
 * <p>A cell is left out of the layer's mesh when the ground stands above it on every column it may lie over until the game makes its
 * next mesh. Beside a slope, and where the ground is not loaded, it stays: nobody outside may see a hole. So a rest remains in
 * hollows near a slope, but not round someone who stands where no light of the sky comes in: from there no hole in the sky is seen
 * either. Looked at only when the game makes a mesh anyway, which is when the camera or the layer has moved on by a cell.
 */
public final class BuriedClouds {
    /** Blocks along a cell of cloud, and from its lower face to its upper one. */
    public static final int CELL = 12, HIGH = 4;

    /** Cells to each side of a camera in the dark that are left out: 48 blocks, the cell it is in and the one it or the layer moves on by. */
    static final int ROUND = 48 / CELL + 2;

    /** For checks and pictures: 1 every cell stays, 2 as if the layer stood still. */
    static int without;

    /** The ground as the client knows it. */
    public interface Ground {
        /** The first free height over the ground of a block column, {@link Integer#MIN_VALUE} where the ground is not loaded. */
        int over(int x, int z);
    }

    /** The loaded chunks: ground, rock and what is built, without leaves. */
    public static Ground loaded(ClientLevel level) {
        return new Ground() {
            private int cx = Integer.MIN_VALUE, cz;
            private LevelChunk chunk;

            @Override
            public int over(int x, int z) {
                if (x >> 4 != cx || z >> 4 != cz) {
                    cx = x >> 4;
                    cz = z >> 4;
                    chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                }
                return chunk == null ? Integer.MIN_VALUE : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
            }
        };
    }

    private int[] at = new int[256];
    private long[] was = new long[256];
    private int taken;

    /**
     * Empties the buried cells of the layer until {@link #giveBack}.
     *
     * @param cells  the layer's cells, row by row, 0 where there is no cloud; it repeats every {@code width} and {@code height} cells
     * @param cellX  the cell the camera is in, as the mesh counts them
     * @param camX   where the camera is, blocks: the cell it is in begins up to {@link #CELL} blocks before it
     * @param bottom height of the layer's lower face
     * @param radius cells the mesh reaches in every direction
     * @param far    cells to look at in every direction: as far as ground is loaded
     * @param dark   whether no light of the sky comes to the camera
     * @return how many cells it emptied
     */
    public int empty(long[] cells, int width, int height, int cellX, int cellZ, double camX, double camZ, float bottom, int radius, int far, boolean dark, Ground ground) {
        taken = 0;
        // (a cell further out is the same one again, over other ground)
        far = Math.min(far, Math.min(width, height) - radius - 1);
        if (without == 1 || far < 0) return 0;
        // in squares of a cell's size, counted from the camera: cell d lies somewhere over the squares d and d + 1, whatever way the layer drifts
        int side = 2 * far + 2, x0 = (int) Math.floor(camX) - (far + 1) * CELL, z0 = (int) Math.floor(camZ) - (far + 1) * CELL;
        byte[] under = new byte[side * side];
        for (int j = 0; j <= 2 * far; j++)
            for (int i = 0; i <= 2 * far; i++) {
                int c = Math.floorMod(cellX + i - far, width) + Math.floorMod(cellZ + j - far, height) * width;
                if (cells[c] == 0) continue;
                boolean buried = true, near = dark && without == 0 && Math.max(Math.abs(i - far), Math.abs(j - far)) <= ROUND;
                for (int k = without == 2 ? 3 : 0; k < 4 && buried && !near; k++) buried = under(under, side, i + (k & 1), j + (k >> 1), x0, z0, bottom + HIGH, ground);
                if (!buried) continue;
                if (taken == at.length) {
                    at = Arrays.copyOf(at, 2 * taken);
                    was = Arrays.copyOf(was, 2 * taken);
                }
                at[taken] = c;
                was[taken++] = cells[c];
                cells[c] = 0;
            }
        return taken;
    }

    /** Whether all of a square, its far edge included, lies under ground of that height; each square is looked at once. */
    private static boolean under(byte[] known, int side, int i, int j, int x0, int z0, float high, Ground ground) {
        int n = j * side + i;
        if (known[n] != 0) return known[n] == 1;
        known[n] = 2;
        int ax = x0 + i * CELL, az = z0 + j * CELL;
        for (int z = az; z <= az + CELL; z++)
            for (int x = ax; x <= ax + CELL; x++) if (ground.over(x, z) < high) return false;
        known[n] = 1;
        return true;
    }

    /** Puts back what {@link #empty} took. */
    public void giveBack(long[] cells) {
        while (taken > 0) cells[at[--taken]] = was[taken];
    }
}
