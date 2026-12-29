package com.github.xandergos.terraindiffusionmc.client.far;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

import java.io.IOException;
import java.io.InputStream;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * The distant land as blocks over a made-up hill, against a reckoning of its own: beside the loaded chunks the blocks lie within
 * one of the land's own height, from whatever height one looks; no block changes while the eye moves, unless its size does; what
 * can be seen is in the list of what is drawn, with the right heights; new land, and with it its haze, comes when its blocks are there. Each of these must find a fault planted in it.
 */
public final class FarBlocksCheck {
    private static final double CHUNKS = 192, NEAR = CHUNKS - 28, TWO = FarBlocks.two(1080, 771), BESIDE = FarBlocks.beside(CHUNKS), CURVE = 1 / 1.2742e7;
    private static final FarRing[] RINGS = FarHill.rings();
    /** On the hill's side, near the inner ring's edge. */
    private static final double X = 700.3, Z = 3300.8;
    private static int failed;

    public static void main(String[] args) throws IOException {
        join();
        standing();
        drawn();
        late();
        text();
        System.out.println(failed == 0 ? "PASS" : "FAIL: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) failed++;
    }

    // --- the reckoning -------------------------------------------------------------------------------------------------

    private static double ground, water, slope;

    /** The smooth land at a place given as twice its blocks: ground, water, how steep. */
    private static boolean land(long x2, long z2) {
        for (int k = 0; k < RINGS.length; k++) {
            FarRing r = RINGS[k];
            double j = (x2 * 0.5 - r.x0()) / r.cell, i = (z2 * 0.5 - r.z0()) / r.cell;
            if (j < 0 || i < 0 || j >= FarRing.CELLS || i >= FarRing.CELLS) continue;
            int b = (int) j, a = (int) i, c = a * FarRing.CORNERS + b, n = FarRing.CORNERS;
            if (!r.whole[a / FarRing.PATCH * FarRing.PATCHES + b / FarRing.PATCH]) continue;
            double u = i - a, v = j - b;
            ground = plane(r.height, c, u, v);
            water = plane(r.water, c, u, v);
            float o = u + v <= 1 ? r.height[c] : r.height[c + n + 1];
            slope = Math.hypot(r.height[c + 1] - o, r.height[c + n] - o) / r.cell;
            return true;
        }
        return false;
    }

    private static double plane(float[] h, int c, double u, double v) {
        int n = FarRing.CORNERS;
        return u + v <= 1 ? h[c] + v * (h[c + 1] - h[c]) + u * (h[c + n] - h[c]) : h[c + n + 1] + (1 - v) * (h[c + n] - h[c + n + 1]) + (1 - u) * (h[c + 1] - h[c + n + 1]);
    }

    private static double top(long s) {
        double rise = 1;
        while (rise < s * Math.min(1, 8 * slope)) rise *= 2;
        double top = Math.floor(ground / rise + 0.5) * rise;
        return ground > water ? Math.max(top, Math.floor(water) + 1) : Math.min(top, Math.ceil(water) - 1);
    }

    /** An eye, and the size and top of the block drawn for it at a place. The last two are faults: the size by the distance alone, the grid moving with the eye. */
    private record Eye(double x, double y, double z, boolean far, boolean moving) {
        Eye(double x, double y, double z) {
            this(x, y, z, false, false);
        }

        boolean whole(long x, long z, int size) {
            if (size == 0) return true;
            long s = 1L << size, a = x >> size << size, b = z >> size << size;
            if (!land(2 * a + s, 2 * b + s)) return false;
            int h = (int) (a >> size) * 0x9E3779B1 ^ (int) (b >> size) * 0x85EBCA77 ^ size * 0xC2B2AE3D;
            h = (h ^ h >>> 15) * 0x2C1B3C6D;
            h = (h ^ h >>> 12) * 0x297A2D39;
            double own = 0.88 + 0.24 * ((h ^ h >>> 15) >>> 8) / 16777216.0, edge = TWO * (s / 2) * own, along = size < 2 || far ? 0 : BESIDE * Math.pow(2, (size - 2) / 2.0) * own;
            double p = a + s * 0.5 - Math.floor(this.x), q = b + s * 0.5 - Math.floor(this.z), up = top(s) - y;
            return p * p + q * q + up * up >= edge * edge && p * p + q * q >= along * along;
        }

        /** Size and top, -1 without ground. */
        int size(long x, long z) {
            long dx = moving ? (long) Math.floor(this.x) : 0, dz = moving ? (long) Math.floor(this.z) : 0;
            int size = 0;
            while (size < FarBlocks.LARGEST && whole(x, z, size + 1)) size++;
            long s = 1L << size;
            if (!land(2 * ((x - dx >> size << size) + dx) + s, 2 * ((z - dz >> size << size) + dz) + s)) return -1;
            top = FarBlocksCheck.top(s);
            return size;
        }
    }

    private static double top;

    // --- the checks ----------------------------------------------------------------------------------------------------

    /** Under the edge of the loaded chunks, from the ground and from high up. */
    private static void join() {
        double right = join(false), wrong = join(true);
        say(right <= 1 + 1e-6 && wrong > 1.5, String.format("beside the chunks the blocks are at most %.3f off the land's own height, seen from 2 to 1,000 blocks over it; planted, their size by the distance alone: %.1f", right, wrong));
    }

    private static double join(boolean fault) {
        Random random = new Random(1);
        double worst = 0;
        for (double up : new double[]{2, 350, 1000}) {
            land(Math.round(2 * X), Math.round(2 * Z));
            Eye eye = new Eye(X, ground + up, Z, fault, false);
            for (int k = 0; k < 10000; k++) {
                double w = random.nextDouble() * 2 * Math.PI, d = NEAR + random.nextDouble() * (CHUNKS - NEAR);
                long x = (long) Math.floor(X + d * Math.cos(w)), z = (long) Math.floor(Z + d * Math.sin(w));
                int size = eye.size(x, z);
                if (size < 0) continue;
                // (the first block over a water's edge has to stand out of it)
                if (Math.abs(ground - water) < 1) continue;
                worst = Math.max(worst, Math.abs(top - ground));
            }
        }
        return worst;
    }

    /** The eye goes on by 100 blocks. */
    private static void standing() {
        int[] right = standing(false), wrong = standing(true);
        say(right[0] == 0 && right[1] > 0 && wrong[0] > 1000, String.format("while the eye moves by 100 blocks %d of %d blocks change without another size, %d times one's size changes; planted, the grid moving with the eye: %d change", right[0], right[2], right[1], wrong[0]));
    }

    private static int[] standing(boolean fault) {
        Random random = new Random(2);
        int n = 8000, moved = 0, sizes = 0;
        long[] x = new long[n], z = new long[n];
        int[] size = new int[n];
        double[] tops = new double[n];
        for (int k = 0; k < n; k++) {
            double w = random.nextDouble() * 2 * Math.PI, d = NEAR * Math.exp(random.nextDouble() * Math.log(4000 / NEAR));
            x[k] = (long) Math.floor(X + d * Math.cos(w));
            z[k] = (long) Math.floor(Z + d * Math.sin(w));
        }
        for (int step = 0; step <= 10; step++) {
            Eye eye = new Eye(X - 6.1 * step, 420 + step, Z + 7.9 * step, false, fault);
            for (int k = 0; k < n; k++) {
                int now = eye.size(x[k], z[k]);
                if (step > 0 && now != size[k]) sizes++;
                else if (step > 0 && top != tops[k]) moved++;
                size[k] = now;
                tops[k] = top;
            }
        }
        return new int[]{moved, sizes, n};
    }

    /** What the list holds, and what is written down of the blocks for the card. */
    private record Listed(Set<List<Integer>> pieces, Map<Integer, short[]> card, IntBuffer list, int count) {
    }

    private static Listed list(double x, double y, double z, double two) {
        FarBlocks blocks = new FarBlocks(new FrustumIntersection(new Matrix4f().scale(1e-6f)));   // (it sees all round)
        IntBuffer list = IntBuffer.allocate(4 * 4 * FarBlocks.ACROSS * FarBlocks.DOWN);
        Map<Integer, short[]> card = new HashMap<>();
        FarBlocks.Card put = (room, tops, looks) -> {
            short[] t = new short[tops.remaining()];
            tops.get(t);
            card.put(room, t);
        };
        // (the second time every patch is there, and only the pieces that can be seen are listed)
        for (int k = 0, still = 0; still < 2; k++) {
            list.clear();
            if (blocks.list(RINGS, x, y, z, two, BESIDE, NEAR, far2 -> CURVE * far2, list, put) >= 0 && blocks.settled()) still++;
            if (k > 20000) throw new IllegalStateException("the land is never taken in");
        }
        list.flip();
        Set<List<Integer>> pieces = new HashSet<>();
        int fx = (int) Math.floor(x), fz = (int) Math.floor(z), n = list.remaining() / FarBlocks.NUMBERS;
        for (int k = 0; k < n; k++) pieces.add(List.of(list.get(4 * k) + fx, list.get(4 * k + 1) + fz, list.get(4 * k + 2)));
        return new Listed(pieces, card, list, n);
    }

    /** Every block that can be seen is in the list, as high as reckoned; and hidden ones are left out. */
    private static void drawn() {
        for (double up : new double[]{2, 60}) {
            land(Math.round(2 * X), Math.round(2 * Z));
            double y = ground + up;
            Listed listed = list(X, y, Z, TWO);
            int[] right = seen(new Eye(X, y, Z), listed), higher = seen(new Eye(X, y + 200, Z), listed), other = seen(new Eye(X, y, Z), list(X, y, Z, TWO * 1.2));
            // (planted: seen from 200 blocks higher than the list is made for; made for blocks a fifth farther off than the program takes them)
            say(right[0] == 0 && right[1] == 0 && right[2] > 1000 && higher[0] > 0 && other[0] > 0, String.format(
                    "seen from %.0f blocks over the ground: of %d blocks in sight %d not in the list of %d pieces, %d of another height; planted: %d and %d missing", up, right[2], right[0], listed.count, right[1], higher[0], other[0]));
        }
    }

    /** Places at random: how many can be seen and are not listed, how many are listed with another top, how many were seen. */
    private static int[] seen(Eye eye, Listed listed) {
        Random random = new Random(3);
        int missing = 0, wrong = 0, seen = 0;
        Map<List<Integer>, Integer> where = new HashMap<>();
        int fx = (int) Math.floor(eye.x), fz = (int) Math.floor(eye.z);
        for (int k = 0; k < listed.count; k++) where.put(List.of(listed.list.get(4 * k) + fx, listed.list.get(4 * k + 1) + fz, listed.list.get(4 * k + 2)), listed.list.get(4 * k + 3));
        for (int k = 0; k < 8000; k++) {
            double w = random.nextDouble() * 2 * Math.PI, d = CHUNKS * Math.exp(random.nextDouble() * Math.log(5000 / CHUNKS));
            long x = (long) Math.floor(eye.x + d * Math.cos(w)), z = (long) Math.floor(eye.z + d * Math.sin(w));
            int size = eye.size(x, z);
            if (size < 0 || !open(eye, (x >> size) + 0.5, (z >> size) + 0.5, 1 << size, top)) continue;
            eye.size(x, z);
            seen++;
            int s = size + 4;
            Integer place = where.get(List.of((int) (x >> s << s), (int) (z >> s << s), size));
            if (place == null) {
                missing++;
                continue;
            }
            int column = (place & 0xffff) + (int) ((x >> size) & 15), row = (place >> 16) + (int) ((z >> size) & 15), n = FarTops.ROW;
            short[] tops = listed.card.get(row / n * FarBlocks.ACROSS + column / n);
            if (tops[4 * (row % n * n + column % n)] != top) wrong++;
        }
        return new int[]{missing, wrong, seen};
    }

    /** Whether nothing stands before the middle of a block's top. */
    private static boolean open(Eye eye, double x, double z, int s, double high) {
        double dx = x * s - eye.x, dz = z * s - eye.z, d = Math.hypot(dx, dz), up = high - CURVE * d * d - eye.y;
        for (double t = NEAR + 20; t < d - s * 0.75; ) {
            double y = eye.y + up * t / d + CURVE * t * t;
            int size = eye.size((long) Math.floor(eye.x + dx * t / d), (long) Math.floor(eye.z + dz * t / d));
            if (size >= 0 && top > y) return false;
            t += size < 0 ? 16 : Math.max(0.5 * (1 << size), 0.3 * (y - top));
        }
        return true;
    }

    /** The program reckons with the same numbers. */
    /**
     * New land: until its blocks are there the land before is drawn, and that is what the haze is worked out from ({@link FarBlocks#drawn}), not the newest rings. Far
     * away from the land there is nothing to be drawn as blocks.
     */
    private static void late() {
        FarBlocks blocks = new FarBlocks(new FrustumIntersection(new Matrix4f().scale(1e-6f)));
        IntBuffer list = IntBuffer.allocate(FarBlocks.NUMBERS * 4 * FarBlocks.ACROSS * FarBlocks.DOWN);
        FarBlocks.Card none = (room, tops, looks) -> { };
        FarRing[] newer = FarHill.rings();
        int first = 0, old = 0, wrong = 0, pictures = 0;
        double y = 400;
        while (first < 100_000 && !(blocks.list(RINGS, X, y, Z, TWO, BESIDE, NEAR, far2 -> CURVE * far2, list.clear(), none) >= 0 && blocks.settled())) first++;
        wrong += blocks.drawn()[0] == RINGS[0] ? 0 : 1;
        do {
            blocks.list(newer, X, y, Z, TWO, BESIDE, NEAR, far2 -> CURVE * far2, list.clear(), none);
            FarRing shown = blocks.drawn()[0];
            if (shown == RINGS[0]) old++;
            if (shown != (blocks.settled() ? newer : RINGS)[0]) wrong++;
        } while (!blocks.settled() && ++pictures < 100_000);
        boolean there = blocks.settled();
        int away = blocks.list(newer, X + 1e7, y, Z, TWO, BESIDE, NEAR, far2 -> CURVE * far2, list.clear(), none);
        say(wrong == 0 && old > 0 && there && away == -1, "new land: " + old + " pictures more of the land before, " + wrong + " of them with the newer land's haze; 10,000 km away " + (away == -1 ? "no blocks" : away + " pieces of the old land"));
    }

    private static void text() throws IOException {
        String t;
        try (InputStream in = FarBlocks.class.getResourceAsStream("/td_shaders/photon/td_photon_far_vertex.glsl")) {
            t = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<String> gone = new ArrayList<>();
        for (String s : Arrays.asList("TD_FAR_BLOCKS = " + FarBlocks.PIECE + ";", "TD_FAR_NONE = " + FarTops.NONE + ";", "0.88 + 0.24 *", "0x9E3779B1u", "0x85EBCA77u", "0xC2B2AE3Du", "0x2C1B3C6Du", "0x297A2D39u", "TD_FAR_LOOK = 0;")) {
            if (!t.contains(s)) gone.add(s);
        }
        say(gone.isEmpty(), "the program has the same numbers" + (gone.isEmpty() ? "" : ", but for " + gone));
    }
}
