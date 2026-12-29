package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.explorer.ExplorerTileStore;
import com.github.xandergos.terraindiffusionmc.pipeline.RiverDeltas;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Self-checking test of the river mouths kept with a world ({@link KeptDeltas}): a delta read from its file is the one that was grown, in
 * every field, also in those that somebody adds later; a file made from something else, or a damaged one, is not used. Run its main, some
 * seconds; {@code -Dkills=n} sets how often a program is stopped while it writes; {@code -Dfault=true} changes one number of what was
 * read, {@code -DfaultCode=true} adds a class that is not in the key, {@code -DfaultPut=true} (with 20 kills) writes straight into the
 * file: the check has to find each.
 */
public final class KeptDeltasCheck {
    /** What only the growing needs, and what the ground and the waves were: a kept delta does without. */
    private static final Set<String> LEFT = Set.of("DeltaGrowth.iD", "DeltaGrowth.bed", "DeltaGrowth.reached", "DeltaGrowth.last", "DeltaGrowth.lastT", "DeltaGrowth.mouths",
            "DeltaGrowth.rng", "Site.z", "Site.energy", "Arm.dr", "Arm.dc", "Arm.turn", "Arm.since", "Arm.next", "Arm.carry", "Arm.stuck", "Arm.close");
    private static final int N = 128;
    private static int wrong;

    private KeptDeltasCheck() {
    }

    private static void check(boolean good, String what, Object... a) {
        System.out.println((good ? "ok    " : "WRONG ") + String.format(Locale.ROOT, what, a));
        if (!good) wrong++;
    }

    /** The first field in which two objects differ, by its path, or null; arrays, lists and the mod's own classes are gone into. */
    private static String differ(Object a, Object b, String path, int deep) throws ReflectiveOperationException {
        if (a == b) return null;
        if (a == null || b == null || a.getClass() != b.getClass()) return path;
        Class<?> c = a.getClass();
        if (deep > 12) return path + " (too deep)";
        if (c.isArray()) {
            int n = Array.getLength(a);
            if (n != Array.getLength(b)) return path + ".length";
            for (int k = 0; k < n; k++) {
                String d = c.getComponentType().isPrimitive() ? Array.get(a, k).equals(Array.get(b, k)) ? null : path + "[" + k + "]"
                        : differ(Array.get(a, k), Array.get(b, k), path + "[" + k + "]", deep + 1);
                if (d != null) return d;
            }
            return null;
        }
        if (a instanceof List<?> x && b instanceof List<?> y) return differ(x.toArray(), y.toArray(), path, deep + 1);
        if (!c.getName().startsWith("com.github.xandergos")) return a.equals(b) ? null : path;
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || LEFT.contains(c.getSimpleName() + "." + f.getName())) continue;
            f.setAccessible(true);
            Object x = f.get(a), y = f.get(b);
            if (c == DeltaGrowth.Arm.class && f.getType() == float[].class) {   // (longer than the course is)
                int n = ((DeltaGrowth.Arm) a).n;
                x = Arrays.copyOf((float[]) x, n);
                y = Arrays.copyOf((float[]) y, n);
            }
            String d = differ(x, y, path + "." + f.getName(), deep + 1);
            if (d != null) return d;
        }
        return null;
    }

    /** A river down a plain to a straight coast, and the sea before it. */
    private static DeltaGrowth.Site site() {
        DeltaGrowth.Site s = new DeltaGrowth.Site();
        s.n = N;
        s.dx = 90f;
        s.z = new float[N * N];
        for (int r = 0; r < N; r++) for (int c = 0; c < N; c++) s.z[r * N + c] = r < 48 ? 0.2f * (48 - r) : -Math.min(20f, 0.4f * (r - 47));
        s.courseR = new float[81];
        s.courseC = new float[81];
        for (int k = 0; k < 81; k++) {
            s.courseR[k] = 28f + 0.25f * k;
            s.courseC[k] = 64f;
        }
        s.dirR = 1f;
        s.q = 600f;
        s.sand = 0.05f;
        s.waveSand = 0.0955f;
        s.tide = 0.6f;
        s.years = 6000f;
        s.most = 3000f;
        s.lattice = 2;
        s.energy = new float[DeltaGrowth.ND * 4];
        Arrays.fill(s.energy, 0.01f);
        s.seed = 42;
        return s;
    }

    private static RiverRouter.Reach river(DeltaGrowth.Site s, float px) {
        int n = s.courseR.length;
        float[][] v = new float[17][n];
        for (int k = 0; k < n; k++) {
            v[0][k] = (s.courseR[k] + 0.5f) * px;
            v[1][k] = (s.courseC[k] + 0.5f) * px;
            v[3][k] = 70f + 0.3f * k;
            v[4][k] = 6f;
            v[5][k] = 90f;
            v[6][k] = 400f;
            v[7][k] = k * 0.25f * s.dx;
            v[10][k] = 1f;
            for (int a = 11; a < 17; a++) v[a][k] = a + 0.1f * k;
            v[11][k] = s.q;
        }
        RiverRouter.Reach r = new RiverRouter.Reach(v[0], v[1], v[2], v[3], v[4], v[5], v[6], true, v[7], v[8], v[9], v[10]);
        r.discharge = v[11];
        r.floor = v[12];
        r.plain = v[13];
        r.fill = v[14];
        r.side = v[15];
        r.cut = v[16];
        r.kind = 2;
        r.oxbowAge = 0.25f;
        r.meandered = r.junction = true;
        return r;
    }

    /** The same river with every tenth point only, that comes from 4.5 km further up in one straight piece. */
    private static RiverRouter.Reach far(DeltaGrowth.Site s, float px) {
        DeltaGrowth.Site t = new DeltaGrowth.Site();
        t.dx = s.dx;
        t.q = s.q;
        t.courseR = new float[10];
        t.courseC = new float[10];
        for (int k = 0; k < 10; k++) {
            t.courseR[k] = k == 0 ? s.courseR[0] - 50f : s.courseR[10 * (k - 1)];
            t.courseC[k] = s.courseC[0];
        }
        RiverRouter.Reach r = river(t, px);
        for (int k = 1; k < r.n; k++) r.along[k] = r.along[k - 1] + (r.i[k] - r.i[k - 1]) * 30f;
        return r;
    }

    /**
     * A river with few points that comes from far above its delta: its course there gets more of them than it came with, and all have to find
     * room. In previews 39c to 39f they did not, and the tile was not made.
     */
    private static void few(RiverRouter.Reach r, DeltaGrowth grown) {
        String fault = "";
        int n = 0, above = 0;
        try {
            RiverDelta d = new RiverDelta(0, 0, 0, 0, r, 1, 3900f, grown, 3);
            for (RiverRouter.Reach a : d.arms) n += a.n - 1;
            above = d.nLines - n;
            for (int k = 1; k < d.nLines && k < above; k++)
                if (d.lines[8 * k] != d.lines[8 * k - 6] || d.lines[8 * k + 1] != d.lines[8 * k - 5]) fault = "piece " + k + " does not begin where the one before ends";
        } catch (ArrayIndexOutOfBoundsException e) {
            fault = e.getMessage();
        }
        check(fault.isEmpty() && above > r.n, "a river of %d points, 4.5 km above its delta in %d pieces: %s", r.n, above, fault.isEmpty() ? "all laid" : fault);
    }

    /** The key holds the code of every class of those that make a delta, and changes with one byte of any of them. */
    private static void code() throws Exception {
        Path home = Path.of(KeptDeltas.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolve("com/github/xandergos/terraindiffusionmc");
        Set<String> tops = new TreeSet<>(), there = new TreeSet<>();
        for (String c : KeptDeltas.CODE) tops.add(c.replaceAll("\\$.*", ""));
        for (String pack : List.of("hydro", "pipeline"))
            try (Stream<Path> all = Files.list(home.resolve(pack))) {
                for (Path p : all.toList()) {
                    String c = pack + "." + p.getFileName().toString().replace(".class", "");
                    if (tops.contains(c.replaceAll("\\$.*", ""))) there.add(c);
                }
            }
        if (Boolean.getBoolean("faultCode")) there.add("hydro.DeltaGrowth$New");
        Set<String> listed = new TreeSet<>(KeptDeltas.CODE), missing = new TreeSet<>(there);
        missing.removeAll(listed);
        listed.removeAll(there);
        check(missing.isEmpty() && listed.isEmpty() && there.size() > 40, "%d classes find the mouths and grow the deltas; not in the key: %s, no longer there: %s", there.size(), missing, listed);
        String settings = ExplorerTileStore.settings();
        List<String> absent = Stream.of("worldgen.river_deltas=", "worldgen.river_deltas_rcm=", "worldgen.river_meanders=", "worldgen.glacial_landforms=", "worldgen.hill_relief=")
                .filter(o -> !settings.contains(o)).toList();
        check(absent.isEmpty(), "the settings in the key, %d of them; missing: %s", settings.lines().count(), absent);
        byte[] one = KeptDeltas.key(new byte[]{1, 2, 3}, "x", 5f), two = KeptDeltas.key(new byte[]{1, 2, 4}, "x", 5f), set = KeptDeltas.key(new byte[]{1, 2, 3}, "y", 5f);
        check(!Arrays.equals(one, two) && !Arrays.equals(one, set), "one byte of the code, one letter of the settings: another key");
    }

    /** A world's folder copied: the copy uses the files; with another option, in a world of another age, or at another scale it does not. */
    private static void worlds(Path world, KeptDeltas.Mouth m) throws Exception {
        java.lang.reflect.Method of = RiverDeltas.class.getDeclaredMethod("world", long.class);
        of.setAccessible(true);
        Path copy = Files.createDirectories(world.resolve("copy"));
        String was = (String) of.invoke(null, 7L);
        KeptDeltas.write(7, 5, 5, KeptDeltas.key(was, 1f), m);
        Files.createDirectories(copy.resolve("deltas"));
        Files.copy(world.resolve("deltas").resolve("5_5.bin"), copy.resolve("deltas").resolve("5_5.bin"));
        KeptDeltas.open(copy, 7);
        boolean same = KeptDeltas.read(7, 5, 5, KeptDeltas.key((String) of.invoke(null, 7L), 1f)) != null;
        String option = "worldgen.river_meanders", has = TerrainDiffusionConfig.all().get(option);
        TerrainDiffusionConfig.set(option, String.valueOf(!Boolean.parseBoolean(has)));
        TerrainDiffusionConfig.worldOpens();   // (when it comes into force)
        boolean set = KeptDeltas.read(7, 5, 5, KeptDeltas.key((String) of.invoke(null, 7L), 1f)) != null;
        TerrainDiffusionConfig.set(option, has);
        TerrainDiffusionConfig.worldOpens();
        int brooks = WorldBrooks.version();
        WorldBrooks.set(brooks == 0 ? 1 : brooks - 1);
        boolean age = KeptDeltas.read(7, 5, 5, KeptDeltas.key((String) of.invoke(null, 7L), 1f)) != null;
        WorldBrooks.set(brooks);
        boolean back = was.equals(of.invoke(null, 7L));
        check(same && !set && !age && back, "a copied world uses the files (%b); with another option it does not (%b), nor where the brooks are of another age (%b)", same, set, age);
        KeptDeltas.open(world, 7);
    }

    /** The cells without a mouth: one file for all of them, read back whole, also after a line that was cut off or damaged, and another key's not used. */
    private static void none(Path world, byte[] key, byte[] other, KeptDeltas.Mouth m) throws Exception {
        KeptDeltas.Mouth none = new KeptDeltas.Mouth();
        for (int k = 0; k < 3000; k++) KeptDeltas.write(7, k, -k, k % 2 == 0 ? key : other, none);
        long files;
        try (Stream<Path> all = Files.list(world.resolve("deltas"))) {
            files = all.count();
        }
        Path f = world.resolve("deltas").resolve("none.bin");
        byte[] b = Files.readAllBytes(f);
        int[] lost = new int[3];
        for (int t = 0; t < 3; t++) {
            byte[] e = t == 0 ? b : t == 1 ? Arrays.copyOf(b, b.length - 7) : b.clone();
            if (t == 2) e[b.length / 2] ^= 1;
            Files.write(f, e);
            KeptDeltas.open(world, 7);
            for (int k = 1; k < 3000; k++) if (KeptDeltas.read(7, k, -k, k % 2 == 0 ? key : other) == null) lost[t]++;
            if (t == 0) for (int k = 1; k < 3000; k++) if (KeptDeltas.read(7, k, -k, k % 2 == 0 ? other : key) != null) lost[t] = -9999;
            KeptDeltas.write(7, 4000, 4000, key, none);
            KeptDeltas.open(world, 7);
            if (KeptDeltas.read(7, 4000, 4000, key) == null) lost[t] += 1000;
        }
        // a mouth where there was none, and none where there was a mouth
        KeptDeltas.write(7, 1, -1, other, m);
        KeptDeltas.write(7, 0, 0, key, none);
        KeptDeltas.open(world, 7);
        KeptDeltas.Mouth now = KeptDeltas.read(7, 1, -1, other), gone = KeptDeltas.read(7, 0, 0, key);
        check(files <= 3 && lost[0] == 0 && lost[1] == 1 && lost[2] == 1, "3,000 cells without a mouth: %d files in all; lost: %d, with the last line cut off %d, with one damaged %d", files, lost[0], lost[1], lost[2]);
        check(gone != null && gone.river == null && !Files.exists(world.resolve("deltas").resolve("0_0.bin")) && now != null, "a mouth that is no longer one leaves no file");
        KeptDeltas.write(7, 0, 0, key, m);
    }

    /** What a game leaves that ends while it writes: another program writes one mouth after the other and is stopped anywhere. */
    private static void killed(Path world, byte[] key, KeptDeltas.Mouth m) throws Exception {
        Path f = world.resolve("deltas").resolve("9_9.bin");
        byte[] one = KeptDeltas.bytes(m, key);
        m.q += 1f;
        byte[] two = KeptDeltas.bytes(m, key);
        m.q -= 1f;
        Files.write(world.resolve("one"), one);
        Files.write(world.resolve("two"), two);
        int whole = 0, times = Integer.getInteger("kills", 3), wrote = 0, cut = 0;
        for (int t = 0; t < times; t++) {
            Files.write(f, one);
            Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx64m", "-DfaultPut=" + Boolean.getBoolean("faultPut"), "-cp", System.getProperty("java.class.path"),
                    KeptDeltasCheck.class.getName(), "write", world.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            Path go = world.resolve("go");
            for (int k = 0; k < 600 && !Files.exists(go); k++) Thread.sleep(50);
            if (Files.exists(go)) wrote++;
            Thread.sleep(40 + 37L * t);
            p.destroyForcibly().waitFor();
            Files.deleteIfExists(go);
            byte[] b = Files.readAllBytes(f);
            if (Arrays.equals(b, one) || Arrays.equals(b, two)) whole++;
            Path fresh = f.resolveSibling("9_9.bin.tmp");
            if (Files.exists(fresh) && Files.size(fresh) != one.length) cut++;
        }
        check(whole == times && wrote == times, "a program stopped while it writes, %d times: %d times the older file or the whole new one is there (%d half-written files beside it)", times, whole, cut);
    }

    /** The program that is stopped: writes two files in turn under one name, as {@link KeptDeltas} does. */
    private static void write(Path world) throws Exception {
        java.lang.reflect.Method put = KeptDeltas.class.getDeclaredMethod("put", Path.class, Path.class, byte[].class);
        put.setAccessible(true);
        byte[] one = Files.readAllBytes(world.resolve("one")), two = Files.readAllBytes(world.resolve("two"));
        Path f = world.resolve("deltas").resolve("9_9.bin");
        for (int k = 0; ; k++) {
            byte[] b = k % 2 == 0 ? two : one;
            if (Boolean.getBoolean("faultPut")) try (OutputStream o = Files.newOutputStream(f)) {
                for (int at = 0; at < b.length; at += 512) o.write(b, at, Math.min(512, b.length - at));
            }
            else put.invoke(null, f, f.resolveSibling("9_9.bin.tmp"), b);
            if (k == 5) Files.write(world.resolve("go"), new byte[1]);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("write")) write(Path.of(args[1]));
        WorldCachesCheck.game();
        code();
        DeltaGrowth.Site s = site();
        RiverRouter.Reach r = river(s, s.dx / 30f);
        long t0 = System.nanoTime();
        KeptDeltas.Mouth m = new KeptDeltas.Mouth();
        m.river = r;
        m.q = 600f;
        m.sand = 0.05f;
        m.radius = 4000f;
        m.asked = true;
        m.growth = DeltaGrowth.grow(s);
        long t1 = System.nanoTime();
        m.reach = 3900f;
        byte[] key = KeptDeltas.key("this build", 600f, 0.05f), other = KeptDeltas.key("this build", 600.5f, 0.05f);
        Path world = Files.createTempDirectory("kept-deltas");
        try {
            KeptDeltas.open(world, 7);
            KeptDeltas.write(7, 0, 0, key, m);
            long size;
            try (Stream<Path> all = Files.list(world.resolve("deltas"))) {
                size = Files.size(all.findFirst().orElseThrow());
            }
            long t2 = System.nanoTime();
            KeptDeltas.Mouth o = KeptDeltas.read(7, 0, 0, key);
            long t3 = System.nanoTime();
            if (Boolean.getBoolean("fault") && o != null) o.growth.arms.get(o.growth.arms.size() - 1).was += 0.5f;
            String d = o == null ? "nothing read" : differ(m, o, "mouth", 0);
            check(d == null && m.growth.arms.size() > 3, "a delta of %d arms, grown in %.1f s and read in %.0f ms from %d KB: %s", m.growth.arms.size(), (t1 - t0) / 1e9, (t3 - t2) / 1e6,
                    size >> 10, d == null ? "the same in every field" : "differs in " + d);
            if (o != null) {
                RiverDelta a = new RiverDelta(0, 0, 0, 0, r, 0, 3900f, m.growth, 3), b = new RiverDelta(0, 0, 0, 0, o.river, 0, 3900f, o.growth, 3);
                d = differ(a, b, "delta", 0);
                check(d == null && a.arms.size() > 3, "laid into the world with %d arms: %s", a.arms.size(), d == null ? "the same in every field" : "differs in " + d);
            }
            few(far(s, s.dx / 30f), KeptDeltas.read(7, 0, 0, key).growth);
            check(KeptDeltas.read(7, 0, 0, other) == null, "made from another drainage network: not used");
            check(KeptDeltas.read(8, 0, 0, key) == null && KeptDeltas.read(7, 0, 1, key) == null, "another world's land, another mouth: not used");
            Path f = world.resolve("deltas").resolve("0_0.bin");
            byte[] b = Files.readAllBytes(f);
            int bad = 0;
            for (int k = 0; k < 400; k++) {
                byte[] e = b.clone();
                e[(int) ((long) k * e.length / 400)] ^= 0x10;
                Files.write(f, k % 4 == 3 ? Arrays.copyOf(b, (int) ((long) k * b.length / 400)) : e);
                if (KeptDeltas.read(7, 0, 0, key) != null) bad++;
            }
            check(bad == 0, "of 400 files with one wrong bit or cut off, %d were used", bad);
            KeptDeltas.Mouth none = new KeptDeltas.Mouth();
            none.old = true;
            KeptDeltas.write(7, 3, -5, key, none);
            KeptDeltas.Mouth q = KeptDeltas.read(7, 3, -5, key);
            check(q != null && q.river == null && q.old, "a cell without a mouth is kept as one");
            Files.write(f, b);
            m = KeptDeltas.read(7, 0, 0, key);   // (laying a delta lets go of what only it needed)
            worlds(world, m);
            none(world, key, other, m);
            KeptDeltas.close();
            check(KeptDeltas.read(7, 3, -5, key) == null, "no world open: nothing read");
            killed(world, key, m);
        } finally {
            KeptDeltas.close();
            try (Stream<Path> all = Files.walk(world)) {
                for (Path p : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(wrong == 0 ? "ALL GOOD" : wrong + " WRONG");
        System.exit(wrong == 0 ? 0 : 1);
    }
}
