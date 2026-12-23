package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.mixin.ServerLevelLightningAccessor;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalView;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.animal.equine.SkeletonHorse;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scheduled lightning (server): reads the thunder field around each overworld player every {@link #REFRESH} ticks (on the
 * weather grid's worker), and every {@link LightningField#WINDOW_TICKS} ticks sends each player the flashes of the
 * window after next ({@code weather_lightning1}, half a second ahead). Under {@code weather.lightning=scheduled} (the
 * default) a cloud-to-ground flash over a ticking chunk also strikes a real bolt there, once, however many players see
 * it, and vanilla's random strikes are off ({@code ServerLevelWeatherMixin}), so the rate is the field's.
 */
public final class LightningService {
    private LightningService() {}

    private static final Logger LOG = LoggerFactory.getLogger(LightningService.class);
    /** Ticks between readings of the field (all players' at the same game ticks, so they see the same flashes). */
    static final int REFRESH = 100;
    /** Ticks between empty reports, so a client knows the server sends lightning (it then makes none of its own). */
    static final int HEARTBEAT = 200;

    private static final Map<UUID, LightningField.Lattice> LATTICES = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final java.util.Set<UUID> BUSY = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Long> LAST_SENT = new ConcurrentHashMap<>();
    /** Ids of flashes that struck (or will strike) a bolt, and the tick they did (forgotten after 200 ticks). */
    private static final Long2LongOpenHashMap STRUCK = new Long2LongOpenHashMap();
    private static final List<long[]> BOLTS = new ArrayList<>();   // {tick, x, z}
    private static volatile long seed;
    private static long sentEvents, sentBytes, windows;

    /** Called once from {@link WeatherNet#init()}. */
    public static void init() {
        PayloadTypeRegistry.clientboundPlay().register(LightningPayload.TYPE, LightningPayload.CODEC);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> clear());
    }

    static void clear() {
        LATTICES.clear();
        BUSY.clear();
        LAST_SENT.clear();
        synchronized (BOLTS) {
            BOLTS.clear();
            STRUCK.clear();
        }
    }

    /** Every server tick, from {@link WeatherNet}. */
    static void tick(MinecraftServer server) {
        if (!WeatherService.isActive()) return;
        ServerLevel level = server.overworld();
        if (level == null) return;
        long t = level.getGameTime();
        seed = level.getSeed();
        strike(level, t);
        if (t % REFRESH == 0) refresh(level, t);
        if (t % LightningField.WINDOW_TICKS == 0) send(level, t);
        if (t % 1200 == 0) {
            List<UUID> here = level.players().stream().map(ServerPlayer::getUUID).toList();
            LATTICES.keySet().retainAll(here);
            LAST_SENT.keySet().retainAll(here);
            if (WeatherConfig.debugPerf() && windows > 0) {
                LOG.info("Lightning: {} flashes, {} bytes sent in {} windows", sentEvents, sentBytes, windows);
                sentEvents = sentBytes = windows = 0;
            }
        }
    }

    private static void refresh(ServerLevel level, long t) {
        int world = WorldCaches.number();
        double mpb = WeatherService.metresPerBlock();
        float day = WeatherService.dayPhase(level);
        for (ServerPlayer p : level.players()) {
            UUID id = p.getUUID();
            if (!BUSY.add(id)) continue;
            double cx = p.getX() * mpb, cz = p.getZ() * mpb;
            WeatherGridService.execute(() -> {
                try {
                    WorldCaches.put(LATTICES, id, LightningField.build(source(t, day), cx, cz), world);
                } catch (Throwable e) {
                    LOG.warn("Could not read the thunder field", e);
                } finally {
                    BUSY.remove(id);
                }
            });
        }
    }

    /** The thunder field at game tick t: the physical view's, else today's weather (with /weather) as the grid shows it. */
    static LightningField.ThunderSource source(long tick, float day) {
        RegionalView view = WeatherRuntime.regional();
        boolean physical = view.source() <= 2;
        double mpb = WeatherService.metresPerBlock();
        float[] drift = WeatherService.driftBlocksPerTick(tick);
        float legacyWind = (float) Math.atan2(drift[1], drift[0]);
        RegionalSample r = new RegionalSample();
        return (x, z, out) -> {
            if (physical) {
                view.sample(x, z, r);
                out[0] = r.thunder;
                out[1] = r.cloudBaseM;
                out[2] = r.cloudTopM;
                out[3] = r.groundM;
                out[4] = (float) Math.atan2(r.v250, r.u250);
                return;
            }
            WeatherModel.Sample s = WeatherService.sampleAt(x / mpb, z / mpb, tick, day);
            out[0] = s.thunder();
            if (out[0] <= LightningField.MIN_THUNDER) return;
            float ground = WeatherGridService.legacyGround(x, z);
            if (Float.isNaN(ground)) ground = 0f;
            ground = Math.max(0f, ground);
            out[1] = ground + 1200f;
            out[2] = out[1] + 800f + 6000f * out[0];
            out[3] = ground;
            out[4] = legacyWind;
        };
    }

    /** Within this distance of a lattice's centre every flash comes from a 1 km cell (an outer cell is used whole
     *  only when its centre lies beyond {@link LightningField#INNER_M}, and its corners are half a diagonal nearer). */
    static final double BOLT_RADIUS_M = LightningField.INNER_M - LightningField.OUTER_CELL_M * Math.sqrt(0.5);

    private static void send(ServerLevel level, long t) {
        long w = t / LightningField.WINDOW_TICKS + 1;
        long windowTick = w * LightningField.WINDOW_TICKS;
        double mpb = WeatherService.metresPerBlock();
        boolean scheduled = WeatherConfig.lightningScheduled();
        double rate = WeatherConfig.lightningRate();
        long s = seed;
        windows++;
        for (ServerPlayer p : level.players()) {
            LightningField.Lattice lat = LATTICES.get(p.getUUID());
            if (lat == null) continue;
            List<LightningEvent> events = LightningField.events(s, lat, w, p.getX() * mpb, p.getZ() * mpb,
                    LightningField.RANGE_M, LightningField.CAP_PER_WINDOW, rate);
            if (scheduled) {
                for (int i = 0; i < events.size(); i++) {
                    LightningEvent e = events.get(i);
                    if (e.type() != LightningEvent.CLOUD_TO_GROUND) continue;
                    // only flashes from this player's 1 km cells strike: a far player's 4 km cell over someone
                    // else's chunks hashes to other flashes than that player's own 1 km cells there
                    double bx = e.xM() - lat.centreX, bz = e.zM() - lat.centreZ;
                    if (bx * bx + bz * bz >= BOLT_RADIUS_M * BOLT_RADIUS_M) continue;
                    if (bolt(level, e, windowTick, mpb)) events.set(i, e.withBolt(true));
                }
            }
            if (!ServerPlayNetworking.canSend(p, LightningPayload.TYPE)) continue;
            Long last = LAST_SENT.get(p.getUUID());
            if (events.isEmpty() && last != null && t - last < HEARTBEAT) continue;
            ServerPlayNetworking.send(p, new LightningPayload(windowTick, List.copyOf(events)));
            LAST_SENT.put(p.getUUID(), t);
            sentEvents += events.size();
            sentBytes += 9 + (long) events.size() * LightningPayload.BYTES_PER_EVENT;
        }
    }

    /** Whether flash e strikes a real bolt (over a ticking chunk): queued once for its start tick. */
    private static boolean bolt(ServerLevel level, LightningEvent e, long windowTick, double mpb) {
        synchronized (BOLTS) {
            if (STRUCK.containsKey(e.id())) return true;
            int bx = (int) Math.floor(e.xM() / mpb), bz = (int) Math.floor(e.zM() / mpb);
            if (!level.isPositionEntityTicking(new BlockPos(bx, level.getSeaLevel(), bz))) return false;
            long at = windowTick + e.startMs() / 50;
            STRUCK.put(e.id(), at);
            BOLTS.add(new long[]{at, bx, bz});
            return true;
        }
    }

    private static void strike(ServerLevel level, long t) {
        List<long[]> due = new ArrayList<>();
        synchronized (BOLTS) {
            if (BOLTS.isEmpty() && STRUCK.isEmpty()) return;
            BOLTS.removeIf(b -> {
                if (b[0] > t) return false;
                due.add(b);
                return true;
            });
            STRUCK.long2LongEntrySet().removeIf(en -> t - en.getLongValue() > 200);
        }
        for (long[] b : due) {
            try {
                strikeAt(level, (int) b[1], (int) b[2]);
            } catch (Throwable e) {
                LOG.warn("Could not strike a scheduled bolt", e);
            }
        }
    }

    /** As vanilla's random strike: at the lightning target near the top block, with vanilla's skeleton-horse trap chance. */
    private static void strikeAt(ServerLevel level, int bx, int bz) {
        if (!Loaded.at(level, bx, bz)) return;
        BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(bx, 0, bz));
        if (!level.isPositionEntityTicking(top)) return;
        BlockPos pos = ((ServerLevelLightningAccessor) level).terrainDiffusion$findLightningTargetAround(top);
        boolean trap = level.getGameRules().get(GameRules.SPAWN_MOBS)
                && level.getRandom().nextDouble() < level.getCurrentDifficultyAt(pos).getEffectiveDifficulty() * 0.01
                && !level.getBlockState(pos.below()).is(net.minecraft.tags.BlockTags.LIGHTNING_RODS);
        if (trap) {
            SkeletonHorse horse = EntityTypes.SKELETON_HORSE.create(level, EntitySpawnReason.EVENT);
            if (horse != null) {
                horse.setTrap(true);
                horse.setAge(0);
                horse.setPos(pos.getX(), pos.getY(), pos.getZ());
                level.addFreshEntity(horse);
            }
        }
        LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.EVENT);
        if (bolt == null) return;
        bolt.snapTo(Vec3.atBottomCenterOf(pos));
        bolt.setVisualOnly(trap);
        level.addFreshEntity(bolt);
    }
}
