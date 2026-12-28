package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockFault;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Whether cliffs stand in the hard beds of a rock with a history ({@link WallColumn}): on made-up beds of sandstone and shale, 15 to
 * 90 m thick, that dip gently. No model, no world. A column that stands 20 m too high is planted and has to be found.
 */
public final class WallColumnCheck {
    /** Sandstone and shale in turn, rising towards the east. */
    private static final class Beds implements RockField {
        final double[] top = new double[200];
        final double rise;

        Beds(long seed, double rise) {
            this.rise = rise;
            Random r = new Random(seed);
            double y = -2000;
            for (int i = 0; i < top.length; i++) top[i] = y += 15 + 75 * r.nextDouble();
        }

        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            double h = y - rise * x;
            int i = Arrays.binarySearch(top, h);
            if (i < 0) i = -i - 1;
            double foot = i == 0 ? top[0] - 20 : top[i - 1], cos = 1 / Math.sqrt(1 + rise * rise);
            out.kind = (i & 1) == 0 ? RockKind.SANDSTONE : RockKind.SHALE;
            out.layer = i;
            out.hard = out.kind.mass.hard;
            out.above = (float) ((h - foot) * cos);
            out.thick = (float) ((top[i] - foot) * cos);
            out.layered = true;
            out.nx = (float) (-rise * cos);
            out.ny = (float) cos;
            out.nz = 0;
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return List.of();
        }
    }

    public static void main(String[] a) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        int bad = 0;
        bad += say("walls on an even slope stand in the strong beds", walls(0) >= 75);
        bad += say("columns 60 m apart, made for other heights, move a bed alike", alike(0));
        bad += say("no ground is moved over ground that was higher", ordered());
        bad += say("planted: a column 20 m too high is found by its walls", walls(20) < 75);
        bad += say("planted: and by the column beside it", !alike(20));
        System.out.println(bad == 0 ? "WallColumnCheck: all right" : "WallColumnCheck: " + bad + " wrong");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static int say(String what, boolean good) {
        System.out.println((good ? "ok    " : "WRONG ") + what);
        return good ? 0 : 1;
    }

    /** Percent of the height of walls (steeper than 1.6, on a slope of 1.2) that lies in strong beds; half the rock is strong. */
    private static double walls(double off) {
        double wall = 0, strong = 0;
        Rock r = new Rock();
        for (int w = 0; w < 40; w++) {
            Beds b = new Beds(w, 0.03);
            WallColumn c = WallColumn.of(b, 0, 0, 0, 300);
            for (float y = 0; y < 300; y += 2) {
                double lo = y + c.move((float) (y + off), 1.2f, 0f), hi = y + 2 + c.move((float) (y + 2 + off), 1.2f, 0f);
                if ((hi - lo) / 2 * 1.2 < 1.6) continue;
                b.at(0, 0.5 * (lo + hi), 0, RockField.KIND, r);
                wall += hi - lo;
                if (r.kind == RockKind.SANDSTONE) strong += hi - lo;
            }
        }
        System.out.printf(Locale.ROOT, "      %.1f %% of the walls in sandstone%n", 100 * strong / wall);
        return 100 * strong / wall;
    }

    private static boolean alike(double off) {
        double[] d = new double[40 * 21];
        int n = 0;
        for (int w = 0; w < 40; w++) {
            Beds b = new Beds(w, 0.05);
            WallColumn c = WallColumn.of(b, 0, 0, 0, 300), e = WallColumn.of(b, 60, 0, 40, 380);
            for (float y = 50; y <= 250; y += 10) d[n++] = Math.abs(c.move(y, 1.2f, 0.5f) - e.move((float) (y + c.rise(y, 60, 0) + off), 1.2f, 0.5f));
        }
        Arrays.sort(d, 0, n);
        System.out.printf(Locale.ROOT, "      they differ by %.2f m in the middle, nine in ten by less than %.2f m%n", d[n / 2], d[n * 9 / 10]);
        return d[n * 9 / 10] < 3;
    }

    private static boolean ordered() {
        for (int w = 0; w < 40; w++) {
            WallColumn c = WallColumn.of(new Beds(w, 0.03), 0, 0, 0, 300);
            for (int t = 0; t < 2; t++) {
                for (float y = 0; y < 300; y += 1) if (!(y + 1 + c.move(y + 1, 1.4f, t) >= y + c.move(y, 1.4f, t) - 0.03f)) return false;
            }
        }
        return true;
    }
}
