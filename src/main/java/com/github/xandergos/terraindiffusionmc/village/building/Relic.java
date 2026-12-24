package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * What is left of an older church outside a village: the stones of its walls, high at one corner of the front and round the choir and gone
 * down to the knee between, arches of windows, stumps of pillars, and grass where the floor was. Somebody still keeps a light in the choir.
 */
final class Relic {
    private final Kit k;
    private final Look l;
    private final int w, d, c;
    private final boolean dry, large;
    /** The side on which the front still stands. */
    private final int o;

    private Relic(Kit k) {
        this.k = k;
        this.l = new Shell(k).l;
        k.last = null;   // its decay is drawn here
        this.w = k.w;
        this.d = k.d;
        this.c = w / 2;
        this.large = w > 12;
        this.dry = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA;
        this.o = k.roll(1) < 0.5 ? -1 : 1;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Relic b = new Relic(new Kit(s, canvas));
        b.ruin();
        b.k.flush();
    }

    private void ruin() {
        int half = large ? 5 : 3, z0 = 1, turn = d - 3 - half, r = half;
        boolean[][] wall = new boolean[w][d], in = new boolean[w][d];
        for (int x = 0; x < w; x++) for (int z = z0; z < d; z++) in[x][z] = Math.abs(x - c) < half && z > z0 && z <= turn || z > turn && Math.hypot(x - c, z - turn) < r - 0.4;
        for (int x = 1; x < w - 1; x++) for (int z = z0; z < d - 1; z++) {
            if (in[x][z]) continue;
            wall[x][z] = in[x - 1][z] || in[x + 1][z] || in[x][z - 1] || in[x][z + 1] || z == z0 && Math.abs(x - c) <= half || z <= turn && Math.abs(x - c) == half;
        }
        // the ground: flags that still lie, grass between them
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean flag = in[x][z] && k.h(x / 2, 3, z / 2) < 0.42 && k.h(x, 4, z) < 0.8 || x == c && z <= z0;
            k.set(x, -1, z, flag ? l.stone.at(x, -1, z) : B(l.t == Tradition.DESERT ? "sand" : dry ? "coarse_dirt" : l.p.wet() > 0.25 && k.h(x / 2, 5, z / 2) < 0.12 ? "moss_block" : "grass_block"));
            if (l.t == Tradition.DESERT) k.set(x, -2, z, B("sandstone"));
        }
        int[][] top = new int[w][d];
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) if (wall[x][z]) top[x][z] = height(x, z, z0, turn, half);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            int h = top[x][z];
            for (int y = 0; y < h; y++) k.set(x, y, z, l.stone.at(x, y, z));
            if (h < 1 || h > 5) continue;
            // a broken edge: half a stone where the wall goes down beside it
            double q = k.h(x, 6, z);
            if (q < 0.3) k.set(x, h, z, bottom(l.stoneSlab));
        }
        // the doorway, its arch where the wall over it stands
        for (int y = 0; y < 3; y++) k.set(c, y, z0, Frame.AIR);
        if (top[c + o][z0] > 3) {
            k.set(c + o, 2, z0, l.quoin.at(c + o, 2, z0));
            if (top[c][z0] > 3) k.set(c, 3, z0, l.lintel.at(c, 3, z0));
        }
        // windows, whole where there is wall over them, else a notch
        for (int z = z0 + 3; z <= turn; z += large ? 4 : 3) for (int s = -1; s <= 1; s += 2) window(c + s * half, z, top);
        window(c, d - 2, top);
        for (int y = 5; y <= top[c][z0]; y++) k.set(c, y, z0, Frame.AIR);   // the window of the gable, open at the top
        arch(turn, half);
        // buttresses of a large one
        if (large) for (int z = z0 + 1; z <= turn; z += 4) for (int s = -1; s <= 1; s += 2) {
            int x = c + s * (half + 1), h = Math.min(3, top[c + s * half][z]) - 1;
            for (int y = 0; y < h; y++) k.set(x, y, z, l.stone.at(x, y, z));
            if (h > 0) k.set(x, h, z, stair(l.stoneStair, s < 0 ? Direction.EAST : Direction.WEST, false));
        }
        // stumps of the pillars
        if (large) for (int z = z0 + 5; z < turn; z += 4) for (int s = -1; s <= 1; s += 2) {
            int x = c + 2 * s, h = (int) (k.h(x, 7, z) * 4);
            for (int y = 0; y < h; y++) k.set(x, y, z, l.p.dressed());
            if (h > 0 && h < 3) k.set(x, h, z, bottom(l.stoneSlab));
        }
        // the choir: the old stone, and a light on it
        int cz = turn + (large ? 2 : 1);
        k.set(c, 0, cz, l.p.dressed());
        k.set(c, 1, cz, B("lantern"));
        for (int s = -1; s <= 1; s += 2) if (k.h(s, 8, cz) < 0.6) k.set(c + s, 0, cz, stair(l.stoneStair, s < 0 ? Direction.EAST : Direction.WEST, false));
        // a tree in the nave or beside the low side
        int tz = z0 + (large ? 7 : 5), tx = large && k.roll(2) < 0.5 ? c : c - o * (large ? 2 : 1);
        boolean tree = k.free(tx, 0, tz) && k.roll(3) < 0.7;
        if (tree) { k.set(tx, -1, tz, B(dry ? "coarse_dirt" : "grass_block")); tree = k.tree(tx, 0, tz, l.t); }
        rubble(wall, in, top, tree ? tx : -9, tz);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** The arch before the choir, which stands longest; of some only one side is left. */
    private void arch(int z, int half) {
        boolean broken = k.roll(4) < 0.35;
        int foot = large ? 5 : 3;
        for (int x = c - half + 1; x < c + half; x++) {
            int s = (x - c) * o, a = Math.abs(x - c), side = x < c ? -1 : 1, rise = half - 1 - a;   // 0 at the pillars
            if (broken && s < (large ? 2 : 1)) {
                if (a == half - 1) for (int y = 0; y < 2; y++) k.set(x, y, z, l.quoin.at(x, y, z));
                continue;
            }
            if (rise == 0) { for (int y = 0; y <= foot + 1; y++) k.set(x, y, z, l.quoin.at(x, y, z)); continue; }
            int under = foot + Math.min(rise - 1, large ? 1 : 0);
            boolean step = large ? rise < 3 : rise < 2;
            k.set(x, under, z, step ? stair(l.stoneStair, side < 0 ? Direction.WEST : Direction.EAST, true) : Kit.top(l.stoneSlab));
            for (int y = under + 1; y <= foot + (large ? 2 : 1); y++) if (y < foot + 2 || k.h(x, y, z) < 0.6) k.set(x, y, z, l.stone.at(x, y, z));
        }
    }

    /** How high the wall still stands: whole at one corner of the front and round the choir, low between, lowest on the other side. */
    private int height(int x, int z, int z0, int turn, int half) {
        int s = (x - c) * o;
        double h;
        if (z == z0) h = s >= 0 ? (large ? 11 : 8.5) - 1.05 * s : (large ? 5.5 : 4.5) + 1.6 * s;
        else if (z > turn) h = (large ? 6 : 5) + 0.35 * s - 1.4 * Math.max(0, -s - half + 1);
        else {
            double go = (z - z0) / (double) (turn - z0);
            h = s > 0 ? 1.6 + (large ? 5 : 4) * Math.pow(Math.abs(2 * go - 1), 1.5) : 0.6 + (large ? 5 : 4) * Math.pow(go, 2.2);
        }
        h += 1.8 * (k.h(x / 2, 1, z / 2) - 0.5);
        return Math.max(k.h(x, 2, z) < 0.75 ? 1 : 0, (int) Math.round(h));
    }

    private void window(int x, int z, int[][] top) {
        int h = top[x][z];
        if (h < 3) return;
        for (int y = 2; y <= (h < 5 ? h : large ? 3 : 2); y++) k.set(x, y, z, Frame.AIR);
    }

    /** Fallen stones where the walls are low, weeds, bushes. */
    private void rubble(boolean[][] wall, boolean[][] in, int[][] top, int tx, int tz) {
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            if (wall[x][z] || !k.free(x, 0, z) || Math.abs(x - c) < 1 && z < d - 5 || Math.abs(x - tx) < 2 && Math.abs(z - tz) < 2) continue;
            int low = 9;
            for (Direction e : Direction.Plane.HORIZONTAL) {
                int a = x + e.getStepX(), b = z + e.getStepZ();
                if (a >= 0 && b >= 0 && a < w && b < d && wall[a][b]) low = Math.min(low, top[a][b]);
            }
            double q = k.h(x, 9, z), u = k.h(x, 10, z);
            if (low < 3 && q < 0.4) {
                BlockState fallen = !dry && u < 0.4 ? B("mossy_cobblestone") : l.p.rubble();
                if (u < 0.3) k.set(x, 0, z, fallen);
                else if (u < 0.65) k.set(x, 0, z, stair(!dry && u < 0.5 ? B("mossy_cobblestone_stairs") : l.stoneStair, Direction.from2DDataValue((int) (q * 97) & 3), false));
                else k.set(x, 0, z, bottom(!dry && u < 0.8 ? B("mossy_cobblestone_slab") : l.stoneSlab));
            } else if (!Look.name(k.at(x, -1, z)).matches("grass_block|moss_block|coarse_dirt|sand")) continue;
            else if (dry) { if (q > 0.86) k.set(x, 0, z, B("dead_bush")); }
            else if (q > 0.6) k.set(x, 0, z, B(u < 0.55 ? "short_grass" : u < 0.8 ? "fern" : u < 0.88 ? "bush" : u < 0.93 && low < 9 ? "azalea" : u < 0.96 ? "oxeye_daisy" : "short_grass"));
        }
    }
}
