package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WindHazards;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Collection;

/**
 * Finds what sounds around the player: each loaded chunk within {@link #R_SCAN} chunks is
 * summarised once ({@link ChunkSummary}: crowns, grass, loose sand, shores, rivers and falls) and kept until
 * it unloads or grows stale (30 s, for cut trees and harvested crops). One chunk is read per tick
 * (four just after joining or a teleport), within a time budget of {@link #BUDGET_NS}; a chunk cut
 * short resumes the next tick. Distant shores are found on a cheap lattice of the weather's
 * water kinds, without reading chunks.
 */
public final class AmbientScanner {
    /** Chunks around the player that are summarised. */
    public static final int R_SCAN = 4;
    private static final int STALE_TICKS = 600, PRIME_TICKS = 40;
    private static final long BUDGET_NS = 250_000L;
    public static final TagKey<Block> NEEDLE_LEAVES = TagKey.create(Registries.BLOCK,
            Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "needle_leaves"));
    // WaterKind ordinals
    private static final byte LAND = 0, SEA = 1, RIVER = 3, BANK = 4, SHORE = 5;
    private static final int[][] N4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static final Long2ObjectOpenHashMap<ChunkSummary> CACHE = new Long2ObjectOpenHashMap<>();
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    /** The chunk being read (it replaces the cached one when complete). */
    private static ChunkSummary working;
    private static long ticks;
    private static int prime;
    private static double lastX = Double.NaN, lastZ = Double.NaN;

    // statistics for /td-ambient status
    private static long nanosTotal, nanosMax, statTicks, chunksScanned;

    // distant shore (lattice of water kinds)
    private static float farD = Float.POSITIVE_INFINITY, farDirX, farDirZ, farExtent;
    private static double farX, farZ;

    private AmbientScanner() {
    }

    /** The summaries at hand. */
    public static Collection<ChunkSummary> summaries() {
        return CACHE.values();
    }

    public static int cached() {
        return CACHE.size();
    }

    /** Mean and worst time spent per tick (microseconds) and chunks read since the last reset. */
    public static String stats() {
        return String.format(java.util.Locale.ROOT, "%d summaries, %d chunks read, %.0f us/tick mean, %.0f us max",
                CACHE.size(), chunksScanned, statTicks > 0 ? nanosTotal / 1000.0 / statTicks : 0.0, nanosMax / 1000.0);
    }

    public static void forget(ChunkPos pos) {
        CACHE.remove(pos.pack());
        if (working != null && working.cx == pos.x() && working.cz == pos.z()) working = null;
    }

    public static void reset() {
        CACHE.clear();
        working = null;
        ticks = 0;
        prime = PRIME_TICKS;
        lastX = lastZ = Double.NaN;
        nanosTotal = nanosMax = statTicks = chunksScanned = 0;
        farD = Float.POSITIVE_INFINITY;
        farExtent = 0f;
    }

    /** Reads chunks for this tick, within the budget. */
    public static void tick(ClientLevel level, double px, double pz) {
        ticks++;
        long t0 = System.nanoTime();
        if (Double.isNaN(lastX) || Math.abs(px - lastX) + Math.abs(pz - lastZ) > 64) prime = PRIME_TICKS;
        lastX = px;
        lastZ = pz;
        int pcx = (int) Math.floor(px) >> 4, pcz = (int) Math.floor(pz) >> 4;
        if (ticks % 20 == 0) evict(pcx, pcz);
        int chunks = prime > 0 ? 4 : 1;
        if (prime > 0) prime--;
        for (int k = 0; k < chunks; k++) {
            if (working == null) {
                working = pick(level, pcx, pcz);
                if (working == null) break;
            }
            if (!level.hasChunk(working.cx, working.cz)) {
                working = null;
                continue;
            }
            if (!scan(level, working, t0)) break;   // out of time: resume next tick
            working.scannedAt = ticks;
            CACHE.put(ChunkPos.pack(working.cx, working.cz), working);
            chunksScanned++;
            working = null;
        }
        if (ticks % 40 == 1) farShore(px, pz);
        long dt = System.nanoTime() - t0;
        nanosTotal += dt;
        nanosMax = Math.max(nanosMax, dt);
        statTicks++;
    }

    /** The nearest loaded chunk with no summary, else the nearest stale one. */
    private static ChunkSummary pick(ClientLevel level, int pcx, int pcz) {
        int staleX = 0, staleZ = 0;
        boolean stale = false;
        for (int d = 0; d <= R_SCAN; d++) {
            for (int dx = -d; dx <= d; dx++) {
                for (int dz = -d; dz <= d; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != d) continue;
                    int cx = pcx + dx, cz = pcz + dz;
                    if (!level.hasChunk(cx, cz)) continue;
                    ChunkSummary s = CACHE.get(ChunkPos.pack(cx, cz));
                    if (s == null) return new ChunkSummary(cx, cz);
                    if (!stale && ticks - s.scannedAt > STALE_TICKS) {
                        stale = true;
                        staleX = cx;
                        staleZ = cz;
                    }
                }
            }
        }
        return stale ? new ChunkSummary(staleX, staleZ) : null;
    }

    private static void evict(int pcx, int pcz) {
        CACHE.values().removeIf(s -> Math.max(Math.abs(s.cx - pcx), Math.abs(s.cz - pcz)) > R_SCAN + 2);
    }

    /** The river's flow in the column looked at and beside it. */
    private static final RiverWater.Flow FLOW = new RiverWater.Flow(), BESIDE = new RiverWater.Flow();
    private static final TagKey<Biome> DRY = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_dry/overworld")),
            SAVANNA = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_savanna"));
    /** A boulder's width where only its columns are known (blocks). */
    private static final float BOULDER = 1.6f;

    /** Reads columns of a chunk; false if the time budget ran out first. */
    private static boolean scan(ClientLevel level, ChunkSummary s, long t0) {
        int seaLevel = ClientWeather.seaLevel(), x0 = s.cx << 4, z0 = s.cz << 4;
        if (s.nextColumn == 0) {
            for (int i = 0; i < 64 && !s.river; i++) s.river = RiverWater.flow(x0 + 1 + 2 * (i & 7), z0 + 1 + 2 * (i >> 3), FLOW);   // (a brook is three wide)
            var biome = level.getBiome(POS.set(x0 + 8, level.getHeight(Heightmap.Types.WORLD_SURFACE, x0 + 8, z0 + 8), z0 + 8));
            s.dry = biome.is(DRY) || biome.is(SAVANNA);
        }
        while (s.nextColumn < 256) {
            int i = s.nextColumn++;
            int lx = i & 15, lz = i >> 4;
            column(level, s, ChunkSummary.cell(lx, lz), x0 + lx, z0 + lz, seaLevel);
            if ((i & 15) == 15 && System.nanoTime() - t0 > BUDGET_NS) return s.nextColumn >= 256;
        }
        return true;
    }

    private static void column(ClientLevel level, ChunkSummary s, int cell, int x, int z, int seaLevel) {
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        if (top < level.getMinY()) return;
        int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        s.addTop(cell, ground);
        BlockState st = level.getBlockState(POS.set(x, top, z));
        double cx = x + 0.5, cz = z + 0.5;
        // running water by the terrain's own map: it is there under trees and bridges too
        boolean runs = s.river && RiverWater.flow(x, z, FLOW);
        if (runs && !river(level, s, cell, x, z)) runs = false;
        if (crown(level, s, cell, x, top, z, st)) {
            if (runs) return;
            // what lies and grows under the tree
            top = ground;
            st = level.getBlockState(POS.set(x, top + 1, z));
            if (st.isAir()) st = level.getBlockState(POS.set(x, top, z));
            else top++;
            if (st.is(BlockTags.LEAVES) || st.getBlock() instanceof LivingWoodBlock) return;
        }
        if (st.getFluidState().is(FluidTags.WATER)) {
            if (!runs) water(level, s, cell, x, z, top, st, seaLevel);
            return;
        }
        if (plant(s, cell, cx, top + 0.5, cz, st)) return;
        BlockState ground0 = st;
        if (!st.blocksMotion() && !st.isAir()) {   // a dead bush, a snow layer: the ground under it
            if (st.is(Blocks.SNOW)) {
                s.add(cell, NatureGroup.SNOW, cx, top + 0.5, cz, 1, 0, 0);
                return;
            }
            ground0 = level.getBlockState(POS.set(x, top - 1, z));
        }
        if (ground0.is(WindHazards.WIND_SAND)) s.add(cell, NatureGroup.SAND, cx, top + 1.0, cz, 1, 0, 0);
        else if (ground0.is(WindHazards.WIND_DUST)) s.add(cell, NatureGroup.SAND, cx, top + 1.0, cz, 0.5f, 0, 0);
        else if (ground0.is(WindHazards.WIND_SNOW)) s.add(cell, NatureGroup.SNOW, cx, top + 1.0, cz, 1, 0, 0);
    }

    /** A crown on top of the column: leaves by their kind, palms and other rosettes, bare branches, bamboo. */
    private static boolean crown(ClientLevel level, ChunkSummary s, int cell, int x, int top, int z, BlockState st) {
        double cx = x + 0.5, cz = z + 0.5;
        if (st.is(BlockTags.LEAVES)) {
            int t = 1;
            while (t < 8 && level.getBlockState(POS.set(x, top - t, z)).is(BlockTags.LEAVES)) t++;
            // (aspen, birch and larch have the birch's leaves)
            NatureGroup g = st.is(NEEDLE_LEAVES) ? NatureGroup.NEEDLE : st.is(Blocks.BIRCH_LEAVES) ? NatureGroup.ASPEN : NatureGroup.BROAD;
            s.add(cell, g, cx, top + 1 - t / 2.0, cz, t, 0, 0);
            return true;
        }
        if (st.getBlock() instanceof CrownBlock) {
            CrownKind k = CrownBlock.kind(st);
            float size = CrownKind.SIZES[CrownBlock.size(st)];
            switch (k.leaf) {
                case FEATHER, FAN -> s.add(cell, NatureGroup.PALM, cx, top + 0.8, cz, 0.3f * k.leaves * k.length * size, 0, 0);
                case FERN -> s.add(cell, NatureGroup.TALL, cx, top + 0.8, cz, 8 * size, 0, 0);
                case SWORD, BUSH -> s.add(cell, NatureGroup.DRY, cx, top + 0.6, cz, 2.5f * size, 0, 0);
                default -> {
                }
            }
            return true;
        }
        if (st.getBlock() instanceof LivingWoodBlock w) {   // no leaf over it: a dead or a bare crown
            if (!w.wood.ribbed) s.add(cell, NatureGroup.TWIG, cx, top + 0.5, cz, 1, 0, 0);
            return true;
        }
        if (st.is(Blocks.BAMBOO)) {
            s.add(cell, NatureGroup.BAMBOO, cx, top - 2.0, cz, 5, 0, 0);
            return true;
        }
        return false;
    }

    /** Grass, reeds, crops, dry leaves on the ground. */
    private static boolean plant(ChunkSummary s, int cell, double x, double y, double z, BlockState st) {
        if (st.is(Blocks.LEAF_LITTER)) {
            s.add(cell, NatureGroup.LITTER, x, y - 0.5, z, 1, 0, 0);
            return true;
        }
        NatureGroup g;
        float w;
        if (st.is(Blocks.SHORT_GRASS) || st.is(Blocks.FERN) || st.is(Blocks.BUSH)) {
            g = s.dry ? NatureGroup.DRY : NatureGroup.SHORT;
            w = s.dry ? 0.6f : 1f;
        } else if (st.is(Blocks.TALL_GRASS) || st.is(Blocks.LARGE_FERN)) {
            g = s.dry ? NatureGroup.DRY : NatureGroup.TALL;
            w = 1.5f;
        } else if (st.is(Blocks.SHORT_DRY_GRASS) || st.is(Blocks.TALL_DRY_GRASS)) {
            g = NatureGroup.DRY;
            w = st.is(Blocks.TALL_DRY_GRASS) ? 1.5f : 0.8f;
        } else if (st.is(Blocks.SUGAR_CANE)) {
            g = NatureGroup.REED;
            w = 1.5f;
        } else if (st.is(BlockTags.CROPS)) {
            g = NatureGroup.CROP;
            w = 1.2f;
        } else if (st.is(BlockTags.FLOWERS)) {
            g = NatureGroup.SHORT;
            w = 0.6f;
        } else return false;
        s.add(cell, g, x, y, z, w, 0, 0);
        return true;
    }

    /**
     * Running water in a column where the terrain's map has a river ({@link #FLOW}): how loud it runs by its speed and depth,
     * what falls from it into lower water beside, and what stands in it where the water should be. False: no water here.
     */
    private static boolean river(ClientLevel level, ChunkSummary s, int cell, int x, int z) {
        // (the flow's level is the first block of air)
        int top = FLOW.level - 1;
        double cx = x + 0.5, y = FLOW.level, cz = z + 0.5;
        float v = FLOW.now(), h = Math.max(1, FLOW.level - FLOW.ground);
        BlockState at = level.getBlockState(POS.set(x, top, z));
        if (!at.getFluidState().is(FluidTags.WATER)) {
            if (!at.blocksMotion() || at.is(BlockTags.ICE) || v < 0.7f) return false;
            // (a stone, a trunk, a pier: water on both sides of it)
            int wet = 0;
            for (int[] d : N4) if (level.getFluidState(POS.set(x + d[0], top, z + d[1])).is(FluidTags.WATER)) wet++;
            if (wet >= 2) s.add(cell, NatureGroup.BOULDER, cx, y, cz, NatureMix.boulderPower(v, BOULDER), v, BOULDER);
            return false;
        }
        float p = NatureMix.runPower(v, h);
        if (p > 0) s.add(cell, NatureGroup.RIVER, cx, y, cz, p, v, h);
        int here = FLOW.level;
        for (int[] d : N4) {
            if (!RiverWater.flow(x + d[0], z + d[1], BESIDE) || BESIDE.level >= here) continue;
            float drop = here - BESIDE.level, q = v * h;
            s.add(cell, NatureGroup.FALL, cx + d[0], BESIDE.level, cz + d[1], NatureMix.fallPower(q, drop), drop, q);
        }
        return true;
    }

    /** Water that no river of the terrain's map runs in: the sea's shore; a river of an older world; water someone let fall. */
    private static void water(ClientLevel level, ChunkSummary s, int cell, int x, int z, int top, BlockState st, int seaLevel) {
        double cx = x + 0.5, cy = top + 1.0, cz = z + 0.5;
        var fluid = st.getFluidState();
        if (!fluid.isSource()) {
            int y = top;
            while (y > top - 40 && level.getFluidState(POS.set(x, y - 1, z)).is(FluidTags.WATER) && !level.getFluidState(POS).isSource()) y--;
            if (top - y >= 2) s.add(cell, NatureGroup.FALL, cx, y, cz, NatureMix.fallPower(0.12f, top - y), top - y, 0.12f);
            else s.add(cell, NatureGroup.RIVER, cx, cy, cz, NatureMix.runPower(0.7f, 1), 0.7f, 1);
            return;
        }
        byte kind = ClientWeather.waterKindAt(x, z);
        if ((kind == RIVER || kind == BANK) && !RiverWater.isActive()) {
            s.add(cell, NatureGroup.RIVER, cx, cy, cz, NatureMix.runPower(0.5f, 1), 0.5f, 1);
            return;
        }
        if (kind != SEA && kind != SHORE && !(kind == LAND && top <= seaLevel)) return;
        float nx = 0f, nz = 0f;
        boolean edge = false;
        for (int[] d : N4) {
            int ax = x + d[0], az = z + d[1];
            if (!level.hasChunk(ax >> 4, az >> 4)) continue;   // unknown: as water
            int nTop = level.getHeight(Heightmap.Types.WORLD_SURFACE, ax, az) - 1;
            if (nTop >= top && !level.getFluidState(POS.set(ax, nTop, az)).is(FluidTags.WATER)) {
                edge = true;
                nx += d[0];
                nz += d[1];
            }
        }
        if (edge) s.addSeaEdge(cell, cx, cy, cz, nx, nz);
    }

    // ------------------------------------------------------------------
    // Distant shore
    // ------------------------------------------------------------------

    /**
     * Rings of points 24 to 160 blocks out, about 16 blocks apart: a sea point whose neighbour
     * 12 blocks nearer the player is not sea is shore facing the player. Keeps the nearest, the
     * mean bearing (weighted 1/d^2) and how much of the horizon (16 sectors) holds shore.
     */
    private static void farShore(double px, double pz) {
        float best = Float.POSITIVE_INFINITY;
        double sx = 0, sz = 0, bx = 0, bz = 0;
        boolean[] sectors = new boolean[16];
        for (int r = 24; r <= 160; r += 16) {
            int n = Math.max(8, (int) Math.round(2 * Math.PI * r / 16.0));
            for (int k = 0; k < n; k++) {
                double a = 2 * Math.PI * (k + 0.5 * (r / 16 % 2)) / n;
                double ux = Math.cos(a), uz = Math.sin(a);
                int x = (int) Math.floor(px + ux * r), z = (int) Math.floor(pz + uz * r);
                if (ClientWeather.waterKindAt(x, z) != SEA) continue;
                int ix = (int) Math.floor(px + ux * (r - 12)), iz = (int) Math.floor(pz + uz * (r - 12));
                if (ClientWeather.waterKindAt(ix, iz) == SEA) continue;
                double w = 1.0 / (r * (double) r);
                sx += ux * w;
                sz += uz * w;
                sectors[(int) Math.floor((a / (2 * Math.PI)) * 16) & 15] = true;
                if (r - 6 < best) {
                    best = r - 6;
                    bx = x;
                    bz = z;
                }
            }
        }
        farD = best;
        double len = Math.hypot(sx, sz);
        farDirX = len > 0 ? (float) (sx / len) : 0f;
        farDirZ = len > 0 ? (float) (sz / len) : 0f;
        int count = 0;
        for (boolean b : sectors) if (b) count++;
        farExtent = count / 16f;
        farX = bx;
        farZ = bz;
    }

    /** Distance (blocks) to the nearest distant shore, +inf if none. */
    public static float farDistance() {
        return farD;
    }

    public static float farDirX() {
        return farDirX;
    }

    public static float farDirZ() {
        return farDirZ;
    }

    /** Share of the horizon holding shore (0..1). */
    public static float farExtent() {
        return farExtent;
    }

    public static double farX() {
        return farX;
    }

    public static double farZ() {
        return farZ;
    }

    /** Mean ground height of the summaries within r blocks of (x, z); NaN if none. */
    public static float meanTop(double x, double z, double r) {
        double sum = 0, n = 0;
        for (ChunkSummary s : CACHE.values()) {
            for (int c = 0; c < ChunkSummary.CELLS; c++) {
                float cols = s.get(c, ChunkSummary.COLUMNS);
                if (cols <= 0f) continue;
                double dx = s.cellX(c) + 4 - x, dz = s.cellZ(c) + 4 - z;
                if (dx * dx + dz * dz > r * r) continue;
                sum += s.get(c, ChunkSummary.TOP_SUM);
                n += cols;
            }
        }
        return n > 0 ? (float) (sum / n) : Float.NaN;
    }
}
