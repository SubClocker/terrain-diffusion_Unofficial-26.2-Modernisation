package com.github.xandergos.terraindiffusionmc.client.ambient;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Plays steady textures without a loop: each place that sounds ({@link Source}) lays pieces of a few seconds end over end,
 * drawn by chance, never one of the last two again, each at a pitch a little of its own; they fade into one another at equal
 * power. Loudness and pitch are set every tick from what the wind or the water does at that place. Stepped once a tick; no
 * Minecraft in here: it can be listened to outside the game.
 */
public final class NatureVoices {
    static final double TICK = 0.05;
    /** A source this quiet (gain) starts no new piece. */
    public static final float SILENT = 0.0012f;

    /** One file that plays now. */
    public static final class Piece {
        public final NatureKind kind;
        public final int variant;
        /** Its own pitch, on top of the source's. */
        final float own;
        /** Seconds of the file played so far. */
        public double at;
        /** 1, or less while it gives way to a piece of another kind. */
        float leave = 1f;
        boolean leaving;
        public float gain, pitch = 1f;
        public double x, y, z;
        /** Set for the tick in which it is to start and once it is over. */
        public boolean fresh = true, over;
        /** For the player's own use. */
        public Object handle;

        Piece(NatureKind kind, int variant, float own) {
            this.kind = kind;
            this.variant = variant;
            this.own = own;
        }
    }

    /** A place that sounds. */
    public static final class Source {
        public final long key;
        public final List<Piece> pieces = new ArrayList<>(2);
        public double x, y, z;
        /** What is played now, eased. */
        public float gain, pitch = 1f;
        /** What is wanted: set before each {@link NatureVoices#step}. */
        public NatureKind kind;
        public float wantGain, wantPitch = 1f;
        /** How fast it follows a rise and a fall (s): a crown takes some of a second to be shaken and longer to come to rest. */
        public double up = 0.25, down = 0.6;
        /** Wanted no more: it fades out and goes. */
        public boolean ending;
        /** Placed relative to the ear. */
        public boolean relative;
        public final NatureGroup group;
        /** What it stands for, as far as that has a place. */
        public NatureSpot spot;
        private final int[] last = {-1, -1};
        private final Random random;
        private boolean begun;
        int other;

        Source(NatureGroup group, long key, long seed) {
            this.group = group;
            this.key = key;
            this.random = new Random((key * 31 + group.ordinal()) * 0x9E3779B97F4A7C15L ^ seed);
        }

        /** Places it at once. */
        public void put(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        void step(double dt, List<Piece> gone, List<Source> all) {
            double want = ending ? 0 : wantGain;
            if (!begun) {
                begun = true;
                pitch = wantPitch;
            }
            gain += (float) ((want - gain) * (1 - Math.exp(-dt / (want > gain ? up : ending ? 0.4 : down))));
            pitch += (float) ((wantPitch - pitch) * (1 - Math.exp(-dt / 0.35)));
            Piece now = null;
            for (Piece p : pieces) {
                p.fresh = false;
                p.at += dt * p.pitch;
                if (p.leaving) p.leave = Math.max(0f, p.leave - (float) (dt / 0.9));
                p.over = p.at >= p.kind.seconds || p.leave <= 0f;
                if (!p.leaving) now = p;   // (the newest is last)
            }
            for (Piece p : pieces) if (p.over) gone.add(p);
            pieces.removeIf(p -> p.over);
            boolean heard = Math.max(gain, want) > SILENT;
            if (kind != null && heard) {
                boolean change = now != null && now.kind != kind;
                other = change ? other + 1 : 0;
                // (what begins together would change pieces together from then on: a first piece waits until no other is younger than half a second)
                if (now == null ? all.stream().noneMatch(s -> !s.pieces.isEmpty() && s.pieces.getLast().at < 0.5) : now.at >= now.kind.seconds - NatureKind.FADE - 0.5 * dt * now.pitch || change && other > 8 && now.at > 0.8 && pieces.size() < 2) {
                    if (change && now.at < now.kind.seconds - NatureKind.FADE) now.leaving = true;
                    start();
                }
            }
            for (Piece p : pieces) {
                p.x = x;
                p.y = y;
                p.z = z;
                float l = p.leave;
                p.gain = Math.min(1f, gain * (float) Math.sin(0.5 * Math.PI * l));
                p.pitch = Math.max(0.5f, Math.min(2f, pitch * p.own));
            }
        }

        private void start() {
            int v;
            do v = random.nextInt(kind.files); while (kind.files > 2 && (v == last[0] || v == last[1]) || kind.files == 2 && v == last[0]);
            last[1] = last[0];
            last[0] = v;
            pieces.add(new Piece(kind, v, (float) Math.pow(2, 0.09 * (random.nextDouble() - 0.5))));
        }
    }

    /** An event to start now. */
    public record Play(NatureKind kind, int variant, NatureGroup group, double x, double y, double z, float gain, float pitch) {
    }

    public final List<Source> sources = new ArrayList<>();
    /** Pieces that ended in this tick. */
    public final List<Piece> over = new ArrayList<>();
    /** The events of this tick. */
    public final List<Play> plays = new ArrayList<>();
    private final Random random;
    private final int[] lastEvent = new int[NatureKind.values().length];
    private final long seed;
    private double dt = TICK;

    public NatureVoices(long seed) {
        this.seed = seed;
        this.random = new Random(seed);
        java.util.Arrays.fill(lastEvent, -1);
    }

    /** The source with this key, made if there is none. */
    public Source source(NatureGroup group, long key) {
        for (Source s : sources) if (s.key == key && s.group == group && !s.ending) return s;
        Source s = new Source(group, key, seed);
        sources.add(s);
        return s;
    }

    /** Before the owners' events of a tick. */
    public void begin(double dt) {
        this.dt = dt;
        plays.clear();
    }

    /** After all sources were given what they are to do; {@code dt}: seconds since the last time. */
    public void step(double dt) {
        over.clear();
        for (Source s : sources) s.step(dt, over, sources);
        sources.removeIf(s -> s.ending && s.pieces.isEmpty());
    }

    /** Pieces that play now: each takes a channel. */
    public int channels() {
        int n = 0;
        for (Source s : sources) n += s.pieces.size();
        return n;
    }

    public boolean chance(double aSecond) {
        return random.nextDouble() < aSecond * dt;
    }

    public Random random() {
        return random;
    }

    /** Plays an event: another file than the last of its kind, its pitch and loudness a little of its own. */
    public void play(NatureKind kind, NatureGroup group, double x, double y, double z, double gain, double pitch) {
        gain *= Math.pow(10, 0.05 * 2.5 * Math.max(-2.5, Math.min(2.5, random.nextGaussian())));
        if (gain < SILENT) return;
        int v;
        do v = random.nextInt(kind.files); while (kind.files > 1 && v == lastEvent[kind.ordinal()]);
        lastEvent[kind.ordinal()] = v;
        plays.add(new Play(kind, v, group, x, y, z, (float) Math.min(1, gain), (float) Math.max(0.5, Math.min(2, pitch * Math.pow(2, 0.3 * (random.nextDouble() - 0.5))))));
    }

    public void clear() {
        for (Source s : sources) s.ending = true;
        plays.clear();
    }
}
