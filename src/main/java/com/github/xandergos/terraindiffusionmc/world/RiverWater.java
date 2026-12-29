package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics;
import com.github.xandergos.terraindiffusionmc.hydro.WakeShelter;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * River water in the world: the fluid the generator fills river channels with, and the current
 * that carries swimmers, boats, items and mobs downstream.
 *
 * <p>The water level and current of every column come with the terrain tile (see
 * {@code RiverCarver}). The generator's fluid picker fills a river column with water from just
 * below its bed up to the river's surface; everywhere else the usual sea and deep-lava rules
 * apply. The current runs at the speed the river's hydraulics give it ({@link RiverHydraulics}) and
 * is applied after vanilla's own water push ({@link WaterDrag}), only from tiles at hand (those missing around a
 * player are made in the background, {@link RiverFlowSync}).
 * A client of another game's server gets the flow of the rivers around it from that server
 * ({@link RiverFlowSync}), as a player's movement is worked out by its own client.
 */
public final class RiverWater {
    /** Set while this game runs a Terrain Diffusion world. */
    private static volatile boolean active;

    private RiverWater() {
    }

    public static void setActive(boolean on) {
        active = on;
    }

    /** Whether this game runs a Terrain Diffusion world. */
    public static boolean isActive() {
        return active;
    }

    /** True for noise settings whose terrain comes from Terrain Diffusion. */
    public static boolean isTerrainDiffusion(NoiseGeneratorSettings settings) {
        DensityFunction f = settings.noiseRouter().finalDensity();
        if (f instanceof TerrainDiffusionDensityFunction) return true;
        boolean[] found = {false};
        try {
            f.mapAll(d -> {
                if (d instanceof TerrainDiffusionDensityFunction) found[0] = true;
                return d;
            });
        } catch (RuntimeException ignored) {
            return false;
        }
        return found[0];
    }

    // ------------------------------------------------------------------
    // Fluid picker
    // ------------------------------------------------------------------

    private static final class LastTile {
        int x0 = Integer.MIN_VALUE, z0 = Integer.MIN_VALUE;
        long stamp;
        HeightmapData data;
    }

    private static final ThreadLocal<LastTile> LAST = ThreadLocal.withInitial(LastTile::new);
    private static final ThreadLocal<LastTile> LAST_CHANNEL = ThreadLocal.withInitial(LastTile::new);

    private static HeightmapData tile(int x, int z, LastTile t, boolean generate) {
        int size = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(size);
        int x0 = (x >> shift) << shift, z0 = (z >> shift) << shift;
        long stamp = LocalTerrainProvider.cacheStamp();
        if (t.x0 == x0 && t.z0 == z0 && t.stamp == stamp && t.data != null) return t.data;
        HeightmapData d = generate
                ? LocalTerrainProvider.getInstance().fetchHeightmap(z0, x0, z0 + size, x0 + size)
                : LocalTerrainProvider.peekTile(x, z);
        t.x0 = x0;
        t.z0 = z0;
        t.stamp = stamp;
        t.data = d;
        return d;
    }

    /** The water level of a river or lake in column (x, z), {@link Integer#MIN_VALUE} where there is none. */
    public static int surface(int x, int z) {
        LastTile t = LAST.get();
        HeightmapData d = tile(x, z, t, true);
        if (d == null || d.water == null) return Integer.MIN_VALUE;
        short w = d.water[z - t.z0][x - t.x0];
        return w == HeightmapData.NO_WATER ? Integer.MIN_VALUE : HeightConverter.convertToMinecraftHeight(w);
    }

    /** Wraps a generator's fluid picker so river channels fill with water up to the river's surface. */
    public static Aquifer.FluidPicker wrap(Aquifer.FluidPicker base, BlockState water) {
        return (x, y, z) -> {
            LastTile t = LAST.get();
            HeightmapData d = tile(x, z, t, true);
            if (d != null && d.water != null) {
                int lx = x - t.x0, lz = z - t.z0;
                short w = d.water[lz][lx];
                if (w != HeightmapData.NO_WATER) {
                    int level = HeightConverter.convertToMinecraftHeight(w);
                    int ground = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]);
                    // only the channel itself: caves far below the bed keep the usual fluids
                    if (y < level && y >= ground - 2) return new Aquifer.FluidStatus(level, water);
                    // waterfalls: a curtain over a drop of two blocks or more (identity when off)
                    if (y >= level && WorldFalls.falls()) {
                        BlockState c = RiverCurtain.at(x, y, z, level, water);
                        if (c != null) return new Aquifer.FluidStatus(y + 1, c);
                    }
                }
            }
            return base.computeFluid(x, y, z);
        };
    }

    /**
     * Whether column (x, z) lies in a river's channel, in a world since terrain version 4: under
     * running water or on a bar standing out of it (not in a lake, whose shallows keep their
     * trees). Always false in older worlds.
     */
    public static boolean inChannel(int x, int z) {
        if (!WorldTerrain.riverHierarchy()) return false;
        LastTile t = LAST_CHANNEL.get();
        HeightmapData d = tile(x, z, t, true);
        if (d == null || d.water == null || d.flow == null) return false;
        int lx = x - t.x0, lz = z - t.z0;
        int f = d.flow[lz][lx] & 0xffff;
        if (d.water[lz][lx] != HeightmapData.NO_WATER) return (f & 0xff) != 0;   // still water: a lake
        return f == 1;   // RiverCarver.BAR
    }

    private static final ThreadLocal<LastTile> LAST_PEEK = ThreadLocal.withInitial(LastTile::new);

    /**
     * The river flow of a column for the client's ambient sounds: {@code angle << 8 | strength}
     * (strength 1..255; 0 still water, a lake; 1 a bar), or -1 where there is no river or lake
     * water or the tile is not at hand. Only looks at tiles already generated (never generates),
     * so it answers only while this game runs the world itself (single player).
     */
    public static int flowAt(int x, int z) {
        if (!active) return -1;
        LastTile t = LAST_PEEK.get();
        HeightmapData d = tile(x, z, t, false);
        if (d == null || d.water == null || d.flow == null) return -1;
        int lx = x - t.x0, lz = z - t.z0;
        if (d.water[lz][lx] == HeightmapData.NO_WATER) return -1;
        return d.flow[lz][lx] & 0xffff;
    }

    // ------------------------------------------------------------------
    // Current
    // ------------------------------------------------------------------

    private static final ThreadLocal<LastTile> LAST_ENTITY = ThreadLocal.withInitial(LastTile::new);

    /** The water of one column of a river: where it goes, how fast, and between which heights. */
    public static final class Flow {
        /** Direction (unit, x east, z south) and speed averaged over the depth (real m/s) at the river's mean flow. */
        public float dx, dz, speed;
        /** The water's surface and the bed (block y), the surface a block's full height above its last water block's floor. */
        public int level, ground;
        /** The discharge over the mean now, after rain (1: none). */
        public float flood = 1f;

        /** The speed now (m/s), with the flood. */
        public float now() {
            return speed * RiverHydraulics.floodSpeed(flood);
        }
    }

    /**
     * The river's flow in column (x, z) into {@code out}; false where no river runs (a lake is still) or nothing is
     * known of it. From the terrain's tiles while this game runs the world, else from what the server sent
     * ({@link RiverFlowPayload}). Never generates a tile.
     */
    public static boolean flow(int x, int z, Flow out) {
        if (!active) return RiverFlowSync.remoteFlow(x, z, out);
        LastTile t = LAST_ENTITY.get();
        HeightmapData d = tile(x, z, t, false);
        if (d == null || d.water == null || d.flow == null || d.speed == null) return false;
        int lx = x - t.x0, lz = z - t.z0;
        short w = d.water[lz][lx];
        if (w == HeightmapData.NO_WATER) return false;
        int f = d.flow[lz][lx] & 0xffff;
        float v = RiverHydraulics.speed(d.speed[lz][lx]);
        if ((f & 0xff) == 0 || v <= 0f) return false;   // still water (a lake)
        double angle = (f >>> 8) / 256.0 * 2.0 * Math.PI;
        out.dx = (float) Math.cos(angle);
        out.dz = (float) Math.sin(angle);
        out.speed = v;
        out.level = HeightConverter.convertToMinecraftHeight(w);
        out.ground = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]);
        out.flood = 1f;
        return true;
    }

    private static final ThreadLocal<LastTile> LAST_ICE = ThreadLocal.withInitial(LastTile::new);

    /**
     * The speed (m/s) at mean flow of the river in column (x, z): 0 where none runs (land, a lake, the sea), NaN where
     * the terrain's tile is not at hand. {@code out}, where given and a river runs, gets its surface and bed.
     *
     * @param generate whether the tile may be made (worldgen threads only)
     */
    static float lookAt(int x, int z, Flow out, boolean generate) {
        LastTile t = LAST_ICE.get();
        HeightmapData d = tile(x, z, t, generate);
        if (d == null) return Float.NaN;
        if (d.water == null || d.flow == null || d.speed == null) return 0f;
        int lx = x - t.x0, lz = z - t.z0;
        short w = d.water[lz][lx];
        if (w == HeightmapData.NO_WATER || (d.flow[lz][lx] & 0xff) == 0) return 0f;
        if (out != null) {
            out.level = HeightConverter.convertToMinecraftHeight(w);
            out.ground = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]);
        }
        return RiverHydraulics.speed(d.speed[lz][lx]);
    }

    /** Discharge over the mean at a place after the rain there. */
    static float flood(Level level, double x, double z) {
        // (the width that sets how flashy a stream is: about the middle of the range; the tile does not hold it)
        return RiverHydraulics.floodRatio(com.github.xandergos.terraindiffusionmc.weather.WeatherService.recentRain(level, x, z), 40f);
    }

    private static final ThreadLocal<Flow> FLOW = ThreadLocal.withInitial(Flow::new), LIP = ThreadLocal.withInitial(Flow::new);

    /** Called after vanilla's water push of an entity that is in water and pushed by fluids. */
    public static void applyCurrent(Entity e) {
        if (!active && !RiverFlowSync.hasRemote() || e.level().dimension() != Level.OVERWORLD) return;
        float strength = active ? TerrainDiffusionConfig.riverCurrent() : RiverFlowSync.remoteStrength();
        if (strength <= 0f) return;
        Flow f = FLOW.get();
        if (!flow((int) Math.floor(e.getX()), (int) Math.floor(e.getZ()), f)) return;
        // only near the river's surface, not in a cave pool beneath it
        if (e.getY() > f.level + 1 || e.getY() < f.ground - 3) return;
        f.flood = active ? flood(e.level(), e.getX(), e.getZ()) : RiverFlowSync.remoteFlood();
        double deep = Math.max(1.0, f.level - f.ground), slack = shelter(e, f, deep);
        WaterDrag.push(e, f.dx, f.dz, f.now() * strength * (1 - slack), deep, e.getY() - f.ground);
    }

    /** How much of the current is missing at an entity in the lee of a rock, a pier or whatever stands in the river. */
    private static double shelter(Entity e, Flow f, double deep) {
        Level level = e.level();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        int x = (int) Math.floor(e.getX()), z = (int) Math.floor(e.getZ()), top = Integer.MIN_VALUE;
        // the block that holds the water's surface here
        for (int y = f.level + 1; y >= f.level - 2 && top == Integer.MIN_VALUE; y--) {
            if (level.getFluidState(at.set(x, y, z)).is(FluidTags.WATER)) top = y;
        }
        if (top == Integer.MIN_VALUE) return 0;
        int y = top;
        Flow up = LIP.get();
        return WakeShelter.slack(e.getX(), e.getZ(), f.dx, f.dz, deep, (bx, bz, box) -> {
            BlockState b = level.getBlockState(at.set(bx, y, bz));
            if (b.isAir() || b.is(Blocks.WATER)) return false;
            VoxelShape s = b.getCollisionShape(level, at);
            if (s.isEmpty()) return false;
            AABB q = s.bounds();
            // (the top of the water runs over what lies deeper than half a block)
            if (q.maxY < 0.45) return false;
            // the lip of a step: the river, which runs higher there, comes over it, so it stands in nobody's way
            if (flow(bx, bz, up) && up.level > f.level
                    && level.getFluidState(at.set(bx, up.level - 1, bz)).is(FluidTags.WATER)) return false;
            box[0] = q.minX;
            box[1] = q.maxX;
            box[2] = q.minZ;
            box[3] = q.maxZ;
            return true;
        });
    }
}
