package com.github.xandergos.terraindiffusionmc.village;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Self-checking test: the files of the settlement lists, after a game that was stopped while it wrote and after a power cut.
 * One that is cut short is no list, unfinished ones are deleted when the world is opened, and nothing else is.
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
