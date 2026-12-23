package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/**
 * The mod's sounds of weather, wind and water, played on the client from the weather the server reports; {@code sounds.json}
 * maps these events to their files.
 *
 * <ul>
 *   <li>wind and running water ({@code client.ambient.NatureSounds}): short pieces and single events in
 *       {@code sounds/nature/}, made by {@code scripts/generate_nature_sounds.py};</li>
 *   <li>surf and the water's edge ({@code client.ambient.AmbientSoundHandler}), in {@code sounds/ambient/};</li>
 *   <li>thunder in four distance bands (the clap, the peal, the rumble, the distant rumble), each in three lengths,
 *       played by {@code ThunderSoundScheduler} when the sound of a flash reaches the listener.</li>
 * </ul>
 */
public final class WeatherSounds {
    /** Wind and running water, in the order of {@code client.ambient.NatureKind}. */
    public static final String[] NATURE_KINDS = {"broad_soft", "broad_hard", "needles_low", "needles_high", "aspen", "palm", "twigs", "grass_soft",
            "grass_dry", "sand", "snow", "ear", "air", "whistle", "hum", "brook", "riffle", "rapid", "white", "fall", "fall_deep", "patter",
            "flutter", "knock", "creak", "scuttle", "reed", "streak", "grains", "trickle", "leaf_drip"};
    public static final SoundEvent[] NATURE = nature();

    /** Thunder bands, from near to far: the clap, the peal, the rumble and the distant rumble. */
    public static final String[] THUNDER_BANDS = {"crack", "peal", "rumble", "rumble_far"};
    /** Lengths of each band's variants (s): the rumble of a long channel heard side-on lasts longer. */
    public static final float[] THUNDER_SECONDS = {4f, 8f, 14f};
    /** Thunder, [band][length]: {@code weather.thunder.<band>_<4|8|14>s}, made by scripts/generate_thunder_sounds.py. */
    public static final SoundEvent[][] THUNDER = thunder();

    // Positional ambient sounds (client.ambient.AmbientSoundHandler), made by scripts/generate_ambient_sounds.py; their
    // hearing ranges are the attenuation_distance of each in sounds.json. Not named ambient.*: Sound Physics Remastered leaves such names out.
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

    private static final SoundEvent[] ALL = {AMBIENT_SURF_WASH, AMBIENT_SURF_SLAP, AMBIENT_SURF_BREAK, AMBIENT_SURF_CRASH,
            AMBIENT_SURF_ROAR, AMBIENT_SURF_RUSH, AMBIENT_SURF_HOLLOW, AMBIENT_SURF_RIP, AMBIENT_SURF_THUMP, AMBIENT_SURF_SPIT, AMBIENT_SURF_CLAP,
            AMBIENT_SHORE_HISS, AMBIENT_SHORE_LAP, AMBIENT_SHORE_DRIP, AMBIENT_SHORE_PEBBLES, AMBIENT_SHORE_GURGLE, AMBIENT_SHORE_FAR,
            AMBIENT_SURF_DISTANT};

    private static SoundEvent[] nature() {
        SoundEvent[] n = new SoundEvent[NATURE_KINDS.length];
        for (int k = 0; k < n.length; k++) n[k] = event("nature." + NATURE_KINDS[k]);
        return n;
    }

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
        for (SoundEvent e : NATURE) Registry.register(BuiltInRegistries.SOUND_EVENT, e.location(), e);
        for (SoundEvent[] band : THUNDER) for (SoundEvent e : band) Registry.register(BuiltInRegistries.SOUND_EVENT, e.location(), e);
    }
}
