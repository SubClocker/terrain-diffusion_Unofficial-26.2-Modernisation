package com.github.xandergos.terraindiffusionmc.body;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects;
import com.github.xandergos.terraindiffusionmc.body.core.BodyPhysics;
import com.github.xandergos.terraindiffusionmc.body.core.BodyState;
import com.github.xandergos.terraindiffusionmc.body.core.FeltIndex;
import com.github.xandergos.terraindiffusionmc.body.core.FeltShown;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.weather.WeatherRuntime;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.Loaded;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Body temperature (task #69): each player's core temperature and wetness, stepped once a second on the server from
 * what {@link BodyEnvironment} samples, saved on the player (a Fabric attachment: kept across relogs, reset by death),
 * and sent to the client's meter ({@link BodyPayload}). The body runs on real time × {@code body.time_scale}, never
 * on the game clock: a sleep or {@code /time} jump does not jump it. Only in Terrain Diffusion worlds, while the
 * config and the gamerule {@code terrain-diffusion-mc:body_temperature} allow it; creative, spectator and
 * invulnerable players are immune. What the temperature does to the player (task #70) is
 * {@link BodyEffectsApplier}'s.
 */
public final class BodyService {
    private BodyService() {
    }

    /** What is saved on the player: core degC, wetness 0..1, format version. */
    public record Saved(float core, float wet, int v) {
        public static final Codec<Saved> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.FLOAT.optionalFieldOf("core", 37f).forGetter(Saved::core),
                Codec.FLOAT.optionalFieldOf("wet", 0f).forGetter(Saved::wet),
                Codec.INT.optionalFieldOf("v", 1).forGetter(Saved::v)
        ).apply(i, Saved::clamped));

        public static Saved neutral() {
            return new Saved(37f, 0f, 1);
        }

        static Saved clamped(float core, float wet, int v) {
            float c = Float.isFinite(core) ? Math.max((float) BodyState.CORE_MIN, Math.min((float) BodyState.CORE_MAX, core)) : 37f;
            float w = Float.isFinite(wet) ? Math.max(0f, Math.min(1f, wet)) : 0f;
            return new Saved(c, w, v);
        }
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, path);
    }

    /** Not copied on death: a respawned player starts at 37 degC and dry. Fabric copies it on other respawns. */
    public static final AttachmentType<Saved> BODY = AttachmentRegistry.create(id("body"),
            b -> b.persistent(Saved.CODEC).initializer(Saved::neutral));

    /** The gamerule {@code terrain-diffusion-mc:body_temperature} (default on). */
    public static final GameRule<Boolean> RULE = GameRuleBuilder.forBoolean(true).category(GameRuleCategory.PLAYER)
            .buildAndRegister(id("body_temperature"));

    /** A player's live state, smoothing and last reading (not saved). */
    static final class Runtime {
        BodyState state;
        BodyState.Band band;
        long lastTick = -1;
        double lx, ly, lz;
        ResourceKey<Level> dim;
        double metEma = Double.NaN, trend = Double.NaN;
        final FeltShown shown = new FeltShown();   // the felt temperature as displayed, following the true one
        boolean force = true, sentOff;
        BodyEnvironment.Snapshot last;
        final BodyPhysics.Diag diag = new BodyPhysics.Diag();
        boolean immune;
        long nanos;
        double vx, vy, vz;
        // effects (#70)
        BodyEffects.Stage stage = BodyEffects.Stage.NORMAL;
        BodyEffects.Penalty penalty = BodyEffects.Penalty.NONE;
        double regen = 1, shiver, exhaustion;
        final BodyEffects.RegenGate regenGate = new BodyEffects.RegenGate();
        final BodyEffects.DamageClock damage = new BodyEffects.DamageClock();
        final BodyEffects.Intakes intakes = new BodyEffects.Intakes();
        int bits;
        long lastHint = -1_000_000, paradoxNext = -1, paradoxUntil = -1;
    }

    static final Map<UUID, Runtime> RUNTIME = new HashMap<>();
    /** The overworld's clock at the last tick. */
    private static long clock;

    /** Called once at mod init (after the indoor climate, whose table the radiant fallback reads). */
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(BodyPayload.TYPE, BodyPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            ClothingTable.build();
            RUNTIME.clear();
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((s, rm, ok) -> ClothingTable.build());
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> RUNTIME.clear());
        ServerTickEvents.END_SERVER_TICK.register(BodyService::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            // transient modifiers are never saved; this is only a safety net
            Runtime rt = runtime(handler.getPlayer());
            BodyEffectsApplier.clear(handler.getPlayer(), rt);
            rt.force = true;
        });
        EntitySleepEvents.ALLOW_SLEEPING.register((player, pos) ->
                player instanceof ServerPlayer sp ? BodyEffectsApplier.sleepProblem(sp, pos) : null);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> RUNTIME.remove(handler.getPlayer().getUUID()));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            // death: the attachment was not copied, so the new body is 37 degC and dry; forget the old live state
            Runtime rt = RUNTIME.remove(newPlayer.getUUID());
            Runtime n = runtime(newPlayer);
            if (alive && rt != null) {
                n.state = rt.state;
                n.metEma = rt.metEma;
                n.trend = rt.trend;
                // keep the stage (hysteresis): the next update re-adds its modifiers on the new player, which marks
                // them dirty and resyncs the client (it copied the old player's transient ones on this respawn)
                n.stage = rt.stage;
                n.band = rt.band;
                BodyEffectsApplier.clearEffects(newPlayer, n);
                BodyEffectsApplier.resyncModifiers(newPlayer);
            } else {
                BodyEffectsApplier.clear(newPlayer, n);
            }
            n.force = true;
        });
    }

    static Runtime runtime(ServerPlayer p) {
        return RUNTIME.computeIfAbsent(p.getUUID(), u -> new Runtime());
    }

    /** Whether body temperature runs on this server now (config, a Terrain Diffusion world, the gamerule). */
    public static boolean applies(MinecraftServer server) {
        if (!TerrainDiffusionConfig.bodyEnabled() || !WeatherService.isActive()) return false;
        ServerLevel ow = server.overworld();
        return ow != null && ow.getGameRules().get(RULE);
    }

    /** Creative, spectator and invulnerable players feel nothing. */
    public static boolean immune(ServerPlayer p) {
        return p.isCreative() || p.isSpectator() || p.getAbilities().invulnerable;
    }

    private static void tick(MinecraftServer server) {
        long tick = server.getTickCount();
        boolean on = applies(server);
        int phase = (int) Math.floorMod(tick, 20L);
        // a night slept away, a clock set by command: everybody's reading is renewed in this tick, not up to a second later
        long now = server.overworld() == null ? clock + 1 : server.overworld().getOverworldClockTime();
        boolean leapt = FeltShown.clockLeapt(clock, now, 1);
        clock = now;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            Runtime rt = runtime(p);
            rt.force |= leapt;
            rt.shown.at(p.getX(), p.getY(), p.getZ());
            if (!rt.force && Math.floorMod(p.getId(), 20) != phase) continue;
            rt.force = false;
            if (!on) {
                if (!rt.sentOff) {
                    send(p, new BodyPayload(0, BodyPayload.blank()));
                    BodyEffectsApplier.clear(p, rt);
                    rt.sentOff = true;
                }
                rt.lastTick = -1;
                rt.last = null;
                continue;
            }
            rt.sentOff = false;
            if (!Loaded.at(p.level(), p.blockPosition())) continue;   // nothing to feel yet where his land is not finished
            try {
                update(p, rt, tick);
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger("terrain-diffusion-mc").warn("Body temperature: update of {} failed",
                        p.getName().getString(), e);
            }
        }
        if (tick % 1200 == 0) {
            java.util.Set<UUID> online = new java.util.HashSet<>();
            for (ServerPlayer p : server.getPlayerList().getPlayers()) online.add(p.getUUID());
            RUNTIME.keySet().retainAll(online);
        }
    }

    /** One update of a player's body: sample, step, save, send. */
    static void update(ServerPlayer p, Runtime rt, long tick) {
        long t0 = System.nanoTime();
        long dTicks = rt.lastTick < 0 ? 20 : Math.min(200, tick - rt.lastTick);
        if (dTicks <= 0) return;
        double dtReal = dTicks * 0.05;
        Vec3 pos = p.position();
        ResourceKey<Level> dim = p.level().dimension();
        boolean leapt = rt.shown.leapt();
        if (rt.lastTick < 0 || dim != rt.dim) {
            rt.vx = rt.vy = rt.vz = 0;
            rt.shown.begin();
        } else {
            double vx = (pos.x - rt.lx) / dtReal, vy = (pos.y - rt.ly) / dtReal, vz = (pos.z - rt.lz) / dtReal;
            rt.vx = leapt ? 0 : vx;
            rt.vy = leapt ? 0 : vy;
            rt.vz = leapt ? 0 : vz;
        }
        double m = WeatherService.metresPerBlock();
        rt.shown.world(p.level().getOverworldClockTime(), dTicks, WeatherRuntime.regional().covers(pos.x * m, pos.z * m));
        rt.lx = pos.x;
        rt.ly = pos.y;
        rt.lz = pos.z;
        rt.dim = dim;
        rt.lastTick = tick;
        if (rt.state == null) {
            Saved s = p.getAttachedOrCreate(BODY);
            rt.state = new BodyState(s.core(), s.wet());
        }
        BodyState st = rt.state;
        BodyEnvironment.Snapshot snap = BodyEnvironment.sample(p, st.wet, new double[]{rt.vx, rt.vy, rt.vz}, rt.metEma, st.core);
        double a5 = 1 - Math.exp(-dtReal / 5.0);
        rt.metEma = Double.isNaN(rt.metEma) ? snap.metTarget : rt.metEma + (snap.metTarget - rt.metEma) * a5;
        snap.in.met = rt.metEma;
        rt.immune = immune(p);
        snap.in.immune = rt.immune;
        double prev = st.core;
        BodyPhysics.step(st, snap.in, dtReal * TerrainDiffusionConfig.bodyTimeScale(), rt.diag);
        // food and drink: their heat goes straight to the core (shivering and sweating answer it next step)
        if (rt.immune) rt.intakes.clear();
        else if (rt.intakes.active()) st.core = BodyEffects.warm(st.core, rt.intakes.step(dtReal));
        double rate = (st.core - prev) / dtReal * 60.0;   // K per real minute
        double a10 = 1 - Math.exp(-dtReal / 10.0);
        rt.trend = Double.isNaN(rt.trend) ? rate : rt.trend + (rate - rt.trend) * a10;
        rt.band = BodyState.band(st.core, rt.band);
        snap.felt = FeltIndex.felt(snap.in, st.wet);
        rt.shown.next(snap.felt, dtReal);
        rt.last = snap;
        BodyEffectsApplier.apply(p, rt, dtReal, tick);
        p.setAttached(BODY, new Saved((float) st.core, (float) st.wet, 1));
        rt.nanos = System.nanoTime() - t0;
        send(p, payload(rt));
    }

    static BodyPayload payload(Runtime rt) {
        BodyEnvironment.Snapshot s = rt.last;
        BodyState st = rt.state;
        int flags = BodyPayload.ACTIVE;
        if (rt.immune) flags |= BodyPayload.IMMUNE;
        if (s.indoor) flags |= BodyPayload.INDOOR;
        if (s.inWater) flags |= BodyPayload.IN_WATER;
        if (s.sheltered) flags |= BodyPayload.SHELTERED;
        flags |= (rt.band.ordinal() & 15) << BodyPayload.BAND_SHIFT;
        float[] v = BodyPayload.blank();
        v[BodyPayload.CORE] = (float) st.core;
        v[BodyPayload.SKIN] = (float) rt.diag.tsk;
        v[BodyPayload.TREND] = (float) rt.trend;
        v[BodyPayload.FELT] = (float) rt.shown.value();
        v[BodyPayload.TA] = (float) s.in.ta;
        v[BodyPayload.TMRT] = (float) s.in.tmrt;
        v[BodyPayload.CLO] = (float) s.in.clo;
        v[BodyPayload.NET_W] = (float) rt.diag.netW();
        v[BodyPayload.WET] = (float) st.wet;
        v[BodyPayload.MET_W] = (float) (rt.diag.m + rt.diag.shiv);
        v[BodyPayload.WIND] = (float) s.in.v;
        TerrainDiffusionConfig.BodyEffectsMode mode = TerrainDiffusionConfig.bodyEffects();
        v[BodyPayload.STAGE] = rt.immune ? BodyEffects.Stage.NORMAL.ordinal() : rt.stage.ordinal();
        v[BodyPayload.SHIVER] = rt.immune ? 0f : (float) rt.shiver;
        v[BodyPayload.MODE] = mode.ordinal();
        v[BodyPayload.EFFECT_BITS] = rt.bits | (rt.intakes.active() ? BodyEffects.BIT_FOOD : 0);
        return new BodyPayload(flags, v);
    }

    private static void send(ServerPlayer p, BodyPayload payload) {
        if (ServerPlayNetworking.canSend(p, BodyPayload.TYPE)) ServerPlayNetworking.send(p, payload);
    }

    /** Sets a player's core and wetness (commands), saved and sent at once. */
    static void set(ServerPlayer p, double core, double wet) {
        Runtime rt = runtime(p);
        if (rt.state == null) rt.state = new BodyState();
        rt.state.core = Math.max(BodyState.CORE_MIN, Math.min(BodyState.CORE_MAX, core));
        rt.state.wet = Math.max(0, Math.min(1, wet));
        rt.trend = 0;
        rt.shown.begin();
        rt.band = BodyState.band(rt.state.core, null);
        rt.stage = BodyEffects.stage(rt.state.core, null);
        rt.damage.acc = 0;
        rt.intakes.clear();
        p.setAttached(BODY, new Saved((float) rt.state.core, (float) rt.state.wet, 1));
        rt.force = true;
    }
}
