package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.body.ClothingTable;
import com.github.xandergos.terraindiffusionmc.weather.ClientPages.Column;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WindHazards;
import com.github.xandergos.terraindiffusionmc.weather.core.WindHazard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

import java.util.Random;

/**
 * Wind hazards on the client (#74): the local player's (and its vehicle's) wind for the movement hooks
 * ({@link WindHazards#CLIENT_WIND}, scaled by the server's {@link Column#MOVE_SCALE}), and the sting of blowing rain,
 * snow, sand and dust in unprotected eyes for {@link WindFxHud} and {@link WindFxMotion}: what blows (weather2,
 * the falling precipitation, and a sampler of the ground upwind), how the player faces it, and the head protection.
 */
public final class WindHazardClient {
    private WindHazardClient() {}

    /** Dominant source: what tints the haze and shapes the streaks. */
    public enum Source { NONE, RAIN, SNOW, SAND, RED_SAND, DUST }

    private static float sand, dust, snow, red;
    private static float intensity;
    private static float u, nx, nz, peakExcess, lastExcess;
    private static Source source = Source.NONE;
    private static int gustOnsetAge = 1000;
    private static Item lastHead;
    private static int headChangedAge = 1000;
    private static final Random RNG = new Random();
    private static final float[] ACC = new float[5];

    /** Installs the movement hook. */
    public static void init() {
        WindHazards.CLIENT_WIND = WindHazardClient::wind;
    }

    /** The server's scale for the player's own wind movement; 0 off (NaN from an older server is off). */
    public static float moveScale() {
        float s = ClientWeather.w2(Column.MOVE_SCALE);
        return Float.isFinite(s) ? Math.max(0f, s) : 0f;
    }

    private static boolean wind(Entity e, float[] out) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || (e != p && e != p.getVehicle())) return false;
        if (!ClientWeather.active() || e.level().dimension() != Level.OVERWORLD) return false;
        float s = moveScale();
        if (s <= 0f) return false;
        out[0] = ClientWeather.gustU(1f);
        out[1] = ClientWeather.gustV(1f);
        out[2] = s;
        return true;
    }

    /** Every client tick. */
    public static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || !ClientWeather.active() || mc.level.dimension() != Level.OVERWORLD) {
            WindHazards.ACTIVE_CLIENT = false;
            intensity = Math.max(0f, intensity - 0.05f);
            if (p == null) reset();
            return;
        }
        float gu = ClientWeather.gustU(1f), gv = ClientWeather.gustV(1f);
        float sp = (float) Math.hypot(gu, gv);
        WindHazards.ACTIVE_CLIENT = sp >= 10f && moveScale() > 0f;
        u = (float) WindHazard.cap(sp);
        if (sp > 0.1f) {
            nx = gu / sp;
            nz = gv / sp;
        }
        // gust onsets (blink, flinch)
        float mean = ClientWeather.meanWindSpeed();
        float excess = (sp - mean) / Math.max(mean, 2f);
        gustOnsetAge++;
        if (excess > 0.25f && lastExcess <= 0.25f) gustOnsetAge = 0;
        lastExcess = excess;
        peakExcess = Math.max(0f, excess);

        sample(mc.level, p);

        Item head = p.getItemBySlot(EquipmentSlot.HEAD).getItem();
        if (head != lastHead) {
            lastHead = head;
            headChangedAge = 0;
        } else if (headChangedAge < 1000) headChangedAge++;

        float target = (float) sting(p);
        float a = target > intensity ? 0.118f : 0.033f;   // up in ~0.4 s, down in ~1.5 s (the eyes keep watering)
        intensity += (target - intensity) * a;
    }

    /** Four columns upwind and one at the feet each tick, eased over about 3 s. */
    private static void sample(Level level, LocalPlayer p) {
        java.util.Arrays.fill(ACC, 0f);
        WindHazards.sampleColumn(level, Mth.floor(p.getX()), Mth.floor(p.getZ()), ACC);
        float ux = -nx, uz = -nz;
        for (int i = 0; i < 4; i++) {
            double ang = Math.toRadians((RNG.nextDouble() * 2 - 1) * 50), dist = 4 + RNG.nextDouble() * 44;
            double c = Math.cos(ang), s = Math.sin(ang);
            double dx = ux * c - uz * s, dz = uz * c + ux * s;
            WindHazards.sampleColumn(level, Mth.floor(p.getX() + dx * dist), Mth.floor(p.getZ() + dz * dist), ACC);
        }
        float[] f = WindHazards.fractions(ACC);
        float sd = ClientWeather.w2(Column.SNOW_DEPTH);
        WindHazards.boost(level, p.getX(), p.getZ(), Float.isFinite(sd) ? sd : 0f, f);
        float a = 0.0167f;
        sand += (f[0] - sand) * a;
        dust += (f[1] - dust) * a;
        snow += (f[2] - snow) * a;
        red += (f[3] - red) * a;
    }

    /** The eye protection of the head piece: the server's value, or the client's guess right after a change. */
    public static float eyeGuard(LocalPlayer p) {
        float g = ClientWeather.w2(Column.EYE_GUARD);
        if (!Float.isFinite(g) || headChangedAge < 30) g = ClothingTable.fallbackEyes(p.getItemBySlot(EquipmentSlot.HEAD));
        return Math.max(0f, Math.min(1f, g));
    }

    /** The sources now: {rain, falling snow, blowing snow, sand, dust}. */
    public static double[] sources() {
        float precip = ClientWeather.w2(Column.PRECIP), ptype = ClientWeather.w2(Column.PTYPE);
        float wet = Math.max(ClientWeather.groundWet(), nzf(ClientWeather.w2(Column.SOIL_WET)));
        return WindHazards.particulates(u, precip, Float.isFinite(ptype) ? Math.round(ptype) : 0, ClientWeather.raining(),
                ClientWeather.w2(Column.BLOWING_SNOW), ClientWeather.shelterFactor(), new float[]{sand, dust, snow},
                ClientWeather.temperature(), wet);
    }

    private static float nzf(float v) {
        return Float.isFinite(v) ? v : 0f;
    }

    private static double sting(LocalPlayer p) {
        if (p.isSpectator() || p.isCreative() || p.isEyeInFluid(FluidTags.WATER) || p.isEyeInFluid(FluidTags.LAVA)) {
            source = Source.NONE;
            return 0;
        }
        double[] s = sources();
        double pAll = WindHazard.combine(s);
        int best = -1;
        double bv = 0.02;
        for (int i = 0; i < s.length; i++) if (s[i] > bv) {
            bv = s[i];
            best = i;
        }
        source = switch (best) {
            case 0 -> Source.RAIN;
            case 1, 2 -> Source.SNOW;
            case 3 -> red > 0.5f ? Source.RED_SAND : Source.SAND;
            case 4 -> red > 0.5f ? Source.RED_SAND : Source.DUST;
            default -> Source.NONE;
        };
        double grit = best >= 3 ? 1.2 : 1.0;
        float strength = ClientSettings.windVisionStrength() / 100f;
        return WindHazard.sting(pAll, facing(p), eyeGuard(p), grit, strength);
    }

    /** {@link WindHazard#facing} for the player's view now. */
    public static double facing(LocalPlayer p) {
        float yaw = p.getYRot() * Mth.DEG_TO_RAD;
        double lx = -Mth.sin(yaw), lz = Mth.cos(yaw);
        double c = lx * -nx + lz * -nz;   // 1 facing where the wind comes from
        return WindHazard.facing(c, p.getXRot());
    }

    public static float intensity() {
        return intensity;
    }

    public static Source source() {
        return source;
    }

    /** Where the wind blows to (unit, world x and z). */
    public static float dirX() {
        return nx;
    }

    public static float dirZ() {
        return nz;
    }

    public static float windSpeed() {
        return u;
    }

    /** How far above the mean the gust is now (0 in a lull). */
    public static float gustExcess() {
        return peakExcess;
    }

    /** Ticks since the last gust onset. */
    public static int gustOnsetAge() {
        return gustOnsetAge;
    }

    public static void reset() {
        sand = dust = snow = red = intensity = 0f;
        source = Source.NONE;
        lastHead = null;
        WindHazards.ACTIVE_CLIENT = false;
    }
}
