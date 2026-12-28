package com.github.xandergos.terraindiffusionmc.client.ambient;

/**
 * How loud, and at what pitch, the surf plays for the waves ({@link NatureMix} has wind and running water), how far the
 * ear is shut off from outside, and what gives way to the AmbientSounds mod. Pure arithmetic with no game classes, so it
 * can be checked without a game.
 *
 * <p>Wave heights are in metres and periods in seconds; distances are in blocks. Every volume is clamped to 0..1 (a sound
 * instance louder than 1 would hear further than its range). The power of breaking waves grows as H^2 T; breaks come one
 * wave period apart, bigger in sets. Distant surf is heard further when the surf is big.
 */
public final class AmbientMix {
    private AmbientMix() {
    }

    // ------------------------------------------------------------------
    // Categories
    // ------------------------------------------------------------------

    /** Kinds of emitter, their caps (concurrent instances) and hearing ranges (blocks, as in sounds.json). */
    public enum Cat {
        SURF(2, 40f), SURF_FAR(1, 0f);

        /** Most instances of this kind at once. */
        public final int cap;
        /** Hearing range (blocks); 0 for sounds placed by direction whose distance law is computed here. */
        public final float range;

        Cat(int cap, float range) {
            this.cap = cap;
            this.range = range;
        }
    }

    /** Below this audible level a candidate is not started. */
    public static final float MIN_AUDIBLE = 0.003f;

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    public static float clamp01(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }

    public static float smoothstep(float a, float b, float v) {
        float t = clamp01((v - a) / (b - a));
        return t * t * (3f - 2f * t);
    }

    public static float clampPitch(float p) {
        return Math.max(0.5f, Math.min(2f, p));
    }

    /** Vanilla's linear distance law for a positional sound of the given range (blocks). */
    public static float distGain(float d, float range) {
        return range <= 0f ? 1f : clamp01(1f - d / range);
    }

    /** A per-emitter detune in 0.97..1.03 from its key, so copies of one loop do not phase. */
    public static float detune(long key) {
        long h = key * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        return 0.97f + 0.06f * ((h >>> 40) & 0xffff) / 65535f;
    }

    // ------------------------------------------------------------------
    // Waves
    // ------------------------------------------------------------------

    /**
     * Significant height (m) of a wind sea of wind u (m/s) over a fetch (m): fetch-limited
     * (JONSWAP, Hs = 0.0016 u sqrt(F/g)) up to the fully developed sea (0.21 u^2/g).
     */
    public static float fetchHs(float u, float fetchM) {
        double limited = 0.0016 * u * Math.sqrt(fetchM / 9.81);
        double developed = 0.21 * u * u / 9.81;
        return (float) Math.min(limited, developed);
    }

    /** Peak period (s) of the same sea: fetch-limited (g Tp/u = 0.651 (gF/u^2)^(1/3)) up to the developed 8.13 u/g. */
    public static float fetchTp(float u, float fetchM) {
        double g = 9.81, uu = Math.max(u, 0.5);
        double limited = 0.651 * uu / g * Math.cbrt(g * fetchM / (uu * uu));
        return (float) Math.max(2.0, Math.min(limited, 8.13 * uu / g));
    }

    // ------------------------------------------------------------------
    // Surf
    // ------------------------------------------------------------------

    /** Level of the surf (0.12..1) from the wave height H (m) and period T (s): breaking power ~ H^2 T. */
    public static float surfLevel(float h, float t) {
        float e = h * h * Math.max(t, 2f);
        float dB = 10f * (float) Math.log10(Math.max(e, 0.01f) / 0.01f);
        return 0.12f + 0.88f * smoothstep(0f, 1f, dB / 37f);
    }

    /** Amount of shore in a cluster of sea-edge columns. */
    public static float shoreAmount(float edges) {
        return clamp01((float) Math.sqrt(edges / 24f));
    }

    /** The foam and backwash loop: env is the wash envelope since the last break (0..1). */
    public static float surfWash(float edges, float level, float env) {
        return clamp01(0.40f * shoreAmount(edges) * level * (0.55f + 0.45f * clamp01(env)));
    }

    /** Wash envelope t seconds after a break of a wave of period T: swells in 0.4 s, then ebbs. */
    public static float washEnv(float t, float period) {
        if (t < 0f) return 0f;
        if (t < 0.4f) return t / 0.4f;
        return (float) Math.exp(-(t - 0.4f) / (0.6f * Math.max(period, 2f)));
    }

    /** Breaker events by effective wave height. */
    public static final int SLAP = 0, BREAK = 1, CRASH = 2;

    /** The breaker one-shot for a wave of height h (m); -1: too calm to break audibly. */
    public static int breakEvent(float h) {
        if (h < 0.05f) return -1;
        return h < 0.4f ? SLAP : h <= 1.5f ? BREAK : CRASH;
    }

    public static float breakVolume(float edges, float levelEff) {
        return clamp01(0.6f * shoreAmount(edges) * levelEff);
    }

    public static float breakPitch(float h, float detune) {
        return clampPitch(detune * (1.1f - 0.15f * clamp01(h / 3f)));
    }

    /** Ticks to the next break: one wave period, with a little scatter (u uniform 0..1). */
    public static int nextBreakTicks(float period, float u) {
        return Math.max(20, Math.round(20f * Math.max(period, 2f) * (0.85f + 0.3f * u)));
    }

    /** How far distant surf is heard (blocks): bigger surf further. */
    public static float farRange(float h) {
        return 96f + 64f * clamp01(h / 2f);
    }

    /** Distant surf: d blocks to the nearest shore, extent 0..1 how much of the horizon is shore. */
    public static float distantSurf(float level, float d, float h, float extent) {
        float range = farRange(h);
        return clamp01(0.5f * level * Math.min(1f, 20f / Math.max(d, 20f)) * clamp01(1f - (d - 20f) / (range - 20f))
                * (0.6f + 0.4f * clamp01(extent)));
    }

    // ------------------------------------------------------------------
    // Occlusion and shelter
    // ------------------------------------------------------------------

    /** Occlusion 0..1 from the weighted count of blocks between the ear and the sound. */
    public static float occlusion(float count) {
        return 1f - (float) Math.exp(-0.55f * Math.min(count, 6f));
    }

    /**
     * Gain through occlusion occ (0..1) and, for a sound out under the sky heard from shelter,
     * the indoor factor (connected * (0.15 + 0.85 open^0.6)); the lesser of the
     * two, not their product, so a sound behind a house wall is not muffled twice.
     */
    public static float occlusionGain(float occ, float indoor, boolean outside) {
        float g = 1f - 0.82f * clamp01(occ);
        if (outside) g = Math.min(g, 0.2f + 0.8f * clamp01(indoor));
        return g;
    }

    /** A low-pass stand-in: occluded sounds a little lower. */
    public static float occlusionPitch(float occ) {
        return 1f - 0.06f * clamp01(occ);
    }

    /** The indoor factor from the shelter of the ear. */
    public static float indoor(float open, float connected) {
        return clamp01(connected) * (0.15f + 0.85f * (float) Math.pow(clamp01(open), 0.6));
    }

    // ------------------------------------------------------------------
    // AmbientSounds overlap
    // ------------------------------------------------------------------

    /** Overlap modes: FULL, REDUCED, MINIMAL (AUTO resolves to one of them). */
    public static final int FULL = 0, REDUCED = 1, MINIMAL = 2;

    /** Multiplier of the surf under an overlap mode (AmbientSounds plays its own forests, rivers and sea). */
    public static float overlap(int mode, Cat c) {
        if (mode == FULL) return 1f;
        boolean min = mode == MINIMAL;
        return c == Cat.SURF ? min ? 0.3f : 0.6f : min ? 0f : 0.4f;
    }

    /** The same for wind and running water. */
    public static float overlap(int mode, NatureGroup.Family f) {
        if (mode == FULL) return 1f;
        boolean min = mode == MINIMAL;
        return switch (f) {
            case LEAVES -> min ? 0.4f : 0.7f;
            case GRASS -> min ? 0.5f : 0.8f;
            case WATER -> min ? 0.2f : 0.5f;
            case AIR -> min ? 0f : 0.5f;
            case SAND, WHISTLE, WIND -> 1f;
        };
    }
}
