package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.weather.WeatherModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Self-checking test (run its main; the argument is {@code src/test/resources/snow17/ex1_HHWM8IU.csv}) of the snowpack:
 * SNOW-17 against the numbers NOAA-OWP/snow17 publishes for its example, the weather of the past against the weather model
 * itself, snow stepped hour by hour against snow reckoned from the past, saving, and the rules for single columns.
 */
public class SnowpackCheck {
    static int fails = 0;

    static void ok(boolean b, String m) {
        System.out.println((b ? "PASS " : "FAIL ") + m);
        if (!b) fails++;
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) port(Path.of(args[0]));
        WeatherModel m = new WeatherModel(4940325895194806924L);
        past(m);
        joins(m);
        fallen(m);
        columns(m);
        settles();
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    private static final int[] JULDAY = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};

    /** The driver's day number since 21 March. */
    private static int idn(int year, int month, int day) {
        int kda = JULDAY[month - 1] + day, nda = 365;
        if (year % 4 == 0 && month >= 3) {
            kda++;
            nda++;
        }
        int i0 = JULDAY[2] + 21, i1 = JULDAY[month - 1] + day;
        return kda >= i0 ? i1 - i0 : nda - (i0 - i1);
    }

    private static void port(Path file) throws Exception {
        List<String> l = Files.readAllLines(file);
        Map<String, Float> q = new HashMap<>();
        for (String w : l.get(1).split(" ")) {
            int e = w.indexOf('=');
            if (e > 0) q.put(w.substring(0, e), Float.parseFloat(w.substring(e + 1)));
        }
        Snow17.Params p = new Snow17.Params();
        p.alat = q.get("latitude");
        p.scf = q.get("scf");
        p.mfmax = q.get("mfmax");
        p.mfmin = q.get("mfmin");
        p.uadj = q.get("uadj");
        p.si = q.get("si");
        p.pxtemp = q.get("pxtemp");
        p.nmf = q.get("nmf");
        p.tipm = q.get("tipm");
        p.mbase = q.get("mbase");
        p.plwhc = q.get("plwhc");
        p.daygm = q.get("daygm");
        for (int k = 0; k < 11; k++) p.adc[k] = q.get("adc" + (k + 1));
        p.pa = Snow17.pressure(q.get("elev"));
        p.forStep(24);
        Snow17.State s = new Snow17.State();
        double worst = 0, swe = 0, depth = 0, melt = 0;
        int n = 0, same = 0, all = 0;
        for (String line : l) {
            if (line.startsWith("#")) continue;
            String[] w = line.split(",");
            float ta = Float.parseFloat(w[4]);
            // the example's driver never sets the last step's temperature: the change over the step is the temperature
            Snow17.step(s, p, ta, Float.parseFloat(w[3]) * 86400f,
                    idn(Integer.parseInt(w[0]), Integer.parseInt(w[1]), Integer.parseInt(w[2])), ta, 1f);
            float[] v = {s.we, s.neghs, s.liqw, s.tindex, s.accmax, s.sb, s.sbaesc, s.sbws, s.storge, s.aeadj, s.exlag[0],
                    s.exlag[1], s.sndpt, s.sntmp};
            for (int k = 0; k < v.length; k++) {
                float o = Float.parseFloat(w[5 + k]);
                all++;
                if (o == v[k] || Float.isNaN(o) && Float.isNaN(v[k])) same++;
                else worst = Math.max(worst, Math.abs(o - v[k]) / Math.max(1f, Math.abs(o)));
            }
            swe = Math.max(swe, Math.abs(Double.parseDouble(w[19]) - s.twe));
            depth = Math.max(depth, Math.abs(Double.parseDouble(w[20]) - s.sndpt / 100));
            melt = Math.max(melt, Math.abs(Double.parseDouble(w[21]) - s.rm));
            n++;
        }
        ok(worst < 5e-6 && swe < 6e-4 && depth < 6e-4 && melt < 6e-4, String.format(Locale.ROOT,
                "SNOW-17 as published over %d days: %d of %d states to the last bit, worst %.1e; water %.4f mm, depth %.4f m, melt %.4f mm",
                n, same, all, worst, swe, depth, melt));
    }

    private static void past(WeatherModel m) {
        Random r = new Random(5);
        double rain = 0, temp = 0;
        float[] out = new float[4];
        for (int q = 0; q < 20000; q++) {
            double x = r.nextInt(8_000_000) - 4e6, z = r.nextInt(8_000_000) - 4e6, t = r.nextDouble() * 4e6, doy = r.nextDouble() * 365;
            float p = 100 + r.nextFloat() * 3000, h = r.nextFloat() * 3000, c = r.nextFloat() * 40 - 12, sd = r.nextFloat() * 1400, cv = r.nextFloat() * 120;
            float day = r.nextFloat() * 2 - 1;
            WeatherModel.Sample s = m.forcing(x, z, t, p, c, h, 0f, Float.NaN, day, sd, cv, doy).sample();
            m.past(WeatherModel.place(x, z, p, c, h, sd, cv), t, SolarTime.dayPhaseAt(day, x), doy, out);
            rain = Math.max(rain, Math.abs(out[0] - s.rain()));
            temp = Math.max(temp, Math.abs(out[1] - s.tempAnomaly()));
        }
        ok(rain < 1e-6 && temp < 1e-4, String.format(Locale.ROOT, "the weather of the past is the weather model's: rain level %.1e, temperature %.1e K", rain, temp));
    }

    private static SnowTime at(long hours) {
        return SnowTime.of(hours * 1000.0, hours * 1000, hours * 1000);
    }

    private static void joins(WeatherModel m) {
        // {annual mean at 1000 m, rain mm, BIO4, BIO15}
        float[][] climates = {{2f, 1500f, 700f, 40f}, {-3f, 600f, 1200f, 50f}, {6f, 2200f, 550f, 60f}, {-9f, 400f, 1300f, 70f}};
        double worst = 0, worstSave = 0, fell = 0, most = 0;
        boolean told = true;
        boolean read = true;
        String where = "";
        for (int c = 0; c < climates.length; c++) {
            float[] q = climates[c];
            WeatherModel.Place p = WeatherModel.place(1e6 * c, -4e5 * c, q[1], q[0], 1000f, q[2], q[3]);
            SnowNode seen = new SnowNode(c, 0, p);
            long h0 = (365 + 280) * 24L;   // the second October
            for (long h = h0; h < h0 + 300 * 24L; h++) {
                SnowNode.View v = seen.bring(m, at(h), 0, 30, null);
                if ((h - h0) % (24 * 25) == 24 * 20) {
                    SnowNode.View f = new SnowNode(c, 0, p).bring(m, at(h), 0, 30, null);
                    for (int k = 0; k < v.depth().length; k++) {
                        // in snow layers, or eighths of the depth where that is more
                        double d = Math.abs(v.depth()[k] - f.depth()[k]) / Math.max(0.125, v.depth()[k] / 8);
                        if (d > worst) {
                            worst = d;
                            where = String.format(Locale.ROOT, "climate %d, day %d, %d m, %.2f m against %.2f m", c, (h - h0) / 24,
                                    k / SnowBand.KINDS * 100, v.depth()[k], f.depth()[k]);
                        }
                    }
                    for (int k = 0; k < v.n(); k++) {
                        fell = Math.max(fell, Math.abs(v.fallen()[k] - f.fallen()[k]) / Math.max(200, f.fallen()[k]));
                        most = Math.max(most, v.fallen()[k]);
                    }
                    told &= v.winter() == f.winter();
                    SnowNode back = new SnowNode(c, 0, p);
                    read &= back.unpack(seen.pack());
                    SnowNode.View b = back.bring(m, at(h + 1), 0, 30, null), a = seen.bring(m, at(h + 1), 0, 30, null);
                    h++;
                    for (int k = 0; k < a.depth().length; k++) worstSave = Math.max(worstSave, Math.abs(a.depth()[k] - b.depth()[k]));
                    for (int k = 0; k < a.n(); k++) worstSave = Math.max(worstSave, Math.abs(a.fallen()[k] - b.fallen()[k]));
                    told &= a.winter() == b.winter();
                }
            }
        }
        ok(worst < 1, String.format(Locale.ROOT, "land lived in and land just reckoned: at most %.2f of a layer (or of an eighth of the depth) apart: %s", worst, where));
        ok(told && fell < 0.1 && most > 200, String.format(Locale.ROOT, "what fell since the summer is told alike: at most %.1f %% apart, up to %.0f mm", 100 * fell, most));
        ok(read && worstSave < 0.002, String.format(Locale.ROOT, "saved and read back: %.5f m", worstSave));
    }

    /** The count of what fell: it begins anew once a year, on the same day for land lived in and land just reckoned. */
    private static void fallen(WeatherModel m) {
        WeatherModel.Place p = WeatherModel.place(0, 0, 1500f, -2f, 1000f, 700f, 40f);
        SnowNode n = new SnowNode(0, 0, p);
        int anew = 0;
        float last = 0, before = 0, apart = 0;
        int winter = 0;
        boolean alike = true;
        for (long h = (365 + 100) * 24L; h < (365 + 480) * 24L; h += 5) {
            SnowNode.View v = n.bring(m, at(h), 20, 24, null);
            if (last > 0 && (v.fallen()[4] < last || v.winter() != winter)) {
                anew++;
                before = last;
                alike &= v.fallen()[4] < last && v.winter() == winter + 1;
            }
            if (h % 24 == 0) {
                SnowNode.View f = new SnowNode(0, 0, p).bring(m, at(h), 20, 24, null);
                alike &= f.winter() == v.winter();
                apart = Math.max(apart, Math.abs(f.fallen()[4] - v.fallen()[4]) / Math.max(200, f.fallen()[4]));
            }
            last = v.fallen()[4];
            winter = v.winter();
        }
        ok(anew == 1 && alike && apart < 0.1 && before > 200, String.format(Locale.ROOT,
                "the count begins anew once a year (%d), after %.0f mm, on land just reckoned too (at most %.1f %% apart)", anew, before, 100 * apart));
        SnowNode.Saved s = n.pack();
        SnowNode old = new SnowNode(0, 0, p);
        int five = 5;   // a world of preview 38 ends before the count: five bands and the winter's number
        boolean read = old.unpack(new SnowNode.Saved(0, 0, s.hour(), java.util.Arrays.copyOf(s.state(), s.state().length - five - 1)));
        SnowNode.View a = n.view(), b = old.view();
        SnowField f = SnowField.blend(new SnowNode.View[]{a}, new double[]{1}, 20, 24), g = SnowField.blend(new SnowNode.View[]{b}, new double[]{1}, 20, 24);
        ok(read && b.fallen()[2] < 0 && java.util.Arrays.equals(a.depth(), b.depth()) && f.fell(g, 2200) == -1 && g.fell(f, 2200) == -1 && f.fell(f, 2200) == 0,
                "a point saved by preview 38 reads, and says that it does not know what fell");
        int[] v = f.pack(), w = new int[1 + (5 * 13 + 1) / 2];
        w[0] = v[0];
        for (int k = 0; k < 5; k++) for (int c = 0; c < 13; c++) {
            int x = v[1 + (14 * k + c) / 2] >>> ((14 * k + c) % 2 * 16) & 0xffff, at = 13 * k + c;
            w[1 + at / 2] |= x << at % 2 * 16;
        }
        SnowField h = SnowField.unpack(w);
        ok(h != null && h.equals(g), "so does a chunk of it");
    }

    private static void columns(WeatherModel m) {
        Random r = new Random(9);
        boolean mean = true, share = true;
        for (int q = 0; q < 200; q++) {
            float depth = r.nextFloat() * 2f, cover = 0.05f + 0.95f * r.nextFloat();
            double sum = 0;
            int with = 0, n = 4000;
            for (int k = 0; k < n; k++) {
                float d = SnowField.ranked(depth, cover, false, (k + 0.5f) / n);
                sum += d / n;
                if (d > 0f) with++;
            }
            mean &= Math.abs(sum - depth) < 0.01 * depth + 1e-4;
            share &= Math.abs(with / (double) n - cover) < 0.01;
        }
        ok(mean, "the columns of a patch hold the snow the model has for it");
        ok(share, "and cover the share of the ground it says");
        int[] hist = new int[10];
        SnowLie flat = new SnowLie(new byte[SnowLie.BYTES]);
        for (int x = 0; x < 1000; x++) for (int z = 0; z < 1000; z++) hist[Math.min(9, (int) (10 * flat.rank(x, z, x & 15, z & 15)))]++;
        double off = 0;
        for (int h : hist) off = Math.max(off, Math.abs(h / 1e5 - 1));
        ok(off < 0.12, String.format(Locale.ROOT, "ranks lie evenly in 0..1 on flat ground (a tenth is at most %.0f %% off)", off * 100));
        hist = new int[10];
        double near = 0, by = 0;
        for (int x = 0; x < 1000; x++) for (int z = 0; z < 1000; z++) {
            float b = SnowLie.bough(x, z);
            hist[Math.min(9, (int) (10 * b))]++;
            near += Math.abs(b - SnowLie.bough(x + 1, z));
            by += Math.abs(b - SnowLie.bough(x + 7, z));
        }
        off = 0;
        for (int h : hist) off = Math.max(off, Math.abs(h / 1e5 - 1));
        ok(off < 0.12 && near < 0.5 * by, String.format(Locale.ROOT, "ranks of boughs too (at most %.0f %% off), and neighbours are alike: %.2f apart, %.2f seven blocks away",
                off * 100, near / 1e6, by / 1e6));
        SnowNode node = new SnowNode(0, 0, WeatherModel.place(0, 0, 1500f, 2f, 1000f, 700f, 40f));
        SnowNode.View v = node.bring(m, at((365 + 45) * 24L), 0, 25, null);
        SnowField f = SnowField.blend(new SnowNode.View[]{v}, new double[]{1}, 0, 25);
        ok(f.equals(SnowField.unpack(f.pack())) && f.differs(SnowField.unpack(f.pack())) == 0f, "a chunk's field reads back as it was");
        ok(f.over(3, 10).equals(SnowField.blend(new SnowNode.View[]{v}, new double[]{1}, 3, 12)), "and over fewer heights");
        ok(SnowField.unpack(new int[]{7, 1, 2}) == null && SnowField.unpack(new int[0]) == null, "a damaged one is refused");
    }

    /** Snow over the single blocks of the ground. */
    private static void settles() {
        SnowShape flat = SnowShape.of((x, z) -> 70 << 2 | SnowShape.LAND, 0, 0, 0);
        ok(Math.abs(flat.depth(1f, 5, 9) - 1f) < 0.01f && flat.most(5, 9) == 16, "snow lies on flat ground as deep as it fell");
        // a block that stands out, a step, a wall
        SnowShape.Grounds g = (x, z) -> x == 4 && z == 4 ? 71 << 2 | SnowShape.LAND : x >= 11 ? 71 << 2 | SnowShape.LAND : 70 << 2 | SnowShape.LAND;
        SnowShape s = SnowShape.of(g, 0, 0, 0);
        int most = 0;
        for (int x = 1; x < 15; x++) most = Math.max(most, Math.abs(top(s, g, x + 1, 4) - top(s, g, x, 4)));
        ok(most <= 3 && top(s, g, 4, 4) - top(s, g, 3, 4) <= 2, "eight layers bury a block that stands out (" + (top(s, g, 4, 4) - top(s, g, 3, 4))
                + " above) and run up a step (at most " + most + " layers from column to column)");
        java.util.Random r = new java.util.Random(4);
        float[] p = new float[12];
        for (int k = 0; k < 12; k++) p[k] = r.nextFloat() * 6.28f;
        SnowShape.Grounds hills = (x, z) -> {
            double h = 70;
            for (int k = 0; k < 4; k++) h += 0.7 * Math.sin((x * Math.cos(k) + z * Math.sin(k)) / (4 + 3 * k) + p[k]);
            return (int) Math.floor(h) << 2 | (x == 40 && z > 30 ? SnowShape.BUILT : SnowShape.LAND);
        };
        double sum = 0;
        int n = 0, unlike = 0;
        for (int c = 0; c < 64; c++) {
            SnowShape a = SnowShape.of(hills, 16 * (c & 7), 16 * (c >> 3), 0.6), b = SnowShape.of(hills, 16 * (c & 7) + 5, 16 * (c >> 3) + 7, 0.6);
            for (int q = 0; q < 256; q++) {
                int dx = q & 15, dz = q >> 4;
                sum += a.depth(1f, dx, dz);
                n++;
                if (dx >= 5 && dz >= 7 && (a.depth(1f, dx, dz) != b.depth(1f, dx - 5, dz - 7) || a.most(dx, dz) != b.most(dx - 5, dz - 7))) unlike++;
            }
        }
        ok(unlike == 0, "a column's share is the same whichever piece of land it is worked out with");
        ok(Math.abs(sum / n - 1) < 0.05, String.format("and hills keep their mean depth (%.3f of it)", sum / n));
        java.io.PrintStream out = System.out;   // the edge of steep ground wanders with the surface rules' noise, which wants the game's registries
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.setOut(out);
        walked("a village on hills", (x, z) -> {
            int y = hills.at(x, z) >> 2;
            boolean house = (x & 31) > 12 && (x & 31) < 20 && (z & 15) > 4 && (z & 15) < 11;
            return house ? y + 6 << 2 | SnowShape.BUILT : y << 2 | ((x & 31) == 4 || (x & 31) == 5 || (z & 63) == 30 ? SnowShape.BUILT : SnowShape.LAND);
        });
        walked("a forest on hills", (x, z) -> {
            int y = hills.at(x, z) >> 2, tree = (x * 73 + z * 151 & 127);
            return tree == 7 ? y + 14 << 2 | SnowShape.NONE : y << 2 | (tree == 50 ? SnowShape.TAKEN : SnowShape.LAND);
        });
        // a boulder three blocks high on flat ground, the wind blowing to +X
        SnowShape.Grounds stone = (x, z) -> (x >= 6 && x <= 7 && z >= 6 && z <= 7 ? 73 : 70) << 2 | SnowShape.LAND;
        SnowShape b = SnowShape.of(stone, 0, 0, 0);
        int before = SnowField.layers(b.depth(0.7f, 5, 6), 16), behind = SnowField.layers(b.depth(0.7f, 8, 6), 16);
        ok(b.holds(5, 6) && b.holds(8, 7) && b.holds(4, 5) && behind >= before + 3 && before >= 3,
                "a boulder is no cliff: snow lies against it, drifted up behind (" + before + " layers before it, " + behind + " behind)");
        // a terrace six blocks high, its wall at x = 7; then the same edge without a wall
        int[] on = new int[2];
        for (int wall = 0; wall < 2; wall++) {
            int edge = wall;
            SnowShape t = SnowShape.of((x, z) -> x < 7 ? 76 << 2 | SnowShape.LAND : x > 7 ? 70 << 2 | SnowShape.LAND : 76 << 2 | (edge == 1 ? SnowShape.BUILT : SnowShape.LAND), 0, 0, 0);
            for (int x = 4; x <= 10; x++) if (x != 7 && t.holds(x, 8)) on[wall]++;
        }
        ok(on[1] == 6 && on[0] < 4, "snow lies up to the wall of a terrace and at its foot (" + on[1] + " of 6 columns), and not at the edge of a cliff (" + on[0] + ")");
        SnowShape turf = SnowShape.of((x, z) -> {
            int far = Math.max(Math.abs(x - 8), Math.abs(z - 8));
            return far < 5 ? 80 << 2 | SnowShape.LAND : far == 5 ? 79 << 2 | SnowShape.BUILT : 70 << 2 | SnowShape.LAND;
        }, 0, 0, 0);
        int open = 0;
        for (int x = 4; x <= 12; x++) for (int z = 4; z <= 12; z++) if (!turf.holds(x, z)) open++;
        ok(open == 0, "a roof of turf is white up to its eaves: " + open + " of 81 columns bare");
        // a mountainside that grows steeper: where one can walk up the ground, one can walk up the snow
        SnowShape.Grounds side = (x, z) -> (int) Math.floor(70 + 0.012 * x * x + 1.5 * Math.sin(x / 3.0 + z / 2.0) + 0.6 * Math.sin(z)) << 2 | SnowShape.LAND;
        int walked = 0, shut = 0, bare = 0;
        for (int c = 0; c < 4; c++) {
            SnowShape a = SnowShape.of(side, 16 * c, 0, 0);
            for (int q = 0; q < 256; q++) {
                int dx = q & 15, dz = q >> 4;
                if (!a.holds(dx, dz)) bare++;
                if (dx == 15 || Math.abs(side.at(16 * c + dx, dz) - side.at(16 * c + dx + 1, dz)) > 7) continue;
                walked++;
                if (Math.abs(up(a, side, 16 * c, dx, dz) - up(a, side, 16 * c, dx + 1, dz)) > 10) shut++;
            }
        }
        ok(bare > 100 && walked > 300 && shut == 0, "snow on a mountainside shuts none of " + walked + " steps that were walked before (" + shut + "), " + bare + " columns are too steep for it");
    }

    /** From a bare path, from the thin snow at a wall and from that at a trunk one walks up all the way one could before. */
    private static void walked(String where, SnowShape.Grounds g) {
        int[][] stands = new int[128][128];
        for (int c = 0; c < 64; c++) {
            SnowShape a = SnowShape.of(g, 16 * (c & 7), 16 * (c >> 3), 0.6);
            for (int q = 0; q < 256; q++) {
                int x = 16 * (c & 7) + (q & 15), z = 16 * (c >> 3) + (q >> 4), v = g.at(x, z);
                int l = SnowField.layers(a.depth(1.2f, q & 15, q >> 4), a.most(q & 15, q >> 4));
                boolean wall = false, trunk = false;
                for (int k = 0; k < 4; k++) {
                    int w = g.at(x + (k == 0 ? 1 : k == 1 ? -1 : 0), z + (k == 2 ? 1 : k == 3 ? -1 : 0));
                    wall |= (w & 3) == SnowShape.BUILT && w >> 2 > v >> 2;
                    trunk |= (w & 3) == SnowShape.NONE || (w & 3) == SnowShape.TAKEN && w >> 2 == v >> 2;
                }
                // in sixteenths; the game's snow bears one a layer lower than it looks, and a path is a sixteenth lower than a block
                stands[x][z] = 16 * (v >> 2) + ((v & 3) == SnowShape.BUILT ? -1 : 2 * Math.max(0, (wall ? Math.min(1, l) : trunk ? Math.min(2, l) : l) - 1));
            }
        }
        int steps = 0, shut = 0, deep = 0;
        for (int x = 0; x < 127; x++) for (int z = 0; z < 127; z++) for (int k = 0; k < 2; k++) {
            int u = g.at(x, z), v = g.at(x + 1 - k, z + k);
            if (Math.abs((u >> 2) - (v >> 2)) > 1 || (u & 3) == SnowShape.TAKEN || (v & 3) == SnowShape.TAKEN) continue;
            steps++;
            if (Math.abs(stands[x][z] - stands[x + 1 - k][z + k]) > 20) shut++;
            if (stands[x][z] - 16 * (u >> 2) >= 12) deep++;
        }
        ok(steps > 20000 && shut == 0 && deep > 5000, where + " in deep snow: " + shut + " of " + steps + " steps are shut (" + deep + " in seven layers and more)");
    }

    /** The height one stands at, in eighths of a block. */
    private static int up(SnowShape s, SnowShape.Grounds g, int x0, int dx, int dz) {
        int l = s.holds(dx, dz) ? SnowField.layers(s.depth(1f, dx, dz), s.most(dx, dz)) : 0;
        return 8 * (g.at(x0 + dx, dz) >> 2) + Math.max(0, l - 1);
    }

    private static int top(SnowShape s, SnowShape.Grounds g, int x, int z) {
        return 8 * (g.at(x, z) >> 2) + SnowField.layers(s.depth(1f, x, z), 16);
    }
}
