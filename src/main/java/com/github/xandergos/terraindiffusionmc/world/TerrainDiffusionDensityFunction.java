package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.worldgen.CliffRelief;
import com.github.xandergos.terraindiffusionmc.worldgen.Landforms;
import com.mojang.serialization.MapCodec;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Density function that drives the Terrain Diffusion final-density +
 * preliminary-surface-level noise router entries.
 *
 * <p>26.2 confirmed signatures (via mcsrc.dev decompiled source of
 * {@code net.minecraft.world.level.levelgen.DensityFunction}):
 * <ul>
 *   <li>{@code double compute(DensityFunction.FunctionContext)} — replaces Yarn
 *       {@code sample(NoisePos)}.</li>
 *   <li>{@code void fillArray(double[], DensityFunction.ContextProvider)} — replaces
 *       Yarn {@code fill(double[], EachApplier)}; {@code ContextProvider#forIndex(int)}
 *       returns a {@code FunctionContext} (replaces {@code EachApplier#at(int)}).</li>
 *   <li>{@code DensityFunction mapChildren(DensityFunction.Visitor)} — replaces
 *       Yarn {@code apply(DensityFunctionVisitor)}.</li>
 *   <li>{@code KeyDispatchDataCodec<? extends DensityFunction> codec()} — the
 *       registered registry value is still a {@link MapCodec} (loot-type
 *       unrolling), but the instance method now returns a
 *       {@link KeyDispatchDataCodec} (moved from DFU's
 *       {@code com.mojang.serialization} to {@code net.minecraft.util} in 26.2)
 *       wrapping it via {@link KeyDispatchDataCodec#of(MapCodec)}.</li>
 * </ul>
 */
public class TerrainDiffusionDensityFunction implements DensityFunction {
    /** Registered to {@code BuiltInRegistries.DENSITY_FUNCTION_TYPE}. */
    public static final MapCodec<TerrainDiffusionDensityFunction> CODEC =
            MapCodec.unit(TerrainDiffusionDensityFunction::new);

    @Override
    public double compute(DensityFunction.FunctionContext pos) {
        return columns().compute(pos);
    }

    @Override
    public void fillArray(double[] densities, DensityFunction.ContextProvider contextProvider) {
        contextProvider.fillAllDirectly(densities, columns());
    }

    /** Blocks before a planet's seam over which the small-scale relief fades into the relief one circumference west. */
    static final int SEAM_FADE = 512;

    /**
     * The column density {@code targetHeight - y} with cliff relief and landforms. Planet worlds: made from the place
     * within one circumference (so the margin past an edge is the same ground), and just before the seam faded into
     * the relief one circumference west, which runs on without a step into the first column past it.
     */
    static double relief(int x, int y, int z, int targetHeight) {
        if (!WorldPlanet.active()) {
            return Landforms.apply(x, y, z, targetHeight - y + CliffRelief.offset(x, y, z, targetHeight));
        }
        int c = WorldPlanet.periodBlocks();
        long zp = WorldPlanet.poleBlocks();
        // past a pole: the place the same distance before it, half way round (the margin is that ground)
        int zc = (int) WorldPlanet.foldRow(z, zp);
        int xc = WorldPlanet.rowMirrored(z, zp) ? WorldPlanet.wrap(x + c / 2, c) : WorldPlanet.wrap(x, c);
        double a = seamRelief(xc, y, zc, targetHeight, c);
        // near a pole the relief is blended with the relief on the same row half way round, as the heights are
        double d = zp - Math.abs(zc + 0.5);
        double w = WorldPlanet.poleOwnWeight(d,
                com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.POLE_BAND);
        if (w >= 1) return a;
        double b = seamRelief(WorldPlanet.wrap(xc + c / 2, c), y, zc, targetHeight, c);
        return w * a + (1 - w) * b;
    }

    /** The relief at canonical (xc, z), faded just before the seam into the relief one circumference west. */
    private static double seamRelief(int xc, int y, int z, int targetHeight, int c) {
        double a = Landforms.apply(xc, y, z, targetHeight - y + CliffRelief.offset(xc, y, z, targetHeight));
        int d = c / 2 - xc;   // 1 .. c: blocks to the seam
        if (d > SEAM_FADE) return a;
        double t = (d - 0.5) / SEAM_FADE, w = t * t * (3 - 2 * t);
        int xw = xc - c;
        double b = Landforms.apply(xw, y, z, targetHeight - y + CliffRelief.offset(xw, y, z, targetHeight));
        return w * a + (1 - w) * b;
    }

    /**
     * The columns a thread filled last. The game asks for a chunk in cells of 4 x 8 x 4 blocks, one above the other, so
     * the same 16 columns come back for every cell from the top of the world to its floor. Away from a column's surface
     * its density is a plain difference: only the rows that cliffs or landforms can change are worked out one by one.
     */
    private static final class Columns extends TerrainDiffusionDensityFunction {
        static final int SIZE = 16;
        final int[] x = new int[SIZE], z = new int[SIZE], height = new int[SIZE], lo = new int[SIZE], hi = new int[SIZE];
        final boolean[] known = new boolean[SIZE];
        /** The tiles the columns are from ({@link LocalTerrainProvider#cacheStamp()}). */
        long stamp;

        /** Slot of column (x, z), or -1 when there is no tile for it. */
        int slot(int px, int pz) {
            int s = (px & 3) << 2 | pz & 3;
            return known[s] && x[s] == px && z[s] == pz || load(s, px, pz) ? s : -1;
        }

        @Override
        public double compute(DensityFunction.FunctionContext pos) {
            int px = pos.blockX(), py = pos.blockY(), pz = pos.blockZ();
            int s = slot(px, pz);
            if (s < 0) return -py;
            int h = height[s];
            return py < lo[s] || py > hi[s] ? h - py : relief(px, py, pz, h);
        }

        private boolean load(int s, int px, int pz) {
            known[s] = false;
            int tileSize = TerrainDiffusionConfig.tileSize();
            int tileShift = Integer.numberOfTrailingZeros(tileSize);
            int x0 = px >> tileShift << tileShift, z0 = pz >> tileShift << tileShift;
            HeightmapData data = LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + tileSize, x0 + tileSize);
            if (data == null || data.heightmap == null) return false;
            int localX = Math.max(0, Math.min(data.width - 1, px - x0)), localZ = Math.max(0, Math.min(data.height - 1, pz - z0));
            x[s] = px;
            z[s] = pz;
            height[s] = HeightConverter.convertToMinecraftHeight(data.heightmap[localZ][localX]);
            long rows = reliefRows(px, pz, height[s]);
            lo[s] = (int) (rows >> 32);
            hi[s] = (int) rows;
            return known[s] = true;
        }
    }

    /**
     * Ground height of column (x, z), and the lowest and the highest row that cliffs or landforms can change there: outside them it is
     * solid below the height and open from there on, on a planet also near its seam and its poles, where two places are blended.
     */
    public static void column(int x, int z, int[] out) {
        Columns c = columns();
        int s = c.slot(x, z);
        int h = out[0] = s < 0 ? 0 : c.height[s];
        out[1] = Integer.MAX_VALUE;
        out[2] = Integer.MIN_VALUE;
        if (s < 0) return;
        if (!WorldPlanet.active()) {
            changed(x, z, h, out);
            return;
        }
        int p = WorldPlanet.periodBlocks();
        long zp = WorldPlanet.poleBlocks();
        int zc = (int) WorldPlanet.foldRow(z, zp), xc = WorldPlanet.rowMirrored(z, zp) ? WorldPlanet.wrap(x + p / 2, p) : WorldPlanet.wrap(x, p);
        boolean pole = zp - Math.abs(zc + 0.5) < LocalTerrainProvider.POLE_BAND;
        for (int k = 0; k < (pole ? 2 : 1); k++) {
            int xk = k == 0 ? xc : WorldPlanet.wrap(xc + p / 2, p);
            changed(xk, zc, h, out);
            if (p / 2 - xk <= SEAM_FADE) changed(xk - p, zc, h, out);
        }
    }

    /** Widens the rows in {@code out} by those that cliffs and landforms change at one place. */
    private static void changed(int x, int z, int h, int[] out) {
        for (int[] b : new int[][]{CliffRelief.band(x, z, h), Landforms.band(x, z)}) {
            if (b == null) continue;
            out[1] = Math.min(out[1], b[0]);
            out[2] = Math.max(out[2], b[1]);
        }
    }

    private static final ThreadLocal<Columns> COLUMNS = ThreadLocal.withInitial(Columns::new);

    private static Columns columns() {
        Columns c = COLUMNS.get();
        long stamp = LocalTerrainProvider.cacheStamp();
        if (c.stamp != stamp) {
            java.util.Arrays.fill(c.known, false);
            c.stamp = stamp;
        }
        return c;
    }

    /**
     * The rows (lo in the upper half, hi in the lower) outside which {@link #relief} is exactly {@code targetHeight - y}.
     * Every row where a planet's relief is blended with that of another place, whose sum may differ in the last digit.
     */
    private static long reliefRows(int x, int z, int targetHeight) {
        final long all = (long) Integer.MIN_VALUE << 32 | Integer.MAX_VALUE;
        if (WorldPlanet.active()) {
            int c = WorldPlanet.periodBlocks();
            long zp = WorldPlanet.poleBlocks();
            // (the planet's own columns only, away from its seam and its poles)
            if (x < -(c / 2) || c / 2 - x <= SEAM_FADE || zp - Math.abs(z + 0.5) < LocalTerrainProvider.POLE_BAND) return all;
        }
        int[] a = CliffRelief.band(x, z, targetHeight), b = Landforms.band(x, z);
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        if (a != null) {
            lo = a[0];
            hi = a[1];
        }
        if (b != null) {
            lo = Math.min(lo, b[0]);
            hi = Math.max(hi, b[1]);
        }
        return (long) lo << 32 | hi & 0xffffffffL;
    }

    @Override
    public DensityFunction mapChildren(DensityFunction.Visitor visitor) {
        // This is a LEAF density function (no child DensityFunction arguments),
        // so there are no children to map. Returning `this` matches vanilla's
        // SimpleFunction#mapChildren contract. Calling visitor.apply(this) here
        // would cause infinite recursion: vanilla's mapAll() default impl creates
        // a RecursiveVisitor whose apply(input) calls input.mapChildren(this),
        // so a self-referential mapChildren → visitor.apply(this) → mapChildren
        // loop would stack-overflow (verified: crash log shows exactly that).
        return this;
    }

    @Override
    public double minValue() {
        // targetHeight - y over the whole 4064-block range Minecraft allows
        return WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE ? -24_000 : -4064;
    }

    @Override
    public double maxValue() {
        return WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE ? 24_000 : 4064;
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return KeyDispatchDataCodec.of(CODEC);
    }
}
