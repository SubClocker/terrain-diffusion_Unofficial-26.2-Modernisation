package com.github.xandergos.terraindiffusionmc.client.ambient;

import java.util.Random;

/**
 * How loud and how high the wind and running water sound: pure arithmetic with no game classes, like {@link AmbientMix}.
 *
 * <p>Every source has its level at the ear in dB(A), as it would be out of doors (a block counts as a metre for sound).
 * Between a stirred twig and a storm lie 70 dB, more than a game played at one volume can hold: {@link #gain} brings 10 dB
 * down to {@link #SQUEEZE} times 10, for all kinds alike, so that what is louder in nature is louder here.
 */
public final class NatureMix {
    private NatureMix() {
    }

    /** What is left of a difference in level. */
    public static final float SQUEEZE = 0.5f;
    /**
     * What 60 dB(A) are played at (dB(A) under full scale). The measure is the breaking waves of this mod: a wave of 1 m
     * reaches -22.6 in its loudest quarter of a second and one of 1.8 m -17, taken for 78 and 85 dB(A) at the ear.
     */
    public static final float SIXTY = -32f;

    /** The quiet of open country, dB(A): what is softer is not heard. */
    public static final float QUIET = 12f;

    /** The volume at which a file of this kind, played at this pitch, is heard as {@code dba} at the ear. */
    public static float gain(NatureKind kind, float dba, float pitch) {
        float heard = AmbientMix.smoothstep(QUIET, QUIET + 8f, dba);
        return heard <= 0f ? 0f : Math.min(1f, heard * (float) Math.pow(10, (SIXTY + SQUEEZE * (dba - 60f) - kind.level - kind.deep - kind.rise * log10(pitch) / 0.30103f) / 20));
    }

    /** What moves in a light wind is this much louder (dB) than the measure above says: full up to 4 m/s, nothing from 10 m/s on. */
    static float light = 0f;

    /** Balance of a family in wind s, as a factor. */
    static float trim(NatureGroup.Family f, float s) {
        float up = f == NatureGroup.Family.WATER ? 0f : light * (1f - AmbientMix.smoothstep(4f, 10f, s));
        return f.level + up == 0f ? 1f : (float) Math.pow(10, (f.level + up) / 20);
    }

    static float log10(float v) {
        return (float) Math.log10(Math.max(v, 1e-6f));
    }

    /** Level lost from {@code from} blocks to d blocks away, for something about {@code size} blocks wide. */
    static float away(float d, float from, float size) {
        float a = Math.max(d, 0.5f * size), b = Math.max(from, 0.5f * size);
        return 20f * log10(a / b);
    }

    // ------------------------------------------------------------------
    // Crowns
    // ------------------------------------------------------------------

    /** Wind among the leaves of a crown over the wind outside it. */
    public static final float CROWN = 0.6f;
    /** The winds among the needles that the two needle textures were made for (m/s). */
    static final float LOW_WIND = 2.5f, HIGH_WIND = 6.5f;
    /** Leaf mass (block-thickness units) of a full crown. */
    public static final float FULL = 200f;

    /** Broad leaves: light touches or a crown thrown about, with a little inertia about 6 m/s. */
    public static NatureKind broad(float s, NatureKind was) {
        return s > (was == NatureKind.BROAD_HARD ? 5.2f : 6.8f) ? NatureKind.BROAD_HARD : NatureKind.BROAD_SOFT;
    }

    /**
     * Broad leaves in wind s (m/s, the gust of the moment at the crown), a mass of leaves d blocks away: 42 dB(A) from a
     * full crown at 8 m in 5 m/s, 15 dB more for each doubling of the wind (the touches grow in number and in force), and
     * nothing under 1 m/s.
     */
    public static float broadLevel(float s, float mass, float d) {
        float on = AmbientMix.smoothstep(0.9f, 2.4f, s);
        return on <= 0f ? 0f : 42f + 50f * log10(s / 5f) + 10f * log10(mass / FULL) - away(d, 8f, 5f) + 12f * log10(Math.max(on, 0.02f));
    }

    /** Leaves that are struck harder ring a little higher; wet ones duller. */
    public static float broadPitch(NatureKind k, float s, float wet) {
        float p = k == NatureKind.BROAD_SOFT ? 0.92f + 0.022f * Math.min(s, 8f) : 0.90f + 0.012f * Math.min(s, 22f);
        return p * (1f - 0.12f * AmbientMix.clamp01(wet));
    }

    /** Needles: which of the two textures, changed over where both have the same note. */
    public static NatureKind needles(float s, NatureKind was) {
        return s * CROWN > (was == NatureKind.NEEDLES_HIGH ? 3.5f : 4.6f) ? NatureKind.NEEDLES_HIGH : NatureKind.NEEDLES_LOW;
    }

    /**
     * The sough of needles: 40 dB(A) from a full crown at 8 m in 5 m/s, 16.5 dB more for each doubling; none before eddies
     * break off from the needles (Reynolds number 50: 0.5 m/s for one of 1.5 mm, 1.5 m/s for one of 0.5 mm).
     */
    public static float needleLevel(float s, float mass, float d) {
        float on = AmbientMix.smoothstep(0.45f, 1.5f, s * CROWN);
        return on <= 0f ? 0f : 40f + 55f * log10(s / 5f) + 10f * log10(mass / FULL) - away(d, 8f, 5f) + 12f * log10(Math.max(on, 0.02f));
    }

    /** The note of a needle goes with its wind (0.2 U / d). */
    public static float needlePitch(NatureKind k, float s) {
        return Math.max(0.5f, Math.min(2f, s * CROWN / (k == NatureKind.NEEDLES_LOW ? LOW_WIND : HIGH_WIND)));
    }

    /** Twigs of a crown that stir by themselves, a second, in a light wind; in a stronger one all of them do at once. */
    public static float flutters(float s) {
        return 1.6f * AmbientMix.smoothstep(1f, 3f, s) * (1f - AmbientMix.smoothstep(5f, 9f, s));
    }

    /** A level with its onset: {@code at5} dB(A) in 5 m/s, {@code slope} dB more for ten times the wind, nothing under {@code from}. */
    static float wind(float s, float at5, float slope, float from, float full) {
        float on = AmbientMix.smoothstep(from, full, s);
        return on <= 0f ? 0f : at5 + slope * log10(s / 5f) + 12f * log10(Math.max(on, 0.02f));
    }

    private static float many(float mass, float full) {
        return 10f * log10(Math.min(mass / full, 6f));
    }

    /** Aspen and birch tremble in a breath of wind (flat stalks): early and loud for it, less gained in a strong one. */
    public static float aspenLevel(float s, float mass, float d) {
        return floor(wind(s, 45f, 38f, 0.5f, 1.8f), many(mass, FULL) - away(d, 8f, 5f));
    }

    /** Fronds: stiff leaflets clack from 1.5 m/s. */
    public static float palmLevel(float s, float mass, float d) {
        return floor(wind(s, 43f, 48f, 1.3f, 3.5f), many(mass, 60f) - away(d, 8f, 4f));
    }

    /** A bare crown: only its twigs, 17 dB more for each doubling (one held fast would give 18). */
    public static float twigLevel(float s, float mass, float d) {
        return floor(wind(s, 33f, 58f, 1.5f, 4f), many(mass, 20f) - away(d, 8f, 4f));
    }

    static float floor(float level, float more) {
        return level <= 0f ? 0f : level + more;
    }

    // ------------------------------------------------------------------
    // Grass, sand, snow
    // ------------------------------------------------------------------

    /** Loudness of a stand of grass within a few blocks in 5 m/s, dB(A): short, tall, dry, reeds, crops. */
    static final float[] GRASS = {20f, 29f, 36f, 39f, 35f};

    /** Grass of a height and dryness (index in {@link #GRASS}), {@code rain} 0..1 lies down wet. */
    public static float grassLevel(int what, float s, float mass, float d, float rain) {
        return floor(wind(s, GRASS[what], 46f, what == 0 ? 2.5f : 1.6f, what == 0 ? 6f : 4f), many(mass, 40f) - away(d, 4f, 4f) - 5f * AmbientMix.clamp01(1.5f * rain));
    }

    /** Wind (m/s) at which dry sand and dry snow begin to run. */
    public static final float SAND_FROM = 6.5f, SNOW_FROM = 6f;

    /** Grains on the move over the most of a gale, 0..: the flux goes as the excess of the wind's push over its threshold (Kok and others, arXiv 1201.4353, eq. 2.34). */
    public static float saltation(float s, float from, float wet) {
        float t = from * (1f + 1.2f * AmbientMix.clamp01(1.5f * wet));
        return s <= t ? 0f : (s * s - t * t) / 100f;
    }

    public static float sandLevel(float flux, float mass, float d, boolean snow) {
        return flux <= 0f ? 0f : (snow ? 38f : 49f) + 10f * log10(flux) + many(mass, 48f) - away(d, 4f, 6f);
    }

    /** Faster grains hit harder, and higher. */
    public static float sandPitch(float s) {
        return Math.max(0.8f, Math.min(1.25f, 0.8f + 0.02f * s));
    }

    // ------------------------------------------------------------------
    // The wind itself
    // ------------------------------------------------------------------

    /**
     * The roar in one's own ears: the pressure of the eddies goes with the square of the wind and their note with it, so 58 dB
     * for ten times the wind; 52 dB(A) in 7 m/s (a choice of the mod: it must leave room for the leaves).
     */
    public static float earLevel(float u) {
        float on = AmbientMix.smoothstep(1.8f, 4.5f, u);
        return on <= 0f ? 0f : 52f + 58f * log10(u / 7f) + 12f * log10(Math.max(on, 0.02f));
    }

    public static float earPitch(float u) {
        return Math.max(0.55f, Math.min(1.9f, u / 9f));
    }

    /** Wind over open ground, from where it comes. */
    public static float airLevel(float s) {
        return wind(s, 31f, 55f, 2f, 4.5f);
    }

    public static float airPitch(float s) {
        return Math.max(0.5f, Math.min(1.8f, (float) Math.pow(s / 8f, 0.8)));
    }

    /** An edge or a gap that whistles, d blocks away; {@code open} 0..1 how much of the wind gets there. */
    public static float whistleLevel(float s, float d) {
        return floor(wind(s, 22f, 56f, 8f, 14f), -away(d, 3f, 1f));
    }

    public static float whistlePitch(float s) {
        return Math.max(0.6f, Math.min(1.8f, s / 14f));
    }

    /** Ropes, chains, rails and bars ({@code n} blocks of them). */
    public static float humLevel(float s, float n, float d) {
        return floor(wind(s, 24f, 58f, 4f, 8f), many(n, 8f) - away(d, 3f, 1f));
    }

    public static float humPitch(float s) {
        return Math.max(0.5f, Math.min(2f, s / 9f));
    }

    // ------------------------------------------------------------------
    // Running water
    // ------------------------------------------------------------------

    /** How far the water of a column breaks up, 0..1: over a bed one block down by its speed, deeper by its Froude number. */
    public static float broken(float v, float h) {
        if (h < 1.6f) return AmbientMix.smoothstep(0.12f, 0.6f, v);
        return AmbientMix.smoothstep(0.25f, 0.6f, v / (float) Math.sqrt(9.81f * h));
    }

    /**
     * Sound power of one column of a river of speed v (m/s) and depth h (blocks): 64 of them with 1 m/s, one deep, are heard
     * with 50 dB(A) from 3 blocks. It goes with the energy the water loses to its bed and to breaking, steeply with the speed.
     */
    public static float runPower(float v, float h) {
        float b = broken(v, h);
        return b <= 0f ? 0f : (float) (1e5 / 64 * b * h * Math.pow(v, 4.5));
    }

    /** Which water: by speed and depth, the last kind kept within a tenth. */
    public static NatureKind run(float v, float h, NatureKind was) {
        float quick = h < 1.6f ? 1.15f : 1.6f;
        boolean deep = h >= 1.6f || v > 2.6f;
        if (v < quick * (was == NatureKind.RIFFLE || was == NatureKind.RAPID ? 0.9f : 1.05f)) return h < 1.6f ? NatureKind.BROOK : NatureKind.RIFFLE;
        return deep ? NatureKind.RAPID : NatureKind.RIFFLE;
    }

    /** Faster water throws smaller bubbles for its kind, and beats quicker; a deeper one larger. */
    public static float runPitch(NatureKind k, float v, float h) {
        float at = k == NatureKind.BROOK ? 0.7f : k == NatureKind.RIFFLE ? 1.4f : 3f;
        return Math.max(0.75f, Math.min(1.3f, (float) (Math.pow(v / at, 0.18) * Math.pow(Math.max(h, 1) / (k == NatureKind.RAPID ? 2.5 : 1), -0.08))));
    }

    /** Sound power of a column of falling water: q = speed times depth over the lip (m2/s), drop in blocks. A sheet of 1 m2/s a block wide that falls 5: 68 dB(A) from 3 blocks. Of a step of one block most is the slope that blocks cannot show. */
    public static float fallPower(float q, float drop) {
        return (float) (1.6e6 * q * Math.max(0, drop - 0.7));
    }

    /** The deep part of a fall is heard from about 5 blocks of height and grows with it; its note sinks with the height. */
    public static float fallDeep(float power, float drop) {
        return power <= 0f ? 0f : 10f * log10(power) - 9f + 9f * AmbientMix.smoothstep(4f, 25f, drop);
    }

    public static float fallDeepPitch(float drop) {
        return Math.max(0.6f, Math.min(1.5f, (float) Math.pow(12 / Math.max(drop, 1), 0.33)));
    }

    /** White water behind a boulder w blocks wide in a current v. */
    public static float boulderPower(float v, float w) {
        return (float) (8e4 * w * AmbientMix.smoothstep(0.7f, 1.6f, v) * Math.pow(v, 3.5));
    }

    /** The ripples at the bank of a river are this much louder (dB) than the same ones at a lake: a choice of the mod, no source says so. Beside trees they would be lost in quite an ordinary wind. */
    public static final float BANK = 5f;

    /** What the sounds of the water's edge are multiplied by, of which this share comes from water that flows: 1 at lakes and at the sea. */
    public static float bank(double flowing, double all) {
        return flowing <= 0 || all <= 0 ? 1f : 1f + (float) Math.min(1, flowing / all) * ((float) Math.pow(10, BANK / 20) - 1f);
    }

    /** Level at the ear, d blocks away, of water with a sound power as from 3 blocks, spread over {@code size} blocks. */
    public static float waterLevel(float power, float d, float size) {
        return power <= 1f ? 0f : 10f * log10(power) - away(d, 3f, size);
    }

    // ------------------------------------------------------------------
    // The small eddies in the wind
    // ------------------------------------------------------------------

    /**
     * Gusts smaller than those the weather gives: eddies of 8 m that come past with the wind, for one place. Their strength
     * goes with the third root of their size over that of the gusts (100 m), as in fully developed turbulence.
     */
    public static final class Eddies {
        private static final double[] SIZE = {8};
        private final Random random;
        private final double[] at = new double[SIZE.length], a = new double[SIZE.length], b = new double[SIZE.length];

        public Eddies(long seed) {
            random = new Random(seed);
            for (int i = 0; i < SIZE.length; i++) {
                a[i] = random.nextGaussian();
                b[i] = random.nextGaussian();
            }
        }

        /** {@code dt} seconds in wind s of turbulence i: the wind with the small eddies in it. */
        public float step(float s, float i, double dt) {
            double sum = 0;
            for (int k = 0; k < SIZE.length; k++) {
                at[k] += Math.max(s, 0.5) * dt / (0.5 * SIZE[k]);
                while (at[k] >= 1) {
                    at[k] -= 1;
                    a[k] = b[k];
                    b[k] = Math.max(-2.2, Math.min(2.2, random.nextGaussian()));
                }
                double t = at[k] * at[k] * (3 - 2 * at[k]);
                sum += (a[k] + (b[k] - a[k]) * t) * Math.cbrt(SIZE[k] / 100);
            }
            return (float) Math.max(0, s * (1 + 0.8 * i * sum));
        }
    }
}
