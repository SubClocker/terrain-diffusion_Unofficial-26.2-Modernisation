package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/**
 * The sounds of the wind, played on the client by {@code WindSoundHandler} from the weather the
 * server reports. The files are in {@code assets/terrain-diffusion-mc/sounds/weather/}, made by
 * {@code scripts/generate_wind_sounds.py}; {@code sounds.json} maps these events to them.
 *
 * <ul>
 *   <li>four loops of the wind itself, from a light breeze to a gale, crossfaded by its speed;</li>
 *   <li>a swell played once at the onset of each gust;</li>
 *   <li>three loops of what the wind moves: leaves, grass, and blowing sand or snow;</li>
 *   <li>thunder in four distance bands (the clap, the peal, the rumble, the distant rumble), each in three lengths,
 *       played by {@code ThunderSoundScheduler} when the sound of a flash reaches the listener.</li>
 * </ul>
 */
public final class WeatherSounds {
    public static final SoundEvent WIND_BREEZE = event("weather.wind.breeze");
    public static final SoundEvent WIND_MODERATE = event("weather.wind.moderate");
    public static final SoundEvent WIND_STRONG = event("weather.wind.strong");
    public static final SoundEvent WIND_GALE = event("weather.wind.gale");
    public static final SoundEvent WIND_GUST = event("weather.wind.gust");
    public static final SoundEvent LEAVES = event("weather.wind.leaves");
    public static final SoundEvent GRASS = event("weather.wind.grass");
    public static final SoundEvent SAND = event("weather.wind.sand");

    /** Thunder bands, from near to far: the clap, the peal, the rumble and the distant rumble. */
    public static final String[] THUNDER_BANDS = {"crack", "peal", "rumble", "rumble_far"};
    /** Lengths of each band's variants (s): the rumble of a long channel heard side-on lasts longer. */
    public static final float[] THUNDER_SECONDS = {4f, 8f, 14f};
    /** Thunder, [band][length]: {@code weather.thunder.<band>_<4|8|14>s}, made by scripts/generate_thunder_sounds.py. */
    public static final SoundEvent[][] THUNDER = thunder();

    private static final SoundEvent[] ALL = {WIND_BREEZE, WIND_MODERATE, WIND_STRONG, WIND_GALE, WIND_GUST, LEAVES, GRASS, SAND};

    private static SoundEvent[][] thunder() {
        SoundEvent[][] t = new SoundEvent[THUNDER_BANDS.length][THUNDER_SECONDS.length];
        for (int b = 0; b < t.length; b++) {
            for (int l = 0; l < t[b].length; l++) {
                t[b][l] = event("weather.thunder." + THUNDER_BANDS[b] + "_" + Math.round(THUNDER_SECONDS[l]) + "s");
            }
        }
        return t;
    }

    private WeatherSounds() {
    }

    private static SoundEvent event(String path) {
        return SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, path));
    }

    /** Adds the events to the sound event registry (once, at start-up). */
    public static void register() {
        for (SoundEvent e : ALL) Registry.register(BuiltInRegistries.SOUND_EVENT, e.location(), e);
        for (SoundEvent[] band : THUNDER) for (SoundEvent e : band) Registry.register(BuiltInRegistries.SOUND_EVENT, e.location(), e);
    }
}
