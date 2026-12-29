package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shallow pools, bog pools, flood sheets and meandering creeks sunk one or two
 * blocks into flat ground. A column only becomes water when the blocks around
 * and under the water are solid (or water), so the water is always contained
 * and never spills down a slope or into a cave. With {@code ridged=true} the noise is folded into narrow
 * winding channels (tidal creeks, braided backwaters).
 */
public class SurfacePoolsFeature extends Feature<SurfacePoolsFeature.Config> {

    public record Config(ResourceKey<Biome> biome, float threshold, float scale, int depth, boolean ridged,
                         BlockState fluid, BlockStateProvider bed, Optional<BlockStateProvider> edge,
                         Optional<BlockStateProvider> surfacePlant, float surfacePlantChance)
            implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(i -> i.group(
                ResourceKey.codec(Registries.BIOME).fieldOf("biome").forGetter(Config::biome),
                Codec.FLOAT.fieldOf("threshold").forGetter(Config::threshold),
                Codec.FLOAT.optionalFieldOf("scale", 0.035f).forGetter(Config::scale),
                Codec.intRange(1, 4).optionalFieldOf("depth", 1).forGetter(Config::depth),
                Codec.BOOL.optionalFieldOf("ridged", false).forGetter(Config::ridged),
                BlockState.CODEC.fieldOf("fluid").forGetter(Config::fluid),
                BlockStateProvider.CODEC.fieldOf("bed").forGetter(Config::bed),
                BlockStateProvider.CODEC.optionalFieldOf("edge").forGetter(Config::edge),
                BlockStateProvider.CODEC.optionalFieldOf("surface_plant").forGetter(Config::surfacePlant),
                Codec.FLOAT.optionalFieldOf("surface_plant_chance", 0f).forGetter(Config::surfacePlantChance)
        ).apply(i, Config::new));
    }

    /** The pools of our biomes by their numbers, null for most, and the pattern of each in the world of this seed. */
    private record Pools(Registry<Biome> of, long seed, Config[][] byId, FastNoiseLite[][] noise) {
    }

    private static volatile Pools pools;

    static {
        WorldCaches.also(SurfacePoolsFeature.class, "pools", () -> pools = null);
    }

    public SurfacePoolsFeature() {
        super(Config.CODEC);
    }

    /**
     * Whether the pattern of the pools wants water at a column, told by the place alone: the same before the pools of its chunk
     * are dug as after. It does not say that there is one: the ground may be too steep for it.
     */
    public static boolean wanted(WorldGenLevel level, int x, int z) {
        // the biome of the cell of four by four blocks, as the game asks for it
        int qx = (x & ~3) + 2, qz = (z & ~3) + 2, size = TerrainDiffusionConfig.tileSize();
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.peekTile(qx, qz);
        if (d == null || d.biomeIds == null) return false;
        int id = d.biomeIds[Math.min(d.height - 1, Math.floorMod(qz, size))][Math.min(d.width - 1, Math.floorMod(qx, size))];
        Pools all = pools(level);
        if (id < 0 || id >= all.byId.length || all.byId[id] == null) return false;
        for (int i = 0; i < all.byId[id].length; i++) if (deep(all.noise[id][i], all.byId[id][i], x, z)) return true;
        return false;
    }

    /** The first free block over a column where a pool may be, as it was before it was dug; {@code none} elsewhere. */
    public static int undug(WorldGenLevel level, int x, int z, int none) {
        return wanted(level, x, z) ? ColumnFeatureUtil.mapSurface(x, z, none) : none;
    }

    /** The first free block over the ground of a column by the map, before anything stood there. */
    public static int ground(int x, int z, int none) {
        return ColumnFeatureUtil.mapGround(x, z, none);
    }

    private static Pools pools(WorldGenLevel level) {
        Registry<Biome> of = level.registryAccess().lookupOrThrow(Registries.BIOME);
        Pools p = pools;
        if (p != null && p.of == of && p.seed == level.getSeed()) return p;
        TDBiome[] ours = TDBiome.values();
        Config[][] byId = new Config[ours.length + 1][];
        for (TDBiome t : ours) {
            Biome b = of.getValue(t.key);
            if (b == null) continue;
            List<Config> l = new ArrayList<>();
            for (HolderSet<PlacedFeature> step : b.getGenerationSettings().features()) for (Holder<PlacedFeature> f : step)
                f.value().getFeatures().forEach(c -> {
                    if (c.value().feature() instanceof SurfacePoolsFeature && c.value().config() instanceof Config q && q.biome().equals(t.key) && !elsewhere(q)) l.add(q);
                });
            if (l.isEmpty()) continue;
            if (t.id() >= byId.length) byId = java.util.Arrays.copyOf(byId, t.id() + 1);
            byId[t.id()] = l.toArray(new Config[0]);
        }
        FastNoiseLite[][] noise = new FastNoiseLite[byId.length][];
        for (int i = 0; i < byId.length; i++) {
            if (byId[i] == null) continue;
            noise[i] = new FastNoiseLite[byId[i].length];
            for (int k = 0; k < noise[i].length; k++) noise[i][k] = noise(level, byId[i][k]);
        }
        p = new Pools(of, level.getSeed(), byId, noise);
        pools = p;
        return p;
    }

    /** periglacial: the model-made bog pools, flarks and polygon ponds replace these noise pools */
    private static boolean elsewhere(Config c) {
        return com.github.xandergos.terraindiffusionmc.worldgen.periglacial.ColdGroundFeature.replacesNoisePools(c.biome().identifier().getPath());
    }

    private static FastNoiseLite noise(WorldGenLevel level, Config c) {
        return ColumnFeatureUtil.simplex(level.getSeed(), c.biome().identifier().hashCode(), 3);
    }

    private static boolean deep(FastNoiseLite noise, Config c, int x, int z) {
        float n = noise.at(x * (double) c.scale(), z * (double) c.scale());
        return (c.ridged() ? 1f - 12f * Math.abs(n) : n) > c.threshold();
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> ctx) {
        Config cfg = ctx.config();
        if (elsewhere(cfg)) return false;
        WorldGenLevel level = ctx.level();
        BlockPos origin = ctx.origin();
        int cx = origin.getX() & ~15, cz = origin.getZ() & ~15;
        ColumnFeatureUtil.BiomeGrid grid = new ColumnFeatureUtil.BiomeGrid(level, new BlockPos(cx, 0, cz), cfg.biome(), 4);
        if (!grid.any) return false;

        FastNoiseLite noise = noise(level, cfg);
        boolean town = SettlementVeto.ready(cx, cz);
        // pool mask for the chunk plus a one-block border (needed for edges)
        int S = 18;
        boolean[] pool = new boolean[S * S];
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        int[] top = new int[S * S];
        for (int dz = -1; dz <= 16; dz++) {
            for (int dx = -1; dx <= 16; dx++) {
                int x = cx + dx, z = cz + dz;
                int k = (dz + 1) * S + (dx + 1);
                int h = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                // the next chunk may have dug its pools already or not: what will lie there is told by the map
                boolean beyond = dx < 0 || dz < 0 || dx > 15 || dz > 15;
                // a tree, a plant or a rock of a chunk made before may stand over this one: the pool is dug beneath it all the same
                int map = ColumnFeatureUtil.mapSurface(x, z, h + 1) - 1;
                if (beyond || h > map) h = map;
                top[k] = h;
                if (!grid.inside(x, z)) continue;
                if (!deep(noise, cfg, x, z) || town && SettlementVeto.used(x, z, 2)) continue;
                if (beyond ? !flat(x, z, h) : !contained(level, probe, x, z, h, cfg.depth())) continue;
                pool[k] = true;
            }
        }

        RandomSource random = ctx.random();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        boolean placed = false;
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int k = (dz + 1) * S + (dx + 1);
                int x = cx + dx, z = cz + dz;
                int h = top[k];
                if (pool[k]) {
                    for (int d = 0; d < cfg.depth(); d++) {
                        p.set(x, h - d, z);
                        // the roots of a tree of a chunk made before stand in the water, as they would if the pool had come first
                        if (level.getBlockState(p).getBlock() instanceof LivingWoodBlock root) {
                            if (cfg.fluid().is(Blocks.WATER)) level.setBlock(p, root.withWater(level.getBlockState(p), true), 2);
                        } else level.setBlock(p, cfg.fluid(), 2);
                    }
                    p.set(x, h - cfg.depth(), z);
                    BlockState below = level.getBlockState(p);
                    if (!below.isAir() && below.getFluidState().isEmpty() && !(below.getBlock() instanceof LivingWoodBlock)) {
                        level.setBlock(p, cfg.bed().getState(level, random, p), 2);
                    }
                    // clear plants that were standing on the replaced block
                    for (int d = 2; d > 0; d--) {
                        BlockState above = level.getBlockState(p.set(x, h + d, z));
                        if (above.canBeReplaced() && (d == 1 ? !above.isAir() : above.getBlock() instanceof DoublePlantBlock)) level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                    }
                    if (cfg.surfacePlant().isPresent() && random.nextFloat() < cfg.surfacePlantChance()) {
                        p.set(x, h + 1, z);
                        if (level.getBlockState(p).isAir()) {
                            level.setBlock(p, cfg.surfacePlant().get().getState(level, random, p), 2);
                        }
                    }
                    placed = true;
                } else if (cfg.edge().isPresent() && grid.inside(x, z)) {
                    boolean nearPool = pool[k - 1] || pool[k + 1] || pool[k - S] || pool[k + S];
                    if (nearPool) {
                        p.set(x, h, z);
                        BlockState st = level.getBlockState(p);
                        // (a cushion of moss reaches to the water, whichever of the two came first)
                        if (!st.isAir() && st.getFluidState().isEmpty() && st.isSolidRender() && !st.is(Blocks.MOSS_BLOCK)) {
                            level.setBlock(p, cfg.edge().get().getState(level, random, p), 2);
                        }
                    }
                }
            }
        }
        return placed;
    }

    /**
     * True when water from {@code h - depth + 1} up to {@code h} stays put: the
     * column's own top block is solid ground (not leaves of an overhanging
     * canopy), the block under the water is solid, and every side neighbour
     * at those levels is solid or already water.
     */
    private static boolean contained(WorldGenLevel level, BlockPos.MutableBlockPos p, int x, int z, int h, int depth) {
        BlockState own = level.getBlockState(p.set(x, h, z));
        if (!solid(own) && !(own.getBlock() instanceof LivingWoodBlock)) return false;
        if (!holds(level.getBlockState(p.set(x, h - depth, z)), x, h - depth, z)) return false;
        for (int d = 0; d < depth; d++) {
            int y = h - d;
            if (!holds(level.getBlockState(p.set(x + 1, y, z)), x + 1, y, z)
                    || !holds(level.getBlockState(p.set(x - 1, y, z)), x - 1, y, z)
                    || !holds(level.getBlockState(p.set(x, y, z + 1)), x, y, z + 1)
                    || !holds(level.getBlockState(p.set(x, y, z - 1)), x, y, z - 1)) return false;
        }
        return true;
    }

    /** The same for a column of the next chunk, by the map: dry ground, and none of the four beside it lies lower. */
    static boolean flat(int x, int z, int h) {
        return ColumnFeatureUtil.mapGround(x, z, h + 1) == h + 1
                && ColumnFeatureUtil.mapSurface(x + 1, z, h + 1) > h && ColumnFeatureUtil.mapSurface(x - 1, z, h + 1) > h
                && ColumnFeatureUtil.mapSurface(x, z + 1, h + 1) > h && ColumnFeatureUtil.mapSurface(x, z - 1, h + 1) > h;
    }

    private static boolean solid(BlockState st) {
        return st.blocksMotion() && !st.is(BlockTags.LEAVES) && st.getFluidState().isEmpty();
    }

    private static boolean holds(BlockState st, int x, int y, int z) {
        // a root of a tree of a chunk made before took the place of the soil; a stilt over lower ground holds nothing
        if (st.getBlock() instanceof LivingWoodBlock) return ColumnFeatureUtil.mapSurface(x, z, y + 1) > y;
        return solid(st) || st.getFluidState().is(FluidTags.WATER);
    }
}
