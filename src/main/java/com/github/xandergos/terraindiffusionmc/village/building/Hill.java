package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * A small chapel on the hill above a village: a path with steps climbs from the lane over the natural ground to a terrace behind a low wall,
 * with a seat to look out from and a tree. The chapel itself is one of those that stand at the roads ({@link Wayside}).
 */
final class Hill {
    private final Kit k;
    private final Look l;
    private final int w, d, c;

    private Hill(Kit k) {
        this.k = k;
        this.l = new Shell(k).l;
        this.w = k.w;
        this.d = k.d;
        this.c = w / 2;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Hill b = new Hill(new Kit(s, canvas));
        b.chapel();
        b.k.flush();
    }

    private void chapel() {
        boolean round = k.s.variant() == 1, left = k.roll(1) < 0.5;
        int cw = round ? 9 : 5, cd = round ? 10 : 9, z0 = d - cd - 2, front = z0 - 3;   // the terrace: chapel, a walk round it, three rows before the door
        // as high as the hill, and never higher than the path can climb
        int bend = Math.max(2, front / 2), way = front + 2 * (c - 2), top = 0;
        for (int x = c - 2; x <= c + 2; x += 2) for (int z = z0; z < d; z += 3) top += k.ground(x, z);
        top = Math.round(top / (3f * ((d - z0 + 2) / 3)));
        top = Math.max(2 - way, Math.min(way - 2, top));
        int at = top, side = left ? 1 : w - 2;
        Ground g = new Ground(k, l);
        k.lift(at, () -> {
            g.level(0, front, w - 1, d - 1);
            k.view(c - cw / 2, z0, cw, cd, Direction.NORTH, () -> new Wayside(k).inner(round ? 3 : 2));
            for (int z = front; z < z0; z++) for (int x = c - 1; x <= c + 1; x++) if (x == c || k.h(x, 3, z) < 0.4) k.set(x, -1, z, l.stone.at(x, -1, z));
            // a low wall where the terrace stands above the slope, open at the path
            for (int x = 0; x < w; x++) for (int z = front; z < d; z++) {
                boolean rim = x == 0 || x == w - 1 || z == front || z == d - 1;
                if (!rim) continue;
                if (k.ground(x, z) < 0) k.set(x, -1, z, l.stone.at(x, -1, z));   // stone up to the edge
                if (x == c && z == front) continue;
                if (k.ground(x, z) < -1 || Math.abs(x - c) == 1 && z == front) k.set(x, 0, z, l.stoneWall);
            }
            for (int o = -1; o <= 1; o += 2) k.set(c + o, 0, front, l.p.dressed());
            k.set(left ? c + 1 : c - 1, 1, front, B("lantern"));
            // a seat with its back to the wall
            int sx = left ? w - 2 : 1;
            for (int i = 0; i < 2; i++) k.set(sx, 0, front + 1 + i, stair(l.boardStair, left ? Direction.EAST : Direction.WEST, false));
        });
        // from the lane up in a bend
        g.trail(0, at, new int[]{c, 0}, new int[]{c, 1}, new int[]{side, 1}, new int[]{side, bend}, new int[]{c, bend}, new int[]{c, front});
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
        // a tree on the slope beside the path
        int tx = left ? w - 3 : 2, tz = Math.max(2, bend - 1), ty = k.ground(tx, tz);
        if (k.drawn(tx, ty - 1, tz) || k.drawn(tx, ty, tz) || k.tree(tx, ty, tz, l.t)) return;
        for (int y = 0; y < 2; y++) k.set(tx, ty + y, tz, B("azalea_leaves").trySetValue(BlockStateProperties.PERSISTENT, true));
    }
}
