package cubicproof;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.minecraft.world.level.levelgen.DensityFunction;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * -Dtd.check=order: does the finished ground depend on the way a player comes? The same squares of 16 x 16 chunks are asked for by four threads one after
 * the other, each with empty caches of its own: from the north-west, from the south-east, in two mixed orders. Every block that a cliff or a
 * landform may move is compared: how many columns, chunks and blocks differ, and whether they lie where two provinces of rock meet, at the
 * planet's seam or pole, or anywhere. A fifth thread goes as the first, but asks in turn for a second place 128 blocks away, which has the same slots in
 * the caches: what happens at the seam of a planet and near its poles, on ordinary cliffs. It has to give the same blocks, and shows what that costs. -Dtd.places=@file in metres, or in blocks with -Dtd.blocks=true. -Dtd.spoil=true: one block planted.
 */
final class OrderCheck {
    private static final int SIDE = Integer.getInteger("td.side", 16);

    /** Columns of 1 x 1: the lowest row asked, and for each row whether it is ground, and the density. */
    private record Asked(int[] lo, double[][] of, long[] core) {
    }

    static void main(String[] a) throws Exception {
        int scale = Integer.getInteger("td.scale", WorldScaleManager.METRE);
        boolean endless = Boolean.getBoolean("td.endless");
        BedCheck.open(scale, endless);
        double unit = Boolean.getBoolean("td.blocks") ? 1 : scale / 30.0, res = WorldPipelineModelConfig.nativeResolution() / (double) scale;
        long cliff = 0, moved = 0, digits = 0, blocks = 0, columns = 0, chunks = 0, near = 0, nearAll = 0, all = 0;
        for (String p : Files.readString(Path.of(System.getProperty("td.places").substring(1))).trim().split(";")) {
            int x0 = (int) Math.floor(Integer.parseInt(p.split(",")[0]) * unit) & ~15, z0 = (int) Math.floor(Integer.parseInt(p.split(",")[1]) * unit) & ~15, n = SIDE * 16;
            long until = System.nanoTime() + 240_000_000_000L;
            int[] r = new int[3];
            for (int x = -32; x < n + 32; x += 32) for (int z = -32; z < n + 32; z += 32) TerrainDiffusionDensityFunction.column(x0 + x, z0 + z, r); // (the tiles are there)
            int all5 = SIDE == 16 ? 5 : 4;
            Asked[] ways = new Asked[all5];
            for (int w = 0; w < all5; w++) {
                int way = w;
                Throwable[] wrong = new Throwable[1];
                Thread t = new Thread(() -> {
                    try {
                        ways[way] = walk(x0, z0, way);
                    } catch (Throwable e) {
                        wrong[0] = e;
                    }
                });
                t.start();
                t.join(Math.max(1, (until - System.nanoTime()) / 1_000_000));
                if (t.isAlive() || wrong[0] != null) throw new IllegalStateException("way " + w + " not done in time or stopped", wrong[0]);
            }
            if (Boolean.getBoolean("td.spoil")) {
                for (int k = 0; k < n * n; k++) if (ways[2].of[k].length > 0) {
                    ways[2].of[k][0] = -ways[2].of[k][0] - 1;
                    break;
                }
            }
            long c0 = 0, b0 = 0, m0 = 0, d0 = 0;
            java.util.Set<Integer> hit = new java.util.HashSet<>();
            List<String> names = new ArrayList<>();
            for (int k = 0; k < n * n; k++) {
                all++;
                Asked f = ways[0];
                if (f.of[k].length == 0) continue;
                cliff++;
                int x = x0 + k % n, z = z0 + k / n, differ = 0;
                boolean digit = false, any = false;
                for (int y = 0; y < f.of[k].length; y++) {
                    double v = f.of[k][y];
                    TerrainDiffusionDensityFunction.column(x, z, r);
                    if (v > 0 != f.lo[k] + y < r[0]) any = true;
                    for (int w = 1; w < all5; w++) {
                        double u = ways[w].of[k][y];
                        if (u != v) digit = true;
                        if (u > 0 != v > 0) {
                            differ++;
                            if (names.size() < 4) names.add(x + " " + (f.lo[k] + y) + " " + z + String.format(" (ground %d; %.4f, other way %.4f)", r[0], v, u));
                            break;
                        }
                    }
                }
                boolean border = border(x, z, res);
                if (border) nearAll++;
                if (any) m0++;
                if (digit) d0++;
                if (differ > 0) {
                    c0++;
                    b0 += differ;
                    hit.add((k / n >> 4) * SIDE + (k % n >> 4));
                    if (border) near++;
                }
            }
            columns += c0;
            blocks += b0;
            moved += m0;
            digits += d0;
            chunks += hit.size();
            if (Boolean.getBoolean("td.game")) { // the cost only: outwards from the middle, as a player's land comes, each thread every fourth chunk
                for (int[] of : new int[][]{{0}, {2}, {10, 11, 12, 13}, {4}}) {
                    long[] sum = new long[2];
                    cubicproof.trace.Trace.reset();
                    for (int part : of) {
                        Asked[] got = new Asked[1];
                        Thread t = new Thread(() -> got[0] = walk(x0, z0, part));
                        t.start();
                        t.join();
                        sum[0] += got[0].core[0];
                        sum[1] = Math.max(sum[1], got[0].core[1]);
                    }
                    System.out.printf("[order] %s: %.1f ms of a core a chunk, the slowest %.0f ms; %s%n", of[0] == 0 ? "row by row" : of[0] == 2 ? "mixed" : of[0] == 4 ? "two places in turn for every row" : "outwards from the middle in four threads",
                            sum[0] / 1e6 / (SIDE * SIDE), sum[1] / 1e6, cubicproof.trace.Trace.ON ? cubicproof.trace.Trace.write() : "no record");
                }
            }
            if (all5 == 5) System.out.printf("[order] one place alone %.1f ms of a core a chunk, the slowest %.0f; two places in turn %.1f ms, the slowest %.0f (both asked for); sum of all densities %016x%n",
                    ways[0].core[0] / 1e6 / (SIDE * SIDE), ways[0].core[1] / 1e6, ways[4].core[0] / 1e6 / (SIDE * SIDE), ways[4].core[1] / 1e6, java.util.Arrays.deepHashCode(ways[0].of) * 1_000_003L + java.util.Arrays.hashCode(ways[0].lo));
            System.out.printf("[order] %d, %d, ground at %d: %d columns that a cliff changes, %d with another block (%d blocks, in %d of %d chunks), %d with another last digit %s%n", x0, z0, r[0], m0, c0, b0, hit.size(), SIDE * SIDE, d0, names);
        }
        System.out.printf("[order] scale %d: %d columns asked, %d with rows that may move, %d changed by a cliff; with another block %d columns (%.3f of 1,000 changed ones), %d blocks, %d chunks; %d of these columns within 24 blocks of a border of two provinces (of all with rows: %.1f %%); another last digit in %d%n",
                scale, all, cliff, moved, columns, moved == 0 ? 0 : 1000.0 * columns / moved, blocks, chunks, near, cliff == 0 ? 0 : 100.0 * nearAll / cliff, digits);
        if (System.getProperty("td.replay") != null) replay(System.getProperty("td.places").substring(1));
        Proof.compared(moved, Long.getLong("td.least", 1), "columns that a cliff changes");
        System.out.println("[order] RESULT " + (columns == 0 && moved > 0 ? "pass" : "FAIL"));
    }

    private static boolean border(int x, int z, double res) {
        var p = BiomeClassifier.province(x * res, z * res);
        for (int[] o : new int[][]{{-24, 0}, {24, 0}, {0, -24}, {0, 24}, {-17, -17}, {17, 17}, {-17, 17}, {17, -17}, {-8, 0}, {8, 0}, {0, -8}, {0, 8}}) if (BiomeClassifier.province((x + o[0]) * res, (z + o[1]) * res) != p) return true;
        return false;
    }

    /** Way 0 from the north-west, 1 from the south-east, 2 and 3 mixed. The columns of one chunk always come in the game's own order. */
    /**
     * -Dtd.replay=file: the steps of chunks as a real game did them (Trace), thread by thread, on the ground of the first place: the middle of
     * that game's land lies in the middle of the first square. Every step asks for all rows of its chunk that may move. What it costs, and what
     * the caches threw out and made again; the same steps chunk by chunk beside it.
     */
    private static void replay(String places) throws Exception {
        String[] p = Files.readString(Path.of(places)).trim().split(";")[0].split(",");
        int x0 = (Integer.parseInt(p[0]) & ~15) + 128, z0 = (Integer.parseInt(p[1]) & ~15) + 128;
        java.util.Map<String, List<long[]>> threads = new java.util.TreeMap<>();
        long sx = 0, sz = 0, n = 0;
        for (String l : Files.readAllLines(Path.of(System.getProperty("td.replay")))) {
            String[] q = l.split(",");
            if (q.length != 6 || q[0].equals("thread")) continue;
            long[] v = {Long.parseLong(q[1]), q[3].equals("fill") ? 1 : 0, Long.parseLong(q[4]), Long.parseLong(q[5])};
            threads.computeIfAbsent(q[0], k -> new ArrayList<>()).add(v);
            sx += v[2];
            sz += v[3];
            n++;
        }
        Proof.compared(n, 100, "steps of chunks in the record");
        long mx = Math.round((double) sx / n), mz = Math.round((double) sz / n), steps = n;
        for (List<long[]> l : threads.values()) l.sort(java.util.Comparator.comparingLong(v -> v[0]));
        int[] r = new int[3];
        for (List<long[]> l : threads.values()) for (long[] v : l) TerrainDiffusionDensityFunction.column(x0 + (int) (v[2] - mx) * 16, z0 + (int) (v[3] - mz) * 16, r); // (the tiles are there)
        for (int way = 0; way < 2; way++) {
            java.util.Map<String, List<long[]>> of = threads;
            if (way == 1) {
                List<long[]> all = new ArrayList<>();
                threads.values().forEach(all::addAll);
                all.sort(java.util.Comparator.<long[]>comparingLong(v -> 1 - v[1]).thenComparingLong(v -> v[2]).thenComparingLong(v -> v[3]));
                of = java.util.Map.of("one", all);
            }
            cubicproof.trace.Trace.reset();
            long[] sum = new long[4];
            for (List<long[]> l : of.values()) {
                Thread t = new Thread(() -> {
                    var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
                    for (long[] v : l) {
                        long c = cpu.getCurrentThreadCpuTime();
                        chunk(x0 + (int) (v[2] - mx) * 16, z0 + (int) (v[3] - mz) * 16);
                        c = cpu.getCurrentThreadCpuTime() - c;
                        int k = v[1] == 1 ? 0 : 2;
                        sum[k] += c;
                        sum[k + 1] = Math.max(sum[k + 1], c);
                    }
                });
                t.start();
                t.join();
            }
            long fills = of.values().stream().flatMap(List::stream).filter(v -> v[1] == 1).count();
            System.out.printf("[order] replay, %s: %d threads, %d chunks filled, %.1f ms of a core each, the slowest %.0f; %d later steps, %.1f ms each, the slowest %.0f; %s%n", way == 0 ? "as the game did it" : "row by row", of.size(),
                    fills, sum[0] / 1e6 / Math.max(1, fills), sum[1] / 1e6, steps - fills, sum[2] / 1e6 / Math.max(1, steps - fills), sum[3] / 1e6, cubicproof.trace.Trace.ON ? cubicproof.trace.Trace.write() : "no record");
        }
    }

    private static void chunk(int x, int z) {
        var land = new TerrainDiffusionDensityFunction();
        int[] r = new int[3];
        for (int i = 0; i < 256; i++) {
            int px = x + (i >> 6) * 4 + (i >> 2 & 3), pz = z + (i >> 4 & 3) * 4 + (i & 3);
            TerrainDiffusionDensityFunction.column(px, pz, r);
            for (int y = r[2]; y >= r[1]; y--) land.compute(new DensityFunction.SinglePointContext(px, y, pz));
        }
    }

    private static Asked walk(int x0, int z0, int way) {
        var land = new TerrainDiffusionDensityFunction();
        int n = SIDE * 16;
        Asked to = new Asked(new int[n * n], new double[n * n][], new long[2]);
        boolean twin = way == 4;
        int[] r2 = new int[3];
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        Integer[] order = new Integer[SIDE * SIDE];
        for (int k = 0; k < order.length; k++) order[k] = way == 1 ? order.length - 1 - k : k;
        if (way == 2 || way == 3) java.util.Collections.shuffle(java.util.Arrays.asList(order), new Random(way));
        if (way >= 10) {
            java.util.Arrays.sort(order, java.util.Comparator.comparingInt(k -> Math.max(Math.abs(k % SIDE - SIDE / 2), Math.abs(k / SIDE - SIDE / 2))));
            for (int k = way - 10; k < order.length; k += 4) order[k / 4] = order[k];
            order = java.util.Arrays.copyOf(order, order.length / 4);
        }
        int[] r = new int[3];
        for (int c : order) {
            long t = cpu.getCurrentThreadCpuTime();
            for (int i = 0; i < 256; i++) {
            // (cells of 4 x 4 columns one after the other, as a chunk is filled)
            int lx = (i >> 6) * 4 + (i >> 2 & 3), lz = (i >> 4 & 3) * 4 + (i & 3);
            int px = c % SIDE * 16 + lx, pz = c / SIDE * 16 + lz, k = pz * n + px;
            TerrainDiffusionDensityFunction.column(x0 + px, z0 + pz, r);
            to.lo[k] = r[1];
            to.of[k] = new double[r[1] > r[2] ? 0 : r[2] - r[1] + 1]; // (no rows: the lowest is the largest number there is)
            int x2 = x0 + (px + 128 & 255);
            if (twin) TerrainDiffusionDensityFunction.column(x2, z0 + pz, r2);
            for (int y = r[2]; y >= r[1]; y--) {
                to.of[k][y - r[1]] = land.compute(new DensityFunction.SinglePointContext(x0 + px, y, z0 + pz));
                if (twin && r2[1] <= r2[2]) land.compute(new DensityFunction.SinglePointContext(x2, r2[1] + (y - r[1]) % (r2[2] - r2[1] + 1), z0 + pz));
            }
            }
            t = cpu.getCurrentThreadCpuTime() - t;
            to.core[0] += t;
            to.core[1] = Math.max(to.core[1], t);
        }
        return to;
    }

    private OrderCheck() {
    }
}
