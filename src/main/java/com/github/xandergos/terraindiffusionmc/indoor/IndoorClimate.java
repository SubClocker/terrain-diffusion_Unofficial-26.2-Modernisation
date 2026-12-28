package com.github.xandergos.terraindiffusionmc.indoor;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomPhysics;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomScanner;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomShell;
import com.github.xandergos.terraindiffusionmc.indoor.core.ThermalProps;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Indoor temperature: the temperature of the room around a block, from its walls' insulation and leaks, the heat inside
 * (furnaces, fires, lava, torches, players and animals), the sun through its glass, the ground under it and the rooms
 * beyond its shared walls and floors, with the room's thermal mass slowing every change (see the wiki page
 * Indoor-Temperature).
 *
 * <p>Server thread of a Terrain Diffusion overworld with regional weather, on demand only: players once a second (the
 * HUD, spread over the second) and crops when they grow. Rooms are cached; a block change that matters thermally (the
 * {@code LevelChunk} mixin) or ten minutes make a room be measured again, and unused rooms are forgotten after five
 * minutes. A room's temperature outlives its room for a game day: a wall broken and mended, a room merged with another
 * or a room forgotten for a while takes up the heat it had, cooled toward the outdoor air while it was open. Nothing
 * runs in world generation, on the client or with no players about.
 *
 * <p>Cooling: ice and snow standing in a warm room take up heat as they melt, water and wet blocks as they evaporate
 * (down to the wet bulb of the room's air, as far as its air exchange carries the moisture off), open doors flush the
 * room toward the outdoor air both ways. The heat each melting block takes up is booked ({@link IndoorMeltData}) and
 * the block changes (ice into water, a snow layer less, a cauldron level less) once it reaches the block's budget, a
 * few blocks a tick, after a check of the live block (the game's own melting by light may have been first).
 */
public final class IndoorClimate {
    private IndoorClimate() {
    }

    /**
     * The room at a block.
     *
     * @param tempC       the room's air temperature now (degC)
     * @param steadyC     where it is heading with the heat and weather as they are now (degC)
     * @param dayMeanC    the room's mean over the day (degC; growth of crops)
     * @param outdoorC    the outdoor air (degC)
     * @param tauHours    how slowly the room follows (game hours to 63 % of a change)
     * @param conductance heat loss per degree to the outdoor air, the ground and the air beyond partitions (W/K)
     * @param sourcesW    heat of blocks inside (W)
     * @param solarW      sunlight through glass (W)
     * @param entitiesW   heat of players and animals (W)
     * @param cells       air blocks of the room
     * @param glass       whether it has glass (a greenhouse)
     * @param roomId      a key of the room (its smallest packed cell)
     * @param draught     the share of the outdoor wind felt inside (0..1: about 0.015 in a tight room, more through open
     *                    doors, windows and gaps)
     * @param toRooms     the part of {@code conductance} through walls and floors shared with other rooms (W/K)
     * @param meltW       heat taken up by cold blocks (melting ice and snow, other mods' cold blocks) now (W)
     * @param evapW       heat taken up by evaporating water now (W)
     * @param coldW       heat taken up by fixed coolers (blocks with negative heat; W, >= 0)
     * @param melting     blocks being used up now (melting, drying out)
     * @param nextMeltHours game hours until the next of them changes (NaN: none)
     * @param wetBulbC    wet bulb of the room's air, the floor of evaporative cooling (degC; NaN: nothing wet)
     * @param vapourKPa   the room air's vapour pressure with what it evaporates (kPa; NaN: nothing wet, the outdoor
     *                    air's)
     * @param vents       open openings (an open roof hatch 1, a door or gate in a wall 1/2)
     * @param ventW       heat the open openings carry out (W; negative: warmer outdoor air let in)
     */
    public record Reading(float tempC, float steadyC, float dayMeanC, float outdoorC, float tauHours,
                          float conductance, float sourcesW, float solarW, float entitiesW, int cells, boolean glass,
                          long roomId, float draught, float toRooms, float meltW, float evapW, float coldW, int melting,
                          float nextMeltHours, float wetBulbC, float vapourKPa, float vents, float ventW) {
        /** Heat taken up by everything that cools the room (W). */
        public float coolingW() {
            return meltW + evapW + coldW;
        }
    }

    /** Rooms kept at most, and their air blocks together; ticks an unused room is kept; ticks before a rescan anyway. */
    static final int MAX_ROOMS = 1024, MAX_CELLS = 1 << 18, UNUSED_TTL = 6000, RESCAN_TTL = 12000;
    /** Ticks an "outdoors" answer is kept (unless a block nearby changes); ticks between entity counts. */
    static final int OUTDOOR_TTL = 200, ENTITY_TTL = 100;
    /** A crop's query reuses a room changed since its scan for this many ticks (players' queries rescan at once). */
    static final int CROP_RESCAN_MIN = 40;
    /** Ticks a room's temperature is kept after its room is gone; a room whose sections changed this recently is new. */
    static final int GHOST_TTL = 24000, NEW_BUILD = 1200;
    /** Ticks a player's reading is kept (each player is measured once a second, at its own tick of the second). */
    static final int PLAYER_TTL = 30;
    /**
     * Rooms behind partitions: scans at most per measured room and measurement (unknown neighbours beyond it count as
     * a buffer this time), ticks between updates of a neighbour room on behalf of the room next to it, ticks before a
     * partition whose far side could not be found (unloaded) is scanned again.
     */
    static final int NEIGHBOUR_SCANS = 2, NEIGHBOUR_REFRESH = 20, NEIGHBOUR_RETRY = 200;
    /** What lies beyond a partition group: not known (a buffer), the outdoor air, a room, a big space underground. */
    private static final byte P_UNKNOWN = 0, P_OUTDOOR = 1, P_ROOM = 2, P_CAVE = 3;
    /** A space too big to be a room is a cave at the ground's temperature this many blocks below the surface or more. */
    static final float CAVE_DEPTH = 2f;

    /** A room's temperature after the room is gone (a wall broken, rooms merged, the room forgotten). */
    private static final class Ghost {
        final float t, c, tauS;
        final long tick;
        final int size;
        /** Its day's history ({@link Room#history}). */
        final RoomPhysics.DayBins history;
        boolean open;
        long openTick;

        Ghost(float t, long tick, float c, int size, float tauS, RoomPhysics.DayBins history) {
            this.t = t;
            this.tick = tick;
            this.c = c;
            this.size = size;
            this.tauS = tauS;
            this.history = history;
        }
    }

    /** A share of an earlier room's heat a new room takes up. */
    private record Carry(float t, long tick, double weight, boolean open, float tauS, RoomPhysics.DayBins history) {
    }

    private static final class Room {
        final RoomShell shell;
        final SectionStamps.Watch watch;
        final long scanTick;
        float t = Float.NaN;
        long lastTick, lastQuery, entTick = Long.MIN_VALUE / 2;
        float qEnt;
        Reading last;
        /** {@link #last} came from the room's own measurement (not from an update on a neighbour's behalf). */
        boolean lastPrimary;
        float azimuth;
        long azTick = Long.MIN_VALUE / 2;
        List<Carry> carry;
        boolean newBuild;
        /** The room's temperature over the last game day (hourly bins). */
        RoomPhysics.DayBins history = new RoomPhysics.DayBins();
        /** Cooling blocks being used up, and seconds until the next changes (+Inf: none). */
        int melting;
        double nextMeltS = Double.POSITIVE_INFINITY;
        /**
         * Per partition group: what lies beyond ({@link #P_UNKNOWN}...), the temperature there for the physics (NaN:
         * outdoors), the tick before which it is not scanned again.
         */
        final byte[] partKind;
        final float[] tPart;
        final long[] partRetry;

        Room(RoomShell shell, long tick) {
            this.shell = shell;
            this.scanTick = tick;
            int n = shell.partCells.length;
            this.partKind = new byte[n];
            this.tPart = new float[n];
            this.partRetry = new long[n];
            java.util.Arrays.fill(tPart, Float.NaN);
            this.watch = new SectionStamps.Watch(shell.minX, shell.minY, shell.minZ, shell.maxX, shell.maxY, shell.maxZ, 3);
        }

        boolean valid(long tick) {
            return tick >= scanTick && tick - scanTick < RESCAN_TTL && watch.unchanged();
        }
    }

    /** An "outdoors" verdict, shared by every cell its search went through. */
    private record Verdict(RoomScanner.Outdoors why, long tick, SectionStamps.Watch watch) {
        boolean valid(long now) {
            return now >= tick && now - tick < OUTDOOR_TTL && watch.unchanged();
        }
    }

    private record PlayerEntry(Reading reading, long tick) {
    }

    private static final Long2ObjectOpenHashMap<Room> BY_CELL = new Long2ObjectOpenHashMap<>();
    private static final List<Room> ROOMS = new ArrayList<>();
    private static final Long2ObjectOpenHashMap<Verdict> OUTDOOR = new Long2ObjectOpenHashMap<>();
    private static final Long2ObjectOpenHashMap<Ghost> GHOSTS = new Long2ObjectOpenHashMap<>();
    private static final Map<UUID, PlayerEntry> PLAYERS = new HashMap<>();
    private static final RoomScanner SCANNER = new RoomScanner();
    private static final LevelThermalGrid GRID = new LevelThermalGrid();
    private static final float[] GROUND = new float[RoomShell.BIN_DEPTH.length];
    private static RoomScanner.Outdoors lastOutdoors;
    private static int totalCells;
    /** Cooling blocks whose budget is used up, to change in the server tick (at most {@link #MELTS_PER_TICK}). */
    private static final LongArrayFIFOQueue MELT_QUEUE = new LongArrayFIFOQueue();
    private static final LongOpenHashSet MELT_QUEUED = new LongOpenHashSet();
    static final int MELTS_PER_TICK = 8;

    /** Registers the table builds, the cache cleanup and the per-tick work. Called once at mod init. */
    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            InsulationTable.build();
            clear();
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((s, rm, ok) -> {
            InsulationTable.build();
            clear();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> clear());
        ServerTickEvents.END_SERVER_TICK.register(IndoorClimate::tick);
    }

    /** The options of rooms were changed (server thread): the table of blocks holds some of them. */
    public static void rebuild() {
        if (InsulationTable.props() == null) return;   // no world yet: made when one starts
        InsulationTable.build();
        clear();
    }

    /** Forgets every room (server thread). */
    public static void clear() {
        BY_CELL.clear();
        BY_CELL.trim();
        ROOMS.clear();
        OUTDOOR.clear();
        OUTDOOR.trim();
        GHOSTS.clear();
        GHOSTS.trim();
        PLAYERS.clear();
        MELT_QUEUE.clear();
        MELT_QUEUED.clear();
        totalCells = 0;
        lastOutdoors = null;
    }

    private static void tick(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (level == null) return;
        long tick = level.getGameTime();
        // each player once a second, at a tick of its own: their scans do not all land in one tick
        if (!level.players().isEmpty() && applies(level)) {
            int phase = (int) Math.floorMod(tick, 20L);
            for (ServerPlayer p : level.players()) {
                if (Math.floorMod(p.getId(), 20) == phase) PLAYERS.put(p.getUUID(), new PlayerEntry(measure(p), tick));
            }
        }
        if (!MELT_QUEUE.isEmpty()) applyMelts(level, tick);
        if (tick % 1200 != 0) return;
        if (applies(level)) IndoorMeltData.of(level).prune(level, tick);
        PLAYERS.values().removeIf(e -> tick - e.tick() > 1200 || tick < e.tick());
        for (int i = ROOMS.size() - 1; i >= 0; i--) {
            Room r = ROOMS.get(i);
            if (tick - r.lastQuery > UNUSED_TTL || tick < r.lastQuery) remove(r);
        }
        if (!GHOSTS.isEmpty()) {
            GHOSTS.values().removeIf(g -> tick - g.tick > GHOST_TTL || tick < g.tick);
            if (GHOSTS.isEmpty()) GHOSTS.trim();
        }
        OUTDOOR.values().removeIf(v -> !v.valid(tick));
        if (OUTDOOR.isEmpty()) OUTDOOR.trim();
        if (ROOMS.isEmpty()) BY_CELL.trim();
    }

    // ------------------------------------------------------------------
    // The API
    // ------------------------------------------------------------------

    /** Whether indoor temperature runs in this level now (and this is its server thread). */
    public static boolean applies(Level level) {
        if (!(level instanceof ServerLevel sl) || level.dimension() != Level.OVERWORLD) return false;
        if (!TerrainDiffusionConfig.indoorEnabled() || !WeatherService.isActive() || InsulationTable.props() == null) {
            return false;
        }
        MinecraftServer s = sl.getServer();
        return s != null && s.isSameThread();
    }

    /** The room's temperature at a block (degC), or NaN outdoors (or where indoor temperature does not run). */
    public static float temperatureAt(ServerLevel level, BlockPos pos) {
        Reading r = readingAt(level, pos, false);
        return r != null ? r.tempC() : Float.NaN;
    }

    /** The room's temperature where a player is (degC), or NaN outdoors. */
    public static float forPlayer(ServerPlayer p) {
        Reading r = readingForPlayer(p);
        return r != null ? r.tempC() : Float.NaN;
    }

    /**
     * The share of the outdoor wind felt at an eye position (0..1) when it is in a room, or NaN outdoors: the draught
     * of the room's leaks and openings ({@link Reading#draught}). Server thread.
     */
    public static float draughtAt(ServerLevel level, double x, double eyeY, double z) {
        if (!applies(level)) return Float.NaN;
        ThermalProps props = InsulationTable.props();
        BlockPos eye = BlockPos.containing(x, eyeY, z);
        if (!Loaded.at(level, eye)) return Float.NaN;
        BlockPos at = props.passable(Block.getId(level.getBlockState(eye))) ? eye : eye.below();
        Reading r = readingAt(level, at, false);
        return r != null ? r.draught() : Float.NaN;
    }

    /**
     * The room where a player is, or null outdoors (measured at most a second ago; counts the players and animals in
     * it). The feet's block; the eyes' when the feet are in a block; in a doorway the room on either side.
     */
    public static Reading readingForPlayer(ServerPlayer p) {
        if (!(p.level() instanceof ServerLevel level) || !applies(level)) return null;
        long tick = level.getGameTime();
        PlayerEntry e = PLAYERS.get(p.getUUID());
        if (e != null && tick >= e.tick() && tick - e.tick() < PLAYER_TTL) return e.reading();
        Reading r = measure(p);
        PLAYERS.put(p.getUUID(), new PlayerEntry(r, tick));
        return r;
    }

    /** {@link #readingForPlayer} measured now (commands: {@link #lastOutdoors()} then says why it is outdoors). */
    public static Reading readingForPlayerNow(ServerPlayer p) {
        Reading r = measure(p);
        if (p.level() instanceof ServerLevel level) PLAYERS.put(p.getUUID(), new PlayerEntry(r, level.getGameTime()));
        return r;
    }

    private static Reading measure(ServerPlayer p) {
        if (!(p.level() instanceof ServerLevel level) || !applies(level)) return null;
        ThermalProps props = InsulationTable.props();
        BlockPos feet = p.blockPosition();
        if (!Loaded.at(level, feet)) return null;
        if (props.passable(Block.getId(level.getBlockState(feet)))) return readingAt(level, feet, true);
        BlockPos eye = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
        if (props.passable(Block.getId(level.getBlockState(eye)))) return readingAt(level, eye, true);
        // in a doorway (both halves are the door): the room on either side of it
        RoomScanner.Outdoors why = RoomScanner.Outdoors.NOT_PASSABLE;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos n = feet.relative(d);
            if (!Loaded.at(level, n) || !props.passable(Block.getId(level.getBlockState(n)))) continue;
            Reading r = readingAt(level, n, true);
            if (r != null) return r;
            if (lastOutdoors != null) why = lastOutdoors;
        }
        lastOutdoors = why;
        return null;
    }

    /**
     * Everything about the room at a block, or null outdoors (then {@link #lastOutdoors()} says why).
     *
     * @param entities count the players and animals in the room (players' queries; crops reuse the last count)
     */
    public static Reading readingAt(ServerLevel level, BlockPos pos, boolean entities) {
        if (!applies(level)) return null;
        lastOutdoors = null;
        long tick = level.getGameTime();
        Room r = room(level, pos.getX(), pos.getY(), pos.getZ(), tick, entities);
        if (r == null) return null;
        r.lastQuery = tick;
        if (entities && TerrainDiffusionConfig.indoorEntities() && tick - r.entTick >= ENTITY_TTL) {
            r.qEnt = entityHeat(level, r.shell);
            r.entTick = tick;
        }
        if (r.last != null && r.lastTick == tick && r.lastPrimary) return r.last;
        RoomScanner.Outdoors why = lastOutdoors;
        Reading out = update(level, r, tick, true);
        lastOutdoors = why;
        return out;
    }

    /**
     * Brings a room up to now. The room asked about ({@code primary}) also finds the rooms beyond its partitions
     * (scanning at most {@link #NEIGHBOUR_SCANS} of them) and brings them up to date one level deep; a neighbour room
     * updated on its behalf only looks up what lies beyond its own partitions. Each side takes the other's last
     * temperature, so the pair converges over the updates without recursion.
     */
    private static Reading update(ServerLevel level, Room r, long tick, boolean primary) {
        RoomShell s = r.shell;
        BlockPos rep = new BlockPos(s.repX, s.repY, s.repZ);
        WeatherService.Air air = WeatherService.airLite(level, s.repX + 0.5, s.repY + 0.5, s.repZ + 0.5);
        float tOut = air.tempC();
        if (Float.isNaN(tOut)) tOut = WeatherService.temperatureAt(rep);
        if (Float.isNaN(tOut)) return null;
        // first the partitions: a neighbour's update reuses the shared buffers below
        if (!partitions(level, r, tick, tOut, primary)) {
            // a neighbour's scan took this room in (a way between them opened out of its sight): the room it is part of
            Room cur = BY_CELL.get(s.cells[0]);
            if (cur != null && cur != r) {
                cur.lastQuery = tick;
                cur.qEnt = r.qEnt;
                cur.entTick = r.entTick;
                return update(level, cur, tick, false);
            }
        }
        float tOutMean = WeatherService.dayMeanTemperatureAt(rep);
        BlockPos surface = new BlockPos(s.repX, s.ysurf, s.repZ);
        for (int k = 0; k < GROUND.length; k++) {
            GROUND[k] = s.gBins[k] > 0f ? WeatherService.groundTemperatureAt(surface, RoomShell.BIN_DEPTH[k]) : Float.NaN;
            if (Float.isNaN(GROUND[k]) && !Float.isNaN(tOutMean)) GROUND[k] = tOutMean;
        }
        RoomPhysics.Sun sun = RoomPhysics.Sun.NIGHT;
        if (s.hasGlass() && air.sunAltitudeDeg() > 0f) {
            if (s.hasSideGlass() && tick - r.azTick >= 200) {
                r.azimuth = WeatherService.sunAzimuthDeg(level, s.repX + 0.5, s.repZ + 0.5);
                r.azTick = tick;
            }
            sun = new RoomPhysics.Sun(air.sunAltitudeDeg(), r.azimuth, air.directBeam(), air.diffuse());
        }
        float qEnt = tick - r.entTick < 6 * ENTITY_TTL ? r.qEnt : 0f;
        // what is not known beyond a partition is a buffer halfway between the outdoor air and this room's balance with
        // every partition facing outdoors (a fixed estimate: it does not follow the room's own temperature)
        float buffer = Float.NaN;
        float toRooms = 0f;
        for (int i = 0; i < r.partKind.length; i++) {
            if (r.partKind[i] == P_UNKNOWN) {
                if (Float.isNaN(buffer)) buffer = 0.5f * (tOut + RoomPhysics.balance(s, tOut, GROUND, sun, qEnt).steadyC());
                r.tPart[i] = buffer;
            } else if (r.partKind[i] == P_ROOM) {
                toRooms += s.partU[i] + s.partInfil[i];
            }
        }
        // cooling: the cold blocks' sinks and the evaporation sink at the wet bulb of the room's air (its last
        // temperature, the outdoor air's moisture)
        float[] vents = RoomPhysics.vents(s, r.tPart);
        double eOut = vapour(air, tOut);
        RoomPhysics.Sink evap = RoomPhysics.Sink.NONE;
        if (s.wetArea > 0f) {
            evap = RoomPhysics.evaporation(s, r.tPart, vents, Float.isNaN(r.t) ? tOut : r.t, tOut, eOut, s.wetArea);
        }
        RoomPhysics.Sinks sinks = s.sinkG.length > 0 || evap.g() > 0f
                ? RoomPhysics.with(s.sinkT, s.sinkG, evap) : RoomPhysics.Sinks.NONE;
        RoomPhysics.Balance b = RoomPhysics.balance(s, tOut, GROUND, sun, qEnt, r.tPart, sinks);
        float t0 = r.t;
        double dt = Math.max(0, tick - r.lastTick) * RoomPhysics.TICK_SECONDS;
        if (Float.isNaN(r.t)) {
            r.t = start(r, s, b, tOut, sun, tick, sinks);
        } else {
            r.t = RoomPhysics.relax(r.t, b.steadyC(), b.tauSeconds(), dt);
        }
        // the mean over this step (exact for the relaxation), into the room's history of the day
        double tBar = Float.isNaN(t0) ? r.t : RoomPhysics.meanOver(t0, b.steadyC(), b.tauSeconds(), dt);
        if (!Float.isNaN(t0) && tick > r.lastTick) r.history.add(r.lastTick, tick, tBar);
        r.lastTick = tick;
        if (s.coolCells.length > 0 && TerrainDiffusionConfig.indoorMelting()) {
            melt(level, r, tBar, dt, evap, tick);
        } else {
            r.melting = 0;
            r.nextMeltS = Double.POSITIVE_INFINITY;
        }
        float mean = RoomPhysics.dayMean(r.t, tOut, tOutMean, s, b.tauSeconds(), r.tPart, b.ventK(),
                RoomPhysics.sinkConductance(sinks, b.steadyC()));
        double histSec = r.history.seconds();
        if (histSec > 0 && !Float.isNaN(tOutMean)) {
            // what the room has actually done over the last day (open by night, shut by day) as it builds up: the
            // estimate from now (the outdoor swing's share, damped by the thermal mass) only fills the rest of the day
            double w = Math.min(1.0, histSec / RoomPhysics.DAY_SECONDS);
            mean = (float) (w * r.history.mean() + (1 - w) * mean);
        }
        double tNow = r.t;
        float meltW = (float) RoomPhysics.sinkPower(new RoomPhysics.Sinks(s.sinkT, s.sinkG), tNow);
        float evapW = evap.g() > 0f ? (float) (evap.g() * Math.max(0.0, tNow - evap.t())) : 0f;
        float vapourKPa = Float.NaN;
        if (s.wetArea > 0f) {
            double gv = RoomPhysics.exchange(s, r.tPart, RoomPhysics.ventConductance(vents[0], vents[1], tNow - tOut));
            vapourKPa = (float) RoomPhysics.roomVapour(eOut, evapW, gv, tNow);
        }
        double x = tNow - tOut;
        float ventW = (float) (RoomPhysics.ventConductance(vents[0], vents[1], x) * x);
        r.last = new Reading(r.t, b.steadyC(), mean, tOut, (float) (b.tauSeconds() / 3600.0), b.conductance(),
                b.sourcesW(), b.solarW(), qEnt, s.size(), s.hasGlass(), s.id, RoomPhysics.draught(s, r.tPart), toRooms,
                meltW, evapW, -b.qColdW(), r.melting,
                Double.isInfinite(r.nextMeltS) ? Float.NaN : (float) (r.nextMeltS / 3600.0),
                evap.g() > 0f ? evap.t() : Float.NaN, vapourKPa, vents[0], ventW);
        r.lastPrimary = primary;
        return r.last;
    }

    /** The outdoor air's vapour pressure (kPa) from its temperature and relative humidity (half saturation unknown). */
    private static double vapour(WeatherService.Air air, float tOut) {
        float rh = air.humidity();
        if (Float.isNaN(rh)) rh = 0.5f;
        return Math.max(0f, Math.min(1f, rh)) * RoomPhysics.es(tOut);
    }

    // ------------------------------------------------------------------
    // Melting and drying
    // ------------------------------------------------------------------

    /**
     * Books the heat each cooling block of a room took up over the step (cold blocks: H·A·max(0, T̄ - Ts) with T̄ the
     * room's mean over the step; wet blocks: their share of the evaporation), and queues the blocks whose budget is
     * used up. A block's booking runs from its last booking, so a rescan (a door opened, a neighbouring block melted)
     * loses nothing; a gap is made up for at most a game day, at the room's temperature now.
     */
    private static void melt(ServerLevel level, Room r, double tBar, double dt, RoomPhysics.Sink evap, long tick) {
        ThermalProps p = InsulationTable.props();
        RoomShell s = r.shell;
        IndoorMeltData data = IndoorMeltData.of(level);
        double evapW = evap.g() > 0f ? evap.g() * Math.max(0.0, tBar - evap.t()) : 0.0;
        int melting = 0;
        double next = Double.POSITIVE_INFINITY;
        for (int i = 0; i < s.coolCells.length; i++) {
            int st = s.coolState[i];
            if (!p.consumed(st)) continue;
            long pos = s.coolCells[i];
            double pw;
            if (!Float.isNaN(p.sinkC[st])) {
                pw = RoomPhysics.H_COLD * s.coolArea[i] * Math.max(0.0, tBar - p.sinkC[st]);
            } else if (p.wet[st] > 0f && s.wetArea > 0f) {
                pw = evapW * p.wet[st] * s.coolArea[i] / s.wetArea;
            } else {
                continue;
            }
            // the side of the block this room books it from: a block between two rooms is booked by each for its own
            // intervals (the heat each room's physics gives it adds up)
            int side = roomSide(r, pos);
            boolean known = data.has(pos);
            long last = data.lastTick(pos, side);
            boolean booked = last != Long.MIN_VALUE;
            double dtI = booked && last <= tick ? Math.min(IndoorMeltData.TTL, tick - last) * RoomPhysics.TICK_SECONDS : dt;
            double j;
            if (pw > 0 && dtI > 0) {
                j = data.add(pos, side, pw * dtI, tick);
            } else {
                // cold now: nothing taken up, and a later gap is not made up for at this step's temperature
                if (known) data.add(pos, side, 0.0, tick);
                j = known ? data.joules(pos) : 0.0;
            }
            float budget = p.budget[st];
            if (j >= budget) {
                if (MELT_QUEUED.add(pos)) MELT_QUEUE.enqueue(pos);
            }
            if (pw > 0) {
                melting++;
                next = Math.min(next, Math.max(0.0, budget - j) / pw);
            }
        }
        r.melting = melting;
        r.nextMeltS = next;
    }

    /** The first direction (down, up, north, south, west, east) from a block to this room's air (0: none found). */
    private static int roomSide(Room r, long pos) {
        for (int d = 0; d < IndoorMeltData.SIDES; d++) {
            Direction dir = Direction.from3DDataValue(d);
            if (BY_CELL.get(BlockPos.offset(pos, dir)) == r) return d;
        }
        return 0;
    }

    /**
     * Changes queued cooling blocks whose budget is used up (at most {@link #MELTS_PER_TICK} a tick): ice into water as
     * the game melts it, a snow layer or cauldron level less, a snow block away, a wet sponge into a sponge. The live
     * block is checked first: a block the game melted, a player broke or replaced is dropped, a heat left over carries to
     * the next layer or level.
     */
    private static void applyMelts(ServerLevel level, long tick) {
        ThermalProps p = InsulationTable.props();
        if (p == null || !applies(level)) {
            MELT_QUEUE.clear();
            MELT_QUEUED.clear();
            return;
        }
        IndoorMeltData data = IndoorMeltData.of(level);
        int done = 0;
        while (!MELT_QUEUE.isEmpty() && done < MELTS_PER_TICK) {
            long pos = MELT_QUEUE.dequeueLong();
            MELT_QUEUED.remove(pos);
            BlockPos bp = BlockPos.of(pos);
            if (!Loaded.at(level, bp)) continue;
            BlockState cur = level.getBlockState(bp);
            int id = Block.getId(cur);
            if (!p.consumed(id) || !data.has(pos)) {
                data.remove(pos);
                continue;
            }
            double j = data.joules(pos), budget = p.budget[id];
            if (j < budget) continue;
            int into = p.into[id];
            BlockState target = into < 0 ? Blocks.AIR.defaultBlockState() : Block.stateById(into);
            if (target == null) {
                data.remove(pos);
                continue;
            }
            level.setBlockAndUpdate(bp, target);
            // as the game melts ice: the water flows
            if (!target.getFluidState().isEmpty()) level.neighborChanged(bp, target.getBlock(), null);
            done++;
            int nid = Block.getId(target);
            boolean sameKind = p.consumed(nid) && Float.compare(p.sinkC[nid], p.sinkC[id]) == 0 && p.wet[nid] == p.wet[id];
            if (sameKind) {
                data.set(pos, j - budget, tick);
                if (j - budget >= p.budget[nid] && MELT_QUEUED.add(pos)) MELT_QUEUE.enqueue(pos);
            } else {
                data.remove(pos);
            }
        }
    }

    /**
     * Finds what lies beyond each partition group ({@code r.partKind}, {@code r.tPart}): the room there (its last
     * temperature), the outdoor air when that air turns out to be outdoors (under eaves or a porch roof, in a doorway
     * niche: the group is then an outside face as any other), the ground's temperature for a space too big to be a
     * room underground (a cave), or nothing known (unloaded, not yet scanned: the caller's buffer). The room measured
     * ({@code primary}) scans at most {@link #NEIGHBOUR_SCANS} unknown neighbours and brings the rooms beyond it up to
     * date one level deep; a neighbour updated on its behalf only looks up what is known. A group that was resolved
     * before keeps its answer while it cannot be looked up now.
     *
     * @return false when this room is no longer cached (a neighbour's scan took it in)
     */
    private static boolean partitions(ServerLevel level, Room r, long tick, float tOut, boolean primary) {
        RoomShell s = r.shell;
        int n = s.partCells.length;
        if (n == 0) return true;
        int scans = primary ? NEIGHBOUR_SCANS : 0;
        for (int i = 0; i < n; i++) {
            long cell = s.partCells[i];
            Room nr = BY_CELL.get(cell);
            if (nr == null || primary && !nr.valid(tick)) {
                Verdict v = OUTDOOR.get(cell);
                if (v != null && v.valid(tick)) {
                    outdoorsBeyond(r, i, v.why(), tOut);
                    continue;
                }
                if (scans == 0 || tick < r.partRetry[i]) {
                    // the stale neighbour, or the last answer
                    if (nr != null && nr != r && !Float.isNaN(nr.t)) {
                        r.partKind[i] = P_ROOM;
                        r.tPart[i] = nr.t;
                    }
                    continue;
                }
                scans--;
                nr = room(level, RoomShell.unpackX(cell), RoomShell.unpackY(cell), RoomShell.unpackZ(cell), tick, false);
                if (BY_CELL.get(s.cells[0]) != r && BY_CELL.get(s.cells[0]) != null) return false;
                if (nr == null) {
                    if (lastOutdoors == RoomScanner.Outdoors.SKY || lastOutdoors == RoomScanner.Outdoors.TOO_BIG) {
                        outdoorsBeyond(r, i, lastOutdoors, tOut);
                    } else {
                        r.partRetry[i] = tick + NEIGHBOUR_RETRY;   // unloaded: not again for a while
                    }
                    continue;
                }
            }
            if (nr == r) {   // not expected (the far air would be this room's): not known
                r.partKind[i] = P_UNKNOWN;
                continue;
            }
            if (primary) {
                nr.lastQuery = tick;
                if (Float.isNaN(nr.t) || tick - nr.lastTick >= NEIGHBOUR_REFRESH) update(level, nr, tick, false);
            }
            if (Float.isNaN(nr.t)) continue;
            r.partKind[i] = P_ROOM;
            r.tPart[i] = nr.t;
        }
        return true;
    }

    /**
     * A partition group whose far air is in an open space: outdoors (the group is an outside face), or a cave at the
     * ground's temperature when the space is too big to be a room and lies {@link #CAVE_DEPTH} or more underground.
     */
    private static void outdoorsBeyond(Room r, int i, RoomScanner.Outdoors why, float tOut) {
        RoomShell s = r.shell;
        long cell = s.partCells[i];
        float depth = s.ysurf - RoomShell.unpackY(cell) + 0.5f;
        if (why == RoomScanner.Outdoors.TOO_BIG && depth >= CAVE_DEPTH) {
            float tg = WeatherService.groundTemperatureAt(new BlockPos(s.repX, s.ysurf, s.repZ), Math.min(12f, depth));
            if (!Float.isNaN(tg)) {
                r.partKind[i] = P_CAVE;
                r.tPart[i] = tg;
                return;
            }
        }
        r.partKind[i] = P_OUTDOOR;
        r.tPart[i] = Float.NaN;
    }

    /**
     * Where a room just found starts: the heat of the rooms it was made from (cooled toward the outdoor air while they
     * were open, toward their balance while they were closed); a room just built starts unheated and warms up; any
     * other (found again after a restart or after it was forgotten) at its balance with its blocks' heat.
     */
    private static float start(Room r, RoomShell s, RoomPhysics.Balance b, float tOut, RoomPhysics.Sun sun, long tick,
                               RoomPhysics.Sinks sinks) {
        List<Carry> carry = r.carry;
        r.carry = null;
        if (r.newBuild && carry == null) return b.passiveC();
        RoomPhysics.Balance still = RoomPhysics.balance(s, tOut, GROUND, sun, 0f, r.tPart, sinks);
        if (carry == null) return still.steadyC();
        // the day's history of the room it was mostly made from
        Carry most = null;
        for (Carry k : carry) if (k.history() != null && (most == null || k.weight() > most.weight())) most = k;
        if (most != null) r.history = most.history().copy();
        double sw = 0, st = 0;
        for (Carry k : carry) {
            double dt = Math.max(0, tick - k.tick()) * RoomPhysics.TICK_SECONDS;
            float v = k.open()
                    ? RoomPhysics.relax(k.t(), tOut, Math.max(60f, 0.25f * k.tauS()), dt)
                    : RoomPhysics.relax(k.t(), still.steadyC(), still.tauSeconds(), dt);
            st += v * k.weight();
            sw += k.weight();
        }
        return sw > 0 ? (float) (st / sw) : b.passiveC();
    }

    /**
     * A fresh scan from a block, outside the caches, for {@code /td-indoor}: why it is outdoors and where the search
     * got out (null where indoor temperature does not run).
     */
    public static RoomScanner.Result diagnose(ServerLevel level, BlockPos pos) {
        if (!applies(level)) return null;
        try {
            return SCANNER.scan(GRID.with(level), InsulationTable.props(), pos.getX(), pos.getY(), pos.getZ(),
                    TerrainDiffusionConfig.indoorMaxRoomBlocks());
        } finally {
            GRID.release();
        }
    }

    /** Why the last {@link #readingAt} found no room (null: it found one, or indoor temperature does not run). */
    public static RoomScanner.Outdoors lastOutdoors() {
        return lastOutdoors;
    }

    // ------------------------------------------------------------------
    // Rooms
    // ------------------------------------------------------------------

    private static Room room(ServerLevel level, int x, int y, int z, long tick, boolean player) {
        long key = RoomShell.pack(x, y, z);
        Room r = BY_CELL.get(key);
        if (r != null) {
            if (r.valid(tick)) return r;
            // a crop between the blocks of a busy room (a hopper-fed furnace, a lamp clock): the room of a moment ago
            if (!player && tick >= r.scanTick && tick - r.scanTick < CROP_RESCAN_MIN) return r;
            remove(r);
        }
        // open to the sky right here (most players and crops outdoors): a heightmap read (and a look up the column for
        // a roof it does not see), nothing kept
        boolean open;
        try {
            open = RoomScanner.openSky(GRID.with(level), InsulationTable.props(), x, y, z);
        } finally {
            GRID.release();
        }
        if (open) {
            lastOutdoors = RoomScanner.Outdoors.SKY;
            Ghost g = GHOSTS.isEmpty() ? null : GHOSTS.get(key);
            if (g != null && !g.open) {   // the roof over a room was taken off
                g.open = true;
                g.openTick = tick;
            }
            return null;
        }
        Verdict v = OUTDOOR.get(key);
        if (v != null) {
            if (v.valid(tick)) {
                lastOutdoors = v.why();
                return null;
            }
            OUTDOOR.remove(key);
        }
        RoomScanner.Result res;
        try {
            res = SCANNER.scan(GRID.with(level), InsulationTable.props(), x, y, z, TerrainDiffusionConfig.indoorMaxRoomBlocks());
        } finally {
            GRID.release();
        }
        if (!res.indoors()) {
            lastOutdoors = res.outdoors();
            if (res.visited() != null) {
                // the whole open space the search went through has the same verdict; rooms that were here are open now
                if (OUTDOOR.size() + res.visited().length > (1 << 16)) OUTDOOR.clear();
                int[] b = res.box();
                Verdict nv = new Verdict(res.outdoors(), tick, new SectionStamps.Watch(b[0], b[1], b[2], b[3], b[4], b[5], 2));
                for (long c : res.visited()) {
                    OUTDOOR.put(c, nv);
                    Ghost g = GHOSTS.get(c);
                    if (g != null && !g.open) {
                        g.open = true;
                        g.openTick = tick;
                    }
                }
            }
            return null;
        }
        RoomShell shell = res.shell();
        for (long c : shell.cells) {
            Room old = BY_CELL.get(c);
            if (old != null) remove(old);
            OUTDOOR.remove(c);
        }
        r = new Room(shell, tick);
        // the heat of the rooms it is made from, each by its heat capacity and the share of it that is here
        IdentityHashMap<Ghost, int[]> overlap = null;
        for (long c : shell.cells) {
            Ghost g = GHOSTS.remove(c);
            if (g == null) continue;
            if (overlap == null) overlap = new IdentityHashMap<>();
            overlap.computeIfAbsent(g, k -> new int[1])[0]++;
        }
        if (overlap != null) {
            r.carry = new ArrayList<>(overlap.size());
            for (Map.Entry<Ghost, int[]> e : overlap.entrySet()) {
                Ghost g = e.getKey();
                double w = g.c * (double) e.getValue()[0] / Math.max(1, g.size);
                r.carry.add(new Carry(g.t, g.open ? g.openTick : g.tick, w, g.open, g.tauS, g.history));
            }
        } else {
            r.newBuild = r.watch.changedSince(tick, NEW_BUILD);
        }
        r.lastTick = tick;
        r.lastQuery = tick;
        for (long c : shell.cells) BY_CELL.put(c, r);
        ROOMS.add(r);
        totalCells += shell.size();
        while (ROOMS.size() > MAX_ROOMS || totalCells > MAX_CELLS) {
            Room oldest = null;
            for (Room q : ROOMS) if (q != r && (oldest == null || q.lastQuery < oldest.lastQuery)) oldest = q;
            if (oldest == null) break;
            remove(oldest);
        }
        return r;
    }

    /** Forgets a room, keeping its temperature for a room found later in its place. */
    private static void remove(Room r) {
        if (!Float.isNaN(r.t)) {
            if (GHOSTS.size() + r.shell.size() > 2 * MAX_CELLS) GHOSTS.clear();
            float tau = r.last != null ? r.last.tauHours() * 3600f : 3600f;
            Ghost g = new Ghost(r.t, r.lastTick, r.shell.c, r.shell.size(), tau, r.history);
            for (long c : r.shell.cells) GHOSTS.put(c, g);
        }
        for (long c : r.shell.cells) {
            if (BY_CELL.get(c) == r) BY_CELL.remove(c);
        }
        if (ROOMS.remove(r)) totalCells -= r.shell.size();
    }

    /** Heat of the players and animals in a room (W): 120 W a player, the undead none, others by size. */
    private static float entityHeat(ServerLevel level, RoomShell s) {
        AABB box = new AABB(s.minX, s.minY - 1, s.minZ, s.maxX + 1, s.maxY + 1, s.maxZ + 1);
        // feet in the room, or in a slab, path, farmland or stairs under room air
        List<LivingEntity> list = level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e.isAlive() && !e.isSpectator() && (s.contains(e.getBlockX(), e.getBlockY(), e.getBlockZ())
                        || s.contains(e.getBlockX(), e.getBlockY() + 1, e.getBlockZ())));
        float q = 0f;
        int n = 0;
        for (LivingEntity e : list) {
            if (++n > 32) break;
            if (e instanceof Player) {
                q += RoomPhysics.PLAYER_W;
            } else if (!e.getType().builtInRegistryHolder().is(EntityTypeTags.UNDEAD)) {
                float w = e.getBbWidth(), h = e.getBbHeight();
                q += Math.max(15f, Math.min(600f, 150f * w * w * h));
            }
        }
        return q;
    }
}
