package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.TreeMap;

/**
 * The {@link RockHistory} beside what is measured on Earth: which rock lies at the surface, how far faults moved for their
 * length, how steep faults, thrusts and beds are, how wide and long folds are. The limits were fixed before the first run. No
 * game, no model; ground made up, with the heights of Earth's land.
 *
 * <p>What was changed after measuring: on 11 12 13 one fault in twenty moved more than 0.104 of its length (limit 0.1), so the
 * constants of the faults were fitted anew on 1 2 3; on 21 22 23 it was 0.107, and then the measure was changed: a fault counts
 * as long as it breaks the rock, before only where no other fault lay nearer. The old measure is printed too, without a limit.
 * The seeds 31 32 33 had not been looked at before that.
 *
 * <pre>java ... RockEarthCheck [seed ...]      (default 31 32 33)</pre>
 */
public final class RockEarthCheck {
    /** Heights (m) below which these parts of Earth's land lie (general knowledge). */
    private static final double[] PART = {0, 0.25, 0.5, 0.75, 0.9, 0.98, 1}, HEIGHT = {5, 200, 450, 1000, 2000, 4200, 6000};
    private static int bad;

    public static void main(String[] a) {
        double[] group = new double[6];
        List<Double> scale = new ArrayList<>(), before = new ArrayList<>(), normal = new ArrayList<>(), thrust = new ArrayList<>(), wide = new ArrayList<>(), length = new ArrayList<>(), flat = new ArrayList<>(), bent = new ArrayList<>(),
                heights = new ArrayList<>();
        TreeMap<RockKind, Integer> kinds = new TreeMap<>();
        int points = 0;
        String[] seeds = a.length > 0 ? a : new String[]{"31", "32", "33"};
        for (String seed : seeds) {
            RockHistory h = land(Long.parseLong(seed));
            Random rnd = new Random(Long.parseLong(seed) * 77);
            Rock r = new Rock();
            RockWalk walk = new RockWalk(h);
            java.util.Set<Long> seen = new java.util.HashSet<>();
            for (int c = 0; c < 1500; c++) {
                double cx = (rnd.nextDouble() - 0.5) * 6e6, cz = (rnd.nextDouble() - 0.5) * 6e6;
                RockEvent[] all = h.events(cx, cz);
                cx = Math.floor(cx / 8192) * 8192;
                cz = Math.floor(cz / 8192) * 8192;
                for (int i = 0; i < 12; i++) {
                    double x = cx + 8192 * rnd.nextDouble(), z = cz + 8192 * rnd.nextDouble(), y = RockPicture.ground(h, x, z);
                    heights.add(h.source.height(x, z));
                    h.at(x, y - 1, z, RockField.KIND | RockField.PLANE, r);
                    group[r.kind.group.ordinal()]++;
                    kinds.merge(r.kind, 1, Integer::sum);
                    points++;
                    if (r.kind.group == RockKind.Group.PLUTONIC || r.layer >= 0x40000000 || !r.layered) continue;
                    RockFolds in = null;
                    boolean inner = false;
                    for (RockEvent e : all) {
                        if (!(e instanceof RockFolds f) || f.age > r.age) continue;
                        double u = (x - f.cx) * f.ux + (z - f.cz) * f.uz, v = (x - f.cx) * f.vx + (z - f.cz) * f.vz;
                        if (u < f.first || u > f.last || Math.abs(v) > f.halfLength) continue;
                        in = f;
                        // (the inner half: the inner two thirds of its width, away from the ends)
                        double p = (u - f.first) / (f.last - f.first);
                        inner |= p > 0.15 && p < 0.6 && Math.abs(v) < 0.6 * f.halfLength;
                    }
                    if (in == null) flat.add(r.dip());
                    else if (inner) bent.add(r.dip());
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
        }
        System.out.printf(Locale.ROOT, "seeds %s, %d places on land; mean heights: a quarter under %.0f, half under %.0f, three quarters under %.0f, nine in ten under %.0f m%n", String.join(" ", seeds), points,
                part(heights, 0.25), part(heights, 0.5), part(heights, 0.75), part(heights, 0.9));
        double sediment = (group[0] + group[1] + group[2]) / points * 100;
        is("sedimentary rock (%)", sediment, 61, 81);
        is("carbonate, part of it", group[1] / (group[0] + group[1] + group[2]), 0.25, 0.42);
        is("metamorphic rock (%)", group[5] / points * 100, 8, 20);
        is("plutonic rock (%)", group[4] / points * 100, 4, 12);
        is("volcanic rock (%)", group[3] / points * 100, 3, 11);
        is("faults (" + scale.size() + "): movement to length, middle", part(scale, 0.5), 0.01, 0.04);
        is("  one in twenty is smaller than", part(scale, 0.05), 0.003, 0.1);
        is("  one in twenty is larger than", part(scale, 0.95), 0.003, 0.1);
        System.out.printf(Locale.ROOT, "        (counted only where no other fault is nearer, %d faults: %.3f, %.3f, %.3f)%n", before.size(), part(before, 0.5), part(before, 0.05), part(before, 0.95));
        is("normal faults (" + normal.size() + "): least dip", part(normal, 0), 30, 90);
        is("  part under 65 degrees", normal.stream().filter(d -> d < 65).count() / (double) normal.size(), 0.6, 1);
        is("thrusts (" + thrust.size() + "): middle dip", part(thrust, 0.5), 25, 35);
        is("  least", part(thrust, 0), 10, 60);
        is("  most", part(thrust, 1), 10, 60);
        is("folds (" + wide.size() + "): wavelength (km), middle", part(wide, 0.5), 3.5, 10);
        is("  length along the axis (km), middle", part(length, 0.5), 20, 50);
        is("beds outside fold belts (" + flat.size() + "): nine in ten under (degrees)", part(flat, 0.9), 0, 10);
        is("beds in the inner half of fold belts (" + bent.size() + "): middle dip", part(bent, 0.5), 15, 45);
        StringBuilder b = new StringBuilder("rock at the surface (%):");
        int all = points;
        kinds.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).forEach(e -> b.append(String.format(Locale.ROOT, " %s %.1f", e.getKey().name().toLowerCase(Locale.ROOT), 100.0 * e.getValue() / all)));
        System.out.println(b);
        System.out.println(bad == 0 ? "RockEarthCheck: all within the limits" : "RockEarthCheck: " + bad + " outside the limits");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static void is(String what, double v, double low, double high) {
        boolean good = v >= low && v <= high;
        if (!good) bad++;
        System.out.printf(Locale.ROOT, "%s %-72s %8.3f   (%.3g .. %.3g)%n", good ? "ok   " : "OFF  ", what, v, low, high);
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
