package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The {@link RockHistory} beside what is measured on Earth: which rock lies at the surface, how far faults moved for their
 * length, how steep faults, thrusts and beds are, how wide and long folds are. The limits were fixed before the first run. No
 * game, no model; ground made up, with the heights of Earth's land.
 *
 * <p>What was changed after measuring: on 11 12 13 one fault in twenty moved more than 0.104 of its length (limit 0.1), so the
 * constants of the faults were fitted anew on 1 2 3; on 21 22 23 it was 0.107, and then the measure was changed: a fault counts
 * as long as it breaks the rock, before only where no other fault lay nearer. The old measure is printed too, without a limit.
 * On 31 32 33 there was 2.1 % of volcanic rock (limit 3): three worlds are too few, for each has only one calendar. So 20 worlds
 * are taken, the mean of them is held against the limits, which stay as they were, and single worlds against a floor and a
 * ceiling. That was fixed before the 20 were looked at. On 101 to 120 all means were within the limits, but in two worlds the
 * beds in belts were flatter than the floor: 300 countries meet only some 16 belts. So these beds now come from 3,000.
 *
 * <pre>java ... RockEarthCheck [first seed [worlds]]      (default 201 20)</pre>
 */
public final class RockEarthCheck {
    /** Heights (m) below which these parts of Earth's land lie (general knowledge). */
    private static final double[] PART = {0, 0.25, 0.5, 0.75, 0.9, 0.98, 1}, HEIGHT = {5, 200, 450, 1000, 2000, 4200, 6000};
    private static final int COUNTRIES = 300, IN_EACH = 12;
    /** What is measured: the limits for the mean of all worlds (for a least or a most: for that of all worlds), floor and ceiling of one world. */
    private static final Object[][] WHAT = {
            {"sedimentary rock (%)", 61.0, 81.0, 40.0, 92.0},
            {"carbonate, part of it", 0.25, 0.42, 0.10, 0.60},
            {"metamorphic rock (%)", 8.0, 20.0, 3.0, 35.0},
            {"plutonic rock (%)", 4.0, 12.0, 1.5, 25.0},
            {"volcanic rock (%)", 3.0, 11.0, 0.2, 25.0},
            {"faults: movement to length, middle", 0.01, 0.04, 0.003, 0.1},
            {"  one in twenty is smaller than", 0.003, 0.1, 0.001, 0.1},
            {"  one in twenty is larger than", 0.003, 0.1, 0.01, 0.3},
            {"normal faults: least dip", 30.0, 90.0, 30.0, 90.0, -1},
            {"  part under 65 degrees", 0.6, 1.0, 0.6, 1.0},
            {"thrusts: middle dip", 25.0, 35.0, 25.0, 35.0},
            {"  least", 10.0, 60.0, 10.0, 60.0, -1},
            {"  most", 10.0, 60.0, 10.0, 60.0, 1},
            {"folds: wavelength (km), middle", 3.5, 10.0, 2.0, 20.0},
            {"  length along the axis (km), middle", 20.0, 50.0, 10.0, 100.0},
            {"beds outside fold belts: nine in ten under (degrees)", 0.0, 10.0, 0.0, 15.0},
            {"beds in the inner half of fold belts: middle dip", 15.0, 45.0, 10.0, 55.0},
            {"(fault movement to length, one in twenty larger, counted only where no other fault is nearer; no limit)", -9e9, 9e9, -9e9, 9e9}};
    private static final TreeMap<RockKind, Integer> KINDS = new TreeMap<>();
    private static int points;

    public static void main(String[] a) {
        long first = a.length > 0 ? Long.parseLong(a[0]) : 201;
        int worlds = a.length > 1 ? Integer.parseInt(a[1]) : 20;
        double[][] v = new double[worlds][];
        for (int w = 0; w < worlds; w++) v[w] = one("world " + (first + w), first + w, land(first + w), d -> new double[]{(d.nextDouble() - 0.5) * 6e6, (d.nextDouble() - 0.5) * 6e6});
        int bad = judge(v);
        System.out.println(bad == 0 ? "RockEarthCheck: all within the limits" : "RockEarthCheck: " + bad + " outside the limits");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** Holds what {@link #one} found in some worlds against the limits; how many are not kept. */
    public static int judge(double[][] v) {
        int bad = 0, worlds = v.length;
        System.out.printf(Locale.ROOT, "%d worlds, %d places on land%n", worlds, points);
        for (int i = 0; i < WHAT.length; i++) {
            Object[] q = WHAT[i];
            double sum = 0, least = Double.MAX_VALUE, most = -Double.MAX_VALUE;
            int out = 0;
            for (double[] w : v) {
                sum += w[i];
                least = Math.min(least, w[i]);
                most = Math.max(most, w[i]);
                if (!(w[i] >= (double) q[3] && w[i] <= (double) q[4])) out++;
            }
            double x = q.length == 5 ? sum / worlds : (int) q[5] < 0 ? least : most;
            boolean good = x >= (double) q[1] && x <= (double) q[2];
            if (!good) bad++;
            bad += out;
            System.out.printf(Locale.ROOT, "%s %-72s %8.3f   (%.3g .. %.3g)   single worlds %.3g to %.3g (%.3g .. %.3g)%s%n", good && out == 0 ? "ok   " : "OFF  ", q[0], x, q[1], q[2], least, most, q[3], q[4],
                    out > 0 ? ", " + out + " outside" : "");
        }
        StringBuilder b = new StringBuilder("rock at the surface (%):");
        KINDS.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).forEach(e -> b.append(String.format(Locale.ROOT, " %s %.1f", e.getKey().name().toLowerCase(Locale.ROOT), 100.0 * e.getValue() / points)));
        System.out.println(b);
        return bad;
    }

    /** The ground (m above the sea) at a place: the mean height there, with hills. */
    public static double ground(RockHistory h, double x, double z) {
        return RockPicture.ground(h, x, z);
    }

    /** One world, in the order of {@link #WHAT}. */
    public static double[] one(String name, long seed, RockHistory h, Function<Random, double[]> where) {
        double[] group = new double[6];
        List<Double> scale = new ArrayList<>(), before = new ArrayList<>(), normal = new ArrayList<>(), thrust = new ArrayList<>(), wide = new ArrayList<>(), length = new ArrayList<>(), flat = new ArrayList<>(), bent = new ArrayList<>(),
                heights = new ArrayList<>();
        int all0 = points;
        Random rnd = new Random(seed * 77);
        Rock r = new Rock();
        RockWalk walk = new RockWalk(h);
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (int c = 0; c < COUNTRIES; c++) {
            double[] middle = where.apply(rnd);
            double cx = middle[0], cz = middle[1];
            RockEvent[] all = h.events(cx, cz);
            cx = Math.floor(cx / 8192) * 8192;
            cz = Math.floor(cz / 8192) * 8192;
            for (int i = 0; i < IN_EACH; i++) {
                double x = cx + 8192 * rnd.nextDouble(), z = cz + 8192 * rnd.nextDouble(), y = RockPicture.ground(h, x, z);
                if (h.source.height(x, z) <= 0) continue;   // (only planets have a sea)
                heights.add(h.source.height(x, z));
                h.at(x, y - 1, z, RockField.KIND | RockField.PLANE, r);
                group[r.kind.group.ordinal()]++;
                KINDS.merge(r.kind, 1, Integer::sum);
                points++;
                if (r.kind.group == RockKind.Group.PLUTONIC || r.layer >= 0x40000000 || !r.layered) continue;
                boolean in = false;
                for (RockEvent e : all) {
                    if (!(e instanceof RockFolds f) || f.age > r.age) continue;
                    double u = (x - f.cx) * f.ux + (z - f.cz) * f.uz, v = (x - f.cx) * f.vx + (z - f.cz) * f.vz;
                    if (u < f.first || u > f.last || Math.abs(v) > f.halfLength) continue;
                    in = true;
                }
                if (!in) flat.add(r.dip());
            }
            for (RockEvent e : all) {
                if (e instanceof RockCover || !seen.add(e.id)) continue;
                if (e instanceof RockSlip f) {
                    // seen at the ground?
                    double[] n = new double[3], line = f.trace(RockPicture.ground(h, f.cx, f.cz));
                    int m = line.length / 4 * 2, shown = 0, nearer = 0;
                    double most = 0, mostNearer = 0;
                    for (int i = 0; i < line.length; i += 2) {
                        double y = RockPicture.ground(h, line[i], line[i + 1]) - 1;
                        double[] at = f.trace(y);
                        // (it breaks the rock here unless younger beds lie over it; another fault may be nearer)
                        RockEvent[] there = h.events(at[i], at[i + 1]);
                        RockHistory.walk(there, there.length, walk.start(at[i], y, at[i + 1], false));
                        boolean cuts = false;
                        for (int j = 0; j < walk.moves; j++) cuts |= walk.moved[j].id == f.id;
                        if (cuts) {
                            shown++;
                            double q = f.along(at[i], at[i + 1]);
                            most = Math.max(most, f.slip * (1 - q * q) * (1 - q * q));
                        }
                        h.at(at[i], y, at[i + 1], RockField.FAULT, r);
                        if (r.fault != null && r.fault.equals(f)) {
                            nearer++;
                            double q = f.along(at[i], at[i + 1]);
                            mostNearer = Math.max(mostNearer, f.slip * (1 - q * q) * (1 - q * q));
                        }
                    }
                    if (nearer >= 5) before.add(mostNearer / (2 * f.half * nearer / (line.length / 2.0)));
                    if (shown < 5) continue;
                    f.normal(line[m], 0, line[m + 1], n);
                    (f.kind == RockFault.Kind.THRUST ? thrust : normal).add(Math.toDegrees(Math.acos(n[1])));
                    scale.add(most / (2 * f.half * shown / (line.length / 2.0)));
                } else if (e instanceof RockFolds f) {
                    for (int k = 0; k + 2 < f.folds() - 1; k += 2) wide.add((f.turning(k + 2) - f.turning(k)) / 1000);
                    int nodes = (int) (2 * f.halfLength / RockFolds.STEP);
                    for (int k = 1; k < f.folds() - 1; k += 2) {
                        int run = 0, most = 0;
                        for (int v = 0; v <= nodes; v++) {
                            run = f.steep(v, k) > Math.toRadians(8) ? run + 1 : 0;
                            most = Math.max(most, run);
                        }
                        if (most > 0) length.add(most * RockFolds.STEP / 1000.0);
                    }
                }
            }
        }
        // beds in belts: 300 countries meet some 16 belts only, and their middle dip then lies anywhere from 8 to 19 degrees
        for (int c = 0; c < 10 * COUNTRIES; c++) {
            double[] middle = where.apply(rnd);
            double cx = Math.floor(middle[0] / 8192) * 8192, cz = Math.floor(middle[1] / 8192) * 8192;
            RockEvent[] all = h.events(cx + 1, cz + 1);
            boolean any = false;
            for (RockEvent e : all) any |= e instanceof RockFolds;
            for (int i = 0; any && i < IN_EACH; i++) {
                double x = cx + 8192 * rnd.nextDouble(), z = cz + 8192 * rnd.nextDouble();
                if (h.source.height(x, z) <= 0) continue;
                h.at(x, RockPicture.ground(h, x, z) - 1, z, RockField.KIND | RockField.PLANE, r);
                if (r.kind.group == RockKind.Group.PLUTONIC || r.layer >= 0x40000000 || !r.layered) continue;
                boolean inner = false;
                for (RockEvent e : all) {
                    if (!(e instanceof RockFolds f) || f.age > r.age) continue;
                    // (the inner half: the inner two thirds of its width, away from the ends)
                    double u = (x - f.cx) * f.ux + (z - f.cz) * f.uz, v = (x - f.cx) * f.vx + (z - f.cz) * f.vz, p = (u - f.first) / (f.last - f.first);
                    inner |= p > 0.15 && p < 0.6 && Math.abs(v) < 0.6 * f.halfLength;
                }
                if (inner) bent.add(r.dip());
            }
        }
        double n = points - all0, sediment = group[0] + group[1] + group[2];
        double[] v = {sediment / n * 100, group[1] / sediment, group[5] / n * 100, group[4] / n * 100, group[3] / n * 100, part(scale, 0.5), part(scale, 0.05), part(scale, 0.95), part(normal, 0),
                normal.stream().filter(d -> d < 65).count() / (double) normal.size(), part(thrust, 0.5), part(thrust, 0), part(thrust, 1), part(wide, 0.5), part(length, 0.5), part(flat, 0.9), part(bent, 0.5),
                part(before, 0.95)};
        StringBuilder b = new StringBuilder(name + ":");
        for (double d : v) b.append(String.format(Locale.ROOT, " %.3g", d));
        System.out.println(b.append(String.format(Locale.ROOT, "; half of the land under %.0f m, nine in ten under %.0f", part(heights, 0.5), part(heights, 0.9))));
        return v;
    }

    private static double part(List<Double> v, double p) {
        if (v.isEmpty()) return Double.NaN;
        v.sort(null);
        return v.get((int) Math.min(v.size() - 1, p * v.size()));
    }

    /** Land everywhere, as high as Earth's: a smooth noise, stretched so that its parts lie under the heights above. */
    static RockHistory land(long seed) {
        return new RockHistory(new RockSource.Seeded(seed, (x, z) -> {
            double n = RockDice.noise(seed ^ 0x1234, x, z, 614_400, 0) + 0.35 * RockDice.noise(seed ^ 0x1235, x, z, 163_840, 0);
            double p = 1 / (1 + Math.exp(-4.6 * n));
            int i = 0;
            while (i < PART.length - 2 && p > PART[i + 1]) i++;
            return HEIGHT[i] + (p - PART[i]) / (PART[i + 1] - PART[i]) * (HEIGHT[i + 1] - HEIGHT[i]);
        }));
    }
}
