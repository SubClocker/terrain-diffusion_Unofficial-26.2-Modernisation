package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

import java.util.OptionalInt;
import java.util.function.Predicate;

/**
 * The mod's own land in a column of 23,088 blocks. The game asks for every block of a column, 5.9 million here, and writes past the
 * path that opens a shared section. This lays what is one block all through as shared sections, and asks only for the rows in between:
 * from the lowest ground, or the lowest row that cliffs and landforms change, to the highest ground or water. The outcome is the same
 * as block by block.
 */
public final class TallLand {
    /** The ground below the lowest place that can be seen from outside gets its soil and rock layers down to here, in blocks. */
    private static final int SHELL = 64;

    private TallLand() {
    }

    /** One column of blocks: solid below {@code lo}, open from {@code hi} on, in between as the density says; {@code top}: from here on air. */
    private static final class Column implements DensityFunction.FunctionContext {
        private final TerrainDiffusionDensityFunction land = new TerrainDiffusionDensityFunction();
        private final NoiseGeneratorSettings settings;
        private final Aquifer.FluidPicker fluids;
        private final int[] rows = new int[3];
        int x, y, z, height, lo, hi, top;
        /** Whether nothing but the sea lies over the ground here. */
        boolean plain;

        Column(NoiseGeneratorSettings settings, Aquifer.FluidPicker fluids) {
            this.settings = settings;
            this.fluids = fluids;
        }

        Column at(int x, int z) {
            this.x = x;
            this.z = z;
            TerrainDiffusionDensityFunction.column(x, z, rows);
            height = rows[0];
            lo = Math.min(height, rows[1]);
            hi = Math.max(height, rows[2] == Integer.MAX_VALUE ? rows[2] : rows[2] + 1);
            int river = RiverWater.surface(x, z);
            plain = river == Integer.MIN_VALUE;
            top = Math.max(hi, Math.max(settings.seaLevel(), river));
            while (!plain && !fluid(top).isAir()) top++; // a waterfall stands over the lower water
            return this;
        }

        BlockState fluid(int y) {
            return fluids.computeFluid(x, y, z).at(y);
        }

        BlockState block(int y) {
            this.y = y;
            boolean solid = y < rows[1] || y > rows[2] ? y < height : land.compute(this) > 0;
            return solid ? settings.defaultBlock() : fluid(y);
        }

        @Override
        public int blockX() {
            return x;
        }

        @Override
        public int blockY() {
            return y;
        }

        @Override
        public int blockZ() {
            return z;
        }
    }

    /** Fills a column whose sections are still shared air. */
    public static void fill(ChunkAccess c, NoiseGeneratorSettings settings, Aquifer.FluidPicker fluids) {
        int x0 = c.getPos().getMinBlockX(), z0 = c.getPos().getMinBlockZ(), lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, top = Integer.MIN_VALUE;
        Column[] columns = new Column[256];
        boolean plain = true;
        for (int k = 0; k < 256; k++) {
            Column b = columns[k] = new Column(settings, fluids).at(x0 + (k & 15), z0 + (k >> 4));
            lo = Math.min(lo, b.lo);
            hi = Math.max(hi, b.hi);
            top = Math.max(top, b.top);
            plain &= b.plain;
        }
        Heightmap floor = c.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG), surface = c.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        int[] solid = new int[256], any = new int[256];
        java.util.Arrays.fill(solid, Integer.MIN_VALUE);
        java.util.Arrays.fill(any, Integer.MIN_VALUE);
        LevelChunkSection[] sections = c.getSections();
        LevelChunkSection below = null;
        BlockState rock = settings.defaultBlock();
        for (int i = 0; i < sections.length; i++) {
            int y0 = c.getSectionYFromSectionIndex(i) << 4;
            if (y0 >= top) break;
            if (!(sections[i] instanceof SharedSection h)) throw new IllegalStateException("A column that is to be filled holds something already: " + c.getPos() + ", section " + (y0 >> 4));
            LevelChunkSection s;
            if (y0 + 16 <= lo) {
                s = h.of(rock);
                java.util.Arrays.fill(solid, y0 + 15);
                java.util.Arrays.fill(any, y0 + 15);
            } else if (plain && y0 >= hi && y0 + 16 <= settings.seaLevel()) {
                s = h.of(settings.defaultFluid());
                java.util.Arrays.fill(any, y0 + 15);
            } else {
                LevelChunkSection own = h.own();
                for (int k = 0; k < 256; k++) for (int y = y0; y < y0 + 16; y++) {
                    BlockState b = columns[k].block(y);
                    if (b.isAir()) continue;
                    own.setBlockState(k & 15, y & 15, k >> 4, b, false);
                    any[k] = y;
                    if (b == rock) solid[k] = y;
                }
                s = h.shared(own, below);
            }
            SharedSection.put(sections, i, s);
            below = s;
        }
        for (int k = 0; k < 256; k++) {
            if (solid[k] != Integer.MIN_VALUE) floor.update(k & 15, solid[k], k >> 4, rock);
            if (any[k] != Integer.MIN_VALUE) surface.update(k & 15, any[k], k >> 4, rock);
        }
    }

    /** The mod's biomes stand in columns: worked out once and shared by all sections. */
    public static void biomes(ChunkAccess c, BiomeResolver source, Climate.Sampler sampler) {
        LevelChunkSection[] sections = c.getSections();
        SharedSection first = (SharedSection) sections[0];
        LevelChunkSection own = first.own();
        own.fillBiomesFromNoise(source, sampler, QuartPos.fromBlock(c.getPos().getMinBlockX()), 0, QuartPos.fromBlock(c.getPos().getMinBlockZ()));
        SharedSection all = (SharedSection) first.shared(own, null);
        for (int i = 0; i < sections.length; i++) SharedSection.put(sections, i, all.of(((SharedSection) sections[i]).block));
    }

    /**
     * The row down to which the surface rules are asked in a column. Below it nothing can be seen from outside, whatever the slope: the
     * ground of the columns around counts too.
     */
    public static int shell(ChunkAccess c) {
        int x0 = c.getPos().getMinBlockX(), z0 = c.getPos().getMinBlockZ(), lo = Integer.MAX_VALUE;
        int[] rows = new int[3];
        for (int x = -1; x <= 16; x++) for (int z = -1; z <= 16; z++) {
            TerrainDiffusionDensityFunction.column(x0 + x, z0 + z, rows);
            lo = Math.min(lo, Math.min(rows[0], rows[1]));
        }
        return Math.max(c.getMinY(), lo - SHELL & ~15);
    }

    /** What no surface rule reaches: deepslate where the game has it, and the world's floor. Until the rock brings its own layers. */
    public static void deep(ChunkAccess c, int sea) {
        LevelChunkSection[] sections = c.getSections();
        for (int i = 0; i < sections.length && (c.getSectionYFromSectionIndex(i) << 4) + 15 <= sea - 63; i++)
            if (sections[i] instanceof SharedSection h && h.block == Blocks.STONE.defaultBlockState()) SharedSection.put(sections, i, h.of((i == 0 ? Blocks.BEDROCK : Blocks.DEEPSLATE).defaultBlockState()));
    }

    /** What the game asks of a place that is not made yet: the height above the highest block that fits, or all blocks. */
    public static OptionalInt column(LevelHeightAccessor h, NoiseGeneratorSettings settings, Aquifer.FluidPicker fluids, int x, int z, java.util.function.Consumer<NoiseColumn> all, Predicate<BlockState> test) {
        Column c = new Column(settings, fluids).at(x, z);
        int from = Math.max(h.getMinY(), settings.noiseSettings().minY()), to = Math.min(h.getMaxY() + 1, c.top);
        if (all != null) {
            BlockState[] blocks = new BlockState[h.getHeight()];
            java.util.Arrays.fill(blocks, Blocks.AIR.defaultBlockState());
            for (int y = from; y < to; y++) blocks[y - h.getMinY()] = y < c.lo ? settings.defaultBlock() : c.block(y);
            all.accept(new NoiseColumn(h.getMinY(), blocks));
        }
        if (test != null) for (int y = to - 1; y >= from; y--) if (test.test(c.block(y))) return OptionalInt.of(y + 1);
        return OptionalInt.empty();
    }
}
