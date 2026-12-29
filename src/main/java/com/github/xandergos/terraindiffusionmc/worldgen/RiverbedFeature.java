package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.BedStones;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.pipeline.Riverbed;
import com.github.xandergos.terraindiffusionmc.pipeline.Talus;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldRelief;
import com.github.xandergos.terraindiffusionmc.world.WorldTerrain;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.DecorBlocks;
import com.github.xandergos.terraindiffusionmc.worldgen.soil.SoilInputs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * The beds and banks of rivers as running water leaves them (terrain version 4), in every biome
 * of a Terrain Diffusion world.
 *
 * <p>A river sorts what it carries by how fast it runs: the deep, fast thread of the channel is
 * scoured to cobbles and bare rock, the middle depths are gravel and coarse, worn ground, and the
 * shallow, slow margins and inner bends (the point bars the carver shapes) gather sand, mud and
 * clay. Bars standing out of the water are gravel where the river runs fast and sand where it is
 * slow. The ground a block or two above the water is damp: mud, coarse dirt, moss and mossy
 * stones rather than grass right to the edge. The water depth and current of every column come
 * with the terrain tile (see {@code RiverCarver}), so the materials follow the river's own
 * shape, not noise; noise only breaks each material into patches.
 *
 * <p>On top of that: where the bed's grain is coarse enough for stones of a block and more, they lie
 * in clusters, each its own size and half sunk, with a tail of gravel in their lee ({@link
 * BedStones}); driftwood lies half buried on bars and banks; seagrass, lily pads and (in warm
 * water) sea pickles grow in the slow shallows, while the fast centre stays bare; sugar cane, ferns
 * and moss carpet grow on the damp banks; waterlogged slabs soften the step from the shallows to
 * the bank.
 *
 * <p>The surrounding country shows: hot, dry rivers run between sand and coarse dirt and carry no
 * moss; rivers of wet, warm country are muddy, mossy and full of plants; cold rivers are gravel
 * and cobbles with little growing in them.
 *
 * <p>Where the terrain tile carries the bed of the channel (relief version 7, see {@link
 * Riverbed}) its material follows the grain size the river's own flow sorts there, by the
 * Shields criterion: boulders and cobbles in steep mountain streams, gravel down the middle
 * course, sand in the gentle lower course and silt and mud by the sea; riffles coarser than
 * pools, point bars sand or fine gravel. Small steep streams step down over rows of stones
 * (step-pools). The climate still tints each material (moss in wet country, red sand in the
 * desert).
 *
 * <p>The work goes in three passes over the chunk: the ground, then rocks and driftwood, then
 * plants, so nothing placed later breaks what was placed before. Whether a rock or a log lies at
 * a spot, and how it lies, depends only on the terrain tile and the position, so one that
 * straddles two chunks is placed alike from both.
 */
public class RiverbedFeature extends Feature<NoneFeatureConfiguration> {
    /** How far (blocks) from the water its banks are damp. */
    private static final int SHORE = 3;
    /** How far (blocks) outside the chunk a rock or log may start and still reach into it. */
    private static final int MARGIN = BedStones.REACH;
    /**
     * How far (blocks) outside the chunk the land is read: the stones are laid for one column round the chunk too and ask
     * {@link BedStones#REACH} beyond that, and a stone on a bank looks for its water within {@link #SHORE} of itself.
     */
    private static final int RING = BedStones.REACH + 1 + SHORE;
    private static final FastNoiseLite PATCH = noise(0x8EDB, 1f / 7f), ZONE = noise(0x20E5, 1f / 23f);
    /** The damp strip of a metre world, blocks: as many metres as {@link #SHORE} blocks at scale 8. */
    private static final int SHORE_METRES = 11;
    /** Where the ground of a metre world's banks is damp: patches of 2 to 6 m. */
    private static final FastNoiseLite DAMP = noise(0x3D61, 1f / 9f);
    /** Which ground lies in them: up to four kinds take turns along one wave, so it has to be longer than {@link #PATCH}'s. */
    private static final FastNoiseLite DAMP_KIND = noise(0x51C7, 1f / 15f);

    /** The character of the country a river runs through. */
    private enum Climate { ARID, COLD, TEMPERATE, WET }

    public RiverbedFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    /** The chunk and the ring of columns round it, from the terrain tiles. */
    private static final class Window {
        final int ring = WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE ? Math.max(RING, SHORE_METRES) : RING, n = 16 + 2 * ring, x0, z0;
        /** Top water block, {@link Integer#MIN_VALUE} where there is no river or lake water. */
        final int[] wTop = new int[n * n];
        /** Current: angle in the high byte, strength in the low; 0 in a lake. */
        final int[] flow = new int[n * n];
        /** A bar standing out of the water (terrain version 4). */
        final boolean[] bar = new boolean[n * n];
        /** Top solid block of the terrain as generated. */
        final int[] ground = new int[n * n];
        /** The bed of the channel ({@link Riverbed} code; 0 unknown). */
        final byte[] bed = new byte[n * n];
        /** Rockfall under a cliff ({@link Talus}), or null where the chunk has none. */
        short[] talus;

        Window(int cx, int cz) {
            x0 = cx - ring;
            z0 = cz - ring;
        }

        int k(int x, int z) {
            return (z - z0) * n + (x - x0);
        }

        boolean inside(int x, int z) {
            return x >= x0 && z >= z0 && x < x0 + n && z < z0 + n;
        }

        boolean water(int x, int z) {
            return inside(x, z) && wTop[k(x, z)] != Integer.MIN_VALUE;
        }
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        if (!WorldTerrain.riverHierarchy() || !SeaLevelShift.isOurs(ctx.chunkGenerator())) return false;
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        if (provider == null) return false;
        WorldGenLevel level = ctx.level();
        int cx = ctx.origin().getX() & ~15, cz = ctx.origin().getZ() & ~15;

        Window win = new Window(cx, cz);
        boolean any = false;
        Tiles tiles = new Tiles(provider);
        for (int z = win.z0; z < win.z0 + win.n; z++) {
            for (int x = win.x0; x < win.x0 + win.n; x++) {
                int k = win.k(x, z);
                win.wTop[k] = Integer.MIN_VALUE;
                HeightmapData d = tiles.get(x, z);
                if (d == null) continue;
                int lx = x - tiles.x0, lz = z - tiles.z0;
                win.ground[k] = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]) - 1;
                if (d.talus != null && d.talus[lz][lx] != 0) {
                    if (win.talus == null) win.talus = new short[win.n * win.n];
                    win.talus[k] = d.talus[lz][lx];
                }
                if (d.water == null) continue;
                short w = d.water[lz][lx];
                int f = d.flow != null ? d.flow[lz][lx] & 0xffff : 0;
                if (d.bed != null) win.bed[k] = d.bed[lz][lx];
                if (w != HeightmapData.NO_WATER) {
                    win.wTop[k] = HeightConverter.convertToMinecraftHeight(w) - 1;
                    win.flow[k] = f;
                    any = true;
                } else if (f == 1) {   // RiverCarver.BAR
                    win.bar[k] = true;
                    any = true;
                }
            }
        }
        if (!any) return false;

        long seed = level.getSeed();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] tops = new int[256];
        Climate[] climate = new Climate[256];
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = cx + dx, z = cz + dz;
                tops[dz * 16 + dx] = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
                climate[dz * 16 + dx] = climate(level, pos, x, win.ground[win.k(x, z)], z);
            }
        }
        Chunk ch = new Chunk(level, cx, cz, tops, seed);
        StoneKind[] rock = new StoneKind[4];   // the rock that stands in rapids, by quarter of the chunk

        // 1. the ground: bed, bars and damp banks
        boolean placed = false;
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = cx + dx, z = cz + dz, k = win.k(x, z);
                int top = tops[dz * 16 + dx];
                Climate cl = climate[dz * 16 + dx];
                if (win.wTop[k] != Integer.MIN_VALUE) {
                    placed |= bedGround(level, pos, x, z, top, win.wTop[k], win.flow[k], win.bed[k], cl);
                } else if (win.bar[k] && Riverbed.known(win.bed[k]) && Riverbed.unit(win.bed[k]) == Riverbed.ROCK) {
                    int q = (dz >> 3) * 2 + (dx >> 3);
                    if (rock[q] == null) rock[q] = localRock((x & ~7) + 4, win.ground[win.k(cx + 8, cz + 8)] - 6, (z & ~7) + 4);
                    placed |= bareRock(level, pos, x, z, top, rock[q].full);
                } else if (win.bar[k]) {
                    placed |= barGround(level, pos, x, z, top, nearestFlow(win, x, z), win.bed[k], cl);
                } else {
                    if (WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE) {
                        placed |= shoreMetres(level, pos, x, z, top, win, cl);
                        continue;
                    }
                    int[] near = nearestWater(win, x, z);
                    if (near != null) placed |= shoreGround(level, pos, x, z, top, near[0], near[2], cl, seed);
                }
            }
        }

        // 2. rocks and driftwood, from wherever they start, in the chunk only
        placed |= stones(ch, win, tiles, climate, pos);
        for (int z = cz - MARGIN; z < cz + 16 + MARGIN; z++) {
            for (int x = cx - MARGIN; x < cx + 16 + MARGIN; x++) {
                placed |= clutter(ch, win, x, z, pos);
            }
        }

        // 3. plants and soft steps, where the water and the air are still free
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = cx + dx, z = cz + dz, k = win.k(x, z);
                int top = tops[dz * 16 + dx];
                Climate cl = climate[dz * 16 + dx];
                if (win.wTop[k] != Integer.MIN_VALUE) {
                    bedPlants(level, pos, x, z, top, win.wTop[k], win.flow[k], cl, seed, win);
                } else if (!win.bar[k] && !com.github.xandergos.terraindiffusionmc.world.WorldFlora.enabled()) {
                    // in worlds with plants by species the bank plants come from the flora feature
                    int[] near = nearestWater(win, x, z);
                    if (near != null) shorePlants(level, pos, x, z, top, near[0], near[2], cl, seed);
                }
            }
        }
        return placed;
    }

    /** The chunk being decorated: its columns' tops and where writes may go. */
    private record Chunk(WorldGenLevel level, int cx, int cz, int[] tops, long seed) {
        boolean contains(int x, int z) {
            return x >= cx && z >= cz && x < cx + 16 && z < cz + 16;
        }

        int top(int x, int z) {
            return tops[(z - cz) * 16 + x - cx];
        }
    }

    // ------------------------------------------------------------------
    // Pass 1: the ground
    // ------------------------------------------------------------------

    /** Whether water this deep and fast scours its bed to cobbles and rock. */
    private static boolean fast(int depth, float speed) {
        return speed >= 0.75f || (depth >= 3 && speed >= 0.45f);
    }

    /** A column under river or lake water: its bed by grain size where known, else by depth and current. */
    private boolean bedGround(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, int wl, int f, int code,
                              Climate cl) {
        int depth = wl - top;   // blocks of water over the bed
        if (depth < 1) return false;
        float speed = (f & 0xff) / 255f;   // 0 in a lake
        float p = PATCH.at(x, z), zone = ZONE.at(x, z);
        boolean fast = fast(depth, speed);
        boolean mid = !fast && (depth >= 2 || speed >= 0.5f);
        BlockState bedState = Riverbed.known(code) ? grain(Riverbed.psi(code), cl, p, zone)
                : fast ? scour(cl, p, zone) : mid ? middle(cl, p, zone, depth) : fine(cl, p, zone);
        if (!soft(level.getBlockState(pos.set(x, top, z)))) return false;
        level.setBlock(pos, bedState, 2);
        if (soft(level.getBlockState(pos.set(x, top - 1, z)))) level.setBlock(pos, under(bedState), 2);
        return true;
    }

    /** A bar standing out of the water: gravel by fast water, sand or silt by slow. */
    private boolean barGround(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, int f, int code, Climate cl) {
        if (!soft(level.getBlockState(pos.set(x, top, z)))) return false;
        float speed = (f & 0xff) / 255f, p = PATCH.at(x, z), zone = ZONE.at(x, z);
        // (relief version 7) a bar of the river's finer load: gravel where that is gravel, else sand
        BlockState s = Riverbed.known(code) ? (Riverbed.psi(code) >= 2 ? (p > 0.6f ? Blocks.SAND.defaultBlockState() : Blocks.GRAVEL.defaultBlockState())
                : Riverbed.psi(code) >= -4 ? sand(cl, zone) : grain(Riverbed.psi(code), cl, p, zone))
                : speed >= 0.5f || cl == Climate.COLD ? (p > 0.45f ? Blocks.SAND.defaultBlockState() : Blocks.GRAVEL.defaultBlockState())
                : fine(cl, p, zone);
        level.setBlock(pos, s, 2);
        if (soft(level.getBlockState(pos.set(x, top - 1, z)))) level.setBlock(pos, under(s), 2);
        return true;
    }

    /** Rock standing in a rapid: bare, down to below the water. */
    private static boolean bareRock(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, BlockState rock) {
        boolean any = false;
        for (int d = 0; d < 5 && soft(level.getBlockState(pos.set(x, top - d, z))); d++) any |= level.setBlock(pos, rock, 2);
        return any;
    }

    /** Ground beside the water: damp, mossy where the country is wet. */
    private boolean shoreGround(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, int wl, int dist,
                                Climate cl, long seed) {
        int above = top - wl;   // blocks above the water's surface
        if (above < 0 || above > 2) return false;
        if (!shoreSoil(level.getBlockState(pos.set(x, top, z)))) return false;
        float chance = (dist == 1 ? 0.9f : dist == 2 ? 0.6f : 0.3f) * (above == 2 ? 0.6f : 1f);
        if (hash(seed, x, z, 6) >= chance) return false;
        level.setBlock(pos, dampGround(cl, PATCH.at(x, z), ZONE.at(x, z)), 2);
        return true;
    }

    /**
     * The damp ground of a metre world. There a block is small against a patch of mud: rolled for each block by itself, as above, the bank
     * becomes a chequerboard. The strip is as wide in metres and as much of it is damp, but in patches.
     */
    private boolean shoreMetres(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, Window win, Climate cl) {
        int best = Integer.MAX_VALUE, wl = 0;
        for (int oz = -SHORE_METRES; oz <= SHORE_METRES; oz++) {
            for (int ox = -SHORE_METRES; ox <= SHORE_METRES; ox++) {
                int d = ox * ox + oz * oz;
                if (d >= best || d > SHORE_METRES * SHORE_METRES || !win.water(x + ox, z + oz)) continue;
                best = d;
                wl = win.wTop[win.k(x + ox, z + oz)];
            }
        }
        int above = top - wl;
        if (best == Integer.MAX_VALUE || above < 0 || above > 2 || !damp(x, z, (float) Math.sqrt(best), above)) return false;
        if (!shoreSoil(level.getBlockState(pos.set(x, top, z)))) return false;
        level.setBlock(pos, dampKind(cl, x, z), 2);
        return true;
    }

    private static BlockState dampKind(Climate cl, int x, int z) {
        return dampGround(cl, DAMP_KIND.at(x, z), ZONE.at(x, z));
    }

    /** Whether a metre world's bank is damp {@code dist} metres from the water and {@code above} metres over it. */
    static boolean damp(int x, int z, float dist, int above) {
        float chance = Math.max(0f, 1f - dist * (0.8f / SHORE_METRES)) * (above == 2 ? 0.6f : 1f);
        // (the noise's values are not spread evenly; this makes them so, near enough that the share is the chance)
        float v = DAMP.at(x, z);
        return 0.5f + 0.5f * (float) Math.tanh(DAMP_SPREAD * v) < chance;
    }

    private static final float DAMP_SPREAD = 1.9f;

    // ------------------------------------------------------------------
    // Pass 2: rocks and driftwood
    // ------------------------------------------------------------------

    /** How much of a glaciated river's gravel or boulder bed lies under boulders of the till it cut away. */
    private static final float TILL_LAG = 0.15f;
    /** The same where boulders are piled in a rapid. */
    private static final float RAPID_LAG = 0.4f;
    /** The same below a cliff, by rockfall zone ({@link Talus}: none, fine, medium, coarse, boulders, cliff). */
    private static final float[] FALL_LAG = {0f, 0f, 0.1f, 0.35f, 0.25f, 0.1f};

    /** The large stones of the bed and the banks ({@link BedStones}), as far as they lie in the chunk. */
    private boolean stones(Chunk ch, Window win, Tiles tiles, Climate[] climate, BlockPos.MutableBlockPos pos) {
        float bm = (float) SoilInputs.metresPerBlock();
        int[] near = {Integer.MIN_VALUE, 0, 0, 0};   // the bank column asked for last, and its water
        BedStones.Land land = new BedStones.Land() {
            /** The column of river water a column belongs to: itself, or for a low bank the nearest; -1 for none. */
            int channel(int x, int z) {
                if (!win.inside(x, z)) return -1;
                int k = win.k(x, z);
                if (win.wTop[k] != Integer.MIN_VALUE) return k;
                if (win.bar[k]) return -1;
                if (near[0] != k) {
                    near[0] = k;
                    near[1] = -1;
                    int best = Integer.MAX_VALUE;
                    for (int oz = -SHORE; oz <= SHORE; oz++) {
                        for (int ox = -SHORE; ox <= SHORE; ox++) {
                            if (!win.water(x + ox, z + oz) || ox * ox + oz * oz >= best) continue;
                            best = ox * ox + oz * oz;
                            near[1] = win.k(x + ox, z + oz);
                        }
                    }
                    if (near[1] >= 0 && Math.abs(win.ground[k] - win.wTop[near[1]] - 1) > 1) near[1] = -1;
                }
                return near[1];
            }

            @Override
            public int ground(int x, int z) {
                return win.ground[win.k(x, z)];
            }

            @Override
            public boolean water(int x, int z) {
                return win.water(x, z);
            }

            @Override
            public float d50(int x, int z) {
                int k = channel(x, z);
                if (k < 0 || (win.flow[k] & 0xff) == 0) return 0f;
                if (Riverbed.known(win.bed[k])) return BedStones.d50(win.bed[k]);
                // (worlds without the bed model: coarse where the current is strong)
                return Math.max(0f, Math.min(1.5f, 3f * ((win.flow[k] & 0xff) / 255f - 0.45f)));
            }

            @Override
            public double angle(int x, int z) {
                int k = channel(x, z);
                return k < 0 ? 0 : (win.flow[k] >>> 8) / 256.0 * 2.0 * Math.PI;
            }

            /** Whether a column lies in a boulder rapid. */
            boolean rapid(int k) {
                return win.wTop[k] != Integer.MIN_VALUE && Riverbed.known(win.bed[k]) && Riverbed.unit(win.bed[k]) == Riverbed.BOULDERS;
            }

            @Override
            public float rise(int x, int z) {
                int k = win.k(x, z);
                if (!rapid(k)) return 0f;
                // the real river runs about a tenth as deep there as it is drawn (Manning's equation at mean flow)
                return 0.9f * (win.wTop[k] - win.ground[k]);
            }

            @Override
            public float lag(int x, int z) {
                int k = win.k(x, z);
                if (rapid(k)) return RAPID_LAG;
                float fall = win.talus == null ? 0f : FALL_LAG[Math.min(5, Talus.zone(win.talus[k]))];
                HeightmapData d = tiles.get(x, z);
                float[] ice = d == null || d.glacial == null ? null : d.glacial.at(x - tiles.x0, z - tiles.z0);
                int c = channel(x, z);
                if (ice == null || ice[0] <= 0f || c < 0) return fall;
                // (in sand and fine gravel the boulders lie buried)
                float coarse = Riverbed.known(win.bed[c]) ? Math.max(0f, Math.min(1f, (Riverbed.psi(win.bed[c]) - 3) / 4f)) : 0f;
                return Math.max(fall, TILL_LAG * Math.min(1f, ice[0]) * coarse);
            }
        };
        BedStones.Field f = BedStones.lay(land, ch.cx() - 1, ch.cz() - 1, 18, bm, ch.seed());
        if (f == null) return false;
        WorldGenLevel level = ch.level();
        StoneKind[] kinds = new StoneKind[f.stones.size()];
        boolean any = false;
        for (int z = ch.cz(); z < ch.cz() + 16; z++) {
            for (int x = ch.cx(); x < ch.cx() + 16; x++) {
                int k = win.k(x, z), i = (z - ch.cz()) * 16 + x - ch.cx(), t = ch.tops()[i];
                if (f.at(x, z) == Float.NEGATIVE_INFINITY) {
                    if (f.lee[(z - f.z0) * f.n + x - f.x0] && win.wTop[k] != Integer.MIN_VALUE && soft(level.getBlockState(pos.set(x, t, z)))) {
                        Climate cl = climate[i];
                        level.setBlock(pos, cl == Climate.ARID || cl == Climate.WET && Riverbed.psi(win.bed[k]) < 6
                                ? Blocks.SAND.defaultBlockState() : Blocks.GRAVEL.defaultBlockState(), 2);
                        any = true;
                    }
                    continue;
                }
                float top = f.top(x, z), high = top - (t + 1);
                // a stream a block or two wide is never dammed
                if (win.wTop[k] != Integer.MIN_VALUE && wet(win, x, z) < 3) high = Math.min(high, 0.5f);
                if (high < 0.25f) continue;
                int id = f.of[(z - f.z0) * f.n + x - f.x0];
                if (kinds[id] == null) kinds[id] = kind(f.stones.get(id), climate[i]);
                StoneKind s = kinds[id];
                if (soft(level.getBlockState(pos.set(x, t, z)))) level.setBlock(pos, s.full, 2);   // (sunk in the bed)
                int whole = (int) Math.floor(high + 0.12f), y = t + 1;
                float rest = high - whole;
                boolean free = true;
                for (; y <= t + whole && free; y++) {
                    BlockState here = level.getBlockState(pos.set(x, y, z));
                    free = here.isAir() || isWater(here) || here.canBeReplaced();
                    if (free) level.setBlock(pos, s.full, 2);
                }
                any = true;
                if (!free || rest < 0.25f) continue;
                BlockState here = level.getBlockState(pos.set(x, t + 1 + whole, z));
                boolean water = isWater(here);
                if (!water && !here.isAir() && !here.canBeReplaced()) continue;
                // rounded off: a stair against the higher side, else a slab
                BlockState cap = s.slab;
                if (rest >= 0.45f) {
                    Direction up = null;
                    float best = top + 0.2f;
                    for (Direction q : Direction.Plane.HORIZONTAL) {
                        float o = f.at(x + q.getStepX(), z + q.getStepZ());
                        if (o > best) {
                            best = o;
                            up = q;
                        }
                    }
                    if (up != null) cap = s.stairs.setValue(StairBlock.FACING, up);
                }
                level.setBlock(pos, water ? waterlogged(cap) : cap, 2);
            }
        }
        return any;
    }

    /** What a stone is made of: whole, as a slab and as a stair. */
    private record StoneKind(BlockState full, BlockState slab, BlockState stairs) {
        StoneKind(Block full, Block slab, Block stairs) {
            this(full.defaultBlockState(), slab.defaultBlockState(), stairs.defaultBlockState());
        }
    }

    private static final StoneKind STONE = new StoneKind(Blocks.STONE, Blocks.STONE_SLAB, Blocks.STONE_STAIRS),
            COBBLE = new StoneKind(Blocks.COBBLESTONE, Blocks.COBBLESTONE_SLAB, Blocks.COBBLESTONE_STAIRS),
            MOSSY = new StoneKind(Blocks.MOSSY_COBBLESTONE, Blocks.MOSSY_COBBLESTONE_SLAB, Blocks.MOSSY_COBBLESTONE_STAIRS),
            ANDESITE = new StoneKind(Blocks.ANDESITE, Blocks.ANDESITE_SLAB, Blocks.ANDESITE_STAIRS),
            DIORITE = new StoneKind(Blocks.DIORITE, Blocks.DIORITE_SLAB, Blocks.DIORITE_STAIRS),
            GRANITE = new StoneKind(Blocks.GRANITE, Blocks.GRANITE_SLAB, Blocks.GRANITE_STAIRS),
            TUFF = new StoneKind(Blocks.TUFF, Blocks.TUFF_SLAB, Blocks.TUFF_STAIRS),
            DEEPSLATE = new StoneKind(Blocks.COBBLED_DEEPSLATE, Blocks.COBBLED_DEEPSLATE_SLAB, Blocks.COBBLED_DEEPSLATE_STAIRS),
            BLACKSTONE = new StoneKind(Blocks.BLACKSTONE, Blocks.BLACKSTONE_SLAB, Blocks.BLACKSTONE_STAIRS),
            SANDSTONE = new StoneKind(Blocks.SANDSTONE, Blocks.SANDSTONE_SLAB, Blocks.SANDSTONE_STAIRS),
            RED_SANDSTONE = new StoneKind(Blocks.RED_SANDSTONE, Blocks.RED_SANDSTONE_SLAB, Blocks.RED_SANDSTONE_STAIRS);

    /** The rock of a stone, all of one kind: half of them the rock under the river there, the others from further up. */
    private static StoneKind kind(BedStones.Stone s, Climate cl) {
        float p = s.pick;
        if ((cl == Climate.WET || cl == Climate.TEMPERATE) && p < 0.2f) return MOSSY;
        if (!s.lag && p < 0.6f) {
            return localRock(s.blockX(), s.blockY() - 6, s.blockZ());
        }
        p = p * 97f % 1f;
        return p < 0.3f ? ANDESITE : p < 0.5f ? GRANITE : p < 0.65f ? DIORITE : p < 0.85f ? STONE : COBBLE;
    }

    /** The rock under the river at a place; plain stone where the ground there is loose. */
    private static StoneKind localRock(int x, int y, int z) {
        try {
            Geology.Column col = new Geology.Column(x, z);
            for (int d = 0; d <= 16; d += 4) {
                StoneKind k = kind(DecorBlocks.Rock.of(col.blockAt(y - d)));
                if (k != null) return k;
            }
        } catch (RuntimeException ignored) {
            // no terrain (a test world)
        }
        return STONE;
    }

    private static StoneKind kind(DecorBlocks.Rock r) {
        if (r == null) return null;
        return switch (r) {
            case STONE -> STONE;
            case ANDESITE -> ANDESITE;
            case DIORITE -> DIORITE;
            case GRANITE -> GRANITE;
            case TUFF -> TUFF;
            case DEEPSLATE -> DEEPSLATE;
            case BASALT, BLACKSTONE -> BLACKSTONE;
            case SANDSTONE -> SANDSTONE;
            case RED_SANDSTONE -> RED_SANDSTONE;
            default -> null;
        };
    }

    /** How many of the four columns beside a column hold river water. */
    private static int wet(Window win, int x, int z) {
        return (win.water(x - 1, z) ? 1 : 0) + (win.water(x + 1, z) ? 1 : 0) + (win.water(x, z - 1) ? 1 : 0) + (win.water(x, z + 1) ? 1 : 0);
    }

    /**
     * The step or drift log starting at column (x, z), if any, decided from the terrain tile alone; the
     * parts of it inside the chunk are placed.
     */
    private boolean clutter(Chunk ch, Window win, int x, int z, BlockPos.MutableBlockPos pos) {
        if (!win.inside(x, z)) return false;
        int k = win.k(x, z);
        long seed = ch.seed();
        int ground = win.ground[k];
        if (win.wTop[k] != Integer.MIN_VALUE) {
            int code = win.bed[k];
            // (relief version 7) a step of a step-pool stream: a row of stones across it
            return Riverbed.known(code) && Riverbed.unit(code) == Riverbed.STEP && ch.contains(x, z) && win.wTop[k] > ground
                    && step(ch, win, pos, x, z, code, climateAt(ch, win, x, z, pos));
        }
        if (win.bar[k]) {
            if (hash(seed, x, z, 5) >= 0.008f) return false;
            return driftwood(ch, pos, x, z, climateAt(ch, win, x, z, pos));
        }
        if (hash(seed, x, z, 8) >= 0.0035f) return false;
        // the bank: the nearest water within the damp strip
        int[] near = nearestWater(win, x, z);
        if (near == null || near[2] > 2) return false;
        int above = ground - near[0];
        return above >= 0 && above <= 2 && driftwood(ch, pos, x, z, climateAt(ch, win, x, z, pos));
    }

    /**
     * The step of a step-pool stream at a column. A step stands as high as the stones that build it (the bed
     * code's grain there, about the D84): where that is a block or so, a stone standing to the water's surface;
     * where it is less, a waterlogged slab, a submerged lip the water pours over. A stream a block or two wide
     * gets the lip, so the row never dams it.
     */
    private boolean step(Chunk ch, Window win, BlockPos.MutableBlockPos pos, int x, int z, int code, Climate cl) {
        WorldGenLevel level = ch.level();
        int t = ch.top(x, z);
        pos.set(x, t + 1, z);
        if (!isWater(level.getBlockState(pos))) return false;
        float hh = hash(ch.seed(), x, z, 30), size = (float) Math.pow(2, Riverbed.psi(code)) / 1000f / (float) SoilInputs.metresPerBlock();
        if (wet(win, x, z) >= 3 && hh < 0.5f && size >= 0.75f) {
            level.setBlock(pos, rock(cl, hash(ch.seed(), x, z, 31)), 2);
        } else if (size >= 0.75f || hh < 0.4f + size) {
            level.setBlock(pos, waterlogged(slab(cl, PATCH.at(x, z))), 2);
        }
        return true;
    }

    /** A drift log, three to five blocks long, half buried at one end. */
    private boolean driftwood(Chunk ch, BlockPos.MutableBlockPos pos, int x, int z, Climate cl) {
        WorldGenLevel level = ch.level();
        long seed = ch.seed();
        boolean any = false;
        boolean alongX = hash(seed, x, z, 20) < 0.5f;
        int len = 3 + (int) (hash(seed, x, z, 21) * 2.99f);
        // a diagonal log: a step to the side halfway along
        int jog = hash(seed, x, z, 22) < 0.5f ? 1 : -1;
        Block wood = cl == Climate.COLD || (cl == Climate.TEMPERATE && hash(seed, x, z, 23) < 0.4f)
                ? Blocks.STRIPPED_SPRUCE_LOG : Blocks.STRIPPED_OAK_LOG;
        BlockState log = wood.defaultBlockState().setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
        for (int i = 0; i < len; i++) {
            int side = i >= len / 2 + 1 ? jog : 0;
            int bx = alongX ? x + i : x + side, bz = alongX ? z + side : z + i;
            if (!ch.contains(bx, bz)) continue;
            int t = ch.top(bx, bz);
            pos.set(bx, i == 0 ? t : t + 1, bz);   // the first end buried in the sediment
            BlockState here = level.getBlockState(pos);
            if (i == 0 ? !soft(here) : (!here.isAir() && !isWater(here) && !here.canBeReplaced())) continue;
            level.setBlock(pos, log, 2);
            any = true;
        }
        return any;
    }

    // ------------------------------------------------------------------
    // Pass 3: plants
    // ------------------------------------------------------------------

    /** Water plants on the slow margins, and soft steps up to the bank; the fast centre stays bare. */
    private void bedPlants(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, int wl, int f,
                           Climate cl, long seed, Window win) {
        int depth = wl - top;
        if (depth < 1) return;
        float speed = (f & 0xff) / 255f;
        if (fast(depth, speed) || speed >= 0.45f) return;
        float p = PATCH.at(x, z), zone = ZONE.at(x, z);
        boolean warm = cl == Climate.WET || (cl == Climate.TEMPERATE && zone > -0.4f);
        float h2 = hash(seed, x, z, 2), h3 = hash(seed, x, z, 3);
        pos.set(x, top + 1, z);
        if (!isWater(level.getBlockState(pos))) return;
        if (depth == 1 && besideLand(win, x, z) && h2 < 0.3f) {
            level.setBlock(pos, waterlogged(slab(cl, p)), 2);
            return;
        }
        // worlds with plants by species: the water plants come from the flora feature, with the real climate
        if (com.github.xandergos.terraindiffusionmc.world.WorldFlora.enabled()) return;
        float grass = cl == Climate.WET ? 0.32f : cl == Climate.TEMPERATE ? 0.22f : cl == Climate.COLD ? 0.07f : 0.05f;
        if (speed < 0.5f && h2 < grass) {
            if (depth >= 2 && h3 < 0.35f && isWater(level.getBlockState(pos.set(x, top + 2, z)))) {
                BlockState lower = Blocks.TALL_SEAGRASS.defaultBlockState().setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.LOWER);
                if (lower.canSurvive(level, pos.set(x, top + 1, z))) {
                    level.setBlock(pos, lower, 2);
                    level.setBlock(pos.set(x, top + 2, z), Blocks.TALL_SEAGRASS.defaultBlockState().setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.UPPER), 2);
                }
            } else {
                place(level, pos.set(x, top + 1, z), Blocks.SEAGRASS.defaultBlockState());
            }
        } else if (cl == Climate.WET && speed < 0.4f && depth <= 3 && h2 < grass + 0.012f) {
            int pickles = 1 + (int) (h3 * 3.99f);
            place(level, pos.set(x, top + 1, z), Blocks.SEA_PICKLE.defaultBlockState().setValue(SeaPickleBlock.PICKLES, pickles));
        }
        // lily pads on the slow shallows
        if (warm && speed < 0.35f && depth <= 2 && hash(seed, x, z, 4) < 0.045f
                && level.getBlockState(pos.set(x, wl + 1, z)).isAir()) {
            place(level, pos, Blocks.LILY_PAD.defaultBlockState());
        }
    }

    /** Plants on the damp bank: moss carpet, sugar cane at the water's edge, ferns. */
    private void shorePlants(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top, int wl, int dist,
                             Climate cl, long seed) {
        int above = top - wl;
        if (above < 0 || above > 2) return;
        BlockState ground = level.getBlockState(pos.set(x, top, z));
        pos.set(x, top + 1, z);
        if (!level.getBlockState(pos).isAir()) return;
        float h2 = hash(seed, x, z, 9), zone = ZONE.at(x, z);
        if (ground.is(Blocks.MOSS_BLOCK) && h2 < 0.4f) {
            place(level, pos, Blocks.MOSS_CARPET.defaultBlockState());
        } else if (dist == 1 && above == 0 && cl != Climate.COLD && (cl != Climate.ARID || zone > 0.2f) && h2 < 0.09f) {
            // sugar cane on the very edge of the water
            int height = 1 + (int) (hash(seed, x, z, 10) * 2.99f);
            for (int i = 0; i < height; i++) {
                if (!level.getBlockState(pos.set(x, top + 1 + i, z)).isAir()) break;
                if (!place(level, pos, Blocks.SUGAR_CANE.defaultBlockState())) break;
            }
        } else if ((cl == Climate.TEMPERATE || cl == Climate.WET) && h2 < 0.12f) {
            place(level, pos, Blocks.FERN.defaultBlockState());
        }
    }

    // ------------------------------------------------------------------
    // Materials
    // ------------------------------------------------------------------

    /**
     * The bed by its grain size class (log2 of the D50 in mm): boulders (256 mm and up),
     * cobbles (64 to 256), gravel (2 to 64), sand (1/16 to 2), silt and clay; the climate tints
     * each (moss on wet stones, red sand in the desert, mud in warm wet country).
     */
    private static BlockState grain(int psi, Climate cl, float p, float zone) {
        float v = 0.5f + 0.5f * p;
        boolean mossy = cl == Climate.WET || (cl == Climate.TEMPERATE && zone > -0.2f);
        if (psi >= 8) {   // boulders
            if (mossy && v < 0.35f) return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            if (v < 0.65f) return Blocks.COBBLESTONE.defaultBlockState();
            return v < 0.85f ? Blocks.STONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
        }
        if (psi >= 6) {   // cobbles
            if (v < 0.55f) return mossy && v < 0.2f ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
            return Blocks.GRAVEL.defaultBlockState();
        }
        if (psi >= 3) {   // medium and coarse gravel
            return v < 0.85f ? Blocks.GRAVEL.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
        }
        if (psi >= 1) {   // fine gravel
            return v < 0.6f ? Blocks.GRAVEL.defaultBlockState() : sand(cl, zone);
        }
        if (psi >= -4) {   // sand
            return psi >= 0 && v > 0.85f ? Blocks.GRAVEL.defaultBlockState() : sand(cl, zone);
        }
        // silt and clay
        if (cl == Climate.ARID) return v < 0.5f ? Blocks.CLAY.defaultBlockState() : sand(cl, zone);
        if (cl == Climate.WET) return v < 0.6f ? Blocks.MUD.defaultBlockState() : Blocks.CLAY.defaultBlockState();
        return v < 0.45f ? Blocks.MUD.defaultBlockState() : Blocks.CLAY.defaultBlockState();
    }

    private static BlockState sand(Climate cl, float zone) {
        return cl == Climate.ARID && zone > 0.35f ? Blocks.RED_SAND.defaultBlockState() : Blocks.SAND.defaultBlockState();
    }

    /** Deep, fast water: scoured cobbles and bare rock. */
    private static BlockState scour(Climate cl, float p, float zone) {
        float v = 0.5f + 0.5f * p;
        if (cl == Climate.WET || (cl == Climate.TEMPERATE && zone > 0f)) {
            if (v < 0.3f) return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            if (v < 0.6f) return Blocks.COBBLESTONE.defaultBlockState();
            if (v < 0.8f) return Blocks.TUFF.defaultBlockState();
            return Blocks.ANDESITE.defaultBlockState();
        }
        if (v < 0.45f) return Blocks.COBBLESTONE.defaultBlockState();
        if (v < 0.7f) return Blocks.ANDESITE.defaultBlockState();
        if (v < 0.88f) return Blocks.TUFF.defaultBlockState();
        return Blocks.GRAVEL.defaultBlockState();
    }

    /** Middle depths: pebbles and worn ground. */
    private static BlockState middle(Climate cl, float p, float zone, int depth) {
        float v = 0.5f + 0.5f * p;
        if (cl == Climate.ARID) return v < 0.6f ? Blocks.GRAVEL.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
        if (cl == Climate.COLD) return v < 0.8f ? Blocks.GRAVEL.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
        if (v < 0.55f) return Blocks.GRAVEL.defaultBlockState();
        if (v < 0.82f) return Blocks.COARSE_DIRT.defaultBlockState();
        return depth <= 2 && cl == Climate.WET ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
    }

    /** Shallow, slow water and inner bends: fine sediment. */
    private static BlockState fine(Climate cl, float p, float zone) {
        float v = 0.5f + 0.5f * p;
        switch (cl) {
            case ARID:
                return zone > 0.35f ? Blocks.RED_SAND.defaultBlockState() : Blocks.SAND.defaultBlockState();
            case COLD:
                return v < 0.55f ? Blocks.GRAVEL.defaultBlockState() : Blocks.SAND.defaultBlockState();
            case WET:
                if (v < 0.45f) return Blocks.MUD.defaultBlockState();
                if (v < 0.75f) return Blocks.CLAY.defaultBlockState();
                return Blocks.PACKED_MUD.defaultBlockState();
            default:
                if (zone < -0.2f) return v < 0.6f ? Blocks.SAND.defaultBlockState() : Blocks.CLAY.defaultBlockState();
                if (v < 0.4f) return Blocks.SAND.defaultBlockState();
                if (v < 0.7f) return Blocks.MUD.defaultBlockState();
                return Blocks.CLAY.defaultBlockState();
        }
    }

    /** Damp ground a block or two above the water. */
    private static BlockState dampGround(Climate cl, float p, float zone) {
        float v = 0.5f + 0.5f * p;
        switch (cl) {
            case ARID:
                return v < 0.6f ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.SAND.defaultBlockState();
            case COLD:
                if (v < 0.5f) return Blocks.COARSE_DIRT.defaultBlockState();
                if (v < 0.8f) return Blocks.GRAVEL.defaultBlockState();
                return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            case WET:
                if (v < 0.4f) return Blocks.MUD.defaultBlockState();
                if (v < 0.7f) return Blocks.MOSS_BLOCK.defaultBlockState();
                if (v < 0.88f) return Blocks.ROOTED_DIRT.defaultBlockState();
                return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            default:
                if (v < 0.35f) return Blocks.MUD.defaultBlockState();
                if (v < 0.65f) return Blocks.COARSE_DIRT.defaultBlockState();
                if (v < 0.9f) return Blocks.MOSS_BLOCK.defaultBlockState();
                return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        }
    }

    private static BlockState rock(Climate cl, float h) {
        if ((cl == Climate.WET || cl == Climate.TEMPERATE) && h < 0.3f) return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        if (h < 0.6f) return Blocks.COBBLESTONE.defaultBlockState();
        if (h < 0.8f) return Blocks.ANDESITE.defaultBlockState();
        return Blocks.TUFF.defaultBlockState();
    }

    private static BlockState slab(Climate cl, float p) {
        float v = 0.5f + 0.5f * p;
        Block b = cl == Climate.WET ? (v < 0.5f ? Blocks.MUD_BRICK_SLAB : Blocks.MOSSY_COBBLESTONE_SLAB)
                : cl == Climate.TEMPERATE ? (v < 0.5f ? Blocks.MOSSY_COBBLESTONE_SLAB : Blocks.COBBLESTONE_SLAB)
                : (v < 0.5f ? Blocks.ANDESITE_SLAB : Blocks.COBBLESTONE_SLAB);
        return b.defaultBlockState();
    }

    /** What lies under a bed material. */
    private static BlockState under(BlockState top) {
        if (top.is(Blocks.SAND) || top.is(Blocks.RED_SAND) || top.is(Blocks.GRAVEL) || top.is(Blocks.CLAY) || top.is(Blocks.MUD))
            return top;
        if (top.is(Blocks.PACKED_MUD) || top.is(Blocks.ROOTED_DIRT)) return Blocks.MUD.defaultBlockState();
        return Blocks.GRAVEL.defaultBlockState();
    }

    private static BlockState waterlogged(BlockState s) {
        return s.hasProperty(BlockStateProperties.WATERLOGGED) ? s.setValue(BlockStateProperties.WATERLOGGED, true) : s;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static final String[] WET = {"swamp", "marsh", "fen", "bog", "mire", "muskeg", "mangrove", "rainforest",
            "cloud_forest", "riparian", "alder_carr", "bottomland", "flooded", "reed_bed", "wet_", "monsoon", "nipa",
            "bofedal", "potholes", "tidal", "bamboo", "tussock_sedge"};
    private static final String[] DRY = {"desert", "dune", "hamada", "salt_flat", "takyr", "badlands", "bajada",
            "slickrock", "painted_hills", "gypsum", "succulent", "karoo", "spiny_thicket", "saline", "thorn_savanna",
            "joshua", "alluvial_fan", "lomas", "inselberg", "balancing_rocks", "slot_canyon", "mallee", "chaparral",
            "steppe", "dry_valley", "semi_desert", "chenopod", "gibber", "saxaul", "coppice", "thornveld"};
    /** Wooded transitional country whose name would otherwise read as dry ("forest-steppe", "steppe pine bor"). */
    private static final String[] WOODED_STEPPE = {"forest_steppe", "steppe_pine_bor"};

    /**
     * The country's character from its biome alone (not from blocks, which the feature may
     * already have changed in a neighbouring chunk): its warmth, whether it is dry, and the
     * kind of country its name says it is.
     */
    private static Climate climate(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        Holder<Biome> h = ColumnFeatureUtil.biomeAt(level, pos.set(x, y, z));   // never reads a chunk
        Biome b = h.value();
        float t = b.getBaseTemperature();
        String name = h.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
        if (t < 0.25f || name.contains("tundra") || name.contains("glacier") || name.contains("ice")
                || name.contains("polar") || name.contains("arctic") || name.contains("alpine")) return Climate.COLD;
        for (String w : WET) if (name.contains(w)) return Climate.WET;
        if (!b.hasPrecipitation()) return Climate.ARID;
        for (String w : WOODED_STEPPE) if (name.contains(w)) return Climate.TEMPERATE;
        for (String w : DRY) if (name.contains(w)) return Climate.ARID;
        if (t >= 0.95f) return Climate.WET;
        return Climate.TEMPERATE;
    }

    /** {@link #climate} at a column of the window, inside the chunk or out. */
    private static Climate climateAt(Chunk ch, Window win, int x, int z, BlockPos.MutableBlockPos pos) {
        return climate(ch.level(), pos, x, win.ground[win.k(x, z)], z);
    }

    /** Natural ground a river may change: soil, sediment and rock, not ice, wood or anything built. */
    private static boolean soft(BlockState s) {
        return s.is(BlockTags.SUBSTRATE_OVERWORLD) || s.is(BlockTags.SAND) || s.is(Blocks.GRAVEL) || s.is(Blocks.CLAY)
                || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE)
                || s.is(Blocks.COBBLESTONE) || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.PACKED_MUD)
                || s.is(BlockTags.TERRACOTTA);
    }

    /** Soil a bank may be made damp in (grass, dirt, mud, moss, sand, gravel; not bare rock or snow). */
    private static boolean shoreSoil(BlockState s) {
        return s.is(BlockTags.SUBSTRATE_OVERWORLD) || s.is(BlockTags.SAND) || s.is(Blocks.GRAVEL);
    }

    private static boolean isWater(BlockState s) {
        return s.is(Blocks.WATER) && s.getFluidState().isSource();
    }

    /** Whether a water column has a dry column beside it. */
    private static boolean besideLand(Window win, int x, int z) {
        return !win.water(x - 1, z) || !win.water(x + 1, z) || !win.water(x, z - 1) || !win.water(x, z + 1);
    }

    /**
     * The nearest water to column (x, z) within the damp strip: its top water block, its current
     * and the distance (blocks, chessboard); null if there is none.
     */
    private static int[] nearestWater(Window win, int x, int z) {
        int best = Integer.MAX_VALUE, wl = 0, wf = 0;
        for (int oz = -SHORE; oz <= SHORE; oz++) {
            for (int ox = -SHORE; ox <= SHORE; ox++) {
                int xx = x + ox, zz = z + oz;
                if (!win.water(xx, zz)) continue;
                int dd = Math.max(Math.abs(ox), Math.abs(oz));
                if (dd < best) {
                    best = dd;
                    wl = win.wTop[win.k(xx, zz)];
                    wf = win.flow[win.k(xx, zz)];
                }
            }
        }
        return best == Integer.MAX_VALUE ? null : new int[]{wl, wf, best};
    }

    /** The current of the nearest water column within the damp strip (0 if none). */
    private static int nearestFlow(Window win, int x, int z) {
        int best = Integer.MAX_VALUE, f = 0;
        for (int oz = -SHORE; oz <= SHORE; oz++) {
            for (int ox = -SHORE; ox <= SHORE; ox++) {
                if (!win.water(x + ox, z + oz)) continue;
                int d = ox * ox + oz * oz;
                if (d < best) {
                    best = d;
                    f = win.flow[win.k(x + ox, z + oz)];
                }
            }
        }
        return f;
    }

    /** Places a plant if it can grow there. */
    private static boolean place(WorldGenLevel level, BlockPos pos, BlockState s) {
        if (!s.canSurvive(level, pos)) return false;
        level.setBlock(pos, s, 2);
        return true;
    }

    private static float hash(long seed, int x, int z, int salt) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL) ^ (salt * 0x165667B19E3779F9L);
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        h ^= h >>> 31;
        return (h >>> 40) / (float) (1L << 24);
    }

    private static FastNoiseLite noise(int seed, float frequency) {
        FastNoiseLite f = new FastNoiseLite(seed);
        f.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        f.SetFrequency(frequency);
        return f;
    }

    /** The terrain tile holding a column, kept while the columns asked for stay in it. */
    private static final class Tiles {
        final LocalTerrainProvider provider;
        final int size = TerrainDiffusionConfig.tileSize(), shift = Integer.numberOfTrailingZeros(size);
        int x0 = Integer.MIN_VALUE, z0 = Integer.MIN_VALUE;
        HeightmapData data;

        Tiles(LocalTerrainProvider provider) {
            this.provider = provider;
        }

        HeightmapData get(int x, int z) {
            int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
            if (bx != x0 || bz != z0) {
                x0 = bx;
                z0 = bz;
                data = provider.fetchHeightmap(bz, bx, bz + size, bx + size);
            }
            return data;
        }
    }
}
