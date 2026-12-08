package com.github.xandergos.terraindiffusionmc.client.storm;

/**
 * How thunder sounds at a distance (pure, no game classes). All distances are real metres (blocks times the world's
 * metres per block), so a world at 3.75 m per block hears a flash 1000 blocks away 10.9 s later.
 *
 * <ul>
 *   <li>Travel time: {@link #SPEED} 343 m/s (dry air at 20 degC).</li>
 *   <li>Level: spherical spreading (amplitude 300 m / d, compressed by the power {@link #COMPRESS}: Minecraft's gain
 *       stops at 1, real thunder spans 120 dB down to a murmur), air absorption per band (1.5 dB/km for the clap's
 *       high frequencies down to 0.15 dB/km for the far rumble), and the refraction cut-off: sound bends upward in the
 *       usual lapse of temperature, so thunder is rarely heard past 15 to 25 km ({@link #cutoff}). Heavy local rain
 *       masks distant rumble.</li>
 *   <li>Colour: four bands (clap, peal, rumble, far rumble) crossfaded with equal power by the logarithm of the
 *       distance; intra-cloud flashes have no clap. The pitch drops from 1 near to 0.85 at 20 km (which also lengthens
 *       the sound), and a long channel heard side-on rumbles longer ({@link #variant}).</li>
 * </ul>
 */
public final class ThunderAcoustics {
    private ThunderAcoustics() {}

    public static final double SPEED = 343.0;
    public static final double CUTOFF_FROM_M = 15_000.0, CUTOFF_TO_M = 25_000.0;
    public static final float COMPRESS = 0.55f;
    /** Band centres (m) and air absorption (dB/km): clap, peal, rumble, far rumble. */
    static final double[] CENTRE_M = {500.0, 3_000.0, 9_000.0, 18_000.0};
    static final double[] ALPHA_DB_PER_KM = {1.5, 0.8, 0.3, 0.15};
    public static final int BANDS = 4;

    /** Seconds the sound takes to come dM metres. */
    public static double delaySeconds(double dM) {
        return Math.max(0.0, dM) / SPEED;
    }

    /** Spreading loss as a gain, compressed: 1 within 300 m. */
    public static float spreading(double dM) {
        return (float) Math.pow(300.0 / Math.max(dM, 300.0), COMPRESS);
    }

    public static float absorption(double dM, double dbPerKm) {
        return (float) Math.pow(10.0, -dbPerKm * Math.max(dM, 0.0) / 1000.0 / 20.0);
    }

    /** 1 within 15 km, 0 beyond 25 km. */
    public static float cutoff(double dM) {
        double t = Math.max(0.0, Math.min(1.0, (dM - CUTOFF_FROM_M) / (CUTOFF_TO_M - CUTOFF_FROM_M)));
        return (float) (1.0 - t * t * (3.0 - 2.0 * t));
    }

    /** Masking by heavy rain at the listener (0..1) of thunder beyond 10 km. */
    public static float masking(double dM, float localRain) {
        float far = (float) Math.max(0.0, Math.min(1.0, (dM - 8_000.0) / 4_000.0));
        return 1f - 0.4f * far * Math.max(0f, Math.min(1f, localRain));
    }

    /** Equal-power weights of the four bands at dM (their squares sum to 1); intra-cloud: no clap. */
    public static float[] weights(double dM, boolean intraCloud) {
        float[] w = new float[BANDS];
        double d = Math.max(dM, intraCloud ? CENTRE_M[1] : 1.0);
        if (d <= CENTRE_M[0]) {
            w[0] = 1f;
            return w;
        }
        for (int k = 0; k < BANDS - 1; k++) {
            if (d < CENTRE_M[k + 1]) {
                double t = Math.log(d / CENTRE_M[k]) / Math.log(CENTRE_M[k + 1] / CENTRE_M[k]);
                w[k] = (float) Math.cos(t * Math.PI / 2.0);
                w[k + 1] = (float) Math.sin(t * Math.PI / 2.0);
                return w;
            }
        }
        w[BANDS - 1] = 1f;
        return w;
    }

    /** Gain of band k (before its weight) at dM: spreading, absorption, cut-off, peak and masking. */
    public static float bandLevel(int k, double dM, float peak, float localRain) {
        return spreading(dM) * absorption(dM, ALPHA_DB_PER_KM[k]) * cutoff(dM) * masking(dM, localRain)
                * (float) Math.sqrt(Math.max(0f, peak));
    }

    /** Overall loudness (the equal-power sum of the bands' gains), 0..~1. */
    public static float level(double dM, float peak, float localRain, boolean intraCloud) {
        float[] w = weights(dM, intraCloud);
        double sum = 0.0;
        for (int k = 0; k < BANDS; k++) {
            float g = w[k] * bandLevel(k, dM, peak, localRain);
            sum += g * g;
        }
        return (float) Math.sqrt(sum);
    }

    /** Playback pitch: 1 within 1 km, 0.85 at 20 km and beyond. */
    public static float pitch(double dM) {
        double t = Math.max(0.0, Math.min(1.0, Math.log(Math.max(dM, 1.0) / 1000.0) / Math.log(20.0)));
        return (float) (1.0 - 0.15 * t);
    }

    /** How long the rumble should last (s): the channel's sound passing (its far end later), at least 2 s. */
    public static double seconds(double nearM, double farM) {
        return Math.max(2.0, (Math.max(farM, nearM) - nearM) / SPEED + 1.5);
    }

    /** Which length variant fits (index into the lengths, which are sorted): the shortest that lasts long enough. */
    public static int variant(double nearM, double farM, float[] lengths) {
        double need = seconds(nearM, farM) * pitch(nearM);   // (played slower, a sound lasts length / pitch)
        for (int i = 0; i < lengths.length; i++) if (lengths[i] >= need) return i;
        return lengths.length - 1;
    }
}
