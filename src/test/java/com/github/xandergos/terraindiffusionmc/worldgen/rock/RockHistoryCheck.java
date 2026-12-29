package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.PlanetRockCheck;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Whether the {@link RockHistory} keeps what it promises; no game, no model, a made-up country from sea floor to mountains. The
 * limits were written down before the engine was. For each check something wrong is planted that it has to find.
 *
 * <pre>java ... RockHistoryCheck [seed [words]]            seed planet:n = the planet of seed n, with its plates</pre>
 */
public final class RockHistoryCheck {
    private static final double FAR = 19_000_000;
    private static int bad;
    /** Only the checks with these words in their line, for a quick look. */
    private static String only;

    public static void main(String[] a) throws Exception {
        boolean planet = a.length > 0 && a[0].startsWith("planet:");
        long seed = a.length > 0 ? Long.parseLong(a[0].substring(planet ? 7 : 0)) : 4711;
        only = a.length > 1 ? a[1] : "";
        RockHistory h = planet ? PlanetRockCheck.rock(seed) : world(seed);
        if (planet) land(h);
        what(h);
        say("a section is its points, bit for bit", () -> sections(h, h, 90) == 0);
        say("a section said to be one rock is one", () -> whole(h, false) == 0);
        say("the place in a bed that a section gives is that of its points, to 2 m but for one in a thousand", () -> placed(h, 0));
        say("a world that comes round again is the same after a round", () -> round(39_813_120));
        say("four threads in four orders, one emptying the caches", () -> order(h));
        say("faults: there and back", () -> faults(h, 1, 0));
        say("folds: there and back", () -> back(h, false));
        say("folds: the nearest place on the leading bed is the nearest", () -> nearest(h, 0));
        say("folds keep the thickness of a bed", () -> thickness(h, false));
        say("folds keep the volume of a bed", () -> volume(h, false));
        say("across a fault a bed stands apart by the slip", () -> apart(h, 1));
        say("the same rock lies on both sides of a young fault, once it is moved back", () -> sides(h, 1));
        say("nothing older than a bed has moved it, all that is younger has", () -> surfaces(h, false));
        say("joints are where they are said to be, with their number", () -> joints(h));
        say("beds along a line are those of its points", () -> beds(h));
        say("no steps where countries and cells of the lattices meet", () -> seams(h, 0));
        RockHistory bare = new RockHistory(new Without(h.source));
        say("at young volcanoes nine parts in ten of the ground are lava or ash", () -> lava(h));
        say("their rock gets less with the distance, ring by ring", () -> rings(h));
        say("it thins out gently, its base rises by 8 degrees at most in the middle of all places and by 12 in 95 of 100", () -> rim(h, h));
        say("in high mountains a kilometre of lava takes 6 km and more to run out, in the steepest tenth 3 (a guard, not a proof)", () -> runsOut(false));
        say("under it, and beside it, the old rock lies as if there were no volcano", () -> beneath(h, bare));
        say("a section at a volcano is its points, and one said to be one rock is one", () -> volcanoSections(h, 0));

        say("nothing is overlooked: looking 100 km further finds no event that changes anything", () -> overlooked(h, 0));

        say("the rock of a closed world goes out of memory while the threads that asked it live on", () -> gone(false));

        System.out.println("planted:");
        say("a thread that keeps the rock is found", () -> !gone(true));
        say("a section a centimetre off is found", () -> sections(h, new Moved(h, 0.01), 90) > 0);
        say("a section said to be one rock that has a block of another is found", () -> whole(h, true) > 0);
        say("a place in a bed 3 m off is found", () -> !placed(h, 3));
        say("a round that is a kilometre too long is found", () -> !round(39_814_144));
        say("an answer that depends on the last question is found", () -> !order(new Remembers(h)));
        say("a fault whose way back is a thousandth too short is found", () -> !faults(h, 0.999, 0));
        say("a fault that swells the rock by three parts in a million is found", () -> !faults(h, 1, 3e-6));
        say("a way back through folds one part in ten thousand off is found", () -> !back(h, true));
        say("a place 20 m too far off is found", () -> !nearest(h, 20));
        say("folds that only shift the ground up and down are found by thickness", () -> !thickness(h, true));
        say("and by volume", () -> !volume(h, true));
        say("a slip two parts in a hundred off is found", () -> !apart(h, 1.02));
        say("a slip a tenth off is found by the rock on both sides", () -> !sides(h, 1.1));
        say("a fault that cuts younger beds too is found", () -> !surfaces(h, true));
        say("joints a twentieth further off than they are are found", () -> !joints(new Further(h)));
        say("a step of half a metre at the borders is found", () -> !seams(h, 0.5));
        say("looking 45 km less far is found", () -> !overlooked(h, -45_000));
        say("volcanoes of sandstone are found", () -> !lava(bare));
        say("a volcano's rock that is the same at all distances is found", () -> !rings(bare));
        say("lava that ends with a wall is found", () -> !rim(h, new Walled(h, bare)));
        say("in high mountains too", () -> !runsOut(true));
        say("an old rock a centimetre off is found under them", () -> !beneath(h, new Sunk(bare, 0.01)));
        say("a section at a volcano a centimetre off is found", () -> !volcanoSections(h, 0.01));
        if (only.isEmpty()) cost(h);
        System.out.println(bad == 0 ? "RockHistoryCheck: all right" : "RockHistoryCheck: " + bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** What a thread would keep if its desk stayed with it. */
    private static final ThreadLocal<RockHistory> KEEPS = new ThreadLocal<>();

    /** Whether the rock of worlds nobody has open any more is let go, although a thread that asked it goes on. */
    private static boolean gone(boolean kept) throws Exception {
        var one = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var last = one.submit(() -> {
                RockHistory h = world(77);
                h.at(1000, 10, 1000, RockField.KIND, new Rock());
                h.section(0, 0, 0, 3.75, RockField.BLOCKS, new RockSection());
                if (kept) KEEPS.set(h);
                return new java.lang.ref.WeakReference<>(h);
            }).get();
            for (int i = 0; i < 20 && last.get() != null; i++) {
                System.gc();
                Thread.sleep(50);
            }
            return last.get() == null;
        } finally {
            one.shutdown();
        }
    }

    /** A source without its volcanoes. */
    private record Without(RockSource of) implements RockSource {
        @Override public long seed() { return of.seed(); }
        @Override public double period() { return of.period(); }
        @Override public double height(double x, double z) { return of.height(x, z); }
        @Override public double pressed(double x, double z) { return of.pressed(x, z); }
        @Override public double pressedOnce(double x, double z) { return of.pressedOnce(x, z); }
        @Override public double stretched(double x, double z) { return of.stretched(x, z); }
        @Override public double molten(double x, double z) { return of.molten(x, z); }
        @Override public double strike(double x, double z) { return of.strike(x, z); }
        @Override public double strikeOnce(double x, double z) { return of.strikeOnce(x, z); }
        @Override public double strikeTorn(double x, double z) { return of.strikeTorn(x, z); }
        @Override public boolean sided() { return of.sided(); }
        @Override public double pressedSince(double x, double z) { return of.pressedSince(x, z); }
        @Override public double pressedAgo(double x, double z) { return of.pressedAgo(x, z); }
        @Override public double stretchedAgo(double x, double z) { return of.stretchedAgo(x, z); }
        @Override public double quiet(double x, double z) { return of.quiet(x, z); }
        @Override public double lava(double x, double z) { return of.lava(x, z); }
        @Override public double arc(double x, double z) { return of.arc(x, z); }
        @Override public double sea(double x, double z) { return of.sea(x, z); }
        @Override public double seaAge(double x, double z) { return of.seaAge(x, z); }
    }

    /** How near (1 .. 0) a young volcano has to be for the ground to count as its cone's own: 0.83 of its reach. */
    private static final double CONE = 0.5;

    /** The volcanoes of the world a history is of; also of one from which they were taken away. */
    private static com.github.xandergos.terraindiffusionmc.pipeline.Volcanism.Field volcanoes(RockHistory h) {
        return h.source instanceof Without w ? w.of.volcanoes() : h.source.volcanoes();
    }

    /** A place on land where the nearness of a young volcano lies between two values. */
    private static double[] volcano(RockHistory h, Random r, double from, double to) {
        var field = volcanoes(h);
        var s = new com.github.xandergos.terraindiffusionmc.pipeline.Volcanism.Sample();
        for (int i = 0; i < 2_000_000; i++) {
            double x = (r.nextDouble() - 0.5) * (h.period > 0 ? h.period : 6e6), z = (r.nextDouble() - 0.5) * (h.period > 0 ? 1.4e7 : 6e6);
            field.sample(x, z, s);
            if (s.young >= from && s.young < to && h.source.height(x, z) > 20) return new double[]{x, RockPicture.ground(h, x, z), z};
        }
        throw new IllegalStateException("no volcano on land");
    }

    /** Part of the ground that is volcanic rock, where a young volcano is so near. */
    private static double lava(RockHistory h, double from, double to, int n) {
        Random r = new Random(41);
        Rock k = new Rock();
        int on = 0;
        for (int i = 0; i < n; i++) {
            double[] p = volcano(h, r, from, to);
            h.at(p[0], p[1] - 1, p[2], RockField.KIND, k);
            if (k.kind.group == RockKind.Group.VOLCANIC) on++;
        }
        return on / (double) n;
    }

    private static boolean lava(RockHistory h) {
        double part = lava(h, CONE, 2, 3000);
        System.out.printf(Locale.ROOT, "      %.1f %% of 3000 places are volcanic rock (limit 90)%n", 100 * part);
        return part >= 0.9;
    }

    private static boolean rings(RockHistory h) {
        double a = lava(h, CONE, 2, 1500), b = lava(h, 0.3, CONE, 1500), c = lava(h, 0.15, 0.3, 1500), d = lava(h, 0.05, 0.15, 1500);
        System.out.printf(Locale.ROOT, "      volcanic rock at the ground from the cone outwards: %.0f, %.0f, %.0f, %.0f %% (each less than the one before, the last under 25)%n", 100 * a, 100 * b, 100 * c, 100 * d);
        return a > b && b > c && c > d && d < 0.25;
    }

    private static boolean young(Rock a) {
        return a.layer >= RockVolcano.LAYER && a.layer < 0x10000000;
    }

    /** Lava that ends with a wall where a volcano is less near than 0.3. */
    private record Walled(RockHistory of, RockHistory bare) implements RockField {
        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            var s = new com.github.xandergos.terraindiffusionmc.pipeline.Volcanism.Sample();
            volcanoes(of).sample(x, z, s);
            bare.at(x, y, z, parts, out);
            if (s.young > 0.3 && y > of.source.height(x, z) - 900) out.layer = RockVolcano.LAYER;
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }

    /** Thickness (m) of the volcanoes' rock under the mean height of the land. */
    private static double thick(RockHistory h, RockField f, double x, double z, Rock k) {
        double top = h.source.height(x, z);
        for (int t = 10; t < 6000; t += 20) {
            f.at(x, top - t, z, RockField.KIND, k);
            if (!young(k)) return t - 10;
        }
        return 6000;
    }

    /** Slope of the base over 2 km where it lies up to 1,000 m deep, on lines out from volcanoes. */
    private static boolean rim(RockHistory h, RockField f) {
        Random r = new Random(53);
        Rock k = new Rock();
        double[] d = new double[60_000];
        int n = 0;
        for (int i = 0; i < 60; i++) {
            double[] p = volcano(h, r, 0.9, 2);
            for (int j = 0; j < 8; j++) {
                double cx = Math.cos(j * Math.PI / 4), cz = Math.sin(j * Math.PI / 4), last = Double.NaN;
                for (int s = 0; s <= 30; s++) {
                    double x = p[0] + s * 2000 * cx, z = p[2] + s * 2000 * cz;
                    if (h.source.height(x, z) < 20) break;
                    double t = thick(h, f, x, z, k), base = h.source.height(x, z) - t;
                    if (s > 0 && Math.min(t, last) < 1000 && Math.max(t, last) > 0) d[n++] = Math.toDegrees(Math.atan(Math.abs(base - (h.source.height(x - 2000 * cx, z - 2000 * cz) - last)) / 2000));
                    last = t;
                }
            }
        }
        Arrays.sort(d, 0, n);
        System.out.printf(Locale.ROOT, "      %d steps of 2 km in the rims of 60 volcanoes: the base rises by %.1f degrees in the middle (limit 8), 95 of 100 by less than %.1f (limit 12), most %.1f%n", n, d[n / 2], d[(int) (n * 0.95)], d[n - 1]);
        return n > 300 && d[n / 2] <= 8 && d[(int) (n * 0.95)] <= 12;
    }

    /** Way (km) from where the volcanoes' rock is last 1,000 m thick to where it is nothing, on lines out from volcanoes, land over 1,500 m, three worlds. */
    private static boolean runsOut(boolean walled) {
        double[] d = new double[2000];
        int n = 0;
        Rock k = new Rock();
        for (int w = 302; w < 305; w++) {
            RockHistory h = world(w);
            RockField f = walled ? new Walled(h, new RockHistory(new Without(h.source))) : h;
            Random r = new Random(3);
            for (int i = 0; i < 90; i++) {
                double[] p = volcano(h, r, 0.9, 2);
                for (int j = 0; j < 8; j++) {
                    double cx = Math.cos(j * Math.PI / 4), cz = Math.sin(j * Math.PI / 4), deep = -1, land = 0;
                    for (int s = 0; s < 60_000; s += 250) {
                        double x = p[0] + s * cx, z = p[2] + s * cz, top = h.source.height(x, z);
                        if (top < 20) break;
                        f.at(x, top - 1, z, RockField.KIND, k);
                        if (!young(k)) {
                            if (deep >= 0 && land > 1500 && n < d.length) d[n++] = (s - deep) / 1000;
                            break;
                        }
                        f.at(x, top - (walled ? 890 : 1000), z, RockField.KIND, k);   // (the planted lava is 900 m thick)
                        if (young(k)) {
                            deep = s;
                            land = top;
                        }
                    }
                }
            }
        }
        Arrays.sort(d, 0, n);
        System.out.printf(Locale.ROOT, "      %d lines over 1,500 m: from 1,000 m thick to nothing in %.1f km in the middle (limit 6), one in ten in under %.1f (limit 3), shortest %.1f%n", n, d[n / 2], d[n / 10], d[0]);
        return n >= 80 && d[n / 2] >= 6 && d[n / 10] >= 3;
    }

    private static boolean beneath(RockHistory h, RockField without) {
        Random r = new Random(43);
        Rock a = new Rock(), b = new Rock();
        int same = 0, other = 0, over = 0;
        for (int i = 0; i < 6000; i++) {
            double[] p = i % 3 == 0 ? new double[]{(r.nextDouble() - 0.5) * 3e6, 0, (r.nextDouble() - 0.5) * 3e6} : volcano(h, r, 0.03, 2);
            double y = p[1] + 300 - 2500 * r.nextDouble();
            h.at(p[0], y, p[2], RockField.KIND | RockField.PLANE, a);
            if (a.layer >= RockVolcano.LAYER && a.layer < 0x10000000) {
                over++;
                continue;
            }
            without.at(p[0], y, p[2], RockField.KIND | RockField.PLANE, b);
            if (a.kind == b.kind && a.layer == b.layer && a.nx == b.nx && a.ny == b.ny && (a.above == b.above || Float.isNaN(a.above) && Float.isNaN(b.above))) same++;
            else other++;
        }
        System.out.printf(Locale.ROOT, "      %d points in the old rock, %d of them other than without volcanoes; %d in the volcanoes' own%n", same + other, other, over);
        return other == 0 && over > 500 && same > 1000;
    }

    private static boolean volcanoSections(RockHistory h, double off) {
        Random r = new Random(47);
        RockSection s = new RockSection(), t = new RockSection();
        Rock a = new Rock();
        int wrong = 0, one = 0, lava = 0, n = 0;
        for (int i = 0; i < 500; i++) {
            double[] p = volcano(h, r, 0.05, 2);
            double step = i % 2 == 0 ? 1 : 15, y0 = p[1] - 900 * r.nextDouble();
            h.section(p[0], y0, p[2], step, RockField.KIND, s);
            h.section(p[0], y0, p[2], step, RockField.BLOCKS, t);
            boolean whole = h.whole(p[0], y0, p[2], step, a);
            RockKind kind = whole ? a.kind : null;
            int layer = a.layer;
            if (whole) one++;
            for (int q = 0; q < 4096; q += 7) {
                n++;
                h.at(p[0] + ((q & 15) + 0.5) * step + off, y0 + ((q >> 8) + 0.5) * step + off, p[2] + ((q >> 4 & 15) + 0.5) * step, RockField.KIND, a);
                if (a.layer >= RockVolcano.LAYER && a.layer < 0x10000000) lava++;
                if (s.kind[q] != a.kind.ordinal() || s.layer[q] != a.layer || t.kind[q] != s.kind[q] || t.layer[q] != s.layer[q] || whole && (kind != a.kind || layer != a.layer)) wrong++;
            }
        }
        System.out.printf(Locale.ROOT, "      %d points of 500 sections, %d in the volcanoes' rock, %d wrong; %d sections were one rock%n", n, lava, wrong, one);
        return wrong == 0 && lava > 20_000 && one > 20;
    }

    /** A made-up country: sea floor, plains and mountains of up to some 3 km mean height. */
    static RockHistory world(long seed) {
        return new RockHistory(new RockSource.Seeded(seed, (x, z) -> {
            double n = RockDice.noise(seed ^ 0x1234, x, z, 409_600, 0) + 0.4 * RockDice.noise(seed ^ 0x1235, x, z, 122_880, 0);
            return n < 0 ? 250 + 900 * n : 250 + 600 * n + 4200 * n * n * n;
        }));
    }

    private interface Test {
        boolean good() throws Exception;
    }

    private static void say(String what, Test test) throws Exception {
        if (!what.contains(only)) return;
        boolean good = test.good();
        if (!good) bad++;
        System.out.println((good ? "ok    " : "FAIL  ") + what);
    }

    private static void line(String f, Object... a) {
        System.out.println("      " + String.format(Locale.ROOT, f, a));
    }

    private static void what(RockHistory h) {
        RockCalendar c = h.calendar;
        line("calendar: %d stages, %d beds; land worn down %.0f, %.0f and %.0f million years ago", c.stages, c.firstBed[c.stages], c.worn[0], c.worn[1], c.worn[2]);
        Random r = new Random(3);
        int n = 0;
        int[] kinds = new int[6];
        for (int i = 0; i < 400; i++) {
            double[] p = land == null ? new double[]{(r.nextDouble() - 0.5) * 3e6, 0, (r.nextDouble() - 0.5) * 3e6} : spot(r, 1);
            for (RockEvent e : h.events(p[0], p[2])) {
                n++;
                kinds[e instanceof RockCover ? 0 : e instanceof RockSlip ? 1 : e instanceof RockFolds ? 2 : e instanceof RockPluton ? 3 : e instanceof RockDykes ? 4 : 5]++;
            }
        }
        line("in a country of 8 km: %.1f events (surfaces %.1f, faults %.1f, fold belts %.2f, plutons %.2f, swarms of dykes %.2f, sills %.2f)", n / 400.0, kinds[0] / 400.0, kinds[1] / 400.0,
                kinds[2] / 400.0, kinds[3] / 400.0, kinds[4] / 400.0, kinds[5] / 400.0);
    }

    /** On a planet two of three places lie near one of these: on land, half of them where plates pressed or tore it. */
    private static double[][] land;

    private static void land(RockHistory h) {
        Random r = new Random(23);
        land = new double[2000][];
        for (int i = 0; i < land.length; ) {
            double x = (r.nextDouble() - 0.5) * 2 * FAR, z = (r.nextDouble() - 0.5) * 0.8 * FAR;
            if (h.source.height(x, z) <= 0 || (i & 1) == 0 && h.source.pressed(x, z) + h.source.pressedOnce(x, z) + h.source.stretched(x, z) < 0.5) continue;
            land[i++] = new double[]{x, z};
        }
    }

    private static double[] spot(Random r, int i) {
        if (land != null && i % 3 != 0) {
            double[] at = land[r.nextInt(land.length)];
            return new double[]{at[0] + 40_000 * (r.nextDouble() - 0.5), -1500 + 4500 * r.nextDouble(), at[1] + 40_000 * (r.nextDouble() - 0.5)};
        }
        double wide = i % 3 == 0 ? 2 * FAR : 3e6;
        return new double[]{(r.nextDouble() - 0.5) * wide, -1500 + 4500 * r.nextDouble(), (r.nextDouble() - 0.5) * (i % 3 == 0 ? FAR : 3e6)};
    }

    /** Points where a section says something else than the point asked by itself. */
    private static int sections(RockHistory h, RockField f, int n) {
        Random rnd = new Random(7);
        RockSection s = new RockSection();
        Rock r = new Rock();
        int wrong = 0, layers = 0;
        for (int t = 0; t < n; t++) {
            double step = t % 3 == 0 ? 1 : t % 3 == 1 ? 7.5 : 15;
            double[] p = spot(rnd, t);
            double x0 = Math.floor(p[0] / 240) * 240, y0 = Math.floor(p[1] / 240) * 240, z0 = Math.floor(p[2] / 240) * 240;
            f.section(x0, y0, z0, step, RockField.ALL, s);
            for (int q = 0; q < RockSection.SIZE; q++) {
                h.at(x0 + ((q & 15) + 0.5) * step, y0 + ((q >> 8) + 0.5) * step, z0 + ((q >> 4 & 15) + 0.5) * step, RockField.KIND | RockField.PLANE | RockField.FAULT, r);
                if (s.kind(q) != r.kind || s.layer[q] != r.layer || !same(s.hard[q], r.hard) || !same(s.dissolves[q], r.dissolves) || !same(s.nx[q], r.nx) || !same(s.ny[q], r.ny)
                        || !same(s.nz[q], r.nz) || !same(s.faultDistance[q], r.faultDistance) || !same(s.broken[q], r.broken)) wrong++;
                if (q > 0 && s.layer[q] != s.layer[q - 1]) layers++;
            }
        }
        line("%d of %d points differ (%d changes of layer in them)", wrong, n * RockSection.SIZE, layers);
        return wrong;
    }

    /** Whether a section says for what blocks need how far up in its bed each of them lies. */
    private static boolean placed(RockHistory h, double off) {
        Random rnd = new Random(19);
        RockSection s = new RockSection();
        Rock r = new Rock();
        long n = 0, far = 0;
        double sum = 0, most = 0;
        for (int t = 0; t < 1500; t++) {
            double step = t % 3 == 0 ? 1 : t % 3 == 1 ? 3.75 : 7.5;
            double[] p = spot(rnd, t);
            h.section(p[0], p[1], p[2], step, RockField.BLOCKS, s);
            for (int k = 0; k < 40; k++) {
                int q = rnd.nextInt(RockSection.SIZE);
                h.at(p[0] + ((q & 15) + 0.5) * step, p[1] + ((q >> 8) + 0.5) * step, p[2] + ((q >> 4 & 15) + 0.5) * step, RockField.KIND, r);
                if (!r.kind.layered || Float.isNaN(r.above) && Float.isNaN(s.above[q])) continue;
                double d = Math.abs(r.above - s.above[q] + off);
                n++;
                sum += d;
                most = Math.max(most, d);
                if (!(d <= 2)) far++;
            }
        }
        line("%d points in beds: off by %.3f m on the mean, %.1f m at most, %.3f %% by more than 2 m", n, sum / n, most, 100.0 * far / n);
        return far <= 0.001 * n;
    }

    /** Whether a world without plates that comes round after {@code round} metres is the same there. */
    private static boolean round(double round) {
        RockHistory h = new RockHistory(new RockSource.Seeded(5, round, (x, z) -> 700 + 1500 * RockDice.noise(77, x, z, 491_520, round), null));
        Random rnd = new Random(29);
        Rock a = new Rock(), b = new Rock();
        int wrong = 0, n = 4000;
        for (int t = 0; t < n; t++) {
            double x = -round / 2 + 60_000 * (rnd.nextDouble() - 0.5), y = -1500 + 4000 * rnd.nextDouble(), z = (rnd.nextDouble() - 0.5) * 1.8e7;
            h.at(x, y, z, RockField.KIND, a);
            h.at(x + round, y, z, RockField.KIND, b);
            if (a.kind != b.kind || a.layer != b.layer) wrong++;
        }
        line("%d of %d places are another rock a round further on", wrong, n);
        return wrong <= n / 1000;   // (right at a face the last digits decide)
    }

    /** Blocks that are something else than {@link RockField#whole} says of their section. */
    private static int whole(RockHistory h, boolean shifted) {
        Random rnd = new Random(17);
        RockSection s = new RockSection(), parts = new RockSection();
        Rock r = new Rock();
        int wrong = 0, one = 0, yes = 0, n = 6000;
        long inParts = 0, plain = 0;
        for (int t = 0; t < n; t++) {
            double step = t % 3 == 0 ? 1 : t % 3 == 1 ? 3.75 : 15;
            double[] p = spot(rnd, t);
            double x0 = Math.floor(p[0] / 240) * 240, y0 = Math.floor(p[1] / 240) * 240, z0 = Math.floor(p[2] / 240) * 240;
            boolean whole = h.whole(x0, y0, z0, step, r);
            if (shifted && !whole) continue;
            long t0 = System.nanoTime();
            h.section(x0, shifted ? y0 + 2 * step : y0, z0, step, RockField.KIND, s);
            long t1 = System.nanoTime();
            if (!shifted) {
                h.section(x0, y0, z0, step, RockField.BLOCKS, parts);
                plain += t1 - t0;
                inParts += System.nanoTime() - t1;
                for (int q = 0; q < RockSection.SIZE; q++) if (s.kind(q) != parts.kind(q) || s.layer[q] != parts.layer[q]) wrong++;
                if (s.single != parts.single) wrong++;
            }
            boolean same = true;
            for (int q = 1; q < RockSection.SIZE; q++) same &= s.kind(q) == s.kind(0) && s.layer[q] == s.layer[0];
            if (same) one++;
            if (!whole) continue;
            yes++;
            for (int q = 0; q < RockSection.SIZE; q++) if (s.kind(q) != r.kind || s.layer[q] != r.layer) wrong++;
        }
        line("%d sections: %d are of one rock, %d of these are known to be without looking at every block; %d blocks wrong", n, one, yes, wrong);
        if (!shifted) line("block by block %.3f ms a section, in cubes of one rock %.3f ms", plain / 1e6 / n, inParts / 1e6 / n);
        return wrong;
    }

    private static boolean same(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }

    private static boolean order(RockField f) throws Exception {
        int n = 4000;
        double[][] at = new double[n][];
        Random rnd = new Random(11);
        for (int i = 0; i < n; i++) at[i] = i % 4 == 0 || i == 0 ? spot(rnd, i / 4) : new double[]{at[i - 1][0] + 700 * rnd.nextDouble(), at[i - 1][1] + 40, at[i - 1][2] - 300 * rnd.nextDouble()};
        String[][] said = new String[4][n];
        Thread[] ts = new Thread[4];
        Throwable[] thrown = new Throwable[1];
        for (int t = 0; t < 4; t++) {
            int me = t;
            ts[t] = new Thread(() -> {
                Rock r = new Rock();
                for (int i = 0; i < n; i++) {
                    int q = me == 0 ? i : me == 1 ? n - 1 - i : (int) ((i * 1571L + me) % n);   // (1571 is a prime)
                    f.at(at[q][0], at[q][1], at[q][2], RockField.ALL, r);
                    said[me][q] = Arrays.toString(new Object[]{r.kind.name(), r.layer, r.age, r.hard, r.dissolves, r.above, r.thick, r.layered, r.nx, r.ny, r.nz, r.joints,
                            Arrays.toString(Arrays.copyOf(r.jointDistance, r.joints)), Arrays.toString(Arrays.copyOf(r.jointNumber, r.joints)),
                            Arrays.toString(Arrays.copyOf(r.jointNormal, 3 * r.joints)), r.faultDistance, r.broken});
                    if (me == 3 && i % 50 == 0 && f instanceof RockHistory h) h.forget();
                }
            });
            ts[t].setUncaughtExceptionHandler((q, e) -> thrown[0] = e);
            ts[t].start();
        }
        for (Thread t : ts) t.join();
        if (thrown[0] != null) throw new IllegalStateException(thrown[0]);
        int other = 0;
        for (int i = 0; i < n; i++) if (!(said[0][i].equals(said[1][i]) && said[0][i].equals(said[2][i]) && said[0][i].equals(said[3][i]))) other++;
        line("%d of %d points answered differently", other, n);
        return other == 0;
    }

    private static <T extends RockEvent> java.util.Map<Long, T> some(RockHistory h, Class<T> kind, int countries) {
        java.util.Map<Long, T> out = new java.util.LinkedHashMap<>();
        Random r = new Random(17);
        for (int i = 0; i < countries; i++) {
            double[] p = spot(r, i);
            for (RockEvent e : h.events(p[0], p[2])) if (kind.isInstance(e)) out.put(e.id, kind.cast(e));
        }
        return out;
    }

    /** Every fault: points moved and moved back; how much its movement swells or shrinks the rock. */
    private static boolean faults(RockHistory h, double part, double more) {
        RockWalk w = new RockWalk(h);
        Random r = new Random(2);
        double worst = 0, swell = 0;
        int n = 0;
        for (RockSlip f : some(h, RockSlip.class, 60).values()) {
            for (int i = 0; i < 20; i++) {
                double q = 1.9 * r.nextDouble() - 0.95, g = (2 * r.nextDouble() - 1) * 0.9 * f.reach, along = 4000 * r.nextDouble();
                double x = f.cx + q * f.half * f.tx + g * f.nx + along * f.sx, y = f.cy + g * f.ny + along * f.sy, z = f.cz + q * f.half * f.tz + g * f.nz + along * f.sz;
                w.start(x, y, z, false);
                f.undo(w);
                // forward: the movement is that of the place before, as neither coordinate changes
                double[] p = {w.x, w.y, w.z};
                double q0 = f.along(p[0], p[2]), g0 = f.distance(p[0], p[1], p[2]), d = f.moved(g0, q0) * part;
                worst = Math.max(worst, Math.sqrt(sq(p[0] + d * f.sx - x) + sq(p[1] + d * f.sy - y) + sq(p[2] + d * f.sz - z)));
                n++;
                if (Math.abs(g0) < 5) continue;
                double[][] j = new double[3][3];
                double e = 0.25;   // (metres)
                for (int c = 0; c < 3; c++) {
                    w.start(x + (c == 0 ? e : 0), y + (c == 1 ? e : 0), z + (c == 2 ? e : 0), false);
                    f.undo(w);
                    double a0 = w.x, a1 = w.y, a2 = w.z;
                    w.start(x - (c == 0 ? e : 0), y - (c == 1 ? e : 0), z - (c == 2 ? e : 0), false);
                    f.undo(w);
                    j[0][c] = (a0 - w.x) / (2 * e);
                    j[1][c] = (a1 - w.y) / (2 * e) * (1 + more);
                    j[2][c] = (a2 - w.z) / (2 * e);
                }
                double det = j[0][0] * (j[1][1] * j[2][2] - j[1][2] * j[2][1]) - j[0][1] * (j[1][0] * j[2][2] - j[1][2] * j[2][0]) + j[0][2] * (j[1][0] * j[2][1] - j[1][1] * j[2][0]);
                swell = Math.max(swell, Math.abs(det - 1));
            }
        }
        line("%d places at faults: back within %.2e m (limit 1e-3), volume kept within %.1e (limit 1e-6)", n, worst, swell);
        return n > 1000 && worst < 1e-3 && swell < 1e-6;
    }

    private static double sq(double v) {
        return v * v;
    }

    /** Heights that the planted folds shift the ground by: same crests, but up and down only. */
    private static double shifted(RockFolds f, double[] cut, double u, double y) {
        // the leading bed's own height over u, found from below
        double lo = -4000, hi = 4000;
        double[] o = new double[5];
        for (int i = 0; i < 40; i++) {
            double m = 0.5 * (lo + hi);
            f.nearest(cut, u, m, o, false);
            if (o[0] < 0) lo = m;
            else hi = m;
        }
        return y - lo;
    }

    /**
     * Points folded and unfolded. Where the outermost limb meets the flat ground beside the belt there is a corner of up to 0.3 degrees
     * and no arc: over it a whole wedge of points has that corner for its nearest place, and no single plumb line leads back from there.
     * These are counted, and have to lie as far from the corner as the answer says, within that wedge.
     */
    private static boolean back(RockHistory h, boolean planted) {
        Random r = new Random(4);
        double[] o = new double[5], p = new double[5];
        double worst = 0;
        int n = 0, belts = 0, corner = 0, astray = 0;
        for (RockFolds f : some(h, RockFolds.class, 400).values()) {
            belts++;
            for (int i = 0; i < 300; i++) {
                double[] cut = f.cut((int) (r.nextDouble() * f.halfLength * 2 / RockFolds.STEP));
                double u = f.first + r.nextDouble() * (f.last - f.first), y = 1600 * (r.nextDouble() - 0.5);
                f.nearest(cut, u, y, o, true);
                // the foot of the plumb line on the leading bed, and from there up again
                double fu = u - o[0] * o[2], fy = y - o[0] * o[3];
                f.nearest(cut, fu, fy, p, true);
                double u1 = fu + o[0] * p[2], y1 = fy + o[0] * p[3] * (planted ? 1 + 1e-4 : 1);
                n++;
                if (Math.min(Math.abs(o[1] - cut[0]), Math.abs(o[1] - cut[cut.length - 7])) < 1e-9 && Math.abs(fy) < 1e-6) {
                    corner++;
                    if (Math.abs(Math.hypot(u - o[1], y) - Math.abs(o[0])) > 1e-3 || Math.abs(u - o[1]) > Math.abs(y) * Math.tan(Math.toRadians(0.3001))) astray++;
                    continue;
                }
                worst = Math.max(worst, Math.max(Math.hypot(u1 - u, y1 - y), Math.max(Math.abs(p[0]), Math.abs(p[1] - o[1]))));
            }
        }
        line("%d places in %d belts: back within %.2e m (limit 1e-3); %d over the corners at the belts' borders (limit 1 in 1000), %d of them outside the wedge", n, belts, worst, corner, astray);
        return n > 1000 && worst < 1e-3 && corner <= n / 1000 && astray == 0;
    }

    /** The distance from the leading bed against that to 7,000 points of it, from 6 km below it to 6 km above. Limit: 1 m. */
    private static boolean nearest(RockHistory h, double more) {
        Random r = new Random(15);
        double[] o = new double[5];
        double worst = 0;
        int n = 0, off = 0, closer = 0;
        for (RockFolds f : some(h, RockFolds.class, 60).values()) {
            double[] cut = f.cut((int) (r.nextDouble() * f.halfLength * 2 / RockFolds.STEP));
            int m = (int) ((f.last - f.first) / 10);
            double[] y = new double[m];
            for (int i = 0; i < m; i++) y[i] = -shifted(f, cut, f.first + 10 * i, 0);
            for (int i = 0; i < 400; i++) {
                // (half of them near the ends of the belt)
                double u = f.first + r.nextDouble() * (f.last - f.first), v = 12_000 * (r.nextDouble() - 0.5), best = 1e18;
                if (i % 4 == 0) u = f.first + 6000 * r.nextDouble();
                if (i % 4 == 1) u = f.last - 6000 * r.nextDouble();
                int at = 0;
                for (int k = 0; k < m; k++) {
                    double e = sq(f.first + 10 * k - u) + sq(y[k] - v);
                    if (e >= best) continue;
                    best = e;
                    at = k;
                }
                best = Math.sqrt(best);
                if (best < 100) continue;   // (points 10 m apart are too coarse for that)
                f.nearest(cut, u, v, o, false);
                double e = Math.abs(Math.abs(o[0]) + more - best);
                if (e > 0.5 && more == 0) {
                    // on a steep limb points 10 m apart across are up to 100 m apart along the bed: look closer there
                    for (double q = -10; q <= 10; q += 0.1) best = Math.min(best, Math.hypot(f.first + 10 * at + q - u, -shifted(f, cut, f.first + 10 * at + q, 0) - v));
                    e = Math.abs(Math.abs(o[0]) - best);
                    closer++;
                }
                worst = Math.max(worst, e);
                if (e > 1) off++;
                n++;
            }
        }
        line("%d places up to 6 km from the leading bed: %d more than 1 m wrong, worst %.2f m (%d looked at closer)", n, off, worst, closer);
        return n > 3000 && off == 0;
    }

    /** How far it is across a bed of 40 m in the folded ground, in all three directions. */
    private static boolean thickness(RockHistory h, boolean planted) {
        Random r = new Random(5);
        RockWalk w = new RockWalk(h);
        double[] all = new double[200_000];
        double sum = 0;
        int n = 0;
        double steepest = 0;
        for (RockFolds f : some(h, RockFolds.class, 400).values()) {
            double[] n3 = new double[3];
            for (int i = 0; i < 400; i++) {
                double u = f.first + r.nextDouble() * (f.last - f.first), v = (r.nextDouble() * 1.8 - 0.9) * f.halfLength, y = f.level + 1400 * (r.nextDouble() - 0.5);
                double x = f.cx + u * f.ux + v * f.vx, z = f.cz + u * f.uz + v * f.vz, bed = 40;
                double s0 = level(f, w, x, y, z, planted, n3);
                double l = Math.sqrt(n3[0] * n3[0] + n3[1] * n3[1] + n3[2] * n3[2]), lo = 0, hi = 4 * bed;
                if (l == 0) continue;
                steepest = Math.max(steepest, Math.toDegrees(Math.acos(n3[1] / l)));
                for (int k = 0; k < 40; k++) {
                    double m = 0.5 * (lo + hi);
                    if (level(f, w, x + m * n3[0] / l, y + m * n3[1] / l, z + m * n3[2] / l, planted, null) - s0 < bed) lo = m;
                    else hi = m;
                }
                all[n++] = Math.abs(lo / bed - 1);
                sum += lo / bed;
            }
        }
        all = Arrays.copyOf(all, n);
        Arrays.sort(all);
        double mean = sum / n;
        line("%d beds, dips up to %.0f degrees: mean thickness %.4f of what it was (limit 0.01 off), 99 in 100 within %.4f (limit 0.02), worst %.3f", n, steepest, mean, all[n * 99 / 100], all[n - 1]);
        return n > 1000 && Math.abs(mean - 1) < 0.01 && all[n * 99 / 100] < 0.02;
    }

    private static double level(RockFolds f, RockWalk w, double x, double y, double z, boolean planted, double[] normal) {
        if (planted) {
            double dx = x - f.cx, dz = z - f.cz, u = dx * f.ux + dz * f.uz, v = dx * f.vx + dz * f.vz;
            double[] cut = f.cut((int) ((v + f.halfLength) / RockFolds.STEP));
            double s = shifted(f, cut, u, y - f.level);
            if (normal != null) {
                double e = 5, g = (shifted(f, cut, u + e, y - f.level) - shifted(f, cut, u - e, y - f.level)) / (2 * e);
                normal[0] = g * f.ux;
                normal[1] = 1;
                normal[2] = g * f.uz;
            }
            return s;
        }
        w.start(x, y, z, normal != null);
        f.undo(w);
        double s = w.y;
        if (normal != null) {
            normal[0] = normal[2] = 0;
            normal[1] = 1;
            w.forward(normal);
        }
        return s;
    }

    /** Area of beds in cuts across whole belts, against thickness times the length of the leading bed. */
    private static boolean volume(RockHistory h, boolean planted) {
        double worst = 0, deep = 0;
        int n = 0;
        double[] o = new double[5];
        for (RockFolds f : some(h, RockFolds.class, 400).values()) {
            if (n >= 12) break;
            double[] cut = f.cut((int) (f.halfLength / RockFolds.STEP));
            // length of the leading bed: up and down its height, every 5 m
            double long1 = 0, last = -shifted(f, cut, f.first, 0);
            for (double u = f.first + 5; u <= f.last; u += 5) {
                double y = -shifted(f, cut, u, 0);
                long1 += Math.hypot(5, y - last);
                last = y;
            }
            double wide = Math.floor((f.last - f.first) / 5) * 5;
            double[] area = new double[4];
            double step = 20;
            for (double u = f.first + 0.5 * step; u < f.first + wide; u += step) {
                for (double y = -4000; y < 4000; y += step) {
                    double s;
                    if (planted) s = y + last(f, cut, u);
                    else {
                        f.nearest(cut, u, y, o, false);
                        s = o[0];
                    }
                    int q = s >= -400 && s < -100 ? 0 : s >= -100 && s < 200 ? 1 : s >= 200 && s < 500 ? 2 : s >= 1000 && s < 1300 ? 3 : -1;
                    if (q >= 0) area[q] += step * step;
                }
            }
            for (int q = 0; q < 3; q++) worst = Math.max(worst, Math.abs(area[q] / (300 * long1) - 1));
            deep = Math.max(deep, Math.abs(area[3] / (300 * long1) - 1));
            n++;
        }
        line("%d cuts through whole belts: volume of beds within 500 m of the leading one kept within %.4f (limit 0.03); 1000 to 1300 m above it within %.3f", n, worst, deep);
        return n > 3 && worst < 0.03;
    }

    private static double lastU = Double.NaN, lastS;

    private static double last(RockFolds f, double[] cut, double u) {
        if (u != lastU) {
            lastS = shifted(f, cut, u, 0);
            lastU = u;
        }
        return lastS;
    }

    /** One flat bed a metre from the fault on both sides: how far apart along the slip. */
    private static boolean apart(RockHistory h, double part) {
        RockWalk w = new RockWalk(h);
        double worst = 0;
        int n = 0, off = 0;
        for (RockSlip f : some(h, RockSlip.class, 80).values()) {
            for (double q : new double[]{-0.6, 0, 0.35}) {
                double[] at = new double[2];
                for (int side = 0; side < 2; side++) {
                    double lo = -9000, hi = 9000;
                    for (int k = 0; k < 60; k++) {
                        double m = 0.5 * (lo + hi);
                        double px = f.cx + q * f.half * f.tx + m * f.sx, py = f.cy + m * f.sy, pz = f.cz + q * f.half * f.tz + m * f.sz, g = f.distance(px, py, pz), go = (side == 0 ? 1 : -1) - g;
                        w.start(px + go * f.nx, py + go * f.ny, pz + go * f.nz, false);
                        f.undo(w);
                        if ((w.y - f.cy) * Math.signum(f.sy) < 0) lo = m;
                        else hi = m;
                    }
                    at[side] = lo;
                }
                // (a metre across the fault is a step up or down of a flat bed by itself)
                double flat = 2 * f.ny / Math.abs(f.sy), should = f.slip * sq(1 - q * q) * part, is = Math.abs(at[0] - at[1]) + (f.sy < 0 ? -1 : 1) * flat, e = Math.abs(is - should);
                e = Math.min(e, Math.abs(Math.abs(at[0] - at[1]) - (f.sy < 0 ? -1 : 1) * flat - should));
                n++;
                if (e > Math.max(0.5, 0.01 * should)) off++;
                worst = Math.max(worst, e / Math.max(1, should));
            }
        }
        line("%d places: %d further off than 1 in 100 or 0.5 m, worst %.4f of the slip", n, off, worst);
        return n > 300 && off == 0;
    }

    /** Rock on both sides of the faults that are the last thing that happened, once the slip is taken away. Limit: 95 in 100 the same layer. */
    private static boolean sides(RockHistory h, double part) {
        Rock a = new Rock(), b = new Rock();
        int n = 0, same = 0;
        Random r = new Random(8);
        for (RockSlip f : some(h, RockSlip.class, 300).values()) {
            if (f.age > 0.02 || f.slip < 40) continue;
            for (int i = 0; i < 40; i++) {
                double q = 1.6 * r.nextDouble() - 0.8, m = 3000 * (r.nextDouble() - 0.5), e = 30;   // (outside the crushed zone)
                double px = f.cx + q * f.half * f.tx + m * f.sx, py = f.cy + m * f.sy, pz = f.cz + q * f.half * f.tz + m * f.sz, g = f.distance(px, py, pz);
                double hx = px + (e - g) * f.nx, hy = py + (e - g) * f.ny, hz = pz + (e - g) * f.nz, d = part * (f.moved(e, q) - f.moved(-e, q));
                if (d < 40) continue;
                h.at(hx, hy, hz, RockField.KIND | RockField.PLANE | RockField.FAULT, a);
                if (a.fault == null || !a.fault.equals(f) || !a.layered || !(a.above > 0.2 * a.thick && a.above < 0.8 * a.thick) || a.layer >= 1000) continue;
                // back by the slip, and across to the other side in the plane of the bed
                // (as it lay before the fault: near one the movement dies out with distance, and that tilts beds by some degrees)
                double lean = (f.moved(e + 1, q) - f.moved(e - 1, q)) / 2 * (a.nx * f.sx + a.ny * f.sy + a.nz * f.sz), bx = a.nx + lean * f.nx, by = a.ny + lean * f.ny,
                        bz = a.nz + lean * f.nz, l = Math.sqrt(bx * bx + by * by + bz * bz);
                bx /= l;
                by /= l;
                bz /= l;
                double c = bx * f.nx + by * f.ny + bz * f.nz, go = -2 * e / (1 - c * c);
                if (c * c > 0.8) continue;
                h.at(hx - d * f.sx + go * (f.nx - c * bx), hy - d * f.sy + go * (f.ny - c * by), hz - d * f.sz + go * (f.nz - c * bz), RockField.KIND, b);
                n++;
                if (a.layer == b.layer) same++;
            }
        }
        line("%d places: %d with the same bed on the other side (limit 95 in 100)", n, same);
        return n > 100 && same * 100 >= n * 95;
    }

    /** Undoes again, for a point, exactly the events that are younger than its rock, and compares where that ends. */
    private static boolean surfaces(RockHistory h, boolean planted) {
        Random r = new Random(9);
        RockWalk w = new RockWalk(h), v = new RockWalk(h);
        int n = 0, older = 0, other = 0, moved = 0;
        double[] kept = new double[3];
        for (int i = 0; i < 30_000; i++) {
            double[] p = spot(r, i);
            RockEvent[] all = h.events(p[0], p[2]);
            w.start(p[0], p[1], p[2], false);
            w.in = null;
            for (RockEvent e : all) {
                if (planted && e instanceof RockCover && e.age < h.calendar.worn[2] - 1) continue;
                if (e.undo(w)) {
                    w.in = e;
                    break;
                }
            }
            if (!(w.in instanceof RockCover)) continue;
            // when was this bed laid down?
            RockCalendar c = h.calendar;
            w.place();
            double y = w.y - w.map(w.pile * RockMaps.PILE + RockMaps.BASE);
            int s = c.first[w.pile];
            while (s < c.first[w.pile + 1] - 1 && y > w.map(RockMaps.TOPS + s)) s++;
            if (!planted) s = Math.min(s, w.stage);
            double laid = c.to[s];
            n++;
            for (int k = 0; k < w.moves; k++) if (w.moved[k].age > laid + 1e-9) older++;
            if (w.moves > 0) moved++;
            v.start(p[0], p[1], p[2], false);
            for (RockEvent e : all) if (!(e instanceof RockCover) && e.age <= laid + 1e-9) e.undo(v);
            if (v.x != w.x || v.y != w.y || v.z != w.z) other++;
        }
        line("%d points in beds, %d of them moved: %d moved by something older than the bed, %d not moved by all that is younger", n, moved, older, other);
        return n > 5000 && moved > 1000 && older == 0 && other == 0;
    }

    private static boolean joints(RockField f) {
        Random rnd = new Random(5);
        Rock r = new Rock(), there = new Rock();
        int n = 0, off = 0, other = 0, none = 0;
        double worst = 0;
        java.util.Set<Integer> numbers = new java.util.HashSet<>();
        for (int i = 0; i < 6000; i++) {
            double[] p = spot(rnd, i);
            f.at(p[0], p[1], p[2], RockField.JOINTS, r);
            for (int k = 0; k < r.joints; k++) {
                double d = r.jointDistance[k];
                n++;
                if (Double.isInfinite(d)) {
                    none++;
                    continue;
                }
                f.at(p[0] + d * r.jointNormal[3 * k], p[1] + d * r.jointNormal[3 * k + 1], p[2] + d * r.jointNormal[3 * k + 2], RockField.JOINTS, there);
                numbers.add(r.jointNumber[k]);
                double e = k < there.joints ? Math.abs(there.jointDistance[k]) : 999;
                worst = Math.max(worst, e);
                if (e > 0.5) off++;
                else if (there.jointNumber[k] != r.jointNumber[k]) other++;
            }
        }
        line("%d joints of both sets, a third of them up to 19,000 km out: %d not in place (worst %.3f m), %d with another number, %d times none near (limit %d); %d numbers", n, off, worst, other, none, n / 50, numbers.size());
        return off == 0 && other == 0 && none * 50 <= n && numbers.size() > 1000;
    }

    private static boolean beds(RockField f) {
        RockBeds b = new RockBeds();
        Rock r = new Rock();
        Random rnd = new Random(6);
        int wrong = 0, faces = 0, thin = 0;
        for (int i = 0; i < 150; i++) {
            double[] p = spot(rnd, i);
            double lo = p[1], hi = lo + 320;
            f.beds(p[0], p[2], lo, hi, b);
            faces += b.count - 1;
            if (b.from[0] != lo || b.to(b.count - 1) != hi) wrong++;
            int at = 0;
            for (double y = lo; y < hi; y += 0.25) {
                while (at + 1 < b.count && b.from[at + 1] <= y) at++;
                f.at(p[0], y, p[2], RockField.KIND, r);
                boolean same = r.layer == b.layer[at] && r.kind == b.kind[at];
                if (!same && at + 1 < b.count && b.from[at + 1] - y < 0.11) same = r.layer == b.layer[at + 1] && r.kind == b.kind[at + 1];
                if (same) continue;
                // a layer of less than a metre with one and the same rock above and below may be missed (see RockField.beds)
                double under = y, over = y;
                Rock t = new Rock();
                do f.at(p[0], under -= 0.02, p[2], RockField.KIND, t); while (t.layer == r.layer && t.kind == r.kind && y - under < 1);
                boolean missed = t.layer == b.layer[at] && t.kind == b.kind[at];
                do f.at(p[0], over += 0.02, p[2], RockField.KIND, t); while (t.layer == r.layer && t.kind == r.kind && over - y < 1);
                if (missed && t.layer == b.layer[at] && t.kind == b.kind[at] && over - under < 1.04) thin++;
                else wrong++;
            }
        }
        line("150 lines of 320 m, %d faces: %d points in another bed, %d in layers of less than a metre that may be missed", faces, wrong, thin);
        return wrong == 0 && faces > 60;
    }

    /**
     * Points a metre apart across borders of countries and lattices, and elsewhere: how often the layer changes, and how far the
     * height above a layer's base is from what the layer's plane says (a seam would be a step there).
     */
    private static boolean seams(RockHistory h, double step) {
        Random rnd = new Random(12);
        Rock a = new Rock(), b = new Rock();
        int[] changed = new int[2];
        double[] off = new double[2];
        int[] same = new int[2], steps = new int[2];
        int n = 9_000;
        int[] sizes = {8192, 1024, 20_480, 40_960, 81_920, 122_880};
        for (int i = 0; i < n; i++) {
            double[] p = spot(rnd, i);
            int size = sizes[i % 6];
            for (int in = 0; in < 2; in++) {
                double x = Math.floor(p[0] / size) * size + (in == 0 ? 0 : 0.37 * 1024);
                h.at(x - 0.5, p[1], p[2], RockField.KIND | RockField.PLANE, a);
                h.at(x + 0.5, p[1] + (in == 0 ? step : 0), p[2], RockField.KIND | RockField.PLANE, b);
                if (a.layer != b.layer) changed[in]++;
                else if (a.layer < 1000 && a.layered) {
                    double e = Math.abs(b.above - a.above - a.nx);
                    off[in] += e;
                    if (e > 0.1) steps[in]++;
                    same[in]++;
                }
            }
        }
        double noise = 4 * Math.sqrt(changed[0] + changed[1]);
        line("%d pairs across borders and as many elsewhere: %d and %d changes of layer; steps in a bed %.4f and %.4f m on average, %d and %d of them over 0.1 m", n, changed[0], changed[1], off[0] / same[0], off[1] / same[1], steps[0], steps[1]);
        return changed[0] - changed[1] <= noise && off[0] / same[0] < 1.5 * off[1] / same[1] + 1e-3 && steps[0] - steps[1] <= 4 * Math.sqrt(steps[0] + steps[1] + 1);
    }

    /** The pile a way back ended in, or the event whose rock it is. */
    private static long home(RockWalk w) {
        return w.in == null || w.in instanceof RockCover ? w.pile : w.in.id;
    }

    /** The same points with events looked for much further away. */
    private static boolean overlooked(RockHistory h, double less) {
        Random rnd = new Random(14);
        RockWalk a = new RockWalk(h), b = new RockWalk(h);
        int n = 0, other = 0;
        for (int i = 0; i < 400; i++) {
            double[] p = spot(rnd, i);
            RockEvent.Box box = new RockEvent.Box();
            RockEvent[] near = less == 0 ? h.events(p[0], p[2]) : h.gather(box.set(p[0], -13_000, p[2], p[0], 11_000, p[2]), less);
            RockEvent[] far = h.gather(box.set(p[0], -13_000, p[2], p[0], 11_000, p[2]), 100_000);
            for (int k = 0; k < 40; k++) {
                double y = -11_000 + 500 * k;
                RockHistory.walk(near, near.length, a.start(p[0], y, p[2], false));
                RockHistory.walk(far, far.length, b.start(p[0], y, p[2], false));
                n++;
                boolean was = other > 0;
                if (a.x != b.x || a.y != b.y || a.z != b.z || a.baked != b.baked || a.faultDistance != b.faultDistance || home(a) != home(b)) other++;
                if (other > 0 && !was && less == 0) {
                    java.util.List<RockEvent> extra = new java.util.ArrayList<>(Arrays.asList(far));
                    extra.removeIf(e -> Arrays.stream(near).anyMatch(o -> o.id == e.id && o.age == e.age));
                    for (RockEvent e : extra) line("overlooked at %.0f %.0f %.0f: %s %.1f %s", p[0], y, p[2], e.getClass().getSimpleName(), e.age, e instanceof RockSlip s ? s.cx + " " + s.cz + " half " + s.half + " reach " + s.reach + " ny " + s.ny : "");
                }
            }
        }
        line("%d points from 11 km below the sea to 9 km above: %d end elsewhere", n, other);
        return other == 0;
    }

    private static long busy() {
        return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
    }

    private static void cost(RockHistory h) {
        RockSection s = new RockSection();
        Rock r = new Rock();
        double sum = 0;
        for (double step : new double[]{1, 15}) {
            int n = 200;
            long[][] t = new long[4][n];
            for (int round = 0; round < 4; round++) {
                Random rnd = new Random(20 + round);
                for (int i = 0; i < n; i++) {
                    double[] p = spot(rnd, 1);
                    double x = Math.floor(p[0] / 240) * 240, y = Math.floor(p[1] / 480) * 240, z = Math.floor(p[2] / 240) * 240;
                    long t0 = busy();
                    h.at(x + 100, y, z + 100, RockField.KIND, r);   // (makes the country)
                    long t1 = busy();
                    h.section(x, y, z, step, RockField.KIND, s);
                    long t2 = busy();
                    h.section(x, y, z, step, RockField.KIND | RockField.PLANE | RockField.FAULT, s);
                    long t3 = busy();
                    h.at(x, y, z, RockField.JOINTS, r);
                    t[0][i] = t1 - t0;
                    t[1][i] = t2 - t1;
                    t[2][i] = t3 - t2;
                    t[3][i] = busy() - t3;
                    sum += s.hard[7] + r.hard;
                }
            }
            for (long[] q : t) Arrays.sort(q);
            line("cost, %2.0f m a block (processor time, middle and worst of 10 in 100): a new country %.0f / %.0f us; a section %.0f / %.0f us (limit 1500); with planes and faults %.0f / %.0f us (limit 4000); joints at a point %.0f / %.0f us%s",
                    step, t[0][n / 2] / 1e3, t[0][n * 9 / 10] / 1e3, t[1][n / 2] / 1e3, t[1][n * 9 / 10] / 1e3, t[2][n / 2] / 1e3, t[2][n * 9 / 10] / 1e3, t[3][n / 2] / 1e3, t[3][n * 9 / 10] / 1e3, sum == 0 ? " " : "");
        }
    }

    // ---- planted

    /** Right point by point, a little off by section. */
    private record Moved(RockHistory of, double by) implements RockField {
        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            of.at(x, y, z, parts, out);
        }

        @Override
        public void section(double x0, double y0, double z0, double step, int parts, RockSection out) {
            of.section(x0, y0 + by, z0, step, parts, out);
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }

    /** Points asked for a little too high ({@link Moved} does so with sections only). */
    private record Sunk(RockField of, double by) implements RockField {
        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            of.at(x, y + by, z, parts, out);
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }

    private static final class Remembers implements RockField {
        private final RockField of;
        private volatile double last;

        Remembers(RockField of) {
            this.of = of;
        }

        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            of.at(x, y + 1e-6 * last, z, parts, out);
            last = x;
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }

    private record Further(RockField of) implements RockField {
        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            of.at(x, y, z, parts, out);
            for (int s = 0; s < 3; s++) out.jointDistance[s] *= 1.05f;
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }
}
