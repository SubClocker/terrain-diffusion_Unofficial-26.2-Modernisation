package com.github.xandergos.terraindiffusionmc.village;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Self-checking test: the files of the settlement lists, after a game that was stopped while it wrote and after a power cut.
 * One that is cut short is no list, unfinished ones are deleted when the world is opened, and nothing else is. And files a
 * game wrote with an earlier build (e44af2f, village preview 4 before the monasteries had a form number of their own; the
 * lists of preview 38 have the same version 6) are read as they are: what was decided once stays.
 */
public class SettlementFilesCheck {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static String load(char kind, int x, int z) {
        return SettlementStore.load(kind, x, z, Home.now(), in -> in.readUTF());
    }

    private static List<String> names(Path d) throws IOException {
        try (Stream<Path> s = Files.list(d)) {
            return s.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }

    private static Method method(Class<?> c, String name, Class<?>... of) throws ReflectiveOperationException {
        Method m = c.getDeclaredMethod(name, of);
        m.setAccessible(true);
        return m;
    }

    private static Object ask(Method m, Object... with) {
        try {
            return m.invoke(null, with);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(m.getName(), e.getCause() == null ? e : e.getCause());
        }
    }

    /** The files of an earlier build, laid into a world of the same settings: read, and written again as they were. */
    private static void earlier(Path d) throws Exception {
        String[] files = {"r.1.-1.dat", "l.0.-1.dat", "w.4.-5.dat", "m.1.-1.dat"};
        Files.createDirectories(d);
        for (String f : files) try (InputStream in = SettlementFilesCheck.class.getResourceAsStream("/settlements6/" + f)) {
            Files.write(d.resolve(f), in.readAllBytes());
        }
        java.util.Map<String, byte[]> was = new java.util.HashMap<>();
        for (String f : files) was.put(f, Files.readAllBytes(d.resolve(f)));
        SettlementStore.open(d);
        Home.next(d, ByteBuffer.wrap(was.get("r.1.-1.dat")).getLong(8));   // (the settings of that world)
        Home h = Home.now();
        Method villages = method(SettlementIndex.class, "read", DataInputStream.class), lights = method(CoastLights.class, "read", DataInputStream.class, Home.class),
                houses = method(Monasteries.class, "read", DataInputStream.class, Home.class), roads = method(RoadBook.class, "region", Home.class, int.class, int.class);
        Object r = SettlementStore.load('r', 1, -1, h, in -> ask(villages, in)), l = SettlementStore.load('l', 0, -1, h, in -> ask(lights, in, h));
        check("the villages and the lights an earlier build kept are read", r != null && l != null);
        if (r == null || l == null) return;
        Object old = SettlementStore.load('m', 1, -1, h, in -> ask(houses, in, h));
        check("its monasteries are decided anew", old == null);
        int side = Terrain.size() * 16, n = 0;
        Object w = ask(roads, h, 4 * side + 1, -5 * side + 1);
        for (Object kind : (List<?>) value(w, "all")) n += ((java.util.Map<?, ?>) kind).size();
        check("its roads are read, " + n + " tiles, places and ways", n > 0 && !(boolean) value(w, "closed") && n + ((List<?>) value(w, "others")).size() == ByteBuffer.wrap(was.get("w.4.-5.dat")).getInt(16));

        // whatever had been left out or read wrongly would be missing now
        for (String f : List.of("r.1.-1.dat", "l.0.-1.dat")) Files.delete(d.resolve(f));
        ask(method(SettlementIndex.class, "save", int.class, int.class, r.getClass(), Home.class), 1, -1, r, h);
        ask(method(CoastLights.class, "save", int.class, int.class, l.getClass(), Home.class), 0, -1, l, h);
        SettlementStore.flush();
        for (String f : List.of("r.1.-1.dat", "l.0.-1.dat")) check(f + " is written again byte by byte as it was, " + was.get(f).length, Files.exists(d.resolve(f)) && java.util.Arrays.equals(was.get(f), Files.readAllBytes(d.resolve(f))));
    }

    private static Object value(Object o, String name) throws ReflectiveOperationException {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    public static void main(String[] args) throws Exception {
        Path d = Files.createTempDirectory("settlements");
        SettlementStore.open(d);
        for (char k : "rlm".toCharArray()) for (int x = -1; x < 2; x++) {
            String what = "kind " + k + " " + x + " with some words, so that there is something to cut";
            SettlementStore.save(k, x, -3, Home.now(), out -> out.writeUTF(what));
        }
        SettlementStore.open(d);
        List<String> all = names(d);
        check("nine files are written, none is unfinished", all.size() == 9 && all.stream().allMatch(f -> f.endsWith(".dat")));
        check("each is read as it was", load('m', -1, -3).startsWith("kind m -1") && load('r', 1, -3).startsWith("kind r 1"));

        int read = 0, n = 0;
        for (String f : all) {
            byte[] b = Files.readAllBytes(d.resolve(f));
            for (int cut : new int[]{0, 1, 23, b.length / 2, b.length - 1}) {
                Files.write(d.resolve(f), java.util.Arrays.copyOf(b, cut));
                String[] p = f.split("\\.");
                if (load(p[0].charAt(0), Integer.parseInt(p[1]), Integer.parseInt(p[2])) != null) read++;
                n++;
            }
            Files.write(d.resolve(f), b);
        }
        check(n + " files cut short, none of them is a list", read == 0);

        String[] ours = {"r.0.-3.dat.new", "l.12.5.dat.new", "m.-1.-3.dat.new"},
                others = {"r.0.-3.dat.new.txt", "r.0.dat.new", "x.0.1.dat.new", "notes.new", "R.0.1.dat.new", "r.0.1.dat.new ", "r.a.1.dat.new"};
        for (String f : ours) Files.write(d.resolve(f), new byte[f.length() % 3 * 100]);
        for (String f : others) Files.write(d.resolve(f), new byte[5]);
        Files.createDirectory(d.resolve("r.9.9.dat.new"));
        SettlementStore.open(null);
        check("while no world is open nothing is touched", names(d).size() == 9 + ours.length + others.length + 1);
        SettlementStore.open(d);
        List<String> left = names(d);
        check("unfinished files are gone when the world is opened", Stream.of(ours).noneMatch(left::contains));
        check("nothing else is: " + left.size(), left.containsAll(all) && left.containsAll(List.of(others)) && left.contains("r.9.9.dat.new") && left.size() == 9 + others.length + 1);
        check("a world without a folder opens", opens(d.resolve("none")));

        // finished when another world is open already: each into its own folder, and at once
        Path one = Files.createDirectory(d.resolve("one")), two = d.resolve("two"), gone = d.resolve("gone");
        SettlementStore.open(one);
        Home was = Home.now();
        SettlementStore.save('r', 1, 1, was, out -> out.writeUTF("early"));
        SettlementStore.open(two);
        SettlementStore.save('r', 2, 2, was, out -> out.writeUTF("late"));
        check("a region that is ready when its world is closed goes to its own folder", names(one).equals(List.of("r.1.1.dat", "r.2.2.dat")) && !Files.exists(two));
        SettlementStore.open(one);
        SettlementStore.save('r', 1, 1, was, out -> out.writeUTF("too late"));
        check("the same world opened again is not written over", "early".equals(load('r', 1, 1)) && "late".equals(load('r', 2, 2)));
        SettlementStore.open(gone);
        was = Home.now();
        SettlementStore.open(two);
        SettlementStore.save('r', 3, 3, was, out -> out.writeUTF("deleted"));
        check("a world that was deleted does not come back", !Files.exists(gone));

        Path maps = Files.createDirectory(d.resolve("maps"));
        for (String f : List.of("4d.dat.new", "fffffff0a0b1c2d3.dat.new", "4d.dat", "4d.dat.new.bak", "zz.dat.new")) Files.write(maps.resolve(f), new byte[3]);
        TownMap.open(maps);
        check("unfinished town maps go the same way, and only they: " + names(maps), names(maps).equals(List.of("4d.dat", "4d.dat.new.bak", "zz.dat.new")));
        check("a town map of three bytes is none", TownMap.of(77) == null);
        TownMap.open(null);
        earlier(d.resolve("earlier"));
        SettlementStore.open(null);
        try (Stream<Path> s = Files.walk(d)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        }
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static boolean opens(Path d) {
        SettlementStore.open(d);
        return load('r', 0, 0) == null && !Files.exists(d);
    }
}
