package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.ArrayList;
import java.util.List;

/**
 * The few sounds the surf near the ear is played with, stepped once a tick (20 a second): for each of up to
 * {@link SurfSound#SECTIONS} breaking sections a roar and a hiss that keep to the place where the lip comes down and go
 * along the crest with it, the hollow ring of a tube with the ear in it, and the short sounds. No Minecraft in here: it
 * can be stepped and listened to outside the game. The levels are what the ear gets, with the distance in
 * them.
 */
public final class SurfVoices {
    /** The loops: a roar and a hiss for each section, and one ring. */
    public static final int ROAR = 0, RUSH = 1, HOLLOW = 2;
    /** A wave of 2 m that lands along ten blocks, ten blocks off, is played this loud. */
    private static final double FULL = 0.62;
    /** Most short sounds at once. */
    public static final int SHOTS = 6;

    /** One loop as it is to be played now. */
    public static final class Loop {
        public final int kind, slot;
        /** Where, how loud (0..1) and how high. */
        public double x, y, z;
        public float gain, pitch = 1f;

        Loop(int kind, int slot) {
            this.kind = kind;
            this.slot = slot;
        }
    }

    /** A short sound to start now. */
    public record Play(int kind, double x, double y, double z, float gain, float pitch) {
    }

    private static final class Slot {
        long wave;
        boolean live;
        double x, y, z, low, high;
        float height;
    }

    private final Slot[] slots = new Slot[SurfSound.SECTIONS];
    public final Loop[] loops = new Loop[SurfSound.SECTIONS * 2 + 1];
    /** What is started this tick. */
    public final List<Play> plays = new ArrayList<>();
    /** What a tube round the ear leaves of the sounds from outside: their loudness, and that of their high part. */
    public float outside = 1f, outsideHigh = 1f;
    private double inside, radius = 0.6;
    /** Shots that wait to be played as one: {kind, x, y, z, power, height, seconds still to wait}. */
    private final List<double[]> waiting = new ArrayList<>();
    private final List<double[]> done = new ArrayList<>();
    private int variant;

    public SurfVoices() {
        for (int i = 0; i < slots.length; i++) {
            slots[i] = new Slot();
            loops[2 * i] = new Loop(ROAR, i);
            loops[2 * i + 1] = new Loop(RUSH, i);
        }
        loops[loops.length - 1] = new Loop(HOLLOW, 0);
    }

    /** Whether any loop is still heard. */
    public boolean silent() {
        for (Loop l : loops) if (l.gain > 0.002f) return false;
        return waiting.isEmpty();
    }

    /** A tick: what is heard now, with the ear at (ex, ey, ez). */
    public void step(SurfSound.Heard now, double ex, double ey, double ez) {
        plays.clear();
        sections(now, ex, ey, ez);
        // the tube comes over in a few ticks and is gone in one or two as it shuts
        inside += (now.inside() - inside) * (now.inside() > inside ? 0.35 : 0.7);
        if (now.radius() > 0) radius += (now.radius() - radius) * 0.3;
        outside = (float) (1 - 0.6 * inside);
        outsideHigh = (float) (1 - 0.85 * inside);
        double wet = now.drowned() ? 0.25 : 1, best = 0;
        int mine = nearest(ex, ey, ez);
        for (int i = 0; i < slots.length; i++) {
            Slot s = slots[i];
            best = Math.max(best, s.low + s.high);
            // in the tube its own wave is all round, the others come through the mouth
            double round = i == mine ? inside : 0, out = i == mine ? 1 : outside, outHigh = i == mine ? 1 - 0.35 * inside : outsideHigh;
            double big = Math.max(0.1, s.height);
            for (int k = 0; k < 2; k++) {
                Loop l = loops[2 * i + k];
                l.x = s.x + (ex - s.x) * 0.92 * round;
                l.y = s.y + (ey - s.y) * 0.92 * round;
                l.z = s.z + (ez - s.z) * 0.92 * round;
                l.gain = loud(k == 0 ? s.low : s.high) * (float) (k == 0 ? out : outHigh * wet);
                // (each section a little off the others, or the same noise from two places would ring)
                l.pitch = (float) (Math.max(0.72, Math.min(1.35, Math.pow(1.2 / big, 0.22))) * (1 + 0.045 * (i - 1)));
            }
        }
        Loop ring = loops[loops.length - 1];
        ring.x = ex;
        ring.y = ey;
        ring.z = ez;
        ring.gain = (float) (Math.pow(inside, 1.5) * Math.min(1, 0.25 + 1.3 * loud(best)));
        ring.pitch = (float) Math.max(0.5, Math.min(2, SurfSound.pipeHz(radius) / RING_HZ));
        shots(now, ex, ey, ez);
    }

    /** The lowest note of the sample of the ring, the thump's (made for a wave of a metre). */
    public static final double RING_HZ = SurfSound.pipeHz(0.6), THUMP_HZ = SurfSound.thumpHz(1);

    private static float loud(double power) {
        double g = FULL * Math.sqrt(power);
        return (float) (g / Math.pow(1 + g * g * g * g, 0.25));
    }

    private int nearest(double ex, double ey, double ez) {
        int best = -1;
        double bd = 100;
        for (int i = 0; i < slots.length; i++) {
            Slot s = slots[i];
            double d = (s.x - ex) * (s.x - ex) + (s.z - ez) * (s.z - ez);
            if (s.live && d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    /** The sections heard now go on from those of the tick before that are of the same wave and near. */
    private void sections(SurfSound.Heard now, double ex, double ey, double ez) {
        boolean[] kept = new boolean[slots.length];
        List<SurfSound.Section> fresh = new ArrayList<>();
        for (SurfSound.Section n : now.sections()) {
            int best = -1;
            double bd = 12 * 12;
            for (int i = 0; i < slots.length; i++) {
                Slot s = slots[i];
                if (kept[i] || s.wave != n.wave() || s.low + s.high < 1e-7) continue;
                double d = (s.x - n.x()) * (s.x - n.x()) + (s.z - n.z()) * (s.z - n.z());
                if (d < bd) {
                    bd = d;
                    best = i;
                }
            }
            if (best < 0) {
                fresh.add(n);
                continue;
            }
            kept[best] = true;
            Slot s = slots[best];
            double go = Math.min(0.4, 1.6 / Math.max(1e-6, Math.sqrt(bd)));   // (at most some thirty blocks a second)
            s.x += (n.x() - s.x) * go;
            s.y += (n.y() - s.y) * go;
            s.z += (n.z() - s.z) * go;
            level(s, n);
        }
        for (int i = 0; i < slots.length; i++) {
            if (kept[i]) continue;
            Slot s = slots[i];
            s.live = false;
            s.low *= 0.62;
            s.high *= 0.72;
        }
        for (SurfSound.Section n : fresh) {
            // a new one takes a silent slot; it waits a few ticks while an old one dies away
            for (int i = 0; i < slots.length; i++) {
                Slot s = slots[i];
                if (kept[i] || loud(s.low + s.high) > 0.03) continue;
                kept[i] = true;
                s.wave = n.wave();
                s.x = n.x();
                s.y = n.y();
                s.z = n.z();
                s.low = s.high = 0;
                level(s, n);
                break;
            }
        }
    }

    private static void level(Slot s, SurfSound.Section n) {
        s.live = true;
        s.low += (n.low() - s.low) * (n.low() > s.low ? 0.55 : 0.3);
        s.high += (n.high() - s.high) * (n.high() > s.high ? 0.5 : 0.3);
        s.height = n.height();
    }

    /**
     * What the lip does along a crest in a moment is one sound: the first piece is played at once, the next ones that come
     * within {@code 0.4} s and ten blocks of it as one more.
     */
    private void shots(SurfSound.Heard now, double ex, double ey, double ez) {
        for (SurfSound.Shot n : now.shots()) {
            double[] at = null;
            for (double[] w : waiting) if (w[0] == n.kind() && Math.hypot(w[1] - n.x(), w[3] - n.z()) < 10) at = w;
            if (at == null) {
                double gone = 1e9;
                for (double[] d : done) if (d[0] == n.kind() && Math.hypot(d[1] - n.x(), d[2] - n.z()) < 12) gone = Math.min(gone, d[3]);
                at = new double[]{n.kind(), 0, 0, 0, 0, 0, Math.max(0.05, 0.4 - gone)};
                waiting.add(at);
            }
            double sum = at[4] + n.power(), f = n.power() / Math.max(1e-12, sum);
            at[1] += (n.x() - at[1]) * f;
            at[2] += (n.y() - at[2]) * f;
            at[3] += (n.z() - at[3]) * f;
            at[4] = sum;
            at[5] = Math.max(at[5], n.height());
        }
        for (double[] d : done) d[3] += 0.05;
        done.removeIf(d -> d[3] > 0.6);
        for (int i = waiting.size() - 1; i >= 0; i--) {
            double[] w = waiting.get(i);
            if ((w[6] -= 0.05) > 0) continue;
            waiting.remove(i);
            done.add(new double[]{w[0], w[1], w[3], 0});
            int kind = (int) w[0];
            double metres = Math.max(0.05, w[5]), dry = now.drowned() ? 0.5 : 1;
            float gain = loud(w[4]) * (float) ((kind == SurfSound.LAND ? 1 : outsideHigh) * dry);
            if (gain < 0.004f) continue;
            double note = switch (kind) {
                case SurfSound.LAND -> SurfSound.thumpHz(metres) / THUMP_HZ;
                case SurfSound.SLAP -> Math.pow(0.25 / metres, 0.3);
                default -> Math.pow(1.4 / metres, 0.3);
            };
            double off = 1 + 0.05 * (((variant++ * 0.618) % 1) * 2 - 1);
            plays.add(new Play(kind, w[1], w[2], w[3], gain, (float) Math.max(0.5, Math.min(2, note * off))));
        }
    }

    public void clear() {
        for (Slot s : slots) {
            s.live = false;
            s.low = s.high = 0;
        }
        waiting.clear();
        done.clear();
        plays.clear();
        inside = 0;
        outside = outsideHigh = 1;
        for (Loop l : loops) l.gain = 0;
    }
}
