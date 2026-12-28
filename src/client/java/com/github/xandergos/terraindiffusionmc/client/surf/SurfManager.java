package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import com.github.xandergos.terraindiffusionmc.client.shader.waves.SeaStates;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.world.RiverFlowSync;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.WaterDrag;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Looks after the surf around the player: finds the shore, keeps the ground under the water ({@link Bathymetry}), has the
 * waves' paths ({@link SurfField}) and each frame's surface ({@link SurfMesh}) made on a worker thread, and lets the water move the
 * player. Away from any sea or lake it only looks for water around the player once a second. The rivers' surface
 * ({@link RiverSurface}) is made here too: a shader pack reads it as a texture, and without one the mesh carries the
 * streaks and foam that run with the water.
 */
public final class SurfManager {
    /** Height of a source block's surface over its floor. */
    static final float SURFACE = 8f / 9f;
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc/surf");

    /** A frame's surface, ready to upload. */
    static final class Frame {
        final SurfVertices data = new SurfVertices();
        /** Another one with each surface that is written into it. */
        long number;
        /** The water's velocity at the player (blocks/s; x, z, its surface's upward) and its height there; NaN away from the surf. */
        final double[] swim = new double[3];
        float swimHeight = Float.NaN;
        List<SurfMesh.Impact> impacts = List.of();
        SurfSound.Heard heard;
        long nanos;
        /** What a frame with rivers alone was made of: it serves until the viewer has gone some blocks. */
        RiverSurface alone;
        /** {@link RiverSurface#looks} of the river it was made with. */
        int looks;
        double eyeX, eyeZ;
    }

    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Terrain Diffusion surf");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    /** The frames' own thread: a new field (some 10 ms) must not hold them up. */
    private static final ExecutorService FRAMES = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Terrain Diffusion surf frames");
        t.setDaemon(true);
        return t;
    });

    private static final Bathymetry GROUND = new Bathymetry();
    private static long ticks;
    private static boolean failed;

    // the water found
    private static boolean water;
    private static int waterY, tint = 0x3F76E4;
    private static double waterX, waterZ, waterAway;
    /** The wind at the shore (m/s), without its gusts. */
    private static float shoreU, shoreV;
    private static final float[] UVI = new float[3];

    // the field: made on the worker, handed to the frames
    private static Future<SurfField> fieldJob;
    private static volatile SurfField field;
    private static int fieldVersion = -1;
    private static long fieldTick;
    private static double fieldX, fieldZ;
    /** After one that could not be made: how long the next waits (ticks), and until when. */
    private static final int AGAIN = 40;
    private static long fieldHold, riverHold;
    private static ClientSettings.Surf fieldQuality;

    // the frames: the mesh and the waves belong to the frames' thread
    private static final SurfMesh MESH = new SurfMesh();
    private static final SurfTrain TRAIN = new SurfTrain(0x5EA57A7EL);
    private static Future<Frame> frameJob;
    /** The surface that is drawn, the one the job writes into and one whose buffers wait for the next (render thread). */
    private static Frame shown, writing, spare;
    private static long frames;
    /** The waves' clock (s): stops with the game's pause. */
    private static double clock;
    /** When the surface shown came. */
    private static double shownAt;
    private static long clockNanos;
    private static double lastDt = 0.016;
    /** What the last surface was made for. */
    private static double builtAt = Double.NEGATIVE_INFINITY;
    private static float builtYaw, builtPitch;
    private static Vec3 builtEye = Vec3.ZERO;

    // rivers
    private static Future<RiverSurface> riverJob;
    private static volatile RiverSurface river;
    private static long riverTick, riverStamp;
    private static float riverFlood;
    private static int riverRevision;
    private static SurfField riverField;
    private static int riverTint = 0x3F76E4;
    /** How far a river's streaks are drawn without a shader pack (blocks). */
    private static final int RIVER_RADIUS = 56;
    /** How many of the rivers' falls are looked at in the world each tick. */
    private static final int FALLS_A_TICK = 300;

    /** Impacts of the last second for the sounds: {tick, x, z, height}. */
    private static final Deque<double[]> IMPACTS = new ArrayDeque<>();
    /** What the surf sounds like now, and the short sounds that have come up since they were last asked for. */
    private static SurfSound.Heard heard = SurfSound.Heard.NOTHING;
    private static long heardAt;
    private static final List<SurfSound.Shot> SHOTS = new ArrayList<>();

    private SurfManager() {
    }

    public static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(SurfManager::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(SurfManager::reset));
        SurfRenderer.init();
    }

    /** Keeps the buffers of a surface that is no longer drawn for the next one; with some kept already they are freed. */
    private static void drop(Frame f) {
        if (f == null) return;
        if (spare == null) spare = f;
        else f.data.free();
    }

    /** Frees the buffers of all surfaces; those a job still writes into only after it, on its thread. */
    private static void release() {
        if (writing != null) {
            SurfVertices last = writing.data;
            if (frameJob != null) FRAMES.execute(last::free);
            else last.free();
        }
        if (shown != null) shown.data.free();
        if (spare != null) spare.data.free();
        frameJob = null;
        shown = writing = spare = null;
    }

    /** No surf until the world is left: it cannot be drawn here at all. */
    static void fail(Throwable e) {
        if (!failed) LOG.warn("The surf is off for this session", e);
        failed = true;
    }

    private static long troubleNanos;
    private static int troubles;

    /**
     * One surface, field or river could not be made: it is left out and the next is tried as ever. Told at most once a minute,
     * with the sea it was made for.
     */
    static void skip(Throwable e) {
        troubles++;
        long now = System.nanoTime();
        if (troubleNanos != 0 && now - troubleNanos < 60_000_000_000L) return;
        troubleNanos = now == 0 ? 1 : now;
        SurfField f = field;
        String sea = f == null ? "no sea" : String.format(java.util.Locale.ROOT, "waves of %.2f blocks and %.1f s going %.0f degrees, the shore lies at %.0f degrees (from east towards south), at %.0f %.0f",
                f.sea.hs(), f.sea.tp(), Math.toDegrees(f.sea.dir()), f.shoreward(fieldX, fieldZ), fieldX, fieldZ);
        LOG.warn("A piece of the surf could not be made and is left out ({} since the last such message; {})", troubles, sea, e);
        troubles = 0;
    }

    private static void reset() {
        release();
        GROUND.clear();
        fieldJob = null;
        riverJob = null;
        Wakes.reset();
        water = false;
        WATER_TINT.zero();
        field = null;
        fieldVersion = -1;
        river = null;
        riverField = null;
        IMPACTS.clear();
        SHOTS.clear();
        heard = SurfSound.Heard.NOTHING;
        failed = false;
        fieldHold = riverHold = 0;
    }

    /** Whether the surf's sheet is drawn now: the setting, the weather, the overworld, vanilla or a pack that knows it. */
    static boolean wanted(ClientLevel level) {
        return !failed && ClientSettings.surf() != ClientSettings.Surf.OFF && level != null && level.dimension() == Level.OVERWORLD
                && ClientWeather.active() && SurfRenderer.canDraw();
    }

    private static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null) return;
        ticks++;
        try {
            Entity eye = mc.getCameraEntity() == null ? player : mc.getCameraEntity();
            tint(level, eye);
            rivers(level, eye);
            if (!wanted(level)) {
                field = null;
                fieldVersion = -1;
                release();
                return;
            }
            surf(level, eye);
            if (!mc.isPaused()) push(player);
        } catch (RuntimeException e) {
            skip(e);
        } catch (LinkageError e) {
            fail(e);
        }
    }

    /** The tint of the water near the camera (sRGB 0..1), for what a shader pack shows through it. */
    private static final org.joml.Vector3f WATER_TINT = new org.joml.Vector3f(), TINT_NOW = new org.joml.Vector3f();

    public static org.joml.Vector3f waterTint() {
        return WATER_TINT;
    }

    private static void tint(ClientLevel level, Entity eye) {
        if (ticks % 10 == 1) {
            BlockPos at = water ? new BlockPos((int) waterX, waterY, (int) waterZ) : eye.blockPosition();
            int c = net.minecraft.client.renderer.BiomeColors.getAverageWaterColor(level, at);
            TINT_NOW.set((c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f);
        }
        if (WATER_TINT.lengthSquared() == 0) WATER_TINT.set(TINT_NOW);
        else WATER_TINT.lerp(TINT_NOW, 0.1f);
    }

    // --- the sea around the player ------------------------------------------------------------------

    private static void surf(ClientLevel level, Entity eye) {
        ClientSettings.Surf q = ClientSettings.surf();
        double px = eye.getX(), pz = eye.getZ();
        if (ticks % 20 == 1) {
            findWater(level, px, eye.getY(), pz, q.radius + 24);
            // the wind that is felt there, behind hills and round headlands, not the open one
            ClientWeather.windAt(waterX, waterY + 4, waterZ, UVI);
            float ease = field == null ? 1 : 0.1f;
            shoreU += (UVI[0] - shoreU) * ease;
            shoreV += (UVI[1] - shoreV) * ease;
        }
        if (!water) {
            field = null;
            fieldVersion = -1;
            return;
        }
        GROUND.scan(level, (int) Math.floor(px) >> 4, (int) Math.floor(pz) >> 4, SurfField.N / 32, waterY, ticks, field == null ? 24 : 8);
        if (fieldJob != null) {
            if (!fieldJob.isDone()) return;
            SurfField f = result(fieldJob);
            fieldJob = null;
            if (f != null) {
                field = f;
            } else {
                fieldVersion = -1;
                fieldHold = ticks + AGAIN;
            }
        }
        if (ticks < fieldHold) return;
        double moved = Math.hypot(px - fieldX, pz - fieldZ);
        SurfField.Sea sea = sea(px, pz);
        if (sea.hs() <= SurfMesh.LEAST) {
            field = null;
            fieldVersion = -1;
            return;
        }
        long since = ticks - fieldTick;
        boolean due = fieldVersion < 0 && !GROUND.missing || moved > 22 && since > 10 || fieldQuality != q
                || GROUND.version != fieldVersion && !GROUND.missing && since > 60
                || field != null && since > 160 && changed(field.sea, sea);
        if (!due) return;
        int ox = (int) Math.floor(px) - SurfField.N / 2, oz = (int) Math.floor(pz) - SurfField.N / 2;
        byte[] bed = new byte[SurfField.N * SurfField.N], rough = bed.clone();
        float[] ground = GROUND.window(ox, oz, bed, rough);
        fieldVersion = GROUND.version;
        fieldTick = ticks;
        fieldX = px;
        fieldZ = pz;
        fieldQuality = q;
        SurfField before = field;
        fieldJob = WORK.submit(() -> {
            SurfField f = new SurfField(ox, oz, ground, sea, (x, z) -> ClientWeather.waterKindAt((int) Math.floor(x), (int) Math.floor(z)) == 0,
                    q.spacing, px, pz, q.radius + 12);
            f.bed = bed;
            f.rough = rough;
            f.follow(before);
            return f;
        });
    }

    /** The sea or lake nearest to the player with room for waves, on a grid around him. */
    private static void findWater(ClientLevel level, double px, double py, double pz, double reach) {
        double best = Double.MAX_VALUE;
        boolean found = false;
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int d = 0; d < 289; d++) {
            int x = (int) Math.floor(px) + (d % 17 - 8) * 12, z = (int) Math.floor(pz) + (d / 17 - 8) * 12;
            double away = Math.hypot(x - px, z - pz);
            if (away > reach) continue;
            byte kind = ClientWeather.waterKindAt(x, z);
            if (kind != 1 && kind != 2 || !level.hasChunk(x >> 4, z >> 4)) continue;
            // the sea counts before a lake a little nearer
            double score = away + (kind == 1 ? 0 : 60);
            if (score >= best) continue;
            int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            at.set(x, y, z);
            if (!level.getFluidState(at).is(FluidTags.WATER) || !level.getFluidState(at).isSource()) continue;
            best = score;
            found = true;
            waterX = x;
            waterZ = z;
            waterY = y;
            waterAway = away;
        }
        water = found && Math.abs(py - waterY) < 96;
        if (water) tint = net.minecraft.client.renderer.BiomeColors.getAverageWaterColor(level, at.set((int) waterX, waterY, (int) waterZ));
    }

    /** The waves that come to this shore, in blocks. */
    private static SurfField.Sea sea(double px, double pz) {
        double hs = 0, tp = 3, dir = Math.atan2(ClientWeather.openWindV(), ClientWeather.openWindU()), spread = 6;
        var page = ClientWeather.pages().air();
        SeaStates.step(page);
        double[] s = page == null ? null : SeaStates.memory().at(waterX, waterZ, page.cellBlocks);
        if (s != null) {
            boolean swell = s[3] * s[3] * Math.max(s[4], 1) > s[0] * s[0] * Math.max(s[1], 1);
            hs = Math.hypot(s[0], s[3]);
            tp = swell ? s[4] : s[1];
            dir = swell ? s[5] : s[2];
            spread = swell ? 20 : 6;
        }
        double mpb = WeatherShaderBridge.waveMetresPerBlock(), scale = WeatherShaderBridge.metresPerBlock() / mpb;
        // on a calm day the water still laps
        hs = Math.max(0.07, Math.min(4.5, hs / mpb));
        tp = Math.max(2.2, Math.min(18, tp));
        return new SurfField.Sea(hs, tp, dir, spread, 9.81 / mpb, Math.max(1, Math.min(8, scale)));
    }

    private static boolean changed(SurfField.Sea a, SurfField.Sea b) {
        double turn = Math.abs(Math.atan2(Math.sin(a.dir() - b.dir()), Math.cos(a.dir() - b.dir())));
        return Math.abs(a.hs() / b.hs() - 1) > 0.12 || Math.abs(a.tp() / b.tp() - 1) > 0.08 || turn > Math.toRadians(6) || a.g() != b.g();
    }

    // --- frames -----------------------------------------------------------------------------------

    /** Seconds on the waves' clock, for the shaders' running water. */
    public static double clock() {
        return clock;
    }

    /** Steps the clock; once a frame, or whenever some 3 ms have gone since. */
    public static void stepClock() {
        long now = System.nanoTime();
        if (clockNanos == 0) clockNanos = now;
        if (now - clockNanos < 3_000_000L) return;
        double dt = Math.min(0.25, (now - clockNanos) / 1e9);
        clockNanos = now;
        if (Minecraft.getInstance().isPaused()) return;
        clock += dt;
        lastDt = 0.8 * lastDt + 0.2 * Math.min(0.1, dt);
    }

    /** The surface for this frame, null without any; asks for the next. Render thread. */
    static Frame frame(Camera camera) {
        Vec3 eye = camera.position();
        stepClock();
        SurfField f = field;
        if (frameJob != null && frameJob.isDone()) {
            Frame done = result(frameJob), into = writing;
            frameJob = null;
            writing = null;
            if (done == null) {
                // the last one stays, but no wave stands still for long: then the water lies as it does without the surf
                drop(into);
                FRAMES.execute(() -> MESH.setField(null));   // (the next begins anew)
                if (shown != null && clock - shownAt > 0.5) {
                    drop(shown);
                    shown = null;
                }
            } else {
                shownAt = clock;
                drop(shown);
                shown = done;
                for (SurfMesh.Impact i : done.impacts) IMPACTS.add(new double[]{ticks, i.x(), i.z(), i.height(), i.rock() ? 1 : 0});
                while (IMPACTS.size() > 200) IMPACTS.removeFirst();
                if (done.heard != null) {
                    heard = done.heard;
                    heardAt = ticks;
                    if (SHOTS.size() < 400) SHOTS.addAll(heard.shots());
                }
            }
        }
        boolean vanilla = SurfRenderer.vanilla();
        // (a pack that knows the rivers draws them, and what falls over their steps, on the game's own water: td_photon_fall.glsl)
        RiverSurface r = vanilla && river != null && river.rivers ? river : null;
        if (f == null && r == null) {
            drop(shown);
            shown = null;
            return null;
        }
        if (f == null && shown != null && shown.alone == r && shown.looks == r.looks && Math.hypot(eye.x - shown.eyeX, eye.z - shown.eyeZ) < 3) return shown;
        // the waves need no more than some 70 surfaces a second, and none while the game is paused
        boolean turned = Math.abs(camera.yRot() - builtYaw) + Math.abs(camera.xRot() - builtPitch) > 4 || eye.distanceToSqr(builtEye) > 0.25;
        if (frameJob == null && (shown == null || f == null || turned || Math.abs(clock + lastDt - builtAt) > 1 / 75.0)) {
            builtAt = clock + lastDt;
            builtYaw = camera.yRot();
            builtPitch = camera.xRot();
            builtEye = eye;
            Frame into = spare != null ? spare : new Frame();
            spare = null;
            writing = into;
            into.number = ++frames;
            into.looks = r == null ? 0 : r.looks;
            ClientSettings.Surf q = ClientSettings.surf();
            boolean foam = ClientSettings.waveFoam();
            double at = builtAt;
            // no further than the chunks are drawn, and a flat sea laps only near the viewer
            double radius = reach(f);
            double far = radius;
            var window = Minecraft.getInstance().getWindow();
            double high = Math.toRadians(camera.getFov() * 0.5), wide = Math.atan(Math.tan(high) * window.getWidth() / Math.max(1, window.getHeight()));
            float[] view = f == null ? null : SurfMesh.planes(Math.toRadians(camera.yRot() + 90), Math.toRadians(-camera.xRot()), wide, high, Math.toRadians(12));
            float still = waterY + SURFACE;
            int colour = tint, riverColour = riverTint;
            float[] sprite = SurfRenderer.waterSprite();
            float wu = ClientWeather.openWindU(), wv = ClientWeather.openWindV(), su = shoreU, sv = shoreV, metres = (float) WeatherShaderBridge.waveMetresPerBlock();
            Entity me = Minecraft.getInstance().player;
            Entity body = me != null && me.getVehicle() != null ? me.getVehicle() : me;
            double bx = body == null ? 0 : body.getX(), bz = body == null ? 0 : body.getZ();
            frameJob = FRAMES.submit(() -> {
                long t0 = System.nanoTime();
                if (MESH.field() != f) MESH.setField(f);
                if (f != null) {
                    double[] span = f.span();
                    TRAIN.crests(f.sea.tp(), f.sea.g(), f.sea.spread());
                    TRAIN.advance(at - span[1] - 28, at - span[0] + 1 + 0.15 * f.sea.tp(), f.sea.hs(), f.sea.tp(), Math.max(0, Math.min(1, (f.sea.spread() - 6) / 14)));
                }
                MESH.windX = wu * 0.6f;
                MESH.windZ = wv * 0.6f;
                MESH.metres = metres;
                MESH.shoreU = su;
                MESH.shoreV = sv;
                MESH.view = view;
                MESH.drops = q.drops;
                MESH.nearFirst = !vanilla;   // (the own shader draws the depth first)
                MESH.build(TRAIN, at, eye.x, eye.y, eye.z, still, far, foam);
                if (r != null) {
                    MESH.rivers(r, eye.x, eye.z, RIVER_RADIUS);
                    MESH.falls(r, eye.x, eye.z, 2 * RIVER_RADIUS);
                }
                into.swimHeight = f == null ? Float.NaN : MESH.water(TRAIN, at, bx, bz, into.swim);
                into.heard = f == null ? null : MESH.heard;
                into.impacts = MESH.impacts.isEmpty() ? List.of() : new ArrayList<>(MESH.impacts);
                into.data.write(MESH, colour, riverColour, sprite[0], sprite[1]);
                into.alone = f == null ? r : null;
                into.eyeX = eye.x;
                into.eyeZ = eye.z;
                into.nanos = System.nanoTime() - t0;
                return into;
            });
        }
        return shown;
    }

    static <T> Future<T> work(java.util.concurrent.Callable<T> job) {
        return WORK.submit(job);
    }

    static <T> T result(Future<T> job) {
        try {
            return job.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof LinkageError) fail(e.getCause());
            else skip(e.getCause());
        }
        return null;
    }

    /** The highest wave (metres) that broke within {@code r} blocks of (x, z) in the last tick; 0 none, NaN: no surf is drawn there. */
    public static float brokeNear(double x, double z, double r) {
        SurfField f = field;
        if (f == null || shown == null || Math.hypot(x - fieldX, z - fieldZ) > ClientSettings.surf().radius) return Float.NaN;
        float best = 0;
        for (double[] i : IMPACTS) {
            if (ticks - i[0] <= 1 && Math.hypot(i[1] - x, i[2] - z) < r) best = Math.max(best, (float) i[3]);
        }
        return best * (float) WeatherShaderBridge.waveMetresPerBlock();
    }

    /** What the ear has of the drawn surf in this tick; null: none is drawn here. */
    public static SurfSound.Heard heard() {
        if (field == null || shown == null || ticks - heardAt > 10) {
            SHOTS.clear();
            return null;
        }
        SurfSound.Heard now = new SurfSound.Heard(heard.sections(), List.copyOf(SHOTS), heard.inside(), heard.radius(), heard.drowned(), heard.edges(), heard.shore());
        SHOTS.clear();
        return now;
    }

    /** The shore of the drawn surf; null: none is drawn here. */
    public static SurfSound.Shore shore() {
        return field == null || shown == null || ticks - heardAt > 10 ? null : heard.shore();
    }

    // --- the swimmer --------------------------------------------------------------------------------

    /** The surf carries the player, and the boat he steers, whose movement is this client's. */
    private static void push(LocalPlayer p) {
        float strength = RiverFlowSync.surfPush();
        Frame f = shown;
        if (strength <= 0 || f == null || Float.isNaN(f.swimHeight) || p.isSpectator() || p.getAbilities().flying) return;
        Entity e = p.getVehicle() instanceof AbstractBoat b && b.getControllingPassenger() == p ? b : p.isPassenger() ? null : p;
        if (e == null || !e.isInWater() || Math.abs(e.getY() - waterY) > 6) return;
        double k = strength / WaterDrag.BLOCKS_PER_METRE, wave = Math.max(0, f.swimHeight), under = Math.max(0.1, e.getFluidHeight(FluidTags.WATER));
        if (e == p && wave > 0.02) {
            // (the wave stands over the still water, which is all the game knows)
            under = Math.min(waterY + SURFACE + wave - p.getY(), p.getBbHeight());
            SurfField g = field;
            float ground = g == null ? Float.NaN : g.groundAt(p.getX(), p.getZ());
            double feet = Float.isNaN(ground) ? 0 : Math.max(0, p.getY() - (waterY + SURFACE + ground));
            WaterDrag.lift(p, f.swim[0] * strength, f.swim[1] * strength, f.swim[2] * strength, wave, Math.max(0, under), feet);
        }
        WaterDrag.push(e, f.swim[0] * k, f.swim[1] * k, Math.max(0.1, under));
    }

    // --- rivers ------------------------------------------------------------------------------------

    private static void rivers(ClientLevel level, Entity eye) {
        if (riverJob != null) {
            if (!riverJob.isDone()) return;
            RiverSurface r = result(riverJob);
            riverJob = null;
            if (r != null) river = r;
            else riverHold = ticks + AGAIN;
        }
        wakes(level, eye);
        if (river != null && SurfRenderer.vanilla()) river.look(level, FALLS_A_TICK);   // (for SurfMesh.falls)
        if (ticks % 5 != 0 || ticks < riverHold) return;
        if (level.dimension() != Level.OVERWORLD || !SurfRenderer.packKnows() && !(SurfRenderer.vanilla() && wanted(level))) {
            river = null;
            return;
        }
        RiverSurface r = river;
        SurfField f = field;
        float flood = RiverFlowSync.floodAt(level, eye.getX(), eye.getZ());
        long stamp = RiverWater.isActive() ? LocalTerrainProvider.cacheStamp() : 0;
        long since = ticks - riverTick;
        int cx = (int) Math.floor(eye.getX()), cz = (int) Math.floor(eye.getZ());
        boolean far = r == null || Math.max(Math.abs(cx - r.ox - RiverSurface.N / 2), Math.abs(cz - r.oz - RiverSurface.N / 2)) > 24;
        if (!(far || f != riverField || since > 40 && (stamp != riverStamp || riverRevision != RiverFlowSync.revision())
                || since > 100 && Math.abs(flood - riverFlood) > 0.05f * riverFlood)) return;
        riverTick = ticks;
        riverFlood = flood;
        riverStamp = stamp;
        riverRevision = RiverFlowSync.revision();
        riverField = f;
        riverTint = net.minecraft.client.renderer.BiomeColors.getAverageWaterColor(level, eye.blockPosition());
        int ox = cx - RiverSurface.N / 2, oz = cz - RiverSurface.N / 2;
        float strength = Math.max(0.3f, RiverWater.isActive() ? TerrainDiffusionConfig.riverCurrent() : RiverFlowSync.remoteStrength());
        double reach = reach(f) + 26;   // (the sheet goes with the viewer, this is made anew every 24 blocks)
        int seaTop = level.getSeaLevel() - 1;
        riverJob = WORK.submit(() -> new RiverSurface(ox, oz, RiverWater::flow, flood, strength, f, reach, seaTop));
    }

    /** What stands in the river: its waves, foam and slack ({@link Wakes}), wherever a shader pack shows the river's surface. */
    private static void wakes(ClientLevel level, Entity eye) {
        RiverSurface r = river;
        if (r == null || ClientSettings.riverWakes() == ClientSettings.RiverWakes.OFF || !SurfRenderer.packKnows()) return;
        Wakes.prepare();
        if (!r.rivers) return;
        float strength = Math.max(0.3f, RiverWater.isActive() ? TerrainDiffusionConfig.riverCurrent() : RiverFlowSync.remoteStrength());
        Wakes.tick(level, eye.getX(), eye.getZ(), riverFlood, strength, ticks);
    }

    /** How far the surf is drawn round the viewer (blocks). */
    private static double reach(SurfField f) {
        double radius = Math.min(ClientSettings.surf().radius, Minecraft.getInstance().options.getEffectiveRenderDistance() * 16 - 8);
        return f != null && f.sea.hs() < 0.15 ? Math.min(radius, 40) : radius;
    }

    /** A shader pack's program that reads {@code uRiverTex} is being made (Iris). */
    public static void packAsks() {
        SurfIris.packAsks();
    }

    /** Its texels ({@link RiverSurface#N} square, RGBA) and corner for the bridge; null without. */
    public static float[] riverTexels() {
        RiverSurface r = river;
        return r == null ? null : r.texels;
    }

    /** Its falls ({@link RiverSurface#lips}); from the same call's array. */
    public static float[] riverLips(float[] texels) {
        RiverSurface r = river;
        return r == null || r.texels != texels ? null : r.lips;
    }

    /** What the sea does in the same columns ({@link RiverSurface#sea}); from the same call's array. */
    public static float[] riverSea(float[] texels) {
        RiverSurface r = river;
        return r == null || r.texels != texels ? null : r.sea;
    }

    /** The sea's bed there ({@link RiverSurface#bed}); from the same call's array. */
    public static short[] riverBed(float[] texels) {
        RiverSurface r = river;
        return r == null || r.texels != texels ? null : r.bed;
    }

    public static int riverSize() {
        return RiverSurface.N;
    }

    /** The corner (blocks) of {@link #riverTexels}; both from the same call's array. */
    public static int[] riverCorner(float[] texels) {
        RiverSurface r = river;
        return r == null || r.texels != texels ? null : new int[]{r.ox, r.oz};
    }
}
