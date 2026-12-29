package com.github.xandergos.terraindiffusionmc.village;

import java.util.PriorityQueue;
import java.util.Random;

/**
 * Self-checking test (run its main): what the planner uses in place of slower things of Java's gives the very same
 * answers. {@link Distance} says what {@link Math#hypot} says, also where the last digit decides, and {@link Nearest}
 * hands out cells in the order of a {@link PriorityQueue}, also those that cost the same.
 */
public class ShortcutsCheck {
    public static void main(String[] args) {
        int bad = distances() + queues();
        System.out.println(bad == 0 ? "all passed" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static int distances() {
        Random r = new Random(7);
        int bad = 0, close = 0;
        for (int k = 0; k < 6_000_000; k++) {
            double size = Math.pow(10, r.nextInt(9) - 3), x = (r.nextDouble() - 0.5) * size, z = r.nextInt(20) == 0 ? 0 : (r.nextDouble() - 0.5) * size;
            if (r.nextInt(4) == 0) {   // whole and half blocks, as most of them are
                x = Math.rint(2 * x) / 2;
                z = Math.rint(2 * z) / 2;
            }
            double h = Math.hypot(x, z), to = h;
            switch (r.nextInt(5)) {
                case 0 -> to = r.nextDouble() * size;
                case 1 -> to = 1e9;
                case 2 -> to = h * (1 + (r.nextDouble() - 0.5) * 1e-11);
                default -> {
                    for (int n = r.nextInt(5) - 2; n != 0; n -= Integer.signum(n)) to = n > 0 ? Math.nextUp(to) : Math.nextDown(to);
                    close++;
                }
            }
            if (to > 0 && Distance.within(x, z, to) != h < to) bad++;
            if (to >= 0 && Double.doubleToRawLongBits(Distance.least(to, x, z)) != Double.doubleToRawLongBits(Math.min(to, h))) bad++;
        }
        System.out.println(bad + " of 6,000,000 distances wrong, " + close + " of them within two last digits");
        return bad;
    }

    private static int queues() {
        Random r = new Random(8);
        int bad = 0, out = 0;
        Nearest a = new Nearest();
        for (int round = 0; round < 3000; round++) {
            PriorityQueue<long[]> b = new PriorityQueue<>((p, q) -> Long.compare(p[0], q[0]));
            int kinds = 1 + r.nextInt(round % 3 == 0 ? 3 : 200), next = 0;
            for (int k = 0; k < 600; k++) {
                if (b.isEmpty() || r.nextInt(100) < 55) {
                    long c = r.nextInt(kinds) - 5;
                    a.add(c, next);
                    b.add(new long[]{c, next++});
                } else {
                    long[] want = b.poll();
                    int got = a.poll();
                    out++;
                    if (got != want[1] || a.at != want[0]) bad++;
                }
                if (a.isEmpty() != b.isEmpty()) bad++;
            }
            a.clear();
            if (!a.isEmpty()) bad++;
        }
        System.out.println(bad + " of " + out + " cells out of turn");
        return bad;
    }
}
