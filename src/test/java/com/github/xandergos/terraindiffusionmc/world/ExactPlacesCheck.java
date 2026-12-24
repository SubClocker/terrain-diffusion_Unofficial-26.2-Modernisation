package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;

import java.util.SplittableRandom;

/**
 * The two ways to reckon places. Worlds of scale 1 to 8: the noise and the places are, bit for bit, the floats they always were. A
 * metre world: the same noise near the middle of the world, and out at its edge every block told apart from the next, without steps.
 */
public final class ExactPlacesCheck {
    private static int wrong;

    private static void say(boolean good, String what) {
        System.out.println((good ? "  ok     " : "  WRONG  ") + what);
        if (!good) wrong++;
    }

    private static FastNoiseLite noise(FastNoiseLite.NoiseType type, int octaves) {
        FastNoiseLite f = new FastNoiseLite(4711);
        f.SetNoiseType(type);
        f.SetFrequency(1f);
        if (octaves > 1) {
            f.SetFractalType(FastNoiseLite.FractalType.FBm);
            f.SetFractalOctaves(octaves);
        }
        return f;
    }

    public static void main(String[] args) {
        FastNoiseLite[] all = {noise(FastNoiseLite.NoiseType.OpenSimplex2, 1), noise(FastNoiseLite.NoiseType.OpenSimplex2, 3), noise(FastNoiseLite.NoiseType.Perlin, 1)};
        int[] octaves = {1, 3, 1};
        String[] names = {"simplex", "simplex of 3 octaves", "perlin"};
        for (int k = 0; k < all.length; k++) {
            FastNoiseLite f = all[k];
            boolean three = k < 2;
            SplittableRandom r = new SplittableRandom(k);
            ExactPlaces.set(false);
            int off = 0;
            for (int i = 0; i < 200_000; i++) {
                double x = r.nextInt(-5_308_416, 5_308_416) / (r.nextInt(3, 900) + 0.5), z = r.nextInt(-2_654_208, 2_654_208) * 0.043, y = r.nextInt(-512, 1500) / 9.0;
                if (Float.floatToRawIntBits(f.at(x, z)) != Float.floatToRawIntBits(f.GetNoise((float) x, (float) z))) off++;
                if (three && Float.floatToRawIntBits(f.at(x, y, z)) != Float.floatToRawIntBits(f.GetNoise((float) x, (float) y, (float) z))) off++;
            }
            say(off == 0, names[k] + ", scale 1 to 8: " + off + " places differ from the floats");
            ExactPlaces.set(true);
            double bend = 0;
            int same = 0, away = 0, coarse = 0, n = 100_000;
            for (int i = 0; i < n; i++) {
                double x = r.nextInt(-2000, 2000) / 7.0, z = r.nextInt(-2000, 2000) / 7.0;
                // (in three dimensions the noise has small jumps of its own, where the nearest corner changes)
                if (Math.abs(f.at(x, z) - f.GetNoise((float) x, (float) z)) > 1e-3 || three && Math.abs(f.at(x, 3.3, z) - f.GetNoise((float) x, 3.3f, (float) z)) > 1e-3) away++;
                int far = 19_900_000 - r.nextInt(400_000), side = r.nextInt(-9_900_000, 9_900_000);
                // (waves of 40 blocks: three neighbours lie nearly on a line, unless the places are rounded)
                double a = f.at(far / 40.0, side / 40.0), b = f.at((far + 1) / 40.0, side / 40.0), c = f.at((far + 2) / 40.0, side / 40.0);
                bend = Math.max(bend, Math.abs(a + c - 2 * b));
                if (a == b) same++;
                if (f.GetNoise((float) (far / 40.0), (float) (side / 40.0)) == f.GetNoise((float) ((far + 1) / 40.0), (float) (side / 40.0))) coarse++;
            }
            say(away < n / 500, names[k] + ", metre world, near the middle: " + away + " of " + n + " places are more than a thousandth from the floats");
            say(bend < (octaves[k] > 1 ? 0.15 : 0.05), names[k] + ", metre world, 19.9 million blocks out: three neighbours bend by at most " + bend);
            say(same < n / 1000, names[k] + ", metre world, 19.9 million blocks out: " + same + " of " + n + " neighbours are the same (as floats: " + coarse + ")");
        }
        ExactPlaces.set(false);
        SplittableRandom r = new SplittableRandom(9);
        int off = 0;
        for (int i = 0; i < 300_000; i++) {
            int b = r.nextInt(-5_308_416, 5_308_416), s = r.nextInt(1, 9), first = Math.floorDiv(b, s) - r.nextInt(200);
            float o = r.nextFloat();
            if (ExactPlaces.of(b, o) != b + o || ExactPlaces.of(b * 3.7) != (float) (b * 3.7) || ExactPlaces.pixel(b, s, first) != (b + 0.5f) / s - 0.5f - first) off++;
        }
        say(off == 0, "places, scale 1 to 8: " + off + " differ from the floats");
        ExactPlaces.set(true);
        double worst = 0;
        for (int i = 0; i < 300_000; i++) {
            int b = r.nextInt(-19_900_000, 19_900_000), s = r.nextInt(1, 31), first = Math.floorDiv(b, s) - r.nextInt(200);
            worst = Math.max(worst, Math.abs(ExactPlaces.pixel(b, s, first) - ((b + 0.5) / s - 0.5 - first)) * s);
        }
        say(worst < 0.01, "places in a row of pixels, metre world: at most " + worst + " blocks off");
        ExactPlaces.set(false);
        if (wrong > 0) {
            System.err.println("exact places: " + wrong + " wrong");
            System.exit(1);
        }
        System.out.println("exact places: PASSED");
    }
}
