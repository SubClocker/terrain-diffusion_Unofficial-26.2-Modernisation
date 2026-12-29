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

    /** One cut from the reef's edge straight out to sea, measured as at Bikini: degrees of the straight line that fits best from below the terrace to 366 m, degrees of the steepest 91 m, how open it lies, how much the ring bends outwards there (0: as a circle), metres of terrace. */
    record Cut(double mean, double steepest, double open, double point, double terrace) {
    }

    /** @return cuts at even distances along the ring of an atoll whose volcano stands at {@code cx}, {@code cz} */
    static Cut[] cuts(Atoll a, double cx, double cz, int many) {
        double[][] q = a.ring();
        int n = q[0].length, w = n / 20;
        Cut[] all = new Cut[many];
        for (int k = 0; k < many; k++) {
            int i = k * n / many, b = (i + n - w) % n, f = (i + w) % n;
            double tx = q[0][(i + 1) % n] - q[0][(i + n - 1) % n], tz = q[1][(i + 1) % n] - q[1][(i + n - 1) % n], l = Math.hypot(tx, tz);
            double[] h = new double[2500];
            for (int j = 0; j < h.length; j++) h[j] = a.height(cx + q[0][i] + tz / l * j, cz + q[1][i] - tx / l * j);
            int terrace = 0;
            for (int j = 0; j < 600; j++) if (h[j] < -10 && h[j] > -17) terrace++;
            int from = 0;
            while (h[from] > -20) from++;
            int to = from;
            while (to < h.length - 1 && h[to] > -366) to++;
            double c = to - from + 1, sx = 0, sy = 0, xx = 0, xy = 0, most = 0;
            for (int j = from; j <= to; j++) {
                sx += j;
                sy += h[j];
                xx += (double) j * j;
                xy += j * h[j];
            }
            for (int j = from, e = from; j <= to; j++) {
                while (e < h.length - 1 && h[e] > h[j] - 91.4) e++;
                if (h[e] <= h[j] - 91.4 && e <= to) most = Math.max(most, Math.toDegrees(Math.atan((h[j] - h[e]) / (e - j))));
            }
            double x1 = q[0][i] - q[0][b], z1 = q[1][i] - q[1][b], x2 = q[0][f] - q[0][i], z2 = q[1][f] - q[1][i];
            all[k] = new Cut(Math.toDegrees(Math.atan((sx * sy - c * xy) / (c * xx - sx * sx))), most, q[2][i], Math.atan2(x1 * z2 - z1 * x2, x1 * x2 + z1 * z2) * 10 / Math.PI - 1, terrace);
        }
        return all;
    }

    /** The atoll the check planet has at column 126.51, row 203.74, with the numbers the planet gives it. */
    static Atoll ofThePlanet(long seed) {
        return new Atoll(new Atoll.Volcano(0, 0, 3407.3694136429226, 643.2760722966641, 8.514355871641746E-6, 21.51233315490723, -5817.142020136872, 5584.67076714163, 28399.347515587117), seed, 0.7853981852531433, 0.75, 2.1952950954437256);
    }

    static final long SEED = -3577689497077408856L;

    /** Limits set before the slope was made; Bikini has 37.5 degrees on average, 53 at most, 5.4 more in the lee than to windward and 49.2 on its steepest 91 m. */
    private static void slope() {
        Atoll one = ofThePlanet(SEED);
        Cut[] c = cuts(one, 0, 0, 24);
        double[] m = steepness(c);
        is(Math.abs(m[0] - 37.5) <= 3 && m[1] >= 6 && m[1] <= 11 && m[2] <= 60 && m[3] >= 3 && m[3] <= 8, "outer slope, 24 cuts: %.1f degrees on average, spread %.1f, %.1f at most, in the lee %.1f more than to windward; the steepest 91 m %.1f", m[0], m[1], m[2], m[3], mean(c, x -> true, Cut::steepest));
        double[] all = new double[4];
        int few = 0, wrong = 0, wide = 0;
        double most = 0, sum = 0;
        for (int k = 0; k < 20; k++) {
            Cut[] d = cuts(ofThePlanet(k + 1), 0, 0, 24);
            double[] v = steepness(d);
            for (int i = 0; i < 4; i++) all[i] += v[i] / 20;
            for (Cut x : d) {
                if (x.open > 0.75 && x.point < -0.2) {
                    few++;
                    sum += x.terrace;
                    if (x.terrace < 60) wrong++;
                }
                if (x.open < 0.3 || x.point > 0.5) {
                    most = Math.max(most, x.terrace);
                    if (x.terrace > 40) wide++;
                }
            }
        }
        is(Math.abs(all[0] - 37.5) <= 3 && all[1] >= 6 && all[1] <= 11 && all[2] <= 60 && all[3] >= 3 && all[3] <= 8, "the same on average of 20 other atolls: %.1f, %.1f, %.1f, %.1f", all[0], all[1], all[2], all[3]);
        is(few > 20 && wrong == 0 && sum / few > 100, "a terrace to windward in the bends inwards: %.0f m wide on average of %d cuts, %d without", sum / few, few, wrong);
        is(wide <= 2, "none in the lee and off the points: at most %.0f m between 10 and 17 m deep, %d cuts with more than 40", most, wide);
    }

    /** No place lies higher than the bound by which {@link Reefs} leaves out what cannot reach the ground, from the ring to the deepest floor. */
    private static void bound() {
        double over = -1e9;
        int many = 0;
        java.util.Random r = new java.util.Random(8);
        for (int k = 0; k < 20; k++) {
            Atoll t = ofThePlanet(k + 1);
            for (int i = 0; i < 20_000; i++) {
                double w = 2 * Math.PI * r.nextDouble(), out = 450 + 40_000 * Math.pow(r.nextDouble(), 2);
                Atoll.Place p = t.place((t.radius() + out) * Math.cos(w), (t.radius() + out) * Math.sin(w));
                if (p == null) continue;
                many++;
                over = Math.max(over, p.height() - t.most(out));
            }
        }
        is(over <= 0, "no place outside a ring lies higher than its bound says: the nearest %.0f m below it, %d places", -over, many);
    }

    /**
     * Seven rings with sharp bends, where the lines outwards draw together: 50 to 2,600 m outside the edge no more than a cliff here and there
     * (numbers set after 100 atolls had been looked at: 4.2 m at most, and 0.8 % of the first 600 m). And the ends of the terraces, on the grid they are kept on.
     */
    private static void bends() throws ReflectiveOperationException {
        double most = 0, share = 0, ends = 0;
        int where = 0;
        for (int seed : new int[]{1, 21, 39, 47, 49, 68, 86}) {
            Atoll t = new Atoll(volcano(0, 0), seed, Math.PI / 4, 0.75, 2.2);
            double[][] o = t.ring();
            int n = o[0].length, all = 0, steep = 0;
            Random r = new Random(1);
            for (int i = 0; i < n; i += 2) {
                double tx = o[0][(i + 1) % n] - o[0][(i + n - 1) % n], tz = o[1][(i + 1) % n] - o[1][(i + n - 1) % n], l = Math.hypot(tx, tz);
                for (double off = 50; off < 2200; off *= 1.12) {
                    double out = off * (1 + 0.2 * r.nextDouble()), x = o[0][i] + tz / l * out, z = o[1][i] - tx / l * out, h = t.height(x, z);
                    double one = Math.max(Math.abs(t.height(x + tx / l, z + tz / l) - h), Math.abs(t.height(x + tz / l, z - tx / l) - h));
                    if (one > most) {
                        most = one;
                        where = seed;
                    }
                    all++;
                    if (one > 1.73) steep++;
                }
            }
            share = Math.max(share, 100.0 * steep / all);
            var field = Atoll.class.getDeclaredField("slope");
            field.setAccessible(true);
            Object slope = field.get(t);
            field = AtollSlope.class.getDeclaredField("flat");
            field.setAccessible(true);
            float[] wide = (float[]) field.get(slope);
            field = AtollSlope.class.getDeclaredField("cell");
            field.setAccessible(true);
            double cell = field.getDouble(slope);
            int g = (int) Math.sqrt(wide.length);
            for (int k = 0; k < g * (g - 1); k++)
                if (k % g < g - 1) ends = Math.max(ends, Math.hypot(wide[k + 1] - wide[k], wide[k + g] - wide[k]) / cell);
        }
        is(most < 4.5 && share < 1, "seven atolls with sharp bends: at most %.1f m from one metre to the next down their sides (atoll %d), %.2f %% of a side steeper than 60 degrees", most, where, share);
        is(ends < 0.9, "a terrace ends along the reef by %.2f m a metre at most", ends);
    }

    /** The drowned volcano below the slope, on a flat floor without one: the means of six atolls (the paper's table 26), three degrees allowed, limit set before it was made. */
    private static void side() {
        double[] down = {0, 457, 914, 1372, 1829, 2286}, real = {32, 25, 20, 15, 14}, at = new double[down.length];
        int cuts = 0;
        double sum = 0, square = 0;
        for (int k = 0; k < 20; k++) {
            Atoll t = ofThePlanet(k + 1);
            double[][] q = t.ring();
            int n = q[0].length;
            for (int c = 0; c < 24; c++, cuts++) {
                int i = c * n / 24, m = 1;
                double tx = q[0][(i + 1) % n] - q[0][(i + n - 1) % n], tz = q[1][(i + 1) % n] - q[1][(i + n - 1) % n], l = Math.hypot(tx, tz);
                double from = 0;
                for (double o = 0; m < down.length; o += 10) while (m < down.length && t.place(q[0][i] + tz / l * o, q[1][i] - tx / l * o).height() < -down[m]) {
                    if (m == 1) from = o;
                    if (m == 3) {
                        double steep = (down[3] - down[1]) / (o - from);
                        sum += steep;
                        square += steep * steep;
                    }
                    at[m++] += o;
                }
            }
        }
        StringBuilder s = new StringBuilder();
        double worst = 0;
        for (int m = 1; m < down.length; m++) {
            double v = Math.toDegrees(Math.atan((down[m] - down[m - 1]) / ((at[m] - at[m - 1]) / cuts)));
            worst = Math.max(worst, Math.abs(v - real[m - 1]));
            s.append(String.format(Locale.ROOT, "%.1f ", v));
        }
        double middle = sum / cuts, spread = Math.sqrt(square / cuts - middle * middle) / middle;
        is(spread > 0.13 && spread < 0.27, "from 457 to 1,372 m the side differs by %.0f %% of its slope from cut to cut; Bikini's 23 redrawn profiles by 19", 100 * spread);
        is(worst <= 3, "the volcano's side down to 2,286 m, %d cuts: %sdegrees for each 457 m; six real atolls 32 25 20 15 14", cuts, s);
    }

    /** Coral on the flat, limits set before it was made: a belt 6 to 64 m wide with 40 to 75 %, the main flat behind it 0 to 10 %, heads over the flat of the lee, lines behind the grooves; at 30 m a block no broken belt. */
    private static void coral() {
        Atoll one = ofThePlanet(SEED);
        double[][] q = one.ring();
        int n = q[0].length, belts = 0, odd = 0, lines = 0, between = 0, bare = 0, over = 0, lee = 0, none = 0, thick = 0, flat = 0, outer = 0, beach = 0, few = 0, steps = 0, broken = 0;
        double least = 1e9, most = 0, wide = 0, much = 0, shares = 0, last = 0, some = 0, heads = 0;
        for (int k = 0; k < n; k++) {
            double tx = q[0][(k + 1) % n] - q[0][(k + n - 1) % n], tz = q[1][(k + 1) % n] - q[1][(k + n - 1) % n], l = Math.hypot(tx, tz), width = 0;
            boolean first = true;
            int was = 0;
            java.util.List<Double> to = new java.util.ArrayList<>();
            for (double in = 1; in < 1200; in++) {
                Atoll.Place p = one.place(q[0][k] - in * tz / l, q[1][k] + in * tx / l);
                if (Math.abs(p.in() - in) > 0.5) {   // (another part of the ring is nearer: the zones cannot be told by their share of this cut)
                    to.clear();
                    break;
                }
                if (p.part() == Atoll.Part.CREST) continue;
                if (p.part() != Atoll.Part.FLAT && p.part() != Atoll.Part.LEE) {
                    if (p.part() != Atoll.Part.ISLET && p.part() != Atoll.Part.BACK) to.clear();   // (a pass)
                    if (p.part() == Atoll.Part.ISLET && was > 15) {   // the last 15 m before a beach
                        Atoll.Place b = one.place(q[0][k] - (in - 8) * tz / l, q[1][k] + (in - 8) * tx / l);
                        beach++;
                        if (one.coral(b, 3.75) < 0.05) few++;
                    }
                    break;
                }
                double v = one.coral(p, 3.75);
                flat++;
                was++;
                much += v;
                boolean line = one.groove(p.along()) > 0.75;
                if (first && v >= 0.35) {
                    width++;
                    if (!line) shares += v;
                    if (v < 0.4 - 1e-9 || v > 0.75 + 1e-9) odd++;
                    continue;
                }
                if (first && !line) {
                    belts++;
                    wide += width;
                    least = Math.min(least, width);
                    most = Math.max(most, width);
                    last = width;
                }
                if (first && one.groove(p.along()) > 0.9 && last > 0) {
                    between++;
                    if (width > last + 20) lines++;   // (the belt next to it, 20 m along the ring)
                }
                if (first) first = false;
                if (line) continue;
                if (p.open() > 0.5) to.add(v);
                else if (p.open() < 0.2) {
                    lee++;
                    heads += v;
                    if (v < 0.05) none++;
                    if (v > 0.25) thick++;
                }
            }
            for (int i = 0; i < to.size() && to.size() > 0.95 * (was - width); i++)   // (not where a line behind a groove or the lee takes a part of the cut away)
                if (i < 0.27 * to.size()) {
                    outer++;
                    some += to.get(i);
                } else if (i > 0.33 * to.size()) {
                    bare++;
                    if (to.get(i) > 0.10 + 1e-9) over++;
                }
            // at 30 m a block: the blocks that hold the middle of the belt are all of it, all along the ring
            double[] m = {q[0][k], q[1][k]};
            double open = q[2][k], mid = Atoll.CREST * (1 + open) + 22.5;
            double bx = (Math.floor((m[0] - mid * tz / l) / 30) + 0.5) * 30, bz = (Math.floor((m[1] + mid * tx / l) / 30) + 0.5) * 30;
            Atoll.Place p = one.place(bx, bz);
            if (Math.abs(p.in() - mid) > 22 || p.part() != Atoll.Part.FLAT) continue;
            steps++;
            if (one.coral(p, 30) < 0.35) broken++;
        }
        is(belts > n / 2 && least >= 4.5 && most <= 65 && odd == 0, "%d cuts have the dense belt, %.0f to %.0f m wide, %.0f on average, with %.0f %% coral", belts, least, most, wide / belts, 100 * shares / Math.max(1, wide));
        is(lines > 0.8 * between && between > 100, "in line with a groove the coral goes on inwards: at %d of %d cuts", lines, between);
        is(outer > 1000 && some / outer > 0.07 && some / outer < 0.13, "to windward %.1f %% coral in the zone behind the belt", 100 * some / outer);
        is(bare > 1000 && over == 0, "on the main flat to windward %d of %d places with more than 10 %%", over, bare);
        is(lee > 1000 && heads / lee > 0.12 && heads / lee < 0.18 && none > 0.15 * lee && thick > 0.15 * lee, "in the lee %.1f %%, in groups: %.0f %% of the flat with less than 5 %% coral, %.0f %% with more than 25 %%", 100 * heads / lee, 100.0 * none / lee, 100.0 * thick / lee);
        is(beach > 50 && few == 0, "%d beaches, %d without the last strip of coral before them", beach, few);
        is(steps > n / 2 && broken == 0, "at 30 m a block the belt is broken at %d of %d places", broken, steps);
        System.out.printf(Locale.ROOT, "     living coral over the whole flat %.1f %%%n", 100 * much / flat);
    }

    /** The seven bits of a shore word mean different things in different zones: only these three may read them bare; a reef's are read by {@code reefDepth} and {@code reefCoral}. */
    private static void readers() {
        java.nio.file.Path src = java.nio.file.Path.of("src/main/java");
        if (!java.nio.file.Files.isDirectory(src)) return;
        java.util.List<String> who = new java.util.ArrayList<>();
        try (var all = java.nio.file.Files.walk(src)) {
            for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) all.filter(f -> f.toString().endsWith(".java"))::iterator) {
                String t = java.nio.file.Files.readString(p), name = p.getFileName().toString();
                if ((t.contains("distBlocks(") || t.contains("DIST_SHIFT")) && !name.matches("(CoastStep|Reefs|CoastDecorator|FloraFields).java")) who.add(name);
                if (name.equals("ReefGround.java") && t.contains("distBlocks")) who.add(name);
            }
        } catch (java.io.IOException e) {
            who.add(e.toString());
        }
        is(who.isEmpty(), "nobody new reads a shore word's distance bare: %s", who);
    }

    private static double[] steepness(Cut[] c) {
        double m = mean(c, x -> true, Cut::mean), sd = 0, most = 0;
        for (Cut x : c) {
            sd += (x.mean - m) * (x.mean - m) / (c.length - 1);
            most = Math.max(most, x.mean);
        }
        double[] open = java.util.Arrays.stream(c).mapToDouble(Cut::open).sorted().toArray();
        double half = (open[c.length / 2 - 1] + open[c.length / 2]) / 2;
        return new double[]{m, Math.sqrt(sd), most, mean(c, x -> x.open < half, Cut::mean) - mean(c, x -> x.open > half, Cut::mean)};
    }

    private static double mean(Cut[] all, java.util.function.Predicate<Cut> of, java.util.function.ToDoubleFunction<Cut> what) {
        return java.util.Arrays.stream(all).filter(of).mapToDouble(what).average().orElse(Double.NaN);
    }

    public static void main(String[] args) throws ReflectiveOperationException {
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
        double step = 0, sx = 0, sz = 0, cliff = 0;
        Atoll[] three = {a, new Atoll(volcano(0, 0), 1669759442707265981L * 31 + 126 * 1000003L + 203, wave, 0.75, 2.2), other};
        for (int l = 0; l < 120; l++) {
            Atoll one = three[l % 3];
            double t = Math.PI * 2 * r.nextDouble(), x0 = 4000 * (r.nextDouble() - 0.5), z0 = 9000 * (r.nextDouble() - 0.5), last = one.height(x0, z0);
            for (int i = 1; i < 14_000; i++) {
                double x = x0 + i * Math.cos(t), z = z0 + i * Math.sin(t), h = one.height(x, z);
                if (Math.abs(h - last) > 2.2) {   // slides have left cliffs just below the edge, and nowhere else
                    double in = one.place(x, z).in();
                    if (in < 0 && in > -200) {
                        cliff = Math.max(cliff, Math.abs(h - last));
                        last = h;
                        continue;
                    }
                }
                if (Math.abs(h - last) > step) {
                    step = Math.abs(h - last);
                    sx = x;
                    sz = z;
                }
                last = h;
            }
        }
        for (Atoll one : three)   // and along the outer side over the place where the ring begins and ends
            for (double off = 2; off < 400; off += 4) {
                double[][] o = one.ring();
                double tx = o[0][1] - o[0][o[0].length - 1], tz = o[1][1] - o[1][o[0].length - 1], l = Math.hypot(tx, tz), x = o[0][0] + tz / l * off, z = o[1][0] - tx / l * off, last = one.height(x - 40 * tx / l, z - 40 * tz / l);
                for (int i = -39; i <= 40; i++) {
                    double h = one.height(x + i * tx / l, z + i * tz / l);
                    if (Math.abs(h - last) > step) {
                        step = Math.abs(h - last);
                        sx = x;
                        sz = z;
                    }
                    last = h;
                }
            }
        is(step < 2.2, "no wall: at most %.1f m from one metre to the next (at %.0f, %.0f)", step, sx, sz);
        for (Atoll one : three)   // straight down through the middle of every scar
            for (double[] scar : one.scars()) {
                double[][] o = one.ring();
                int i = (int) (scar[0] / one.length() * o[0].length) % o[0].length, j = (i + 1) % o[0].length;
                double l = Math.hypot(o[0][j] - o[0][i], o[1][j] - o[1][i]), last = one.height(o[0][i], o[1][i]);
                for (int k = 1; k < 200; k++) {
                    double h = one.height(o[0][i] + k * (o[1][j] - o[1][i]) / l, o[1][i] - k * (o[0][j] - o[0][i]) / l);
                    cliff = Math.max(cliff, last - h);
                    last = h;
                }
            }
        is(cliff > 1.7 && cliff < 4, "slides have left cliffs below the edge: at most %.1f m from one metre to the next", cliff);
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
        side();
        bound();
        bends();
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
        slope();
        coral();
        int words = 0, mixed = 0;
        for (int z = 0; z < 32; z++)
            for (int far = 0; far < 128; far++) {
                int word = z | 2 << 5 | far << CoastStep.DIST_SHIFT;
                boolean flat = z == CoastStep.REEF_FLAT || z == CoastStep.REEF_LEE, reef = z >= CoastStep.REEF_FRONT && z <= CoastStep.REEF_LEE;
                words++;
                if (CoastStep.reefCoral(word) != (flat ? far : -1) || CoastStep.reefDepth(word) != (reef && !flat ? far : -1)) mixed++;
            }
        is(mixed == 0, "a reef's word holds coral on the flat and depth elsewhere, never one for the other: %d of %d words", mixed, words);
        readers();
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
