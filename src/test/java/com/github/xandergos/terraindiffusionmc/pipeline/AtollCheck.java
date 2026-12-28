package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Locale;
import java.util.Random;

/**
 * Checks one {@link Atoll}: the same ground every time and wherever it lies, no wall where none belongs, the size the volcano gives, reef no
 * lower than the volcano, the sea's own floor far away, and a section that has forgotten how it started. No game needed.
 */
public final class AtollCheck {
    private static int bad;

    private AtollCheck() {
    }

    static Atoll.Volcano volcano(double x, double z) {
        return new Atoll.Volcano(x, z, 3407, 642, 0.009e-3, 21.5, -5816, 5585, 28400);
    }

    private static void is(boolean ok, String what, Object... v) {
        if (!ok) bad++;
        System.out.println((ok ? "ok   " : "BAD  ") + String.format(Locale.ROOT, what, v));
    }

    public static void main(String[] args) throws IllegalAccessException {
        double wave = Math.PI / 4;
        Atoll a = new Atoll(volcano(0, 0), 5, wave, 0.75, 2.2), b = new Atoll(volcano(0, 0), 5, wave, 0.75, 2.2), other = new Atoll(volcano(0, 0), 6, wave, 0.75, 2.2);
        double farX = 7.5e7, farZ = -7.5e7;
        Atoll away = new Atoll(volcano(farX, farZ), 5, wave, 0.75, 2.2);
        Random r = new Random(1);
        int differs = 0, moved = 0;
        double below = 0, most = -1e9;
        for (int i = 0; i < 20_000; i++) {
            double x = 18_000 * (r.nextDouble() - 0.5), z = 18_000 * (r.nextDouble() - 0.5), h = a.height(x, z);
            if (h != b.height(x, z) || Double.isNaN(h)) bad++;
            if (h != other.height(x, z)) differs++;
            if (Math.abs(h - away.height(x + farX, z + farZ)) > 0.01) moved++;
            below = Math.max(below, volcano(0, 0).at(Math.hypot(x, z)) - h);
            most = Math.max(most, h);
        }
        is(bad == 0, "the same ground from two of the same");
        is(differs > 5000, "another seed, another atoll: %d of 20,000 places differ", differs);
        is(moved == 0, "the same 20 million blocks away: %d places more than a centimetre off", moved);
        is(below <= 1e-9 && most > 1 && most < 4, "never lower than the volcano; the highest islet %.1f m", most);
        double[][] q = a.ring();
        double area = 0, gap = 0;
        int n = q[0].length;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += (q[0][i] * q[1][j] - q[0][j] * q[1][i]) / 2;
            gap = Math.max(gap, Math.hypot(q[0][i] - q[0][j], q[1][i] - q[1][j]));
        }
        is(Math.abs(area / (Math.PI * 3407 * 3407) - 1) < 0.01, "the ring holds the area the rule gives: %.3f of it", area / (Math.PI * 3407 * 3407));
        is(gap < 25, "the ring is closed: at most %.0f m from one of its points to the next", gap);
        double step = 0, sx = 0, sz = 0;
        Atoll[] three = {a, new Atoll(volcano(0, 0), 1669759442707265981L * 31 + 126 * 1000003L + 203, wave, 0.75, 2.2), other};
        for (int l = 0; l < 120; l++) {
            Atoll one = three[l % 3];
            double t = Math.PI * 2 * r.nextDouble(), x0 = 4000 * (r.nextDouble() - 0.5), z0 = 9000 * (r.nextDouble() - 0.5), last = one.height(x0, z0);
            for (int i = 1; i < 14_000; i++) {
                double x = x0 + i * Math.cos(t), z = z0 + i * Math.sin(t), h = one.height(x, z);
                if (Math.abs(h - last) > step) {
                    step = Math.abs(h - last);
                    sx = x;
                    sz = z;
                }
                last = h;
            }
        }
        is(step < 2.2, "no wall: at most %.1f m from one metre to the next (at %.0f, %.0f)", step, sx, sz);
        int cut = 0, land = 0;
        for (Atoll one : three) {
            double[][] o = one.ring();
            for (int i = 0; i < 150_000; i++) {
                int k = r.nextInt(o[0].length - 1);
                double in = 700 * r.nextDouble(), l = Math.hypot(o[0][k + 1] - o[0][k], o[1][k + 1] - o[1][k]);
                double x = o[0][k] - in * (o[1][k + 1] - o[1][k]) / l, z = o[1][k] + in * (o[0][k + 1] - o[0][k]) / l, h = one.height(x, z);
                if (h < 1.5) continue;
                land++;
                if (Math.min(Math.min(one.height(x + 4, z), one.height(x - 4, z)), Math.min(one.height(x, z + 4), one.height(x, z - 4))) < h - 1.5) {
                    cut++;
                    if (cut == 1) System.out.printf(Locale.ROOT, "     first at %.0f, %.0f%n", x, z);
                }
            }
        }
        is(cut == 0, "islets end in a beach: %d of %d places on them stand beside a wall", cut, land);
        double out = 0;
        for (int i = 0; i < 360; i++) {
            double x = 15_000 * Math.cos(Math.toRadians(i)), z = 15_000 * Math.sin(Math.toRadians(i));
            out = Math.max(out, a.height(x, z) - volcano(0, 0).at(15_000));
        }
        is(out < 1e-6, "15 km out the sea floor is the volcano's own: %.3f m over it", out);
        int heads = 0, high = 0, off = 0;
        for (Atoll one : three)
            for (double[] h : one.heads()) {
                heads++;
                if (h[2] > -1) high++;
                if (Math.abs(one.height(h[0], h[1]) - h[2]) > 1e-9) off++;
            }
        is(heads > 10 && high == 0 && off == 0, "%d heads in the lagoons: %d less than a metre under the water, %d not where they are said to be", heads, high, off);
        AtollSection s = a.section(true), older = new AtollSection(24_830, 1.4, 26, 0.0085e-3, 0.18, 600, -4_800_000, 1), usual = new AtollSection(24_830, 1.4, 26, 0.0085e-3, 0.18, 600, AtollSection.START, 1);
        is(Math.abs(older.deepest() - usual.deepest()) < 3 && Math.abs(older.rim() - usual.rim()) <= 50, "the start is forgotten: lagoon %.1f and %.1f m, rim %.0f and %.0f m", usual.deepest(), older.deepest(), usual.rim(), older.rim());
        for (AtollSection e : new AtollSection[]{s, new AtollSection(6020, 1.05, 26, 0.0085e-3, 0.18, 600, AtollSection.START, 1), new AtollSection(14700, 1.05, 27, 0.002e-3, 0.18, 600, AtollSection.START, 1)})
            is(e.at(-60) < -30 && e.at(60) > -3, "the reef's edge lies on the ring: %.0f m deep 60 m outside, %.1f m 60 m inside", -e.at(-60), -e.at(60));
        int lee = 0, astray = 0;
        for (Atoll one : three) {
            double[][] o = one.ring();
            for (int k = 0; k < o[0].length - 1; k++) {
                double l = Math.hypot(o[0][k + 1] - o[0][k], o[1][k + 1] - o[1][k]), land1 = -1e9;
                for (double in = 0; in < 700; in += 4) {
                    Atoll.Place p = one.place(o[0][k] - in * (o[1][k + 1] - o[1][k]) / l, o[1][k] + in * (o[0][k + 1] - o[0][k]) / l);
                    if (p != null && p.part() == Atoll.Part.ISLET) land1 = in;
                    if (p == null || p.part() != Atoll.Part.LEE) continue;
                    lee++;
                    if (in - land1 > 50) astray++;
                }
            }
        }
        is(lee > 100 && astray < 0.02 * lee, "the quiet strip lies behind islets, seen from the sea: %d of %d places do not", astray, lee);
        java.util.Map<Integer, String> zones = new java.util.TreeMap<>();
        String twice = "";
        for (java.lang.reflect.Field f : CoastStep.class.getFields())
            if (f.getType() == int.class && !f.getName().matches("(CL|BIT|DIST)_.*") && (f.getInt(null) > 31 || zones.put(f.getInt(null), f.getName()) != null)) twice += " " + f.getName();
        is(twice.isEmpty() && zones.size() > 20, "%d shore zones, each with a number of its own up to 31%s", zones.size(), twice.isEmpty() ? "" : "; not so:" + twice);
        long t0 = System.nanoTime();
        double sum = 0;
        for (int i = 0; i < 200_000; i++) sum += a.height(i % 9000 - 4500, i / 25 - 4000);
        System.out.printf(Locale.ROOT, "     %.1f microseconds a place (%.0f)%n", (System.nanoTime() - t0) / 2e8, sum / 2e5);
        System.out.println(bad == 0 ? "all right" : bad + " wrong");
        System.exit(bad == 0 ? 0 : 1);
    }
}
