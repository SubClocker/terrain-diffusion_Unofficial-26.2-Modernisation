package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * A small chapel on the hill above a village: a trodden path with steps climbs from the lane to a little terrace that is half heaped up and
 * half dug into the slope, with a low wall and a seat to look out from. The chapel itself is one of those that stand at the roads
 * ({@link Wayside}); a large tree belongs beside it ({@link BuildingCatalogue#PLACE_TREE}), which the village plants with its others.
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
        boolean round = k.s.variant() == 1;
        int o = k.roll(1) < 0.5 ? -1 : 1, cw = round ? 9 : 5, cd = round ? 10 : 9, z0 = d - cd - 1, front = z0 - 2, half = round ? 4 : 3;
        // no higher than two blocks over the slope before it, dug into the slope behind it
        double low = 0, back = 0;
        for (int x = -2; x <= 2; x += 2) { low += k.ground(c + x, front) / 3.0; back += k.ground(c + x, d - 2) / 3.0; }
        int way = front + 4, top = (int) Math.round(back >= low ? Math.min(low + 2, back) : Math.min(low, back + 2));
        top = Math.max(2 - way, Math.min(way - 2, top));
        Ground g = new Ground(k, l, true);
        boolean[][] flat = new boolean[w][d];
        for (int x = 0; x < w; x++) for (int z = front; z < d; z++) {   // the corners cut off
            int cut = Math.max(0, front + 2 - z) + Math.max(0, z - d + 2);
            flat[x][z] = Math.abs(x - c) <= half - Math.min(cut, half - 2);
        }
        int at = top;
        for (int x = 0; x < w; x++) for (int z = front; z < d; z++) {
            int y = k.ground(x, z);
            if (!flat[x][z]) {
                // a wall holds the slope above the terrace
                if (y > at + 1 && beside(flat, x, z)) for (int v = at; v < y; v++) k.set(x, v, z, l.stone.at(x, v, z));
                continue;
            }
            boolean rim = !(in(flat, x - 1, z) && in(flat, x + 1, z) && in(flat, x, z - 1) && in(flat, x, z + 1));
            for (int v = Math.max(-30, y - 1); v < at - 1; v++) k.set(x, v, z, rim ? l.stone.at(x, v, z) : g.earth());
            k.set(x, at - 1, z, rim && y < at ? l.stone.at(x, at - 1, z) : g.cover());
            for (int v = at; v <= y; v++) k.set(x, v, z, Frame.AIR);
        }
        k.lift(at, () -> {
            k.view(c - cw / 2, z0, cw, cd, Direction.NORTH, () -> new Wayside(k).inner(round ? 3 : 2));
            for (int z = front; z < z0; z++) k.set(c, -1, z, l.stone.at(c, -1, z));
            // a rim to sit on where the slope falls away, open at the path between two posts
            for (int x = 0; x < w; x++) for (int z = front; z < z0 + 2; z++) {
                if (x == c || !flat[x][z] || in(flat, x - 1, z) && in(flat, x + 1, z) && in(flat, x, z - 1) || k.drawn(x, 0, z)) continue;
                boolean post = z == front && Math.abs(x - c) == 1;
                if (post) k.set(x, 0, z, l.p.dressed()); else if (k.ground(x, z) < 0) k.set(x, 0, z, Kit.bottom(l.stoneSlab));
            }
            k.set(c - o, 1, front, B("lantern"));
            for (int i = 2; i < 4; i++) if (flat[c + o * i][front + 1] && !k.drawn(c + o * i, 0, front + 1)) k.set(c + o * i, 0, front + 1, stair(l.boardStair, Direction.SOUTH, false));   // a seat to look out from
        });
        // from the lane up the slope in a bend
        int side = c + o * (w / 2 - 2), mid = front / 2;
        g.trail(0, at, new int[]{c, 0}, new int[]{c, 1}, new int[]{side, mid}, new int[]{c, front - 2}, new int[]{c, front - 1}, new int[]{c, front});
        bank(g, flat, at, front);
        k.doorAt(c, -1, BuildingCatalogue.DOOR_FRONT);
        k.mark(BuildingCatalogue.PLACE_TREE, c - o * (w / 2 + 3), k.ground(o > 0 ? 0 : w - 1, z0 + 3), z0 + 3);
    }

    /** Earth heaped against the foot of the terrace and on both sides of the path, falling away by a block for each block. */
    private void bank(Ground g, boolean[][] flat, int top, int front) {
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            if (flat[x][z]) continue;
            int y = k.ground(x, z), to = y;
            boolean path = false;
            for (int[] p : g.laid) {
                int m = Math.abs(p[0] - x) + Math.abs(p[2] - z);
                path |= m == 0;
                if (m < 5) to = Math.max(to, p[1] - Math.max(0, m - 1));
            }
            if (path) continue;
            for (int a = Math.max(0, x - 5); a <= Math.min(w - 1, x + 5); a++) for (int b = Math.max(front, z - 5); b <= Math.min(d - 1, z + 5); b++)
                if (flat[a][b]) to = Math.max(to, top - 1 - (int) Math.round(Math.hypot(a - x, b - z)));
            to = Math.min(to, y + Math.min(Math.min(x, w - 1 - x), 3) + 1);   // it runs out at the edge of the plot
            for (int v = y - 1; v < to && to > y; v++) if (!k.drawn(x, v, z)) k.set(x, v, z, v == to - 1 ? g.cover() : g.earth());
        }
    }

    private boolean in(boolean[][] flat, int x, int z) { return x >= 0 && z >= 0 && x < w && z < d && flat[x][z]; }

    private boolean beside(boolean[][] flat, int x, int z) {
        for (int a = -1; a < 2; a++) for (int b = -1; b < 2; b++) if (in(flat, x + a, z + b)) return true;
        return false;
    }
}
