package com.github.xandergos.terraindiffusionmc.explorer;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * Self-checking test: the files the explorer keeps, cut short as a power cut can leave them. What players have written is
 * never written over, tiles are made again, and unfinished ones do not pile up.
 */
public class ExplorerFilesCheck {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static List<String> names(Path d) throws IOException {
        try (Stream<Path> s = Files.walk(d)) {
            return s.filter(Files::isRegularFile).map(f -> d.relativize(f).toString().replace('\\', '/')).sorted().toList();
        }
    }

    interface Kept {
        void load(Path f);

        int size();

        void forget();
    }

    private static int count(Class<?> c, String field) {
        try {
            var f = c.getDeclaredField(field);
            f.setAccessible(true);
            return f.get(null) instanceof java.util.Map<?, ?> m ? m.size() : ((List<?>) f.get(null)).size();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void written(String what, Path f, String text, int n, Kept k) throws IOException {
        ExplorerFiles.write(f, text);
        k.load(f);
        check(what + " are read: " + k.size(), k.size() == n);
        k.forget();
        byte[] b = Files.readAllBytes(f);
        int kept = 0, m = 0;
        for (int cut : new int[]{0, 1, b.length / 2, b.length - 3}) {
            byte[] part = Arrays.copyOf(b, cut);
            Files.write(f, part);
            k.load(f);
            if (k.size() != 0) check(what + " cut to " + cut + " bytes are none", false);
            Path aside = f.resolveSibling(f.getFileName() + ".damaged" + (m++ == 0 ? "" : "-" + m));
            if (!Files.exists(f) && Files.exists(aside) && Arrays.equals(Files.readAllBytes(aside), part)) kept++;
            k.forget();
        }
        check(what + " cut short " + m + " times: no error, and each damaged file is kept beside", kept == m);
        ExplorerFiles.write(f, text);
        k.load(f);
        String last = f.getFileName() + ".damaged-" + m, name = what;
        check("the page is told of each, the last is kept as " + last, ExplorerFiles.damaged().size() == m && ExplorerFiles.damaged().get(m - 1).get("kept").equals(last) && ExplorerFiles.damaged().stream().allMatch(q -> q.get("what").equals(name)));
        ExplorerFiles.forget();
        check("new " + what + " can be written after that, " + names(f.getParent()).size() + " files", k.size() == n && !Files.exists(f.resolveSibling(f.getFileName() + ".tmp")));
        k.forget();
    }

    public static void main(String[] args) throws Exception {
        Path d = Files.createTempDirectory("explorer");
        written("names", d.resolve("n/explorer_names.json"), "{\"version\":1,\"names\":{\"river:10:-20\":\"Br\u00fchl\",\"peak:1:2\":\"Tooth\"}}", 2, new Kept() {
            public void load(Path f) { ExplorerNames.ensureLoaded(f); }

            public int size() { return count(ExplorerNames.class, "NAMES"); }

            public void forget() { ExplorerNames.forget(); }
        });
        JsonObject w = new JsonObject();
        w.addProperty("name", "Camp");
        w.addProperty("x", 5);
        w.addProperty("y", 70);
        w.addProperty("z", -9);
        w.addProperty("color", "#ff0000");
        w.addProperty("id", "0123456789abcdef0123456789abcdef");
        written("waypoints", d.resolve("w/explorer_waypoints.json"), "{\"version\":1,\"waypoints\":[" + w + "]}", 1, new Kept() {
            public void load(Path f) { ExplorerWaypoints.ensureLoaded(f); }

            public int size() { return count(ExplorerWaypoints.class, "LIST"); }

            public void forget() { ExplorerWaypoints.forget(); }
        });

        Path cache = d.resolve("cache");
        System.setProperty("terrain-diffusion.explorer.cache", cache.toString());
        System.setProperty("terrain-diffusion.explorer.build", "test");
        byte[] tile = "ground of a tile, ".repeat(400).getBytes(StandardCharsets.UTF_8);
        ExplorerTileStore.put("a world-1", "b:2:5:-7", tile);
        ExplorerTileStore.put("a world-1", "w:33:4", tile);
        List<String> l = names(cache);
        check("two tiles and the note of their world are kept: " + l, l.size() == 3);
        check("a tile comes back as it was", Arrays.equals(tile, ExplorerTileStore.get("a world-1", "b:2:5:-7")) && Arrays.equals(tile, ExplorerTileStore.get("a world-1", "w:33:4")));
        Path top = cache.resolve(l.get(0).substring(0, l.get(0).indexOf('/'))), one = top.resolve(l.stream().filter(f -> f.contains("/b2/")).findFirst().orElseThrow().substring(top.getFileName().toString().length() + 1));
        byte[] b = Files.readAllBytes(one);
        int none = 0, again = 0, n = 0;
        for (int cut : new int[]{0, 1, b.length / 2, b.length - 1}) {
            Files.write(one, Arrays.copyOf(b, cut));
            if (ExplorerTileStore.get("a world-1", "b:2:5:-7") == null && !Files.exists(one)) none++;
            ExplorerTileStore.put("a world-1", "b:2:5:-7", tile);
            if (Arrays.equals(tile, ExplorerTileStore.get("a world-1", "b:2:5:-7"))) again++;
            n++;
        }
        check("a tile cut short " + n + " times is none, and is kept again when it is made", none == n && again == n);
        Files.write(top.resolve("t123456.tmp"), new byte[50]);
        Files.write(top.resolve("text.tmp"), new byte[50]);
        Files.write(top.resolve("world.txt"), new byte[0]);
        ExplorerTileStore.close();
        check("after a restart the tiles are there", Arrays.equals(tile, ExplorerTileStore.get("a world-1", "w:33:4")));
        List<String> after = names(top);
        check("the unfinished tile is gone and nothing else: " + after, after.size() == 4 && after.contains("text.tmp") && !after.contains("t123456.tmp"));
        check("the note of the world is whole again", Files.readString(top.resolve("world.txt")).equals("a world"));
        try (Stream<Path> s = Files.walk(d)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        }
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
