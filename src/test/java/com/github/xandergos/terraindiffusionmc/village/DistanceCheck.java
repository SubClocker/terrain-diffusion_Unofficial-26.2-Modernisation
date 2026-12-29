package com.github.xandergos.terraindiffusionmc.village;

import java.util.Random;

/** Self-checking test (run its main): {@link Distance} says what {@link Math#hypot} says, also where the last digit decides. */
public class DistanceCheck {
    public static void main(String[] args) {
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
        System.out.println((bad == 0 ? "all passed" : bad + " FAILED") + ", 6,000,000 distances, " + close + " of them within two last digits");
        System.exit(bad == 0 ? 0 : 1);
    }
}
