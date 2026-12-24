package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers;
import com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers.Course;
import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * Self-checking test of the rivers on the finished ground as the maps keep and draw them ({@link ExplorerCourses},
 * {@link ExplorerRivers}); run its main, a few seconds. With a folder as argument it leaves there what a page is sent.
 */
public final class ExplorerCoursesCheck {
    private static final int CELLS = HydroNetwork.CELL, SIDE = CELLS * FinishedRivers.PARTS, EAST_STEP = 4;
    private static int bad;

    private ExplorerCoursesCheck() {
    }

    private static void check(String what, boolean ok, Object got) {
        System.out.println((ok ? "PASS " : "FAIL ") + what + "   [" + got + "]");
        if (!ok) bad++;
    }

    /** A straight river between two places of a cell (cells from its corner), in {@code n} points. */
    private static Course river(int start, int startWith, int end, int endWith, double r0, double c0, double r1, double c1, int n, float q, float w) {
        int[] row = new int[n], col = new int[n];
        float[] m = new float[n], b = new float[n];
        for (int i = 0; i < n; i++) {
            double t = i / (n - 1.0);
            row[i] = (int) Math.round((r0 + t * (r1 - r0)) * SIDE);
            col[i] = (int) Math.round((c0 + t * (c1 - c0)) * SIDE);
            m[i] = q;
            b[i] = w;
        }
        return new Course(0, 0, start, startWith, end, endWith, row, col, m, b);
    }

    private static FinishedRivers cell(int ci, int cj, Course... l) {
        return new FinishedRivers(FinishedRivers.FORM, ci, cj, List.of(l), List.of());
    }

    private static boolean same(List<Course> a, List<Course> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Course u = a.get(i), v = b.get(i);
            if (u.start() != v.start() || u.end() != v.end() || u.startWith() != v.startWith() || u.endWith() != v.endWith()
                    || !Arrays.equals(u.row(), v.row()) || !Arrays.equals(u.col(), v.col()) || !Arrays.equals(u.discharge(), v.discharge()) || !Arrays.equals(u.width(), v.width())) return false;
        }
        return true;
    }

    private static void otherWorld() throws Exception {
        var m = WorldCaches.class.getDeclaredMethod("empty");
        m.setAccessible(true);
        m.invoke(null);
    }

    /** The cells kept in a world's folder, as a game that opens it finds them. */
    private static List<String> there(Path dir) throws Exception {
        ExplorerCourses.forget();
        List<String> l = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            for (Path f : s.sorted().toList()) {
                String[] n = f.getFileName().toString().replace(".bin", "").split("_");
                int a = Integer.parseInt(n[0]), b = Integer.parseInt(n[1]);
                for (int i = 0; i < 1024; i++) if (ExplorerCourses.cell("there" + dir, dir, a * 32 + i / 32, b * 32 + i % 32) != null) l.add(a * 32 + i / 32 + ":" + (b * 32 + i % 32));
            }
        }
        ExplorerCourses.forget();
        return l;
    }

    private static boolean none(String key) {
        ExplorerCourses.close();
        boolean none = ExplorerCourses.cell(key, -3, 41) == null;
        return none;
    }

    private static boolean seen(int ci, int cj) throws Exception {
        for (int i = 0; i < 100; i++, Thread.sleep(20)) if (ExplorerCourses.cell(ExplorerTiles.worldKey(), ci, cj) != null) return true;
        return false;
    }

    private static void opened(Path dir) {
        ExplorerCourses.opening(dir);
        ExplorerCourses.open();
    }

    /** Blocks of an answer: {a, b, rev, cells}; its stamp first. */
    private static List<int[]> heads(byte[] d) {
        ByteBuffer in = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        List<int[]> out = new ArrayList<>();
        out.add(new int[]{in.getInt()});
        for (int n = in.getInt(); n > 0; n--) {
            int[] h = {in.getInt(), in.getInt(), in.getInt(), in.getInt()};
            for (int i = 0; i < h[3]; i++) {
                in.getShort();
                int len = in.getInt();
                in.position(in.position() + len);
            }
            out.add(h);
        }
        return in.hasRemaining() ? List.of() : out;
    }

    private static String show(List<double[]> way) {
        if (way == null) return "none";
        double[] a = way.get(0), b = way.get(way.size() - 1);
        return String.format(java.util.Locale.ROOT, "%d points, %.2f %.2f to %.2f %.2f", way.size(), a[0], a[1], b[0], b[1]);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("courses");
        Path dir = root.resolve("world").resolve("finished_rivers"), other = root.resolve("other").resolve("finished_rivers");
        System.setProperty("terrain-diffusion.explorer.cache", root.resolve("tiles").toString());
        System.setProperty("terrain-diffusion.explorer.build", "check");
        WorldCachesCheck.game();
        opened(dir);
        String key = ExplorerTiles.worldKey();

        // ---- a record as bytes
        FinishedRivers f = cell(-3, 41,
                river(FinishedRivers.EAST, -1, FinishedRivers.WEST, -1, 0.4, 1, 0.6, 0, 33, 500, 300),
                river(FinishedRivers.NOTHING, -1, FinishedRivers.COURSE, 0, 0.1, 0.2, 0.55, 0.25, 9, 5, 20));
        byte[] b = ExplorerCourses.bytes(f);
        ExplorerCourses.keep(key, dir, -3, 41, b);
        ExplorerCourses.Cell c = ExplorerCourses.cell(key, -3, 41);
        check("a record comes back from the disk as it was", c != null && same(c.courses(), f.courses()), b.length + " bytes");
        check("the cell beside is not finished", ExplorerCourses.cell(key, -3, 42) == null, "");
        ExplorerCourses.write();
        ExplorerCourses.forget();
        c = ExplorerCourses.cell(key, -3, 41);
        check("also by another game", c != null && same(c.courses(), f.courses()), there(dir));
        check("nor is it in another world", ExplorerCourses.cell("1" + key, -3, 41) == null && ExplorerCourses.cell(key, other, -3, 41) == null, "");
        check("nor when none is open", none(key), "");

        opened(dir);

        // ---- what a page is sent
        int[] far = {5, 5, 0}, here = {-1, 1, 0};
        byte[] all = ExplorerCourses.answer(key, List.of(here, far), 0);
        List<int[]> h = heads(all);
        int stamp = h.get(0)[0], rev = h.get(1)[2];
        check("a page gets the finished cells of the blocks it asks for", h.size() == 3 && h.get(1)[3] == 1 && h.get(2)[3] == 0, all.length + " bytes");
        h = heads(ExplorerCourses.answer(key, List.of(new int[]{-1, 1, rev}), stamp));
        check("and then nothing more", h.size() == 2 && h.get(1)[3] == 0, "");
        ExplorerCourses.keep(key, dir, -3, 41, b);
        h = heads(ExplorerCourses.answer(key, List.of(new int[]{-1, 1, rev}), stamp));
        check("also when the cell is finished again as it was", h.get(1)[3] == 0, "");
        ExplorerCourses.keep(key, dir, -4, 40, ExplorerCourses.bytes(cell(-4, 40)));
        h = heads(ExplorerCourses.answer(key, List.of(new int[]{-1, 1, rev}), stamp));
        check("a cell finished since then comes alone", h.get(1)[3] == 1 && h.get(1)[2] > rev, "");
        check("a finished cell without a river is known as that", ExplorerCourses.cell(key, -4, 40).courses().isEmpty(), "");
        h = heads(ExplorerCourses.answer(key, List.of(new int[]{-1, 1, 1 << 20}), stamp + 1));
        check("a page of another run gets them all", h.get(0)[0] == stamp && h.get(1)[3] == 2, "");
        ExplorerCourses.forget();
        h = heads(ExplorerCourses.answer(key, List.of(new int[]{-1, 1, 1 << 20}), stamp));
        check("and so does every page after the server let go of them", h.get(0)[0] != stamp && h.get(1)[3] == 2, "");

        // ---- damaged files, and records of another kind
        ExplorerCourses.forget();
        Path file = dir.resolve("-1_1.bin");
        byte[] d = Files.readAllBytes(file);
        int none = 0;
        for (int cut : new int[]{0, 1, d.length / 2, d.length - 1}) {
            Files.write(file, Arrays.copyOf(d, cut));
            ExplorerCourses.forget();
            if (ExplorerCourses.cell(key, -3, 41) == null) none++;
        }
        check("a file cut short has no finished cells", none == 4, none + " of 4");
        ExplorerCourses.keep(key, dir, -3, 40, b);
        ExplorerCourses.forget();
        check("it is written anew with the next one", ExplorerCourses.cell(key, -3, 40) != null, there(dir));
        byte[] form = b.clone(), old = b.clone(), free = b.clone();
        form[0]++;
        old[0]--;
        free[1]++;
        List<byte[]> wrong = new ArrayList<>(List.of(form, old, free));
        for (int cut : new int[]{0, 5, 6, 20, b.length / 2, b.length - 1, b.length + 1}) wrong.add(Arrays.copyOf(b, cut));
        for (int i = 0; i < wrong.size(); i++) ExplorerCourses.keep(key, dir, -20, 40 + i, wrong.get(i));
        ExplorerCourses.keep(key, dir, -3, 41, b);
        List<String> l0 = there(dir);
        check("records of another form are left out, and those that are shorter or longer than they say", l0.equals(List.of("-3:40", "-3:41")), l0);

        // ---- whose world
        ExplorerCourses.close();
        ExplorerCourses.take(cell(100, 1));
        ExplorerCourses.settle();
        check("with no world open nothing is kept", there(dir).equals(l0), "");
        ExplorerCourses.opening(other);
        ExplorerCourses.take(cell(100, 2));   // a straggler of the world before
        otherWorld();
        ExplorerCourses.take(cell(100, 3));   // the search for the spawn
        ExplorerCourses.open();
        ExplorerCourses.take(cell(100, 4));
        ExplorerCourses.settle();
        check("what was finished while the world opened is kept, but not what belonged to the last one", there(other).equals(List.of("100:3", "100:4")), there(other));
        otherWorld();
        ExplorerCourses.take(cell(100, 5));
        check("a map sees it at once, whatever is on the disk", seen(100, 5), "");
        otherWorld();   // an option of the world has changed: its maps have another key, its ground stands
        ExplorerCourses.take(cell(200, 5));
        ExplorerCourses.close();
        ExplorerCourses.take(cell(100, 6));
        ExplorerCourses.settle();
        List<String> l1 = there(other);
        check("terrain made anew for the open world goes on being kept, but nothing after the world is closed", l1.equals(List.of("100:3", "100:4", "100:5", "200:5")), l1);
        check("and the first world is as it was", there(dir).equals(l0), "");
        opened(dir);

        // ---- many at once
        for (int i = 0; i < 900; i++) ExplorerCourses.take(cell(3000 + i / 30, 3000 + i % 30, f.courses().toArray(new Course[0])));
        long t = System.nanoTime();
        ExplorerCourses.settle();
        int all900 = 0;
        for (String x : there(dir)) if (x.startsWith("30")) all900++;
        check("900 cells at once are written", all900 == 900, (System.nanoTime() - t) / 1_000_000 + " ms, " + Files.size(dir.resolve("93_93.bin")) / 1024 + " KB in one file");

        // ---- memory
        Course wide = river(FinishedRivers.WEST, -1, FinishedRivers.EAST, -1, 0.5, 0, 0.5, 1, 6000, 9, 40);
        for (int i = 0; i < 160; i++) {
            ExplorerCourses.cell(key, 1000 + 32 * i, 0);
            ExplorerCourses.keep(key, dir, 1000 + 32 * i, 0, ExplorerCourses.bytes(cell(1000 + 32 * i, 0, wide)));
        }
        var kf = ExplorerCourses.class.getDeclaredField("kept");
        kf.setAccessible(true);
        var bf = kf.get(null).getClass().getDeclaredField("bytes");
        bf.setAccessible(true);
        int held = bf.getInt(kf.get(null)), there = 0;
        for (int i = 0; i < 160; i++) if (ExplorerCourses.cell(key, 1000 + 32 * i, 0).courses().size() == 1) there++;
        check("of 160 large records only some stay in memory, and all can be read", held < 6 << 20 && there == 160, held / 1024 + " KB, " + there);

        // ---- through a cell
        Course in = river(FinishedRivers.NORTH, -1, FinishedRivers.COURSE, 1, 0, 0.3, 0.5, 0.5, 11, 100, 80),
                main = river(FinishedRivers.WEST, -1, FinishedRivers.SOUTH, -1, 0.5, 0, 1, 1, 21, 400, 160),
                small = river(FinishedRivers.NORTH, -1, FinishedRivers.NOTHING, -1, 0, 0.8, 0.2, 0.8, 5, 3, 14);
        List<Course> l = List.of(in, main, small);
        List<double[]> w = ExplorerCourses.way(l, FinishedRivers.NORTH, FinishedRivers.SOUTH, true);
        check("a river goes on along the one it joins", w != null && Math.abs(w.get(0)[1] - 0.3) < 0.001 && w.get(w.size() - 1)[0] == 1 && w.size() > 20 && w.size() < 28, show(w));
        w = ExplorerCourses.way(l, FinishedRivers.NORTH, -1, false);
        check("or ends there", w != null && w.size() == 11, show(w));
        check("one that the ground does not have has no way", ExplorerCourses.way(l, FinishedRivers.EAST, FinishedRivers.NORTH, true) == null, "");
        w = ExplorerCourses.way(l, -1, FinishedRivers.SOUTH, true);
        check("one that rises here begins with what leaves", w != null && w.size() == 21, show(w));
        w = ExplorerCourses.way(List.of(river(FinishedRivers.WEST, -1, FinishedRivers.LAKE, -1, 0.5, 0, 0.5, 0.3, 5, 90, 70),
                river(FinishedRivers.LAKE, -1, FinishedRivers.NOTHING, -1, 0.4, 0.4, 0.2, 0.4, 5, 2, 10),
                river(FinishedRivers.LAKE, -1, FinishedRivers.EAST, -1, 0.5, 0.7, 0.5, 1, 5, 95, 75)), FinishedRivers.WEST, FinishedRivers.EAST, true);
        check("over a lake and out of it", w != null && w.size() == 10 && w.get(9)[1] == 1, show(w));
        w = ExplorerCourses.way(List.of(river(FinishedRivers.WEST, -1, FinishedRivers.COURSE, 1, 0.5, 0, 0.5, 0.5, 5, 90, 70),
                river(FinishedRivers.NOTHING, -1, FinishedRivers.COURSE, 0, 0.5, 0.5, 0.4, 0.2, 5, 90, 70)), FinishedRivers.WEST, FinishedRivers.EAST, true);
        check("two that name each other come to an end", w != null && w.size() < 11, show(w));

        // ---- a river's line: the network's cells, and between them its course on the ground
        ExplorerRivers.Atlas at = new ExplorerRivers.Atlas(key, 0, false, 8, null);
        double cs = CELLS * 8;
        for (int j : new int[]{202, 203}) ExplorerCourses.keep(key, dir, 200, j, ExplorerCourses.bytes(cell(200, j,
                river(FinishedRivers.WEST, -1, FinishedRivers.EAST, -1, 0.25, 0, 0.25, 1, 9, 400, 170))));
        ExplorerCourses.keep(key, dir, 200, 205, ExplorerCourses.bytes(cell(200, 205, small)));
        List<Long> cells = new ArrayList<>();
        List<ExplorerRivers.Node> nodes = new ArrayList<>();
        for (int j = 200; j < 208; j++) {
            cells.add(ExplorerRivers.key(200, j));
            nodes.add(new ExplorerRivers.Node(EAST_STEP, HydroNetwork.RIVER, 400));
        }
        List<Object> line = ExplorerRivers.line(at, new ExplorerRivers.Stem(cells, nodes, Long.MIN_VALUE, true, 1, "sea"), true, k -> true);
        StringBuilder kinds = new StringBuilder();
        boolean on = true;
        double last = -1;
        for (Object p : line) {
            List<?> q = (List<?>) p;
            int kind = q.size() > 3 ? ((Number) q.get(3)).intValue() : 0;
            kinds.append(kind);
            double x = ((Number) q.get(0)).doubleValue(), z = ((Number) q.get(1)).doubleValue();
            on &= x >= last && z == (kind == 1 ? 200.25 : 200.5) * cs;
            last = x;
        }
        check("its line follows the ground where that is finished, and says where the river is missing", kinds.toString().equals("00" + "1".repeat(18) + "0" + "2" + "00") && on, kinds);
        List<?> first = (List<?>) line.get(2);
        check("in blocks of the world", ((Number) first.get(0)).doubleValue() == 202 * cs && ((Number) first.get(2)).intValue() == 170, first);

        // ---- over a planet's seam
        WorldPlanet.set(WorldPlanet.CURRENT, ContinentSize.EARTH, 8);
        int half = WorldPlanet.PERIOD_CELLS / 2;
        ExplorerRivers.Atlas pl = new ExplorerRivers.Atlas(key, 0, true, 8, null);
        cells.clear();
        nodes.clear();
        for (int j = half - 2; j < half + 2; j++) {
            cells.add(ExplorerRivers.key(40, pl.wrap(j)));
            nodes.add(new ExplorerRivers.Node(EAST_STEP, HydroNetwork.RIVER, 400));
        }
        ExplorerCourses.keep(key, dir, 40, pl.wrap(half), ExplorerCourses.bytes(cell(40, pl.wrap(half), river(FinishedRivers.WEST, -1, FinishedRivers.EAST, -1, 0.25, 0, 0.25, 1, 9, 400, 170))));
        line = ExplorerRivers.line(pl, new ExplorerRivers.Stem(cells, nodes, Long.MIN_VALUE, true, 1, "sea"), true, k -> true);
        double step = 0, was = ((Number) ((List<?>) line.get(0)).get(0)).doubleValue();
        for (Object p : line) {
            double x = ((Number) ((List<?>) p).get(0)).doubleValue();
            step = Math.max(step, Math.abs(x - was));
            was = x;
        }
        check("a line goes on over the planet's seam", line.size() == 12 && step <= cs + 1, line.size() + " points, longest step " + step);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 8);

        // ---- a picture: a river from (16, 4) east to the sea at (16, 20), with (16, 9) and (16, 10) finished, (16, 14) without it
        String world = ExplorerTiles.worldKey();
        ExplorerRivers.Block k = new ExplorerRivers.Block(0, 0);
        Arrays.fill(k.dir, (byte) -1);
        for (int i = 0; i < 32 * 32; i++) if (i / 32 != 16 || i % 32 < 4) k.flags[i] = 0;
        for (int j = 4; j < 20; j++) {
            int i = 16 * 32 + j;
            k.dir[i] = EAST_STEP;
            k.flags[i] = (byte) HydroNetwork.RIVER;
            k.order[i] = 3;
            k.q[i] = 400;
        }
        for (int i = 0; i < 32; i++) for (int j = 20; j < 32; j++) k.flags[i * 32 + j] = (byte) HydroNetwork.SEA;
        ExplorerTileStore.put(world, "r:0:0", k.bytes());
        ExplorerCourses.keep(world, dir, 16, 9, ExplorerCourses.bytes(cell(16, 9, river(FinishedRivers.WEST, -1, FinishedRivers.EAST, -1, 0.1, 0, 0.9, 1, 17, 400, 170))));
        ExplorerCourses.keep(world, dir, 16, 10, ExplorerCourses.bytes(cell(16, 10, river(FinishedRivers.WEST, -1, FinishedRivers.EAST, -1, 0.9, 0, 0.7, 1, 17, 400, 170))));
        ExplorerCourses.keep(world, dir, 16, 14, ExplorerCourses.bytes(cell(16, 14)));
        double[] box = {0, 0, 32 * CELLS, 32 * CELLS};
        double whole = 0;
        for (int turn = 0; turn < 2; turn++) {
            ExplorerRivers.Picture p = ExplorerRivers.picture(box, 0, turn == 0 ? 2 : 0.5, () -> false);
            double gap = 0, on9 = 0, covered = 0;
            int in14 = 0;
            double[] prev = null;
            List<double[]> bends = new ArrayList<>(p.bends);
            bends.sort(java.util.Comparator.comparingDouble(q -> q[2]));
            for (double[] q : bends) {
                if (prev != null && !(q[2] > 14 * CELLS - 1 && q[2] < 15 * CELLS + 1)) gap = Math.max(gap, Math.hypot(q[1] - prev[5], q[2] - prev[6]));
                prev = q;
                double m = (q[2] + q[6]) / 2 / CELLS;
                if (m > 14 && m < 15) in14++;
                if (m > 9 && m < 10) on9 = Math.max(on9, Math.abs(q[5] / CELLS - 16 - (0.1 + 0.8 * (q[6] / CELLS - 9))));
                covered += Math.abs(q[6] - q[2]) / CELLS;
            }
            if (turn == 1) {
                check("a fine picture has the ground's rivers", p.laid && on9 < 0.001, bends.size() + " bends, " + on9);
                check("the rough line meets them, and goes on from them", gap < 0.5, gap + " native pixels at most between two bends");
                check("nothing is drawn where the ground has none", in14 == 0, in14);
                check("and all else is there", Math.abs(covered + 1 - whole) < 0.01, covered + " cells long, " + whole);
            } else {
                whole = covered;
                check("a coarse picture keeps the network's line", !p.laid && in14 > 0, bends.size() + " bends");
            }
        }

        // ---- for the page's own test
        if (args.length > 0) {
            Path out = Files.createDirectories(Path.of(args[0]));
            Files.write(out.resolve("map.bin"), ExplorerRivers.blocks(0, 0, 0, 0, 0, 0, false, 0));
            Files.write(out.resolve("ground.bin"), ExplorerCourses.answer(world, List.of(new int[]{0, 0, 0}), 0));
        }
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
        }
        System.exit(bad == 0 ? 0 : 1);
    }
}
