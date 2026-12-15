package com.github.xandergos.terraindiffusionmc.client.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.mixin.client.ParticleAccessor;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Falling leaves in the wind (#67): vanilla's leaf particles are carried by the area wind (the same smoothed wind the
 * rain slants with), flutter and lift in gusts, feel less wind inside the canopy, and strong gusts tear extra leaves
 * off, more in autumn for deciduous trees in temperate air. Below about 3 m/s the release rate is vanilla's, and in
 * calm air (under 0.5 m/s) the leaves fall exactly as vanilla's.
 */
public final class LeafWind {
    /** Leaves that turn and drop in autumn: oak, birch, dark oak. */
    public static final TagKey<Block> AUTUMN_LEAVES = TagKey.create(Registries.BLOCK,
            Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "autumn_leaves"));
    private static final int BUDGET = 60;
    private static final double COUPLE = 1.0 - Math.exp(-0.05 / 0.4);   // a leaf follows the air in about 0.4 s
    private static int budget = BUDGET, extraThisSecond, extraShown;
    private static int seconds;

    private LeafWind() {
    }

    static void tick() {
        budget = BUDGET;
        if (++seconds >= 20) {
            seconds = 0;
            extraShown = extraThisSecond;
            extraThisSecond = 0;
        }
    }

    static int debugExtra() {
        return extraShown;
    }

    public static boolean driftOn() {
        return ClientSettings.leafDrift() && PrecipSlant.windKnown();
    }

    /** One more extra leaf allowed this tick (at most 60 a tick). */
    public static boolean budget() {
        if (budget <= 0) return false;
        budget--;
        extraThisSecond++;
        return true;
    }

    /** How exposed a leaf at (x, y, z) is: 1 above the tops of the column, 0.35 inside the canopy or under cover. */
    public static float exposure(Level level, double x, double y, double z) {
        int h = level.getHeight(Heightmap.Types.WORLD_SURFACE, (int) Math.floor(x), (int) Math.floor(z));
        return y >= h ? 1f : 0.35f;
    }

    /**
     * The leaf's motion this tick in the wind: eases its velocity towards the local wind and a leaf's slow fall,
     * with per-leaf gusts and lift. Leaves it as it is in calm air and on the ground.
     */
    public static void drift(ParticleAccessor p, float exposure, float seed, double t) {
        if (p.td$onGround()) return;
        double u = PrecipSlant.windU(1f), v = PrecipSlant.windV(1f);
        double w = Math.hypot(u, v);
        double blend = PrecipSlant.smoothstep(0.5, 2.0, w);
        if (blend <= 0.0) return;
        double n = 0.6 * Math.sin(0.21 * t + seed) + 0.4 * Math.sin(0.57 * t + 1.7 + seed);
        double n2 = 0.6 * Math.sin(0.33 * t + 2.0 * seed) + 0.4 * Math.sin(0.9 * t + 0.5 * seed);
        float gi = ClientWeather.gustiness();
        if (Float.isNaN(gi)) gi = 0.3f;
        double g = Math.max(0.2, 1.0 + 1.4 * gi * n);
        double lu = u * exposure * g, lv = v * exposure * g;
        double lw = w * exposure * g;
        double k = COUPLE * blend;
        p.td$setXd(p.td$xd() + (lu * 0.7 / 20.0 - p.td$xd()) * k);
        p.td$setZd(p.td$zd() + (lv * 0.7 / 20.0 - p.td$zd()) * k);
        // a leaf falls at about 1.2 m/s; gusts loft it and let it drop (vanilla's gravity is taken back while windy)
        double lift = 0.03 * Math.min(1.0, lw / 12.0) * n2;
        double yd = p.td$yd() + p.td$gravity() * blend;
        yd += (-0.06 + lift - yd) * 0.06 * blend;
        p.td$setYd(yd);
    }

    /**
     * Extra leaf release at a leaf block, as a multiple of the block's vanilla chance (0: none). Grows with the
     * gusts from 3 m/s, four times as much in autumn for deciduous leaves in air below 20 degC, less where the
     * block cannot see the sky, scaled by the setting and the Particles video option.
     */
    public static float extraRelease(Level level, BlockPos pos) {
        int setting = ClientSettings.leafRelease();
        if (setting <= 0 || !PrecipSlant.windKnown()) return 0f;
        ParticleStatus ps = Minecraft.getInstance().options.particles().get();
        if (ps == ParticleStatus.MINIMAL) return 0f;
        double gust = Math.hypot(PrecipSlant.windU(1f), PrecipSlant.windV(1f));
        // the gust now, not only the smoothed wind, so bursts tear leaves off
        if (ClientWeather.active()) gust = Math.max(gust, ClientWeather.openGust(1f));
        double windT = Math.pow(PrecipSlant.smoothstep(3.0, 15.0, gust), 1.5);
        if (windT <= 0.0) return 0f;
        double autumn = 0.0;
        float temp = ClientWeather.temperature();
        if (!(temp >= 20f) && level.getBlockState(pos).is(AUTUMN_LEAVES)) {
            int doy = Season.dayOfYearOfDay(Season.dayIndex(level.getOverworldClockTime()));
            // a planet's southern hemisphere has its autumn half a year on (blended over 8S-8N)
            autumn = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonal(dd -> {
                double d = (dd - 290) / 28.0;
                return Math.exp(-d * d);
            }, doy, pos.getZ() * com.github.xandergos.terraindiffusionmc.world.WorldPlanet.metresPerBlock());
        }
        double exposed = level.canSeeSky(pos.above()) ? 1.0 : 0.4;
        double extra = 5.0 * windT * (1.0 + 3.0 * autumn) * exposed * setting / 100.0;
        if (ps == ParticleStatus.DECREASED) extra *= 0.5;
        return (float) extra;
    }
}
