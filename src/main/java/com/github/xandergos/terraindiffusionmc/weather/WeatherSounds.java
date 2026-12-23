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
 *   <li>positional ambient sounds played at places around the player ({@code AmbientSoundHandler}): leaves
 *       (broadleaf and needles, light and strong), grass, drifting sand, streams, rivers, rapids, lakes, surf (the
 *       wash, breakers in three sizes, distant surf) and a gale whistling round walls;</li>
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

    // Positional ambient sounds (client.ambient.AmbientSoundHandler), made by scripts/generate_ambient_sounds.py; their
    // hearing ranges are the attenuation_distance of each in sounds.json. Not named ambient.*: Sound Physics Remastered leaves such names out.
    public static final SoundEvent AMBIENT_LEAVES_BROADLEAF_LIGHT = event("nature.leaves.broadleaf_light");
    public static final SoundEvent AMBIENT_LEAVES_BROADLEAF_STRONG = event("nature.leaves.broadleaf_strong");
    public static final SoundEvent AMBIENT_LEAVES_NEEDLES_LIGHT = event("nature.leaves.needles_light");
    public static final SoundEvent AMBIENT_LEAVES_NEEDLES_STRONG = event("nature.leaves.needles_strong");
    public static final SoundEvent AMBIENT_GRASS = event("nature.grass");
    public static final SoundEvent AMBIENT_SAND = event("nature.sand");
    public static final SoundEvent AMBIENT_RIVER_BABBLE = event("nature.river.babble");
    public static final SoundEvent AMBIENT_RIVER_RUSH = event("nature.river.rush");
    public static final SoundEvent AMBIENT_RIVER_RAPIDS = event("nature.river.rapids");
    public static final SoundEvent AMBIENT_LAKE = event("nature.lake");
    public static final SoundEvent AMBIENT_SURF_WASH = event("nature.surf.wash");
    public static final SoundEvent AMBIENT_SURF_SLAP = event("nature.surf.slap");
    public static final SoundEvent AMBIENT_SURF_BREAK = event("nature.surf.break");
    public static final SoundEvent AMBIENT_SURF_CRASH = event("nature.surf.crash");
    public static final SoundEvent AMBIENT_SURF_ROAR = event("nature.surf.roar");
    public static final SoundEvent AMBIENT_SURF_RUSH = event("nature.surf.rush");
    public static final SoundEvent AMBIENT_SURF_HOLLOW = event("nature.surf.hollow");
    public static final SoundEvent AMBIENT_SURF_RIP = event("nature.surf.rip");
    public static final SoundEvent AMBIENT_SURF_THUMP = event("nature.surf.thump");
    public static final SoundEvent AMBIENT_SURF_SPIT = event("nature.surf.spit");
    public static final SoundEvent AMBIENT_SURF_CLAP = event("nature.surf.clap");
    public static final SoundEvent AMBIENT_SHORE_HISS = event("nature.shore.hiss");
    public static final SoundEvent AMBIENT_SHORE_LAP = event("nature.shore.lap");
    public static final SoundEvent AMBIENT_SHORE_DRIP = event("nature.shore.drip");
    public static final SoundEvent AMBIENT_SHORE_PEBBLES = event("nature.shore.pebbles");
    public static final SoundEvent AMBIENT_SHORE_GURGLE = event("nature.shore.gurgle");
    public static final SoundEvent AMBIENT_SHORE_FAR = event("nature.shore.far");
    public static final SoundEvent AMBIENT_SURF_DISTANT = event("nature.surf.distant");
    public static final SoundEvent AMBIENT_WIND_WHISTLE = event("nature.wind.whistle");

    private static final SoundEvent[] ALL = {WIND_BREEZE, WIND_MODERATE, WIND_STRONG, WIND_GALE, WIND_GUST, LEAVES, GRASS, SAND,
            AMBIENT_LEAVES_BROADLEAF_LIGHT, AMBIENT_LEAVES_BROADLEAF_STRONG, AMBIENT_LEAVES_NEEDLES_LIGHT,
            AMBIENT_LEAVES_NEEDLES_STRONG, AMBIENT_GRASS, AMBIENT_SAND, AMBIENT_RIVER_BABBLE, AMBIENT_RIVER_RUSH,
            AMBIENT_RIVER_RAPIDS, AMBIENT_LAKE, AMBIENT_SURF_WASH, AMBIENT_SURF_SLAP, AMBIENT_SURF_BREAK, AMBIENT_SURF_CRASH,
            AMBIENT_SURF_ROAR, AMBIENT_SURF_RUSH, AMBIENT_SURF_HOLLOW, AMBIENT_SURF_RIP, AMBIENT_SURF_THUMP, AMBIENT_SURF_SPIT, AMBIENT_SURF_CLAP,
            AMBIENT_SHORE_HISS, AMBIENT_SHORE_LAP, AMBIENT_SHORE_DRIP, AMBIENT_SHORE_PEBBLES, AMBIENT_SHORE_GURGLE, AMBIENT_SHORE_FAR,
            AMBIENT_SURF_DISTANT, AMBIENT_WIND_WHISTLE};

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
