package com.github.xandergos.terraindiffusionmc.body.core;

import java.util.Locale;

/**
 * Checks the wind on a moving body and the delay of the shown felt temperature (under a second).
 * <ul>
 *   <li>{@link FeltIndex#meanWind} against the mean counted over the spread of the gusts (along the wind, 0.8 of it
 *       across, 0.5 up and down): no more than 5 % apart, for movement along and across the wind;</li>
 *   <li>going with the wind at its own speed leaves the gusts: the felt temperature may not climb towards that of a
 *       room without any air movement;</li>
 *   <li>{@link FeltIndex#shown}: jumps to the first value, makes most of the way within half a minute, does not depend
 *       on how many steps that time is cut into.</li>
 * </ul>
 */
public final class FeltWindCheck {
    private FeltWindCheck() {
    }

    private static int failed;

    private static void say(boolean ok, String format, Object... args) {
        if (!ok) failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + String.format(Locale.ROOT, format, args));
    }

    /** The mean of |r + gusts|, counted: r along (x) and across (z) the wind, gusts spread like a bell curve. */
    private static double counted(double x, double z, double spread) {
        final int n = 40;
        double sum = 0, weight = 0;
        for (int i = 0; i <= n; i++) {
            for (int j = 0; j <= n; j++) {
                for (int k = 0; k <= n; k++) {
                    double a = -4 + 8.0 * i / n, b = -4 + 8.0 * j / n, c = -4 + 8.0 * k / n;
                    double w = Math.exp(-(a * a + b * b + c * c) / 2);
                    double u = x + a * spread, v = z + b * 0.8 * spread, up = c * 0.5 * spread;
                    sum += w * Math.sqrt(u * u + v * v + up * up);
                    weight += w;
                }
            }
        }
        return sum / weight;
    }

    /** Felt temperature in 14.4 degC and full sun at {@code v} m/s of wind on the body. */
    private static double felt(double v) {
        Radiant.Scene s = new Radiant.Scene();
        s.ta = 14.4;
        s.sunAltDeg = 46;
        s.beam = 800;
        s.diffuse = 90;
        s.cloud = 0.2;
        BodyInputs in = new BodyInputs();
        in.ta = s.ta;
        in.tmrt = Radiant.tmrt(s);
        in.rh = 0.7;
        in.v = Math.max(0.1, v);
        return FeltIndex.felt(in, 0);
    }

    public static void main(String[] args) {
        double worst = 0;
        for (double r = 0; r <= 12; r += 1) {
            for (double spread = 0.3; spread <= 2.4; spread += 0.7) {
                for (int side = 0; side < 2; side++) {
                    double c = side == 0 ? counted(r, 0, spread) : counted(0, r, spread);
                    worst = Math.max(worst, Math.abs(FeltIndex.meanWind(r, spread) / c - 1));
                }
            }
        }
        say(worst <= 0.05, "the short form is at most %.1f %% off the counted mean (limit 5)", worst * 100);
        double wind = 5.6, spread = 0.17 * wind;
        double stand = felt(FeltIndex.meanWind(wind, spread)), with = felt(FeltIndex.meanWind(0, spread)),
                none = felt(0), against = felt(FeltIndex.meanWind(2 * wind, spread));
        say(with < none - 5 && with > stand, "running with the wind at its own speed feels %.1f, standing in it %.1f, "
                + "no wind at all %.1f", with, stand, none);
        say(Math.abs(against - felt(2 * wind)) < 0.3, "running against it feels %.1f, without gusts %.1f", against,
                felt(2 * wind));
        say(FeltIndex.shown(Double.NaN, 12, 1) == 12, "the first value is shown at once");
        double fine = 10, coarse = FeltIndex.shown(FeltIndex.shown(10, 20, 15), 20, 15);
        for (int i = 0; i < 30; i++) fine = FeltIndex.shown(fine, 20, 1);
        say(fine > 16 && fine < 17 && Math.abs(fine - coarse) < 1e-9, "after half a minute 10 shows as %.2f on the way "
                + "to 20, in two steps %.2f", fine, coarse);
        double turn = FeltIndex.shown(10, 20, 1);
        say(turn < 10.5, "one second after a turn it shows %.2f", turn);
        System.out.println(failed == 0 ? "ALL PASS" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
