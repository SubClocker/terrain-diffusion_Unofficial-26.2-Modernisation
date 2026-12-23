package com.github.xandergos.terraindiffusionmc.smooth;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Self-checking test of the smooth ground in narrow winding caves, without the game (run its main): that a player still gets
 * from block to block as he does over cubes, and that one who appears in a wall that leans out comes out of it.
 */
public class CaveCheck {
    private static final int N = 40, SOIL = SmoothCells.SOLID | SmoothCells.GROUND, ROCK = SOIL | SmoothCells.ROCK;
    private static final short[] CELL = new short[N * N * N];
    private static int fails;

    private static void ok(boolean good, String what) {
        System.out.println((good ? "PASS " : "FAIL ") + what);
        if (!good) {
            fails++;
        }
    }

    private static int at(int x, int y, int z) {
        return x < 0 || y < 0 || z < 0 || x >= N || y >= N || z >= N ? ROCK : CELL[(y * N + z) * N + x];
    }

    private static boolean full(int x, int y, int z) {
        return (at(x, y, z) & SmoothCells.SOLID) != 0;
    }

    private static double hash(int x, int y, int z) {
        long v = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ y * 0x165667B19E3779F9L;
        v = (v ^ v >>> 30) * 0xBF58476D1CE4E5B9L;
        v = (v ^ v >>> 27) * 0x94D049BB133111EBL;
        return ((v ^ v >>> 31) >>> 40) * 0x1p-24;
    }

    private static double noise(double x, double y, double z) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y), zi = (int) Math.floor(z);
        double a = x - xi, b = y - yi, c = z - zi, sum = 0;
        a = a * a * (3 - 2 * a);
        b = b * b * (3 - 2 * b);
        c = c * c * (3 - 2 * c);
        for (int i = 0; i < 8; i++) {
            sum += hash(xi + (i & 1), yi + (i >> 1 & 1), zi + (i >> 2)) * ((i & 1) == 0 ? 1 - a : a) * ((i & 2) == 0 ? 1 - b : b) * ((i & 4) == 0 ? 1 - c : c);
        }
        return sum;
    }

    public static void main(String[] args) {
        for (int kind : new int[]{ROCK, SOIL}) {
            // folds of caves about two blocks wide
            for (int y = 0; y < N; y++) {
                for (int z = 0; z < N; z++) {
                    for (int x = 0; x < N; x++) {
                        CELL[(y * N + z) * N + x] = (short) (Math.abs(noise(x / 9.0, y / 6.0, z / 9.0) - 0.5) < 0.06 ? 0 : kind);
                    }
                }
            }
            String name = kind == ROCK ? "rock" : "soil";
            SurfaceStore store = new SurfaceStore(CaveCheck::at);
            same(store, name);
            ways(store, name);
            for (double[] box : new double[][]{{0.6, 1.95}, {0.6, 2.9}, {0.4, 0.7}, {0.9, 0.9}, {1.4, 0.9}}) {
                out(store, name, box[0] / 2, box[1]);
            }
        }
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void same(SurfaceStore store, String name) {
        SurfaceView plain = SurfaceView.direct(CaveCheck::at);
        int differ = 0, asked = 0;
        for (int y = 4; y < N - 4; y++) {
            for (int z = 4; z < N - 4; z++) {
                for (int x = 4; x < N - 4; x++) {
                    if ((x + 3 * y + 5 * z) % 4 == 0) {
                        asked++;
                        differ += store.corner(x, y, z) != plain.corner(x, y, z) ? 1 : 0;
                    }
                }
            }
        }
        int wrong = 0;
        int[] out = new int[8];
        for (int i = 0; i < CELL.length; i += 7) {
            int x = i % N, z = i / N % N, y = i / N / N, touching = 0;
            for (int k = 0; k < 8; k++) {
                touching += full(x - (k & 1), y - (k >> 1 & 1), z - (k >> 2)) ? 1 : 0;
            }
            if (touching > 0 && touching < 8) {
                SurfaceShape.corner(CaveCheck::at, x, y, z, SmoothCells.SOLID, out);
                wrong += SurfaceShape.touching(out[6]) != touching || Math.abs(SurfaceShape.hollow(out[6])) > 1000 ? 1 : 0;
            }
        }
        ok(wrong == 0, "caves in " + name + ": corners know how many full blocks touch them (" + wrong + " do not)");
        ok(differ == 0, "caves in " + name + ": kept and plain answers agree (" + differ + " of " + asked + " differ)");
    }

    /** One can stand here over cubes. */
    private static boolean stands(int x, int y, int z) {
        return full(x, y - 1, z) && !full(x, y, z) && !full(x, y + 1, z);
    }

    private static void ways(SurfaceStore store, String name) {
        int steps = 0, closed = 0;
        for (int y = 4; y < N - 8; y++) {
            for (int z = 4; z < N - 4; z++) {
                for (int x = 4; x < N - 4; x++) {
                    if (!stands(x, y, z)) {
                        continue;
                    }
                    for (int d = 0; d < 8; d++) {
                        int dx = (d & 3) == 0 ? 1 : (d & 3) == 1 ? -1 : 0, dz = (d & 3) == 2 ? 1 : (d & 3) == 3 ? -1 : 0, dy = d >> 2;
                        if (dy == 0 && (dx < 0 || dz < 0) || !stands(x + dx, y + dy, z + dz) || dy == 1 && full(x, y + 2, z)) {
                            continue;
                        }
                        steps++;
                        closed += passes(store, x, y, z, dx, dy, dz) ? 0 : 1;
                    }
                }
            }
        }
        ok(closed <= steps * 0.015, "caves in " + name + ": a player gets from block to block as over cubes (" + closed + " of " + steps + " steps closed)");
    }

    /** Whether a player fits through all the way from one block to the next, in steps of a tenth of a block. */
    private static boolean passes(SurfaceStore store, int x, int y, int z, int dx, int dy, int dz) {
        SurfaceCollider ground = SurfaceCollider.near(store, x - 1.5, y - 2, z - 1.5, x + 2.5, y + 5, z + 2.5);
        if (ground == null) {
            return true;
        }
        int nx = dx == 0 ? 11 : 21, nz = dz == 0 ? 11 : 21, ny = 22;
        double x0 = x + Math.min(0, dx), y0 = y - 0.5, z0 = z + Math.min(0, dz);
        boolean[] seen = new boolean[nx * ny * nz];
        ArrayDeque<Integer> next = new ArrayDeque<>();
        for (int i = 0; i < seen.length; i++) {
            double px = x0 + i % nx * 0.1, py = y0 + i / nx / nz * 0.1, pz = z0 + i / nx % nz * 0.1;
            if (in(px, x) && in(pz, z) && py <= y + 0.7 && free(ground, px, py, pz)) {
                seen[i] = true;
                next.add(i);
            }
        }
        int[] move = {1, -1, nx, -nx, nx * nz, -nx * nz};
        while (!next.isEmpty()) {
            int i = next.poll(), a = i % nx, c = i / nx % nz, b = i / nx / nz;
            if (in(x0 + a * 0.1, x + dx) && in(z0 + c * 0.1, z + dz) && y0 + b * 0.1 <= y + dy + 0.8) {
                return true;
            }
            for (int k = 0; k < 6; k++) {
                int side = (k & 1) == 0 ? 1 : -1, p = k < 2 ? a + side : a, q = k > 1 && k < 4 ? c + side : c, h = k > 3 ? b + side : b;
                if (p < 0 || q < 0 || h < 0 || p >= nx || q >= nz || h >= ny || seen[i + move[k]]) {
                    continue;
                }
                seen[i + move[k]] = true;
                if (free(ground, x0 + p * 0.1, y0 + h * 0.1, z0 + q * 0.1)) {
                    next.add(i + move[k]);
                }
            }
        }
        return false;
    }

    private static boolean in(double p, int block) {
        return p > block + 0.02 && p < block + 0.98;
    }

    private static boolean free(SurfaceCollider ground, double x, double y, double z) {
        return !ground.meets(x - 0.29, y, z - 0.29, x + 0.29, y + 1.75, z + 0.29);
    }

    /** Boxes in the middle of blocks, free over cubes, as the game lets mobs appear: they come out as in {@link SmoothWalk#settle}. */
    private static void out(SurfaceStore store, String name, double half, double tall) {
        int all = 0, in = 0, left = 0, most = 0, refused = 0;
        double far = 0;
        double[] way = new double[3];
        for (int y = 4; y < N - 7; y++) {
            for (int z = 4; z < N - 4; z++) {
                for (int x = 4; x < N - 4; x++) {
                    if (!full(x, y - 1, z) || !open(x + 0.5, y, z + 0.5, half, tall)) {
                        continue;
                    }
                    all++;
                    SurfaceCollider ground = SurfaceCollider.near(store, x - 2.5, y - 2.5, z - 2.5, x + 3.5, y + 6, z + 3.5);
                    double px = x + 0.5, py = y, pz = z + 0.5;
                    int t = 0;
                    Arrays.fill(way, 0);
                    while (ground != null && t < 40 && ground.meets(px - half, py, pz - half, px + half, py + tall, pz + half)) {
                        if (tall > 2 && t == 0 && !ground.out(px - half, py, pz - half, px + half, py + tall, pz + half, (a, b, c) -> true, way)) {
                            // the game does not let him appear here
                            refused++;
                            break;
                        }
                        if (!ground.out(px - half, py, pz - half, px + half, py + tall, pz + half, (a, b, c) -> true, way)) {
                            t = 40;
                            break;
                        }
                        double part = Math.min(1, 0.12 / Math.sqrt(way[0] * way[0] + way[1] * way[1] + way[2] * way[2]));
                        px += way[0] * part;
                        py += way[1] * part;
                        pz += way[2] * part;
                        for (int i = 0; i < 3; i++) {
                            way[i] *= 1 - part;
                        }
                        t++;
                    }
                    in += t > 0 ? 1 : 0;
                    left += t == 40 ? 1 : 0;
                    if (t < 40) {
                        most = Math.max(most, t);
                        far = Math.max(far, Math.sqrt((px - x - 0.5) * (px - x - 0.5) + (py - y) * (py - y) + (pz - z - 0.5) * (pz - z - 0.5)));
                    }
                }
            }
        }
        // endermen fit badly into ways three blocks high, wide animals into holes one block wide
        ok(left <= all * (tall > 2 ? 0 : 0.012) && refused <= all * 0.05 && far < 1.2, "caves in " + name + ": of " + all + " boxes " + 2 * half + " wide and " + tall + " high " + in + " appear in a wall or the floor, " + refused + " are refused, and " + left
                + " stay in it (the others out after " + most + " ticks at most, " + Math.round(far * 100) / 100.0 + " block away at most)");
    }

    private static boolean open(double x, int y, double z, double half, double tall) {
        for (int bx = (int) Math.floor(x - half); bx < x + half; bx++) {
            for (int bz = (int) Math.floor(z - half); bz < z + half; bz++) {
                for (int by = y; by < y + tall; by++) {
                    if (full(bx, by, bz)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
