package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.core.BranchMesh;
import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;

import java.util.Random;

/**
 * Stems on sloping ground: how far the lower end of a stem hangs over the ground at most, for all thicknesses and slopes
 * of several angles that face any way. And a checksum of many pieces of wood on level ground, to compare two versions.
 */
public final class StemFootCheck {
    private static final int[] ANGLES = {0, 20, 33, 45, 60};

    public static void main(String[] a) {
        boolean good = true;
        for (boolean palm : new boolean[]{false, true}) {
            StringBuilder line = new StringBuilder(palm ? "palm stems:" : "stems:");
            for (int angle : ANGLES) {
                float worst = -9;
                int which = 0;
                for (int r : palm ? new int[]{2, 3, 4, 5, 6} : Wood.BRANCH_RADII) {
                    for (int way = 0; way < 360; way += 15) {
                        float gap = gap(palm ? Wood.palm(Dirs.DOWN, r, 0, 0, 0) : Wood.branch(Dirs.DOWN, r, 0), Math.tan(Math.toRadians(angle)), Math.toRadians(way));
                        if (gap > worst) {
                            worst = gap;
                            which = r;
                        }
                    }
                }
                good &= worst <= 0;
                line.append(String.format(java.util.Locale.ROOT, " %d deg %+.3f (radius %d);", angle, worst, which));
            }
            System.out.println(line + " lower end over the ground at most, in blocks");
        }
        System.out.println("level ground: checksum " + Long.toHexString(level()));
        System.out.println((good ? "PASS" : "FAIL") + " no stem hangs over the ground");
        if (!good) {
            System.exit(1);
        }
    }

    /** The highest place of a stem's lower rim over a plane of ground through the middle of the cell's floor. */
    private static float gap(int wood, double slope, double way) {
        double sx = slope * Math.cos(way), sz = slope * Math.sin(way);
        BranchMesh.View v = new BranchMesh.View() {
            @Override
            public int wood(int x, int y, int z) {
                return x == 0 && z == 0 && y >= 0 && y < 4 ? wood : 0;
            }

            @Override
            public boolean solid(int x, int y, int z) {
                return y < 0;
            }

            @Override
            public float ground(int x, int y, int z, float px, float pz) {
                return (float) (sx * (x + px - 0.5) + sz * (z + pz - 0.5)) - y;
            }
        };
        float[] low = {9};
        new BranchMesh().emit(v, 0, 0, 0, wood, (xyz, uv, nx, ny, nz, t) -> {
            for (int i = 0; i < 4; i++) {
                low[0] = Math.min(low[0], xyz[i * 3 + 1]);
            }
        });
        float[] gap = {-9};
        new BranchMesh().emit(v, 0, 0, 0, wood, (xyz, uv, nx, ny, nz, t) -> {
            for (int i = 0; i < 4; i++) {
                if (xyz[i * 3 + 1] < low[0] + 1e-4f) {
                    gap[0] = Math.max(gap[0], xyz[i * 3 + 1] - v.ground(0, 0, 0, xyz[i * 3], xyz[i * 3 + 2]));
                }
            }
        });
        return gap[0];
    }

    private static long level() {
        Random random = new Random(5);
        int n = 9;
        long[] sum = {0};
        for (int round = 0; round < 60; round++) {
            int[] cells = new int[n * n * n];
            for (int i = 0; i < cells.length; i++) {
                int k = random.nextInt(10), r = Wood.BRANCH_RADII[random.nextInt(Wood.BRANCH_RADII.length)], d = random.nextInt(3) == 0 ? random.nextInt(Dirs.COUNT) : Dirs.DOWN;
                cells[i] = k < 5 ? 0 : k < 8 ? Wood.branch(d, r, 0) : k == 8 ? Wood.palm(Dirs.DOWN, 2 + random.nextInt(4), 0, 0, 0)
                        : Wood.core(Wood.CORE_RADII[random.nextInt(Wood.CORE_RADII.length)], 0);
            }
            BranchMesh.View v = new BranchMesh.View() {
                @Override
                public int wood(int x, int y, int z) {
                    return x < 0 || y < 0 || z < 0 || x >= n || y >= n || z >= n ? 0 : cells[(y * n + z) * n + x];
                }

                @Override
                public boolean solid(int x, int y, int z) {
                    return y < 0 || wood(x, y, z) == 0 && (x + z & 1) == 0;
                }
            };
            BranchMesh mesh = new BranchMesh();
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != 0) {
                    mesh.emit(v, i % n, i / n / n, i / n % n, cells[i], (xyz, uv, nx, ny, nz, t) -> {
                        for (int j = 0; j < 12; j++) {
                            sum[0] = sum[0] * 31 + Float.floatToRawIntBits(xyz[j]);
                        }
                        for (int j = 0; j < 8; j++) {
                            sum[0] = sum[0] * 31 + Float.floatToRawIntBits(uv[j]);
                        }
                    });
                }
            }
        }
        return sum[0];
    }
}
