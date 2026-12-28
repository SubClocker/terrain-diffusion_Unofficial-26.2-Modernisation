package com.github.xandergos.terraindiffusionmc.smooth;

import java.util.Random;

/**
 * Self-checking test of the smooth ground without the game (run its main): that the ways to work it out agree,
 * that gaps stay open, that built blocks hold it, and that boxes walk over it without falling through.
 */
public class SurfaceCheck {
    private static final int N = 64, H = 48;
    private static final short[] CELL = new short[N * H * N];
    private static final int SOIL = SmoothCells.SOLID | SmoothCells.GROUND, ROCK = SOIL | SmoothCells.ROCK, BUILT = SmoothCells.SOLID | SmoothCells.PINS,
            SANDSTONE = ROCK | SmoothCells.THICK, COBBLE = SANDSTONE | SmoothCells.MIXED;
    private static int fails;

    private static void ok(boolean good, String what) {
        System.out.println((good ? "PASS " : "FAIL ") + what);
        if (!good) {
            fails++;
        }
    }

    private static int at(int x, int y, int z) {
        return y < 0 ? SOIL : y >= H || x < 0 || z < 0 || x >= N || z >= N ? 0 : CELL[(y * N + z) * N + x];
    }

    private static void put(int x, int y, int z, int bits) {
        CELL[(y * N + z) * N + x] = (short) bits;
    }

    private static int top(int x, int z) {
        double v = 16 + 5 * Math.sin(x * 0.12) + 4 * Math.cos(z * 0.11 + x * 0.04) + 0.8 * Math.sin(x * 0.6) * Math.cos(z * 0.5);
        return (int) Math.round(v);
    }

    public static void main(String[] a) {
        for (int x = 0; x < N; x++) {
            for (int z = 0; z < N; z++) {
                int t = top(x, z);
                for (int y = 0; y <= t; y++) {
                    put(x, y, z, x > 40 ? ROCK : SOIL);
                }
            }
        }
        // a tunnel one wide and two high, and a floor of built blocks
        for (int x = 8; x < 30; x++) {
            put(x, 6, 20, 0);
            put(x, 7, 20, 0);
        }
        for (int x = 30; x < 36; x++) {
            for (int z = 30; z < 36; z++) {
                for (int y = 0; y < H; y++) {
                    put(x, y, z, y < 18 ? SOIL : y == 18 ? BUILT : 0);
                }
            }
        }
        // scree: stones that are built with too, strewn over the slope; and beds of sandstone in the rock
        Random strewn = new Random(3);
        for (int x = 4; x < 60; x++) {
            for (int z = 40; z < 60; z++) {
                for (int y = top(x, z), low = y - 3; y > low; y--) {
                    if (strewn.nextInt(6) == 0) {
                        put(x, y, z, COBBLE);
                    }
                }
            }
        }
        for (int x = 46; x < 62; x++) {
            for (int z = 4; z < 28; z++) {
                for (int y = 8; y <= top(x, z); y++) {
                    if (y % 5 < 2) {
                        put(x, y, z, SANDSTONE);
                    }
                }
            }
        }
        // on a level place: walls of cobblestone and sandstone one and two thick, four high
        for (int x = 8; x < 26; x++) {
            for (int z = 4; z < 18; z++) {
                for (int y = 0; y < H; y++) {
                    boolean wall = y > 18 && y < 23 && x > 11 && x < 22 && (z == 8 || z == 13 || z == 14);
                    put(x, y, z, y <= 18 ? SOIL : wall ? z == 8 ? COBBLE : SANDSTONE : 0);
                }
            }
        }

        // a lake in the hollows
        int lake = 13;
        for (int x = 0; x < N; x++) {
            for (int z = 0; z < N; z++) {
                for (int y = lake; y > top(x, z) && (at(x, y, z) & SmoothCells.SOLID) == 0; y--) {
                    put(x, y, z, SmoothCells.WATER);
                }
            }
        }

        // leaves and fences here and there, two and three blocks over the ground
        for (int x = 0; x < N; x++) {
            for (int z = 0; z < N; z++) {
                int y = top(x, z) + 3 + strewn.nextInt(2);
                if (strewn.nextInt(4) == 0 && at(x, y, z) == 0) {
                    put(x, y, z, strewn.nextInt(8) == 0 ? SmoothCells.PINS : SmoothCells.LEAF);
                }
            }
        }

        SmoothCells cells = SurfaceCheck::at;
        SurfaceStore store = new SurfaceStore(cells);
        SurfaceView plain = SurfaceView.direct(cells);
        int wrong = 0, moved = 0, far = 0;
        for (int x = 1; x < N - 1; x++) {
            for (int y = 1; y < H - 1; y++) {
                for (int z = 1; z < N - 1; z++) {
                    int m = store.corner(x, y, z);
                    moved += m != 0 ? 1 : 0;
                    if (m != plain.corner(x, y, z) || store.open(x, y, z) != plain.open(x, y, z)) {
                        wrong++;
                    }
                    if (Math.abs(SurfaceView.moveX(m)) > 0.5 || Math.abs(SurfaceView.moveY(m)) > 0.5 || Math.abs(SurfaceView.moveZ(m)) > 0.5) {
                        far++;
                    }
                }
            }
        }
        ok(wrong == 0 && moved > 1000, "kept and plain answers agree (" + moved + " moved corners, " + wrong + " differ)");
        ok(far == 0, "no corner leaves its place by more than half a block");

        int held = 0;
        for (int x = 30; x <= 36; x++) {
            for (int z = 30; z <= 36; z++) {
                held += store.corner(x, 18, z) != 0 || store.corner(x, 19, z) != 0 ? 1 : 0;
            }
        }
        ok(held == 0, "corners of built blocks stay on the grid");

        int stay = 0, strays = 0, stones = 0;
        for (int x = 12; x < 22; x++) {
            for (int y = 19; y < 23; y++) {
                for (int z = 8; z < 15; z++) {
                    stay += (at(x, y, z) & SmoothCells.THICK) != 0 && !SurfaceShape.built(cells, x, y, z) ? 1 : 0;
                }
            }
        }
        for (int x = 6; x < 58; x++) {
            for (int z = 6; z < 58; z++) {
                int y = z > 41 ? top(x, z) : z < 27 && x > 47 ? top(x, z) : 0;
                if (y > 0 && (at(x, y, z) & SmoothCells.THICK) != 0) {
                    stones++;
                    strays += SurfaceShape.built(cells, x, y, z) ? 1 : 0;
                }
            }
        }
        ok(stay == 0, "walls of cobblestone and sandstone stay cubes (" + stay + " blocks do not)");
        ok(strays <= stones / 50, "stones in scree and beds in a slope are ground (" + strays + " of " + stones + " are not)");

        int sunk = 0, shore = 0, dips = 0, under = 0;
        for (int x = 4; x < N - 4; x++) {
            for (int z = 4; z < N - 4; z++) {
                boolean ground = false, water = false, over = false;
                for (int i = 0; i < 4; i++) {
                    int c = at(x - (i & 1), lake, z - (i >> 1));
                    ground |= (c & SmoothCells.SOLID) != 0;
                    water |= c == SmoothCells.WATER;
                    over |= at(x - (i & 1), lake + 1, z - (i >> 1)) != 0;
                }
                if (ground && water && !over) {
                    shore++;
                    double y = SurfaceView.moveY(store.corner(x, lake + 1, z));
                    sunk += y < -0.08 && y > -0.19 || y < -0.31 ? 1 : 0;
                    dips += y < -0.19 ? 1 : 0;
                }
                if ((at(x, lake, z) & SmoothCells.SOLID) != 0 && at(x, lake + 1, z) == 0) {
                    under += Math.max(Math.max(SurfaceView.moveY(store.corner(x, lake + 1, z)), SurfaceView.moveY(store.corner(x + 1, lake + 1, z))),
                            Math.max(SurfaceView.moveY(store.corner(x, lake + 1, z + 1)), SurfaceView.moveY(store.corner(x + 1, lake + 1, z + 1)))) < -0.08 ? 1 : 0;
                }
            }
        }
        ok(shore > 50 && dips > shore / 2 && sunk == 0, "the edge of a shore dips well below the water or stays above it (" + sunk + " of " + shore
                + " corners lie between, " + dips + " dip)");
        ok(under == 0, "no ground level with water goes under as a whole (" + under + " blocks do)");
        int[] one = new int[27];
        for (int i = 0; i < 27; i++) {
            one[i] = i < 6 ? SOIL : i == 13 ? COBBLE : 0;
        }
        ok(!SurfaceShape.built((x, y, z) -> x < -1 || y < -1 || z < -1 || x > 1 || y > 1 || z > 1 ? 0 : one[(y + 1) * 9 + (z + 1) * 3 + x + 1], 0, 0, 0),
                "a stone that lies alone at the edge of a bank is ground");

        double least = 9;
        for (int x = 10; x < 28; x++) {
            SurfaceCollider c = SurfaceCollider.near(store, x + 0.2, 6, 20.2, x + 0.8, 7.9, 20.8);
            if (c != null) {
                least = Math.min(least, 1.8 + c.slide(1, x + 0.2, 6.05, 20.2, x + 0.8, 7.85, 20.8, 0.5) - c.slide(1, x + 0.2, 6.05, 20.2, x + 0.8, 7.85, 20.8, -0.5));
            }
        }
        ok(least > 1.81, "a tunnel two blocks high still takes a player (at least " + least + " high)");

        // the walks are over ground alone: a fence that touches the ground holds a step to the grid, and one has to jump there
        for (int i = 0; i < CELL.length; i++) {
            CELL[i] = (CELL[i] & SmoothCells.SOLID) == 0 && CELL[i] != SmoothCells.WATER ? 0 : CELL[i];
        }
        walk(new SurfaceStore(cells));
        snow(cells);
        drifts(cells);
        System.exit(fails == 0 ? 0 : 1);
    }

    private static final double HALF = 0.3, HIGH = 1.8;
    private static double x, y, z;

    /** Moves the box along an axis as the game does: against the cubes that are left, and against the surface. */
    private static double slide(SurfaceStore store, SurfaceCollider ground, int axis, double by) {
        double[] lo = {x - HALF, y, z - HALF}, hi = {x + HALF, y + HIGH, z + HALF};
        int b = (axis + 1) % 3, c = (axis + 2) % 3;
        for (int cx = (int) Math.floor(lo[0] - 1); cx <= hi[0] + 1; cx++) {
            for (int cy = (int) Math.floor(lo[1] - 1); cy <= hi[1] + 1; cy++) {
                for (int cz = (int) Math.floor(lo[2] - 1); cz <= hi[2] + 1; cz++) {
                    int[] q = {cx, cy, cz};
                    if ((at(cx, cy, cz) & SmoothCells.SOLID) == 0 || store.open(cx, cy, cz) >= 0
                            || hi[b] - 1e-7 <= q[b] || lo[b] + 1e-7 >= q[b] + 1 || hi[c] - 1e-7 <= q[c] || lo[c] + 1e-7 >= q[c] + 1) {
                        continue;
                    }
                    if (by > 0 && q[axis] >= hi[axis] - 1e-7) {
                        by = Math.min(by, q[axis] - hi[axis]);
                    } else if (by < 0 && q[axis] + 1 <= lo[axis] + 1e-7) {
                        by = Math.max(by, q[axis] + 1 - lo[axis]);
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

    /** Boxes that go in all directions with gravity: they have to stay out of the ground, and get on. */
    private static void walk(SurfaceStore store) {
        Random r = new Random(5);
        double deepest = 0;
        int lost = 0, steps = 0, held = 0;
        for (int run = 0; run < 200; run++) {
            x = 8 + r.nextDouble() * 48;
            z = 8 + r.nextDouble() * 48;
            y = 40;
            double dir = r.nextDouble() * 6.283;
            for (int tick = 0; tick < 260 && x > 6 && x < N - 6 && z > 6 && z < N - 6; tick++) {
                boolean go = tick > 140;
                double dx = go ? Math.cos(dir) * 0.2 : 0, dz = go ? Math.sin(dir) * 0.2 : 0;
                SurfaceCollider c = SurfaceCollider.near(store, x - 0.6, y - 0.4, z - 0.6, x + 0.6, y + HIGH + 0.7, z + 0.6);
                slide(store, c, 1, -0.3);
                double ox = x, oy = y, oz = z, mx = slide(store, c, 0, dx), mz = slide(store, c, 2, dz);
                if (mx != dx || mz != dz) {
                    // as the game's own step up: the surface's rise, and a full step onto a cube of half height or less
                    double nx = x, nz = z, up = c == null ? -1 : c.rise(store, ox - HALF, oy, oz - HALF, ox + HALF, oy + HIGH, oz + HALF, dx, dz, SurfaceCollider.STEP);
                    if (up > 0) {
                        x = ox;
                        z = oz;
                        slide(store, c, 1, up);
                        double sx = slide(store, c, 0, dx), sz = slide(store, c, 2, dz);
                        if (sx * sx + sz * sz > mx * mx + mz * mz) {
                            mx = sx;
                            mz = sz;
                        } else {
                            x = nx;
                            y = oy;
                            z = nz;
                        }
                    }
                }
                if (go) {
                    steps++;
                    held += Math.hypot(mx, mz) < 0.05 && ahead(store, dx / 0.2, dz / 0.2) < 0.6 ? 1 : 0;
                }
                SurfaceCollider here = SurfaceCollider.near(store, x - HALF, y, z - HALF, x + HALF, y + HIGH, z + HALF);
                deepest = here == null ? deepest : Math.max(deepest, here.depth(x - HALF, y, z - HALF, x + HALF, y + HIGH, z + HALF));
                if (y < 2) {
                    lost++;
                    break;
                }
            }
        }
        ok(lost == 0, "nothing falls through the ground (" + lost + " of 200)");
        ok(deepest < 1.0e-4, "nothing gets into the ground (deepest " + deepest + ")");
        ok(held < 0.01 * steps, "nothing stops at ground that is no higher than a step (" + held + " times in " + steps + ")");
    }

    private static void lay(SurfaceStore to, int x, int z, int layers) {
        int top = highest(x, z);
        for (int k = 0; k < 2; k++) {
            int bits = Math.clamp(layers - 8 * k, 1, 8) - 1;
            if (at(x, top + 1 + k, z) != bits * SmoothCells.SNOW) {
                put(x, top + 1 + k, z, bits * SmoothCells.SNOW);
                to.changedSnow(x, top + 1 + k, z, bits * SmoothCells.SNOW);
            }
        }
    }

    /** Snow that is not of the same height everywhere slopes on level ground too; even snow leaves it a cube. All ways to work it out agree, also while it falls and thaws. */
    private static void drifts(SmoothCells cells) {
        // level ground in one half
        for (int bx = 0; bx < N; bx++) {
            for (int bz = 0; bz < N; bz++) {
                for (int by = 0; by < H; by++) {
                    int bits = at(bx, by, bz) & ~(7 * SmoothCells.SNOW);
                    put(bx, by, bz, bz < 28 ? by <= 15 ? SOIL : 0 : bits);
                }
            }
        }
        SurfaceStore kept = new SurfaceStore(cells);
        int cubes = 0, slopes = 0;
        for (int bx = 4; bx < N - 4; bx++) {
            for (int bz = 4; bz < 24; bz++) {
                cubes += kept.open(bx, 15, bz) < 0 ? 1 : 0;
            }
        }
        int all = (N - 8) * 20;
        ok(cubes == all, "level ground without snow is cubes (" + (all - cubes) + " not)");
        Random r = new Random(21);
        int[] layers = new int[N * N];
        int differ = 0, asked = 0;
        for (int round = 0; round < 24; round++) {
            for (int i = 0; i < 700; i++) {
                int bx = r.nextInt(N), bz = r.nextInt(N), k = bz * N + bx;
                layers[k] = Math.clamp(layers[k] + (round < 8 ? 1 + r.nextInt(4) : r.nextInt(9) - 4), 0, 16);
                lay(kept, bx, bz, layers[k]);
            }
            SurfaceStore fresh = new SurfaceStore(cells);
            SurfaceView plain = SurfaceView.direct(cells);
            for (int bx = 1; bx < N - 1; bx++) {
                for (int bz = 1; bz < N - 1; bz++) {
                    int top = highest(bx, bz);
                    for (int by = Math.max(0, top - 3); by <= top; by++) {
                        int a = kept.open(bx, by, bz), b = fresh.open(bx, by, bz);
                        asked++;
                        differ += a != b ? 1 : 0;
                        if ((bx + 7 * bz + round) % 9 == 0) {
                            differ += b != plain.open(bx, by, bz) ? 1 : 0;
                        }
                        slopes += bz > 3 && bz < 24 && by == top && a > 0 ? 1 : 0;
                    }
                }
            }
        }
        ok(differ == 0, "where snow slopes is known as it falls and thaws (" + differ + " of " + asked + " blocks differ)");
        ok(slopes > 1000, "uneven snow slopes on level ground (" + slopes + " times)");
        for (int bx = 0; bx < N; bx++) {
            for (int bz = 0; bz < N; bz++) {
                lay(kept, bx, bz, 5);
            }
        }
        cubes = 0;
        for (int bx = 4; bx < N - 4; bx++) {
            for (int bz = 4; bz < 24; bz++) {
                cubes += kept.open(bx, 15, bz) < 0 ? 1 : 0;
            }
        }
        ok(cubes == all, "level ground under even snow is cubes (" + (all - cubes) + " not)");
    }

    /** Snow lifts the ground by its layers, also where more of it lies on blocks full of it, and is known as it grows. */
    private static void snow(SmoothCells cells) {
        SurfaceStore grown = new SurfaceStore(cells);
        Random r = new Random(9);
        double[] at = new double[2 * 400];
        for (int i = 0; i < at.length; i++) {
            at[i] = 8 + r.nextDouble() * (N - 16);
        }
        double[] bare = new double[400];
        int missed = 0, other = 0, asked = 0;
        double worst = 0;
        for (int layers = 0; layers <= 16; layers++) {
            for (int bx = 0; bx < N; bx++) {
                for (int bz = 0; bz < N; bz++) {
                    int top = highest(bx, bz);
                    for (int k = 0; k < 2 && layers > 0; k++) {
                        int bits = Math.clamp(layers - 8 * k, 1, 8) - 1;
                        if (at(bx, top + 1 + k, bz) != bits * SmoothCells.SNOW) {
                            put(bx, top + 1 + k, bz, bits * SmoothCells.SNOW);
                            grown.changedSnow(bx, top + 1 + k, bz, bits * SmoothCells.SNOW);
                        }
                    }
                }
            }
            SurfaceStore fresh = new SurfaceStore(cells);
            // the lowest layer is no hindrance to feet, nor is the lowest on a block full of snow
            double rise = (layers == 0 ? 0 : layers == 9 ? 7 : layers - 1) / 8.0;
            for (int i = 0; i < bare.length; i++) {
                double px = at[2 * i], pz = at[2 * i + 1], ground = highest((int) px, (int) pz) + 1;
                if (fresh.open((int) px, (int) ground - 1, (int) pz) < 0) {
                    continue;
                }
                if (layers == 0) {
                    // snow lies on the tops of the blocks, not on the sides that lean out of a step
                    SurfaceCollider c = SurfaceCollider.keep(fresh, px - 0.3, ground - 0.6, pz - 0.3, px + 0.3, ground + 1.8, pz + 0.3);
                    double h = c.top(px, ground, pz, 1, null);
                    bare[i] = !Double.isNaN(h) && c.side(c.hit()) == 1 && c.ownerY(c.hit()) == ground - 1 ? h : Double.NaN;
                    continue;
                }
                if (Double.isNaN(bare[i])) {
                    continue;
                }
                double foot = bare[i] + rise;
                SurfaceCollider c = SurfaceCollider.keep(fresh, px - 0.3, foot, pz - 0.3, px + 0.3, foot + 1.8, pz + 0.3);
                double h = c.top(px, foot, pz, 1, null);
                asked++;
                if (Double.isNaN(h)) {
                    missed++;
                    continue;
                }
                worst = Math.max(worst, Math.abs(h - bare[i] - rise));
                double g = SurfaceCollider.keep(grown, px - 0.3, foot, pz - 0.3, px + 0.3, foot + 1.8, pz + 0.3).top(px, foot, pz, 1, null);
                other += g == h ? 0 : 1;
            }
        }
        ok(asked > 1000 && missed == 0, "ground under deep snow is found (" + missed + " times of " + asked + " not)");
        ok(worst < 0.03, "snow lifts the ground by its layers, up to two blocks (" + worst + " off at most)");
        ok(other == 0, "snow that grows is known (" + other + " times not)");
    }

    /** The highest full block of a column. */
    private static int highest(int bx, int bz) {
        int top = H - 3;
        while ((at(bx, top, bz) & SmoothCells.SOLID) == 0) {
            top--;
        }
        return top;
    }

    /** The highest ground on the next 0.9 blocks of a way, over the feet. */
    private static double ahead(SurfaceStore store, double dx, double dz) {
        double most = -9;
        for (double way = 0.1; way < 1; way += 0.1) {
            double qx = x + dx * way, qz = z + dz * way;
            int bx = (int) qx, bz = (int) qz, top = H - 2;
            while ((at(bx, top, bz) & SmoothCells.SOLID) == 0) {
                top--;
            }
            SurfaceCollider c = store.open(bx, top, bz) < 0 ? null : SurfaceCollider.near(store, qx, top - 1, qz, qx, top + 3, qz);
            most = Math.max(most, (c == null ? top + 1 : c.top(qx, top + 1, qz, 2, null)) - y);
        }
        return most;
    }
}
