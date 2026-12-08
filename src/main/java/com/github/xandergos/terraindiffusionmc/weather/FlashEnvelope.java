package com.github.xandergos.terraindiffusionmc.weather;

/**
 * How bright a lightning flash is over time (pure, no game classes: shared by the client and the probes). The strokes
 * come from the flash's id, so every player sees the same flicker without it being sent.
 *
 * <ul>
 *   <li>cloud-to-ground: 1 to 5 return strokes 40 to 80 ms apart, the first the brightest (1), the rest 0.4 to 0.9;
 *       half of them end in a continuing current (a dimmer glow of about 100 ms);</li>
 *   <li>intra-cloud: one long, soft pulse of 0.2 to 0.5 s with 2 to 6 flickers on it;</li>
 *   <li>cloud-to-cloud ("spider"): 0.3 to 1 s, its light running along its length ({@link #head}).</li>
 * </ul>
 * Each stroke rises in 2 ms and fades with a 60 ms time constant (longer than the real 0.1 ms to 1 ms, since a frame lasts
 * 7 to 30 ms: shorter, many strokes would fall between frames). {@link #gentle} is the photosensitivity form: one slow
 * pulse (120 ms rise, 400 ms fade) at half strength at most.
 */
public final class FlashEnvelope {
    private static final float RISE = 0.002f, TAU = 0.06f;
    public static final float GENTLE_RISE = 0.12f, GENTLE_DECAY = 0.4f, GENTLE_PEAK = 0.5f;

    public final int type;
    public final float peak;
    private final int n;
    private final float[] at, amp, tau;
    private final float pulse;           // intra-cloud / cloud-to-cloud: the length of the soft pulse (s), else 0
    private final float tail;            // continuing current: its length (s) after the last stroke, else 0
    private final boolean gentle;
    private final float duration;

    private FlashEnvelope(int type, float peak, float[] at, float[] amp, float[] tau, float pulse, float tail, boolean gentle) {
        this.type = type;
        this.peak = peak;
        this.n = at.length;
        this.at = at;
        this.amp = amp;
        this.tau = tau;
        this.pulse = pulse;
        this.tail = tail;
        this.gentle = gentle;
        float end = 0f;
        for (int i = 0; i < n; i++) end = Math.max(end, at[i] + RISE + 5f * tau[i]);
        end = Math.max(end, pulse);
        if (n > 0 && tail > 0f) end = Math.max(end, at[n - 1] + tail + 5f * TAU);
        if (gentle) end = GENTLE_RISE + 5f * GENTLE_DECAY;
        this.duration = end;
    }

    /** The envelope of a flash of this type, id and peak brightness. */
    public static FlashEnvelope of(int type, int id, float peak) {
        long s = LightningField.mix(0x5EED_F1A5L, id);
        switch (type) {
            case LightningEvent.CLOUD_TO_GROUND -> {
                s = LightningField.next(s);
                int strokes = 1 + (int) (LightningField.unit(s) * 5f);
                float[] at = new float[strokes], amp = new float[strokes], tau = new float[strokes];
                float t = 0f;
                for (int i = 0; i < strokes; i++) {
                    at[i] = t;
                    s = LightningField.next(s);
                    amp[i] = i == 0 ? 1f : 0.4f + 0.5f * LightningField.unit(s);
                    tau[i] = TAU;
                    s = LightningField.next(s);
                    t += 0.04f + 0.04f * LightningField.unit(s);
                }
                s = LightningField.next(s);
                float tail = LightningField.unit(s) < 0.5f ? 0.1f : 0f;
                return new FlashEnvelope(type, peak, at, amp, tau, 0f, tail, false);
            }
            case LightningEvent.CLOUD_TO_CLOUD -> {
                s = LightningField.next(s);
                float len = 0.3f + 0.7f * LightningField.unit(s);
                return flickers(type, peak, s, len, 3, 7);
            }
            default -> {
                s = LightningField.next(s);
                float len = 0.2f + 0.3f * LightningField.unit(s);
                return flickers(type, peak, s, len, 2, 6);
            }
        }
    }

    private static FlashEnvelope flickers(int type, float peak, long s, float len, int lo, int hi) {
        s = LightningField.next(s);
        int k = lo + (int) (LightningField.unit(s) * (hi - lo + 1));
        k = Math.min(k, hi);
        float[] at = new float[k], amp = new float[k], tau = new float[k];
        for (int i = 0; i < k; i++) {
            s = LightningField.next(s);
            at[i] = len * (i + 0.8f * LightningField.unit(s)) / k;
            s = LightningField.next(s);
            amp[i] = 0.5f + 0.5f * LightningField.unit(s);
            tau[i] = 0.04f;
        }
        java.util.Arrays.sort(at);
        return new FlashEnvelope(type, peak, at, amp, tau, len, 0f, false);
    }

    /** The photosensitivity form of this flash: one slow pulse, at most half as bright. */
    public FlashEnvelope gentle() {
        if (gentle) return this;
        return new FlashEnvelope(type, Math.min(peak, 1f), new float[0], new float[0], new float[0], 0f, 0f, true);
    }

    public boolean isGentle() {
        return gentle;
    }

    /** Seconds until it is dark again. */
    public float duration() {
        return duration;
    }

    /** Number of strokes (or flickers); 1 in the gentle form. */
    public int strokes() {
        return gentle ? 1 : n;
    }

    /** Brightness {@code s} seconds after it began: 0 before and after, up to about {@link #peak}. */
    public float intensity(double s) {
        if (s < 0.0 || s > duration) return 0f;
        if (gentle) {
            double v = s < GENTLE_RISE ? s / GENTLE_RISE : Math.exp(-(s - GENTLE_RISE) / GENTLE_DECAY);
            return (float) (GENTLE_PEAK * peak * v);
        }
        double v = 0.0;
        for (int i = 0; i < n; i++) {
            double d = s - at[i];
            if (d < 0.0) continue;
            double e = d < RISE ? d / RISE : Math.exp(-(d - RISE) / tau[i]);
            v = Math.max(v, amp[i] * e);
        }
        if (pulse > 0f) {
            // the soft glow the flickers ride on
            double x = s / pulse;
            if (x < 1.0) v = Math.max(v, 0.45 * Math.pow(Math.sin(Math.PI * x), 0.7));
        }
        if (tail > 0f && n > 0) {
            double d = s - at[n - 1];
            if (d >= 0.0) v = Math.max(v, 0.35 * amp[n - 1] * (d < tail ? 1.0 : Math.exp(-(d - tail) / TAU)));
        }
        return (float) (peak * v);
    }

    /** A cloud-to-cloud discharge: how far its light has run along its length, 0..1 (1 for the other types). */
    public float head(double s) {
        if (type != LightningEvent.CLOUD_TO_CLOUD || pulse <= 0f) return 1f;
        double x = Math.max(0.0, Math.min(1.0, s / (0.8 * pulse)));
        return (float) (x * x * (3.0 - 2.0 * x));
    }

    /** The gentle form's limiter (WCAG 2.3.1): at most {@link #MAX_PULSES} pulses begin in any second. */
    public static final class Limiter {
        public static final int MAX_PULSES = 3;
        private final java.util.ArrayList<Double> recent = new java.util.ArrayList<>();

        /** Whether a pulse may begin at game tick t; if so it is counted. (Ticks may come slightly out of order.) */
        public boolean admit(double t) {
            recent.removeIf(x -> t - x >= 40.0);
            int near = 0;
            for (double x : recent) if (Math.abs(t - x) < 20.0) near++;
            if (near >= MAX_PULSES) return false;
            recent.add(t);
            return true;
        }

        public void clear() {
            recent.clear();
        }
    }
}
