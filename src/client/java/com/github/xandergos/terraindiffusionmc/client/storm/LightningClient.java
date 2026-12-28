package com.github.xandergos.terraindiffusionmc.client.storm;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import com.github.xandergos.terraindiffusionmc.client.shader.WorldOrigin;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.FlashEnvelope;
import com.github.xandergos.terraindiffusionmc.weather.LightningEvent;
import com.github.xandergos.terraindiffusionmc.weather.LightningPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The lightning the client shows (client thread): the flashes the server schedules ({@code weather_lightning1}, the
 * same for every player), plus a flash for every bolt entity that is not one of them (commands, tridents). Each flash
 * lights the shader pack's clouds ({@link #frame}: the 16 brightest go to {@code uLightningTex}), the land
 * ({@code uLightningAmbient}) and, without shaders, vanilla's sky ({@link #vanillaSkyFlash}); when it shows, its
 * thunder is queued in {@link ThunderSoundScheduler}, and vanilla's own instant thunder is muted.
 *
 * <p>Photosensitivity ({@code ClientSettings.lightningFlash}, {@code gentleFlashes}, vanilla's Hide Lightning Flashes)
 * applies here, so every path obeys it: 0 % or Hide shows no flash anywhere; gentle turns each flash into one slow
 * pulse at half strength and lets at most three pulses begin in any second (the rest are not shown; their thunder is
 * still heard).
 */
public final class LightningClient {
    private LightningClient() {}

    public static final int MAX_FLASHES = 16;
    /** Without a {@code weather_lightning1} for this long (ms) the server is taken not to send any. */
    /** Unpaused client ticks without a lightning message after which the server is taken not to send any (60 s). */
    private static final int SERVER_SILENT_TICKS = 1200;
    /** The diffusion length of a flash's light in cloud (m): the glow's radius in the texture. */
    private static final float GLOW_M = 2_500f;

    /** A flash: its event, when it starts (ticks), its envelope and where its light is (blocks). */
    static final class Flash {
        final LightningEvent e;
        final double start;
        final FlashEnvelope env;
        final double x, y, z, groundY;     // light centre (CG: the channel's top), the ground under it
        final double tailX, tailZ, dirX, dirZ, lengthBlocks;   // cloud-to-cloud: start and direction
        boolean shown, folded, matched;

        Flash(LightningEvent e, double start, FlashEnvelope env, double x, double y, double z, double groundY, double lengthBlocks) {
            this.e = e;
            this.start = start;
            this.env = env;
            this.x = x;
            this.y = y;
            this.z = z;
            this.groundY = groundY;
            this.tailX = x;
            this.tailZ = z;
            this.dirX = Math.cos(e.heading());
            this.dirZ = Math.sin(e.heading());
            this.lengthBlocks = lengthBlocks;
        }
    }

    private static final List<Flash> FLASHES = new ArrayList<>();
    /** The gentle pulses' limiter. */
    private static final FlashEnvelope.Limiter PULSES = new FlashEnvelope.Limiter();
    /** Unpaused client ticks since the last lightning message (a pause does not count as silence). */
    private static int silentTicks = Integer.MAX_VALUE;
    private static long received;

    // per frame (render thread reads, client thread writes: both are the main thread in Minecraft)
    private static final float[] TEXELS = new float[MAX_FLASHES * 2 * 4];
    private static int count;
    private static float ambient, brightest;
    private static final float[] BRIGHTEST_POS = new float[3];
    private static double frameTime = Double.NaN;
    private static int originX, originZ;
    private static int version;

    /** Called once from the client entrypoint. */
    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(LightningPayload.TYPE, (payload, context) -> receive(payload));
        ClientTickEvents.END_CLIENT_TICK.register(LightningClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof LightningBolt bolt) bolt(bolt, level);
        });
    }

    static void clear() {
        FLASHES.clear();
        PULSES.clear();
        ThunderSoundScheduler.clear();
        count = 0;
        ambient = brightest = 0f;
        silentTicks = Integer.MAX_VALUE;
    }

    /** Whether the server sends lightning (a {@code weather_lightning1} in the last minute). */
    public static boolean serverSends() {
        return silentTicks < SERVER_SILENT_TICKS;
    }

    /** Whether the regional weather's lightning (and thunder) replaces vanilla's: in its overworld. */
    public static boolean handles() {
        ClientLevel level = Minecraft.getInstance().level;
        return ClientWeather.active() && level != null && level.dimension() == Level.OVERWORLD;
    }

    /** How bright flashes may be: the setting, 0 under vanilla's Hide Lightning Flashes. */
    public static float setting() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options != null && mc.options.hideLightningFlash().get()) return 0f;
        return ClientSettings.lightningFlash() / 100f;
    }

    // --- events ----------------------------------------------------------------------------------

    static void receive(LightningPayload p) {
        silentTicks = 0;
        received += p.events().size();
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        double now = level.getGameTime();
        for (LightningEvent e : p.events()) {
            double start = Math.max(p.gameTime() + e.startMs() / 50.0, now);   // (never before it arrived)
            add(e, start);
        }
    }

    /** A flash for event e starting at tick start. */
    static void add(LightningEvent e, double start) {
        for (Flash f : FLASHES) if (f.e.id() == e.id()) return;
        double mpb = ClientWeather.metresPerBlock();
        int sea = ClientWeather.seaLevel();
        double x = e.xM() / mpb, z = e.zM() / mpb;
        double baseY = sea + e.baseM() / mpb, topY = sea + e.topM() / mpb;
        // the cloud as the shader draws it there (its base and tops), so the light sits inside it
        float[] span = WeatherShaderBridge.cloudSpanAt(x, z);
        if (span != null) {
            baseY = span[0];
            topY = Math.max(span[1], baseY + 500.0 / mpb);
        }
        double y = baseY + e.heightFrac() * (topY - baseY);
        double ground = sea + e.groundM() / mpb;
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null && level.hasChunk((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) {
            ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(x), (int) Math.floor(z));
        }
        ground = Math.min(ground, y - 1);
        FlashEnvelope env = FlashEnvelope.of(e.type(), e.id(), e.peak());
        if (ClientSettings.gentleFlashes()) env = env.gentle();
        if (FLASHES.size() >= 256) FLASHES.removeFirst();
        FLASHES.add(new Flash(e, start, env, x, y, z, ground, e.lengthM() / mpb));
    }

    /** A bolt entity: one of the server's scheduled flashes, or a new flash of its own (commands, tridents, old servers). */
    static void bolt(LightningBolt bolt, ClientLevel level) {
        if (!handles()) return;
        double now = level.getGameTime();
        for (Flash f : FLASHES) {
            if (!f.e.bolt() || f.matched) continue;
            double dx = f.x - bolt.getX(), dz = f.z - bolt.getZ();
            if (dx * dx + dz * dz < 12 * 12 && Math.abs(f.start - now) < 40) {
                f.matched = true;
                return;
            }
        }
        double mpb = ClientWeather.metresPerBlock();
        int sea = ClientWeather.seaLevel();
        float ground = (float) ((bolt.getY() - sea) * mpb);
        float base = ground + 1200f, top = base + 7000f;
        float[] span = WeatherShaderBridge.cloudSpanAt(bolt.getX(), bolt.getZ());
        if (span != null) {
            base = (float) ((span[0] - sea) * mpb);
            top = (float) ((span[1] - sea) * mpb);
        }
        LightningEvent e = new LightningEvent(bolt.getUUID().hashCode(), LightningEvent.CLOUD_TO_GROUND, true,
                (float) (bolt.getX() * mpb), (float) (bolt.getZ() * mpb), base, Math.max(top, base + 500f), 0.5f,
                ground, 0f, 0f, 1.5f, 0);
        add(e, now);
        FLASHES.getLast().matched = true;
    }

    // --- every tick -------------------------------------------------------------------------------

    private static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null) return;
        if (!mc.isPaused() && silentTicks < Integer.MAX_VALUE) silentTicks++;
        if (!handles()) {
            // (Nether, End, or the regional weather gone stale: nothing queued may play here)
            if (!FLASHES.isEmpty()) FLASHES.clear();
            if (ThunderSoundScheduler.busy()) ThunderSoundScheduler.clear();
            return;
        }
        ThunderSoundScheduler.tick(mc);
        if (mc.isPaused()) return;
        double now = level.getGameTime();
        boolean gentle = ClientSettings.gentleFlashes();
        for (Flash f : FLASHES) {
            if (f.shown || f.start > now + 1) continue;
            f.shown = true;
            if (gentle) {
                // at most three pulses in any second (WCAG 2.3.1): the rest are not shown
                f.folded = !PULSES.admit(f.start);
            }
            ThunderSoundScheduler.add(f.start, sourceA(f)[0], sourceA(f)[1], sourceA(f)[2],
                    sourceB(f)[0], sourceB(f)[1], sourceB(f)[2], f.e.peak(), f.e.type() == LightningEvent.INTRA_CLOUD);
        }
        FLASHES.removeIf(f -> f.shown && now - f.start > f.env.duration() * 20.0 + 2.0);
        // vanilla's sky flash (without shaders, or under a pack that is not patched)
        float sky = 0f;
        for (int q = 0; q <= 4; q++) sky = Math.max(sky, vanillaLevel(now + q * 0.25));   // (strokes are shorter than a tick)
        if (sky > 0.02f && setting() > 0f) level.setSkyFlashTime(2);
    }

    /** The source of the flash's sound: the channel's ends (CG: ground to top; CC: its run; IC: the centre). */
    private static double[] sourceA(Flash f) {
        return switch (f.e.type()) {
            case LightningEvent.CLOUD_TO_GROUND -> new double[]{f.x, f.groundY, f.z};
            default -> new double[]{f.x, f.y, f.z};
        };
    }

    private static double[] sourceB(Flash f) {
        return switch (f.e.type()) {
            case LightningEvent.CLOUD_TO_CLOUD -> new double[]{f.x + f.dirX * f.lengthBlocks, f.y, f.z + f.dirZ * f.lengthBlocks};
            default -> new double[]{f.x, f.y, f.z};
        };
    }

    /** Brightness of flash f at tick t (with the setting; 0 when folded away by the gentle limiter). */
    private static float intensity(Flash f, double t) {
        if (f.folded) return 0f;
        return f.env.intensity((t - f.start) / 20.0) * setting();
    }

    // --- vanilla's sky ------------------------------------------------------------------------------

    /** How strongly the flashes now light the sky as seen here: 1 overhead, falling off past 12 km, 0 beyond 60 km. */
    private static float vanillaLevel(double t) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0f;
        double mpb = ClientWeather.metresPerBlock();
        float best = 0f;
        for (Flash f : FLASHES) {
            float i = intensity(f, t);
            if (i <= 0f) continue;
            double d = Math.hypot(f.x - mc.player.getX(), f.z - mc.player.getZ()) * mpb;
            if (d > 60_000.0) continue;
            double k = d / 12_000.0;
            best = Math.max(best, (float) (i / (1.0 + k * k)) * (float) Math.min(1.0, (60_000.0 - d) / 15_000.0));
        }
        return Math.min(1f, best);
    }

    /**
     * Scale of vanilla's sky flash (its 0.22 blend towards the flash colour, and its sky light forced to full), now:
     * the flashes' level under the regional weather; outside it vanilla's own flash, times the setting (gentle: half).
     */
    public static float vanillaSkyFlash() {
        float s = setting();
        if (s <= 0f) return 0f;
        if (!handles()) return ClientSettings.gentleFlashes() ? Math.min(s, 0.5f) : s;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return 0f;
        double t = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        return vanillaLevel(t);
    }

    /** Whether vanilla's instant thunder of a bolt is muted (ours, delayed by distance, plays instead). */
    public static boolean mutesVanillaThunder() {
        return handles();
    }

    // --- the shader pack ------------------------------------------------------------------------------

    /**
     * The flashes at time t (ticks, fractional) for the shader pack: fills {@link #texels()} (16 x 2 RGBA, see
     * WeatherShaderBridge) with the 16 that light the view most, and the land's ambient boost and the brightest flash.
     * Returns a number that changes whenever the data did.
     */
    public static int frame(double t) {
        int ox = WorldOrigin.x(), oz = WorldOrigin.z();
        if (t == frameTime && ox == originX && oz == originZ) return version;
        frameTime = t;
        originX = ox;
        originZ = oz;
        version++;
        java.util.Arrays.fill(TEXELS, 0f);
        count = 0;
        ambient = brightest = 0f;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || FLASHES.isEmpty()) return version;
        Vec3 eye = mc.gameRenderer.mainCamera().position();
        double mpb = ClientWeather.metresPerBlock();
        int n = 0;
        Flash[] pick = new Flash[MAX_FLASHES];
        float[] score = new float[MAX_FLASHES], level = new float[MAX_FLASHES];
        for (Flash f : FLASHES) {
            float i = intensity(f, t);
            if (i <= 1e-3f) continue;
            double dx = f.x - eye.x, dy = f.y - eye.y, dz = f.z - eye.z;
            double dM = Math.sqrt(dx * dx + dy * dy + dz * dz) * mpb;
            float sc = (float) (i / (1.0 + (dM / 20_000.0) * (dM / 20_000.0)));
            double k = dM / 8_000.0;
            ambient += (float) (i / (1.0 + k * k));
            if (i > brightest) {
                brightest = i;
                BRIGHTEST_POS[0] = (float) (f.x - ox);
                BRIGHTEST_POS[1] = (float) f.y;
                BRIGHTEST_POS[2] = (float) (f.z - oz);
            }
            int at = n < MAX_FLASHES ? n++ : -1;
            if (at < 0) {
                int worst = 0;
                for (int j = 1; j < MAX_FLASHES; j++) if (score[j] < score[worst]) worst = j;
                if (score[worst] >= sc) continue;
                at = worst;
            }
            pick[at] = f;
            score[at] = sc;
            level[at] = i;
        }
        for (int j = 0; j < n; j++) {
            Flash f = pick[j];
            double hx = f.x, hz = f.z;
            if (f.e.type() == LightningEvent.CLOUD_TO_CLOUD) {
                double run = f.lengthBlocks * f.env.head((t - f.start) / 20.0);
                hx = f.x + f.dirX * run;
                hz = f.z + f.dirZ * run;
            }
            int a = j * 4, b = (MAX_FLASHES + j) * 4;
            TEXELS[a] = (float) (hx - ox);
            TEXELS[a + 1] = (float) f.y;
            TEXELS[a + 2] = (float) (hz - oz);
            TEXELS[a + 3] = level[j];
            TEXELS[b] = f.e.type();
            TEXELS[b + 1] = (float) (f.e.type() == LightningEvent.CLOUD_TO_CLOUD ? f.tailX - ox : f.groundY);
            TEXELS[b + 2] = (float) (f.tailZ - oz);
            TEXELS[b + 3] = (float) (GLOW_M / mpb);
        }
        count = n;
        ambient = Math.min(ambient, 3f);
        return version;
    }

    /** 16 x 2 RGBA floats: row 0 the light (x, y, z blocks, x and z here as all of them from the {@link WorldOrigin}; w brightness), row 1 (type, CG ground y / CC tail x, CC tail z, glow radius in blocks). */
    public static float[] texels() {
        return TEXELS;
    }

    public static int count() {
        return count;
    }

    public static float ambient() {
        return ambient;
    }

    public static float brightest() {
        return brightest;
    }

    public static float[] brightestPosition() {
        return BRIGHTEST_POS;
    }

    /** Flashes received from the server since the start (probes, debug). */
    public static long received() {
        return received;
    }
}
