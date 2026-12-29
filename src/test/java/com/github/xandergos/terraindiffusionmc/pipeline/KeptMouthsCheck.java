package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverDelta;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.KeptMouths;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldDeltas;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Self-checking test of a world made before the deltas ({@link KeptMouths}). Run its main four times, one after the other:
 * arguments GAMEDIR as for the golden check, a folder that is empty at first, and 1, 2, 3, again. On made-up ground, with
 * three river mouths of one world: in the first a chunk is made, in the second a port is saved, in the third nothing is:
 * <ul>
 *   <li>the first two have, to the block, the ground, water, current and biomes they have without deltas, the third those of a new world
 *       (but for the depth of the rivers' beds beyond its delta, which stays as it was made);</li>
 *   <li>the same when the world is opened again, after chunks were made in the third too;</li>
 *   <li>without the kept answers the third would be another one then, and a line cut off is as good as none;</li>
 *   <li>outside the blocks that are looked at for a mouth nothing depends on its answer;</li>
 *   <li>a new world asks nothing and writes nothing.</li>
 * </ul>
 */
public final class KeptMouthsCheck {
    private static final int CELL = HydroNetwork.CELL, S = 8, T = 256;
    private static final long WORLD = 4940325895194806924L, SEED = 7L;   // (the second: of the deltas, RiverDeltaCheck#forced)
    /** Three cells with a river mouth, found once by a search round the first. */
    private static final int[][] MOUTHS = {{127, 39}, {138, 41}, {139, 52}};
    private static int bad;
    private static WorldPipeline p;
    private static RiverDeltas all;

    private static void say(boolean good, String text, Object... a) {
        if (!good) bad++;
        System.out.println((good ? "ok    " : "FAIL  ") + String.format(Locale.ROOT, text, a));
    }

    /** A tile of 256 x 256 blocks: ground, water, current and biomes. */
    private static short[][] tile(int z, int x) {
        var t = LocalTerrainProvider.getInstance().fetchHeightmap(z, x, z + T, x + T);
        short[][] o = new short[4][T * T];
        for (int y = 0; y < T; y++) {
            System.arraycopy(t.heightmap[y], 0, o[0], y * T, T);
            if (t.water != null) System.arraycopy(t.water[y], 0, o[1], y * T, T);
            else Arrays.fill(o[1], y * T, y * T + T, LocalTerrainProvider.HeightmapData.NO_WATER);
            if (t.flow != null) System.arraycopy(t.flow[y], 0, o[2], y * T, T);
            System.arraycopy(t.biomeIds[y], 0, o[3], y * T, T);
        }
        return o;
    }

    /** What the heap holds, now and then. */
    private static void room(String at) {
        Runtime r = Runtime.getRuntime();
        if (r.totalMemory() - r.freeMemory() > r.maxMemory() * 0.7) System.gc();
        System.out.println("ok    (" + at + ": " + (r.totalMemory() - r.freeMemory() >> 20) + " of " + (r.maxMemory() >> 20) + " MB)");
    }

    /** Columns {that differ, that differ in the bed under equal water only}. */
    private static int[] differ(short[][] a, short[][] b) {
        int n = 0, beds = 0;
        for (int k = 0; k < T * T; k++) {
            boolean bed = a[1][k] == b[1][k] && a[1][k] > Math.max(a[0][k], b[0][k]) && a[2][k] == b[2][k] && a[3][k] == b[3][k];
            if (bed ? a[0][k] != b[0][k] : a[0][k] != b[0][k] || a[1][k] != b[1][k] || a[2][k] != b[2][k] || a[3][k] != b[3][k]) {
                if (bed) beds++;
                else n++;
            }
        }
        return new int[]{n, beds};
    }

    /** The land as it is with the answers of now. */
    private static Map<Long, short[][]> tiles(Iterable<Long> where) {
        Map<Long, short[][]> o = new LinkedHashMap<>();
        for (long k : where) o.put(k, tile((int) (k >> 32), (int) k));
        return o;
    }

    private static long at(double z, double x) {
        return ((long) (Math.floorDiv((int) Math.floor(z), T) * T) << 32) ^ (Math.floorDiv((int) Math.floor(x), T) * T & 0xffffffffL);
    }

    private static void fresh() throws Exception {
        all = RiverDeltaCheck.forced(p, 60f, 0.15f, 0.05f);
        WorldCaches.empty();
    }

    private static int[] sum(Map<Long, short[][]> a, Map<Long, short[][]> b, List<Long> where) {
        int[] n = new int[2];
        for (long k : where) {
            int[] d = differ(a.get(k), b.get(k));
            n[0] += d[0];
            n[1] += d[1];
        }
        return n;
    }

    public static void main(String[] a) throws Exception {
        Path gameDir = Path.of(a[0]), dir = Path.of(a[1]);
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method sgd = fl.getDeclaredMethod("setGameDir", Path.class);
        sgd.setAccessible(true);
        sgd.invoke(loader, gameDir);
        Field cfd = fl.getDeclaredField("configDir");
        cfd.setAccessible(true);
        cfd.set(loader, gameDir.resolve("config"));
        StandInModels.use();
        PipelineModels.load();
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, S);
        ContinentSize.set(ContinentSize.DEFAULT);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, S);
        WorldBrooks.set(WorldBrooks.SWINGING);
        LocalTerrainProvider.init(WORLD);
        p = LocalTerrainProvider.livePipeline();

        Path regions = Files.createDirectories(dir.resolve("region")), one = dir.resolve("one"), file = one.resolve("river_mouths.txt");
        if (a[2].equals("again")) again(dir, regions, one, file);
        else mouth(Integer.parseInt(a[2]), dir, regions, one, file);
        KeptMouths.close();
        System.out.println("done  " + a[2] + " " + (bad == 0 ? "all good" : bad + " failed"));
        System.exit(bad == 0 ? 0 : 1);
    }

    private static void mouth(int no, Path dir, Path regions, Path one, Path file) throws Exception {
        int[] m = MOUTHS[no - 1];
        String before = Files.exists(file) ? Files.readString(file) : "";
        // a new world: every mouth has its delta, and nothing is asked
        KeptMouths.open(one, regions, SEED);
        WorldDeltas.set(WorldDeltas.CURRENT);
        fresh();
        RiverDelta d = all.delta(m[0], m[1]);
        if (d == null) throw new IllegalStateException("no delta at the river mouth " + Arrays.toString(m) + ": another one is needed");
        java.util.LinkedHashSet<Long> t = new java.util.LinkedHashSet<>();
        RiverRouter.Reach first = d.arms.get(0), last = d.arms.get(d.arms.size() - 1);
        t.add(at(d.mouthI * S, d.mouthJ * S));
        t.add(at(first.i[0] * S, first.j[0] * S));
        t.add(at(last.i[last.n / 2] * S, last.j[last.n / 2] * S));
        List<Long> in = new ArrayList<>(t);

        // the blocks that are looked at, and what asking costs where the ground is there already, as it is for the tile that asks
        List<int[]> boxes = new ArrayList<>();
        KeptMouths.things((f, x0, z0, x1, z1) -> {
            boxes.add(new int[]{x0, z0, x1, z1});
            return true;
        });
        WorldDeltas.set(WorldDeltas.BY_MOUTH);
        KeptMouths.open(dir.resolve("probe" + no), regions, SEED);
        fresh();
        var clock = java.lang.management.ManagementFactory.getThreadMXBean();
        p.rivers().bare(m[0], m[1]);
        long c0 = clock.getCurrentThreadCpuTime();
        boolean old = all.old(m[0], m[1]);
        long c1 = clock.getCurrentThreadCpuTime();
        old &= all.old(m[0], m[1]);
        long c2 = clock.getCurrentThreadCpuTime();
        p.rivers().before(m[0], m[1]);
        long c3 = clock.getCurrentThreadCpuTime();
        int[] b = boxes.get(0);
        say(old && boxes.size() == 1, "mouth %d (cell %d, %d): asked for %d time(s), within %d x %d blocks. The first question costs %d ms of the processor, the next %d us; all the cell's rivers and streams, for its first tile, %d ms",
                no, m[0], m[1], boxes.size(), b[2] - b[0], b[3] - b[1], (c1 - c0) / 1_000_000, (c2 - c1) / 1000, (c3 - c2) / 1_000_000);

        // beyond them: the river's own land where it comes in over their edge
        t.clear();
        int ci = m[0], cj = m[1];
        for (int step = 0; step < 10 && t.size() < 2; step++) {
            int up = -1;
            for (int k = 0; k < 8; k++) {
                HydroNetwork.Cell c = p.hydro().cell(ci - HydroNetwork.DI[k], cj - HydroNetwork.DJ[k]);
                if (c.dir() == k && (up < 0 || c.discharge() > p.hydro().cell(ci - HydroNetwork.DI[up], cj - HydroNetwork.DJ[up]).discharge())) up = k;
            }
            if (up < 0) break;
            ci -= HydroNetwork.DI[up];
            cj -= HydroNetwork.DJ[up];
            if (cj * CELL * S > b[0] && (cj + 1) * CELL * S <= b[2] && ci * CELL * S > b[1] && (ci + 1) * CELL * S <= b[3]) continue;
            for (RiverRouter.Reach r : p.rivers().cell(ci, cj).reaches) {
                if (r.discharge == null || r.discharge[r.n - 1] < 0.5f * p.hydro().cell(ci, cj).discharge()) continue;
                for (int k = r.n - 1; k >= 0 && t.size() < 2; k--) {
                    long q = at(r.i[k] * S, r.j[k] * S);
                    int z = (int) (q >> 32), x = (int) q;
                    if (x > b[2] || x + T <= b[0] || z > b[3] || z + T <= b[1]) t.add(q);
                }
            }
        }
        int rivers = t.size();
        // and the middle of each side
        t.add(at(b[1] - 1, (b[0] + b[2]) / 2));
        t.add(at(b[3] + T, (b[0] + b[2]) / 2));
        t.add(at((b[1] + b[3]) / 2, b[0] - 1));
        t.add(at((b[1] + b[3]) / 2, b[2] + T));
        List<Long> out = new ArrayList<>(t);
        say(rivers > 0, "mouth %d: %d tiles in it, %d outside its blocks, %d of them where the river comes in", no, in.size(), out.size(), rivers);
        List<Long> every = new ArrayList<>(in);
        every.addAll(out);

        // without deltas
        fresh();
        p.rivers().setDeltas(null);
        Field active = RiverDeltas.class.getDeclaredField("active");
        active.setAccessible(true);
        active.set(all, false);
        Map<Long, short[][]> off = tiles(every);
        room("without deltas");

        // a new world
        WorldDeltas.set(WorldDeltas.CURRENT);
        KeptMouths.open(one, regions, SEED);
        fresh();
        Map<Long, short[][]> grown = tiles(every);
        room("a new world");
        say(before.equals(Files.exists(file) ? Files.readString(file) : ""), "a new world has written nothing");
        int[] inside = sum(off, grown, in), beyond = sum(off, grown, out);
        say(inside[0] > 1000 && beyond[0] == 0, "mouth %d: with its delta %d of %d columns in it are others; outside its blocks %d of %d (and %d beds under the same water: a new world's have their depth at sea level)",
                no, inside[0], in.size() * T * T, beyond[0], out.size() * T * T, beyond[1]);

        // a world made before: a chunk in the first, a port in the second, and one chunk far enough from the third
        WorldDeltas.set(WorldDeltas.BY_MOUTH);
        if (no == 1) chunk(regions, b[0] + 20 >> 4, b[3] - 20 >> 4);
        if (no == 3) chunk(regions, b[2] + 40 >> 4, b[1] + 700 >> 4);
        int[] port = {(b[0] + b[2]) / 2 + 300, b[1] + 40};
        KeptMouths.things((f, x0, z0, x1, z1) -> no == 2 && port[0] >= x0 && port[0] <= x1 && port[1] >= z0 && port[1] <= z1);
        KeptMouths.open(one, regions, SEED);
        String what = "mouth " + no + (no == 1 ? ", a chunk in it is made" : no == 2 ? ", a port stands in it" : ", nothing in it");
        answers(what, no == 3 ? grown : off, off, in, out);
        String was = Files.readString(file);
        say(was.startsWith(before) && was.length() > before.length(), "answers written:%n%s", was.substring(before.length()));

        // played on, chunks now in the third too, and opened again
        if (no == 3) chunk(regions, b[0] + b[2] >> 5, b[1] + b[3] >> 5);
        KeptMouths.open(one, regions, SEED);
        answers(what + (no == 3 ? " at first, now chunks" : "") + ", opened again", no == 3 ? grown : off, off, in, out);
        say(Files.readString(file).equals(was), "nothing was written anew");
        KeptMouths.open(one, regions, 99L);
        fresh();
        say(all.old(m[0], m[1]) && Files.readString(file).equals(was), "another seed's land (the explorer): nothing written");
    }

    /** All three once more, and the check checked. */
    private static void again(Path dir, Path regions, Path one, Path file) throws Exception {
        String was = Files.readString(file);
        KeptMouths.things((f, x0, z0, x1, z1) -> false);
        WorldDeltas.set(WorldDeltas.BY_MOUTH);
        boolean[] o = ask(one, regions);
        say(o[0] && o[1] && !o[2] && Files.readString(file).equals(was), "opened again, the port gone: the first keeps its form %b, the second %b, the third %b", o[0], o[1], o[2]);
        // a line cut off: as good as none
        Path cut = Files.createDirectories(dir.resolve("cut")).resolve("river_mouths.txt");
        int line = was.indexOf(MOUTHS[2][0] + " " + MOUTHS[2][1] + " new " + WorldDeltas.FORM);
        Files.writeString(cut, was.substring(0, line) + MOUTHS[2][0] + " " + MOUTHS[2][1] + " ne");
        o = ask(cut.getParent(), regions);
        say(o[0] && o[1] && o[2] && Files.readString(cut).startsWith(was.substring(0, line) + MOUTHS[2][0] + " " + MOUTHS[2][1] + " ne\n" + MOUTHS[2][0] + " " + MOUTHS[2][1] + " old " + WorldDeltas.FORM + " #"),
                "a line cut off: asked again, and written on a line of its own");
        // answers about a later form, as if the world had been in a later version of the mod: they hold as well
        int n = WorldDeltas.FORM;
        Path later = Files.createDirectories(dir.resolve("later")).resolve("river_mouths.txt");
        Files.writeString(later, was.replace(" old " + n, " old " + (n + 5)).replace(" new " + n, " new " + (n + 5)));
        o = ask(later.getParent(), regions);
        say(o[0] && o[1] && !o[2] && Files.readString(later).contains(" new " + (n + 5) + "\n") && !Files.readString(later).contains("w " + n + "\n"), "answers about a later form of delta: nothing is asked anew");
        // (planted: without the kept answers)
        o = ask(dir.resolve("none"), regions);
        say(o[0] && !o[1] && o[2], "without the kept answers all would turn over: the port's mouth %b, the third, where chunks are made by now, %b", o[1], o[2]);
        // what it costs: the heads of all region files of 10,000 x 10,000 blocks
        Path many = Files.createDirectories(dir.resolve("many"));
        for (int x = 0; x < 20; x++) for (int z = 0; z < 20; z++) Files.write(many.resolve("r." + x + "." + z + ".mca"), new byte[8192]);
        Method made = KeptMouths.class.getDeclaredMethod("made", Path.class, int.class, int.class, int.class, int.class);
        made.setAccessible(true);
        long t = System.nanoTime();
        Object any = made.invoke(null, many, 10, 10, 10009, 10009);
        say(any.equals(false), "400 region files without a chunk read in %.1f ms", (System.nanoTime() - t) / 1e6);
    }

    private static boolean[] ask(Path folder, Path regions) throws Exception {
        KeptMouths.open(folder, regions, SEED);
        fresh();
        boolean[] o = new boolean[3];
        for (int n = 0; n < 3; n++) o[n] = all.old(MOUTHS[n][0], MOUTHS[n][1]);
        return o;
    }

    /** In the mouth as expected, round it nothing changed. */
    private static void answers(String what, Map<Long, short[][]> expected, Map<Long, short[][]> off, List<Long> in, List<Long> out) throws Exception {
        fresh();
        List<Long> every = new ArrayList<>(in);
        every.addAll(out);
        Map<Long, short[][]> now = tiles(every);
        room(what);
        int[] here = sum(now, expected, in), round = sum(now, off, out);
        // (a new world's beds have their depth beyond the delta as well: in the third mouth only what lies under water may differ)
        say(here[0] == 0 && (here[1] == 0 || expected != off) && round[0] + round[1] == 0, "%s: %d columns in it are not as %s, %d beds of rivers; round it %d are not as without deltas, %d beds",
                what, here[0], expected == off ? "without deltas" : "in a new world", here[1], round[0], round[1]);
        if (here[0] > 0) for (long k : in) {
            short[][] u = now.get(k), v = expected.get(k);
            for (int q = 0, told = 0; q < T * T && told < 20; q++) {
                if (u[0][q] == v[0][q] && u[1][q] == v[1][q] && u[2][q] == v[2][q] && u[3][q] == v[3][q]) continue;
                told++;
                System.out.println("ok    (z " + ((int) (k >> 32) + q / T) + " x " + ((int) k + q % T) + ", expected and found: ground " + v[0][q] + " " + u[0][q] + ", water " + v[1][q] + " " + u[1][q]
                        + ", current " + (v[2][q] & 0xffff) + " " + (u[2][q] & 0xffff) + ", biome " + v[3][q] + " " + u[3][q] + ")");
            }
        }
    }

    /** A region file with a chunk in its list. */
    private static void chunk(Path regions, int x, int z) throws Exception {
        Path f = regions.resolve("r." + (x >> 5) + "." + (z >> 5) + ".mca");
        byte[] b = Files.exists(f) ? Files.readAllBytes(f) : new byte[8192];
        b[4 * ((x & 31) + 32 * (z & 31)) + 2] = 2;
        b[4 * ((x & 31) + 32 * (z & 31)) + 3] = 1;
        Files.write(f, b);
    }
}
