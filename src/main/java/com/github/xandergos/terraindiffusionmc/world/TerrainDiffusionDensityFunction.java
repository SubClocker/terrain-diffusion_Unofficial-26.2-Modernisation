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
        int x = pos.blockX();
        int z = pos.blockZ();
        int y = pos.blockY();

        int tileSize = TerrainDiffusionConfig.tileSize();
        int tileShift = Integer.numberOfTrailingZeros(tileSize);

        int tileX = x >> tileShift;
        int tileZ = z >> tileShift;

        int blockStartX = tileX << tileShift;
        int blockStartZ = tileZ << tileShift;
        int blockEndX = blockStartX + tileSize;
        int blockEndZ = blockStartZ + tileSize;

        HeightmapData data = LocalTerrainProvider.getInstance().fetchHeightmap(blockStartZ, blockStartX, blockEndZ, blockEndX);
        if (data == null || data.heightmap == null) {
            return -y;
        }

        int localX = Math.max(0, Math.min(data.width  - 1, x - blockStartX));
        int localZ = Math.max(0, Math.min(data.height - 1, z - blockStartZ));

        int targetHeight = HeightConverter.convertToMinecraftHeight(data.heightmap[localZ][localX]);
        return relief(x, y, z, targetHeight);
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

    private static final class FillContext {
        int blockStartX, blockStartZ, blockEndX, blockEndZ;
        HeightmapData data;

        void update(int x, int z) {
            if (x < blockStartX || x >= blockEndX) this.init(x, z);
            if (z < blockStartZ || z >= blockEndZ) this.init(x, z);
        }

        void init(int x, int z) {
            int tileSize = TerrainDiffusionConfig.tileSize();
            int tileShift = Integer.numberOfTrailingZeros(tileSize);

            int tileX = x >> tileShift;
            int tileZ = z >> tileShift;

            this.blockStartX = tileX << tileShift;
            this.blockStartZ = tileZ << tileShift;
            this.blockEndX = blockStartX + tileSize;
            this.blockEndZ = blockStartZ + tileSize;

            this.data = LocalTerrainProvider.getInstance()
                .fetchHeightmap(blockStartZ, blockStartX, blockEndZ, blockEndX);
        }
    }

    @Override
    public void fillArray(double[] densities, DensityFunction.ContextProvider contextProvider) {
        if (densities.length == 0) return;

        FillContext ctx = new FillContext();
        DensityFunction.FunctionContext pos = contextProvider.forIndex(0);
        int x = pos.blockX();
        int z = pos.blockZ();
        int y = pos.blockY();
        ctx.init(x, z);

        for (int i = 0; i < densities.length; i++) {
            pos = contextProvider.forIndex(i);
            x = pos.blockX();
            z = pos.blockZ();
            y = pos.blockY();
            ctx.update(x, z);

            HeightmapData data = ctx.data;
            if (data == null || data.heightmap == null) {
                densities[i] = -y;
                continue;
            }

            int localX = Math.max(0, Math.min(data.width  - 1, x - ctx.blockStartX));
            int localZ = Math.max(0, Math.min(data.height - 1, z - ctx.blockStartZ));

            int targetHeight = HeightConverter
                .convertToMinecraftHeight(data.heightmap[localZ][localX]);
            densities[i] = relief(x, y, z, targetHeight);
        }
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
        return -4064;
    }

    @Override
    public double maxValue() {
        return 4064;
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return KeyDispatchDataCodec.of(CODEC);
    }
}
