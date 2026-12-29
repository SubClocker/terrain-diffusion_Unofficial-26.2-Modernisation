package com.github.xandergos.terraindiffusionmc.pipeline;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

import java.io.IOException;
import java.io.Serializable;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.reflect.AccessFlag;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * The planet's map that is kept in a world's folder ({@link KeptPlanet}). Follows every call from the constructor of
 * {@link PlanetMap} on and fails when the list of classes whose code is in the file's key is not the list of classes that take
 * part, when making the map changes something outside it, or when it reads an option that is not in the key. Fails when a field
 * of the map could not be written. And shows what happens with files that are cut short, damaged, too large or have something
 * foreign in them, or that another version of the mod wrote: one line in the log, and the map is made and kept anew. Part of
 * the build; a few seconds, no map is made (lists stand for one).
 */
public final class KeptPlanetCheck {
    private static final String ROOT = "com/github/xandergos/terraindiffusionmc/";
    /** Known to the key by their results: the tables of the data, and the option of the file. */
    private static final Set<String> BY_VALUE = Set.of("pipeline/SyntheticMapFactory.loadDataIfNeeded",
            "config/TerrainDiffusionConfig.glacialLandforms");
    /** Fields that are neither constants nor the tables of the data, and are read while the map is made: set by test programs only. */
    private static final Set<String> SWITCHES = Set.of("pipeline/PlanetLandforms.enabled", "pipeline/PlanetMap.hintLandShare",
            "pipeline/PlanetOrogeny.TARGET_1000", "pipeline/PlanetOrogeny.TARGET_2000", "pipeline/PlanetOrogeny.enabled",
            "pipeline/PlanetPeninsulas.enabled");
    private static final List<String> FAULTS = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Calls calls = new Calls(Path.of(PlanetMap.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        calls.follow("pipeline/PlanetMap", "<init>");
        Set<String> listed = new TreeSet<>();
        for (String c : KeptPlanet.CODE) listed.add(c.replace('.', '/').substring(ROOT.length()));
        for (String c : calls.classes()) if (!listed.contains(c)) fault(c + " has a part in making the map and is not in the list (called by " + calls.caller(c) + ")");
        for (String c : listed) if (!calls.classes().contains(c) && !calls.isEnum(c)) fault(c + " is in the list and has no part in making the map");
        System.out.println(calls.classes().size() + " classes and " + calls.from.size() + " methods have a part in making the map");

        for (String c : KeptPlanet.KEPT) fields(Class.forName(c));

        // what the plates did, in a file of its own: its key has the map's in it, and the code of its own classes
        Calls plates = new Calls(Path.of(PlanetMap.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        plates.follow("pipeline/PlateHistory", "<init>");
        for (String c : KeptPlanet.PLATES) listed.add(c.replace('.', '/').substring(ROOT.length()));
        for (String c : plates.classes()) if (!listed.contains(c)) fault(c + " has a part in telling what the plates did and is not in the lists (called by " + plates.caller(c) + ")");
        for (String c : KeptPlanet.PLATES) if (KeptPlanet.CODE.contains(c)) fault(c + " is in the key of the map: maps made before would no longer fit");
        fields(PlateHistory.class);
        listen();
        try {
            files();
        } catch (IOException | RuntimeException e) {
            fault("the test of the files ended early: " + e);
        }
        if (!FAULTS.isEmpty()) {
            FAULTS.forEach(System.out::println);
            throw new IllegalStateException(FAULTS.size() + " faults in the kept map of a planet");
        }
        System.out.println("the kept map of a planet: all as it should be");
    }

    private static void fault(String s) {
        FAULTS.add(s);
    }

    // ---- the fields

    /** Every field of a class of the map must be something that is written and read again. */
    private static void fields(Class<?> c) {
        if (!Serializable.class.isAssignableFrom(c)) fault(c.getName() + " cannot be written");
        for (Method m : c.getDeclaredMethods())
            if (Set.of("readObject", "readResolve", "readExternal", "readObjectNoData").contains(m.getName())) fault(c.getName() + " runs code of its own when it is read");
        if (c.isEnum()) return;
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || Modifier.isTransient(f.getModifiers())) continue;
            Class<?> t = f.getType();
            while (t.isArray()) t = t.getComponentType();
            if (!t.isPrimitive() && t != List.class && !KeptPlanet.KEPT.contains(t.getName()) && !KeptPlanet.JAVA.contains(t.getName()))
                fault(c.getSimpleName() + "." + f.getName() + " is a " + t.getName() + ", which is not kept: let go of it at the end, or make it transient");
        }
    }

    // ---- files

    private static final byte[] KEY = new byte[32];

    private static void files() throws Exception {
        Path world = Files.createTempDirectory("kept_planet_check"), dir = world.resolve("terrain-diffusion/planet"), file = dir.resolve("map.bin");
        try {
            KEY[3] = 7;
            float[] grid = new float[100_003];   // (not a multiple of the blocks it is written in)
            for (int i = 0; i < grid.length; i++) grid[i] = (float) Math.sin(i * 1e-3) * i;
            List<Object> map = new ArrayList<>(List.of(grid, new int[][]{{1, 2}, {}, {3}}, new double[]{Math.PI, Double.NaN}, 0.1, 5,
                    new byte[]{1, 2, 3}, new FastNoiseLite(42), new PlanetPeninsulas.Info(1, 2, 3, 4, 5, 6, 7, 8)));
            map.add(null);
            map.add(grid);
            write(dir, map);
            byte[] good = Files.readAllBytes(file);
            Object back = KeptPlanet.read(file, KEY, Object.class);
            if (!(back instanceof List<?> l) || l.size() != map.size() || !Arrays.equals(grid, (float[]) l.get(0)) || l.get(9) != l.get(0)
                    || !Arrays.deepEquals((int[][]) map.get(1), (int[][]) l.get(1)) || !Arrays.equals((double[]) map.get(2), (double[]) l.get(2))
                    || !map.subList(3, 5).equals(l.subList(3, 5)) || !map.get(7).equals(l.get(7))
                    || ((FastNoiseLite) l.get(6)).GetNoise(12.3f, 4.5f) != new FastNoiseLite(42).GetNoise(12.3f, 4.5f)) fault("what is read is not what was written");

            byte[] other = KEY.clone();
            other[0]++;
            if (KeptPlanet.read(file, other, Object.class) != null) fault("a map of another key was read");
            if (KeptPlanet.read(dir.resolve("none.bin"), KEY, Object.class) != null) fault("a map without a file");
            for (int cut : new int[]{0, 3, 20, 43, 60, good.length / 2, good.length - 1}) refused(file, Arrays.copyOf(good, cut), "cut short to " + cut);
            for (int at = 0; at < good.length; at += Math.max(1, good.length / 97)) {
                byte[] bad = good.clone();
                bad[at] ^= 16;
                refused(file, bad, "byte " + at + " of " + good.length + " changed");
            }
            byte[] longer = Arrays.copyOf(good, good.length + 100);
            refused(file, longer, "made longer");
            anew(world, file, Arrays.copyOf(good, good.length / 2), good, map, "cut off in the middle");
            KEY[0]++;
            write(dir, map);
            byte[] others = Files.readAllBytes(file);
            KEY[0]--;
            anew(world, file, others, good, map, "of another version of the mod");
            LINES.clear();
            KeptPlanet.open(world.resolve("terrain-diffusion"), 1);
            if (!(KeptPlanet.of(KeptPlanet.place, KEY, List.class, () -> null) instanceof List<?> kept) || kept.size() != map.size()) fault("a good one is not taken");
            KeptPlanet.close();
            if (KeptPlanet.read(file, KEY, PlanetMap.class) != null) fault("a list was taken for a map");

            // as large as the map of a planet: nearly all places of the lists by cell are empty, and all of them count
            int cells = PlanetMap.GW * PlanetMap.GH, lists = 0;
            for (String name : KeptPlanet.KEPT)
                for (Field f : Class.forName(name).getDeclaredFields())
                    if (!Modifier.isStatic(f.getModifiers()) && !Modifier.isTransient(f.getModifiers())
                            && f.getType().isArray() && f.getType().getComponentType().isArray()) lists++;
            if ((lists + 1) * cells > KeptPlanet.MOST_REFERENCES || PolarContinent.N * PolarContinent.N > KeptPlanet.MOST_IN_ARRAY || cells > KeptPlanet.MOST_IN_ARRAY)
                fault("a map can be larger than what may be read: " + lists + " lists of up to " + cells + " places");
            int[][] byCell = new int[cells][];
            for (int i = 0; i < cells; i += 977) byCell[i] = new int[]{i, -i};
            write(dir, new ArrayList<>(List.of(byCell, byCell.clone(), new short[PolarContinent.N * PolarContinent.N])));
            if (!(KeptPlanet.read(file, KEY, Object.class) instanceof List<?> l) || !Arrays.deepEquals(byCell, (int[][]) l.get(0)) || !Arrays.deepEquals(byCell, (int[][]) l.get(1)))
                fault("a map of full size is not read");

            // something foreign, written the same way, so with a checksum that fits
            foreign(dir, file, "a class of Java that is not in the list", new java.util.Date());
            foreign(dir, file, "a map", new HashMap<>(Map.of(1, 2)));
            foreign(dir, file, "a class of the mod that is no part of the map", new Foreign());
            foreign(dir, file, "a foreign one in a list", new ArrayList<>(List.of(1, new Foreign())));
            foreign(dir, file, "a foreign one in an array", new Object[]{new Foreign()});
            foreign(dir, file, "an array of foreign ones", new Foreign[2]);
            foreign(dir, file, "an array that is too large", new byte[KeptPlanet.MOST_IN_ARRAY + 1]);
            List<Object> deep = new ArrayList<>(), in = deep;
            for (int i = 0; i < KeptPlanet.MOST_DEEP + 1; i++) in.add(in = new ArrayList<>());
            foreign(dir, file, "lists in lists in lists", deep);
            if (Foreign.read > 0) fault("the code of a foreign class ran");

            // a write that does not come to its end leaves the old file and nothing else
            Files.write(file, good);
            int[] asked = {0};
            if (KeptPlanet.write(dir, KEY, map, () -> asked[0]++ > 0)) fault("a write that was given up says that it was done");
            left(dir, file, good, "a write that was given up");
            if (KeptPlanet.write(dir, KEY, new ArrayList<>(List.of(1, new Object())), () -> false)) fault("something was written that cannot be");
            left(dir, file, good, "a write that failed");
            Files.delete(file);
            Files.createDirectory(dir.resolve("map.bin.tmp"));   // (stands for a folder nobody can write to)
            if (KeptPlanet.write(dir, KEY, map, () -> false)) fault("written where nothing can be written");
            Files.deleteIfExists(dir.resolve("map.bin.tmp"));
            if (KeptPlanet.write(world.resolve("deleted/terrain-diffusion/planet"), KEY, map, () -> false) || Files.exists(world.resolve("deleted")))
                fault("the folder of a deleted world was made again");
        } finally {
            try (Stream<Path> s = Files.walk(world)) {
                for (Path p : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void write(Path dir, Object map) {
        if (!KeptPlanet.write(dir, KEY, map, () -> false)) fault("not written: " + map.getClass());
    }

    private static void refused(Path file, byte[] bytes, String what) throws IOException {
        Files.write(file, bytes);
        LINES.clear();
        if (KeptPlanet.read(file, KEY, Object.class) != null) fault("read all the same: " + what);
        if (LINES.size() != 1) fault("not one line in the log but " + LINES.size() + ": " + what);
    }

    /** A world is opened with this file in it: one line about it, the map made once, and the good file there again at the end. */
    private static void anew(Path world, Path file, byte[] bytes, byte[] good, List<Object> map, String what) throws Exception {
        Files.write(file, bytes);
        LINES.clear();
        int[] made = {0};
        KeptPlanet.open(world.resolve("terrain-diffusion"), 1);
        List<?> got = KeptPlanet.of(KeptPlanet.place, KEY, List.class, () -> {
            made[0]++;
            return map;
        });
        for (int i = 0; i < 2000 && !Arrays.equals(Files.readAllBytes(file), good); i++) Thread.sleep(10);
        KeptPlanet.close();
        if (got != map || made[0] != 1) fault("not made anew: " + what);
        if (!Arrays.equals(Files.readAllBytes(file), good)) fault("the new one is not kept: " + what);
        long about = LINES.stream().filter(l -> l.contains("a new one is made")).count();
        if (about != 1 || LINES.size() > 3) fault("not one line about the file (and one each for making and keeping the new one): " + LINES);
    }

    /** What {@link KeptPlanet} says in the log. */
    private static final List<String> LINES = java.util.Collections.synchronizedList(new ArrayList<>());

    private static void listen() {
        var a = new AbstractAppender("kept", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent e) {
                if (e.getLoggerName().equals(KeptPlanet.class.getName())) LINES.add(e.getMessage().getFormattedMessage() + (e.getThrown() == null ? "" : " with a stack trace"));
            }
        };
        a.start();
        // (a logger of its own: without the game's settings of the log only errors would get through)
        var context = (LoggerContext) LogManager.getContext(false);
        LoggerConfig own = new LoggerConfig(KeptPlanet.class.getName(), Level.INFO, false);
        own.addAppender(a, Level.INFO, null);
        context.getConfiguration().addLogger(KeptPlanet.class.getName(), own);
        context.updateLoggers();
    }

    private static void foreign(Path dir, Path file, String what, Object o) throws IOException {
        write(dir, o);
        if (KeptPlanet.read(file, KEY, Object.class) != null) fault("read all the same: " + what);
    }

    private static void left(Path dir, Path file, byte[] good, String after) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            if (s.count() != 1 || !Arrays.equals(Files.readAllBytes(file), good)) fault("not only the old file is left after " + after);
        }
    }

    /** Tells whether it was made from a file. */
    private static final class Foreign implements Serializable {
        static int read;

        private void readObject(java.io.ObjectInputStream in) {
            read++;
        }
    }

    // ---- the calls

    /** Which methods of the mod can run from one on, by the code of its classes: every override of a method that is called counts. */
    private static final class Calls {
        private record M(String c, String n, String d) {
        }

        private final Map<String, ClassModel> all = new HashMap<>();
        private final Map<String, List<String>> below = new HashMap<>();
        /** Each method that can run, and one that calls it. */
        final Map<M, M> from = new LinkedHashMap<>();
        private final Deque<M> todo = new ArrayDeque<>();

        Calls(Path dir) throws IOException {
            try (Stream<Path> s = Files.walk(dir.resolve(ROOT))) {
                for (Path f : (Iterable<Path>) s.filter(x -> x.toString().endsWith(".class"))::iterator) {
                    ClassModel m = ClassFile.of().parse(Files.readAllBytes(f));
                    all.put(m.thisClass().asInternalName(), m);
                }
            }
            for (ClassModel m : all.values()) {
                String c = m.thisClass().asInternalName();
                m.superclass().ifPresent(s -> below.computeIfAbsent(s.asInternalName(), k -> new ArrayList<>()).add(c));
                for (ClassEntry i : m.interfaces()) below.computeIfAbsent(i.asInternalName(), k -> new ArrayList<>()).add(c);
            }
        }

        Set<String> classes() {
            Set<String> out = new TreeSet<>();
            for (M m : from.keySet()) out.add(m.c.substring(ROOT.length()));
            return out;
        }

        boolean isEnum(String c) {
            ClassModel m = all.get(ROOT + c);
            return m != null && m.flags().has(AccessFlag.ENUM);
        }

        String caller(String c) {
            for (Map.Entry<M, M> e : from.entrySet()) if (e.getKey().c.equals(ROOT + c)) return e.getValue() == null ? "-" : name(e.getValue());
            return "?";
        }

        void follow(String c, String n) {
            first(ROOT + c, null);
            for (MethodModel m : all.get(ROOT + c).methods()) if (m.methodName().equalsString(n)) add(ROOT + c, n, m.methodType().stringValue(), null);
            while (!todo.isEmpty()) {
                M m = todo.poll();
                for (MethodModel mm : all.get(m.c).methods())
                    if (mm.methodName().equalsString(m.n) && mm.methodType().equalsString(m.d) && mm.code().isPresent())
                        for (CodeElement e : mm.code().get()) element(m, e);
            }
        }

        private static String name(M m) {
            return m.c.substring(ROOT.length()) + "." + m.n;
        }

        private void element(M m, CodeElement e) {
            switch (e) {
                case InvokeInstruction v -> {
                    String o = v.owner().asInternalName();
                    if (o.startsWith(ROOT) && BY_VALUE.contains(name(new M(o, v.name().stringValue(), "")))) break;
                    if (v.opcode() == Opcode.INVOKESTATIC) first(o, m);
                    call(o, v.name().stringValue(), v.type().stringValue(), v.opcode() == Opcode.INVOKEVIRTUAL || v.opcode() == Opcode.INVOKEINTERFACE, m);
                }
                case FieldInstruction f -> {
                    String o = f.owner().asInternalName(), n = f.name().stringValue();
                    if (!all.containsKey(o) || f.opcode() == Opcode.GETFIELD || f.opcode() == Opcode.PUTFIELD) break;
                    first(o, m);
                    if (f.opcode() == Opcode.PUTSTATIC && !m.n.equals("<clinit>")) fault(name(m) + " changes " + o + "." + n + ": a map that is read does not");
                    String id = o.substring(ROOT.length()) + "." + n;
                    if (f.opcode() == Opcode.GETSTATIC && !SWITCHES.contains(id) && !id.startsWith("pipeline/SyntheticMapFactory.cached"))
                        for (FieldModel x : all.get(o).fields())
                            if (x.fieldName().equalsString(n) && !x.flags().has(AccessFlag.FINAL)) fault(name(m) + " reads " + id + ", which can change and is not in the key");
                }
                case NewObjectInstruction n -> {
                    String o = n.className().asInternalName();
                    if (!all.containsKey(o)) break;
                    first(o, m);
                    // what Java itself may call on it: all methods of a class that extends or implements one of Java's
                    ClassModel k = all.get(o);
                    boolean java = k.interfaces().stream().anyMatch(i -> !all.containsKey(i.asInternalName()))
                            || k.superclass().filter(s -> !all.containsKey(s.asInternalName()) && !s.asInternalName().equals("java/lang/Object")).isPresent();
                    boolean onlyWritten = k.interfaces().stream().allMatch(i -> all.containsKey(i.asInternalName()) || i.asInternalName().equals("java/io/Serializable"))
                            && k.superclass().filter(s -> !s.asInternalName().equals("java/lang/Object")).isEmpty();
                    if (java && !onlyWritten)
                        for (MethodModel x : k.methods()) {
                            String xn = x.methodName().stringValue();
                            if (!xn.startsWith("<") && !xn.startsWith("lambda$") && !x.flags().has(AccessFlag.STATIC)) add(o, xn, x.methodType().stringValue(), m);
                        }
                }
                case InvokeDynamicInstruction d -> {
                    for (ConstantDesc c : d.bootstrapArgs())
                        if (c instanceof DirectMethodHandleDesc h) {
                            String o = h.owner().descriptorString();
                            first(o.substring(1, o.length() - 1), m);
                            call(o.substring(1, o.length() - 1), h.methodName(), h.lookupDescriptor(), true, m);
                        }
                }
                default -> {
                }
            }
        }

        private void add(String c, String n, String d, M by) {
            M m = new M(c, n, d);
            if (from.containsKey(m)) return;
            from.put(m, by);
            todo.add(m);
        }

        /** The code that runs when a class is used for the first time. */
        private void first(String c, M by) {
            for (String k = c; k != null && all.containsKey(k); k = above(k)) if (has(k, "<clinit>", "()V")) add(k, "<clinit>", "()V", by);
        }

        private void call(String o, String n, String d, boolean virtual, M by) {
            if (!all.containsKey(o)) return;
            boolean found = false;
            for (String k = o; k != null && all.containsKey(k) && !found; k = above(k))
                if (has(k, n, d)) {
                    add(k, n, d, by);
                    found = true;
                }
            if (!found) for (ClassEntry i : all.get(o).interfaces()) if (all.containsKey(i.asInternalName()) && has(i.asInternalName(), n, d)) add(i.asInternalName(), n, d, by);
            if (virtual) overrides(o, n, d, by);
        }

        private void overrides(String c, String n, String d, M by) {
            for (String s : below.getOrDefault(c, List.of())) {
                if (has(s, n, d)) add(s, n, d, by);
                overrides(s, n, d, by);
            }
        }

        private String above(String c) {
            return all.get(c).superclass().map(ClassEntry::asInternalName).orElse(null);
        }

        private boolean has(String c, String n, String d) {
            for (MethodModel m : all.get(c).methods()) if (m.methodName().equalsString(n) && m.methodType().equalsString(d)) return true;
            return false;
        }
    }
}
