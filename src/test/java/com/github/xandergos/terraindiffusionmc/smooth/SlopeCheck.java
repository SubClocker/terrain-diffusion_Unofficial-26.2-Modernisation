package com.github.xandergos.terraindiffusionmc.smooth;

import java.util.Locale;

/**
 * Self-checking test of straight ways over the smooth ground without the game (run its main): at a walk and at a run
 * one gets over slopes of soil and rock and over single steps without a jump, in every direction, and not up a wall.
 */
public class SlopeCheck {
    private static final int NX = 96, NY = 40, NZ = 24, FLAT = 4, HIGH = 12;
    private static final double HALF = 0.3, TALL = 1.8;
    private static final int SOIL = SmoothCells.SOLID | SmoothCells.GROUND, ROCK = SOIL | SmoothCells.ROCK;
    private static int[] cells;
    private static double x, y, z;
    private static int fails;
    /** How deep one was in the ground since it was last set to 0. */
    private static double deepest;
    /** Whether plain cubes are stepped on, too. */
    private static boolean steps;

    /** How high the ground is d blocks from the foot of a hill. */
    private interface Hill {
        int at(int d);
    }

    private static int at(int a, int b, int c) {
        return b < 0 ? SOIL : b >= NY || a < 0 || c < 0 || a >= NX || c >= NZ ? 0 : cells[(b * NZ + c) * NX + a];
    }

    /** A ridge across x from 12 to 82, 14 blocks wide, on level ground. */
    private static SurfaceStore ridge(Hill hill, int bits) {
        cells = new int[NX * NY * NZ];
        for (int a = 0; a < NX; a++) {
            for (int c = 0; c < NZ; c++) {
                int h = FLAT + (c >= 5 && c < 19 && a > 12 && a < 82 ? Math.min(HIGH, hill.at(Math.min(a - 12, 82 - a))) : 0);
                for (int b = 0; b < h; b++) {
                    cells[(b * NZ + c) * NX + a] = bits;
                }
            }
        }
        return new SurfaceStore(SlopeCheck::at);
    }

    private static double slide(SurfaceStore store, SurfaceCollider ground, int axis, double by) {
        double[] lo = {x - HALF, y, z - HALF}, hi = {x + HALF, y + TALL, z + HALF};
        int b = (axis + 1) % 3, c = (axis + 2) % 3;
        for (int cx = (int) Math.floor(lo[0] - 1); cx <= hi[0] + 1; cx++) {
            for (int cy = (int) Math.floor(lo[1] - 1); cy <= hi[1] + 1; cy++) {
                for (int cz = (int) Math.floor(lo[2] - 1); cz <= hi[2] + 1; cz++) {
                    int[] q = {cx, cy, cz};
                    double[] end = {cx + 1, cy + 1, cz + 1};
                    int snow = SmoothCells.snow(at(cx, cy, cz));
                    if (snow > 0) {
                        // snow keeps its own shape where the ground under it is a plain cube
                        int down = SmoothCells.snow(at(cx, cy - 1, cz)) == SmoothCells.FULL ? 2 : 1;
                        if (store.open(cx, cy - down, cz) >= 0) {
                            continue;
                        }
                        end[1] = cy + snow / 8.0;
                    }
                    if (snow == 0 && (at(cx, cy, cz) & (SmoothCells.SOLID | SmoothCells.LEAF)) == 0 || (at(cx, cy, cz) & SmoothCells.SOLID) != 0 && store.open(cx, cy, cz) >= 0
                            || hi[b] - 1e-7 <= q[b] || lo[b] + 1e-7 >= end[b] || hi[c] - 1e-7 <= q[c] || lo[c] + 1e-7 >= end[c]) {
                        continue;
                    }
                    if (by > 0 && q[axis] >= hi[axis] - 1e-7) {
                        by = Math.min(by, q[axis] - hi[axis]);
                    } else if (by < 0 && end[axis] <= lo[axis] + 1e-7) {
                        by = Math.max(by, end[axis] - lo[axis]);
                    }
                }
            }
        }
        by = ground == null ? by : ground.slide(axis, lo[0], lo[1], lo[2], hi[0], hi[1], hi[2], by);
        x += axis == 0 ? by : 0;
        y += axis == 1 ? by : 0;
        z += axis == 2 ? by : 0;
        return by;
    }

    /** Goes straight on, with gravity and with the game's step up. Returns the share of the way it got. */
    private static double go(SurfaceStore store, double fromX, double fromZ, double angle, double speed, int ticks) {
        x = fromX;
        y = NY - 3;
        z = fromZ;
        double dx = Math.cos(angle) * speed, dz = Math.sin(angle) * speed, way = 0, vy = 0;
        int gone = 0;
        for (int t = -200; t < ticks && x > 3 && x < NX - 3 && z > 1 && z < NZ - 1; t++) {
            SurfaceCollider c = SurfaceCollider.near(store, x - 0.7, y - 0.8, z - 0.7, x + 0.7, y + TALL + 0.9, z + 0.7, true);
            if (t < 0) {
                slide(store, c, 1, -0.3);
                continue;
            }
            vy = (vy - 0.08) * 0.98;
            boolean stands = slide(store, c, 1, vy) > vy + 1e-9;
            vy = stands ? 0 : vy;
            if (steps && c != null && c.sunk() > 0.001) {
                // one in the ground comes out of it
                slide(store, c, 1, Math.min(c.sunk(), 0.12));
            }
            double ox = x, oy = y, oz = z;
            // the game takes the longer way first
            boolean first = Math.abs(dx) >= Math.abs(dz);
            slide(store, c, first ? 0 : 2, first ? dx : dz);
            slide(store, c, first ? 2 : 0, first ? dz : dx);
            double got = Math.hypot(x - ox, z - oz), up = !stands || got > speed - 1e-9 || c == null ? -1
                    : c.rise(store, ox - HALF, oy, oz - HALF, ox + HALF, oy + TALL, oz + HALF, dx, dz, SurfaceCollider.STEP);
            // over cubes also the steps that snow makes, and the lowest that leads on
            for (int k = 0; k < 5 && (k == 0 || steps && stands) && got < speed - 1e-9; k++) {
                double by = k == 0 ? up : k / 8.0, nx = x, nz = z;
                if (by <= 0) {
                    continue;
                }
                x = ox;
                z = oz;
                slide(store, c, 1, by);
                slide(store, c, 0, dx);
                slide(store, c, 2, dz);
                if (Math.hypot(x - ox, z - oz) > got) {
                    break;
                }
                x = nx;
                y = oy;
                z = nz;
            }
            way += Math.hypot(x - ox, z - oz);
            if (c != null && t > 0) {
                deepest = Math.max(deepest, c.depth(x - HALF, y, z - HALF, x + HALF, y + TALL, z + HALF));
            }
            gone++;
        }
        return way / (gone * speed);
    }

    private static void ok(boolean good, String what) {
        System.out.println((good ? "PASS " : "FAIL ") + what);
        fails += good ? 0 : 1;
    }

    private static void check(String name, Hill hill, boolean over) {
        for (int bits : new int[]{SOIL, ROCK}) {
            SurfaceStore store = ridge(hill, bits);
            double least = 1;
            for (double speed : new double[]{0.216, 0.28}) {
                least = Math.min(least, go(store, 6, 12, 0, speed, 420));
                least = Math.min(least, go(store, 88, 12, Math.PI, speed, 420));
                for (int i = 0; i < 16 && over; i++) {
                    for (double from : new double[]{17.5, 24, 78}) {
                        least = Math.min(least, go(store, from, 12, i * Math.PI / 8, speed, 40));
                    }
                }
            }
            ok(over == least > 0.95, String.format(Locale.ROOT, "%s, %s: %s (at least %.0f%% of the way)", name, bits == SOIL ? "soil" : "rock",
                    over ? "one gets over it" : "a wall", 100 * least));
        }
    }

    /** In snow of any depth one walks on top of it, also over the steps of the ground under it, and not into it. */
    private static void snow(String name, Hill hill, boolean drifts) {
        StringBuilder in = new StringBuilder();
        double least = 1;
        for (int all = 1; all <= (drifts ? 17 : 16); all++) {
            ridge(hill, SOIL);
            for (int a = 0; a < NX; a++) {
                for (int c = 0; c < NZ; c++) {
                    int top = 0;
                    while ((at(a, top, c) & SmoothCells.SOLID) != 0) {
                        top++;
                    }
                    // the last time in drifts, from 2 to 14 layers
                    int layers = all < 17 ? all : (int) Math.round(8 + 6 * Math.sin(a * 0.33) * Math.cos(c * 0.29));
                    for (int k = 0; k < 2 && layers > 8 * k; k++) {
                        cells[((top + k) * NZ + c) * NX + a] = (Math.min(layers - 8 * k, 8) - 1) * SmoothCells.SNOW;
                    }
                }
            }
            SurfaceStore store = new SurfaceStore(SlopeCheck::at);
            deepest = 0;
            steps = all == 17;
            least = Math.min(least, go(store, 6, 12, 0, 0.216, 420));
            least = Math.min(least, go(store, 88, 12, Math.PI, 0.216, 420));
            for (int i = 0; i < 16; i++) {
                least = Math.min(least, go(store, 24, 12, i * Math.PI / 8, 0.216, 40));
            }
            steps = false;
            // where uneven snow on plain cubes meets a slope, one of its steps is left
            if (deepest > (all < 17 ? 0.02 : 0.3)) {
                in.append(String.format(Locale.ROOT, all < 17 ? " %d layers %.2f;" : " %d (drifts) %.2f;", all, deepest));
            }
        }
        ok(in.isEmpty() && least > 0.95, String.format(Locale.ROOT, "snow of 1 to 16 layers%s on %s: one walks on top of it (at least %.0f%% of the way; deeper in it:%s)", drifts ? " and drifts" : "", name, 100 * least, in.isEmpty() ? " never" : in));
    }

    /** Leaves two blocks over level ground, up to the foot of a hill: one walks there as over cubes, though the ground rises before the hill. */
    private static void leaves(int gap) {
        for (int bits : new int[]{SOIL, ROCK}) {
            ridge(d -> d, bits);
            for (int a = 0; a < 12; a++) {
                for (int c = 0; c < NZ; c++) {
                    cells[((FLAT + gap) * NZ + c) * NX + a] = SmoothCells.LEAF;
                }
            }
            SurfaceStore store = new SurfaceStore(SlopeCheck::at);
            x = 6;
            z = 12;
            double end = 0;
            y = FLAT + 0.01;
            for (int t = 0; t < 60; t++) {
                SurfaceCollider c = SurfaceCollider.near(store, x - 0.7, y - 0.8, z - 0.7, x + 0.7, y + TALL + 0.9, z + 0.7);
                slide(store, c, 1, -0.08);
                double ox = x, oy = y;
                double got = slide(store, c, 0, 0.216), up = got > 0.2159 || c == null ? -1
                        : c.rise(store, ox - HALF, oy, z - HALF, ox + HALF, oy + TALL, z + HALF, 0.216, 0, SurfaceCollider.STEP);
                if (up > 0) {
                    x = ox;
                    slide(store, c, 1, up);
                    slide(store, c, 0, 0.216);
                }
                end = Math.max(end, x);
            }
            // over cubes the hill itself stops the player, at 13 less half his width
            ok(end > 12.6, String.format(Locale.ROOT, "leaves %d blocks over level ground before a hill of %s do not stop a player (he gets to %.2f of 12.70, over cubes)", gap, bits == SOIL ? "soil" : "rock", end));
        }
    }

    public static void main(String[] args) {
        leaves(3);
        leaves(2);
        check("27 degrees", d -> (d + 1) / 2, true);
        check("45 degrees", d -> d, true);
        check("steps of one block", d -> d / 6, true);
        snow("27 degrees", d -> (d + 1) / 2, true);
        snow("45 degrees", d -> d, false);
        snow("steps of one block", d -> d / 6, true);
        check("63 degrees", d -> 2 * d, false);
        check("a wall of three blocks", d -> 3 * (d / 8), false);
        System.exit(fails == 0 ? 0 : 1);
    }
}
