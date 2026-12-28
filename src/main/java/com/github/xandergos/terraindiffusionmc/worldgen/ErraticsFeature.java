package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.pipeline.GlacialDeposits;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldGlacial;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.DecorBlocks;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.DecorBlocks.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.GroundDecorBlock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * Glacial erratics: boulders of rock the ice carried from up-ice, lying where the reconstructed
 * last-glacial ice was ({@link GlacialDeposits}).
 *
 * <p>Model. The surface boulders of a till are a mixture of every rock up-ice. Following the
 * dispersal-train model of Clark (1987, J. Geol. 95, 527-541), the share of a source's debris falls
 * off exponentially down-ice of it, {@code C(x) = C0 exp(-ln2 x / x_half)}, with half-distances of a
 * few km. So each boulder here is given a travel distance drawn from that exponential (x_half 4 km
 * for crystalline rock, shorter for rock that breaks up sooner: 3.2 km volcanic, 1.6 km sandstone and
 * limestone) and its rock is the geological province that far up the reconstructed ice flow. Where
 * that is the local province the boulder is ordinary local till (left to the ground decorations);
 * where it is another, it is an erratic and is placed here. Erratics are therefore concentrated in
 * trains a few km long down-ice of each change of bedrock, as in nature. Soft sediment yields no
 * boulders.
 *
 * <p>Boulder sizes follow a power law, N(>= D) = 400 (D / 1 m)^-2.5 per km^2 of former ice (a
 * bouldery till); boulders under 0.9 block are the decoration boulder block of the rock, larger ones
 * solid, slightly flattened blobs of it up to 12 m, set a third into the ground. Placed in the
 * local-modifications step, inside the chunk only; never in water, river channels, settlements or
 * structure chunks. Depends only on the world seed and the position.
 */
public class ErraticsFeature extends Feature<NoneFeatureConfiguration> {
    private static final int SALT = 0x3E7A;
    /** Boulders of at least 1 m per km^2, and the power-law exponent of their sizes. */
    private static final double N0 = 400.0, EXPONENT = 2.5;
    /** Half-distance (m) of dispersal for crystalline rock (Clark 1987: a few km). */
    private static final double HALF_M = 4000.0;
    private static final double MAX_D = 12.0;

    public ErraticsFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        if (!WorldGlacial.on() || !GlacialDeposits.enabled() || !SeaLevelShift.isOurs(ctx.chunkGenerator())) return false;
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        if (provider == null) return false;
        WorldGenLevel level = ctx.level();
        int cx = ctx.origin().getX() & ~15, cz = ctx.origin().getZ() & ~15;
        ChunkAccess chunk = level.getChunk(cx >> 4, cz >> 4);
        if (chunk.hasAnyStructureReferences()) {
            for (Structure s : chunk.getAllReferences().keySet()) {
                if (s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES && !chunk.getReferencesForStructure(s).isEmpty()) {
                    return false;
                }
            }
        }
        int size = TerrainDiffusionConfig.tileSize(), shift = Integer.numberOfTrailingZeros(size);
        int bx = (cx >> shift) << shift, bz = (cz >> shift) << shift;
        HeightmapData d = provider.fetchHeightmap(bz, bx, bz + size, bx + size);
        if (d == null || d.glacial == null) return false;

        long seed = level.getSeed();
        double bm = WorldPipelineModelConfig.nativeResolution() / (double) WorldScaleManager.getCurrentScale();
        double area = (16 * bm) * (16 * bm) / 1e6;
        double dMin = Math.max(1.0, 0.35 * bm);
        double mean = N0 * Math.pow(dMin, -EXPONENT) * area;
        int count = poisson(mean, Geology.u01(Geology.hash(seed, cx, 0, cz, SALT)));
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int placed = 0;
        for (int k = 0; k < count; k++) {
            long h = Geology.hash(seed, cx, k + 1, cz, SALT);
            double D = Math.min(MAX_D, dMin * Math.pow(1.0 - u(h, 0), -1.0 / EXPONENT));
            double rad = D / (2 * bm);
            int m = rad < 0.45 ? 0 : (int) Math.ceil(rad);
            if (16 - 2 * m <= 0) continue;
            int x = cx + m + (int) (u(h, 1) * (16 - 2 * m)), z = cz + m + (int) (u(h, 2) * (16 - 2 * m));
            float[] g = d.glacial.at(x - bx, z - bz);
            if (g == null || g[0] <= u(h, 3) || (g[1] == 0f && g[2] == 0f)) continue;
            // up-ice to the source (Clark 1987: exponential dispersal)
            double s = -HALF_M / Math.log(2) * Math.log(1.0 - u(h, 4));
            double mx = x * bm, mz = z * bm;
            Province src = RockCountry.around(mx - s * g[1], mz - s * g[2]);
            if (src == Province.SOFT_SEDIMENT || src == RockCountry.around(mx, mz)) continue;
            double half = switch (src) {
                case VOLCANIC -> 0.8 * HALF_M;
                case SANDSTONE, LIMESTONE -> 0.4 * HALF_M;
                default -> HALF_M;
            };
            if (u(h, 5) > Math.exp(-Math.log(2) * s * (1.0 / half - 1.0 / HALF_M))) continue;
            Rock rock = rock(src, u(h, 6));
            if (com.github.xandergos.terraindiffusionmc.village.SettlementVeto.used(x, z, m)) continue;
            if (RiverWater.inChannel(x, z)) continue;
            int y = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
            BlockState at = level.getBlockState(pos.set(x, y, z));
            if (!at.isAir() && !at.canBeReplaced()) continue;
            if (!at.getFluidState().isEmpty()) continue;
            BlockState below = level.getBlockState(pos.set(x, y - 1, z));
            if (!below.is(GroundDecorFeature.GROUND) && !below.is(BlockTags.BASE_STONE_OVERWORLD)) continue;
            if (m == 0) {
                if (!GroundDecorBlock.canStandOn(level, pos.set(x, y - 1, z))) continue;
                level.setBlock(pos.set(x, y, z), DecorBlocks.rock(rock, GroundDecorBlock.Kind.BOULDER).defaultBlockState(), 2);
                placed++;
            } else if (blob(level, pos, x, y, z, rad, u(h, 7), block(src, u(h, 6)))) {
                placed++;
            }
        }
        return placed > 0;
    }

    /** A slightly flattened ellipsoid of rock centred over (x, z), a third of it in the ground; false on a cliff. */
    private static boolean blob(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z, double rad,
                                double shape, Block block) {
        int m = (int) Math.ceil(rad);
        // not on a cliff or a steep bank: the ground under the boulder within ~1.5 radii of level
        int lo = y, hi = y;
        for (int dz = -m; dz <= m; dz++)
            for (int dx = -m; dx <= m; dx++) {
                int g = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x + dx, z + dz);
                lo = Math.min(lo, g);
                hi = Math.max(hi, g);
            }
        if (hi - lo > Math.max(1.5, 1.5 * rad)) return false;
        double rx = rad * (0.85 + 0.3 * shape), rz = rad * (1.15 - 0.3 * shape), ry = rad * 0.75;
        double cy = y - 0.5 + ry / 3.0;
        BlockState state = block.defaultBlockState();
        int my = (int) Math.ceil(ry) + 1;
        for (int dy = -my; dy <= my; dy++)
            for (int dz = -m; dz <= m; dz++)
                for (int dx = -m; dx <= m; dx++) {
                    double ex = dx / rx, ez = dz / rz, ey = (y + dy - cy) / ry;
                    if (ex * ex + ey * ey + ez * ez > 1.0) continue;
                    BlockState old = level.getBlockState(pos.set(x + dx, y + dy, z + dz));
                    if (!old.getFluidState().isEmpty() || old.is(BlockTags.LOGS) || old.is(BlockTags.LEAVES)) continue;
                    level.setBlock(pos, state, 2);
                }
        return true;
    }

    private static Rock rock(Province p, double u) {
        return switch (p) {
            case GRANITE -> u < 0.7 ? Rock.GRANITE : Rock.DIORITE;
            case VOLCANIC -> u < 0.6 ? Rock.BASALT : Rock.ANDESITE;
            case LIMESTONE -> u < 0.5 ? Rock.CALCITE : Rock.STONE;
            case SANDSTONE -> u < 0.7 ? Rock.SANDSTONE : Rock.RED_SANDSTONE;
            default -> u < 0.4 ? Rock.DIORITE : u < 0.7 ? Rock.DEEPSLATE : Rock.ANDESITE;
        };
    }

    private static Block block(Province p, double u) {
        return switch (p) {
            case GRANITE -> u < 0.7 ? Blocks.GRANITE : Blocks.DIORITE;
            case VOLCANIC -> u < 0.6 ? Blocks.SMOOTH_BASALT : Blocks.ANDESITE;
            case LIMESTONE -> u < 0.5 ? Blocks.CALCITE : Blocks.STONE;
            case SANDSTONE -> u < 0.7 ? Blocks.SANDSTONE : Blocks.RED_SANDSTONE;
            default -> u < 0.4 ? Blocks.DIORITE : u < 0.7 ? Blocks.DEEPSLATE : Blocks.ANDESITE;
        };
    }

    /** The k-th uniform [0, 1) of a hash. */
    private static double u(long h, int k) {
        return Geology.u01(Geology.mix(h + 0x9E3779B97F4A7C15L * (k + 1)));
    }

    /** Poisson-distributed count with this mean, from one uniform (inverse CDF), at most 12. */
    private static int poisson(double mean, double u) {
        double p = Math.exp(-mean), c = p;
        int k = 0;
        while (u > c && k < 12) {
            k++;
            p *= mean / k;
            c += p;
        }
        return k;
    }
}
