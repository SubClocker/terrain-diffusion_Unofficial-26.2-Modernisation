package com.github.xandergos.terraindiffusionmc.client.weather;

import java.util.Random;

/**
 * No cell of cloud that is left out ({@link BuriedClouds}) may leave a hole that is seen from outside: until the next mesh it may only
 * lie where the ground stands above it. And in the middle of a mountain none may stay. A plain, a mountain, a mountain with a gorge
 * and one whose far side is not loaded; cameras in many places, far out and on both sides of the origin; the layer drifts every way.
 */
public final class BuriedCloudsCheck {
    private static final int SIZE = 256, RADIUS = 60, FAR = 17;
    private static final float BOTTOM = -526.67f;
    private static int wrong;

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) wrong++;
    }

    public static void main(String[] args) {
        BuriedClouds.Ground plain = (x, z) -> -600;
        long[] sky = new long[SIZE * SIZE];
        Random luck = new Random(7);
        for (int i = 0; i < sky.length; i++) sky[i] = luck.nextInt(4) == 0 ? 0 : luck.nextLong() | 1;
        double[][] places = {{0.5, 0.5}, {-61903.4, 124170.6}, {19_900_003.9, -14_500_000.2}, {-7.99, 11.99}, {1234.0, -4321.0}};
        for (double[] at : places) {
            double cx = Math.floor(at[0]), cz = Math.floor(at[1]);
            BuriedClouds.Ground hill = (x, z) -> (int) (-440 - 1.2 * Math.hypot(x - cx - 20, z - cz + 13)),
                    gorge = (x, z) -> Math.abs(x - cx - 0.4 * (z - cz) - 30) < 5 ? -600 : hill.over(x, z),
                    half = (x, z) -> x < cx + 9 ? hill.over(x, z) : Integer.MIN_VALUE;
            int[] n = {holes(sky, at, plain)[1], holes(sky, at, hill)[1], holes(sky, at, gorge)[1], holes(sky, at, half)[1]};
            int bad = holes(sky, at, hill)[0] + holes(sky, at, gorge)[0] + holes(sky, at, half)[0], left = holes(sky, at, hill)[2];
            say(n[0] == 0 && bad == 0 && left == 0 && n[2] > 0 && n[2] < n[1] && n[3] > 0 && n[3] < n[1], String.format("camera at %.1f, %.1f: left out over a plain %d, in a mountain %d, with a gorge %d, half of it loaded %d; %d seen as holes; %d stay although they lie well inside the mountain", at[0], at[1], n[0], n[1], n[2], n[3], bad, left));
            BuriedClouds.without = 2;
            int found = holes(sky, at, hill)[0] + holes(sky, at, gorge)[0];
            BuriedClouds.without = 1;
            int stay = holes(sky, at, hill)[2];
            BuriedClouds.without = 0;
            say(found > 0 && stay > 0, "planted faults, found: the layer's drift forgotten, " + found + " holes; nothing left out, " + stay + " cells in the mountain");
        }
        // the same cell of the layer comes again every 256 cells: none that lies over open land may go with one in the ground
        long[] few = new long[90 * 90];
        java.util.Arrays.fill(few, 5);
        BuriedClouds b = new BuriedClouds();
        say(b.empty(few, 90, 90, 3, 4, 0, 0, BOTTOM, 85, FAR, false, (x, z) -> 100) == 81 && b.empty(few, 90, 90, 3, 4, 0, 0, BOTTOM, 90, FAR, false, (x, z) -> 100) == 0, "a layer that repeats inside the mesh: only cells that come once are looked at");
        // in the dark no cloud within 48 blocks, wherever the layer lies, until the next mesh; none further off is missing
        int close = 0, gone = 0, light = 0;
        for (double[] at : places) {
            long[] cells = sky.clone();
            b.empty(cells, SIZE, SIZE, 250, 3, at[0], at[1], BOTTOM, RADIUS, FAR, true, plain);
            for (int j = -FAR; j <= FAR; j++)
                for (int i = -FAR; i <= FAR; i++) {
                    int c = Math.floorMod(250 + i, SIZE) + Math.floorMod(3 + j, SIZE) * SIZE;
                    // (the camera's own cell begins up to 12 blocks before it, and it or the layer goes on by one)
                    boolean near = 12 * i < 48 + 12 && 12 * i + 12 > -48 && 12 * j < 48 + 12 && 12 * j + 12 > -48;
                    if (near && cells[c] != 0) close++;
                    if (cells[c] == 0 && sky[c] != 0 && Math.max(Math.abs(i), Math.abs(j)) > 6) gone++;
                }
            b.giveBack(cells);
            light += b.empty(cells, SIZE, SIZE, 250, 3, at[0], at[1], BOTTOM, RADIUS, FAR, false, plain);
        }
        say(close == 0 && gone == 0 && light == 0, "in the dark " + close + " cells stay within 48 blocks, " + gone + " further off are missing; in the light " + light + " missing");
        if (wrong > 0) throw new AssertionError(wrong + " wrong");
        System.out.println("clouds in the ground: all checks passed");
    }

    /** {places where a cell left out would be missed before the next mesh is made, cells left out, cells left in although deep inside}. */
    private static int[] holes(long[] sky, double[] camera, BuriedClouds.Ground ground) {
        long[] cells = sky.clone();
        int cellX = 250, cellZ = 3, holes = 0, deep = 0;
        BuriedClouds b = new BuriedClouds();
        int n = b.empty(cells, SIZE, SIZE, cellX, cellZ, camera[0], camera[1], BOTTOM, RADIUS, FAR, false, ground);
        for (int j = -FAR; j <= FAR; j++)
            for (int i = -FAR; i <= FAR; i++) {
                int c = Math.floorMod(cellX + i, SIZE) + Math.floorMod(cellZ + j, SIZE) * SIZE;
                if (sky[c] == 0) continue;
                boolean gone = cells[c] == 0, inside = true;
                // everywhere the cell may lie: the camera's own begins up to 12 blocks before it
                for (double dz = 0; dz < 12; dz += 1.9)
                    for (double dx = 0; dx < 12; dx += 1.9) {
                        double x0 = camera[0] + 12 * i - dx, z0 = camera[1] + 12 * j - dz;
                        boolean in = true;
                        for (int z = (int) Math.floor(z0); z < z0 + 12 && in; z++)
                            for (int x = (int) Math.floor(x0); x < x0 + 12 && in; x++) in = ground.over(x, z) >= BOTTOM + 4;
                        inside &= in;
                        if (gone && !in) holes++;
                    }
                // (with two blocks to spare on every side; the mountain is a cone, so its corners speak for all of the square)
                for (int k = 0; k < 4; k++) inside &= ground.over((int) Math.floor(camera[0]) + 12 * i + (k & 1) * 28 - 14, (int) Math.floor(camera[1]) + 12 * j + (k >> 1) * 28 - 14) >= BOTTOM + 4;
                if (inside && !gone) deep++;
            }
        b.giveBack(cells);
        if (!java.util.Arrays.equals(cells, sky)) say(false, "the layer was not given back as it was");
        return new int[]{holes, n, deep};
    }
}
