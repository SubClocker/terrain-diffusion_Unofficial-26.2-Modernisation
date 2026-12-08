package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.body.ClothingTable;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column;
import com.github.xandergos.terraindiffusionmc.weather.core.WindHazard;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wind hazards (#74), the game side of {@link WindHazard}. Strong felt wind slows walking into it, helps a little
 * with it behind, pushes standing and jumping entities, drifts elytra and boats, and (client) stings unprotected eyes.
 * <p>
 * <b>No rubber-banding:</b> the wind is applied only on the side that simulates an entity
 * ({@link Entity#canSimulateMovement()}): the local player and the vehicle it steers on its client (with the felt
 * wind and gusts the client already has, scaled by the server's {@link Column#MOVE_SCALE}), mobs, unridden boats and
 * items on the server. No velocity packet is sent: the player's movement reaches the server as ordinary movement
 * (a few hundredths of a block per tick, far inside its checks), and mobs are interpolated as always.
 * <p>
 * <b>Cheap:</b> every second the server lists the players whose open-air gusts reach 17 m/s ({@link Zone}); with
 * none, every hook is one boolean read. A mob near such a player re-reads its wind every 2 s (staggered), with its
 * exposure from the heightmaps (open sky 1, under leaves 0.5, under a roof or in a cave 0).
 */
public final class WindHazards {
    private WindHazards() {}

    /** Whether any server-simulated entity can feel wind now (a storm near a player, mobs or items on). */
    public static volatile boolean ACTIVE_SERVER;
    /** Whether the local player's felt wind is strong enough to matter (set by the client every tick). */
    public static volatile boolean ACTIVE_CLIENT;

    /** The client's wind for the entities it simulates (the local player and its vehicle); set by the client. */
    public interface ClientWind {
        /** Fills {@code out} = {u, v (m/s, felt with gusts), strength}; false when this entity feels none. */
        boolean wind(Entity e, float[] out);
    }

    public static volatile ClientWind CLIENT_WIND;

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, path);
    }

    /** The gamerule {@code terrain-diffusion-mc:wind_hazards} (default on): wind movement of players and mobs. */
    public static final GameRule<Boolean> RULE = GameRuleBuilder.forBoolean(true).category(GameRuleCategory.PLAYER)
            .buildAndRegister(id("wind_hazards"));

    public static final TagKey<net.minecraft.world.level.block.Block> WIND_SAND = TagKey.create(Registries.BLOCK, id("wind_sand"));
    public static final TagKey<net.minecraft.world.level.block.Block> WIND_DUST = TagKey.create(Registries.BLOCK, id("wind_dust"));
    public static final TagKey<net.minecraft.world.level.block.Block> WIND_SNOW = TagKey.create(Registries.BLOCK, id("wind_snow"));
    static final TagKey<Biome> IS_DESERT = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_desert"));
    static final TagKey<Biome> IS_BADLANDS = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_badlands"));
    static final TagKey<Biome> IS_SNOWY = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_snowy"));
    static final TagKey<Biome> IS_ICY = TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("c", "is_icy"));

    /** Open gusts (m/s) from which a player's surroundings count as a storm zone. */
    static final float ZONE_GUST = 17f;
    /** Horizontal reach of a storm zone around its player, blocks. */
    static final double ZONE_RADIUS = 64.0;

    /** A player's storm: where, the open-air mean wind (m/s) and its gustiness. */
    public record Zone(double x, double z, float u, float v, float gi) {}

    private static volatile List<Zone> zones = List.of();

    /** A forced felt wind for testing ({@code /td-weather hazard test}). */
    public record Test(float u, float v, long until) {}

    private static final Map<UUID, Test> TESTS = new ConcurrentHashMap<>();

    /** Called once at mod init. */
    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(WindHazards::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            zones = List.of();
            ACTIVE_SERVER = false;
            TESTS.clear();
        });
    }

    // ------------------------------------------------------------------
    // Server: switches, zones, tests, the weather2 values
    // ------------------------------------------------------------------

    private static boolean rule(ServerLevel ow) {
        return ow != null && ow.getGameRules().get(RULE);
    }

    /** The player's own movement scale the server sends (config × gamerule; 0 off). */
    public static float movementScale(ServerLevel ow) {
        if (!TerrainDiffusionConfig.windMovement() || !rule(ow)) return 0f;
        return (float) TerrainDiffusionConfig.windMovementStrength();
    }

    /** Strength of mob (and unridden boat) drift on the server; 0 off. */
    public static float mobScale(ServerLevel ow) {
        if (!TerrainDiffusionConfig.windMobs() || !rule(ow)) return 0f;
        return (float) TerrainDiffusionConfig.windMovementStrength();
    }

    private static volatile float mobScale, itemScale;

    private static void tick(MinecraftServer server) {
        if (!WeatherService.isActive()) {
            if (ACTIVE_SERVER) ACTIVE_SERVER = false;
            return;
        }
        ServerLevel level = server.overworld();
        if (level == null) return;
        long now = level.getGameTime();
        if (now % 20 != 5) return;
        if (!TESTS.isEmpty()) TESTS.values().removeIf(t -> t.until() < now);
        mobScale = mobScale(level);
        itemScale = TerrainDiffusionConfig.windItems() && rule(level) ? (float) TerrainDiffusionConfig.windMovementStrength() : 0f;
        if (mobScale <= 0f && itemScale <= 0f) {
            zones = List.of();
            ACTIVE_SERVER = false;
            return;
        }
        List<Zone> list = new ArrayList<>();
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            Test t = TESTS.get(p.getUUID());
            float u, v, gi, peak;
            if (t != null) {
                u = t.u();
                v = t.v();
                gi = 0.25f;
                peak = 1.6f;
            } else {
                WeatherService.AirDetail d = WeatherService.airDetail(level, p.getX(), p.getEyeY(), p.getZ());
                u = d.air().windU();
                v = d.air().windV();
                gi = d.air().gustiness();
                peak = d.gustPeakFactor();
            }
            float speed = (float) Math.hypot(u, v);
            if (Float.isFinite(speed) && speed * Math.max(1f, nz(peak, 1f)) >= ZONE_GUST) {
                list.add(new Zone(p.getX(), p.getZ(), u, v, nz(gi, 0.2f)));
            }
        }
        zones = List.copyOf(list);
        ACTIVE_SERVER = !list.isEmpty();
    }

    private static float nz(float v, float d) {
        return Float.isFinite(v) ? v : d;
    }

    /** The test wind forced on a player (felt, m/s), or null. */
    public static Test test(ServerPlayer p) {
        Test t = TESTS.get(p.getUUID());
        if (t == null) return null;
        if (t.until() < p.level().getGameTime()) {
            TESTS.remove(p.getUUID());
            return null;
        }
        return t;
    }

    /** Forces a felt wind of {@code speed} m/s from {@code fromDeg} (0 north, 90 east) on a player for some ticks. */
    public static void setTest(ServerPlayer p, double speed, double fromDeg, long ticks) {
        double rad = Math.toRadians(fromDeg);
        // from north (−z) blows toward +z: u = −sin(from)·speed, v = cos(from)·speed
        float u = (float) (-Math.sin(rad) * speed), v = (float) (Math.cos(rad) * speed);
        TESTS.put(p.getUUID(), new Test(u, v, p.level().getGameTime() + ticks));
    }

    public static boolean clearTest(ServerPlayer p) {
        return TESTS.remove(p.getUUID()) != null;
    }

    /** The current storm zones (read-only). */
    public static List<Zone> zones() {
        return zones;
    }

    /** weather2's wind hazard values for a player (server thread). */
    static void report(ServerLevel level, ServerPlayer p, float[] v) {
        v[Column.EYE_GUARD] = ClothingTable.eyeGuard(p.getItemBySlot(EquipmentSlot.HEAD));
        v[Column.MOVE_SCALE] = movementScale(level);
        v[Column.MOB_DRIFT] = mobScale(level) > 0f ? 1f : 0f;
        // the server decides elytra drift (the client simulates the glide but must not choose it itself)
        v[Column.ELYTRA] = TerrainDiffusionConfig.windElytra() ? movementScale(level) : 0f;
    }

    // ------------------------------------------------------------------
    // Movement (both sides; called from the mixins)
    // ------------------------------------------------------------------

    /** Per-entity wind cache of server-simulated entities (refreshed every 40 ticks). */
    public static final class Cache {
        float u, v, gi;
        long next = Long.MIN_VALUE;
    }

    /** The fast path of every hook: false while nothing on this side can feel wind. */
    public static boolean active(Level level) {
        return level.isClientSide() ? ACTIVE_CLIENT : ACTIVE_SERVER;
    }

    /**
     * The wind an entity feels on the side that simulates it: {@code out} = {u, v (m/s, gusts in), strength}.
     * False when it feels none (not this side's, not the overworld, sheltered, off).
     */
    public static boolean windFor(Entity e, Cache cache, float[] out, boolean items) {
        Level level = e.level();
        if (level.dimension() != Level.OVERWORLD || !e.canSimulateMovement()) return false;
        if (level.isClientSide()) {
            ClientWind cw = CLIENT_WIND;
            return cw != null && cw.wind(e, out) && out[2] > 0f;
        }
        float scale = items ? itemScale : mobScale;
        if (scale <= 0f || e instanceof Player) return false;
        long now = level.getGameTime();
        if (now >= cache.next) {
            cache.next = (cache.next == Long.MIN_VALUE ? now + Math.floorMod(e.getId(), 40) : now + 40);
            refresh(e, cache);
        }
        if (cache.u == 0f && cache.v == 0f) return false;
        // gusts and lulls: a slow sway per entity
        double t = now + (e.getId() & 1023) * 7.3;
        double n = 0.6 * Math.sin(t * 0.21) + 0.4 * Math.sin(t * 0.57 + 1.7);
        float g = (float) Math.max(0.3, 1.0 + 1.5 * cache.gi * n);
        out[0] = cache.u * g;
        out[1] = cache.v * g;
        out[2] = scale;
        return true;
    }

    private static void refresh(Entity e, Cache cache) {
        cache.u = cache.v = 0f;
        Zone best = null;
        double bd = ZONE_RADIUS * ZONE_RADIUS;
        for (Zone z : zones) {
            double dx = z.x() - e.getX(), dz = z.z() - e.getZ(), d = dx * dx + dz * dz;
            if (d <= bd) {
                bd = d;
                best = z;
            }
        }
        if (best == null) return;
        float exposure = exposure(e.level(), e.getX(), e.getEyeY(), e.getZ());
        cache.u = best.u() * exposure;
        cache.v = best.v() * exposure;
        cache.gi = best.gi();
    }

    /** Open sky above the eye 1, only leaves above 0.5, a roof, rock or water above 0. */
    public static float exposure(Level level, double x, double eyeY, double z) {
        int bx = Mth.floor(x), bz = Mth.floor(z);
        int y = Mth.floor(eyeY);
        if (y >= level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz)) return 1f;
        if (y >= level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz)) return 0.5f;
        return 0f;
    }

    /** The entity's factor (players 1, mobs by size, leashed less), or 0 when it feels no wind. */
    public static double entityFactor(LivingEntity e) {
        if (e.isPassenger() || e.isInWater() || e.isInLava() || e.onClimbable()) return 0.0;
        if (e instanceof Player p) {
            if (p.isSpectator() || p.isCreative() || p.getAbilities().flying) return 0.0;
            return 1.0;
        }
        if (e instanceof Mob m) {
            if (m.isNoAi() || m instanceof EnderDragon || m instanceof WitherBoss) return 0.0;
            if (m.isNoGravity() && !m.onGround()) return 1.0;   // flyers (bees, parrots, bats) are blown about
            double k = WindHazard.mobK(m.getBbWidth());
            if (m.isLeashed()) k *= 0.3;
            return k;
        }
        return 0.0;
    }

    /**
     * Walking and jumping (LivingEntity#handleRelativeFrictionAndCalculateMovement, before vanilla's moveRelative):
     * adds the wind's push to the entity's motion and returns the speed multiplier of its own input.
     *
     * @param friction the block friction vanilla passes (1 in the air)
     */
    public static float walk(LivingEntity e, Cache cache, Vec3 input, float friction) {
        if (!active(e.level())) return 1f;
        double k = entityFactor(e);
        if (k <= 0.0) return 1f;
        float[] w = SCRATCH.get();
        if (!windFor(e, cache, w, false)) return 1f;
        double wu = w[0], wv = w[1];
        double u = WindHazard.cap(Math.hypot(wu, wv));
        if (u < 10.0) return 1f;
        double sk = w[2] * k;
        double nx = wu / Math.hypot(wu, wv), nz = wv / Math.hypot(wu, wv);
        // the input's world direction (as Entity#getInputVector)
        double ix = input.x, iz = input.z, il = Math.hypot(ix, iz);
        double mx = 0, mz = 0;
        boolean moving = il > 1e-4;
        float mult = 1f;
        if (moving) {
            float yaw = e.getYRot() * Mth.DEG_TO_RAD;
            double s = Mth.sin(yaw), c = Mth.cos(yaw);
            mx = (ix * c - iz * s) / il;
            mz = (iz * c + ix * s) / il;
            mult = (float) WindHazard.multiplier(u, mx * nx + mz * nz, sk);
        }
        double px, pz;
        if (e.onGround()) {
            double a = WindHazard.groundPush(u, sk) * WindHazard.slipperyScale(friction);
            if (e.isShiftKeyDown()) a *= 0.35;
            px = a * nx;
            pz = a * nz;
            if (moving) {   // the multiplier already handles head- and tailwind
                double along = px * mx + pz * mz;
                px -= along * mx;
                pz -= along * mz;
            }
            if (!(e instanceof Player)) {
                // mobs have no sneak back-off at edges: no push toward a drop, and idle mobs only lean
                if (!moving) {
                    px *= 0.5;
                    pz *= 0.5;
                }
                double r = e.getBbWidth() * 0.5 + 0.3;
                BlockPos below = BlockPos.containing(e.getX() + nx * r, e.getY() - 0.5, e.getZ() + nz * r);
                if (e.level().getBlockState(below).getCollisionShape(e.level(), below).isEmpty()) {
                    px = 0;
                    pz = 0;
                }
            }
        } else {
            Vec3 d = e.getDeltaMovement();
            double rx = nx * u / 20.0 - d.x, rz = nz * u / 20.0 - d.z;
            double sc = WindHazard.airScale(u, sk, Math.hypot(rx, rz));
            if (e.isShiftKeyDown()) sc *= 0.6;
            px = rx * sc;
            pz = rz * sc;
        }
        if (px != 0 || pz != 0) e.addDeltaMovement(new Vec3(px, 0, pz));
        return mult;
    }

    /** Elytra: a modest crosswind drift added to the gliding motion. */
    public static Vec3 glide(LivingEntity e, Cache cache, Vec3 motion) {
        if (!active(e.level()) || !elytraAllowed(e)) return motion;
        if (e instanceof Player p && (p.isCreative() || p.isSpectator())) return motion;
        float[] w = SCRATCH.get();
        if (!windFor(e, cache, w, false)) return motion;
        double sp = Math.hypot(w[0], w[1]);
        if (sp < 10.0) return motion;
        double a = w[2] * WindHazard.elytraPush(sp);
        return motion.add(a * w[0] / sp, 0, a * w[1] / sp);
    }

    /** Elytra drift is the server's switch: the gliding player simulates on the client, which reads it from weather2. */
    private static boolean elytraAllowed(LivingEntity e) {
        if (!e.level().isClientSide()) return TerrainDiffusionConfig.windElytra();
        float s = ClientWeather.w2(Column.ELYTRA);
        return Float.isFinite(s) && s > 0f;
    }

    /** Boats on open water drift with the wind. */
    public static void boat(Entity boat, Cache cache) {
        if (!active(boat.level())) return;
        float[] w = SCRATCH.get();
        if (!windFor(boat, cache, w, false)) return;
        double sp = Math.hypot(w[0], w[1]);
        if (sp < 12.0) return;
        double a = w[2] * WindHazard.boatPush(sp);
        boat.addDeltaMovement(new Vec3(a * w[0] / sp, 0, a * w[1] / sp));
    }

    /** Dropped items blow about from Beaufort 9 (server, opt-in). */
    public static void item(Entity item, Cache cache) {
        if (!ACTIVE_SERVER || itemScale <= 0f || item.level().isClientSide() || item.isInWater() || item.isInLava()) return;
        float[] w = SCRATCH.get();
        if (!windFor(item, cache, w, true)) return;
        double u = WindHazard.cap(Math.hypot(w[0], w[1]));
        if (u < 20.8) return;
        double nx = w[0] / Math.hypot(w[0], w[1]), nz = w[1] / Math.hypot(w[0], w[1]);
        Vec3 d = item.getDeltaMovement();
        double rx = nx * u / 20.0 - d.x, rz = nz * u / 20.0 - d.z;
        double sc = 0.6 * WindHazard.airScale(u, w[2], Math.hypot(rx, rz));
        item.addDeltaMovement(new Vec3(rx * sc, 0, rz * sc));
        // the client runs item physics without wind: send the motion now and then so it does not snap at each sync
        if (((item.tickCount + item.getId()) & 3) == 0) item.needsSync = true;
    }

    private static final ThreadLocal<float[]> SCRATCH = ThreadLocal.withInitial(() -> new float[3]);

    // ------------------------------------------------------------------
    // Blowing material at the ground (shared by the client's sampler and the readout)
    // ------------------------------------------------------------------

    /** Sample kinds in an accumulator: sand, dust, snow, red (of the sand and dust), samples. */
    public static final int SAND = 0, DUST = 1, SNOW = 2, RED = 3, N = 4;

    /** Adds the top block of column (x, z) to {@code acc} (sand, dust, snow weights and redness). */
    public static void sampleColumn(Level level, int x, int z, float[] acc) {
        acc[N] += 1f;
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        if (top <= level.getMinY()) return;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, top, z);
        BlockState s = level.getBlockState(pos);
        // look through grass, dead bushes and the like to the ground
        if (!s.is(WIND_SNOW) && s.canBeReplaced() && s.getFluidState().isEmpty()) {
            pos.setY(top - 1);
            s = level.getBlockState(pos);
        }
        if (!s.getFluidState().isEmpty()) return;
        if (s.is(WIND_SNOW)) acc[SNOW] += 1f;
        else if (s.is(WIND_SAND)) {
            acc[SAND] += 1f;
            if (s.is(Blocks.RED_SAND)) acc[RED] += 1f;
        } else if (s.is(WIND_DUST)) {
            float wgt = s.is(BlockTags.TERRACOTTA) ? 0.6f : s.is(Blocks.GRAVEL) || s.is(Blocks.SUSPICIOUS_GRAVEL) ? 0.3f : 1f;
            acc[DUST] += wgt;
            if (s.is(BlockTags.TERRACOTTA)) acc[RED] += wgt;
        }
    }

    /**
     * Fractions of sand, dust and snow upwind of (x, z) at once ({@code n} columns in a ±50° sector 4–48 blocks
     * upwind, plus the feet), with the biome boost; {@code {sand, dust, snow, red}}. For the readout.
     */
    public static float[] fetch(Level level, double x, double z, double wu, double wv, int n, float snowDepthM) {
        float[] acc = new float[5];
        double sp = Math.hypot(wu, wv);
        double ux = sp > 0.1 ? -wu / sp : 1, uz = sp > 0.1 ? -wv / sp : 0;
        java.util.Random r = new java.util.Random(Double.doubleToLongBits(x * 31 + z));
        sampleColumn(level, Mth.floor(x), Mth.floor(z), acc);
        for (int i = 0; i < n; i++) {
            double ang = Math.toRadians((r.nextDouble() * 2 - 1) * 50), dist = 4 + r.nextDouble() * 44;
            double c = Math.cos(ang), s = Math.sin(ang);
            double dx = ux * c - uz * s, dz = uz * c + ux * s;
            sampleColumn(level, Mth.floor(x + dx * dist), Mth.floor(z + dz * dist), acc);
        }
        float[] out = fractions(acc);
        boost(level, x, z, snowDepthM, out);
        return out;
    }

    /** {sand, dust, snow, red share} of an accumulator. */
    public static float[] fractions(float[] acc) {
        float n = Math.max(1f, acc[N]);
        float sd = acc[SAND] + acc[DUST];
        return new float[]{acc[SAND] / n, acc[DUST] / n, acc[SNOW] / n, sd > 0 ? acc[RED] / sd : 0f};
    }

    /** Deserts and badlands at the feet lift sand; snowy and icy biomes with snow on the ground blow it. */
    public static void boost(Level level, double x, double z, float snowDepthM, float[] f) {
        BlockPos at = BlockPos.containing(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, Mth.floor(x), Mth.floor(z)), z);
        var biome = level.getBiome(at);
        if (biome.is(IS_DESERT)) f[0] = Math.max(f[0], 0.5f);
        if (biome.is(IS_BADLANDS)) {
            f[0] = Math.max(f[0], 0.5f);
            f[3] = Math.max(f[3], 0.7f);
        }
        if ((biome.is(IS_SNOWY) || biome.is(IS_ICY)) && Float.isFinite(snowDepthM) && snowDepthM > 0.02f) f[2] = Math.max(f[2], 0.6f);
    }

    /** Particulate sources for the eyes: {rain, falling snow, blowing snow, sand, dust} for the given inputs. */
    public static double[] particulates(double u, double precipMmH, int ptype, boolean raining, double blowingSnowW2,
                                        double shelter, float[] fetch, double tC, double wet) {
        double pRain = 0, pSnow = 0;
        if (raining && Double.isFinite(precipMmH)) {
            if (ptype == 1 || ptype == 3 || ptype == 4) pRain = WindHazard.drivingRain(precipMmH, u);
            if (ptype == 2) pSnow = WindHazard.fallingSnow(precipMmH, u);
            if (ptype == 3) pSnow = 0.5 * WindHazard.fallingSnow(precipMmH, u);
        }
        double bs = Double.isFinite(blowingSnowW2) ? blowingSnowW2 * shelter : 0;
        bs = Math.max(bs, WindHazard.blowingSnow(fetch[2], u, tC, false));
        double dry = WindHazard.dryness(wet);
        double sand = WindHazard.sand(fetch[0], dry, u);
        double dust = WindHazard.dust(fetch[1], dry, u);
        return new double[]{pRain, pSnow, bs, sand, dust};
    }
}
