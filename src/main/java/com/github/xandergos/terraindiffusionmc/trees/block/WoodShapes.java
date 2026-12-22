package com.github.xandergos.terraindiffusionmc.trees.block;

import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.HashMap;
import java.util.Map;

/** Collision and outline shapes of branches and trunks: a few boxes each, worked out once. */
final class WoodShapes {
    private static final VoxelShape[] BRANCH = new VoxelShape[Dirs.COUNT * (Wood.MAX_BRANCH + 1)];
    private static final Map<Integer, VoxelShape> TRUNK = new HashMap<>();

    private WoodShapes() {
    }

    static {
        for (int d = 0; d < Dirs.COUNT; d++) {
            for (int r = 1; r <= Wood.MAX_BRANCH; r++) BRANCH[d * (Wood.MAX_BRANCH + 1) + r] = branch(d, r);
        }
        for (int r : Wood.CORE_RADII) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) if (Wood.inDisc(r, dx, dz)) TRUNK.put(key(r, dx, dz), disc(r, dx, dz));
            }
        }
    }

    /** A branch running straight through its cell from its parent's side. */
    static VoxelShape branchShape(int dir, int radius) {
        return BRANCH[dir * (Wood.MAX_BRANCH + 1) + radius];
    }

    /** The part of a trunk layer in the cell (dx, dz) from its core. */
    static VoxelShape trunkShape(int radius, int dx, int dz) {
        VoxelShape s = TRUNK.get(key(radius, dx, dz));
        return s == null ? Shapes.block() : s;
    }

    private static int key(int r, int dx, int dz) {
        return r * 25 + (dz + 2) * 5 + dx + 2;
    }

    private static VoxelShape branch(int d, int r) {
        // a round branch is a little narrower than its box
        double h = r * 0.92 / 16.0;
        int x = Dirs.DX[d], y = Dirs.DY[d], z = Dirs.DZ[d];
        int axes = Math.abs(x) + Math.abs(y) + Math.abs(z);
        if (axes == 1) {
            return Shapes.box(x != 0 ? 0 : 0.5 - h, y != 0 ? 0 : 0.5 - h, z != 0 ? 0 : 0.5 - h,
                    x != 0 ? 1 : 0.5 + h, y != 0 ? 1 : 0.5 + h, z != 0 ? 1 : 0.5 + h);
        }
        // slanting: boxes along the diagonal
        int steps = r >= 6 ? 2 : r >= 3 ? 3 : 4;
        VoxelShape s = Shapes.empty();
        for (int i = 0; i < steps; i++) {
            double t = (i + 0.5) / steps - 0.5, e = 0.5 / steps;
            double w = Math.max(h, e);
            double cx = 0.5 + x * t, cy = 0.5 + y * t, cz = 0.5 + z * t;
            s = Shapes.or(s, Shapes.box(lo(cx - w), lo(cy - w), lo(cz - w), hi(cx + w), hi(cy + w), hi(cz + w)));
        }
        return s.optimize();
    }

    private static double lo(double v) {
        return Math.max(0, Math.round(v * 16) / 16.0);
    }

    private static double hi(double v) {
        return Math.min(1, Math.round(v * 16) / 16.0);
    }

    private static VoxelShape disc(int r, int dx, int dz) {
        VoxelShape s = Shapes.empty();
        for (int i = 0; i < 4; i++) {
            // columns four sixteenths wide, as long as the disc is there
            double x0 = dx * 16 - 8 + i * 4, m = Math.min(Math.abs(x0 + 1), Math.abs(x0 + 3));
            if (m >= r) continue;
            double half = Math.sqrt(r * r - m * m);
            double z0 = Math.max(0, -half - (dz * 16 - 8)), z1 = Math.min(16, half - (dz * 16 - 8));
            z0 = Math.round(z0);
            z1 = Math.round(z1);
            if (z1 <= z0) continue;
            s = Shapes.or(s, Shapes.box(i * 4 / 16.0, 0, z0 / 16.0, (i + 1) * 4 / 16.0, 1, z1 / 16.0));
        }
        return s.isEmpty() ? Shapes.box(0.25, 0, 0.25, 0.75, 1, 0.75) : s.optimize();
    }
}
