package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.explorer.ExplorerTileStore;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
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
 * seconds; {@code -Dfault=true} changes one number of what was read, {@code -DfaultCode=true} adds a class that is not in the key: the check has to
 * find both.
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

    public static void main(String[] args) throws Exception {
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
                RiverDelta a = new RiverDelta(0, 0, 0, 0, r, 0, 3900f, m.growth), b = new RiverDelta(0, 0, 0, 0, o.river, 0, 3900f, o.growth);
                d = differ(a, b, "delta", 0);
                check(d == null && a.arms.size() > 3, "laid into the world with %d arms: %s", a.arms.size(), d == null ? "the same in every field" : "differs in " + d);
            }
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
            KeptDeltas.close();
            check(KeptDeltas.read(7, 3, -5, key) == null, "no world open: nothing read");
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
