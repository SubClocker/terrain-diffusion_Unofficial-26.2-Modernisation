package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.world.*;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Two states of the mod on the same tiles of a metre world: -Dtd.out=file writes down ground, water and speed of every column, -Dtd.before=file
 * compares with it. Of a change of the river's bed alone nothing may differ but the bed (and how fast the water runs).
 * -Dtd.places=x,z;x,z: corners of tiles, or @file: the tiles in that file, which is written first when it is not there yet, with tiles on rivers of all
 * sizes (by discharge), or with -Dtd.big=true with tiles on ever larger rivers, followed downstream. Lakes keep their depth, so a tile of nothing but a lake shows nothing. -Dtd.spoil=true plants a bank raised by a metre and a bed over its water.
 */
final class BedCheck {
    /** A metre world on the Earth, for checks without a game. */
    static void open() throws Exception {
        open(WorldScaleManager.METRE, false);
    }

    /** One world for the whole program: the kept windows belong to one. */
    static void open(int blocks, boolean endless) throws Exception {
        boolean metre = blocks == WorldScaleManager.METRE;
        ContinentSize size = endless ? ContinentSize.DEFAULT : ContinentSize.EARTH;
        WidePos.on = true;
        long seed = Long.getLong("td.seed", 5225971578199142948L);
        var scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, blocks);
        ExactPlaces.set(metre);
        ContinentSize.set(size);
        FeatureVersions.applyNew();
        if (endless) { // (the kept windows of the endless world were made without either)
            com.github.xandergos.terraindiffusionmc.world.WorldTectonics.set(com.github.xandergos.terraindiffusionmc.world.WorldTectonics.PLACED);
            com.github.xandergos.terraindiffusionmc.world.WorldRivers.set(false);
        }
        if (Boolean.getBoolean("td.dry")) com.github.xandergos.terraindiffusionmc.world.WorldRivers.set(false); // (their ground upstream may not be kept)
        WorldFalls.set(WorldFalls.CURRENT);
        WorldSoils.set(WorldSoils.CURRENT);
        WorldPlanet.set(endless ? WorldPlanet.ENDLESS : WorldPlanet.CURRENT, size, blocks);
        planet(seed);
        LocalTerrainProvider.init(seed);
        if (System.getProperty("td.dem") != null) recorded(seed, size, blocks);
    }

    /** -Dtd.planets=folder: the finished map of the planet is read from there ({@code <seed>/planet/map.bin}, as a world keeps it), if it was made by the same code; to make it takes 1 GB. */
    static void planet(long seed) {
        String kept = System.getProperty("td.planets");
        if (kept != null) com.github.xandergos.terraindiffusionmc.pipeline.KeptPlanet.open(Path.of(kept, Long.toString(seed)), seed);
    }

    /**
     * -Dtd.dem=file,x,z,temperature,rain,variation: recorded ground (128 x 128 heights 30 m apart, mirrored for ever) in place of what the
     * terrain models give, its north-west corner at block x, z. The class HFake that does it and a pipeline that leaves the recorded
     * ground as it is were made by the helper for hills; they are put before the mod's own classes for this alone.
     */
    private static void recorded(long seed, ContinentSize size, int blocks) throws Exception {
        String[] q = System.getProperty("td.dem").split(",");
        float[] dem = new float[128 * 128];
        ByteBuffer.wrap(Files.readAllBytes(Path.of(q[0]))).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(dem);
        var live = LocalTerrainProvider.class.getDeclaredMethod("livePipeline");
        live.setAccessible(true);
        LocalTerrainProvider.getInstance();
        var pipeline = (com.github.xandergos.terraindiffusionmc.pipeline.WorldPipeline) live.invoke(null);
        Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.HFake")
                .getMethod("install", com.github.xandergos.terraindiffusionmc.pipeline.WorldPipeline.class, float[].class, int.class, int.class, int.class, float.class, float.class, float.class)
                .invoke(null, pipeline, dem, 128, Integer.parseInt(q[2]) / blocks, Integer.parseInt(q[1]) / blocks, Float.parseFloat(q[3]), Float.parseFloat(q[4]), Float.parseFloat(q[5]));
        pipeline.setWorld(seed + 1, size); // (so that nothing is kept of the ground before)
        pipeline.setWorld(seed, size);
    }

    static void main(String[] a) throws Exception {
        open();
        String at = System.getProperty("td.places");
        if (at.startsWith("@")) {
            Path file = Path.of(at.substring(1));
            if (!Files.exists(file)) Files.writeString(file, System.getProperty("td.cells") != null ? along() : Boolean.getBoolean("td.big") ? big() : rivers());
            at = Files.readString(file);
        }
        String[] places = at.split(";");
        ByteBuffer all = ByteBuffer.allocate(places.length * 3 * 2 * 65_536);
        java.util.BitSet bars = new java.util.BitSet(); // (standing out of the water: part of the bed, not of the bank)
        int[] none = new int[4]; // columns marked as water with no block of it: ground as high as the water, higher; standing water, running
        for (String p : places) {
            int x0 = Integer.parseInt(p.split(",")[0]) & ~255, z0 = Integer.parseInt(p.split(",")[1]) & ~255;
            HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + 256, x0 + 256);
            for (int k = 0; k < 65_536; k++) {
                all.putShort(d.heightmap[k >> 8][k & 255]);
                all.putShort(d.water == null ? HeightmapData.NO_WATER : d.water[k >> 8][k & 255]);
                all.putShort(d.speed == null ? 0 : (short) (d.speed[k >> 8][k & 255] & 255));
                int h = d.heightmap[k >> 8][k & 255], w = d.water == null ? HeightmapData.NO_WATER : d.water[k >> 8][k & 255], f = d.flow == null ? 0 : d.flow[k >> 8][k & 255] & 0xffff;
                if (w == HeightmapData.NO_WATER && f == 1) bars.set(all.position() / 6 - 1);
                if (w != HeightmapData.NO_WATER && HeightConverter.convertToMinecraftHeight((short) h) >= HeightConverter.convertToMinecraftHeight((short) w)) {
                    none[h == w ? 0 : 1]++;
                    none[(f & 255) == 0 ? 2 : 3]++;
                }
            }
            System.out.printf("[bed] tile %d, %d made%n", x0, z0);
        }
        if (System.getProperty("td.out") != null) Files.write(Path.of(System.getProperty("td.out")), all.array());
        if (System.getProperty("td.before") == null) return;
        ShortBuffer now = ByteBuffer.wrap(all.array()).asShortBuffer(), old = ByteBuffer.wrap(Files.readAllBytes(Path.of(System.getProperty("td.before")))).asShortBuffer();
        if (now.capacity() != old.capacity()) throw new IllegalStateException("not the same tiles");
        long wet = 0, bank = 0, level = 0, raised = 0, lowered = 0, dry = 0, shallow = 0, bar = 0, barMost = 0, depthNow = 0, depthOld = 0, fastNow = 0, fastOld = 0, deepNow = 0, deepOld = 0, runs = 0, dryOld = 0;
        long[] hist = new long[40], before = new long[40];
        boolean spoil = Boolean.getBoolean("td.spoil");
        for (int k = 0; k < now.capacity() / 3; k++) {
            int g = now.get(3 * k), w = now.get(3 * k + 1), s = now.get(3 * k + 2), g0 = old.get(3 * k), w0 = old.get(3 * k + 1), s0 = old.get(3 * k + 2);
            if (spoil && k % 65_536 == 777) g += 1;
            if (w != w0) level++;
            if (w == HeightmapData.NO_WATER) {
                if (g != g0) {
                    if (bars.get(k)) {
                        bar++;
                        barMost = Math.max(barMost, Math.abs(g - g0));
                    } else bank++;
                }
                continue;
            }
            if (spoil && wet == 500) g = w;
            wet++;
            if (s != 0 || s0 != 0) runs++;
            if (g >= w) dry++;
            if (g0 >= w0) dryOld++;
            if (g == w - 1) shallow++;
            if (g > g0) raised++;
            if (g < g0) lowered++;
            hist[Math.min(39, Math.max(0, w - g))]++;
            before[Math.min(39, Math.max(0, w0 - g0))]++;
            depthNow += w - g;
            depthOld += w0 - g0;
            deepNow = Math.max(deepNow, w - g);
            deepOld = Math.max(deepOld, w0 - g0);
            fastNow += s;
            fastOld += s0;
        }
        System.out.printf("[bed] %d tiles, %d columns with water: water level differs in %d, ground outside the water in %d; bed not under its water in %d (before %d), exactly one block deep in %d; %d with running water%n", places.length, wet, level, bank, dry, dryOld, shallow, runs);
        System.out.printf("[bed] of %d columns of bars that stand out of the water %d changed, by %d m at most; marked as water without a block of it: %d with the ground as high as the water, %d higher; %d of them standing, %d running%n",
                bars.cardinality(), bar, barMost, none[0], none[1], none[2], none[3]);
        System.out.printf("[bed] bed higher in %d, lower in %d columns; depth on average %.2f m (before %.2f), deepest %d m (before %d); speed code on average %.1f (before %.1f)%n", raised, lowered,
                depthNow / (double) wet, depthOld / (double) wet, deepNow, deepOld, fastNow / (double) wet, fastOld / (double) wet);
        System.out.println("[bed] columns by depth in blocks, now " + java.util.Arrays.toString(hist) + ", before " + java.util.Arrays.toString(before));
        Proof.compared(runs, 1, "stretches of river");
        System.out.println("[bed] RESULT " + (runs > 0 && level == 0 && bank == 0 && dry <= dryOld && raised > 0 ? "pass" : "FAIL"));
    }

    /** Tiles on the middles of river reaches, up to two for every class of discharge, in cells ever further round a few places. */
    private static String rivers() throws Exception {
        float[] class_ = {1, 3, 10, 30, 100, 300, 1000, 1e9f};
        int[] have = new int[class_.length];
        StringBuilder out = new StringBuilder();
        long end = System.nanoTime() + 600_000_000_000L;
        int cells = 0, wet = 0, cell = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.CELL * 30;
        String[] near = System.getProperty("td.near", "0,0;2438400,4524032;-3000000,2000000;5000000,-3000000").split(";");
        for (int ring = 0; ring < 12 && System.nanoTime() < end; ring++) {
            for (String n : near) {
                int cj0 = Math.floorDiv(Integer.parseInt(n.split(",")[0]), cell), ci0 = Math.floorDiv(Integer.parseInt(n.split(",")[1]), cell);
                for (int k = 0; k < Math.max(1, 4 * ring) && System.nanoTime() < end; k++) {
                    int s = ring == 0 ? 0 : k / ring, t = ring == 0 ? 0 : k % ring, di = s == 0 ? -ring : s == 1 ? -ring + 2 * t : s == 2 ? ring : ring - 2 * t, dj = s == 0 ? -ring + 2 * t : s == 1 ? ring : s == 2 ? ring - 2 * t : -ring;
                    var cr = LocalTerrainProvider.getRiverCells(ci0 + di, cj0 + dj, ci0 + di + 1, cj0 + dj + 1)[0];
                    cells++;
                    if (cr == null || cr.reaches.isEmpty()) continue;
                    wet++;
                    for (var r : cr.reaches) {
                        int m = r.n / 2;
                        if (r.discharge == null || r.n < 6) continue;
                        float q = r.discharge[m];
                        int c = 0;
                        while (q > class_[c]) c++;
                        if (have[c] == 2) continue;
                        have[c]++;
                        int x = (int) Math.floor((cr.oj + (double) r.j[m]) * 30) & ~255, z = (int) Math.floor((cr.oi + (double) r.i[m]) * 30) & ~255;
                        System.out.printf("[bed] river of %.1f m3/s, %.0f m wide, reach depth %.2f m: tile %d,%d%n", q, 2 * r.halfWidth[m], r.depth[m], x, z);
                        out.append(out.isEmpty() ? "" : ";").append(x).append(',').append(z);
                    }
                }
            }
        }
        System.out.printf("[bed] %d cells looked at, %d with rivers, by class of discharge %s%n", cells, wet, java.util.Arrays.toString(have));
        if (out.isEmpty()) throw new IllegalStateException("no river found");
        return out.toString();
    }

    /** Downstream from a few places: always on to the neighbouring cell with the most water, down to the mouth. One tile for every doubling above 60 m3/s. */
    private static String big() throws Exception {
        int cell = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.CELL * 30, cells = 0;
        long end = System.nanoTime() + Long.getLong("td.search", 900) * 1_000_000_000L;
        java.util.TreeMap<Integer, String> tiles = new java.util.TreeMap<>();
        java.util.HashMap<Long, float[]> most = new java.util.HashMap<>(); // cell: discharge, x, z, width, depth of its largest reach
        for (String n : System.getProperty("td.near", "2438400,4524032;-3000000,2000000;5000000,-3000000;-7000000,-2500000;900000,-5200000;8200000,3100000").split(";")) {
            int cj = Math.floorDiv(Integer.parseInt(n.split(",")[0]), cell), ci = Math.floorDiv(Integer.parseInt(n.split(",")[1]), cell);
            float q = 0;
            int steps = 0, reach = 3; // (a first look round the place, then only the cells beside)
            java.util.Set<Long> been = new java.util.HashSet<>();
            while (System.nanoTime() < end && steps < 400) {
                int bi = ci, bj = cj;
                float best = 0;
                for (int di = -reach; di <= reach; di++) for (int dj = -reach; dj <= reach && System.nanoTime() < end; dj++) {
                    long key = (long) (ci + di) << 32 | cj + dj & 0xffffffffL;
                    if (been.contains(key)) continue;
                    float[] m = most.get(key);
                    if (m == null) {
                        cells++;
                        most.put(key, m = new float[5]);
                        var cr = LocalTerrainProvider.getRiverCells(ci + di, cj + dj, ci + di + 1, cj + dj + 1)[0];
                        if (cr != null) for (var r : cr.reaches) if (r.discharge != null && r.n >= 6 && r.discharge[r.n / 2] > m[0]) {
                            int k = r.n / 2;
                            m[0] = r.discharge[k];
                            m[1] = (float) Math.floorDiv((int) Math.floor((cr.oj + (double) r.j[k]) * 30), 256);
                            m[2] = (float) Math.floorDiv((int) Math.floor((cr.oi + (double) r.i[k]) * 30), 256);
                            m[3] = 2 * r.halfWidth[k];
                            m[4] = r.depth[k];
                        }
                    }
                    if (m[0] > best) {
                        best = m[0];
                        bi = ci + di;
                        bj = cj + dj;
                    }
                    if (m[0] < 60) continue;
                    int c = (int) Math.floor(Math.log(m[0] / 60) / Math.log(2));
                    if (tiles.putIfAbsent(c, (int) m[1] * 256 + "," + (int) m[2] * 256) == null)
                        System.out.printf("[bed] river of %.0f m3/s, %.0f m wide, reach depth %.2f m: tile %s%n", m[0], m[3], m[4], tiles.get(c));
                }
                // (a cell with a little less may lie on the way to one with more; the way ends where nothing near has two thirds of it)
                if (best < q * 0.67f || best == 0) break;
                q = Math.max(q, best);
                been.add((long) bi << 32 | bj & 0xffffffffL);
                ci = bi;
                cj = bj;
                reach = 1;
                steps++;
            }
            System.out.printf("[bed] from %s: %d steps, most water %.0f m3/s%n", n, steps, q);
        }
        System.out.printf("[bed] %d cells looked at, %d classes above 60 m3/s%n", cells, tiles.size());
        if (tiles.isEmpty()) throw new IllegalStateException("no river over 60 m3/s found");
        return String.join(";", tiles.values());
    }

    /** Tiles along the largest river of each of the cells -Dtd.cells=i,j;i,j: a quarter, half and three quarters of the way, each tile once. */
    private static String along() throws Exception {
        java.util.LinkedHashSet<String> tiles = new java.util.LinkedHashSet<>();
        for (String c : System.getProperty("td.cells").split(";")) {
            int ci = Integer.parseInt(c.split(",")[0]), cj = Integer.parseInt(c.split(",")[1]);
            var cr = LocalTerrainProvider.getRiverCells(ci, cj, ci + 1, cj + 1)[0];
            if (cr == null) continue;
            var most = cr.reaches.stream().filter(r -> r.discharge != null && r.n >= 6).max(java.util.Comparator.comparingDouble(r -> r.discharge[r.n / 2])).orElse(null);
            if (most == null) continue;
            for (int q = 1; q <= 3; q++) {
                int k = most.n * q / 4, x = (int) Math.floor((cr.oj + (double) most.j[k]) * 30) & ~255, z = (int) Math.floor((cr.oi + (double) most.i[k]) * 30) & ~255;
                System.out.printf("[bed] cell %s: river of %.1f m3/s, %.0f m wide, reach depth %.2f m: tile %d,%d%n", c, most.discharge[k], 2 * most.halfWidth[k], most.depth[k], x, z);
                tiles.add(x + "," + z);
            }
        }
        if (tiles.isEmpty()) throw new IllegalStateException("no river in these cells");
        return String.join(";", tiles);
    }
}
