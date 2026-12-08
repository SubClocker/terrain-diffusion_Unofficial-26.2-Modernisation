package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Collection;

/**
 * Finds what sounds around the player: each loaded chunk within {@link #R_SCAN} chunks is
 * summarised once ({@link ChunkSummary}: leaves, grass, loose sand, shores, rivers) and kept until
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
    private static final byte LAND = 0, SEA = 1, LAKE = 2, RIVER = 3, BANK = 4, SHORE = 5, WETLAND = 6;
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

    /** Reads columns of a chunk; false if the time budget ran out first. */
    private static boolean scan(ClientLevel level, ChunkSummary s, long t0) {
        int seaLevel = ClientWeather.seaLevel();
        boolean flowKnown = RiverWater.isActive();
        int x0 = s.cx << 4, z0 = s.cz << 4;
        while (s.nextColumn < 256) {
            int i = s.nextColumn++;
            int lx = i & 15, lz = i >> 4;
            column(level, s, ChunkSummary.cell(lx, lz), x0 + lx, z0 + lz, seaLevel, flowKnown);
            if ((i & 15) == 15 && System.nanoTime() - t0 > BUDGET_NS) return s.nextColumn >= 256;
        }
        return true;
    }

    private static void column(ClientLevel level, ChunkSummary s, int cell, int x, int z, int seaLevel, boolean flowKnown) {
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        if (top < level.getMinY()) return;
        int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        s.addTop(cell, ground);
        BlockState st = level.getBlockState(POS.set(x, top, z));
        double cx = x + 0.5, cz = z + 0.5;
        if (st.is(BlockTags.LEAVES)) {
            int t = 1;
            while (t < 8 && level.getBlockState(POS.set(x, top - t, z)).is(BlockTags.LEAVES)) t++;
            s.addLeaves(cell, cx, top + 1 - t / 2.0, cz, t, st.is(NEEDLE_LEAVES));
            return;
        }
        if (st.getFluidState().is(FluidTags.WATER)) {
            water(level, s, cell, x, z, top, st, seaLevel, flowKnown);
            return;
        }
        float g = grassWeight(st);
        if (g > 0f) {
            s.addGrass(cell, cx, top + 0.5, cz, g);
            return;
        }
        BlockState ground0 = st;
        if (!st.blocksMotion() && !st.isAir()) {   // a dead bush, a snow layer: the ground under it
            if (st.is(Blocks.SNOW)) {
                s.addSand(cell, cx, top + 0.5, cz, 2);
                return;
            }
            ground0 = level.getBlockState(POS.set(x, top - 1, z));
        }
        if (ground0.is(WindHazards.WIND_SAND)) s.addSand(cell, cx, top + 1.0, cz, 0);
        else if (ground0.is(WindHazards.WIND_DUST)) s.addSand(cell, cx, top + 1.0, cz, 1);
        else if (ground0.is(WindHazards.WIND_SNOW)) s.addSand(cell, cx, top + 1.0, cz, 2);
    }

    /** Weight of a plant swishing in the wind (0: not grass). */
    static float grassWeight(BlockState st) {
        if (st.is(Blocks.SHORT_GRASS) || st.is(Blocks.FERN) || st.is(Blocks.BUSH) || st.is(Blocks.SHORT_DRY_GRASS)) return 1f;
        if (st.is(Blocks.TALL_GRASS) || st.is(Blocks.LARGE_FERN) || st.is(Blocks.TALL_DRY_GRASS)) return 1.5f;
        if (st.is(Blocks.SUGAR_CANE) || st.is(Blocks.BAMBOO)) return 1.3f;
        if (st.is(BlockTags.CROPS)) return 1.2f;
        if (st.is(BlockTags.FLOWERS)) return 0.6f;
        return 0f;
    }

    private static void water(ClientLevel level, ChunkSummary s, int cell, int x, int z, int top, BlockState st, int seaLevel,
                              boolean flowKnown) {
        byte kind = ClientWeather.waterKindAt(x, z);
        int flow = flowKnown ? RiverWater.flowAt(x, z) : -1;
        boolean river;
        float strength = 0.5f;
        if (flow > 1) {
            river = true;
            strength = (flow & 0xff) / 255f;
        } else if (flow >= 0) {
            river = false;   // still water: a lake (or the sea)
        } else {
            river = kind == RIVER || kind == BANK;
        }
        boolean sea = !river && (kind == SEA || kind == SHORE || (kind == LAND && top <= seaLevel));
        // neighbours: land beside (an edge), water lower beside (rapids)
        float nx = 0f, nz = 0f;
        boolean edge = false, rapid = !st.getFluidState().isSource();
        for (int[] d : N4) {
            int ax = x + d[0], az = z + d[1];
            if (!level.hasChunk(ax >> 4, az >> 4)) continue;   // unknown: as water
            int nTop = level.getHeight(Heightmap.Types.WORLD_SURFACE, ax, az) - 1;
            BlockState ns = level.getBlockState(POS.set(ax, nTop, az));
            if (ns.getFluidState().is(FluidTags.WATER)) {
                if (nTop <= top - 1) rapid = true;
            } else if (nTop >= top) {
                edge = true;
                nx += d[0];
                nz += d[1];
            }
        }
        double cx = x + 0.5, cy = top + 1.0, cz = z + 0.5;
        if (river) {
            s.addRiver(cell, cx, cy, cz, strength, flow > 1, edge, rapid);
        } else if (edge) {
            if (sea) s.addSeaEdge(cell, cx, cy, cz, nx, nz);
            else s.addLakeEdge(cell, cx, cy, cz);
        }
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
