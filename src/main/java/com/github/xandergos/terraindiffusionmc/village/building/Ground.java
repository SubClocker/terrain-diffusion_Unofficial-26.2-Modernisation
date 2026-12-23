package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/** Work on natural ground, for buildings whose plot is not levelled for them: a terrace for a house, a path that climbs with the slope. */
final class Ground {
    /** A path that ends at the height it comes to. */
    static final int OPEN = Integer.MIN_VALUE;

    private final Kit k;
    private final Look l;

    /** Paths of trodden earth with steps only where they rise, or of stone and gravel. */
    private final boolean soft;
    /** What was laid: {x, row somebody walks on, z}. */
    final List<int[]> laid = new ArrayList<>();

    Ground(Kit k, Look l) { this(k, l, false); }

    Ground(Kit k, Look l, boolean soft) {
        this.k = k;
        this.l = l;
        this.soft = soft;
    }

    /** The ground's own cover, where earth has been moved. */
    BlockState cover() { return B(l.t == Tradition.DESERT ? "sand" : "grass_block"); }

    BlockState earth() { return B(l.t == Tradition.DESERT ? "sandstone" : "dirt"); }

    /** Levels a rectangle for a house at row 0: earth and rough stone below, open above. */
    void level(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            int g = k.ground(x, z);
            boolean edge = x == x0 || z == z0 || x == x1 || z == z1;
            for (int y = Math.max(-30, g - 1); y < -1; y++) k.set(x, y, z, edge ? l.stone.at(x, y, z) : B("dirt"));
            if (g != 0) k.set(x, -1, z, cover());
            for (int y = 0; y <= g; y++) k.set(x, y, z, Frame.AIR);
        }
    }

    /**
     * A path over the natural ground from corner to corner; where the ground is steeper than a stair it is dug in or banked up.
     * {@code end}: the row it has to arrive at, or {@link #OPEN}.
     */
    void trail(int level, int end, int[]... p) {
        List<int[]> c = new ArrayList<>();
        for (int i = 0; i + 1 < p.length; i++) {
            int x = p[i][0], z = p[i][1], tx = p[i + 1][0], tz = p[i + 1][1], n = Math.abs(tx - x) + Math.abs(tz - z), sx = 0, sz = 0;
            for (int j = 0; j < n; j++) {
                c.add(new int[]{x, z});
                boolean along = tx == x || tz != z && Math.abs(sz + 1) * Math.abs(tx - p[i][0]) <= Math.abs(sx + 1) * Math.abs(tz - p[i][1]);
                if (along) { z += Integer.signum(tz - z); sz++; } else { x += Integer.signum(tx - x); sx++; }
            }
        }
        c.add(p[p.length - 1]);
        int y = level;
        for (int i = 0; i < c.size(); i++) {
            int x = c.get(i)[0], z = c.get(i)[1], g = k.ground(x, z), left = c.size() - 1 - i,
                    to = i == 0 ? level : Math.max(y - 1, Math.min(y + 1, end == OPEN ? g : Math.max(end - left, Math.min(end + left, g))));
            Direction go = i == 0 ? null : Tower.toward(c.get(i - 1), c.get(i));
            if (i > 0 && to != y) {
                int[] b = to > y ? c.get(i - 1) : c.get(i);
                int low = Math.min(y, to);
                if (k.free(b[0], low, b[1])) k.set(b[0], low, b[1], stair(l.p.rubbleStairs(), to > y ? go : go.getOpposite(), false));
            }
            y = to;
            pave(x, y, z);
            if (go != null && k.h(x, 5, z) < 0.6) { Direction s = go.getClockWise(); if (Math.abs(k.ground(x + s.getStepX(), z + s.getStepZ()) - y) < 1) pave(x + s.getStepX(), y, z + s.getStepZ()); }
        }
    }

    private void pave(int x, int y, int z) {
        if (k.drawn(x, y - 1, z) && !k.at(x, y - 1, z).is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)) return;
        double q = Stonework.patch(k.worldX(x, z), 0, k.worldZ(x, z), 3, 1, 43);
        int g = k.ground(x, z);
        for (int j = Math.max(-30, g - 1); j < y - 1; j++) k.set(x, j, z, l.stone.at(x, j, z));
        if (soft) k.set(x, y - 1, z, B(l.t == Tradition.DESERT ? q < 0.5 ? "smooth_sandstone" : "sandstone" : q < 0.5 && !l.p.arid() ? "dirt_path" : q < 0.8 ? "coarse_dirt" : "gravel"));
        else k.set(x, y - 1, z, q < 0.4 || l.t == Tradition.DESERT ? l.p.rubble() : q < 0.7 ? B("gravel") : B(l.p.arid() ? "coarse_dirt" : "dirt_path"));
        laid.add(new int[]{x, y, z});
        for (int j = y; j <= Math.max(y + 1, g); j++) if (j > y || !(k.at(x, j, z).getBlock() instanceof net.minecraft.world.level.block.StairBlock)) k.set(x, j, z, Frame.AIR);
    }
}
