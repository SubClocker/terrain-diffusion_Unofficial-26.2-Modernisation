package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.CoastStep;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldCoast;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;

/**
 * Plants and drift of the shore zones of coast version 1 ({@link CoastStep}), run once per chunk after the
 * chunk's own features (the biome features are kept off the beach and the dunes by {@link CoastVeto}).
 *
 * <p>From the sea inland, as on a real temperate sandy coast: a bare wet beach; a broken drift line of
 * dried seaweed strands, shells, driftwood and a little shell grit at the top of the swash; a few lone
 * pioneer clumps on the dry upper beach; the foredune with clustered marram tussocks (tall and short dry
 * grass with a little green grass) and bare sand between; the grey dune with grass, moss and lichen
 * patches, bushes and a few flowers; then scrub of leaf shrubs. Tropical shores have palms and green mats
 * (beach morning-glory), cold ones sparse lyme grass on vegetated shingle, arid ones bare sand with a few
 * dead bushes.
 *
 * <p>Every object is decided by a hash of its world position (clusters and shrubs by fixed cells of the
 * global grid), whichever chunk asks, and each chunk writes only its own columns (palms excepted, which
 * grow from their anchor chunk as any tree does), so the result does not depend on the order of chunks.
 * Everything reads the zone grid, never the biome.
 */
public final class CoastDecorator {
    private CoastDecorator() {
    }

    /** Set while the decorator places a feature of its own (palms), which the veto must let through. */
    static final ThreadLocal<Boolean> OWN = ThreadLocal.withInitial(() -> false);

    private static final ResourceKey<ConfiguredFeature<?, ?>> PALM = ResourceKey.create(Registries.CONFIGURED_FEATURE,
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "tree/beach_palm"));

    /** Decorates the shore columns of the chunk whose first block is (x0, z0). */
    public static void decorate(WorldGenLevel level, ChunkGenerator generator, int x0, int z0) {
        if (!WorldCoast.beaches()) return;
        LocalTerrainProvider.HeightmapData d = CoastShore.tile(x0, z0);
        if (d == null || d.shore == null) return;
        int t = TerrainDiffusionConfig.tileSize();
        int lx0 = Math.floorMod(x0, t), lz0 = Math.floorMod(z0, t);
        boolean any = false;
        for (int z = 0; z < 16 && !any; z++)
            for (int x = 0; x < 16; x++) {
                int zn = CoastStep.zone(d.shore[(lz0 + z) * d.width + lx0 + x]);
                if (zn >= CoastStep.FORESHORE) { any = true; break; }
            }
        if (!any) return;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int word = d.shore[(lz0 + z) * d.width + lx0 + x] & 0xffff;
                int zone = CoastStep.zone(word);
                if (zone < CoastStep.FORESHORE) continue;
                int wx = x0 + x, wz = z0 + z;
                int top = HeightConverter.convertToMinecraftHeight(d.heightmap[lz0 + z][lx0 + x]) - 1;
                if (ReefGround.isReef(zone)) {
                    ReefGround.plant(level, pos, word, wx, wz, top);
                    continue;
                }
                BlockState ground = level.getBlockState(pos.set(wx, top, wz));
                if (!level.getBlockState(pos.set(wx, top + 1, wz)).isAir()) continue;   // water, snow, a plant or a trunk
                column(level, generator, pos, word, zone, wx, top, wz, ground);
            }
        }
    }

    private static void column(WorldGenLevel level, ChunkGenerator generator, BlockPos.MutableBlockPos pos, int word,
                               int zone, int x, int top, int z, BlockState ground) {
        int clim = CoastStep.climate(word);
        float h = CoastShore.hash01(x, z, 101);
        boolean sand = ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND);
        switch (zone) {
            case CoastStep.FORESHORE:
            case CoastStep.SHINGLE_FACE:
                return;   // washed by the waves
            case CoastStep.WRACK: {
                if (!CoastShore.wrackPatch(x, z)) return;
                Block shell = decor("SEASHELL"), drift = decor("DRIFTWOOD");
                if (h < 0.07f && shell != null) put(level, pos, x, top + 1, z, shell.defaultBlockState());
                else if (h < 0.10f && drift != null) put(level, pos, x, top + 1, z, drift.defaultBlockState());
                else if (h < 0.30f) {
                    BlockState l = Blocks.LEAF_LITTER.defaultBlockState()
                            .setValue(LeafLitterBlock.FACING, Direction.Plane.HORIZONTAL.getRandomDirection(rnd(x, z)))
                            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.SEGMENT_AMOUNT,
                                    1 + (int) (CoastShore.hash01(x, z, 102) * 4f));
                    put(level, pos, x, top + 1, z, l);
                }
                return;
            }
            case CoastStep.BACKSHORE: {
                if (clim == CoastStep.CL_TROPICAL) {
                    if (palm(level, generator, x, z, top, 14, 0.30f)) return;
                    if (CoastShore.patch(x, z) > 0.45f && h < 0.7f) put(level, pos, x, top + 1, z, Blocks.MOSS_CARPET.defaultBlockState());
                    return;
                }
                if (clim == CoastStep.CL_ARID) {
                    if (h < 0.006f) put(level, pos, x, top + 1, z, Blocks.DEAD_BUSH.defaultBlockState());
                    return;
                }
                if (clim != CoastStep.CL_COLD && clump(level, pos, x, z, top, 9, 0.30f, Blocks.AZALEA_LEAVES)) return;
                // pioneers of the upper beach (sea rocket, saltwort, sand couch): sparse and only on its upper half
                if (CoastStep.distBlocks(word) > 0 && h < 0.012f) put(level, pos, x, top + 1, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
                return;
            }
            case CoastStep.DUNE_TOE:
            case CoastStep.DUNE_SEA:
            case CoastStep.DUNE_CREST:
            case CoastStep.DUNE_LEE: {
                if (clim == CoastStep.CL_TROPICAL) {
                    if (palm(level, generator, x, z, top, 11, 0.35f)) return;
                    if (CoastShore.patch(x, z) > 0.15f && h < 0.75f) { put(level, pos, x, top + 1, z, Blocks.MOSS_CARPET.defaultBlockState()); return; }
                    if (h > 0.93f && sand) put(level, pos, x, top + 1, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
                    return;
                }
                float cover = zone == CoastStep.DUNE_TOE ? 0.25f : zone == CoastStep.DUNE_SEA ? 0.5f : zone == CoastStep.DUNE_CREST ? 0.65f : 0.55f;
                if (clim == CoastStep.CL_ARID) cover *= 0.12f;
                else if (clim == CoastStep.CL_COLD) cover *= 0.6f;
                tussock(level, pos, x, z, top, zone, cover, clim, sand);
                return;
            }
            case CoastStep.ISLET: {
                // sand all through: what grows there by its climate are palms and screw pines, with low shrubs and mats of creepers between; the beach is bare
                float ashore = CoastStep.distBlocks(word) * 30f / com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.getCurrentScale();
                if (ashore < 14f) {
                    Block shell = decor("SEASHELL"), drift = decor("DRIFTWOOD");
                    if (h < 0.02f && shell != null) put(level, pos, x, top + 1, z, shell.defaultBlockState());
                    else if (h < 0.03f && drift != null) put(level, pos, x, top + 1, z, drift.defaultBlockState());
                    return;
                }
                if (clim != CoastStep.CL_TROPICAL) {
                    if (h < 0.05f) put(level, pos, x, top + 1, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
                    return;
                }
                if (!com.github.xandergos.terraindiffusionmc.world.WorldFlora.enabled() && palm(level, generator, x, z, top, 7, 0.6f)) return;
                if (clump(level, pos, x, z, top, 6, ashore < 40f ? 0.15f : 0.35f, Blocks.JUNGLE_LEAVES)) return;
                if (CoastShore.patch(x, z) > 0.2f && h < 0.7f) put(level, pos, x, top + 1, z, Blocks.MOSS_CARPET.defaultBlockState());
                return;
            }
            case CoastStep.GREY_DUNE:
            case CoastStep.SHRUB: {
                if (clim == CoastStep.CL_TROPICAL && palm(level, generator, x, z, top, 13, 0.25f)) return;
                if (zone == CoastStep.SHRUB && clim != CoastStep.CL_ARID
                        && clump(level, pos, x, z, top, 5, 0.45f, clim == CoastStep.CL_TROPICAL ? Blocks.JUNGLE_LEAVES : Blocks.OAK_LEAVES)) return;
                if (zone == CoastStep.GREY_DUNE && clim != CoastStep.CL_ARID && clump(level, pos, x, z, top, 9, 0.18f, Blocks.AZALEA_LEAVES)) return;
                ground(level, pos, x, z, top, ground, clim, zone == CoastStep.SHRUB ? 1.3f : 1f);
                return;
            }
            case CoastStep.SHINGLE_RIDGE:
            case CoastStep.SHINGLE_BACK: {
                // vegetated shingle: sea kale (bush), lyme grass and sea couch on the soil patches
                if (!ground.is(Blocks.COARSE_DIRT)) return;
                if (h < 0.10f) put(level, pos, x, top + 1, z, Blocks.BUSH.defaultBlockState());
                else if (h < 0.30f) tall(level, pos, x, top, z, Blocks.TALL_GRASS.defaultBlockState());
                else if (h < 0.60f) put(level, pos, x, top + 1, z, Blocks.SHORT_GRASS.defaultBlockState());
                return;
            }
            default:
        }
    }

    /** Marram tussocks: clusters on a 4-block global grid, dense at their core, bare sand between. */
    private static void tussock(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, int zone,
                                float cover, int clim, boolean sand) {
        int cs = 4;
        int gx = Math.floorDiv(x, cs), gz = Math.floorDiv(z, cs);
        float best = 99f;
        int bestHash = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = gx + dx, cz = gz + dz;
                if (CoastShore.hash01(cx, cz, 201) >= cover) continue;
                double px = ExactPlaces.of(cx * cs, CoastShore.hash01(cx, cz, 202) * cs), pz = ExactPlaces.of(cz * cs, CoastShore.hash01(cx, cz, 203) * cs);
                float rad = 1.0f + 1.4f * CoastShore.hash01(cx, cz, 204);
                float dd = (float) Math.hypot((float) (ExactPlaces.of(x, 0.5f) - px), (float) (ExactPlaces.of(z, 0.5f) - pz)) / rad;
                if (dd < best) { best = dd; bestHash = cx * 31 + cz; }
            }
        }
        float h = CoastShore.hash01(x, z, 205);
        if (best > 1f) {
            // bare sand between the tussocks, with a rare stray blade
            if (h < 0.025f && sand) put(level, pos, x, top + 1, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
            return;
        }
        // about one tussock in five on the crest and lee is greener: a core of grass rooted in a little soil
        boolean green = clim != CoastStep.CL_ARID && zone >= CoastStep.DUNE_SEA
                && CoastShore.hash01(bestHash, 0, 206) < (clim == CoastStep.CL_COLD ? 0.35f : 0.2f);
        if (green && best < 0.55f) {
            put(level, pos, x, top, z, Blocks.COARSE_DIRT.defaultBlockState());
            if (h < 0.55f) tall(level, pos, x, top, z, Blocks.TALL_GRASS.defaultBlockState());
            else put(level, pos, x, top + 1, z, Blocks.SHORT_GRASS.defaultBlockState());
            return;
        }
        if (!sand) return;
        if (best < 0.45f || h < 0.45f) put(level, pos, x, top + 1, z, Blocks.TALL_DRY_GRASS.defaultBlockState());
        else if (h < 0.85f) put(level, pos, x, top + 1, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
    }

    /** Grey dune and scrub ground cover by the block the surface rule laid. */
    private static void ground(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, BlockState ground,
                               int clim, float more) {
        float h = CoastShore.hash01(x, z, 301);
        if (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.COARSE_DIRT)) {
            boolean coarse = ground.is(Blocks.COARSE_DIRT);
            if (h < 0.035f * more) put(level, pos, x, top + 1, z, Blocks.BUSH.defaultBlockState());
            else if (h < 0.045f * more && clim == CoastStep.CL_COLD) put(level, pos, x, top + 1, z, Blocks.SWEET_BERRY_BUSH.defaultBlockState());
            else if (h < 0.10f * more) tall(level, pos, x, top, z, Blocks.TALL_GRASS.defaultBlockState());
            else if (h < 0.115f && clim == CoastStep.CL_TEMPERATE && !coarse) put(level, pos, x, top + 1, z, Blocks.WILDFLOWERS.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FLOWER_AMOUNT, 1 + (int) (CoastShore.hash01(x, z, 302) * 4f)));
            else if (h < (coarse ? 0.35f : 0.5f)) put(level, pos, x, top + 1, z, Blocks.SHORT_GRASS.defaultBlockState());
        } else if (ground.is(Blocks.SAND)) {
            if (clim == CoastStep.CL_ARID) {
                if (h < 0.02f) put(level, pos, x, top + 1, z, Blocks.DEAD_BUSH.defaultBlockState());
                else if (h < 0.06f) put(level, pos, x, top + 1, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
            } else if (CoastShore.patch(x + 517, z - 211) > 0.35f && h < 0.6f) {
                put(level, pos, x, top + 1, z, Blocks.MOSS_CARPET.defaultBlockState());   // grey-dune moss and lichen
            } else if (h < 0.16f) put(level, pos, x, top + 1, z, Blocks.SHORT_DRY_GRASS.defaultBlockState());
            else if (h < 0.20f) put(level, pos, x, top + 1, z, Blocks.TALL_DRY_GRASS.defaultBlockState());
        }
    }

    /**
     * A low leaf shrub (1-3 blocks across, 1-2 high) on a global grid of {@code cell}-block cells, present in a
     * share {@code p} of them; true when this column holds part of one.
     */
    private static boolean clump(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, int cell, float p, Block leaves) {
        int gx = Math.floorDiv(x, cell), gz = Math.floorDiv(z, cell);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = gx + dx, cz = gz + dz;
                int salt = cell * 7 + 400;
                if (CoastShore.hash01(cx, cz, salt) >= p) continue;
                int ax = cx * cell + (int) (CoastShore.hash01(cx, cz, salt + 1) * cell);
                int az = cz * cell + (int) (CoastShore.hash01(cx, cz, salt + 2) * cell);
                int ddx = x - ax, ddz = z - az;
                if (Math.abs(ddx) > 1 || Math.abs(ddz) > 1) continue;
                float big = CoastShore.hash01(cx, cz, salt + 3);
                boolean centre = ddx == 0 && ddz == 0;
                boolean in = centre || (Math.abs(ddx) + Math.abs(ddz) == 1 && CoastShore.hash01(x, z, salt + 4) < 0.25f + 0.6f * big)
                        || (big > 0.7f && CoastShore.hash01(x, z, salt + 5) < 0.35f);
                if (!in) continue;
                BlockState leaf = leaves.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
                put(level, pos, x, top + 1, z, leaf);
                if (centre && big > 0.4f) put(level, pos, x, top + 2, z, leaf);
                return true;
            }
        }
        return false;
    }

    /** A palm on a global grid of {@code cell}-block cells, grown from its anchor column only. */
    private static boolean palm(WorldGenLevel level, ChunkGenerator generator, int x, int z, int top, int cell, float p) {
        int cx = Math.floorDiv(x, cell), cz = Math.floorDiv(z, cell);
        int salt = 500 + cell;
        if (CoastShore.hash01(cx, cz, salt) >= p) return false;
        int ax = cx * cell + (int) (CoastShore.hash01(cx, cz, salt + 1) * cell);
        int az = cz * cell + (int) (CoastShore.hash01(cx, cz, salt + 2) * cell);
        if (x != ax || z != az) return false;
        var reg = level.registryAccess().lookup(Registries.CONFIGURED_FEATURE);
        if (reg.isEmpty()) return false;
        var holder = reg.get().get(PALM);
        if (holder.isEmpty()) return false;
        OWN.set(true);
        try {
            return holder.get().value().place(level, generator, rnd(x, z), new BlockPos(x, top + 1, z));
        } finally {
            OWN.set(false);
        }
    }

    private static void tall(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int top, int z, BlockState s) {
        pos.set(x, top + 1, z);
        if (!level.getBlockState(pos.above()).isAir() || !s.canSurvive(level, pos)) return;
        DoublePlantBlock.placeAt(level, s, pos.immutable(), 2);
    }

    private static void put(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z, BlockState s) {
        pos.set(x, y, z);
        BlockState here = level.getBlockState(pos);
        boolean plant = s.getBlock() instanceof net.minecraft.world.level.block.VegetationBlock || s.getBlock() instanceof LeavesBlock
                || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.LEAF_LITTER) || s.getBlock() instanceof com.github.xandergos.terraindiffusionmc.worldgen.decor.GroundDecorBlock;
        if (here.isAir()) {
            // plants only where they can stay (no plant pops off at the first block update); leaves stand alone
            if (s.getBlock() instanceof LeavesBlock || s.canSurvive(level, pos)) level.setBlock(pos, s, 2);
        } else if (!plant && level.getBlockState(pos.above()).isAir()) {
            level.setBlock(pos, s, 2);   // the ground itself: a soil patch under a green tussock
        }
    }

    private static RandomSource rnd(int x, int z) {
        return RandomSource.create((long) x * 341873128712L + (long) z * 132897987541L);
    }

    /** A ground decoration block of the mod, or null where it is not registered (tools). */
    private static Block decor(String which) {
        return which.equals("SEASHELL") ? com.github.xandergos.terraindiffusionmc.worldgen.decor.DecorBlocks.SEASHELL
                : com.github.xandergos.terraindiffusionmc.worldgen.decor.DecorBlocks.DRIFTWOOD;
    }
}
