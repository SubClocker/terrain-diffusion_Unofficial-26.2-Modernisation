package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.ArrayDeque;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Joins what has been levelled (streets, squares, plots) to the natural ground round it: earth banks at one in one, dry
 * retaining walls where a bank would be more than two blocks high, and a parapet above a drop a walker could fall down.
 */
final class Earthworks {
    private static final int REACH = 6;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    private Earthworks() {
    }

    static void run(Layout l, Palette pal, long seed) {
        Terrain t = l.t;
        int n = t.w * t.h;
        byte[] dist = new byte[n];
        int[] src = new int[n];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            byte k = l.kind[i];
            src[i] = -1;
            if (k == Layout.NONE || k == Layout.VERGE || k == Layout.BANK || k == Layout.JETTY || k == Layout.BRIDGE || k == Layout.GARDEN || k == Layout.WALL || k == Layout.THING) continue;
            src[i] = i;
            dist[i] = 0;
            q.add(i);
        }
        BlockState dirt = Blocks.DIRT.defaultBlockState(), stone = pal.rubble();
        while (!q.isEmpty()) {
            int i = q.poll(), e = dist[i] + 1;
            if (e > REACH) continue;
            int x = i % t.w, z = i / t.w, from = src[i], level = (l.lv[from] + 1) >> 1;
            for (int d = 0; d < 4; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
                int j = nz * t.w + nx;
                if (src[j] >= 0 || l.kind[j] != Layout.NONE && l.kind[j] != Layout.VERGE) continue;
                src[j] = from;
                dist[j] = (byte) e;
                if (t.wy[j] != Terrain.DRY) continue;
                int g = t.g[j], wx = t.x0 + nx, wz = t.z0 + nz;
                boolean walk = Layout.walk(l.kind[from]);
                if (g < level) {
                    int drop = level - g;
                    if (e == 1 && drop >= 3) {
                        // retaining wall flush with the way, a parapet on it
                        if (Layout.walk(l.kind[i])) l.fill[i] = stone;
                        l.claim(wx, wz, Layout.WALL, 2 * level, l.owner[from]);
                        l.surface(wx, wz, stone, null, stone);
                        if (walk) l.o.set(wx, level, wz, Things.wall(pal, seed, wx, wz));
                        continue;
                    }
                    int want = level - (l.kind[i] == Layout.WALL ? drop : e);
                    if (g < want) {
                        l.claim(wx, wz, Layout.BANK, 2 * want, l.owner[from]);
                        l.surface(wx, wz, null, null, dirt);
                    } else continue;
                } else {
                    int up = g - level;
                    if (e == 1 && up >= 3) {
                        // the cut side: stone facing with a coping, the ground behind it untouched
                        int h = Math.min(up, 6);
                        l.claim(wx, wz, Layout.WALL, 2 * (level + h), l.owner[from]);
                        l.surface(wx, wz, null, null, stone);
                        for (int y = level - 1; y < level + h; y++) l.o.set(wx, y, wz, stone);
                        if (up > h) l.o.set(wx, level + h, wz, Overlay.AIR);
                        if (up > h) src[j] = from;
                        continue;
                    }
                    int most = level + e + (l.kind[i] == Layout.WALL ? 6 : 0);
                    if (g > most) {
                        l.claim(wx, wz, Layout.BANK, 2 * most, l.owner[from]);
                        l.surface(wx, wz, null, null, dirt);
                    } else continue;
                }
                q.add(j);
            }
        }
    }
}
