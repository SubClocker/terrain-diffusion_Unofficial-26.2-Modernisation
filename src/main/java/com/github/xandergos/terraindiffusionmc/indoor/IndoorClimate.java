package com.github.xandergos.terraindiffusionmc.indoor;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomPhysics;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomScanner;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomShell;
import com.github.xandergos.terraindiffusionmc.indoor.core.ThermalProps;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * Indoor temperature: the temperature of the room around a block, from its walls' insulation and leaks, the heat inside
 * (furnaces, fires, lava, torches, players and animals), the sun through its glass and the ground under it, with the
 * room's thermal mass slowing every change (see the wiki page Indoor-Temperature).
 *
 * <p>Server thread of a Terrain Diffusion overworld with regional weather, on demand only: players once a second (the
 * HUD) and crops when they grow. Rooms are cached; a block change that matters thermally (the {@code LevelChunk}
 * mixin) or ten minutes make a room be measured again, and unused rooms are forgotten after five minutes. Nothing runs
 * in world generation, on the client or with no players about.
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
     * @param conductance heat loss per degree to the outdoor air and the ground (W/K)
     * @param sourcesW    heat of blocks inside (W)
     * @param solarW      sunlight through glass (W)
     * @param entitiesW   heat of players and animals (W)
     * @param cells       air blocks of the room
     * @param glass       whether it has glass (a greenhouse)
     * @param roomId      a key of the room (its smallest packed cell)
     */
    public record Reading(float tempC, float steadyC, float dayMeanC, float outdoorC, float tauHours,
                          float conductance, float sourcesW, float solarW, float entitiesW, int cells, boolean glass,
                          long roomId) {
    }

    /** Rooms kept at most; ticks an unused room is kept; ticks before a room is measured again anyway. */
    static final int MAX_ROOMS = 128, UNUSED_TTL = 6000, RESCAN_TTL = 12000;
    /** Ticks an "outdoors" answer is kept (unless a block nearby changes); ticks between entity counts. */
    static final int OUTDOOR_TTL = 200, ENTITY_TTL = 100;

    private static final class Room {
        final RoomShell shell;
        final int[] secIdx, secStamp;
        final long scanTick;
        float t = Float.NaN;
        long lastTick, lastQuery, entTick = Long.MIN_VALUE / 2;
        float qEnt;
        Reading last;
        float azimuth;
        long azTick = Long.MIN_VALUE / 2;

        Room(RoomShell shell, long tick) {
            this.shell = shell;
            this.scanTick = tick;
            int sx0 = (shell.minX - 3) >> 4, sx1 = (shell.maxX + 3) >> 4;
            int sy0 = (shell.minY - 3) >> 4, sy1 = (shell.maxY + 3) >> 4;
            int sz0 = (shell.minZ - 3) >> 4, sz1 = (shell.maxZ + 3) >> 4;
            int n = (sx1 - sx0 + 1) * (sy1 - sy0 + 1) * (sz1 - sz0 + 1), k = 0;
            secIdx = new int[n];
            secStamp = new int[n];
            for (int x = sx0; x <= sx1; x++) {
                for (int y = sy0; y <= sy1; y++) {
                    for (int z = sz0; z <= sz1; z++) {
                        secIdx[k] = SectionStamps.index(x, y, z);
                        secStamp[k] = SectionStamps.get(secIdx[k]);
                        k++;
                    }
                }
            }
        }

        boolean valid(long tick) {
            if (tick < scanTick || tick - scanTick >= RESCAN_TTL) return false;
            for (int i = 0; i < secIdx.length; i++) if (SectionStamps.get(secIdx[i]) != secStamp[i]) return false;
            return true;
        }
    }

    private static final Long2ObjectOpenHashMap<Room> BY_CELL = new Long2ObjectOpenHashMap<>();
    private static final List<Room> ROOMS = new ArrayList<>();
    private static final Long2LongOpenHashMap OUTDOOR = new Long2LongOpenHashMap();
    private static final Long2IntOpenHashMap OUTDOOR_SUM = new Long2IntOpenHashMap();
    private static final RoomScanner SCANNER = new RoomScanner();
    private static final LevelThermalGrid GRID = new LevelThermalGrid();
    private static final float[] GROUND = new float[RoomShell.BIN_DEPTH.length];
    private static RoomScanner.Outdoors lastOutdoors;

    /** Registers the table builds, the cache cleanup and the eviction tick. Called once at mod init. */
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

    /** Forgets every room (server thread). */
    public static void clear() {
        BY_CELL.clear();
        ROOMS.clear();
        OUTDOOR.clear();
        OUTDOOR_SUM.clear();
        lastOutdoors = null;
    }

    private static void tick(MinecraftServer server) {
        if (ROOMS.isEmpty() && OUTDOOR.isEmpty()) return;
        ServerLevel level = server.overworld();
        if (level == null) return;
        long tick = level.getGameTime();
        if (tick % 1200 != 0) return;
        for (int i = ROOMS.size() - 1; i >= 0; i--) {
            Room r = ROOMS.get(i);
            if (tick - r.lastQuery > UNUSED_TTL || tick < r.lastQuery) remove(r);
        }
        if (OUTDOOR.size() > 4096) {
            OUTDOOR.clear();
            OUTDOOR_SUM.clear();
        }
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

    /** The room's temperature where a player is (degC), or NaN outdoors: the feet's block, or the eyes' when the feet are in a block. */
    public static float forPlayer(ServerPlayer p) {
        Reading r = readingForPlayer(p);
        return r != null ? r.tempC() : Float.NaN;
    }

    /** The room where a player is, or null outdoors. Counts the players and animals in it. */
    public static Reading readingForPlayer(ServerPlayer p) {
        if (!(p.level() instanceof ServerLevel level) || !applies(level)) return null;
        ThermalProps props = InsulationTable.props();
        BlockPos feet = p.blockPosition();
        BlockPos at = feet;
        if (!props.passable(Block.getId(level.getBlockState(feet)))) {
            at = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
        }
        return readingAt(level, at, true);
    }

    /**
     * Everything about the room at a block, or null outdoors (then {@link #lastOutdoors()} says why).
     *
     * @param entities count the players and animals in the room (players' queries; crops reuse the last count)
     */
    public static Reading readingAt(ServerLevel level, BlockPos pos, boolean entities) {
        lastOutdoors = null;
        if (!applies(level)) return null;
        long tick = level.getGameTime();
        Room r = room(level, pos.getX(), pos.getY(), pos.getZ(), tick);
        if (r == null) return null;
        r.lastQuery = tick;
        if (entities && TerrainDiffusionConfig.indoorEntities() && tick - r.entTick >= ENTITY_TTL) {
            r.qEnt = entityHeat(level, r.shell);
            r.entTick = tick;
        }
        if (r.last != null && r.lastTick == tick) return r.last;
        RoomShell s = r.shell;
        BlockPos rep = new BlockPos(s.repX, s.repY, s.repZ);
        WeatherService.Air air = WeatherService.airLite(level, s.repX + 0.5, s.repY + 0.5, s.repZ + 0.5);
        float tOut = air.tempC();
        if (Float.isNaN(tOut)) tOut = WeatherService.temperatureAt(rep);
        if (Float.isNaN(tOut)) return null;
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
        RoomPhysics.Balance b = RoomPhysics.balance(s, tOut, GROUND, sun, qEnt);
        if (Float.isNaN(r.t)) {
            r.t = b.passiveC();   // a room just found: as if nothing had heated it yet
        } else {
            r.t = RoomPhysics.relax(r.t, b.steadyC(), b.tauSeconds(), (tick - r.lastTick) * RoomPhysics.TICK_SECONDS);
        }
        r.lastTick = tick;
        float mean = RoomPhysics.dayMean(r.t, tOut, tOutMean, s, b.tauSeconds());
        r.last = new Reading(r.t, b.steadyC(), mean, tOut, (float) (b.tauSeconds() / 3600.0), b.conductance(),
                b.sourcesW(), b.solarW(), qEnt, s.size(), s.hasGlass(), s.id);
        return r.last;
    }

    /** Why the last {@link #readingAt} found no room (null: it found one, or indoor temperature does not run). */
    public static RoomScanner.Outdoors lastOutdoors() {
        return lastOutdoors;
    }

    // ------------------------------------------------------------------
    // Rooms
    // ------------------------------------------------------------------

    private static Room room(ServerLevel level, int x, int y, int z, long tick) {
        long key = BlockPos.asLong(x, y, z);
        Room r = BY_CELL.get(key);
        if (r != null && r.valid(tick)) return r;
        float carry = Float.NaN;
        if (r != null) {
            carry = r.t;
            remove(r);
        }
        // open to the sky right here (most players and crops outdoors): one heightmap read, nothing kept
        int top;
        try {
            top = GRID.with(level).skyTop(x, z);
        } finally {
            GRID.release();
        }
        if (top != Integer.MIN_VALUE && y >= top) {
            lastOutdoors = RoomScanner.Outdoors.SKY;
            return null;
        }
        long o = OUTDOOR.get(key);
        if (o != 0L && tick - (o >> 8) < OUTDOOR_TTL && tick >= (o >> 8) && OUTDOOR_SUM.get(key) == stampSum(x, y, z)) {
            lastOutdoors = RoomScanner.Outdoors.values()[(int) (o & 0xFF)];
            return null;
        }
        RoomScanner.Result res;
        try {
            res = SCANNER.scan(GRID.with(level), InsulationTable.props(), x, y, z, TerrainDiffusionConfig.indoorMaxRoomBlocks());
        } finally {
            GRID.release();
        }
        if (!res.indoors()) {
            lastOutdoors = res.outdoors();
            if (res.outdoors() != RoomScanner.Outdoors.NOT_PASSABLE) {
                if (OUTDOOR.size() >= 8192) {
                    OUTDOOR.clear();
                    OUTDOOR_SUM.clear();
                }
                OUTDOOR.put(key, (tick << 8) | res.outdoors().ordinal());
                OUTDOOR_SUM.put(key, stampSum(x, y, z));
            }
            return null;
        }
        RoomShell shell = res.shell();
        for (long c : shell.cells) {
            Room old = BY_CELL.get(c);
            if (old != null) {
                if (Float.isNaN(carry)) carry = old.t;
                remove(old);
            }
            OUTDOOR.remove(c);
        }
        r = new Room(shell, tick);
        r.t = carry;
        r.lastTick = tick;
        r.lastQuery = tick;
        for (long c : shell.cells) BY_CELL.put(c, r);
        ROOMS.add(r);
        if (ROOMS.size() > MAX_ROOMS) {
            Room oldest = ROOMS.get(0);
            for (Room q : ROOMS) if (q.lastQuery < oldest.lastQuery) oldest = q;
            remove(oldest);
        }
        return r;
    }

    private static void remove(Room r) {
        for (long c : r.shell.cells) {
            if (BY_CELL.get(c) == r) BY_CELL.remove(c);
        }
        ROOMS.remove(r);
    }

    private static int stampSum(int x, int y, int z) {
        int sum = 0, sx = x >> 4, sy = y >> 4, sz = z >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) sum += SectionStamps.get(SectionStamps.index(sx + dx, sy + dy, sz + dz));
            }
        }
        return sum;
    }

    /** Heat of the players and animals in a room (W): 120 W a player, the undead none, others by size. */
    private static float entityHeat(ServerLevel level, RoomShell s) {
        AABB box = new AABB(s.minX, s.minY, s.minZ, s.maxX + 1, s.maxY + 1, s.maxZ + 1);
        List<LivingEntity> list = level.getEntitiesOfClass(LivingEntity.class, box,
                e -> e.isAlive() && !e.isSpectator() && s.contains(e.getBlockX(), e.getBlockY(), e.getBlockZ()));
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
