package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.RockToday;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * What every {@link RockField} has to keep: a section says what its points say, any thread and any order get the same, and
 * the directions are right. Run on rock with known answers and on today's layers under made-up hills 400 m below the sea to 2,600 m high. Two
 * fields with a planted fault have to be found out. Prints what a question costs.
 *
 * <pre>java ... RockFieldCheck GAMEDIR      (a folder of its own: if it has no models' folder, one without any model is made)</pre>
 */
public final class RockFieldCheck {
    private static int bad;

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        gameDir(java.nio.file.Path.of(a[0]));
        directions();
        RockField tilted = new TiltedRock(25, 120, 60, 80, 70), today = RockToday.under((x, z, h) -> {
            double mx = x * Rocks.metresPerBlock(), mz = z * Rocks.metresPerBlock();
            h[1] = (float) (1100 + 1500 * Math.sin(mx / 9000) * Math.cos(mz / 7000));
            h[0] = h[1] + (float) (150 * Math.sin(mx / 700) * Math.sin(mz / 900));
        });
        say("rock with known answers: a section as its points", sections(tilted, 6, 7.5, 0) == 0);
        long[] seen = new long[2];
        for (int scale : new int[]{2, 8}) {
            java.lang.reflect.Field f = WorldScaleManager.class.getDeclaredField("currentScale");
            f.setAccessible(true);
            f.setInt(null, scale);
            say("today's layers, scale " + scale + ": a section as its points", sections(today, 24, Rocks.metresPerBlock(), 5) == 0);
            say("today's layers, scale " + scale + ": the same from four threads in another order", order(today));
            seen[scale / 8] = kinds(today);
            cost(today, scale);
        }
        say("today's layers: more than one kind of rock was asked about (" + Long.bitCount(seen[0] | seen[1]) + " kinds)", Long.bitCount(seen[0] | seen[1]) > 5);

        // planted: a field whose section is half a step off, and one that remembers what it was asked before
        // joints and beds (limits set before the first run: a joint within 0.5 m of where it is said to be, 99 in 100 with the
        // same number seen from there; every face of a bed within 0.11 m of a change of layer, none left out)
        say("rock with known answers: a joint is where its distance says", joints(tilted, false));
        say("today's layers: a joint is where its distance says", joints(today, true));
        say("rock with known answers: the beds along a line are those of its points", beds(tilted));
        say("today's layers: the beds along a line are those of its points", beds(today));
        say("planted: distances to joints a fifth too long are found", !joints(new Further(today), true));
        say("planted: a section half a step off is found", sections(new Shifted(tilted), 6, 7.5, 0) > 0);
        say("planted: an answer that depends on the last question is found", !order(new Remembers(tilted)));
        System.out.println(bad == 0 ? "RockFieldCheck: all right" : "RockFieldCheck: " + bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    /**
     * Makes a folder the game's own. No model is loaded: the settings only want to know the size of a pixel, but look first
     * whether every file is there. So a new folder gets empty files in place of the models, and is told not to look into them.
     */
    public static void gameDir(java.nio.file.Path dir) throws Exception {
        java.nio.file.Path models = dir.resolve("terrain-diffusion-models"), config = dir.resolve("config");
        if (!java.nio.file.Files.exists(models)) {
            java.nio.file.Files.createDirectories(models);
            java.nio.file.Files.createDirectories(config);
            java.nio.file.Files.writeString(config.resolve("terrain-diffusion-mc.properties"), "validate_model=false\ninference.device=cpu\n");
            try (java.io.Reader in = new java.io.InputStreamReader(RockFieldCheck.class.getResourceAsStream("/model-assets-manifest.json"), java.nio.charset.StandardCharsets.UTF_8)) {
                for (String file : com.google.gson.JsonParser.parseReader(in).getAsJsonObject().getAsJsonObject("assets").keySet()) {
                    java.nio.file.Files.createFile(models.resolve(file));
                }
            }
            java.nio.file.Files.writeString(models.resolve("world_pipeline_config.json"), """
                    {"coarse_means": [0, 0, 0, 0, 0, 0], "coarse_stds": [1, 1, 1, 1, 1, 1], "cond_snr": [1, 1, 1, 1, 1], "frequency_mult": [1, 1, 1, 1, 1],
                     "coarse_pooling": 1, "latent_compression": 8, "native_resolution": 30}
                    """);
        }
        Class<?> loader = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object it = loader.getField("INSTANCE").get(null);
        java.lang.reflect.Method m = loader.getDeclaredMethod("setGameDir", java.nio.file.Path.class);
        m.setAccessible(true);
        m.invoke(it, dir);
        java.lang.reflect.Field f = loader.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(it, dir.resolve("config"));
    }

    private static void say(String what, boolean good) {
        if (!good) bad++;
        System.out.println((good ? "ok    " : "FAIL  ") + what);
    }

    private static void directions() {
        Rock r = new Rock();
        TiltedRock t = new TiltedRock(30, 90, 60, 90, 100);   // layers fall to the east by 30 degrees
        t.at(-1000, 0, 0, RockField.ALL, r);
        say("a plane that falls east at 30 degrees says so", Math.abs(r.dip() - 30) < 0.01 && Math.abs(r.dipDirection() - 90) < 0.01 && !r.overturned());
        int here = r.layer;
        t.at(-1000 + 200, 0, 0, RockField.ALL, r);
        say("further down the dip the rock at one height is younger", r.layer > here);
        t.at(20, 0, 0, RockField.ALL, r);
        double[] n = new double[3];
        r.fault.normal(0, 0, 0, n);
        say("east of a fault that falls east lies its hanging wall", r.fault.distance(20, 0, 0) > 0 && n[1] > 0 && Math.abs(r.faultDistance - 20 * Math.sin(Math.toRadians(60))) < 1e-3);
        // in the dropped block a flat layer lies lower by slip times the sine of the fault's dip
        TiltedRock flat = new TiltedRock(0, 0, 60, 90, 100);
        double drop = 100 * Math.sin(Math.toRadians(60));
        flat.at(500, 50 - drop, 0, RockField.KIND, r);
        int low = r.layer;
        flat.at(-500, 50, 0, RockField.KIND, r);
        say("the block above a normal fault has gone down by its slip", low == r.layer && Math.abs(r.above - 50) < 1e-3);
        double[] line = t.faults(0, 0, 1, 1).get(0).trace(300);
        say("a fault's line at a height lies on the fault", Math.abs(t.faults(0, 0, 1, 1).get(0).distance(line[0], 300, line[1])) < 1e-6);
    }

    /** Points of {@code n} sections where section and point differ, but for those next to a boundary. */
    private static int sections(RockField f, int n, double step, double degrees) {
        Random rnd = new Random(7);
        RockSection s = new RockSection();
        Rock r = new Rock(), near = new Rock();
        int wrong = 0, kinds = 0, planes = 0, asked = 0;
        double worst = 0;
        for (int t = 0; t < n; t++) {
            long far = t % 3 == 0 ? 19_000_000L : 40_000;
            double x0 = Math.floor((rnd.nextDouble() - 0.5) * far / 16) * 16 * step, z0 = Math.floor((rnd.nextDouble() - 0.5) * far / 16) * 16 * step,
                    y0 = (rnd.nextInt(12) - 6) * 16 * step;
            f.section(x0, y0, z0, step, RockField.ALL, s);
            for (int q = 0; q < RockSection.SIZE; q += 7) {
                double x = x0 + ((q & 15) + 0.5) * step, y = y0 + ((q >> 8) + 0.5) * step, z = z0 + ((q >> 4 & 15) + 0.5) * step;
                f.at(x, y, z, RockField.ALL, r);
                boolean same = s.kind(q) == r.kind && s.layer[q] == r.layer && s.hard[q] == r.hard && s.dissolves[q] == r.dissolves;
                if (!same) {
                    // a hair above or below it may be the other one
                    f.at(x, y - 0.1 * step, z, RockField.KIND, near);
                    same = s.layer[q] == near.layer;
                    f.at(x, y + 0.1 * step, z, RockField.KIND, near);
                    same |= s.layer[q] == near.layer;
                }
                if (!same) kinds++;
                double turn = Math.toDegrees(Math.acos(Math.min(1, s.nx[q] * r.nx + s.ny[q] * r.ny + s.nz[q] * r.nz)));
                worst = Math.max(worst, s.layer[q] == r.layer ? turn : 0);
                asked++;
                if (s.layer[q] == r.layer && turn > degrees + 0.1) {
                    planes++;
                    same = false;
                }
                same &= s.faultDistance[q] == r.faultDistance && s.broken[q] == r.broken;
                if (!same) wrong++;
            }
        }
        System.out.printf(java.util.Locale.ROOT, "      of %d points %d other rock, %d planes off by more than %.0f degrees (worst %.1f)%n", asked, kinds, planes, degrees, worst);
        return wrong;
    }

    private static boolean order(RockField f) throws Exception {
        int n = 400;
        double m = Rocks.metresPerBlock();
        double[][] at = new double[n][];
        Random rnd = new Random(11);
        for (int i = 0; i < n; i++) at[i] = new double[]{rnd.nextInt(30_000) * m, (rnd.nextInt(200) - 100) * m, rnd.nextInt(30_000) * m};
        long[][] got = new long[4][n];
        Thread[] ts = new Thread[4];
        for (int t = 0; t < 4; t++) {
            int me = t;
            ts[t] = new Thread(() -> {
                Rock r = new Rock();
                for (int i = 0; i < n; i++) {
                    int q = me == 0 ? i : me == 1 ? n - 1 - i : (i * 157 + me) % n;   // (157 and 400 share no factor)
                    f.at(at[q][0], at[q][1], at[q][2], RockField.ALL, r);
                    got[me][q] = Arrays.hashCode(new Object[]{r.kind.name(), r.layer, r.hard, r.nx, r.ny, r.nz, r.joints, r.jointNormal[0], r.jointSpacing[0],
                            r.jointDistance[0], r.jointDistance[1], r.jointNumber[0], r.jointNumber[1], r.faultDistance});
                }
            });
            ts[t].start();
        }
        for (Thread t : ts) t.join();
        return Arrays.equals(got[0], got[1]) && Arrays.equals(got[0], got[2]) && Arrays.equals(got[0], got[3]);
    }

    /**
     * Goes from points to their nearest joints: there the distance must be 0 (to 0.5 m) and the number the same. Today's joints
     * bend by several noises that take their place as a float ({@code floats}): 19,000 km out each moves in steps of up to
     * 1.8 m, and the joints with them. Where that step is over a centimetre their error is only told and the number has to be
     * right; a field that reckons in doubles is held to its place everywhere.
     */
    private static boolean joints(RockField f, boolean floats) {
        Random rnd = new Random(5);
        Rock r = new Rock(), there = new Rock();
        int n = 0, off = 0, other = 0, seen = 0, none = 0, far = 0;
        double worst = 0;
        java.util.Set<Integer> numbers = new java.util.HashSet<>();
        for (int i = 0; i < 1500; i++) {
            double x = (rnd.nextDouble() - 0.5) * (i % 3 == 0 ? 3.8e7 : 40_000), z = (rnd.nextDouble() - 0.5) * 40_000;
            f.at(x, 0, z, RockField.JOINTS, r);
            for (int k = 0; k < r.joints; k++) {
                double d = r.jointDistance[k];
                if (Double.isInfinite(d)) {
                    none++;
                    continue;
                }
                f.at(x + d * r.jointNormal[3 * k], d * r.jointNormal[3 * k + 1], z + d * r.jointNormal[3 * k + 2], RockField.JOINTS, there);
                n++;
                numbers.add(r.jointNumber[k]);
                // (a joint of the second set may end before the point is reached: only the first has to be met every time)
                if (k > 0) continue;
                seen++;
                worst = Math.max(worst, Math.abs(there.jointDistance[k]));
                double step = floats ? 900.0 * Math.ulp((float) (x / 900.0)) : 0;   // (the longest of the noises)
                if (Math.abs(there.jointDistance[k]) > 0.5) {
                    if (step > 0.01) far++;
                    else off++;
                }
                if (there.jointNumber[k] != r.jointNumber[k]) other++;
            }
        }
        System.out.printf(java.util.Locale.ROOT, "      %d joints from points, %d of them of the first set: %d not in place, %d more where floats are coarse (worst %.2f m), %d with another number; %d numbers; %d times none near%n", n, seen, off, far, worst, other, numbers.size(), none);
        return off == 0 && other * 100 <= seen && none * 50 <= n && numbers.size() > 100;
    }

    /** The beds of lines against points every 0.25 m of them. */
    private static boolean beds(RockField f) {
        RockBeds b = new RockBeds();
        Rock r = new Rock();
        int wrong = 0, faces = 0;
        for (int i = 0; i < 60; i++) {
            double x = i * 1733.3, z = i * -977.7, lo = -200 + i * 7.13, hi = lo + 320;
            f.beds(x, z, lo, hi, b);
            faces += b.count - 1;
            if (b.from[0] != lo || b.to(b.count - 1) != hi) wrong++;
            int at = 0;
            for (double y = lo; y < hi; y += 0.25) {
                while (at + 1 < b.count && b.from[at + 1] <= y) at++;
                f.at(x, y, z, RockField.KIND, r);
                boolean same = r.layer == b.layer[at] && r.kind == b.kind[at] && r.hard == b.hard[at];
                if (!same && at + 1 < b.count && b.from[at + 1] - y < 0.11) same = r.layer == b.layer[at + 1];
                if (!same) wrong++;
            }
        }
        System.out.printf("      60 lines of 320 m, %d faces: %d points in another bed%n", faces, wrong);
        return wrong == 0 && faces > 60;
    }

    /** Planted: joints further off than they are. */
    private record Further(RockField of) implements RockField {
        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            of.at(x, y, z, parts, out);
            out.jointDistance[0] *= 1.2f;
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }

    private static long kinds(RockField f) {
        Rock r = new Rock();
        long seen = 0;
        for (int i = 0; i < 4000; i++) {
            f.at(i * 731.0, 40 - i % 9 * 60, i * 397.0, RockField.KIND, r);
            seen |= 1L << r.kind.ordinal();
        }
        return seen;
    }

    private static long busy() {
        return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
    }

    private static void cost(RockField f, int scale) {
        RockSection s = new RockSection();
        Rock r = new Rock();
        int sea = HeightConverter.seaLevel();
        double sum = 0;
        long point = 0, kind = 0, all = 0, pile = 0, joints = 0, line = 0;
        for (int round = 0; round < 3; round++) {   // (the last one counts)
            long t0 = busy();
            for (int i = 0; i < 1500; i++) {
                f.at(i * 911.0, -20, i * 577.0, RockField.KIND, r);
                sum += r.hard;
            }
            long t1 = busy();
            for (int i = 0; i < 40; i++) {
                Rocks.section(f, i * 1600, sea - 32, i * 800, RockField.KIND, s);
                sum += s.hard[0];
            }
            long t2 = busy();
            for (int i = 0; i < 40; i++) {
                Rocks.section(f, i * 1600, sea - 32, i * 800, RockField.KIND | RockField.PLANE | RockField.FAULT, s);
                sum += s.nx[0];
            }
            long t3 = busy();
            for (int i = 0; i < 160; i++) {   // (a pile of sections on the same columns)
                Rocks.section(f, 48_000, sea + 16 * (i % 20 - 14), 16_000, RockField.KIND, s);
                sum += s.hard[0];
            }
            pile = (busy() - t3) / 160;
            long t4 = busy();
            for (int i = 0; i < 400; i++) {
                f.at(i * 911.0, 0, i * 577.0, RockField.JOINTS, r);
                sum += r.jointSpacing[0];
            }
            long t5 = busy();
            RockBeds b = new RockBeds();
            for (int i = 0; i < 40; i++) {
                f.beds(i * 911.0, i * 577.0, -100, 200, b);
                sum += b.count;
            }
            joints = (t5 - t4) / 400;
            line = (busy() - t5) / 40;
            point = (t1 - t0) / 1500;
            kind = (t2 - t1) / 40;
            all = (t3 - t2) / 40;
        }
        System.out.printf(java.util.Locale.ROOT, "cost  scale %d: a point in a new column %.1f us, a section %.0f us, with planes and faults %.0f us, one more above or below it %.0f us, the joints at a point %.0f us, the beds of a line of 300 m %.0f us (%s)%n",
                scale, point / 1e3, kind / 1e3, all / 1e3, pile / 1e3, joints / 1e3, line / 1e3, sum == 0 ? "-" : "processor time of the thread");
    }

    /** Planted: right point by point, wrong by section. */
    private record Shifted(RockField of) implements RockField {
        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            of.at(x, y, z, parts, out);
        }

        @Override
        public void section(double x0, double y0, double z0, double step, int parts, RockSection out) {
            of.section(x0, y0 + 0.5 * step, z0, step, parts, out);
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }

    /** Planted: the answer moves with the place asked about before. */
    private static final class Remembers implements RockField {
        private final RockField of;
        private volatile double last;

        Remembers(RockField of) {
            this.of = of;
        }

        @Override
        public void at(double x, double y, double z, int parts, Rock out) {
            of.at(x, y + 1e-3 * last, z, parts, out);
            last = x;
        }

        @Override
        public List<RockFault> faults(double x0, double z0, double x1, double z1) {
            return of.faults(x0, z0, x1, z1);
        }
    }
}
