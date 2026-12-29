package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockFault;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;

import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Whether hillsides are told rightly where a rock with a history has no beds ({@link WallColumn}): on made-up rock, beds and granite in
 * turn. No model, no world. A column that stands 40 m too high is planted and has to be found.
 */
public final class WallColumnCheck {
    /** Two beds of sandstone and shale, then granite, and so on, 60 to 200 m each pair or granite. */
    private static final class Pile implements RockField {
        final double[] top = new double[60];

        Pile(long seed) {
            Random r = new Random(seed);
            double y = -2000;
            for (int i = 0; i < top.length; i++) top[i] = y += (i % 3 == 2 ? 60 : 30) + (i % 3 == 2 ? 140 : 70) * r.nextDouble();
        }

        RockKind kind(double y) {
            int i = 0;
            while (i < top.length - 1 && y > top[i]) i++;
            return i % 3 == 2 ? RockKind.GRANITE : i % 3 == 1 ? RockKind.SANDSTONE : RockKind.SHALE;
        }

        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            int i = 0;
            while (i < top.length - 1 && y > top[i]) i++;
            out.kind = kind(y);
            out.layer = i;
            out.hard = out.kind.mass.hard;
            out.layered = i % 3 != 2;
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
        bad += say("more than 15 m from a change the answer is the rock's own", right(0) == 100);
        bad += say("no jump: a metre changes the answer by a tenth at most", smooth());
        bad += say("two columns made for other heights say the same", same());
        bad += say("lava counts as rock without beds, sandstone and slate do not",
                RockFaces.bedless(RockKind.BASALT) && RockFaces.bedless(RockKind.GRANITE) && !RockFaces.bedless(RockKind.SANDSTONE) && !RockFaces.bedless(RockKind.SLATE));
        bad += say("planted: a column 40 m too high is found", right(40) < 95);
        System.out.println(bad == 0 ? "WallColumnCheck: all right" : "WallColumnCheck: " + bad + " wrong");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static int say(String what, boolean good) {
        System.out.println((good ? "ok    " : "WRONG ") + what);
        return good ? 0 : 1;
    }

    /** Percent of the heights, 15 m and more from a change between beds and none, at which the answer is that of the rock. */
    private static double right(double off) {
        int n = 0, good = 0;
        for (int w = 0; w < 40; w++) {
            Pile p = new Pile(w);
            WallColumn c = WallColumn.of(p, 0, 0, 0, 600);
            for (double y = 0; y < 600; y += 1.7) {
                boolean bare = RockFaces.bedless(p.kind(y));
                if (RockFaces.bedless(p.kind(y - 15)) != bare || RockFaces.bedless(p.kind(y + 15)) != bare) continue;
                n++;
                if (c.bedless((float) (y + off)) > 0.95f == bare && c.bedless((float) (y + off)) < 0.05f == !bare) good++;
            }
        }
        System.out.printf(Locale.ROOT, "      %.2f %% of %d heights%n", 100.0 * good / n, n);
        return 100.0 * good / n;
    }

    private static boolean smooth() {
        float most = 0;
        for (int w = 0; w < 40; w++) {
            WallColumn c = WallColumn.of(new Pile(w), 0, 0, 0, 600);
            for (float y = -80; y < 700; y += 1) most = Math.max(most, Math.abs(c.bedless(y + 1) - c.bedless(y)));
        }
        System.out.printf(Locale.ROOT, "      at most %.3f%n", most);
        return most > 0 && most <= 0.1f;
    }

    private static boolean same() {
        float most = 0;
        for (int w = 0; w < 40; w++) {
            Pile p = new Pile(w);
            WallColumn c = WallColumn.of(p, 0, 0, 0, 300), e = WallColumn.of(p, 0, 0, 90, 480);
            for (float y = 90; y <= 300; y += 1) most = Math.max(most, Math.abs(c.bedless(y) - e.bedless(y)));
        }
        System.out.printf(Locale.ROOT, "      they differ by %.3f at most%n", most);
        return most < 0.03f;
    }
}
