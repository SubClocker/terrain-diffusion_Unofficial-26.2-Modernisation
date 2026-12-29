package cubicproof;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.CliffRelief;


import java.nio.file.Files;
import java.nio.file.Path;

/**
 * -Dtd.check=cliffs: the cliffs' own work, column of 16 x 16 after column, on steep ground on land and under the sea: how long a column takes on
 * the processor, and a sum over every value, so that two states of the mod can be compared: -Dtd.out=file writes the sums, -Dtd.before=file
 * compares. -Dtd.scale=30 (default), or 4 or 8. The places are looked for once and kept in -Dtd.places=@file, in metres.
 */
final class CliffCheck {
    static void main(String[] a) throws Exception {
        BedCheck.open();
        Path file = Path.of(System.getProperty("td.places").substring(1));
        if (!Files.exists(file)) Files.writeString(file, steep());
        int scale = Integer.getInteger("td.scale", WorldScaleManager.METRE), chunks = Integer.getInteger("td.per", 12);
        if (scale != WorldScaleManager.METRE) {
            var f = WorldScaleManager.class.getDeclaredField("currentScale");
            f.setAccessible(true);
            f.set(null, scale);
            ExactPlaces.set(false);
            com.github.xandergos.terraindiffusionmc.world.WorldPlanet.set(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.CURRENT, com.github.xandergos.terraindiffusionmc.world.ContinentSize.EARTH, scale);
            LocalTerrainProvider.init(Long.getLong("td.seed", 5225971578199142948L));
        }
        if (Boolean.getBoolean("td.edges")) {
            edges(scale);
            return;
        }
        java.util.TreeMap<Integer, String> lines = new java.util.TreeMap<>();
        boolean twin = Boolean.getBoolean("td.twin"), back = Boolean.getBoolean("td.backwards");
        String[] old = System.getProperty("td.before") == null ? null : Files.readString(Path.of(System.getProperty("td.before"))).split("\n");
        int n = 0, wrong = 0, last = 0;
        var land = new TerrainDiffusionDensityFunction();
        long most = 0, all = 0, rows = 0, moved = 0;
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        int[] r = new int[3];
        for (String p : Files.readString(file).split(";")) {
            int x0 = (int) Math.floor(Integer.parseInt(p.split(",")[0]) * (scale / 30.0)) & ~15, z0 = (int) Math.floor(Integer.parseInt(p.split(",")[1]) * (scale / 30.0)) & ~15;
            long worst = 0, here = 0;
            if (Boolean.getBoolean("td.look")) look(x0, z0);
            int first = n;
            for (int q = 0; q < chunks; q++) {
                int c = back ? chunks - 1 - q : q;
                n = first + c;
                int cx = x0 + 16 * (c % 4), cz = z0 + 16 * (c / 4);
                for (int k = 0; k < 256; k += 15) TerrainDiffusionDensityFunction.column(cx - 40 + k * 96 / 256, cz - 40 + k % 16 * 6, r); // (the tiles are there before the clock runs)
                long t = cpu.getCurrentThreadCpuTime(), sum = 17, digits = 17;
                long[] solid = new long[256], digit = new long[256];
                for (int i = 0; i < 256; i++) {
                    int k = back ? 255 - i : i, x = cx + (k & 15), z = cz + (k >> 4);
                    TerrainDiffusionDensityFunction.column(x, z, r);
                    for (int y = r[2]; y >= r[1]; y--) {
                        double v = land.compute(new net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext(x, y, z));
                        if (twin) CliffRelief.offset(x - 8_192, y, z, r[0]); // (as at a seam: another place with the same slots is asked in turn)
                        rows++;
                        if (v > 0 != y < r[0]) moved++;
                        solid[k] = solid[k] * 31 + (v > 0 ? 7 : 3);
                        digit[k] = digit[k] * 31 + Double.doubleToLongBits(v);
                    }
                }
                for (int k = 0; k < 256; k++) {
                    sum = sum * 31 + solid[k];
                    digits = digits * 31 + digit[k];
                }
                t = cpu.getCurrentThreadCpuTime() - t;
                worst = Math.max(worst, t);
                here += t;
                String line = cx + " " + cz + " " + Long.toHexString(sum) + " " + Long.toHexString(digits);
                if (Boolean.getBoolean("td.spoil") && n == 5) line = cx + " " + cz + " " + Long.toHexString(sum + 1) + " " + Long.toHexString(digits);
                lines.put(n, line);
                if (old != null && !old[n].substring(0, old[n].lastIndexOf(' ')).equals(line.substring(0, line.lastIndexOf(' ')))) wrong++;
                if (old != null && !old[n].equals(line)) last++;
            }
            n = first + chunks;
            most = Math.max(most, worst);
            all += here;
            System.out.printf("[cliffs] %d, %d: ground at %d; %.0f ms of a core a column on average, the slowest %.0f ms%n", x0, z0, r[0], here / 1e6 / chunks, worst / 1e6);
        }
        System.out.printf("[cliffs] scale %d: %d columns of 16 x 16, %d rows asked, %d moved; %.0f ms of a core on average, the slowest %.0f ms%n", scale, n, rows, moved, all / 1e6 / n, most / 1e6);
        if (System.getProperty("td.out") != null) Files.writeString(Path.of(System.getProperty("td.out")), String.join("\n", lines.values()));
        Proof.compared(moved, 1, "rows that a cliff changes");
        if (old != null) System.out.printf("[cliffs] RESULT %s: %d of %d columns have another block, %d another last digit somewhere%n", wrong == 0 && moved > 0 && old.length == n ? "pass" : "FAIL", wrong, n, last);
    }

    /** The steepest ground of 30 m in a few steep cells of the coarse map: three on land, two under water (metres, corners of tiles). */
    private static String steep() throws Exception {
        java.util.TreeMap<Double, int[]> land = new java.util.TreeMap<>(), sea = new java.util.TreeMap<>();
        for (int a = -2; a < 2; a++) for (int b = -3; b < 3; b++) {
            float[] e = LocalTerrainProvider.getHydroSurvey(a * 64, b * 64, 64)[0];
            for (int i = 1; i < 63; i++) for (int j = 1; j < 63; j++) {
                float h = e[i * 64 + j];
                double d = 0;
                for (int k : new int[]{-1, 1, -64, 64}) d = Math.max(d, Math.abs(e[i * 64 + j + k] - h));
                if (h > 300) land.put(d, new int[]{a * 64 + i, b * 64 + j});
                if (h < -1500) sea.put(d, new int[]{a * 64 + i, b * 64 + j});
            }
        }
        StringBuilder out = new StringBuilder();
        for (var m : java.util.List.of(land, sea)) {
            int n = 0;
            for (int[] c : m.descendingMap().values()) {
                if (++n > (m == land ? 4 : 2)) break;
                float[] e = LocalTerrainProvider.getPipelineData(c[0] * 256, c[1] * 256, c[0] * 256 + 256, c[1] * 256 + 256, false)[0];
                double most = 0;
                int bi = 0, bj = 0;
                for (int i = 0; i + 4 <= 256; i += 2) for (int j = 0; j + 4 <= 256; j += 2) {
                    double d = Math.hypot(e[(i + 3) * 256 + j] - e[i * 256 + j], e[i * 256 + j + 3] - e[i * 256 + j]) / 90;
                    if (d > most) {
                        most = d;
                        bi = i;
                        bj = j;
                    }
                }
                System.out.printf("[cliffs] %s, cell %d %d: slope %.2f over 90 m at %.0f m%n", m == land ? "land" : "sea", c[0], c[1], most, e[bi * 256 + bj]);
                out.append(out.isEmpty() ? "" : ";").append(c[1] * 7_680 + bj * 30).append(',').append(c[0] * 7_680 + bi * 30);
            }
        }
        return out.toString();
    }

    /** Steep land just before the seam and just before a pole, where two places are asked in turn: what chunks cost there, and what as many cost that lie further in. */
    private static void edges(int scale) throws Exception {
        int px = 7_680 * scale / 30, half = 2_592 * px, pole = 1_296 * px; // (blocks a cell of the coarse map is long; the seam; the poles)
        for (boolean seam : new boolean[]{true, false}) {
            java.util.TreeMap<Double, int[]> steep = new java.util.TreeMap<>();
            long until = System.nanoTime() + 150_000_000_000L;
            int asked = 0;
            for (int k = 0; k < 162 && System.nanoTime() < until; k++) {
                int i0 = seam ? -1_280 + k * 64 : k % 2 == 0 ? 1_232 : -1_296, j0 = seam ? 2_528 : -2_592 + k / 2 * 64;
                if (seam && i0 >= 1_280) break;
                float[] e = LocalTerrainProvider.getHydroSurvey(i0, j0, 64)[0];
                asked++;
                for (int q = 1; q < 63; q++) {
                    int i = seam ? q : i0 > 0 ? 63 : 0, j = seam ? 63 : q, at = i * 64 + j;
                    if (e[at] > 200) steep.put((double) Math.max(Math.abs(e[at] - e[seam ? at - 1 : i0 > 0 ? at - 64 : at + 64]), Math.abs(e[at] - e[seam ? at + 64 : at + 1])), new int[]{i0 + i, j0 + j});
                }
            }
            System.out.printf("[cliffs] %s: %d pieces of the coarse map asked, %d cells of land over 200 m on the edge%n", seam ? "seam" : "poles", asked, steep.size());
            int n = 0;
            for (var c : steep.descendingMap().entrySet()) {
                if (++n > Integer.getInteger("td.per", 3)) break;
                int i = c.getValue()[0], j = c.getValue()[1];
                int x = seam ? half - 256 : j * px, z = seam ? i * px : i > 0 ? pole - 256 : -pole;
                String own = chunks(x, z, seam), far = seam ? chunks(x - 1_024, z, true) : chunks(x, i > 0 ? z - 768 : z + 768, false);
                System.out.printf("[cliffs] %s, cell %d %d, %.0f m to the next cell: %s; 4 tiles further in: %s%n", seam ? "seam" : "pole", i, j, c.getKey(), own, far);
            }
        }
    }

    /** The eight chunks with the most rows to work out in a strip of 256 x 1,024 blocks. */
    private static String chunks(int x0, int z0, boolean alongZ) {
        var land = new TerrainDiffusionDensityFunction();
        int[] r = new int[3];
        java.util.TreeMap<Long, int[]> most = new java.util.TreeMap<>();
        for (int k = 0; k < 1_024; k++) {
            int cx = x0 + (alongZ ? k % 16 : k / 16) * 16, cz = z0 + (alongZ ? k / 16 : k % 16) * 16;
            long rows = 0;
            for (int q = 0; q < 256; q += 17) {
                TerrainDiffusionDensityFunction.column(cx + (q & 15), cz + (q >> 4), r);
                if (r[1] <= r[2]) rows += r[2] - r[1] + 1;
            }
            most.put(rows << 10 | k, new int[]{cx, cz});
        }
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        long sum = 0, worst = 0, rows = 0;
        int n = 0;
        int[] at = null;
        for (int[] c : most.descendingMap().values()) {
            if (++n > 8) break;
            long t = cpu.getCurrentThreadCpuTime();
            for (int k = 0; k < 256; k++) {
                TerrainDiffusionDensityFunction.column(c[0] + (k & 15), c[1] + (k >> 4), r);
                for (int y = r[2]; y >= r[1]; y--) {
                    land.compute(new net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext(c[0] + (k & 15), y, c[1] + (k >> 4)));
                    rows++;
                }
            }
            t = cpu.getCurrentThreadCpuTime() - t;
            sum += t;
            if (t > worst) {
                worst = t;
                at = c;
            }
        }
        return String.format("%.0f ms of a core a chunk, the slowest %.0f ms (at %d, %d), %d rows a chunk", sum / 8e6, worst / 1e6, at == null ? 0 : at[0], at == null ? 0 : at[1], rows / 8);
    }

    /** The ground round a place, 320 x 320 blocks: the largest steps from one column to the next, along x and along z, and the highest bands of rows that a cliff may move. */
    private static void look(int x0, int z0) {
        int[] r = new int[3];
        int n = 320, bx = x0 - 32, bz = z0 - 32;
        int[] h = new int[n * n];
        for (int k = 0; k < n * n; k++) {
            TerrainDiffusionDensityFunction.column(bx + k % n, bz + k / n, r);
            h[k] = r[0];
        }
        java.util.TreeMap<Integer, String> steps = new java.util.TreeMap<>(), bands = new java.util.TreeMap<>();
        long[] tall = new long[8];
        for (int k = 0; k < n * n; k++) {
            int i = k % n, j = k / n;
            if (i > 0) steps.putIfAbsent(Math.abs(h[k] - h[k - 1]), "x at " + (bx + i) + "," + (bz + j) + ": " + h[k - 1] + " to " + h[k]);
            if (j > 0) steps.putIfAbsent(Math.abs(h[k] - h[k - n]), "z at " + (bx + i) + "," + (bz + j) + ": " + h[k - n] + " to " + h[k]);
            int[] b = CliffRelief.band(bx + i, bz + j, h[k]);
            if (b == null) continue;
            bands.putIfAbsent(b[1] - b[0] + 1, (bx + i) + "," + (bz + j) + " ground " + h[k] + " rows " + b[0] + " to " + b[1]);
            tall[Math.min(7, (b[1] - b[0]) / 100)]++;
        }
        System.out.println("[cliffs] largest steps round " + x0 + "," + z0 + ": " + steps.descendingMap().entrySet().stream().limit(4).toList());
        System.out.println("[cliffs] tallest bands: " + bands.descendingMap().entrySet().stream().limit(3).toList() + "; columns by hundreds of rows " + java.util.Arrays.toString(tall));
    }
}
