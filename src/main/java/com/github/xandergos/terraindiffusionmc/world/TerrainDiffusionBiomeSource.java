package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

import java.util.Arrays;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Biome source backed by the Terrain Diffusion elevation+climate heightmap.
 *
 * <p>26.2 confirmed signatures (via mcsrc.dev decompiled source):
 * <ul>
 *   <li>{@code protected abstract MapCodec<? extends BiomeSource> codec()}</li>
 *   <li>{@code protected abstract Stream<Holder<Biome>> collectPossibleBiomes()}
 *       — replaces Yarn {@code biomeStream()}.</li>
 *   <li>{@code public abstract Holder<Biome> getNoiseBiome(int, int, int, Climate.Sampler)}
 *       — replaces Yarn {@code getBiome(int, int, int, MultiNoiseSampler)}.</li>
 *   <li>{@code findBiomeHorizontal(...)} and {@code findClosestBiome3d(...)} are concrete; both are
 *       overridden below, because the inherited searches read thousands of biomes and every biome here
 *       costs a terrain tile.</li>
 * </ul>
 * The codec uses {@link RegistryOps#retrieveGetter} — {@code RegistryOps} moved
 * from {@code net.minecraft.core} to {@code net.minecraft.resources} in 26.x.
 */
public class TerrainDiffusionBiomeSource extends BiomeSource {
    public static final MapCodec<TerrainDiffusionBiomeSource> CODEC = RecordCodecBuilder.mapCodec((instance) ->
            instance.group(
                    RegistryOps.retrieveGetter(Registries.BIOME)
            ).apply(instance, instance.stable(TerrainDiffusionBiomeSource::new)));

    private final HolderGetter<Biome> biomeLookup;
    /** Indexed by {@link TDBiome#id()}; slot 0 is the fallback. */
    private Holder<Biome>[] byId = null;

    public TerrainDiffusionBiomeSource(HolderGetter<Biome> biomeLookup) {
        this.biomeLookup = biomeLookup;
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @SuppressWarnings("unchecked")
    private Holder<Biome>[] requireBiomes() {
        Holder<Biome>[] table = byId;
        if (table == null) {
            table = (Holder<Biome>[]) new Holder[TDBiome.count() + 1];
            for (TDBiome b : TDBiome.values()) {
                Holder<Biome> h = this.biomeLookup.getOrThrow(b.key);
                table[b.id()] = h;
            }
            table[0] = table[TDBiome.TEMPERATE_DECIDUOUS_FOREST.id()];
            byId = table;
        }
        return table;
    }

    /**
     * Returns the stream of all biomes this source can emit. Required by
     * {@link BiomeSource#collectPossibleBiomes()} (replaces the old Yarn
     * {@code biomeStream()}).
     */
    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        Holder<Biome>[] table = requireBiomes();
        return Arrays.stream(table, 1, table.length);
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler noise) {
        Holder<Biome>[] table = requireBiomes();

        // x, y, z are in quart coordinates (block / 4); sample the centre of the 4x4 cell.
        // a planet repeats every circumference: the margin past an edge has the biomes of the ground it copies
        int blockX = WorldPlanet.wrapBlockX((x << 2) + 2);
        int blockZ = (z << 2) + 2;

        int tileSize = TerrainDiffusionConfig.tileSize();
        int tileShift = Integer.numberOfTrailingZeros(tileSize);

        int tileX = blockX >> tileShift;
        int tileZ = blockZ >> tileShift;

        int blockStartX = tileX << tileShift;
        int blockStartZ = tileZ << tileShift;
        int blockEndX = blockStartX + tileSize;
        int blockEndZ = blockStartZ + tileSize;

        HeightmapData data = LocalTerrainProvider.getInstance().fetchHeightmap(blockStartZ, blockStartX, blockEndZ, blockEndX);
        if (data != null && data.biomeIds != null) {
            int localX = Math.max(0, Math.min(data.width  - 1, blockX - blockStartX));
            int localZ = Math.max(0, Math.min(data.height - 1, blockZ - blockStartZ));
            int id = data.biomeIds[localZ][localX];
            if (id > 0 && id < table.length && table[id] != null) return table[id];
        }

        return table[0];
    }

    /**
     * The only caller in 26.2 is {@code ChunkGeneratorStructureState.generateRingPositions}: when a level
     * loads, vanilla nudges each of the 128 strongholds to a random column of a preferred biome
     * ({@code #stronghold_biased_to}) within 112 blocks, reading 57 x 57 biomes around each of them, and no
     * chunk can generate until all 128 answers are in. Every biome here comes from a finished terrain
     * tile, so that search made about 458 tiles (some 2,700 model runs, minutes) before the first chunk
     * of every world, on every load.
     *
     * <p>Answering {@code null} is vanilla's own "no preferred biome in reach": the stronghold stays at
     * its ring position, as it does in vanilla whenever the search finds nothing. All 128 strongholds
     * still generate; none of them costs a tile until a player comes near. Nothing cheaper than a tile
     * could say which column is which biome: the search square is 228 blocks, and the only data that
     * needs no tile (the coarse model) has one value per 256 x scale blocks.
     */
    @Override
    public Pair<BlockPos, Holder<Biome>> findBiomeHorizontal(int x, int y, int z, int searchRadius,
                                                             Predicate<Holder<Biome>> allowed, RandomSource random,
                                                             Climate.Sampler sampler) {
        return null;
    }

    /**
     * Terrain tiles a single {@code /locate biome} may generate. Vanilla reads a biome every 32 blocks out
     * to 6,400 blocks: here up to 2,500 tiles, on the server thread, when the biome is rare or absent.
     */
    private static final int LOCATE_NEW_TILES = 16;

    /**
     * {@code /locate biome}: vanilla's search (nearest first, on the same grid), but over the terrain that
     * is already generated plus at most {@link #LOCATE_NEW_TILES} new tiles, the nearest ones. A biome that
     * lies further out in ground nobody has visited is reported as not found instead of freezing the
     * server for as long as that ground takes to generate.
     */
    @Override
    public Pair<BlockPos, Holder<Biome>> findClosestBiome3d(BlockPos origin, int searchRadius, int sampleResolutionHorizontal,
                                                            int sampleResolutionVertical, Predicate<Holder<Biome>> allowed,
                                                            Climate.Sampler sampler, LevelReader level) {
        Holder<Biome>[] table = requireBiomes();
        boolean any = false;
        for (int id = 1; id < table.length && !any; id++) any = table[id] != null && allowed.test(table[id]);
        if (!any) return null;

        int tileShift = Integer.numberOfTrailingZeros(TerrainDiffusionConfig.tileSize());
        java.util.Set<Long> fresh = new java.util.HashSet<>();
        int steps = Math.floorDiv(searchRadius, sampleResolutionHorizontal);
        for (BlockPos.MutableBlockPos p : BlockPos.spiralAround(BlockPos.ZERO, steps, Direction.EAST, Direction.SOUTH)) {
            int blockX = origin.getX() + p.getX() * sampleResolutionHorizontal;
            int blockZ = origin.getZ() + p.getZ() * sampleResolutionHorizontal;
            int quartX = QuartPos.fromBlock(blockX), quartZ = QuartPos.fromBlock(blockZ);
            // the column getNoiseBiome reads, and its tile
            int sampleX = (quartX << 2) + 2, sampleZ = (quartZ << 2) + 2;
            long tile = ((long) (sampleX >> tileShift) << 32) ^ ((sampleZ >> tileShift) & 0xffffffffL);
            if (!fresh.contains(tile) && LocalTerrainProvider.peekTile(sampleX, sampleZ) == null) {
                if (fresh.size() >= LOCATE_NEW_TILES) continue;   // not generated, and enough new ground made
                fresh.add(tile);
            }
            Holder<Biome> biome = getNoiseBiome(quartX, QuartPos.fromBlock(origin.getY()), quartZ, sampler);
            if (allowed.test(biome)) return Pair.of(new BlockPos(blockX, origin.getY(), blockZ), biome);
        }
        return null;
    }
}
