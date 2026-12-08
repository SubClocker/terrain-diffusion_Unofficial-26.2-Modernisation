package com.github.xandergos.terraindiffusionmc.client.ambient;

/**
 * How loud, and at what pitch, each positional ambient sound plays for the weather and the
 * ground around it. Pure arithmetic with no game classes, so it can be checked without a game
 * (like {@code WindMix}).
 *
 * <p>Wind speeds are in m/s at the emitter ({@code s}: the gust field there, {@code m}: its
 * mean), wave heights in metres and periods in seconds; distances are in blocks. Every volume is
 * clamped to 0..1 (a sound instance louder than 1 would hear further than its range).
 *
 * <ul>
 *   <li>Leaves begin to rustle at 1 to 3 m/s and grow with the wind; light and strong loops
 *       and broadleaf or needle loops are chosen with hysteresis.</li>
 *   <li>Grass swishes from 2.5 m/s.</li>
 *   <li>Sand drifts from about 6 m/s (the saltation threshold), its flux growing with the cube
 *       of the speed, and not at all when the ground is wet.</li>
 *   <li>Rivers: loudness by width (a stand-in for discharge), current and rapids, louder after
 *       rain; lakes lap softly by their wave height.</li>
 *   <li>Surf: the power of breaking waves grows as H^2 T; breaks come one wave period apart,
 *       bigger in sets. Distant surf is heard further when the surf is big.</li>
 *   <li>Area wind: the diffuse wind is split at equal power into a part all around and a part
 *       from the wind's direction, so the total loudness stays the same.</li>
 * </ul>
 */
public final class AmbientMix {
    private AmbientMix() {
    }

    // ------------------------------------------------------------------
    // Categories
    // ------------------------------------------------------------------

    /** Kinds of emitter, their caps (concurrent instances) and hearing ranges (blocks, as in sounds.json). */
    public enum Cat {
        LEAVES(3, 24f, true), GRASS(2, 16f, true), SAND(1, 20f, true), RIVER(2, 36f, false), LAKE(1, 16f, false),
        SURF(2, 40f, false), SURF_FAR(1, 0f, false), WIND(1, 0f, true), WHISTLE(1, 16f, true);

        /** Most instances of this kind at once. */
        public final int cap;
        /** Hearing range (blocks); 0 for sounds placed by direction whose distance law is computed here. */
        public final float range;
        /** Wind sounds (Weather slider); the others are water (Ambient/Environment slider). */
        public final boolean wind;

        Cat(int cap, float range, boolean wind) {
            this.cap = cap;
            this.range = range;
            this.wind = wind;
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

    /** How far the wind now stands above its mean, 0..1 (a gust of +50% is 1). */
    public static float excess(float s, float m) {
        return clamp01((s - m) / Math.max(m, 2f) / 0.5f);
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
    // Trees
    // ------------------------------------------------------------------

    /** Leaf mass (block-thickness units) at which a crown sounds at full amount. */
    public static final float LEAF_FULL = 200f;

    /** Volume of rustling leaves: a cluster of the given leaf mass in wind s (gust) over mean m. */
    public static float leaves(float s, float m, float mass) {
        float amount = clamp01((float) Math.sqrt(mass / LEAF_FULL));
        float onset = smoothstep(1f, 3f, s);
        float strength = 0.30f + 0.70f * (float) Math.pow(clamp01((s - 3f) / 15f), 0.8);
        return clamp01(0.45f * amount * onset * strength * (1f + 0.5f * excess(s, m)));
    }

    public static float leavesPitch(float s, float wet, float detune) {
        return clampPitch(detune * (0.92f + 0.012f * Math.min(s, 20f)) * (1f - 0.04f * clamp01(wet)));
    }

    /** Needle loop rather than broadleaf, by the share of needles, with hysteresis (0.5 / 0.7). */
    public static boolean needles(float needleFrac, boolean was) {
        return was ? needleFrac > 0.5f : needleFrac > 0.7f;
    }

    /** Strong loop rather than light, by the mean wind, with hysteresis (7 / 9 m/s). */
    public static boolean strongLeaves(float m, boolean was) {
        return was ? m > 7f : m > 9f;
    }

    // ------------------------------------------------------------------
    // Grass and sand
    // ------------------------------------------------------------------

    public static float grass(float s, float m, float weight, float rainNow) {
        float amount = clamp01((float) Math.sqrt(weight / 40f));
        float onset = smoothstep(2.5f, 5f, s);
        float strength = 0.3f + 0.7f * clamp01((s - 5f) / 12f);
        return clamp01(0.34f * amount * onset * strength * (1f + 0.4f * excess(s, m)) * (1f - 0.5f * clamp01(1.5f * rainNow)));
    }

    public static float grassPitch(float s, float detune) {
        return clampPitch(detune * (0.95f + 0.01f * Math.min(s, 25f)));
    }

    /** Sand flux relative to its scale: 0 below 6 m/s, growing as (s/6)^3. */
    public static float sandFlux(float s) {
        return clamp01(((float) Math.pow(s / 6f, 3) - 1f) / 20f);
    }

    /**
     * Drifting sand or dust: weight = sand + 0.7 dust (exposed top blocks), wet = the wetter of
     * the ground film and the soil (wind hazards' rule).
     */
    public static float sand(float s, float m, float weight, float wet) {
        float amount = clamp01((float) Math.sqrt(weight / 48f));
        float dry = 1f - clamp01(1.5f * wet);
        return clamp01(0.40f * amount * dry * smoothstep(6f, 9f, s) * (float) Math.sqrt(sandFlux(s)) * (1f + 0.6f * excess(s, m)));
    }

    public static float sandPitch(float s, boolean snow, float detune) {
        return clampPitch(detune * (0.9f + 0.01f * Math.min(s, 30f)) * (snow ? 1.12f : 1f));
    }

    // ------------------------------------------------------------------
    // Rivers and lakes
    // ------------------------------------------------------------------

    /** River events: a babbling stream, a rushing river, rapids. */
    public static final int BABBLE = 0, RUSH = 1, RAPIDS = 2;

    /** Mean river width (blocks) from its water and bank columns: two banks per length of channel. */
    public static float riverWidth(float water, float bank) {
        return Math.max(1f, Math.min(200f, 2f * water / Math.max(bank, 2f)));
    }

    /**
     * Volume of a river reach: width W (blocks), current strength S (0.3..1), share of rapids R
     * (0..1), groundWet (0..1: the river runs fuller after rain).
     */
    public static float river(float w, float strength, float rapids, float groundWet) {
        float size = clamp01(0.25f + 0.35f * log2(1f + w / 4f));
        float speed = 0.4f + 0.6f * clamp01(strength);
        float flood = 1f + 0.5f * clamp01(groundWet);
        return clamp01(0.55f * size * speed * (1f + clamp01(4f * rapids)) * flood);
    }

    /**
     * Current strength of a reach from blocks alone (a server without flow data): the surface drop
     * per 8 blocks of river, as the river carver maps slope to strength (0.35 + 120 slope, so
     * 0.35 + 15 dy over 8 blocks), capped at 0.75 unless there are rapids.
     */
    public static float riverStrengthFromBlocks(float dyPer8, float rapidsFrac) {
        float s = Math.max(0.3f, Math.min(1f, 0.35f + 15f * Math.max(0f, dyPer8)));
        return rapidsFrac > 0f ? s : Math.min(s, 0.75f);
    }

    /** Which river loop, with hysteresis on the previous choice. */
    public static int riverEvent(float w, float rapids, float strength, int was) {
        if (rapids > 0.25f && strength > 0.7f) return RAPIDS;
        boolean rush = was >= RUSH ? (w >= 7f || rapids > 0.08f) : (w >= 10f || rapids > 0.15f);
        return rush ? RUSH : BABBLE;
    }

    public static float riverPitch(int event, float strength, float detune) {
        return clampPitch(event == BABBLE ? detune * (0.96f + 0.12f * (strength - 0.5f)) : detune * (0.94f + 0.08f * strength));
    }

    /** Lake lapping: edge columns of shore in the cluster and the lake's wave height Hs (m). */
    public static float lake(float edges, float hs) {
        float amount = clamp01((float) Math.sqrt(edges / 24f));
        return clamp01(0.30f * amount * (0.15f + 0.85f * (float) Math.pow(clamp01(hs / 0.35f), 0.7)));
    }

    public static float lakePitch(float hs, float detune) {
        return clampPitch(detune * (1.05f - 0.12f * clamp01(hs / 0.5f)));
    }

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
    // Area wind
    // ------------------------------------------------------------------

    /** Share of the wind heard from its direction (0..0.9) out of doors: more in the open and on ridges. */
    public static float directionality(float open, float ridge) {
        return Math.min(0.9f, 0.25f + 0.35f * clamp01(open) + 0.2f * clamp01(ridge));
    }

    /** Equal-power split: the diffuse wind's scale for a directionality D (cos), the directional's is sin. */
    public static float diffuseScale(float d) {
        return (float) Math.cos(clamp01(d) * Math.PI / 2);
    }

    public static float directionalScale(float d) {
        return (float) Math.sin(clamp01(d) * Math.PI / 2);
    }

    /** Ridge factor 0..1: how far the eye stands above the mean ground around (blocks). */
    public static float ridge(float eyeY, float meanTop) {
        return clamp01((eyeY - meanTop) / 20f);
    }

    /** Loudness of a gale whistling round a wall nearby: nearWall 0..1. */
    public static float whistle(float s, float nearWall) {
        return clamp01(0.35f * smoothstep(15f, 25f, s) * clamp01(nearWall));
    }

    public static float whistlePitch(float s, float detune) {
        return clampPitch(detune * (0.9f + 0.012f * Math.max(0f, s - 15f)));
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
     * the indoor factor (WindSoundHandler: connected * (0.15 + 0.85 open^0.6)); the lesser of the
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

    /** Multiplier of a category under an overlap mode (AmbientSounds plays its own forests, rivers and sea). */
    public static float overlap(int mode, Cat c) {
        if (mode == FULL) return 1f;
        boolean min = mode == MINIMAL;
        return switch (c) {
            case LEAVES -> min ? 0.4f : 0.7f;
            case GRASS -> min ? 0.5f : 0.8f;
            case SAND, WHISTLE -> 1f;
            case RIVER, LAKE -> min ? 0.2f : 0.5f;
            case SURF -> min ? 0.3f : 0.6f;
            case SURF_FAR -> min ? 0f : 0.4f;
            case WIND -> min ? 0f : 0.5f;
        };
    }

    static float log2(float v) {
        return (float) (Math.log(v) / Math.log(2));
    }
}
