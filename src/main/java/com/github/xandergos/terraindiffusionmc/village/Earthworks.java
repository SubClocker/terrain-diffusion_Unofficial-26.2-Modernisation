package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Joins what has been levelled (streets, squares, plots) to the natural ground round it. Along the roads: earth banks at
 * one in one, dry retaining walls where a bank would be more than two blocks high, and a parapet above a drop a walker
 * could fall down. Between the houses: ground flush with the street beside it, then terraces, each held by a dry wall of
 * two or three blocks, and no bare earth face higher than one.
 */
final class Earthworks {
    private static final int REACH = 6;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    private Earthworks() {
    }

    /**
     * @param town  terraces with dry walls in place of earth banks
     * @param yards whether the yards are shaped as well; only as long as nothing stands in them
     * @param main  by the number of a road: whether it is a main road, which has a level shoulder one block wide on both
     *              sides, because wagons use it to its edge when they pass each other
     */
    static void run(Layout l, Palette pal, long seed, boolean town, boolean yards, boolean... main) {
        if (town) terraces(l, pal, seed, yards);
        else banks(l, pal, seed, main);
    }

    // ================================================================================================ between houses

    private static boolean free(Layout l, int i, boolean yards) {
        byte k = l.kind[i];
        return (k == Layout.NONE || k == Layout.VERGE || yards && k == Layout.YARD) && !l.taken[i] && l.t.wy[i] == Terrain.DRY;
    }

    /** The ground of a column as it is laid out now. */
    private static int ground(Layout l, int i) {
        return l.kind[i] != Layout.NONE && l.fill[i] != null || l.kind[i] == Layout.PLOT || Layout.walk(l.kind[i]) ? l.lv[i] >> 1 : l.t.g[i];
    }

    /** The first block of air above the highest water that touches a column; far below everything where none does. */
    private static int brim(Terrain t, int i) {
        int x = i % t.w, z = i / t.w, high = Integer.MIN_VALUE;
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d], nz = z + DZ[d];
            if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
            int j = nz * t.w + nx;
            if (t.wy[j] != Terrain.DRY) high = Math.max(high, t.wy[j]);
        }
        return high;
    }

    /**
     * To where a column has to be filled so that it is no hole beside a way: it is one where a way and what lies across it, or
     * three of its four sides with a way among them, stand higher. The level of the lowest of those sides; else its own.
     */
    private static int pit(Layout l, int[] now, int i) {
        Terrain t = l.t;
        int x = i % t.w, z = i / t.w, own = now[i], higher = 0, low = Integer.MAX_VALUE;
        if (x == 0 || z == 0 || x == t.w - 1 || z == t.h - 1) return own;
        boolean way = false, across = false;
        for (int d = 0; d < 4; d++) {
            int j = (z + DZ[d]) * t.w + x + DX[d], o = (z - DZ[d]) * t.w + x - DX[d];
            if (now[j] <= own) continue;
            higher++;
            low = Math.min(low, now[j]);
            if (!Layout.walk(l.kind[j])) continue;
            way = true;
            across |= now[o] > own;
        }
        return across || way && higher > 2 ? low : own;
    }

    private static void terraces(Layout l, Palette pal, long seed, boolean yards) {
        Terrain t = l.t;
        int n = t.w * t.h;
        // for every column reached: the level its terrace has, how many columns it lies behind that terrace's edge and from the first way or house
        int[] base = new int[n], now = new int[n];
        byte[] run = new byte[n], far = new byte[n];
        boolean[] seen = new boolean[n], wall = new boolean[n], still = new boolean[n], way = new boolean[n], rail = new boolean[n];
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        for (int i = 0; i < n; i++) {
            byte k = l.kind[i];
            now[i] = ground(l, i);
            if (!(Layout.walk(k) || k == Layout.PLOT) || k == Layout.JETTY || k == Layout.BRIDGE) continue;
            seen[i] = true;
            base[i] = l.lv[i] >> 1;
            way[i] = k != Layout.PLOT;
            q.enqueue(i);
        }
        while (!q.isEmpty()) {
            int i = q.dequeueInt(), x = i % t.w, z = i / t.w;
            if (far[i] >= REACH + 1) continue;
            for (int d = 0; d < 4; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
                int j = nz * t.w + nx;
                if (seen[j] || !free(l, j, yards)) continue;
                seen[j] = true;
                far[j] = (byte) (far[i] + 1);
                way[j] = way[i];
                q.enqueue(j);
                still[j] = still[i];
                if (still[i]) continue;   // the ground is natural from here on, only looked at
                int g = now[j], B = base[i], e = run[i] + 1, tread = far[i] == 0 ? way[i] ? 0 : 1 : 1;
                base[j] = B;
                run[j] = (byte) e;
                if (g > B) {
                    if (e <= tread) {
                        now[j] = B;
                        continue;
                    }
                    int ax = nx + DX[d], az = nz + DZ[d], a = az * t.w + ax, up = g - B;
                    int next = ax >= 0 && az >= 0 && ax < t.w && az < t.h && free(l, a, yards) ? now[a] - B : up;
                    if (up == 1 && next < 2) {
                        if (e == 1 && way[i] && far[i] == 0) now[j] = B;   // flush beside the way
                        else still[j] = true;
                        continue;
                    }
                    int h = up <= 3 ? Math.max(2, up) : up == 4 ? 2 : 3;
                    now[j] = base[j] = B + h;
                    run[j] = 0;
                    wall[j] = true;
                } else if (g < B) {
                    int drop = B - g;
                    if (e == 1 && drop >= 3) {
                        now[j] = B;
                        wall[j] = still[j] = true;
                        rail[j] = way[i];
                    } else if (g < B - e) now[j] = B - e;
                    else still[j] = true;
                } else still[j] = true;
            }
        }
        // no bank is dug away before a brook that stands higher
        for (int i = 0; i < n; i++) if (seen[i] && now[i] < t.g[i] && free(l, i, true)) now[i] = Math.max(now[i], Math.min(t.g[i], brim(t, i)));
        // no small hole stays open beside a way
        for (int round = 0; round < 4; round++) {
            boolean more = false;
            for (int i = 0; i < n; i++) {
                if (!seen[i] || wall[i] || !free(l, i, yards)) continue;
                int up = pit(l, now, i);
                if (up <= now[i]) continue;
                now[i] = up;
                more = true;
            }
            if (!more) break;
        }
        // what is still an earth face of two blocks or more is held by a wall as well
        for (int i = 0; i < n; i++) {
            if (!seen[i] || !free(l, i, true) || wall[i]) continue;
            int x = i % t.w, z = i / t.w;
            for (int d = 0; d < 4; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
                int j = nz * t.w + nx;
                if (t.wy[j] != Terrain.DRY) continue;
                // a single step close to a way has an edging of stones in stretches
                int up = now[i] - now[j];
                if (up >= 2 || up == 1 && far[i] <= 3 && way[i] && Layout.noise(t.x0 + x, t.z0 + z, 11, seed + 3) > 0.42) wall[i] = true;
            }
        }
        BlockState dirt = Blocks.DIRT.defaultBlockState(), stone = pal.rubble();
        for (int i = 0; i < n; i++) {
            if (!seen[i] || !free(l, i, true)) continue;
            int x = i % t.w, z = i / t.w, wx = t.x0 + x, wz = t.z0 + z;
            boolean moved = now[i] != t.g[i] || l.fill[i] != null && now[i] != l.lv[i] >> 1;
            if (!moved && !wall[i]) continue;
            BlockState top = l.fill[i] != null ? l.top[i] : null;
            if (l.kind[i] != Layout.YARD) l.claim(wx, wz, wall[i] ? Layout.WALL : Layout.BANK, 2 * now[i], 0);
            else l.lv[i] = (short) (2 * now[i]);
            l.surface(wx, wz, top, null, wall[i] ? stone : dirt);
            t.g[i] = (short) now[i];
        }
        for (int i = 0; i < n; i++) {
            if (!wall[i]) continue;
            int x = i % t.w, z = i / t.w, wx = t.x0 + x, wz = t.z0 + z, foot = now[i];
            for (int d = 0; d < 4; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (nx >= 0 && nz >= 0 && nx < t.w && nz < t.h) foot = Math.min(foot, now[nz * t.w + nx]);
            }
            double damp = Stonework.damp(pal, 1, null, false, t.waterDistance()[i] / 2) * 0.8;
            for (int y = foot - 1; y < now[i]; y++) l.o.set(wx, y, wz, Stonework.block(pal, pal.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Stonework.Form.FULL, wx, y, wz, y - foot, damp, 0.3));
            if (rail[i]) {
                l.o.set(wx, now[i], wz, Things.wall(pal, seed, wx, wz));
                l.taken[i] = true;
            }
        }
    }

    // ================================================================================================ along the roads

    private static void banks(Layout l, Palette pal, long seed, boolean[] main) {
        Terrain t = l.t;
        int n = t.w * t.h;
        byte[] dist = new byte[n];
        int[] src = new int[n];
        IntArrayFIFOQueue q = new IntArrayFIFOQueue();
        for (int i = 0; i < n; i++) {
            byte k = l.kind[i];
            src[i] = -1;
            if (k == Layout.NONE || k == Layout.VERGE || k == Layout.BANK || k == Layout.JETTY || k == Layout.BRIDGE || k == Layout.GARDEN || k == Layout.WALL || k == Layout.THING) continue;
            src[i] = i;
            dist[i] = 0;
            q.enqueue(i);
        }
        BlockState dirt = Blocks.DIRT.defaultBlockState(), stone = pal.rubble();
        while (!q.isEmpty()) {
            int i = q.dequeueInt(), e = dist[i] + 1;
            if (e > REACH) continue;
            int x = i % t.w, z = i / t.w, from = src[i], level = l.lv[from] >> 1;
            boolean wide = Layout.walk(l.kind[from]) && l.owner[from] > 0 && l.owner[from] < main.length && main[l.owner[from]];
            if (wide) e--;
            for (int d = 0; d < 4; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
                int j = nz * t.w + nx;
                if (src[j] >= 0 || l.kind[j] != Layout.NONE && l.kind[j] != Layout.VERGE) continue;
                src[j] = from;
                dist[j] = (byte) (dist[i] + 1);
                if (t.wy[j] != Terrain.DRY) continue;
                int g = t.g[j], wx = t.x0 + nx, wz = t.z0 + nz;
                boolean walk = Layout.walk(l.kind[from]);
                if (g < level) {
                    int drop = level - g;
                    if (e == 1 && drop >= 3) {
                        // retaining wall flush with the way, a parapet on it
                        if (Layout.walk(l.kind[i]) || l.kind[i] == Layout.BANK) l.fill[i] = stone;
                        l.claim(wx, wz, Layout.WALL, 2 * level, l.owner[from]);
                        l.surface(wx, wz, stone, null, stone);
                        if (walk) l.o.set(wx, level, wz, Things.wall(pal, seed, wx, wz));
                        continue;
                    }
                    // a smaller way that is heaped up has a strip of turf beside it before the bank begins, else its bare earth would show
                    int want = level - (l.kind[i] == Layout.WALL ? drop : walk && !wide ? e - 1 : e);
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
                    int most = Math.max(level + e + (l.kind[i] == Layout.WALL ? 6 : 0), brim(t, j));   // never below water beside it
                    if (g > most) {
                        l.claim(wx, wz, Layout.BANK, 2 * most, l.owner[from]);
                        l.surface(wx, wz, null, null, dirt);
                    } else continue;
                }
                q.enqueue(j);
            }
        }
        causeways(l, pal);
    }

    /** Where a way or its bank stands two blocks or more above the water beside it, that side is faced with stone. */
    private static void causeways(Layout l, Palette pal) {
        Terrain t = l.t;
        for (int i = 0; i < t.w * t.h; i++) {
            byte k = l.kind[i];
            boolean walk = Layout.walk(k);
            if (!walk && k != Layout.BANK || k == Layout.JETTY || k == Layout.BRIDGE || t.wy[i] != Terrain.DRY) continue;
            int x = i % t.w, z = i / t.w, top = l.lv[i] >> 1, water = Integer.MAX_VALUE;
            for (int d = 0; d < 4; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
                int j = nz * t.w + nx;
                if (l.kind[j] == Layout.NONE && t.wy[j] != Terrain.DRY) water = Math.min(water, t.wy[j]);
            }
            if (water == Integer.MAX_VALUE || top - water < 2) continue;
            int wx = t.x0 + x, wz = t.z0 + z;
            double damp = Stonework.damp(pal, 1, null, false, 0) * 0.8;
            for (int y = water - 2; y < top; y++)
                l.o.set(wx, y, wz, Stonework.block(pal, pal.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Stonework.Form.FULL, wx, y, wz, Math.max(0, y - water), damp, 0.3));
        }
    }
}
