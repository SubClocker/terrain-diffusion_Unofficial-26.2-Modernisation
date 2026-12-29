package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.List;

/** Whether one can walk from one narrow passage into the next, a block up or down at a time: tried out on the blocks they leave open. For one thread. */
final class CaveAfoot {
    /** Blocks looked at beside, under and over the way. */
    private static final int ASIDE = 5, UNDER = 5, OVER = 9;

    private int x0, y0, z0, wide, deep, layer;
    private boolean[] open = new boolean[0], been = open;
    private int[] todo = new int[0];

    /** From the middle of a to that of b, which goes on where a ends; {@code all}: every passage that may open something on the way. */
    boolean leads(Piece a, Piece b, List<Piece> all) {
        double ax = (a.ax() + a.bx()) / 2, ay = (a.ay() + a.by()) / 2, az = (a.az() + a.bz()) / 2, bx = (b.ax() + b.bx()) / 2, by = (b.ay() + b.by()) / 2, bz = (b.az() + b.bz()) / 2;
        x0 = (int) Math.floor(Math.min(Math.min(ax, bx), a.bx())) - ASIDE;
        z0 = (int) Math.floor(Math.min(Math.min(az, bz), a.bz())) - ASIDE;
        y0 = (int) Math.floor(Math.min(ay, by)) - UNDER;
        wide = (int) Math.floor(Math.max(Math.max(ax, bx), a.bx())) + ASIDE + 1 - x0;
        deep = (int) Math.floor(Math.max(Math.max(az, bz), a.bz())) + ASIDE + 1 - z0;
        int high = (int) Math.floor(Math.max(ay, by)) + OVER + 1 - y0;
        layer = wide * deep;
        int n = layer * high;
        if (open.length < n) {
            open = new boolean[n];
            been = new boolean[n];
            todo = new int[n];
        } else {
            java.util.Arrays.fill(open, 0, n, false);
            java.util.Arrays.fill(been, 0, n, false);
        }
        for (Piece p : all) {
            double r = p.half(), up = p.kind() == Kind.SHAFT ? 2 : 2 * p.high();
            int xa = Math.max(0, (int) Math.floor(Math.min(p.ax(), p.bx()) - r) - x0), xb = Math.min(wide - 1, (int) Math.floor(Math.max(p.ax(), p.bx()) + r) - x0);
            int za = Math.max(0, (int) Math.floor(Math.min(p.az(), p.bz()) - r) - z0), zb = Math.min(deep - 1, (int) Math.floor(Math.max(p.az(), p.bz()) + r) - z0);
            int ya = Math.max(0, (int) Math.floor(Math.min(p.ay(), p.by())) - 3 - y0), yb = Math.min(high - 1, (int) Math.floor(Math.max(p.ay(), p.by()) + up) - y0);
            for (int y = ya; y <= yb; y++)
                for (int z = za; z <= zb; z++)
                    for (int x = xa; x <= xb; x++) {
                        int c = (y * deep + z) * wide + x;
                        if (!open[c]) open[c] = CaveShape.open(p, x0 + x + 0.5, y0 + y + 0.5, z0 + z + 0.5);
                    }
        }
        int size = 0;
        for (int c = first(ax, ay, az), k = 0; k < 9; k++) {
            int s = feet(c, k, n);
            if (s >= 0 && !been[s]) {
                been[s] = true;
                todo[size++] = s;
            }
        }
        for (int i = 0; i < size; i++) {
            int c = todo[i], x = c % wide, z = c / wide % deep;
            for (int d = 0; d < 4; d++) {
                if (d == 0 && x == 0 || d == 1 && x == wide - 1 || d == 2 && z == 0 || d == 3 && z == deep - 1) continue;
                int o = c + (d == 0 ? -1 : d == 1 ? 1 : d == 2 ? -wide : wide);
                for (int s = -1; s <= 1; s++) {
                    int to = o + s * layer;
                    if (!stands(to, n) || been[to] || s > 0 && !free(c + 2 * layer, n) || s < 0 && !free(o + layer, n)) continue;
                    been[to] = true;
                    todo[size++] = to;
                }
            }
        }
        for (int c = first(bx, by, bz), k = 0; k < 9; k++) {
            int s = feet(c, k, n);
            if (s >= 0 && been[s]) return true;
        }
        return false;
    }

    private int first(double x, double y, double z) {
        return ((int) Math.floor(y) - y0) * layer + ((int) Math.floor(z) - z0) * wide + (int) Math.floor(x) - x0;
    }

    /** Where one stands in one of the nine columns about a place in the middle of a passage, or -1. */
    private int feet(int c, int k, int n) {
        int o = c + (k / 3 - 1) * wide + k % 3 - 1;
        for (int y = 2; y >= -3; y--) if (stands(o + y * layer, n)) return o + y * layer;
        return -1;
    }

    private boolean free(int c, int n) {
        return c >= 0 && c < n && open[c];
    }

    private boolean stands(int c, int n) {
        return c >= layer && c < n - layer && open[c] && open[c + layer] && !open[c - layer];
    }
}
