package com.github.xandergos.terraindiffusionmc.smooth;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Where the ground is, for everything that stands on it: roots, snow, waves on a beach. Read only, on the
 * server and on the client. With smooth terrain off, and on blocks that stay cubes, it is the top of the
 * blocks, so it can be asked in any case.
 *
 * <p>A level is to be asked on its own thread: from another its chunks cannot be seen, and there is no
 * ground. World generation can ask the region it works on, from its own thread; that is some tens of
 * microseconds for each question.
 */
public final class SmoothGround {
    /** How far above and below the given height ground is looked for. */
    public static final double RANGE = 2;

    private SmoothGround() {
    }

    /** The height of the ground at (x, z) that is nearest to y; NaN if there is none within {@link #RANGE} blocks. */
    public static double height(BlockGetter level, double x, double y, double z) {
        return find(level, x, y, z, null);
    }

    /**
     * The direction straight out of that ground, of length 1.
     *
     * @return false if there is no ground; {@code out} is not touched then
     */
    public static boolean normal(BlockGetter level, double x, double y, double z, Vector3f out) {
        return !Double.isNaN(find(level, x, y, z, out));
    }

    private static double find(BlockGetter level, double x, double y, double z, @Nullable Vector3f normal) {
        SurfaceView view = view(level);
        boolean smooth = SmoothTerrain.mode() != SmoothTerrain.Mode.OFF;
        double best = Double.NaN, away = RANGE;
        int bx = floor(x), bz = floor(z);
        for (int by = floor(y + RANGE); by >= floor(y - RANGE) - 1; by--) {
            if (Math.abs(by + 1 - y) <= away && (view.cell(bx, by, bz) & SmoothCells.SOLID) != 0
                    && (view.cell(bx, by + 1, bz) & SmoothCells.SOLID) == 0 && !(smooth && view.open(bx, by, bz) >= 0)) {
                best = by + 1;
                away = Math.abs(best - y);
                if (normal != null) {
                    normal.set(0, 1, 0);
                }
            }
        }
        SurfaceCollider ground = smooth ? SurfaceCollider.near(view, x, y - RANGE, z, x, y + RANGE, z) : null;
        if (ground != null) {
            double h = ground.top(x, y, z, away, normal);
            if (!Double.isNaN(h)) {
                return h;
            }
        }
        return best;
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }

    /** The surface of a level or of a part of one. */
    static SurfaceView view(BlockGetter level) {
        if (level instanceof SmoothLevel own) {
            SurfaceStore store = own.terrainDiffusion$surface();
            return store != null ? store : SurfaceView.direct(own.terrainDiffusion$cells());
        }
        return SurfaceView.direct(cells(level));
    }

    private static SmoothCells cells(BlockGetter level) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        LevelReader chunks = level instanceof LevelReader r && !(level instanceof Level) ? r : null;
        return (x, y, z) -> {
            if (level.isOutsideBuildHeight(y)) {
                return y < level.getMinY() ? SmoothCells.SOLID : 0;
            }
            return chunks != null && !chunks.hasChunk(x >> 4, z >> 4) ? SmoothCells.PINS : SmoothRules.bits(level.getBlockState(at.set(x, y, z)));
        };
    }
}
