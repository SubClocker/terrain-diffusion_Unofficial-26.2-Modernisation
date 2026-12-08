package com.github.xandergos.terraindiffusionmc.client.weather;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rain and snow slanted by the wind (#67), for vanilla's weather geometry and so for every shader pack that draws it
 * (Photon's gbuffers_weather included; the patched Photon drops its own fixed tilt while this is on, uPrecipSlant).
 *
 * <p>The wind is the open-air wind of the area with its gusts ({@link ClientWeather#openGust}), veering with the felt
 * gusts, smoothed over about 0.6 s so the drops do not snap with every gust. The slant is the wind over the fall speed
 * (rain 6.5 m/s as td_rain_curtains, snow 1.0 to 1.6 m/s from dry to wet), softly capped (rain about 50 degrees, snow
 * about 68), so snow slants far more than rain. The shear is anchored at the camera's eye height; each column is
 * clipped along its slanted line against a per-tick cache of the heightmap ({@link SlantMath#clipBottom}).
 */
public final class PrecipSlant {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc/slant");
    public static final double RAIN_FALL = 6.5, RAIN_MAX = 1.2, SNOW_MAX = 2.5;
    private static final double JITTER = 0.12;
    private static final double SMOOTH = 1.0 - Math.exp(-0.05 / 0.6);
    private static final boolean DEBUG = Boolean.getBoolean("td.slant.debug");
    private static final float[] FORCED = forced();

    // the area wind (m/s, x east, z south), smoothed, at this tick and the last
    private static float wu, wv, owu, owv;
    private static double snowFall = 1.3;
    private static boolean enabled;
    private static int tickStamp = 1;

    // this frame
    private static boolean on;
    private static double rsx, rsz, ssx, ssz, snowMag;
    private static double camY;
    private static ClientLevel level;
    private static final Vector4f UNIFORM = new Vector4f();
    private static final float[] COLUMN = new float[2];

    // the heightmap cache around the camera
    private static final int HALF = 48, SIZE = 2 * HALF + 1;
    private static final int[] HM = new int[SIZE * SIZE], STAMP = new int[SIZE * SIZE];
    private static int ccx, ccz, cacheStamp = 1, seenTick;
    private static final SlantMath.Heights HEIGHTS = PrecipSlant::height;

    /** True while a rain splash particle is being made by the weather (the particle then takes a downwind push). */
    public static boolean splashKick;

    // debug counters
    private static int dbgColumns, dbgEmpty, dbgMisses, dbgSplashDropped, dbgSplash;
    private static long dbgLast;

    private PrecipSlant() {
    }

    private static float[] forced() {
        String s = System.getProperty("td.slant.test");
        if (s == null) return null;
        try {
            String[] p = s.split(",");
            return new float[]{Float.parseFloat(p[0].trim()), Float.parseFloat(p[1].trim())};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Once per client tick (not while paused). */
    public static void tick(Minecraft mc) {
        owu = wu;
        owv = wv;
        float tu = 0f, tv = 0f;
        boolean active = mc.level != null && (ClientWeather.active() || FORCED != null);
        if (active && FORCED != null) {
            tu = FORCED[0];
            tv = FORCED[1];
        } else if (active) {
            float speed = ClientWeather.openGust(1f);
            float gu = ClientWeather.gustU(1f), gv = ClientWeather.gustV(1f);
            float g = (float) Math.hypot(gu, gv);
            float du, dv;
            if (g > 0.3f) {
                du = gu / g;
                dv = gv / g;
            } else {
                float ou = ClientWeather.openWindU(), ov = ClientWeather.openWindV();
                float o = (float) Math.hypot(ou, ov);
                du = o > 1e-3f ? ou / o : 0f;
                dv = o > 1e-3f ? ov / o : 0f;
            }
            tu = du * speed;
            tv = dv * speed;
        }
        wu += (float) ((tu - wu) * SMOOTH);
        wv += (float) ((tv - wv) * SMOOTH);
        enabled = active && ClientSettings.windSlant();
        float t = ClientWeather.temperature();
        snowFall = 1.0 + 0.6 * smoothstep(-3.0, 1.0, Float.isNaN(t) ? -5.0 : t);
        tickStamp++;
        LeafWind.tick();
        if (DEBUG) debug(mc);
    }

    public static void reset() {
        wu = wv = owu = owv = 0f;
        enabled = on = false;
        level = null;
        UNIFORM.set(0f, 0f, 0f, 0f);
        cacheStamp++;
    }

    /** The smoothed area wind now towards +x (m/s), 0 without the weather. */
    public static float windU(float pt) {
        return owu + (wu - owu) * pt;
    }

    /** The smoothed area wind now towards +z (m/s), 0 without the weather. */
    public static float windV(float pt) {
        return owv + (wv - owv) * pt;
    }

    /** The wind the slant and the leaves follow is there (weather active, or the test wind forced). */
    public static boolean windKnown() {
        return FORCED != null || ClientWeather.active();
    }

    static double smoothstep(double a, double b, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - a) / (b - a)));
        return t * t * (3.0 - 2.0 * t);
    }

    /** At the start of the weather's extraction each frame. */
    public static void beginFrame(ClientLevel lvl, float pt, Vec3 cam) {
        level = lvl;
        camY = cam.y;
        float u = windU(pt), v = windV(pt);
        double w = Math.hypot(u, v);
        on = enabled && w > 0.05;
        if (on) {
            double r = SlantMath.slant(w, RAIN_FALL, RAIN_MAX) / w;
            rsx = u * r;
            rsz = v * r;
            snowMag = SlantMath.slant(w, snowFall, SNOW_MAX);
            ssx = u * snowMag / w;
            ssz = v * snowMag / w;
        } else {
            rsx = rsz = ssx = ssz = snowMag = 0.0;
        }
        UNIFORM.set((float) rsx, (float) rsz, (float) snowMag, enabled ? 1f : 0f);
        int bx = (int) Math.floor(cam.x), bz = (int) Math.floor(cam.z);
        if (bx != ccx || bz != ccz || seenTick != tickStamp) {
            ccx = bx;
            ccz = bz;
            seenTick = tickStamp;
            cacheStamp++;
        }
    }

    /** Whether the weather is slanted this frame (else everything stays vanilla). */
    public static boolean on() {
        return on;
    }

    /** uPrecipSlant: x, y rain slant, z snow slant, w 1 while the geometry is slanted by the mod. */
    public static Vector4f uniform() {
        return new Vector4f(UNIFORM);
    }

    private static int height(int x, int z) {
        int ix = x - ccx + HALF, iz = z - ccz + HALF;
        ClientLevel lvl = level;
        if (lvl == null) return Integer.MIN_VALUE;
        if (ix < 0 || iz < 0 || ix >= SIZE || iz >= SIZE) return lvl.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        int i = iz * SIZE + ix;
        if (STAMP[i] != cacheStamp) {
            HM[i] = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            STAMP[i] = cacheStamp;
            dbgMisses++;
        }
        return HM[i];
    }

    /** The bottom of the slanted column of cell (x, z) (see {@link SlantMath#clipBottom}). */
    public static int clip(int x, int z, int topY, int radius, boolean snow) {
        double j = 1.0 + JITTER * SlantMath.jitter(x, z);
        double sx = (snow ? ssx : rsx) * j, sz = (snow ? ssz : rsz) * j;
        int lowest = (int) Math.floor(camY) - radius;
        int b = SlantMath.clipBottom(HEIGHTS, x, z, topY, lowest, camY, sx, sz);
        dbgColumns++;
        if (b >= topY) dbgEmpty++;
        return b;
    }

    /** The slant of the column of cell (x, z), with its jitter: {x, z}, reused. */
    public static float[] columnSlant(int x, int z, boolean snow) {
        double j = 1.0 + JITTER * SlantMath.jitter(x, z);
        COLUMN[0] = (float) ((snow ? ssx : rsx) * j);
        COLUMN[1] = (float) ((snow ? ssz : rsz) * j);
        return COLUMN;
    }

    /** Whether slanted rain reaches a splash at (x, y, z). */
    public static boolean reaches(double x, double y, double z) {
        dbgSplash++;
        boolean ok = SlantMath.reaches(HEIGHTS, x, y, z, rsx, rsz, 12.0);
        if (!ok) dbgSplashDropped++;
        return ok;
    }

    /** The downwind push of a splash (blocks/tick), x or z. */
    public static double splashKick(boolean xAxis) {
        double w = Math.hypot(wu, wv);
        if (w < 1e-3) return 0.0;
        double k = 0.06 * Math.min(w, 15.0) / 15.0;
        return (xAxis ? wu : wv) / w * k;
    }

    private static void debug(Minecraft mc) {
        long now = System.currentTimeMillis();
        if (now - dbgLast < 1000L) return;
        dbgLast = now;
        double w = Math.hypot(wu, wv);
        LOG.info(String.format(java.util.Locale.ROOT,
                "slant: wind %.1f m/s (%.1f, %.1f) on=%s rain %.2f (%.0f deg) snow %.2f (%.0f deg, fall %.2f m/s) "
                        + "columns %d empty %d hm misses %d splashes %d dropped %d leaves extra %d",
                w, wu, wv, on, Math.hypot(rsx, rsz), Math.toDegrees(Math.atan(Math.hypot(rsx, rsz))), snowMag,
                Math.toDegrees(Math.atan(snowMag)), snowFall, dbgColumns, dbgEmpty, dbgMisses, dbgSplash,
                dbgSplashDropped, LeafWind.debugExtra()));
        dbgColumns = dbgEmpty = dbgMisses = dbgSplash = dbgSplashDropped = 0;
    }
}
