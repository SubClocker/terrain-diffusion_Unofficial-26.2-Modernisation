package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.client.ambient.NatureGroup.Family;
import com.github.xandergos.terraindiffusionmc.client.ambient.NatureVoices.Source;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * All that wind and running water sound like around one ear: which places are heard ({@link #choose}, twice a second), what
 * each does now ({@link #step}, every tick: the wind of the moment there, the beat of the eddies behind a boulder) and the
 * single things that happen (a twig that stirs, canes that knock, a leaf driven over the ground, a drop). The game tells it
 * where the ear is and what the weather does, and plays {@link #voices}; no Minecraft in here.
 */
public final class NatureScene {
    /** The wind at a place (m/s): now, with the gust that goes by, and its mean. */
    public interface Air {
        float gust(double x, double y, double z);

        float mean(double x, double y, double z);
    }

    /** The ear and what it is in. */
    public static final class Ear {
        public double x, y, z;
        /** How much of the wind gets to it, 0..1, and how much louder the wind is for the place. */
        public float open = 1f, exposure = 1f;
        /** From where the wind outside is heard: straight against it, or through an opening ({@code indoors}). */
        public double fromX, fromY = 3, fromZ;
        public boolean indoors, water, onSand;
        /** How far off that place is (blocks). */
        public double fromFar = 8;
        /** How loud the outside is heard in here, 0..1. */
        public float indoor = 1f;
        /** Walls are left to Sound Physics Remastered for what is no further off than this (blocks): it is played as if they were not there. */
        public double physics;
    }

    /** The weather that is the same all round. */
    public static final class Weather {
        /** Wet ground and rain, 0..1; strength of the turbulence; how far the leaves have turned, 0..1. */
        public float wet, rain, turbulence = 0.2f, autumn;
        public boolean cold;
        /** Gusts are heard as they come; else the wind stays at its mean. */
        public boolean gusts = true;
    }

    /** A place that is heard. */
    public static final class Voice {
        public NatureSpot spot;
        public final Source source;
        /** The deep part of a big fall; or a second brook beside the first: two that never come round together. */
        Source second;
        private final NatureMix.Eddies eddies;
        private NatureKind was;
        private double x, y, z, beat;
        /** The wind there now, and the level at the ear (dB(A)) without what stands in the way. */
        public float wind, level;
        /** What stands in the way leaves this much of it; set by the game. */
        public float through = 1f, dull = 1f;
        public long throughAt = -1000;
        public float hidden;

        Voice(NatureSpot spot, Source source, long seed) {
            this.spot = spot;
            this.source = source;
            this.eddies = new NatureMix.Eddies(seed);
            x = spot.x;
            y = spot.y;
            z = spot.z;
        }

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public double z() {
            return z;
        }
    }

    /** Sounds this much softer than the loudest (dB) are not heard beside it. */
    private static final float MASKED = 26f;
    /** A place that is heard keeps its channel against one that is not by so much (dB). */
    private static final float KEEP = 4f;

    public final NatureVoices voices;
    public final List<Voice> heard = new ArrayList<>();
    /** Loudness of each family as the player set it. */
    public final float[] gains = new float[Family.values().length];
    /** Water still in the crowns, 0..1. */
    private float dripping;
    private final long seed;
    private Voice ear, air;

    public NatureScene(long seed) {
        this.seed = seed;
        this.voices = new NatureVoices(seed);
        Arrays.fill(gains, 1f);
    }

    // ------------------------------------------------------------------
    // Which are heard
    // ------------------------------------------------------------------

    private record Rated(NatureSpot spot, Voice old, float level) {
    }

    /** Of the sounds a player lets play at once this share are places: their pieces overlap for a second of four. */
    private static final float SHARE = 0.7f;

    /**
     * How many places are heard beside the wind in the ears and the wind over the land, where {@code most} sounds may play at once
     * and the surf and the water's edge have {@code taken} of them. The surf goes first: beside it one place is left, by a lake
     * two, elsewhere never fewer than three.
     */
    public static int places(int most, int taken) {
        return Math.max(Math.max(1, 3 - taken / 3), Math.round(SHARE * most) - 2 - taken);
    }

    /**
     * Chooses the places that are heard now: the loudest at the ear in the mean wind and its gusts, each family no more than its
     * share, {@code most} in all. One that is heard goes on under the place it is at now.
     */
    public void choose(List<NatureSpot> spots, Ear e, Air wind, Weather w, int most) {
        List<Rated> rated = new ArrayList<>();
        List<Voice> claimed = new ArrayList<>();
        // (first the places that are known, then those that moved)
        Voice[] was = new Voice[spots.size()];
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < was.length; i++) {
                if (was[i] == null && (was[i] = find(spots.get(i), claimed, pass == 0)) != null) claimed.add(was[i]);
            }
        }
        float loudest = 0;
        for (int i = 0; i < was.length; i++) {
            NatureSpot s = spots.get(i);
            if (gains[s.group.family.ordinal()] <= 0f || s.group == NatureGroup.LITTER) continue;
            Voice old = was[i];
            float m = s.group.family == Family.WATER ? 0f : wind.mean(s.x, s.y, s.z) * (1 + 0.8f * w.turbulence);
            float l = level(s, m, (float) s.distance(e.x, e.y, e.z), w, old == null ? null : old.was) + 40f * NatureMix.log10(old == null ? 1f : Math.max(old.through, 0.05f));
            if (l <= NatureMix.QUIET) continue;
            loudest = Math.max(loudest, l);
            rated.add(new Rated(s, old, l));
        }
        litter = null;
        for (NatureSpot s : spots) if (s.group == NatureGroup.LITTER && (litter == null || s.distance(e.x, e.y, e.z) < litter.distance(e.x, e.y, e.z))) litter = s;
        rated.sort(Comparator.comparingDouble(r -> -(r.level + (r.old != null ? KEEP : 0))));
        int[] count = new int[Family.values().length];
        List<Voice> next = new ArrayList<>();
        for (Rated r : rated) {
            int f = r.spot.group.family.ordinal();
            if (next.size() >= most) break;
            if (count[f] >= r.spot.group.family.most || r.level < loudest - MASKED - (r.old != null ? KEEP : 0)) continue;
            count[f]++;
            Voice v = r.old;
            if (v == null) {
                long key = r.spot.key;
                v = new Voice(r.spot, voices.source(r.spot.group, key), key * 0x9E3779B97F4A7C15L ^ seed + r.spot.group.ordinal());
                v.source.put(v.x, v.y, v.z);
            }
            v.spot = v.source.spot = r.spot;
            boolean two = r.spot.group == NatureGroup.FALL ? r.spot.a >= 4f && NatureMix.fallDeep(r.spot.mass, r.spot.a) > 55f
                    : r.spot.group == NatureGroup.RIVER && (v.was == NatureKind.BROOK || v.was == NatureKind.RIFFLE);
            if (two && next.size() + 1 < most) {
                if (v.second == null) v.second = voices.source(r.spot.group, ~r.spot.key);
                v.second.spot = r.spot;
                most--;
            } else if (v.second != null) {
                v.second.ending = true;
                v.second = null;
            }
            next.add(v);
        }
        for (Voice v : heard) if (!next.contains(v)) end(v);
        heard.clear();
        heard.addAll(next);
    }

    private NatureSpot litter;

    private static void end(Voice v) {
        v.source.ending = true;
        if (v.second != null) v.second.ending = true;
    }

    /** The voice of the same group with this place's key; or, not {@code same}, the nearest within 7 blocks. */
    private Voice find(NatureSpot s, List<Voice> claimed, boolean same) {
        Voice best = null;
        double least = 49;
        for (Voice v : heard) {
            if (v.spot.group != s.group || claimed.contains(v)) continue;
            if (same) {
                if (v.spot.key == s.key) return v;
                continue;
            }
            double d = (v.x - s.x) * (v.x - s.x) + (v.y - s.y) * (v.y - s.y) + (v.z - s.z) * (v.z - s.z);
            if (d < least) {
                least = d;
                best = v;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------
    // What each does
    // ------------------------------------------------------------------

    /** Level at the ear (dB(A)) of a place in wind s, d blocks away. */
    static float level(NatureSpot k, float s, float d, Weather w, NatureKind was) {
        return switch (k.group) {
            case BROAD -> NatureMix.broadLevel(s, k.mass, d);
            case ASPEN -> NatureMix.aspenLevel(s, k.mass, d);
            case NEEDLE -> NatureMix.needleLevel(s, k.mass, d);
            case PALM -> NatureMix.palmLevel(s, k.mass, d);
            case BAMBOO -> NatureMix.floor(NatureMix.broadLevel(s, k.mass * 3, d), -3f);
            case TWIG -> NatureMix.twigLevel(s, k.mass, d);
            case SHORT, TALL, DRY, REED, CROP -> NatureMix.grassLevel(k.group.ordinal() - NatureGroup.SHORT.ordinal(), s, k.mass, d, w.rain);
            case SAND -> NatureMix.sandLevel(NatureMix.saltation(s, NatureMix.SAND_FROM, w.wet), k.mass, d, false);
            case SNOW -> w.cold ? NatureMix.sandLevel(NatureMix.saltation(s, NatureMix.SNOW_FROM, 0), k.mass, d, true) : 0f;
            case RIVER, FALL, BOULDER -> NatureMix.waterLevel(k.mass, d, k.size);
            case WHISTLE -> NatureMix.whistleLevel(s, d);
            case HUM -> NatureMix.humLevel(s, k.mass, d);
            case LITTER, AIR, EAR -> 0f;
        };
    }

    /** What is played there, at which pitch. */
    private static void sound(Voice v, float s, Weather w, Source q) {
        NatureSpot k = v.spot;
        NatureKind kind;
        float pitch;
        switch (k.group) {
            case BROAD, BAMBOO -> {
                kind = NatureMix.broad(s, v.was);
                pitch = NatureMix.broadPitch(kind, s, w.wet) * (k.group == NatureGroup.BAMBOO ? 1.2f : 1f);
            }
            case ASPEN -> {
                kind = NatureKind.ASPEN;
                pitch = 0.9f + 0.015f * Math.min(s, 14f);
            }
            case NEEDLE -> {
                kind = NatureMix.needles(s, v.was);
                pitch = NatureMix.needlePitch(kind, s);
            }
            case PALM -> {
                kind = NatureKind.PALM;
                pitch = 0.85f + 0.02f * Math.min(s, 18f);
            }
            case TWIG -> {
                kind = NatureKind.TWIGS;
                pitch = Math.max(0.5f, Math.min(2f, 0.8f * s / 6.5f));
            }
            case SHORT, TALL, CROP -> {
                kind = k.group == NatureGroup.CROP && s > (v.was == NatureKind.GRASS_DRY ? 3.5f : 4.5f) ? NatureKind.GRASS_DRY : NatureKind.GRASS_SOFT;
                pitch = (kind == NatureKind.GRASS_DRY ? 0.85f : 0.9f) + 0.015f * Math.min(s, 20f);
            }
            case DRY, REED -> {
                kind = NatureKind.GRASS_DRY;
                pitch = (k.group == NatureGroup.REED ? 0.8f : 0.95f) + 0.015f * Math.min(s, 20f);
            }
            case SAND, SNOW -> {
                kind = k.group == NatureGroup.SAND ? NatureKind.SAND : NatureKind.SNOW;
                pitch = NatureMix.sandPitch(s);
            }
            case RIVER -> {
                kind = NatureMix.run(k.a, k.b, v.was);
                pitch = NatureMix.runPitch(kind, k.a, k.b);
            }
            case FALL -> {
                boolean thin = k.b < (v.was == NatureKind.PATTER || v.was == NatureKind.RIFFLE ? 0.3f : 0.22f);
                // (a step of a block or two is white water, not a fall)
                if (k.a < (v.was == NatureKind.RIFFLE || v.was == NatureKind.WHITE ? 2.4f : 2.1f)) kind = thin ? NatureKind.RIFFLE : NatureKind.WHITE;
                else kind = thin ? NatureKind.PATTER : NatureKind.FALL;
                pitch = Math.max(0.75f, Math.min(1.25f, (float) Math.pow(4 / Math.max(k.a, 1), 0.12)));
            }
            case BOULDER -> {
                kind = NatureKind.WHITE;
                pitch = Math.max(0.8f, Math.min(1.3f, (float) (Math.pow(k.a / 2, 0.2) * Math.pow(Math.max(k.b, 0.5), -0.1))));
            }
            case WHISTLE -> {
                kind = NatureKind.WHISTLE;
                pitch = NatureMix.whistlePitch(s);
            }
            case HUM -> {
                kind = NatureKind.HUM;
                pitch = NatureMix.humPitch(s);
            }
            default -> {
                return;
            }
        }
        q.kind = v.was = kind;
        q.wantPitch = pitch * AmbientMix.detune(k.key);
    }

    /** A tick, {@code dt} seconds after the last. */
    public void step(Ear e, Air wind, Weather w, double dt) {
        voices.begin(dt);
        float under = e.water ? 0.2f : 1f, low = e.water ? 0.75f : 1f;
        dripping += (float) (((w.rain > 0.02f ? Math.min(1f, 4 * w.rain) : 0f) - dripping) * Math.min(1, dt / (w.rain > 0.02f ? 15 : 100)));
        for (Voice v : heard) {
            NatureSpot k = v.spot;
            boolean water = k.group.family == Family.WATER;
            glide(v, dt);
            float d = (float) Math.sqrt((v.x - e.x) * (v.x - e.x) + (v.y - e.y) * (v.y - e.y) + (v.z - e.z) * (v.z - e.z));
            float s = water ? 0f : v.eddies.step(w.gusts ? wind.gust(v.x, v.y, v.z) : wind.mean(v.x, v.y, v.z), w.turbulence, dt);
            v.wind = s;
            float l = level(k, s, d, w, v.was);
            if (water && l > 0) {
                // a river surges a little; the eddies that a boulder sheds come and go at 0.2 U / D
                l += k.group == NatureGroup.FALL ? 0.8f * (v.eddies.step(8, 0.5f, dt) / 8 - 1) * 4 : 1.4f * (v.eddies.step(8, 0.5f, dt) / 8 - 1) * 4;
                if (k.group == NatureGroup.BOULDER) {
                    v.beat += 2 * Math.PI * 0.2 * k.a / Math.max(k.b, 0.7) * dt * (0.8 + 0.4 * voices.random().nextDouble());
                    l += 2.2f * (float) Math.sin(v.beat);
                }
            }
            v.level = l;
            sound(v, s, w, v.source);
            boolean left = d < e.physics;
            float through = left ? 1f : v.through, trim = gains[k.group.family.ordinal()] * NatureMix.trim(k.group.family, s), own = trim * through * under;
            v.source.wantGain = l <= 0f ? 0f : NatureMix.gain(v.source.kind, l, v.source.wantPitch) * own;
            v.source.wantPitch *= (left ? 1f : v.dull) * low;
            v.source.put(v.x, v.y, v.z);
            if (v.second != null && k.group == NatureGroup.RIVER) {
                v.source.wantGain *= 0.707f;
                v.second.kind = v.source.kind;
                v.second.wantGain = v.source.wantGain;
                v.second.wantPitch = v.source.wantPitch * 1.12f;
                v.second.put(v.x, v.y, v.z);
            } else if (v.second != null) {
                float deep = NatureMix.fallDeep(k.mass, k.a) - NatureMix.away(d, 3, 6);
                v.second.kind = NatureKind.FALL_DEEP;
                // (walls and corners hold back the deep sounds less)
                float note = NatureMix.fallDeepPitch(k.a);
                v.second.wantGain = NatureMix.gain(NatureKind.FALL_DEEP, deep + l - NatureMix.waterLevel(k.mass, d, k.size), note) * trim * (float) Math.sqrt(through) * under;
                v.second.wantPitch = note * low;
                v.second.put(v.x, v.y, v.z);
            }
            if (!e.water && v.through > 0.3f) happen(v, s, l, d, e, w, own);
        }
        own(e, wind, w, dt);
        voices.step(dt);
    }

    private static void glide(Voice v, double dt) {
        double dx = v.spot.x - v.x, dy = v.spot.y - v.y, dz = v.spot.z - v.z, far = Math.sqrt(dx * dx + dy * dy + dz * dz), most = 5 * dt;
        double k = far <= most ? 1 : far > 24 ? 1 : most / far;
        v.x += dx * k;
        v.y += dy * k;
        v.z += dz * k;
    }

    // ------------------------------------------------------------------
    // The wind at the ear and from where it comes
    // ------------------------------------------------------------------

    private void own(Ear e, Air wind, Weather w, double dt) {
        boolean roar = gains[Family.WIND.ordinal()] > 0f && !e.water, far = gains[Family.AIR.ordinal()] > 0f && !e.water;
        ear = keep(ear, NatureGroup.EAR, roar);
        air = keep(air, NatureGroup.AIR, far);
        if (!roar && !far) return;
        float now = w.gusts ? wind.gust(e.x, e.y, e.z) : wind.mean(e.x, e.y, e.z);
        if (ear != null) {
            float u = ear.eddies.step(now, w.turbulence, dt) * (float) Math.pow(AmbientMix.clamp01(e.open), 0.8);
            ear.wind = u;
            ear.level = NatureMix.earLevel(u);
            ear.source.relative = true;
            ear.source.kind = NatureKind.EAR;
            ear.source.wantGain = NatureMix.gain(NatureKind.EAR, ear.level, NatureMix.earPitch(u)) * NatureMix.trim(Family.WIND, u) * gains[Family.WIND.ordinal()];
            ear.source.wantPitch = NatureMix.earPitch(u);
        }
        if (air != null) {
            float s = air.eddies.step(now, 0.6f * w.turbulence, dt);
            air.wind = s;
            air.level = NatureMix.airLevel(s);
            air.source.kind = NatureKind.AIR;
            air.source.wantGain = NatureMix.gain(NatureKind.AIR, air.level, NatureMix.airPitch(s)) * NatureMix.trim(Family.AIR, s) * e.exposure * e.indoor * gains[Family.AIR.ordinal()];
            air.source.wantPitch = NatureMix.airPitch(s) * (e.indoors ? 0.85f : 1f);
            air.source.put(e.x + e.fromX, e.y + e.fromY, e.z + e.fromZ);
        }
    }

    private Voice keep(Voice v, NatureGroup g, boolean on) {
        if (!on) {
            if (v != null) end(v);
            return null;
        }
        return v != null ? v : new Voice(new NatureSpot(g, 0, 0, 0, 0, 1), voices.source(g, 0), seed + g.ordinal());
    }

    /** The voices of the wind itself, for the list of what plays; null: silent. */
    public Voice ear() {
        return ear;
    }

    public Voice air() {
        return air;
    }

    // ------------------------------------------------------------------
    // Single things
    // ------------------------------------------------------------------

    private void happen(Voice v, float s, float l, float d, Ear e, Weather w, float own) {
        NatureSpot k = v.spot;
        switch (k.group) {
            case BROAD, ASPEN, NEEDLE, PALM, TWIG, BAMBOO -> {
                float amount = Math.min(1f, k.mass / (k.group == NatureGroup.TWIG ? 20f : k.group == NatureGroup.PALM ? 60f : 150f));
                if (k.group == NatureGroup.BROAD && voices.chance(0.5 * NatureMix.flutters(s) * amount)) event(NatureKind.FLUTTER, v, 5, 36 + 22 * NatureMix.log10(s / 3), 4, 0.95 + 0.02 * s, e, own);
                if (k.group == NatureGroup.BAMBOO && voices.chance(1.1 * AmbientMix.smoothstep(2.2f, 9f, s) * amount)) event(NatureKind.KNOCK, v, 4, 46 + 20 * NatureMix.log10(s / 5), 4, 1, e, own);
                if (k.group == NatureGroup.BAMBOO && voices.chance(0.14 * AmbientMix.smoothstep(4f, 11f, s) * amount)) event(NatureKind.CREAK, v, 4, 45 + 15 * NatureMix.log10(s / 8), 4, 1.15, e, own);
                else if (k.group != NatureGroup.PALM && voices.chance(0.05 * AmbientMix.smoothstep(7f, 15f, s) * amount)) event(NatureKind.CREAK, v, 4, 46 + 15 * NatureMix.log10(s / 10), 4, 0.72, e, own);
                // drops that the wind shakes off after rain
                if (dripping > 0.03f && voices.chance(Math.min(6, 3.5 * dripping * amount * (1 + 0.12 * s)))) {
                    Random r = voices.random();
                    double x = e.x + 5 * r.nextGaussian(), z = e.z + 5 * r.nextGaussian();
                    if ((x - v.x) * (x - v.x) + (z - v.z) * (z - v.z) < 100) at(NatureKind.LEAF_DRIP, k.group, x, e.y - 1.5, z, 35, 3, 1, e, own);
                }
                // dry leaves run over the ground
                float dry = (1 - AmbientMix.clamp01(2 * w.wet)) * Math.max(k.group == NatureGroup.BROAD || k.group == NatureGroup.ASPEN ? w.autumn * amount : 0, litter != null && litter.distance(v.x, e.y, v.z) < 14 ? Math.min(1f, litter.mass / 12) : 0);
                if (dry > 0.05f && voices.chance(0.7 * dry * AmbientMix.smoothstep(3f, 8f, s))) {
                    Random r = voices.random();
                    at(NatureKind.SCUTTLE, k.group, e.x + 4 * r.nextGaussian(), e.y - 1.6, e.z + 4 * r.nextGaussian(), 36 + 28 * NatureMix.log10(s / 5), 3, 0.95 + 0.01 * s, e, own);
                }
            }
            case REED -> {
                if (voices.chance(1.7 * AmbientMix.smoothstep(2f, 8f, s) * Math.min(1f, k.mass / 25))) event(NatureKind.REED, v, 3, 39 + 28 * NatureMix.log10(s / 5), 4, 1, e, own);
            }
            case SAND, SNOW -> {
                boolean sand = k.group == NatureGroup.SAND;
                float flux = NatureMix.saltation(s, sand ? NatureMix.SAND_FROM : NatureMix.SNOW_FROM, sand ? w.wet : 0);
                if (flux > 0.05f && l > 0 && voices.chance(0.45 * Math.min(1, 2 * flux))) event(NatureKind.STREAK, v, 4, l + 3, d, (sand ? 1 : 0.72) * NatureMix.sandPitch(s), e, own);
                if (sand && e.onSand && flux > 0.4f && voices.chance(0.9 * Math.min(1, flux / 2))) {
                    Random r = voices.random();
                    at(NatureKind.GRAINS, k.group, e.x + 0.8 * e.fromX / e.fromFar + 0.4 * r.nextGaussian(), e.y - 0.7, e.z + 0.8 * e.fromZ / e.fromFar + 0.4 * r.nextGaussian(), 40 + 10 * NatureMix.log10(flux), 1, 1, e, own * e.open);
                }
            }
            case RIVER -> {
                if (v.was == NatureKind.BROOK && voices.chance(1.6 * (1 - 0.55 * AmbientMix.smoothstep(0.35f, 0.75f, k.a)) * Math.min(1, k.size / 6))) event(NatureKind.TRICKLE, v, 2, Math.max(l, 30) + 2, d, 1, e, own);
            }
            default -> {
            }
        }
    }

    /** Something at a voice's place, about {@code wide} blocks around it: {@code level} dB(A) at {@code from} blocks. */
    private void event(NatureKind kind, Voice v, double wide, float level, float from, double pitch, Ear e, float own) {
        Random r = voices.random();
        at(kind, v.spot.group, v.x + 0.6 * wide * r.nextGaussian(), v.y + 0.25 * wide * r.nextGaussian(), v.z + 0.6 * wide * r.nextGaussian(), level, from, pitch, e, own);
    }

    private void at(NatureKind kind, NatureGroup group, double x, double y, double z, float level, float from, double pitch, Ear e, float own) {
        float d = (float) Math.sqrt((x - e.x) * (x - e.x) + (y - e.y) * (y - e.y) + (z - e.z) * (z - e.z));
        voices.play(kind, group, x, y, z, NatureMix.gain(kind, level - NatureMix.away(d, from, 1.6f), 1f) * own, pitch);
    }

    /** Everything fades out. */
    public void quiet() {
        for (Voice v : heard) end(v);
        heard.clear();
        if (ear != null) end(ear);
        if (air != null) end(air);
        ear = air = null;
        litter = null;
        voices.clear();
    }
}
