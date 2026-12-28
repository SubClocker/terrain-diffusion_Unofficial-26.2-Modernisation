package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.github.xandergos.terraindiffusionmc.cubic.TallLand;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.*;

import java.util.List;

/**
 * -Dtd.check=ground: the mod's own land in columns of 23,088 blocks. Each column is filled by {@link TallLand}, and once more slowly by
 * the game's rule, every block asked for by itself and set through the column's own method; both must be the same, block by block, and
 * have the same height maps. -Dtd.places=x,z;x,z: corners of tiles; -Dtd.seed=; from stand-ins for the models or from kept windows.
 */
final class GroundCheck {
    static final LevelHeightAccessor TALL = LevelHeightAccessor.create(WidePos.MIN_Y, WidePos.HEIGHT);

    static void main(String[] a) throws Exception {
        WidePos.on = true;
        long seed = Long.getLong("td.seed", 5225971578199142948L);
        var scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, WorldScaleManager.METRE);
        ExactPlaces.set(true);
        ContinentSize.set(ContinentSize.EARTH);
        FeatureVersions.applyNew();
        WorldFalls.set(WorldFalls.CURRENT);
        WorldSoils.set(WorldSoils.CURRENT);
        WorldPlanet.set(WorldPlanet.CURRENT, ContinentSize.EARTH, WorldScaleManager.METRE);
        BedCheck.planet(seed);
        LocalTerrainProvider.init(seed);
        System.out.printf("[ground] scale %d, planet %s, sea level %d, %d m are block %d, -4,000 m are block %d%n", WorldScaleManager.getCurrentScale(), WorldPlanet.active(), HeightConverter.seaLevel(), 1234, HeightConverter.convertToMinecraftHeight((short) 1234), HeightConverter.convertToMinecraftHeight((short) -4000));

        DensityFunction o = DensityFunctions.zero(), land = new TerrainDiffusionDensityFunction();
        var settings = new NoiseGeneratorSettings(NoiseSettings.create(WidePos.MIN_Y, WidePos.HEIGHT, 1, 2), Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState(),
                new NoiseRouter(o, o, o, o, o, o, o, o, o, o, land, land, o, o, o), null, List.of(), 0, false, false, false, false);
        var m = NoiseBasedChunkGenerator.class.getDeclaredMethod("createFluidPicker", NoiseGeneratorSettings.class);
        m.setAccessible(true);
        Aquifer.FluidPicker fluids = (Aquifer.FluidPicker) m.invoke(null, !Boolean.getBoolean("td.oldlava") ? settings : new NoiseGeneratorSettings(NoiseSettings.create(-2032, 4064, 1, 2), settings.defaultBlock(), settings.defaultFluid(),
                settings.noiseRouter(), null, List.of(), 0, false, false, false, false)); // (on purpose: the lava line of a world no taller than the game allows)

        int per = Integer.getInteger("td.per", 20), set = 0, wrong = 0, done = 0, bases = 0, planted = 0;
        int[] kinds = new int[9];
        long fastest = Long.MAX_VALUE, sum = 0;
        List<Long> times = new java.util.ArrayList<>();
        Waits waits = new Waits(Thread.currentThread(), 5);
        for (String p : (System.getProperty("td.places").equals("deep") ? deep() : System.getProperty("td.places")).split(";")) {
            int x0 = Integer.parseInt(p.split(",")[0]) & ~255, z0 = Integer.parseInt(p.split(",")[1]) & ~255;
            long t = System.nanoTime();
            var d = LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + 256, x0 + 256);
            int lo = 99_999, hi = -99_999, wet = 0;
            for (int k = 0; k < 65_536; k++) {
                lo = Math.min(lo, d.heightmap[k >> 8][k & 255]);
                hi = Math.max(hi, d.heightmap[k >> 8][k & 255]);
                if (d.water != null && d.water[k >> 8][k & 255] != com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData.NO_WATER) wet++;
            }
            System.out.printf("[ground] tile %d, %d: %d ms, ground %d to %d m, %d of 65,536 columns with river or lake; %d MB used%n", x0, z0, (System.nanoTime() - t) / 1_000_000, lo, hi, wet, (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20);
            for (int n = 0; n < per; n++) {
                int q = n * 97 % 256; // spread over the tile
                ChunkPos at = new ChunkPos((x0 >> 4) + (q & 15), (z0 >> 4) + (q >> 4));
                ProtoChunk fast = new ProtoChunk(at, UpgradeData.EMPTY, TALL, LightCheck.FACTORY, null);
                waits.begin();
                long s = System.nanoTime();
                TallLand.fill(fast, settings, fluids);
                s = System.nanoTime() - s;
                String why = waits.end();
                sum += s;
                times.add(s);
                if (s > 200_000_000) System.out.printf("[ground] slow: chunk %s at %d, %d: %s%n", at, at.getMinBlockX(), at.getMinBlockZ(), why);
                fastest = Math.min(fastest, s);
                boolean whole = n < 1; // set through the column's own method, slow
                ProtoChunk slow = whole ? new ProtoChunk(at, UpgradeData.EMPTY, TALL, LightCheck.FACTORY, null) : null;
                if (whole) set++;
                int own = 0, w = compare(fast, slow, at, land, settings, fluids, kinds);
                for (LevelChunkSection c : fast.getSections()) if (!(c instanceof SharedSection)) own++;
                kinds[4] += own;
                wrong += w > 0 ? 1 : 0;
                done++;
                if (w > 0) System.out.printf("[ground] WRONG chunk %s: %d blocks or heights differ%n", at, w);
                // what the game asks of places that are not made yet
                for (int k = 0; k < 256; k += 37) {
                    int x = at.getMinBlockX() + (k & 15), z = at.getMinBlockZ() + (k >> 4);
                    for (var type : new Heightmap.Types[]{Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG})
                        if (TallLand.column(TALL, settings, fluids, x, z, null, type.isOpaque()).orElse(WidePos.MIN_Y) != fast.getHeight(type, k & 15, k >> 4) + 1) bases++;
                }
                if (n == 1) { // the comparison itself: one block changed deep in the rock, one in the air
                    // (300 below the ground, not at a set height: the sea's floor may lie at -9,300)
                    for (int y : new int[]{Math.max(WidePos.MIN_Y + 40, fast.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 7, 3) - 300), 11_000}) {
                        BlockPos b = new BlockPos(at.getMinBlockX() + 7, y, at.getMinBlockZ() + 3);
                        BlockState was = fast.getBlockState(b);
                        fast.setBlockState(b, Blocks.GLASS.defaultBlockState());
                        int found = compare(fast, null, at, land, settings, fluids, new int[9]), want = y < 11_000 ? 1 : 2; // (in the air it is the column's new top as well)
                        planted++;
                        if (found != want) {
                            wrong++;
                            System.out.printf("[ground] WRONG the planted block at %d gave %d differences, not %d%n", y, found, want);
                        }
                        fast.setBlockState(b, was);
                    }
                }
            }
        }
        System.out.printf("[ground] %d columns of 256 x 23,088 blocks, %d of them also set block by block: %d with a difference; %d of the heights asked before a place is made are wrong%n", done, set, wrong, bases);
        System.out.printf("[ground] among their 256 x %d columns: %d under the sea, %d with river or lake, %d that cliffs or landforms change, %d with water or rock over an opening%n", done, kinds[0], kinds[1], kinds[2], kinds[3]);
        java.util.Collections.sort(times);
        if (!times.isEmpty()) System.out.printf("[ground] filling a column: half take less than %.2f ms, nine of ten less than %.2f ms, the slowest %.0f ms%n", times.get(times.size() / 2) / 1e6, times.get(times.size() * 9 / 10) / 1e6, times.getLast() / 1e6);
        System.out.printf("[ground] filling a column: mean %.2f ms, fastest %.2f ms; %.1f sections of its own%n", sum / 1e6 / done, fastest / 1e6, kinds[4] / (double) done);
        System.out.printf("[ground] %d blocks planted on purpose, deep in the rock and high in the air%n", planted);
        System.out.printf("[ground] blocks of lava: %d by the rule, %d in the filled columns; columns of the sea whose surface is not at 0: %d; columns whose ground is lower than -54: %d%n", kinds[5], kinds[7], kinds[6], kinds[8]);
        Proof.compared(done, 1, "columns");
        System.out.println("[ground] RESULT " + (wrong + bases + kinds[5] + kinds[6] + kinds[7] == 0 && done >= 1 ? "pass" : "FAIL"));
    }

    /**
     * Tiles in the sea: over a shelf, on the deepest ground, on the steepest slope under water, and where a slope crosses the row -54, under
     * which the game has lava in place of water; found on the coarse map, then on the ground of 30 m.
     */
    private static String deep() throws Exception {
        int[] shelf = null, deepest = null;
        double low = 0;
        java.util.TreeMap<Double, int[]> steep = new java.util.TreeMap<>(), edge = new java.util.TreeMap<>();
        for (int a = -2; a < 2; a++) for (int b = -3; b < 3; b++) {
            float[] e = LocalTerrainProvider.getHydroSurvey(a * 64, b * 64, 64)[0];
            for (int i = 1; i < 63; i++) for (int j = 1; j < 63; j++) {
                float h = e[i * 64 + j];
                if (h >= 0) continue;
                double d = 0, land = -1e9;
                for (int k : new int[]{-1, 1, -64, 64}) {
                    d = Math.max(d, Math.abs(e[i * 64 + j + k] - h));
                    land = Math.max(land, e[i * 64 + j + k]);
                }
                int[] at = {a * 64 + i, b * 64 + j};
                if (h < low) {
                    low = h;
                    deepest = at;
                }
                if (shelf == null && h < -90 && h > -250 && d < 40) shelf = at;
                if (h < -400) steep.put(d, at);
                if (land > 0 && h < -100) edge.put(land - h, at);
            }
        }
        StringBuilder out = new StringBuilder();
        for (int[] c : new int[][]{shelf, deepest}) if (c != null) out.append(c[1] * 7_680 + 3_840).append(',').append(c[0] * 7_680 + 3_840).append(';');
        for (var m : List.of(steep, edge)) {
            double most = 0;
            String best = null, text = "";
            int n = 0;
            for (int[] c : m.descendingMap().values()) {
                if (++n > 3) break;
                float[] e = LocalTerrainProvider.getPipelineData(c[0] * 256, c[1] * 256, c[0] * 256 + 256, c[1] * 256 + 256, false)[0];
                for (int i = 0; i + 9 <= 256; i += 4) for (int j = 0; j + 9 <= 256; j += 4) {
                    float lo = 1e9f, hi = -1e9f;
                    for (int p = 0; p < 81; p++) {
                        float h = e[(i + p / 9) * 256 + j + p % 9];
                        lo = Math.min(lo, h);
                        hi = Math.max(hi, h);
                    }
                    boolean fits = m == steep ? hi < -100 : lo < -90 && hi > -54;
                    if (fits && hi - lo > most) {
                        most = hi - lo;
                        best = (c[1] * 7_680 + j * 30) + "," + (c[0] * 7_680 + i * 30);
                        text = String.format("%.0f to %.0f m over 270 m", lo, hi);
                    }
                }
            }
            System.out.println("[ground] " + (m == steep ? "steepest under water: " : "steepest across the row -54: ") + best + ", " + text);
            if (best != null) out.append(best).append(';');
        }
        System.out.printf("[ground] places in the sea: %s (deepest cell %.0f m)%n", out, low);
        return out.toString();
    }

    private static int compare(ProtoChunk fast, ProtoChunk slow, ChunkPos at, DensityFunction land, NoiseGeneratorSettings settings, Aquifer.FluidPicker fluids, int[] kinds) {
        int bad = 0;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        LevelChunkSection[] s = fast.getSections();
        int[] rows = new int[3];
        for (int k = 0; k < 256; k++) {
            int x = at.getMinBlockX() + (k & 15), z = at.getMinBlockZ() + (k >> 4), floor = WidePos.MIN_Y, top = floor, changes = 0;
            BlockState last = null;
            for (int y = WidePos.MIN_Y; y < WidePos.MIN_Y + WidePos.HEIGHT; y++) {
                BlockState b = land.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0 ? settings.defaultBlock() : fluids.computeFluid(x, y, z).at(y);
                if (b != last) changes++;
                last = b;
                if (b.is(Blocks.LAVA)) kinds[5]++;
                if (!b.isAir()) top = y + 1;
                if (Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(b)) floor = y + 1;
                BlockState made = s[y - WidePos.MIN_Y >> 4].getBlockState(k & 15, y & 15, k >> 4);
                if (made != b) bad++;
                if (made.is(Blocks.LAVA)) kinds[7]++;
                if (slow != null && !b.isAir()) slow.setBlockState(p.set(x, y, z), b);
            }
            if (fast.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, k & 15, k >> 4) != floor - 1 || fast.getHeight(Heightmap.Types.WORLD_SURFACE_WG, k & 15, k >> 4) != top - 1) bad++;
            TerrainDiffusionDensityFunction.column(x, z, rows);
            if (rows[0] < 0) kinds[0]++;
            if (rows[0] < -54) kinds[8]++;
            if (rows[0] < 0 && RiverWater.surface(x, z) == Integer.MIN_VALUE && top != 0) kinds[6]++;
            if (RiverWater.surface(x, z) != Integer.MIN_VALUE) kinds[1]++;
            if (rows[1] <= rows[2]) kinds[2]++;
            if (changes > (top > floor ? 3 : 2)) kinds[3]++;
        }
        if (slow == null) return bad;
        Heightmap.primeHeightmaps(slow, java.util.EnumSet.of(Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG));
        for (int i = 0; i < s.length; i++) for (int k = 0; k < 4096; k++)
            if (s[i].getBlockState(k & 15, k >> 8, k >> 4 & 15) != slow.getSection(i).getBlockState(k & 15, k >> 8, k >> 4 & 15)) bad++;
        for (int k = 0; k < 256; k++) for (var type : new Heightmap.Types[]{Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG})
            if (fast.getHeight(type, k & 15, k >> 4) != slow.getHeight(type, k & 15, k >> 4)) bad++;
        return bad;
    }
}
