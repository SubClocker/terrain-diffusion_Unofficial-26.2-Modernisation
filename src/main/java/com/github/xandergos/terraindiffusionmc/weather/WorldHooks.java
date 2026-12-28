package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.AirOut;
import com.github.xandergos.terraindiffusionmc.weather.core.SnowIce;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.github.xandergos.terraindiffusionmc.weather.core.WaterKind;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.github.xandergos.terraindiffusionmc.world.RiverIce;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiomeMembership;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayDeque;

/**
 * The weather in the world's blocks (FINAL_ATMOSPHERE §7.6), server thread only. <b>Dormant</b> unless
 * {@code weather.physics=physical} with a physical regional view installed ({@link #live}): under the default
 * {@code legacy} every hook returns at once and vanilla runs as today.
 *
 * <ul>
 *   <li>{@link #tickPrecipitation} replaces vanilla's random precipitation tick of a column: still water freezes where
 *   {@code iceAt} says (through BiomeMixin's {@code shouldFreeze}), surface ice over natural water thaws where it does
 *   not, snow layers follow the snow depth ({@link SnowIce#targetLayers}, one layer per visit with
 *   {@link SnowIce#nextLayers}'s hysteresis), cauldrons fill as vanilla. When the chunk's stamp changes it also
 *   visits up to {@value #EXTRA_COLUMNS} more random columns of the chunk, so a field follows within game hours.</li>
 *   <li>Chunk-load reconciliation: loaded chunks are queued and brought straight to the weather's state, at most one
 *   chunk and {@value #BUDGET_NS} ns per tick ({@link #tick}), so January snow is gone when one returns in July.</li>
 * </ul>
 */
public final class WorldHooks {
    private WorldHooks() {}

    static final int EXTRA_COLUMNS = 8;
    static final long BUDGET_NS = 200_000;
    private static final int QUEUE_MAX = 4096;

    private static final ArrayDeque<Long> QUEUE = new ArrayDeque<>();
    private static final java.util.HashSet<Long> QUEUED = new java.util.HashSet<>();
    /** The chunk being reconciled across ticks, its next column and its weather. */
    private static long jobChunk = Long.MIN_VALUE;
    private static int jobColumn;
    private static AirOut jobAir;
    private static int jobStamp;
    /** Reconciliation figures for /td-weather selftest WH4: chunks done, columns changed, worst tick (ns). */
    private static long chunksDone, columnsChanged, worstTickNs;

    /** Registers the chunk-load queue (once, from {@link WeatherCommands#init()}). */
    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (live(level)) queue(chunk.getPos().pack());
        });
    }

    /** Whether the hooks act on this level now. */
    public static boolean live(Level level) {
        return level instanceof ServerLevel && WeatherService.governs(level) && WeatherService.onServerThread()
                && WeatherService.physical();
    }

    private static void queue(long chunk) {
        if (QUEUED.size() >= QUEUE_MAX || !QUEUED.add(chunk)) return;
        QUEUE.add(chunk);
    }

    /** Drops the queue (server stop, start). */
    static void reset() {
        QUEUE.clear();
        QUEUED.clear();
        jobChunk = Long.MIN_VALUE;
        jobAir = null;
    }

    // ------------------------------------------------------------------
    // Rules (pure, also used by the self-tests)
    // ------------------------------------------------------------------

    /** Vanilla's precipitation of a physics type (Thermo.NONE..HAIL): snow for SNOW, rain for the rest, NONE for none. */
    public static Biome.Precipitation precipitation(int type) {
        return type == Thermo.NONE ? Biome.Precipitation.NONE
                : type == Thermo.SNOW ? Biome.Precipitation.SNOW : Biome.Precipitation.RAIN;
    }

    /** Whether surface ice thaws: natural water under it (a water kind, or water below it) and no ice there by now. */
    public static boolean shouldThaw(boolean isIce, byte waterKind, boolean iceAtHere, boolean waterBelow) {
        if (!isIce || iceAtHere) return false;
        boolean natural = waterKind == WaterKind.LAKE.ordinal() || waterKind == WaterKind.SEA.ordinal()
                || waterKind == WaterKind.RIVER.ordinal() || waterBelow;
        return natural;
    }

    /** Whether it snows here for the layers (snow, or a mixed type that is mostly snow at a snow band). */
    static boolean snowing(AirOut o) {
        return o.precipRate > 0f && (o.precipType == Thermo.SNOW
                || o.precipType == Thermo.SLEET_FREEZING && o.snowFraction >= 0.5f);
    }

    // ------------------------------------------------------------------
    // Hooks
    // ------------------------------------------------------------------

    /**
     * Vanilla's {@code ServerLevel.tickPrecipitation(pos)} under the physics. Returns false (vanilla runs) when the
     * hooks are dormant.
     */
    public static boolean tickPrecipitation(ServerLevel level, BlockPos pos) {
        if (!live(level)) return false;
        BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos);
        AirOut o = WeatherService.surface(level, top.getX() + 0.5, top.getY() + 0.5, top.getZ() + 0.5);
        int max = level.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT);
        int target = max <= 0 ? 0 : SnowIce.targetLayers(o.snowDepthM, WeatherService.metresPerBlock(), Math.min(max, 8));
        column(level, top, o, target, false);
        // the cauldrons and other blocks that catch precipitation, as vanilla
        if (o.precipRate > 0.15f) {
            BlockPos below = top.below();
            Biome biome = level.getBiome(top).value();
            Biome.Precipitation p = biome.getPrecipitationAt(below, level.getSeaLevel());
            if (p != Biome.Precipitation.NONE) {
                BlockState b = level.getBlockState(below);
                b.getBlock().handlePrecipitation(b, level, below, p);
            }
        }
        // the chunk's state changed since the last visit: a few more columns now
        ChunkWeatherStamps stamps = ChunkWeatherStamps.of(level);
        long chunk = ChunkPos.pack(top.getX() >> 4, top.getZ() >> 4);
        int stamp = ChunkWeatherStamps.stamp(target, o.waterFrozen);
        if (stamps.get(chunk) != stamp) {
            stamps.put(chunk, stamp);
            int x0 = top.getX() & ~15, z0 = top.getZ() & ~15;
            for (int k = 0; k < EXTRA_COLUMNS; k++) {
                BlockPos p = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                        new BlockPos(x0 + level.getRandom().nextInt(16), 0, z0 + level.getRandom().nextInt(16)));
                column(level, p, o, target, false);
            }
        }
        return true;
    }

    /**
     * One column at its top (the block above the highest motion-blocking one): freeze or thaw the water under it, then
     * move the snow toward the target ({@code direct}: straight to it, for reconciliation). Returns whether a block
     * changed.
     */
    static boolean column(ServerLevel level, BlockPos top, AirOut o, int target, boolean direct) {
        boolean changed = false;
        BlockPos below = top.below();
        BlockState b = level.getBlockState(below);
        Biome biome = level.getBiome(top).value();
        if (!b.is(Blocks.ICE) && biome.shouldFreeze(level, below)) {   // BiomeMixin: iceAt under the physics
            level.setBlockAndUpdate(below, Blocks.ICE.defaultBlockState());
            changed = true;
        } else if (b.is(Blocks.ICE)) {
            boolean waterBelow = level.getFluidState(below.below()).is(FluidTags.WATER);
            if (!waterBelow) {
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    if (level.getFluidState(below.relative(d)).is(FluidTags.WATER)) {
                        waterBelow = true;
                        break;
                    }
                }
            }
            if (shouldThaw(true, o.waterKind, WeatherService.iceAt(below), waterBelow)
                    || waterBelow && TDBiomeMembership.contains(biome) && RiverIce.at(level, below) == RiverIce.State.STAYS_OPEN) {
                level.setBlockAndUpdate(below, Blocks.WATER.defaultBlockState());
                changed = true;
            }
        }
        // snow: the layer block is either at the top (thin snow does not block motion) or just below it
        BlockPos snowPos = top;
        BlockState t = level.getBlockState(top);
        if (!t.is(Blocks.SNOW) && b.is(Blocks.SNOW)) {
            snowPos = below;
            t = b;
        }
        int current = t.is(Blocks.SNOW) ? t.getValue(SnowLayerBlock.LAYERS) : 0;
        int next = direct ? target : SnowIce.nextLayers(current, target, snowing(o), o.tempC);
        if (next == current) return changed;
        if (next > current) {
            // no snow settles or grows on steep ground (as ServerLevelSnowSlopeMixin under the legacy weather)
            if (com.github.xandergos.terraindiffusionmc.worldgen.SnowSlope.tooSteepInWorld(level, snowPos)) return changed;
            if (current == 0) {
                if (!t.isAir() || !Blocks.SNOW.defaultBlockState().canSurvive(level, snowPos)) return changed;
            }
            BlockState s = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, Math.max(1, Math.min(8, next)));
            level.setBlockAndUpdate(snowPos, Block.pushEntitiesUp(t, s, level, snowPos));
            return true;
        }
        if (next <= 0) level.removeBlock(snowPos, false);
        else level.setBlockAndUpdate(snowPos, t.setValue(SnowLayerBlock.LAYERS, next));
        return true;
    }

    /**
     * Server tick (WeatherService.tick): reconciles queued chunks, at most one chunk and {@value #BUDGET_NS} ns per tick.
     */
    static void tick(ServerLevel level) {
        if (!live(level)) {
            if (!QUEUE.isEmpty() || jobChunk != Long.MIN_VALUE) reset();
            return;
        }
        long t0 = System.nanoTime();
        if (jobChunk == Long.MIN_VALUE) {
            Long next = QUEUE.poll();
            if (next == null) return;
            QUEUED.remove(next);
            int cx = ChunkPos.getX(next), cz = ChunkPos.getZ(next);
            if (!Loaded.at(level, cx << 4, cz << 4)) return;
            BlockPos centre = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos((cx << 4) + 8, 0, (cz << 4) + 8));
            AirOut o = WeatherService.surface(level, centre.getX() + 0.5, centre.getY() + 0.5, centre.getZ() + 0.5);
            int max = level.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT);
            int target = max <= 0 ? 0 : SnowIce.targetLayers(o.snowDepthM, WeatherService.metresPerBlock(), Math.min(max, 8));
            int stamp = ChunkWeatherStamps.stamp(target, o.waterFrozen);
            if (ChunkWeatherStamps.of(level).get(next) == stamp) return;   // already in this state
            jobChunk = next;
            jobColumn = 0;
            jobAir = o;
            jobStamp = stamp;
        }
        int cx = ChunkPos.getX(jobChunk), cz = ChunkPos.getZ(jobChunk);
        if (!Loaded.at(level, cx << 4, cz << 4)) {
            jobChunk = Long.MIN_VALUE;
            return;
        }
        int target = jobStamp >> 1;
        while (jobColumn < 256 && System.nanoTime() - t0 < BUDGET_NS) {
            int x = (cx << 4) + (jobColumn & 15), z = (cz << 4) + (jobColumn >> 4);
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(x, 0, z));
            if (column(level, top, jobAir, target, true)) columnsChanged++;
            jobColumn++;
        }
        if (jobColumn >= 256) {
            ChunkWeatherStamps.of(level).put(jobChunk, jobStamp);
            jobChunk = Long.MIN_VALUE;
            jobAir = null;
            chunksDone++;
        }
        worstTickNs = Math.max(worstTickNs, System.nanoTime() - t0);
    }

    /** {queued chunks, chunks done, columns changed, worst tick ns}. */
    static long[] stats() {
        return new long[]{QUEUE.size(), chunksDone, columnsChanged, worstTickNs};
    }
}
