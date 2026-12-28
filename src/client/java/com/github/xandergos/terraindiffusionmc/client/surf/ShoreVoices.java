package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The thin sheet of water that runs up the shore and back, heard close by: on each side of the ear a soft hiss that goes
 * with the water's edge and is as loud as the edge is fast, small laps on its way up, single bubbles as it trickles back
 * (their note is that of their size, Minnaert 1933), pebbles that roll back with it, water in the joints of a wall. Laps,
 * bubbles and stones are drawn anew each time. And all the other waves along the shore, a soft roar from the left and from
 * the right that rises and falls slowly by chance, so that it is not quite silent between two waves. Stepped once a tick; no Minecraft in here: it can be listened to outside
 * the game. The levels are what the ear gets, with the distance in them.
 */
public final class ShoreVoices {
    /** What the shore is made of. */
    public static final int SAND = 0, PEBBLES = 1, ROCK = 2, SNOW = 3;
    /** Kinds of {@link Play}. */
    public static final int LAP = 0, DRIP = 1, STONES = 2, GURGLE = 3;
    /** Most short sounds at once. */
    public static final int SHOTS = 5;
    private static final double TICK = 0.05;

    /** The hiss on one side as it is to be played now. */
    public static final class Loop {
        public double x, y, z;
        public float gain, pitch = 1f;
        private double up, back, soaked, height;
        private boolean heard, rising;
    }

    /** A short sound to start now. */
    public record Play(int kind, double x, double y, double z, float gain, float pitch) {
    }

    public final Loop[] loops = {new Loop(), new Loop()};
    /** The rest of the shore, to the left and to the right: heard from there, their level is all they have of the distance. */
    public final Loop[] along = {new Loop(), new Loop()};
    private final double[] drift = new double[4];
    /** What is started this tick. */
    public final List<Play> plays = new ArrayList<>();
    private final Random random;

    public ShoreVoices(long seed) {
        random = new Random(seed);
    }

    public boolean silent() {
        return loops[0].gain < 0.001f && loops[1].gain < 0.001f && along[0].gain < 0.001f && along[1].gain < 0.001f;
    }

    /** Sides with an edge near the ear in this tick. */
    public boolean near() {
        return loops[0].heard || loops[1].heard;
    }

    /**
     * A tick.
     *
     * @param edges  the water's edge on the left and on the right, as many as there are
     * @param ground what the shore is made of there
     */
    public void step(List<SurfSound.Edge> edges, int[] ground, double ex, double ez) {
        plays.clear();
        for (Loop l : loops) l.heard = false;
        for (int i = 0; i < edges.size() && i < 2; i++) {
            SurfSound.Edge e = edges.get(i);
            // (it goes on from the side it was heard on: the two may come in either order)
            Loop l = loops[i];
            if (edges.size() == 1 && Math.hypot(loops[1].x - e.x(), loops[1].z - e.z()) < Math.hypot(loops[0].x - e.x(), loops[0].z - e.z())) l = loops[1];
            side(l, e, ground[i], ex, ez);
        }
        for (Loop l : loops) {
            if (l.heard) continue;
            l.up = l.back = 0;
            l.soaked *= 0.9;
            l.gain *= 0.85f;
        }
    }

    /** Beyond this along the shore (blocks) the waves are no longer heard one by one. */
    private static final double APART = 25;

    /**
     * The rest of the shore in this tick; null: none here.
     *
     * <p>Its waves lie on a line, from {@link #APART} on: their power at the ear goes as atan(d / APART) / d with the distance
     * d from the shore, with their height as that of the wave heard close by (Bolin and Abom 2010).</p>
     */
    public void rest(SurfSound.Shore shore, double ex, double ez) {
        for (int i = 0; i < 2; i++) {
            Loop l = along[i];
            // two slow walks of chance that come back to nought within some 4 and 17 s
            drift[2 * i] += -drift[2 * i] * TICK / 4 + random.nextGaussian() * Math.sqrt(2 * TICK / 4);
            drift[2 * i + 1] += -drift[2 * i + 1] * TICK / 17 + random.nextGaussian() * Math.sqrt(2 * TICK / 17);
            double want = 0;
            if (shore != null) {
                double d = Math.max(1, shore.distance()) / APART, side = i == 0 ? -1 : 1;
                want = 0.055 * Math.pow(Math.max(0, shore.height()), 1.29) * Math.sqrt(Math.atan(d) / d)
                        * Math.pow(10, (1.9 * drift[2 * i] + 1.7 * drift[2 * i + 1]) / 20);
                l.x = shore.x() + side * shore.tx() * 30;
                l.y = shore.y();
                l.z = shore.z() + side * shore.tz() * 30;
            }
            l.gain += (float) ((Math.min(0.5, want) - l.gain) * 0.05);
            l.pitch += (float) ((1 + 0.025 * drift[2 * i + 1] - l.pitch) * 0.02);
        }
    }

    private void side(Loop l, SurfSound.Edge e, int ground, double ex, double ez) {
        double near = Math.max(1e-4, Math.min(1.6, e.near())), root = Math.sqrt(near), jump = Math.hypot(l.x - e.x(), l.z - e.z());
        double go = l.gain < 0.002f || jump > 12 ? 1 : 0.3;
        l.heard = true;
        l.x += (e.x() - l.x) * go;
        l.y += (e.y() - l.y) * go;
        l.z += (e.z() - l.z) * go;
        l.up += (e.up() / near - l.up) * 0.5;
        l.back += (e.back() / near - l.back) * 0.4;
        l.height += (e.height() - l.height) * 0.2;
        // the water sinks into the sand for some seconds after it was there
        l.soaked = Math.max(l.soaked * (1 - TICK / 1.8), Math.min(1, l.up / 2));
        // (little waves are heard better than their power says: nothing louder is near them)
        double size = Math.pow(Math.min(1, Math.max(0, l.height) / 0.5), 0.15) * Math.min(1, l.height / 0.02), soft = ground == SNOW ? 0.4 : 1;
        // ice and snow swallow the high sounds; on rock and pebbles there is no fizz, but the sheet breaks up more
        double hiss = 0.085 * Math.pow(Math.min(l.up, 5) / 2, 1.2) + (ground == SAND ? 0.014 * l.soaked : 0) + (ground == PEBBLES ? 0.03 : 0.012) * Math.min(1, l.back / 1.5);
        l.gain += (float) ((hiss * size * root * soft - l.gain) * 0.35);
        l.pitch = (float) ((ground == SNOW ? 0.72 : ground == PEBBLES ? 0.92 : 1.0) * (1.06 - 0.05 * Math.min(2, l.height)) * (l == loops[0] ? 0.985 : 1.03));
        boolean up = l.up > 0.25, was = l.rising;
        l.rising = up || was && l.up > 0.1;
        double run = Math.min(1.5, l.up / 1.5), drain = Math.min(1.3, l.back / 0.9);
        if (up && !was || chance(1.5 * run)) {
            // (against a wall the edge slaps)
            play(LAP, l, ex, ez, (ground == ROCK ? 0.12 : 0.068) * size * root * soft * (0.5 + 0.5 * run), ground == ROCK ? 0.75 : ground == SNOW ? 0.7 : 1);
        }
        if (chance((ground == ROCK ? 1.5 : ground == PEBBLES ? 2.2 : 3.2) * drain)) play(DRIP, l, ex, ez, 0.17 * size * root * soft, ground == SNOW ? 0.75 : 1);
        if (ground == PEBBLES && chance(2.6 * drain + 0.5 * run)) play(STONES, l, ex, ez, 0.13 * size * root * (0.35 + 0.65 * Math.min(1, drain + 0.4 * run)), 1);
        if (ground == ROCK && chance(0.9 * drain + 0.3 * run)) play(GURGLE, l, ex, ez, 0.12 * size * root, 1);
    }

    private boolean chance(double aSecond) {
        return random.nextDouble() < aSecond * TICK;
    }

    private void play(int kind, Loop l, double ex, double ez, double gain, double pitch) {
        gain *= 0.6 + 0.8 * random.nextDouble();
        if (gain < 0.003 || plays.size() >= 2) return;
        // (somewhere along the edge near its loudest place: across the line to the ear)
        double dx = l.x - ex, dz = l.z - ez, d = Math.max(0.5, Math.hypot(dx, dz)), aside = (random.nextDouble() * 2 - 1) * Math.min(4, 1 + 0.6 * d);
        double note = switch (kind) {
            case DRIP -> 0.62 + 0.85 * random.nextDouble();
            case STONES -> 0.8 + 0.5 * random.nextDouble();
            default -> 0.82 + 0.4 * random.nextDouble();
        };
        plays.add(new Play(kind, l.x - dz / d * aside, l.y, l.z + dx / d * aside, (float) Math.min(1, gain), (float) Math.max(0.5, Math.min(2, note * pitch))));
    }

    public void clear() {
        plays.clear();
        for (Loop l : loops) {
            l.gain = 0;
            l.up = l.back = l.soaked = l.height = 0;
            l.heard = l.rising = false;
        }
        for (Loop l : along) l.gain = 0;
    }

    /**
     * The small waves at the shore of a lake or a sheltered bay, where no surf is drawn: each runs up a hand's breadth and
     * back, in its own time and size, on either side of the ear for itself.
     */
    public static final class Ripples {
        private final Random random;
        private final double[] since = {0, 0}, lasts = {1, 1.3}, size = {0, 0};

        public Ripples(long seed) {
            random = new Random(seed);
        }

        /** Smallest waves (m) that are heard at all. */
        public static final double DEAD_CALM = 0.008;

        /**
         * A tick of one side: the edge there as {@link ShoreVoices#step} wants it.
         *
         * @param hs the waves' height (m); a wind sea of this height has a period of about 4 hs^(1/2) s (one twenty-fifth as
         *           high as long)
         */
        public SurfSound.Edge step(int side, double x, double y, double z, double hs, double near) {
            double period = Math.max(0.7, 4 * Math.sqrt(hs));
            since[side] += TICK;
            if (since[side] >= lasts[side]) {
                since[side] = 0;
                lasts[side] = period * (0.75 + 0.6 * random.nextDouble());
                // (heights of waves are spread by Rayleigh's law, those of one place by some more)
                size[side] = Math.min(2, Math.sqrt(-Math.log(1 - 0.98 * random.nextDouble())) * 1.13);
            }
            double t = since[side] / lasts[side], h = hs * size[side], v0 = hs < DEAD_CALM ? 0 : Math.sqrt(9.81 * h);
            double v = t < 0.75 ? v0 * (1 - t / 0.36) : 0;
            return new SurfSound.Edge(x, y, z, Math.max(0, v) * near, Math.max(0, -v) * near, (float) Math.max(0.02, h), (float) near);
        }
    }
}
