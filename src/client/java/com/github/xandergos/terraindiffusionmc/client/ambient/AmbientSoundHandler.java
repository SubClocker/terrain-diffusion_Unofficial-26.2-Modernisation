package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.client.surf.ShoreVoices;
import com.github.xandergos.terraindiffusionmc.client.surf.SurfManager;
import com.github.xandergos.terraindiffusionmc.client.surf.SurfSound;
import com.github.xandergos.terraindiffusionmc.client.surf.SurfVoices;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.WeatherSounds;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Positional ambient sounds (#72): sounds placed in the world around the player where they come from, driven by the weather
 * and the land. Wind in crowns and grass, blowing sand, brooks, rivers and falls are {@link NatureSounds}; here surf breaks
 * on the shore in the rhythm of the waves, distant surf is heard from further when it is big, and still water laps.
 *
 * <p>{@link AmbientScanner} summarises the chunks around; every 10 ticks the cells of the shore are grouped into clusters
 * ({@link AmbientClusters}), each gets a volume from the waves at its place ({@link AmbientMix}), and the most audible play
 * within the budget ({@link AmbientBudget}). Sounds keep their identity while their cluster stays put, so nothing restarts;
 * they crossfade as the player moves. Occlusion is a voxel walk from the ear to each sound every 10 ticks
 * ({@link Occlusion}), combined with the shelter of the ear ({@link EarShelter}).
 */
public final class AmbientSoundHandler {
    private static final int SELECT_EVERY = 10, OCC_EVERY = 10, OCC_PER_TICK = 3, RETRY_TICKS = 100, MAX_BREAKS = 3;

    private static final List<Emitter> emitters = new ArrayList<>();
    private static final List<Emitter> breaks = new ArrayList<>();
    private static final Map<Long, Surf> surf = new HashMap<>();
    private static final int[] retryAt = new int[AmbientMix.Cat.values().length];
    private static final RandomSource RANDOM = RandomSource.create();
    private static final float[] UVI = new float[3];
    private static final double[] P = new double[3];
    /** The drawn surf's own sounds: what is played, an emitter for each of its loops (null: silent). */
    private static final SurfVoices VOICES = new SurfVoices();
    private static final Emitter[] LOOPS = new Emitter[VOICES.loops.length];
    /** The water's edge beside the ear: the hiss on either side and the rest of the shore (an emitter each), the short sounds. */
    private static final ShoreVoices SHORE = new ShoreVoices(System.nanoTime());
    private static final ShoreEdges EDGES = new ShoreEdges();
    private static final Emitter[] SHORE_LOOPS = new Emitter[4];
    private static final List<Emitter> laps = new ArrayList<>();
    /** How much of the edge the ear has beside it (0..1): the wash and the lapping heard from further away give way to it. */
    private static float beside;
    private static final boolean AMBIENT_SOUNDS_MOD = FabricLoader.getInstance().isModLoaded("ambientsounds");

    private static long ticks;
    private static boolean wasOn, physics;

    private AmbientSoundHandler() {
    }

    /** What the surf of a near shore emitter is doing. */
    private static final class Surf {
        float h, t, level, edges, gain, tanX, tanZ;
        long lastBreak = Long.MIN_VALUE / 2, nextBreak;
        int waves, setLeft, nextSet = 7;
    }

    /** One candidate's plan, carried through the budget. */
    private record Plan(AmbientMix.Cat cat, long key, SoundEvent event, float vol, float pitch, double x, double y, double z,
                        Emitter existing, int variant, Surf surf, AmbientClusters.Cluster from) {
    }

    // ------------------------------------------------------------------

    /** Called every client tick. */
    public static void tick(Minecraft mc) {
        ticks++;
        // (a tube of water round the ear keeps the wind out)
        NatureSounds.outside = VOICES.outside;
        NatureSounds.tick(mc, taken());
        SoundManager sounds = mc.getSoundManager();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        boolean on = ClientSettings.ambientSounds() && player != null && level != null && ClientWeather.active()
                && level.dimension() == Level.OVERWORLD
                && mc.options.getSoundSourceVolume(SoundSource.MASTER) > 0f;
        if (!on) {
            if (wasOn) {
                for (Emitter e : emitters) e.fading = true;
                quietSurf();
                quietShore();
                VOICES.outside = 1f;
                wasOn = false;
            }
            housekeeping(sounds);
            return;
        }
        wasOn = true;
        if (mc.isPaused()) return;
        double ex = player.getX(), ey = player.getEyeY(), ez = player.getZ();
        // (that mod's filter would stay on a loop it no longer works on: such loops give way to new ones)
        if (physics && !SoundPhysicsLink.on()) {
            for (Emitter e : emitters) e.fading = true;
            for (Emitter[] all : new Emitter[][]{LOOPS, SHORE_LOOPS}) for (int i = 0; i < all.length; i++) {
                if (all[i] != null) all[i].fading = true;
                all[i] = null;
            }
        }
        physics = SoundPhysicsLink.on();
        if (ticks % SELECT_EVERY == 0) select(mc, level, player, ex, ey, ez);
        follow(level, ex, ey, ez);
        surfTick(sounds, player.isEyeInFluid(FluidTags.WATER));
        voices(mc, sounds, player.isEyeInFluid(FluidTags.WATER));
        shore(mc, sounds, level, player.isEyeInFluid(FluidTags.WATER));
        occlusion(level, ex, ey, ez, player.isEyeInFluid(FluidTags.WATER));
        housekeeping(sounds);
    }

    /** Stops everything and forgets the land (on leaving a world). */
    public static void reset() {
        for (Emitter e : emitters) e.end();
        for (Emitter e : breaks) e.end();
        for (Emitter e : laps) e.end();
        quietSurf();
        quietShore();
        emitters.clear();
        breaks.clear();
        laps.clear();
        surf.clear();
        java.util.Arrays.fill(retryAt, 0);
        NatureSounds.reset();
        wasOn = false;
        ticks = 0;
    }

    // ------------------------------------------------------------------
    // Selection
    // ------------------------------------------------------------------

    static int overlapMode() {
        return switch (ClientSettings.ambientOverlap()) {
            case FULL -> AmbientMix.FULL;
            case REDUCED -> AmbientMix.REDUCED;
            case MINIMAL -> AmbientMix.MINIMAL;
            case AUTO -> AMBIENT_SOUNDS_MOD ? AmbientMix.REDUCED : AmbientMix.FULL;
        };
    }

    /** The player's slider for the surf, times the overlap with AmbientSounds. */
    private static float gain(AmbientMix.Cat c, int mode) {
        return ClientSettings.ambientSurf() / 100f * AmbientMix.overlap(mode, c);
    }

    /** What the surf and the water's edge take of the sounds a player lets play at once; the wind and the rivers have the rest. */
    private static int taken() {
        int edge = 0;
        for (Emitter e : SHORE_LOOPS) if (e != null) edge++;
        // (the laps on still water come as they come, those at a river's bank wait their turn)
        return emitters.size() + surfLoops() + edge + (edge > 0 && bank == 1f ? 1 : 0);
    }

    /** What the sounds of the water's edge are multiplied by here: 1 but for the bank of a river. */
    private static float bank = 1f;

    /** Whether as many sounds play as a player lets play at once, a piece that fades into the next counted once. */
    static boolean full() {
        return NatureSounds.apart() + playing() >= ClientSettings.ambientMaxSources();
    }

    /** All sounds of the surf and the shore that play now. */
    static int playing() {
        int n = emitters.size() + breaks.size() + laps.size();
        for (Emitter e : LOOPS) if (e != null) n++;
        for (Emitter e : SHORE_LOOPS) if (e != null) n++;
        return n;
    }

    private static void select(Minecraft mc, ClientLevel level, LocalPlayer player, double ex, double ey, double ez) {
        int mode = overlapMode();
        boolean underwater = player.isEyeInFluid(FluidTags.WATER);
        boolean waterAudible = mc.options.getSoundSourceVolume(SoundSource.AMBIENT) > 0f;
        float under = underwater ? 0.2f : 1f, underPitch = underwater ? 0.8f : 1f;

        List<AmbientBudget.Candidate> cands = new ArrayList<>();
        Set<Emitter> claimed = new HashSet<>();
        float bestNearSurf = 0f;
        boolean nearSurfClose = false;
        AmbientMix.Cat cat = AmbientMix.Cat.SURF;
        float g = gain(cat, mode);
        if (g > 0f && waterAudible) {
            for (AmbientClusters.Cluster k : AmbientClusters.build(AmbientScanner.summaries(), cat, ex, ey, ez, cat.cap * 2 + 2)) {
                AmbientClusters.place(k, ex, ey, ez, P);
                double px = P[0], py = P[1], pz = P[2];
                Emitter old = match(cat, px, py, pz, k.key, claimed);
                ClientWeather.windAt(px, py, pz, UVI);
                float rho = AmbientMix.detune(old != null ? old.key : k.key);
                float[] ht = sea(k.x, k.z, (float) Math.hypot(UVI[0], UVI[1]));
                Surf sf = old != null ? surf.get(old.key) : null;
                if (sf == null) {
                    sf = new Surf();
                    sf.nextBreak = ticks + (long) (RANDOM.nextFloat() * 20f * Math.max(ht[1], 2f));
                }
                sf.h = ht[0];
                sf.t = ht[1];
                sf.level = AmbientMix.surfLevel(ht[0], ht[1]);
                sf.edges = k.mass;
                float len = (float) Math.hypot(k.nx, k.nz);
                sf.tanX = len > 0 ? -k.nz / len : 1f;
                sf.tanZ = len > 0 ? k.nx / len : 0f;
                sf.gain = g * under;
                float env = AmbientMix.washEnv((ticks - sf.lastBreak) / 20f, sf.t);
                float vol = AmbientMix.surfWash(k.mass, sf.level, env) * g * under;
                float pitch = AmbientMix.clampPitch(AmbientMix.clampPitch(rho * (1.02f - 0.06f * AmbientMix.clamp01(sf.h / 3f))) * underPitch);
                double d = dist(px, py, pz, ex, ey, ez);
                float audible = vol * AmbientMix.distGain((float) d, cat.range) * (old != null ? old.occGain : 1f);
                bestNearSurf = Math.max(bestNearSurf, audible);
                if (d < 24 && (old == null || old.occ < 0.6f)) nearSurfClose = true;
                cands.add(new AmbientBudget.Candidate(cat, old != null ? old.key : k.key, audible, old != null && old.quiet < 60,
                        old != null ? old.age : 0,
                        new Plan(cat, old != null ? old.key : k.key, WeatherSounds.AMBIENT_SURF_WASH, vol, pitch, px, py, pz, old, 0, sf, physics ? k : null)));
            }
        }

        // distant surf: from the direction of the nearest shore found on the lattice
        float farD = AmbientScanner.farDistance();
        float gFar = gain(AmbientMix.Cat.SURF_FAR, mode);
        // (where the surf is drawn, shore() has the rest of the shore)
        if (waterAudible && gFar > 0f && Float.isFinite(farD) && !nearSurfClose && SurfManager.shore() == null) {
            ClientWeather.windAt(AmbientScanner.farX(), ClientWeather.seaLevel() + 2, AmbientScanner.farZ(), UVI);
            float[] ht = sea(AmbientScanner.farX(), AmbientScanner.farZ(), (float) Math.hypot(UVI[0], UVI[1]));
            float lvl = AmbientMix.surfLevel(ht[0], ht[1]);
            float vol = AmbientMix.distantSurf(lvl, farD, ht[0], AmbientScanner.farExtent()) * gFar * under;
            Emitter old = first(AmbientMix.Cat.SURF_FAR, claimed);
            cands.add(new AmbientBudget.Candidate(AmbientMix.Cat.SURF_FAR, 1L, vol, old != null && old.quiet < 60,
                    old != null ? old.age : 0, new Plan(AmbientMix.Cat.SURF_FAR, 1L, WeatherSounds.AMBIENT_SURF_DISTANT, vol,
                    AmbientMix.clampPitch((1.0f - 0.05f * AmbientMix.clamp01(ht[0] / 3f)) * underPitch),
                    ex, ey + 2, ez, old, 0, null, null)));
        }

        List<AmbientBudget.Candidate> chosen = AmbientBudget.select(cands, Math.max(2, ClientSettings.ambientMaxSources() - surfLoops()));
        apply(mc.getSoundManager(), chosen);
    }

    /** Starts, steers and fades the emitters for the chosen plans. */
    private static void apply(SoundManager sounds, List<AmbientBudget.Candidate> chosen) {
        Set<Emitter> keep = new HashSet<>();
        Map<Long, Surf> nextSurf = new HashMap<>();
        for (AmbientBudget.Candidate c : chosen) {
            Plan p = (Plan) c.payload;
            Emitter e = p.existing();
            if (e != null && e.event != p.event()) {   // a new variant: crossfade
                e.fading = true;
                e = null;
            }
            if (e == null) {
                if (ticks < retryAt[p.cat().ordinal()]) continue;
                boolean positional = p.cat() != AmbientMix.Cat.SURF_FAR;
                e = new Emitter(p.cat(), p.key(), p.event(), SoundSource.AMBIENT, positional, true);
                e.variant = p.variant();
                e.targetPitch = p.pitch();
                e.target = p.vol();
                e.physics = SoundPhysicsLink.at(p.x(), p.y(), p.z());
                e.from(p.from());
                e.snap(p.x(), p.y(), p.z());
                if (e.positional) SoundPhysicsLink.start(e);
                if (sounds.play(e) == SoundEngine.PlayResult.NOT_STARTED) {
                    retryAt[p.cat().ordinal()] = (int) Math.min(Integer.MAX_VALUE, ticks + RETRY_TICKS);
                    continue;
                }
                emitters.add(e);
            }
            e.variant = p.variant();
            e.target = p.vol();
            e.targetPitch = p.pitch();
            e.audible = c.audible;
            if (e.positional) {
                e.tx = p.x();
                e.ty = p.y();
                e.tz = p.z();
                e.from(p.from());
            }
            e.quiet = c.audible < AmbientMix.MIN_AUDIBLE ? e.quiet + SELECT_EVERY : 0;
            keep.add(e);
            if (p.surf() != null) nextSurf.put(e.key, p.surf());
        }
        for (Emitter e : emitters) if (!keep.contains(e)) e.fading = true;
        // at most N at once: the quietest fading ones beyond the budget stop now
        int over = emitters.size() + surfLoops() - ClientSettings.ambientMaxSources();
        if (over > 0) {
            List<Emitter> fading = new ArrayList<>();
            for (Emitter e : emitters) if (e.fading && !e.isStopped()) fading.add(e);
            fading.sort(java.util.Comparator.comparingDouble(Emitter::volume));
            for (int i = 0; i < Math.min(over, fading.size()); i++) fading.get(i).end();
        }
        surf.clear();
        surf.putAll(nextSurf);
    }

    /** The active emitter of a kind nearest the place (within 6 blocks) or with the key, not yet claimed. */
    private static Emitter match(AmbientMix.Cat cat, double x, double y, double z, long key, Set<Emitter> claimed) {
        Emitter best = null;
        double bestD = 36.0;
        for (Emitter e : emitters) {
            if (e.cat != cat || e.fading || claimed.contains(e)) continue;
            if (e.key == key) {
                best = e;
                break;
            }
            double dx = e.tx - x, dy = e.ty - y, dz = e.tz - z;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 < bestD) {
                bestD = d2;
                best = e;
            }
        }
        if (best != null) claimed.add(best);
        return best;
    }

    private static Emitter first(AmbientMix.Cat cat, Set<Emitter> claimed) {
        for (Emitter e : emitters) {
            if (e.cat == cat && !e.fading && !claimed.contains(e)) {
                claimed.add(e);
                return e;
            }
        }
        return null;
    }

    /** Wave height (m) and period (s) at a sea column: the weather's wind sea, else one of the local wind. */
    private static float[] sea(double x, double z, float u) {
        ClientWeather.Sea s = ClientWeather.seaAt(x, z);
        float h = (float) Math.hypot(s.hsWind(), s.hsSwell());
        float t = Math.max(Math.max(s.tpWind(), s.tpSwell()), 2f);
        if (!(h > 0f) || s.waterKind() != 1) {
            h = AmbientMix.fetchHs(u, 200_000f);
            t = AmbientMix.fetchTp(u, 200_000f);
        }
        return new float[]{h, t};
    }

    // ------------------------------------------------------------------
    // Every tick
    // ------------------------------------------------------------------

    /** The distant surf follows the ear. */
    private static void follow(ClientLevel level, double ex, double ey, double ez) {
        for (Emitter e : emitters) {
            e.physics = SoundPhysicsLink.at(e.tx, e.ty, e.tz);
            if (e.cat != AmbientMix.Cat.SURF_FAR) continue;
            if (physics) {
                e.toward(level, ex, ey, ez, AmbientScanner.farDirX(), 0.08, AmbientScanner.farDirZ());
                continue;
            }
            e.tx = ex + AmbientScanner.farDirX() * 10.0;
            e.ty = ey + 2.0;
            e.tz = ez + AmbientScanner.farDirZ() * 10.0;
        }
    }

    /** Waves break on the near shores one period apart, bigger in sets; the wash swells after each. */
    private static void surfTick(SoundManager sounds, boolean underwater) {
        for (Emitter e : emitters) {
            if (e.cat != AmbientMix.Cat.SURF || e.fading) continue;
            Surf s = surf.get(e.key);
            if (s == null) continue;
            float env = AmbientMix.washEnv((ticks - s.lastBreak) / 20f, s.t);
            e.target = AmbientMix.surfWash(s.edges, s.level, env) * s.gain * (1f - 0.65f * beside);
            // where the surf is drawn, its own waves are heard where they come down (voices()): here only the wash follows them
            float seen = SurfManager.brokeNear(e.tx, e.tz, 14);
            if (!Float.isNaN(seen)) {
                if (seen > 0f && ticks - s.lastBreak >= 14) s.lastBreak = ticks;
                continue;
            }
            if (ticks < s.nextBreak) continue;
            s.nextBreak = ticks + AmbientMix.nextBreakTicks(s.t, RANDOM.nextFloat());
            s.waves++;
            boolean inSet = false;
            if (s.setLeft > 0) {
                s.setLeft--;
                inSet = true;
            } else if (s.waves >= s.nextSet) {
                s.setLeft = 2;
                inSet = true;
                s.nextSet = s.waves + 6 + RANDOM.nextInt(4);
            }
            float hEff = s.h * (inSet ? 1.35f : 1f) * (0.85f + 0.3f * RANDOM.nextFloat());
            int kind = AmbientMix.breakEvent(hEff);
            if (kind < 0 || breaks.size() >= MAX_BREAKS || ticks < retryAt[AmbientMix.Cat.SURF.ordinal()]) continue;
            s.lastBreak = ticks;
            float vol = AmbientMix.breakVolume(s.edges, AmbientMix.surfLevel(hEff, s.t)) * s.gain * e.walled();
            if (vol < AmbientMix.MIN_AUDIBLE) continue;
            SoundEvent ev = kind == AmbientMix.SLAP ? WeatherSounds.AMBIENT_SURF_SLAP
                    : kind == AmbientMix.BREAK ? WeatherSounds.AMBIENT_SURF_BREAK : WeatherSounds.AMBIENT_SURF_CRASH;
            Emitter b = new Emitter(AmbientMix.Cat.SURF, e.key, ev, SoundSource.AMBIENT, true, false);
            double j = (RANDOM.nextFloat() * 2f - 1f) * 4f;
            b.targetPitch = AmbientMix.breakPitch(hEff, AmbientMix.detune(e.key + s.waves)) * (underwater ? 0.8f : 1f);
            b.occPitch = e.occPitch;
            b.physics = e.physics;
            b.snap(e.tx + s.tanX * j, e.ty, e.tz + s.tanZ * j);
            b.fixed(vol);
            SoundPhysicsLink.start(b);
            if (sounds.play(b) != SoundEngine.PlayResult.NOT_STARTED) breaks.add(b);
        }
    }

    /** The water's edge of the drawn surf in this tick. */
    private static List<SurfSound.Edge> edges = List.of();

    /** The drawn surf: a few loops that go along the crests with the lip as it comes down, and the short sounds. */
    private static void voices(Minecraft mc, SoundManager sounds, boolean underwater) {
        float g = gain(AmbientMix.Cat.SURF, overlapMode());
        SurfSound.Heard now = g > 0f && mc.options.getSoundSourceVolume(SoundSource.AMBIENT) > 0f ? SurfManager.heard() : null;
        edges = now == null || now.drowned() ? List.of() : now.edges();
        if (now == null && VOICES.silent()) {
            VOICES.outside = VOICES.outsideHigh = 1f;
            quietSurf();
            return;
        }
        var ear = mc.gameRenderer.mainCamera().position();
        VOICES.step(now == null ? SurfSound.Heard.NOTHING : now, ear.x, ear.y, ear.z);
        underwater |= now != null && now.drowned();   // (in a wave, over the game's still water)
        float under = g * (underwater ? 0.35f : 1f), low = underwater ? 0.8f : 1f;
        for (int i = 0; i < LOOPS.length; i++) {
            SurfVoices.Loop l = VOICES.loops[i];
            Emitter e = LOOPS[i];
            float v = l.gain * (underwater && l.kind != SurfVoices.ROAR ? 0.1f : under);
            if (e != null && (e.isStopped() || e.life++ > 5 && !sounds.isActive(e) && ++e.inactive > 20)) e = LOOPS[i] = null;
            if (e == null) {
                if (v < AmbientMix.MIN_AUDIBLE || ticks < retryAt[AmbientMix.Cat.SURF.ordinal()]) continue;
                e = new Emitter(AmbientMix.Cat.SURF, i, l.kind == SurfVoices.ROAR ? WeatherSounds.AMBIENT_SURF_ROAR
                        : l.kind == SurfVoices.RUSH ? WeatherSounds.AMBIENT_SURF_RUSH : WeatherSounds.AMBIENT_SURF_HOLLOW, SoundSource.AMBIENT, false, true);
                e.direct = true;
                e.wide = 6;   // (a stretch of the crest or the shore, for Sound Physics)
                e.targetPitch = l.pitch * low;
                placed(e, l.x, l.y, l.z);
                if (sounds.play(e) == SoundEngine.PlayResult.NOT_STARTED) {
                    retryAt[AmbientMix.Cat.SURF.ordinal()] = (int) Math.min(Integer.MAX_VALUE, ticks + RETRY_TICKS);
                    continue;
                }
                LOOPS[i] = e;
            }
            e.tx = l.x;
            e.ty = l.y;
            e.tz = l.z;
            e.physics = SoundPhysicsLink.at(l.x, l.y, l.z);
            // (what stands in the way holds back the high sounds more than the low ones: behind a dune the roar is left)
            e.target = l.kind == SurfVoices.RUSH ? v * e.walled() : v;
            e.targetPitch = l.pitch * low;
            e.audible = e.target * e.walled();
            // a loop that has been silent for some waves' time gives its channel back
            e.quiet = v < AmbientMix.MIN_AUDIBLE ? e.quiet + 1 : 0;
            if (e.quiet > 300) {
                e.fading = true;
                LOOPS[i] = null;
            }
        }
        for (SurfVoices.Play p : VOICES.plays) {
            if (breaks.size() >= SurfVoices.SHOTS) break;
            Emitter near = LOOPS[0];
            for (int i = 2; i < LOOPS.length - 1; i += 2) {
                if (LOOPS[i] != null && (near == null || dist(LOOPS[i].tx, 0, LOOPS[i].tz, p.x(), 0, p.z()) < dist(near.tx, 0, near.tz, p.x(), 0, p.z()))) near = LOOPS[i];
            }
            float v = p.gain() * under * (near == null ? 1f : near.walled());
            if (v < AmbientMix.MIN_AUDIBLE) continue;
            Emitter b = new Emitter(AmbientMix.Cat.SURF, 0, switch (p.kind()) {
                case SurfSound.LIP -> WeatherSounds.AMBIENT_SURF_RIP;
                case SurfSound.LAND -> WeatherSounds.AMBIENT_SURF_THUMP;
                case SurfSound.SPIT -> WeatherSounds.AMBIENT_SURF_SPIT;
                case SurfSound.ROCK -> WeatherSounds.AMBIENT_SURF_CLAP;
                default -> WeatherSounds.AMBIENT_SURF_SLAP;
            }, SoundSource.AMBIENT, false, false);
            b.targetPitch = p.pitch() * low;
            b.fixed(v);
            placed(b, p.x(), p.y(), p.z());
            if (sounds.play(b) != SoundEngine.PlayResult.NOT_STARTED) breaks.add(b);
        }
    }

    /**
     * The water's edge close to the ear: the sheet that runs up the shore and trickles back, of the drawn surf where there is
     * some, else of the ripples on still water; and the rest of the surf along the shore, heard between two waves.
     */
    private static void shore(Minecraft mc, SoundManager sounds, ClientLevel level, boolean underwater) {
        float g = gain(AmbientMix.Cat.SURF, overlapMode());
        boolean on = g > 0f && mc.options.getSoundSourceVolume(SoundSource.AMBIENT) > 0f;
        var ear = mc.gameRenderer.mainCamera().position();
        List<SurfSound.Edge> now = !on || underwater ? List.of() : edges;
        int[] ground = GROUND;
        bank = 1f;
        if (!now.isEmpty()) {
            for (int i = 0; i < Math.min(2, now.size()); i++) ground[i] = ShoreEdges.groundAt(level, now.get(i).x(), now.get(i).y() - 0.2, now.get(i).z());
        } else if (on && !underwater) {
            now = EDGES.tick(level, ear.x, ear.y, ear.z);
            ground = EDGES.ground;
            bank = EDGES.louder;
        }
        SurfSound.Shore line = on ? SurfManager.shore() : null;
        float close = 0f;
        for (SurfSound.Edge e : now) close += e.near();
        beside += (Math.min(1f, close) - beside) * 0.05f;
        if (now.isEmpty() && line == null && SHORE.silent()) {
            quietShore();
            return;
        }
        SHORE.step(now, ground, ear.x, ear.z);
        SHORE.rest(line, ear.x, ear.z);
        for (int i = 0; i < 4; i++) {
            ShoreVoices.Loop l = i < 2 ? SHORE.loops[i] : SHORE.along[i - 2];
            Emitter e = SHORE_LOOPS[i];
            float v = l.gain * g * (underwater ? i < 2 ? 0f : 0.35f : 1f) * (i < 2 ? bank : 1f);
            if (e != null && (e.isStopped() || e.life++ > 5 && !sounds.isActive(e) && ++e.inactive > 20)) e = SHORE_LOOPS[i] = null;
            if (e == null) {
                if (v < QUIET || ticks < retryAt[AmbientMix.Cat.SURF.ordinal()]) continue;
                e = new Emitter(AmbientMix.Cat.SURF, i, i < 2 ? WeatherSounds.AMBIENT_SHORE_HISS : WeatherSounds.AMBIENT_SHORE_FAR, SoundSource.AMBIENT, false, true);
                e.direct = true;
                e.wide = 6;   // (a stretch of the crest or the shore, for Sound Physics)
                e.targetPitch = l.pitch;
                placed(e, l.x, l.y, l.z);
                if (sounds.play(e) == SoundEngine.PlayResult.NOT_STARTED) {
                    retryAt[AmbientMix.Cat.SURF.ordinal()] = (int) Math.min(Integer.MAX_VALUE, ticks + RETRY_TICKS);
                    continue;
                }
                SHORE_LOOPS[i] = e;
            }
            e.tx = l.x;
            e.ty = l.y;
            e.tz = l.z;
            e.physics = SoundPhysicsLink.at(l.x, l.y, l.z);
            e.target = v;
            e.targetPitch = l.pitch * (underwater ? 0.8f : 1f);
            e.audible = v * e.walled();
            e.quiet = v < QUIET ? e.quiet + 1 : 0;
            if (e.quiet > 200) {
                e.fading = true;
                SHORE_LOOPS[i] = null;
            }
        }
        for (ShoreVoices.Play p : SHORE.plays) {
            if (laps.size() >= ShoreVoices.SHOTS) break;
            Emitter near = SHORE_LOOPS[1] == null || SHORE_LOOPS[0] != null && dist(SHORE_LOOPS[0].tx, 0, SHORE_LOOPS[0].tz, p.x(), 0, p.z())
                    < dist(SHORE_LOOPS[1].tx, 0, SHORE_LOOPS[1].tz, p.x(), 0, p.z()) ? SHORE_LOOPS[0] : SHORE_LOOPS[1];
            float v = p.gain() * g * (near == null ? 1f : near.walled()) * bank;
            if (v < QUIET || bank > 1f && full()) continue;
            Emitter b = new Emitter(AmbientMix.Cat.SURF, 0, switch (p.kind()) {
                case ShoreVoices.LAP -> WeatherSounds.AMBIENT_SHORE_LAP;
                case ShoreVoices.DRIP -> WeatherSounds.AMBIENT_SHORE_DRIP;
                case ShoreVoices.STONES -> WeatherSounds.AMBIENT_SHORE_PEBBLES;
                default -> WeatherSounds.AMBIENT_SHORE_GURGLE;
            }, SoundSource.AMBIENT, false, false);
            b.targetPitch = p.pitch();
            b.fixed(v);
            placed(b, p.x(), p.y(), p.z());
            if (sounds.play(b) != SoundEngine.PlayResult.NOT_STARTED) laps.add(b);
        }
    }

    /** Puts one of the drawn surf's sounds in its place, with Sound Physics where that mod is to work on it. */
    private static void placed(Emitter e, double x, double y, double z) {
        e.physics = SoundPhysicsLink.at(x, y, z);
        e.snap(x, y, z);
        SoundPhysicsLink.start(e);
    }

    private static final int[] GROUND = {0, 0};
    /** The water's edge is heard down to this (what else sounds there is as soft). */
    private static final float QUIET = 0.004f;

    private static void quietShore() {
        for (int i = 0; i < SHORE_LOOPS.length; i++) {
            if (SHORE_LOOPS[i] != null) SHORE_LOOPS[i].fading = true;
            SHORE_LOOPS[i] = null;
        }
        SHORE.clear();
        beside = 0f;
        edges = List.of();
    }

    /** The breaking sections that sound now, of the sounds a player lets play at once. */
    private static int surfLoops() {
        int n = 0;
        for (Emitter e : LOOPS) if (e != null && e.quiet < 20) n++;
        return (n + 1) / 2;
    }

    private static void quietSurf() {
        for (int i = 0; i < LOOPS.length; i++) {
            if (LOOPS[i] != null) LOOPS[i].fading = true;
            LOOPS[i] = null;
        }
        VOICES.clear();
    }

    /** Measures the occlusion of a few emitters a tick, the least recently measured first. */
    private static void occlusion(ClientLevel level, double ex, double ey, double ez, boolean earInWater) {
        float indoor = AmbientMix.indoor(EarShelter.open(), EarShelter.connected());
        for (int n = 0; n < OCC_PER_TICK; n++) {
            Emitter pick = null;
            for (Emitter e : emitters) {
                if (e.fading || ticks - e.occAt < OCC_EVERY) continue;
                if (pick == null || e.occAt < pick.occAt) pick = e;
            }
            for (Emitter e : LOOPS) {
                if (e != null && ticks - e.occAt >= OCC_EVERY && (pick == null || e.occAt < pick.occAt)) pick = e;
            }
            for (Emitter e : SHORE_LOOPS) {
                if (e != null && ticks - e.occAt >= OCC_EVERY && (pick == null || e.occAt < pick.occAt)) pick = e;
            }
            if (pick == null) break;
            boolean firstTime = pick.occAt < 0;
            pick.occAt = ticks;
            int bx = (int) Math.floor(pick.tx), bz = (int) Math.floor(pick.tz);
            boolean outside = !level.hasChunk(bx >> 4, bz >> 4)
                    || pick.ty >= level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - 1;
            if (!pick.positional && !pick.direct) {   // placed by direction: only the shelter of the ear
                pick.occ = 0f;
                pick.occGain = AmbientMix.occlusionGain(0f, indoor, true);
                pick.occPitch = 1f;
                continue;
            }
            float raw = AmbientMix.occlusion(Occlusion.count(level, ex, ey, ez, pick.tx, pick.ty, pick.tz, earInWater));
            pick.occ = firstTime ? raw : pick.occ + (raw - pick.occ) * 0.3f;
            pick.occGain = AmbientMix.occlusionGain(pick.occ, indoor, outside);
            pick.occPitch = AmbientMix.occlusionPitch(pick.occ);
        }
    }

    /** Drops what has stopped or been dropped by the engine. */
    private static void housekeeping(SoundManager sounds) {
        emitters.removeIf(e -> {
            e.life++;
            if (e.isStopped()) return true;
            if (e.life > 5 && !sounds.isActive(e)) {
                if (++e.inactive > 20) {
                    e.end();
                    return true;
                }
            } else {
                e.inactive = 0;
            }
            if (e.quiet > 60) e.fading = true;
            return false;
        });
        laps.removeIf(b -> b.isStopped() || ++b.life > 60 || b.life > 10 && !sounds.isActive(b));
        breaks.removeIf(b -> {
            b.life++;
            if (b.isStopped()) return true;
            if (b.life > 10 && !sounds.isActive(b)) return true;
            if (b.life > 200) {
                b.end();
                return true;
            }
            return false;
        });
    }

    // ------------------------------------------------------------------

    private static double dist(double ax, double ay, double az, double bx, double by, double bz) {
        double dx = ax - bx, dy = ay - by, dz = az - bz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // ------------------------------------------------------------------
    // For /td-ambient
    // ------------------------------------------------------------------

    static List<String> status(double ex, double ey, double ez) {
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "on=%s overlap=%s(mode %d) most=%d", ClientSettings.ambientSounds(), ClientSettings.ambientOverlap(),
                overlapMode(), ClientSettings.ambientMaxSources()));
        out.add("scanner: " + AmbientScanner.stats());
        String link = SoundPhysicsLink.status();
        if (link != null) out.add(link);
        out.addAll(NatureSounds.status());
        for (Emitter e : emitters) {
            out.add(String.format(Locale.ROOT, "%-8s %-34s d=%5.1f vol=%.3f->%.3f pitch=%.2f occ=%.2f g=%.2f%s aud=%.3f age=%d%s",
                    e.cat, e.event.location().getPath(), dist(e.tx, e.ty, e.tz, ex, ey, ez), e.volume(), e.target, e.getPitch(),
                    e.occ, e.occGain, e.physics ? " (left to Sound Physics)" : "", e.audible, e.age, e.fading ? " fading" : ""));
        }
        for (Emitter e : LOOPS) {
            if (e != null) out.add(String.format(Locale.ROOT, "breaker  %-34s d=%5.1f vol=%.3f pitch=%.2f occ=%.2f", e.event.location().getPath(),
                    dist(e.tx, e.ty, e.tz, ex, ey, ez), e.volume(), e.getPitch(), e.occ));
        }
        for (Emitter e : SHORE_LOOPS) {
            if (e != null) out.add(String.format(Locale.ROOT, "shore    %-34s d=%5.1f vol=%.3f pitch=%.2f occ=%.2f", e.event.location().getPath(),
                    dist(e.tx, e.ty, e.tz, ex, ey, ez), e.volume(), e.getPitch(), e.occ));
        }
        out.add(breaks.size() + " surf breaks and " + laps.size() + " laps playing");
        return out;
    }

    static List<String> cells(double ex, double ey, double ez) {
        List<String> out = NatureSounds.cells();
        for (AmbientClusters.Cluster k : AmbientClusters.build(AmbientScanner.summaries(), AmbientMix.Cat.SURF, ex, ey, ez, 5)) {
            out.add(String.format(Locale.ROOT, "surf    at %.0f %.0f %.0f edges=%.0f cells=%d", k.x, k.y, k.z, k.mass, k.cells));
        }
        out.add(String.format(Locale.ROOT, "far shore: d=%.0f dir=(%.2f, %.2f) extent=%.2f", AmbientScanner.farDistance(),
                AmbientScanner.farDirX(), AmbientScanner.farDirZ(), AmbientScanner.farExtent()));
        return out;
    }

    static List<String> probe(double ex, double ey, double ez) {
        ClientWeather.windAt(ex, ey, ez, UVI);
        float m = (float) Math.hypot(UVI[0], UVI[1]);
        float s = ClientWeather.gustAt(ex, ey, ez, ex, ez);
        float[] ht = sea(ex, ez, m);
        return List.of(String.format(Locale.ROOT,
                "s=%.1f m/s m=%.1f m/s H=%.2f m T=%.1f s surf level=%.2f open=%.2f connected=%.2f wet=%.2f flow data=%s",
                s, m, ht[0], ht[1], AmbientMix.surfLevel(ht[0], ht[1]), EarShelter.open(), EarShelter.connected(),
                ClientWeather.groundWet(), com.github.xandergos.terraindiffusionmc.world.RiverWater.isActive()));
    }
}
