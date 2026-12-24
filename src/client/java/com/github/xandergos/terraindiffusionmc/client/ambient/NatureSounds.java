package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.ambient.NatureGroup.Family;
import com.github.xandergos.terraindiffusionmc.weather.ClientPages;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.WeatherSounds;
import com.github.xandergos.terraindiffusionmc.weather.WindHazards;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChainBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LightningRodBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Wind and running water in the game: gives {@link NatureScene} the ear, the weather and the places around
 * ({@link AmbientScanner}), and plays what it says. A piece or an event is one sound of the engine; its loudness, pitch and
 * place are set every tick from the wind of the moment at its own place, with the distance already in them.
 */
public final class NatureSounds {
    private static final int CHOOSE_EVERY = 10, HIDDEN_EVERY = 10, HIDDEN_A_TICK = 3;
    /** Of the sounds a player lets play at once this share are places: their pieces overlap for a second of four. */
    private static final float PLACES = 0.7f;
    private static final int EVENTS = 6;

    private static final NatureScene SCENE = new NatureScene(System.nanoTime());
    private static final NatureScene.Ear EAR = new NatureScene.Ear();
    private static final NatureScene.Weather WEATHER = new NatureScene.Weather();
    private static final float[] UVI = new float[3];
    private static final double[] AT = new double[3];
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static final List<Playing> events = new ArrayList<>();
    private static final NatureScene.Air AIR = new NatureScene.Air() {
        @Override
        public float gust(double x, double y, double z) {
            return ClientWeather.gustAt(x, y, z, EAR.x, EAR.z);
        }

        @Override
        public float mean(double x, double y, double z) {
            ClientWeather.windAt(x, y, z, UVI);
            return (float) Math.hypot(UVI[0], UVI[1]);
        }
    };

    private static long ticks, last, nanos, nanosMost, counted;
    private static boolean on;
    /** Sounds are heard from their places; else all around. */
    private static boolean placed;
    /** What a tube of water round the ear leaves of the outside. */
    static float outside = 1f;

    private NatureSounds() {
    }

    /** A file that plays. */
    private static final class Playing extends PlacedSound {
        private final NatureKind kind;
        private final int variant;
        private int life;

        Playing(NatureKind kind, int variant, NatureGroup group) {
            super(WeatherSounds.NATURE[kind.ordinal()], group.family.weather ? SoundSource.WEATHER : SoundSource.AMBIENT);
            this.kind = kind;
            this.variant = variant;
            this.looping = false;
            this.delay = 0;
            this.attenuation = SoundInstance.Attenuation.NONE;
        }

        /** The scene has drawn the file already. */
        @Override
        public WeighedSoundEvents resolve(SoundManager sounds) {
            WeighedSoundEvents e = super.resolve(sounds);
            if (e != null) {
                sound = new Sound(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "nature/" + kind.file(variant)), ConstantFloat.of(1f), ConstantFloat.of(1f),
                        1, Sound.Type.FILE, false, false, 16);
            }
            return e;
        }

        void set(double x, double y, double z, float gain, float pitch, boolean around) {
            this.x = around ? 0 : x;
            this.y = around ? 0 : y;
            this.z = around ? 0 : z;
            this.relative = around;
            this.volume = gain;
            this.pitch = pitch;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        protected void move() {
            life++;
        }

        void from(NatureVoices.Source s) {
            if (s.spot != null) from(s.spot.midX, s.spot.midY, s.spot.midZ, s.spot.spots, s.spot.spots.isEmpty() ? 0 : 4);
            else if (s.group == NatureGroup.AIR) wide = SoundPhysicsLink.Out.WIDE;
        }

        void end() {
            stop();
        }
    }

    // ------------------------------------------------------------------

    /** Every client tick. */
    static void tick(Minecraft mc, int taken) {
        long t0 = System.nanoTime();
        SoundManager sounds = mc.getSoundManager();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        boolean now = player != null && level != null && ClientWeather.active() && level.dimension() == Level.OVERWORLD
                && (ClientSettings.windSounds() || ClientSettings.ambientSounds()) && mc.options.getSoundSourceVolume(SoundSource.MASTER) > 0f;
        if (!now) {
            if (on) {
                SCENE.quiet();
                on = false;
            }
            if (!SCENE.voices.sources.isEmpty()) {
                SCENE.voices.begin(0.05);
                SCENE.voices.step(0.05);
                play(sounds);
            }
            return;
        }
        if (mc.isPaused()) {
            last = 0;
            return;
        }
        on = true;
        ticks++;
        double dt = last == 0 ? 0.05 : Math.min(1, (t0 - last) * 1e-9);   // (the sounds run by the clock, however slow the game is)
        last = t0;
        var at = mc.gameRenderer.mainCamera().position();
        EAR.x = at.x;
        EAR.y = at.y;
        EAR.z = at.z;
        EAR.water = player.isEyeInFluid(FluidTags.WATER);
        EarShelter.tick(level, at.x, at.y, at.z);
        AmbientScanner.tick(level, at.x, at.z);
        thin(level);
        ear(level);
        if (ticks % CHOOSE_EVERY == 1) {
            settings(mc);
            weather(mc, level, player);
            SCENE.choose(spots(), EAR, AIR, WEATHER, Math.max(3, Math.round(PLACES * ClientSettings.ambientMaxSources()) - 2 - taken));
        }
        hidden(level);
        SCENE.step(EAR, AIR, WEATHER, dt);
        play(sounds);
        long t = System.nanoTime() - t0;
        nanos += t;
        nanosMost = Math.max(nanosMost, t);
        counted++;
    }

    static void reset() {
        for (NatureVoices.Source s : SCENE.voices.sources) for (NatureVoices.Piece p : s.pieces) if (p.handle instanceof Playing q) q.end();
        for (Playing q : events) q.end();
        events.clear();
        SCENE.quiet();
        SCENE.voices.sources.clear();
        EarShelter.reset();
        AmbientScanner.reset();
        java.util.Arrays.fill(thin, null);
        on = false;
        ticks = last = nanos = nanosMost = counted = 0;
        outside = 1f;
    }

    private static void play(SoundManager sounds) {
        for (NatureVoices.Source s : SCENE.voices.sources) {
            boolean around = s.relative || !placed;
            for (NatureVoices.Piece p : s.pieces) {
                if (p.fresh) {
                    Playing q = new Playing(p.kind, p.variant, s.group);
                    q.set(p.x, p.y, p.z, p.gain, p.pitch, around);
                    p.handle = q;
                    if (!around) {
                        q.from(s);
                        SoundPhysicsLink.start(q);
                    }
                    sounds.play(q);
                } else if (p.handle instanceof Playing q) {
                    if (!around) q.from(s);
                    q.set(p.x, p.y, p.z, p.gain * q.seen(), p.pitch, around);
                }
            }
        }
        for (NatureVoices.Piece p : SCENE.voices.over) if (p.handle instanceof Playing q) q.end();
        events.removeIf(q -> q.isStopped() || q.life > 5 && !sounds.isActive(q));
        for (NatureVoices.Play p : SCENE.voices.plays) {
            if (events.size() >= EVENTS || channels() + AmbientSoundHandler.playing() >= ClientSettings.ambientMaxSources() + 2) break;
            Playing q = new Playing(p.kind(), p.variant(), p.group());
            q.set(p.x(), p.y(), p.z(), p.gain(), p.pitch(), !placed);
            if (placed) SoundPhysicsLink.start(q);
            sounds.play(q);
            events.add(q);
        }
    }

    // ------------------------------------------------------------------
    // What the scene is told
    // ------------------------------------------------------------------

    private static void settings(Minecraft mc) {
        boolean weather = mc.options.getSoundSourceVolume(SoundSource.WEATHER) > 0f, near = mc.options.getSoundSourceVolume(SoundSource.AMBIENT) > 0f;
        boolean wind = ClientSettings.windSounds() && weather;
        placed = ClientSettings.ambientSounds();
        int mode = AmbientSoundHandler.overlapMode();
        float nature = ClientSettings.natureVolume() / 100f, all = nature * ClientSettings.windVolume() / 100f, green = nature * ClientSettings.foliageVolume() / 100f, sand = nature * ClientSettings.sandVolume() / 100f;
        float[] g = SCENE.gains;
        g[Family.LEAVES.ordinal()] = (placed ? weather ? ClientSettings.ambientTrees() / 100f * AmbientMix.overlap(mode, Family.LEAVES) : 0 : wind ? 1 : 0) * green * outside;
        g[Family.GRASS.ordinal()] = (placed ? weather ? ClientSettings.ambientGrass() / 100f * AmbientMix.overlap(mode, Family.GRASS) : 0 : wind ? 1 : 0) * green * outside;
        g[Family.SAND.ordinal()] = (placed ? weather ? ClientSettings.ambientSand() / 100f * AmbientMix.overlap(mode, Family.SAND) : 0 : wind ? 1 : 0) * sand * outside;
        g[Family.WATER.ordinal()] = placed && near ? nature * ClientSettings.ambientWater() / 100f * AmbientMix.overlap(mode, Family.WATER) : 0;
        float area = placed ? ClientSettings.ambientAreaWind() / 100f * AmbientMix.overlap(mode, Family.AIR) : 0;
        g[Family.WHISTLE.ordinal()] = placed && weather && ClientSettings.ambientWhistle() ? ClientSettings.ambientAreaWind() / 100f * all * outside : 0;
        // (nought: the wind has no direction, but is heard)
        g[Family.AIR.ordinal()] = wind ? all * (area > 0 ? area : 1) * outside : 0;
        directed = area > 0;
        g[Family.WIND.ordinal()] = wind ? all * outside : 0;
    }

    private static boolean directed;

    private static SoundPhysicsLink.Out out = new SoundPhysicsLink.Out();

    private static void ear(ClientLevel level) {
        ClientWeather.windAt(EAR.x, EAR.y, EAR.z, UVI);
        WEATHER.turbulence = UVI[2];
        double l = Math.hypot(UVI[0], UVI[1]);
        EAR.open = EarShelter.open();
        EAR.exposure = EarShelter.exposure();
        EAR.indoor = AmbientMix.indoor(EAR.open, EarShelter.connected());
        EAR.physics = placed ? SoundPhysicsLink.reach() : 0;
        EAR.fromFar = 8;
        EAR.indoors = directed && EAR.physics < SoundPhysicsLink.OUT && EarShelter.opening(AT);
        if (EAR.physics >= SoundPhysicsLink.OUT) {   // out under the sky: what comes in through walls and doors is that mod's business
            EAR.indoor = 1f;
            EAR.fromFar = SoundPhysicsLink.OUT;
            var p = out.at(level, EAR.x, EAR.y, EAR.z, directed && l > 1e-3 ? -UVI[0] / l : 0, 0.12, directed && l > 1e-3 ? -UVI[1] / l : 0);
            EAR.fromX = p.x - EAR.x;
            EAR.fromY = p.y - EAR.y;
            EAR.fromZ = p.z - EAR.z;
        } else if (EAR.indoors) {
            EAR.fromX = AT[0];
            EAR.fromY = AT[1];
            EAR.fromZ = AT[2];
        } else {
            EAR.fromX = directed && l > 1e-3 ? -UVI[0] / l * 8 : 0;
            EAR.fromY = 3;
            EAR.fromZ = directed && l > 1e-3 ? -UVI[1] / l * 8 : 0;
        }
    }

    private static void weather(Minecraft mc, ClientLevel level, LocalPlayer player) {
        float soil = ClientWeather.w2(ClientPages.Column.SOIL_WET);
        WEATHER.wet = Math.max(ClientWeather.groundWet(), Float.isNaN(soil) ? 0f : soil);
        WEATHER.rain = ClientWeather.temperature() > 0 ? ClientWeather.rain(1f) : 0f;
        WEATHER.cold = ClientWeather.temperature() < -2f;
        WEATHER.gusts = ClientSettings.gustSwells();
        // (dry leaves lie about for some weeks after most have fallen, at day 290: weather.LeafWind)
        int doy = Season.dayOfYearOfDay(Season.dayIndex(level.getOverworldClockTime()));
        WEATHER.autumn = ClientWeather.temperature() >= 20f ? 0f : (float) WorldPlanet.seasonal(day -> {
            double d = (day - 305) / 35.0;
            return Math.exp(-d * d);
        }, doy, player.getZ() * WorldPlanet.metresPerBlock());
        EAR.onSand = level.getBlockState(player.blockPosition().below()).is(WindHazards.WIND_SAND);
    }

    private static List<NatureSpot> spots() {
        List<NatureSpot> out = NatureSpot.find(AmbientScanner.summaries(), EAR.x, EAR.y, EAR.z);
        if (EarShelter.edge(UVI[0], UVI[1], AT)) out.add(new NatureSpot(NatureGroup.WHISTLE, 0, EAR.x + AT[0], EAR.y + AT[1], EAR.z + AT[2], 1));
        double x = 0, y = 0, z = 0, n = 0;
        for (long[] t : thin) {
            if (t == null) continue;
            double w = t[1] / 4.0;
            x += w * (BlockPos.getX(t[0]) + 0.5);
            y += w * (BlockPos.getY(t[0]) + 0.5);
            z += w * (BlockPos.getZ(t[0]) + 0.5);
            n += w;
        }
        if (n > 0) out.add(new NatureSpot(NatureGroup.HUM, 0, x / n, y / n, z / n, (float) n));
        return out;
    }

    /** Thin things near the ear (chains, bars, rails, ropes): place and weight in quarters; found by looking at a few blocks a tick. */
    private static final long[][] thin = new long[24][];
    private static final int THIN_REACH = 7;

    private static void thin(ClientLevel level) {
        java.util.Random r = SCENE.voices.random();
        for (int k = 0; k < 8; k++) {
            POS.set((int) Math.floor(EAR.x) + r.nextInt(2 * THIN_REACH + 1) - THIN_REACH, (int) Math.floor(EAR.y) + r.nextInt(9) - 3, (int) Math.floor(EAR.z) + r.nextInt(2 * THIN_REACH + 1) - THIN_REACH);
            if (!level.hasChunk(POS.getX() >> 4, POS.getZ() >> 4)) continue;
            int w = thin(level.getBlockState(POS));
            if (w == 0) continue;
            long at = POS.asLong();
            int free = -1;
            boolean known = false;
            for (int i = 0; i < thin.length; i++) {
                if (thin[i] == null) free = i;
                else if (thin[i][0] == at) known = true;
            }
            if (!known && free >= 0) thin[free] = new long[]{at, w};
        }
        int i = (int) (ticks % thin.length);
        if (thin[i] == null) return;
        POS.set(thin[i][0]);
        if (Math.abs(POS.getX() - EAR.x) > THIN_REACH + 3 || Math.abs(POS.getZ() - EAR.z) > THIN_REACH + 3 || Math.abs(POS.getY() - EAR.y) > 9
                || !level.hasChunk(POS.getX() >> 4, POS.getZ() >> 4) || thin(level.getBlockState(POS)) == 0) thin[i] = null;
    }

    private static int thin(BlockState s) {
        var b = s.getBlock();
        if (b instanceof ChainBlock || b instanceof LightningRodBlock) return 4;
        if (b instanceof IronBarsBlock) return b instanceof StainedGlassPaneBlock || b == Blocks.GLASS_PANE ? 0 : 4;
        return b instanceof TripWireBlock ? 2 : b instanceof FenceBlock ? 1 : 0;
    }

    /** What stands between the ear and a few of the places, those first that were looked at longest ago. */
    private static void hidden(ClientLevel level) {
        float indoor = AmbientMix.indoor(EAR.open, EarShelter.connected());
        for (int n = 0; n < HIDDEN_A_TICK; n++) {
            NatureScene.Voice v = null;
            for (NatureScene.Voice o : SCENE.heard) if (ticks - o.throughAt >= HIDDEN_EVERY && (v == null || o.throughAt < v.throughAt)) v = o;
            if (v == null) return;
            boolean first = v.throughAt < 0;
            v.throughAt = ticks;
            int bx = (int) Math.floor(v.x()), bz = (int) Math.floor(v.z());
            boolean out = !level.hasChunk(bx >> 4, bz >> 4) || v.y() >= level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) - 1;
            float raw = AmbientMix.occlusion(Occlusion.count(level, EAR.x, EAR.y, EAR.z, v.x(), v.y(), v.z(), EAR.water));
            v.hidden = first ? raw : v.hidden + (raw - v.hidden) * 0.3f;
            v.through = AmbientMix.occlusionGain(v.hidden, indoor, out);
            v.dull = AmbientMix.occlusionPitch(v.hidden);
        }
    }

    // ------------------------------------------------------------------
    // For /td-ambient
    // ------------------------------------------------------------------

    static List<String> status() {
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "wind and water: %d places, %d pieces, %d events; %.0f us a tick, %.0f at most", SCENE.heard.size(), SCENE.voices.channels(), events.size(),
                counted == 0 ? 0 : nanos / 1e3 / counted, nanosMost / 1e3));
        List<NatureScene.Voice> all = new ArrayList<>(SCENE.heard);
        if (SCENE.ear() != null) all.add(SCENE.ear());
        if (SCENE.air() != null) all.add(SCENE.air());
        for (NatureScene.Voice v : all) {
            NatureSpot k = v.spot;
            StringBuilder files = new StringBuilder();
            for (NatureVoices.Piece p : v.source.pieces) files.append(files.isEmpty() ? "" : "+").append(p.kind.file(p.variant));
            out.add(String.format(Locale.ROOT, "%-8s %-22s d=%4.1f wind=%4.1f level=%4.1f dB(A) gain=%.3f pitch=%.2f through=%.2f%s%s", k.group, files,
                    k.group == NatureGroup.EAR || k.group == NatureGroup.AIR ? 0 : k.distance(EAR.x, EAR.y, EAR.z), v.wind, v.level, v.source.gain, v.source.pitch, v.through, EAR.physics > 0 && k.group != NatureGroup.EAR ? " (left to Sound Physics)" : "",
                    k.group.family == Family.WATER ? String.format(Locale.ROOT, k.group == NatureGroup.FALL ? " drop=%.1f flow=%.2f" : k.group == NatureGroup.RIVER ? " v=%.2f h=%.1f" : " v=%.2f", k.a, k.b) : ""));
        }
        for (Playing q : events) out.add("event    " + q.kind.file(q.variant));
        return out;
    }

    static List<String> cells() {
        List<String> out = new ArrayList<>();
        for (NatureSpot k : spots()) {
            out.add(String.format(Locale.ROOT, "%-8s at %.0f %.0f %.0f amount=%.0f d=%.0f%s", k.group, k.x, k.y, k.z, k.mass, k.distance(EAR.x, EAR.y, EAR.z),
                    k.group.family == Family.WATER ? String.format(Locale.ROOT, " a=%.2f b=%.2f %.0f dB(A)", k.a, k.b, NatureMix.waterLevel(k.mass, (float) k.distance(EAR.x, EAR.y, EAR.z), k.size)) : ""));
        }
        return out;
    }

    /** Pieces and events that play now. */
    static int channels() {
        return SCENE.voices.channels() + events.size();
    }
}
