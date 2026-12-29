package com.github.xandergos.terraindiffusionmc.trees;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

/**
 * What is remembered of a living tree or seedling besides its blocks: what species it is, how old it is in years of
 * growth and when it was last looked after. Everything else is read from the wood itself.
 */
public final class TreeRecord {
    /** Set by a player: it does not die of age. */
    public static final int PLANTED = 1;
    /** Something was cut off: it grows again even when full-grown. */
    public static final int PRUNED = 2;
    /** Dead and standing. */
    public static final int DEAD = 4;
    /** Lives in a world with the usual block trees: becomes one of them when it is time. */
    public static final int CLASSIC = 8;
    /** Kept by people: it stops short of walls, roofs and streets, its seeds do not come up, and dead it stays standing. */
    public static final int KEPT = 16;
    /** An old tree that was cut back all its life: a stout trunk under a crown of the size there is room for. */
    public static final int STOUT = 32;
    /**
     * Its years are those of its height. Without it, it may be a tree of an earlier version that came up in the shade: those had
     * the years of a tall tree, and made up for them all at once ({@link TreeLife#own}).
     */
    public static final int OWN_YEARS = 64;

    /** Place in the chunk (0..15) and height of the foot. */
    public int x, y, z;
    /** Species of the flora catalogue, and its living form. */
    public String species, form;
    public long seed;
    /** Years of growth behind it, as of {@link #seen}. */
    public float years;
    /** Height it reaches at this place when full-grown, and the height it was last grown to (blocks). */
    public float full, height;
    /** Game time of the last look; 0: not looked at since the land was made. */
    public long seen;
    public int flags;
    /** How well the place suits it, 0..1 (trees made with the land grew where they fit). */
    public float fit = 1f;
    /** Lean from wind or slope (blocks per block of height). */
    public float leanX, leanZ;
    /** Game time before which it need not be looked at; kept as the time from {@link #seen} on, to four parts in a hundred. */
    long next;
    /** It is due and waits for its turn; not kept. */
    boolean waits;
    /** A look at it was put off because the land it reaches into is not finished; not kept. */
    boolean late;

    public boolean is(int flag) {
        return (flags & flag) != 0;
    }

    /** The trees of a chunk. */
    public static final class Trees {
        public final List<TreeRecord> list = new ArrayList<>();
        /** Trees that stood here when the land was made. */
        public int home;

        /** The tree whose foot is within {@code reach} blocks of a place in the chunk, the nearest; null: none. */
        public TreeRecord near(int x, int y, int z, int reach) {
            TreeRecord best = null;
            int bestD = Integer.MAX_VALUE;
            for (TreeRecord t : list) {
                int dx = Math.abs(t.x - (x & 15)), dz = Math.abs(t.z - (z & 15)), dy = Math.abs(t.y - y);
                if (dx > reach || dz > reach || dy > reach + 1) continue;
                int d = dx * dx + dz * dz + dy;
                if (d < bestD) {
                    bestD = d;
                    best = t;
                }
            }
            return best;
        }

        private static final int VERSION = 1, LONGS = 5;

        /** A time in one byte, rounded up: 1 for 200 ticks and less, twice as long every twenty steps, at the most 55 days. */
        static int span(long ticks) {
            return ticks <= 200 ? 1 : (int) Math.min(255, 1 + Math.ceil(20 * Math.log(ticks / 200.0) / Math.log(2) - 1e-6));
        }

        static long ticks(int span) {
            return (long) Math.ceil(200 * Math.pow(2, (span - 1) / 20.0));
        }

        /** Names once per chunk, five longs a tree. */
        private record Packed(int version, List<String> names, int home, LongStream data) {
        }

        private static final Codec<Packed> PACKED = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("v").forGetter(Packed::version),
                Codec.STRING.listOf().fieldOf("names").forGetter(Packed::names),
                Codec.INT.optionalFieldOf("home", 0).forGetter(Packed::home),
                Codec.LONG_STREAM.fieldOf("trees").forGetter(Packed::data)).apply(i, Packed::new));

        public static final Codec<Trees> CODEC = PACKED.xmap(Trees::unpack, Trees::pack);

        private Packed pack() {
            List<String> names = new ArrayList<>();
            long[] d = new long[list.size() * LONGS];
            for (int i = 0; i < list.size(); i++) {
                TreeRecord t = list.get(i);
                int k = i * LONGS;
                d[k] = (long) (t.y & 0xFFFFFF) << 40 | (long) name(names, t.species) << 28 | (long) name(names, t.form) << 16
                        | (t.flags & 0xFF) << 8 | t.x << 4 | t.z;
                d[k + 1] = t.seed;
                d[k + 2] = (long) Float.floatToIntBits(t.years) << 32 | Float.floatToIntBits(t.full) & 0xFFFFFFFFL;
                d[k + 3] = Float.floatToIntBits(t.height) & 0xFFFFFFFFL | (long) Math.round(t.fit * 255) << 32
                        | (Math.round(t.leanX * 250) & 0xFFL) << 40 | (Math.round(t.leanZ * 250) & 0xFFL) << 48
                        | (long) (t.seen == 0 ? 0 : span(t.next - t.seen)) << 56;
                d[k + 4] = t.seen;
            }
            return new Packed(VERSION, names, home, LongStream.of(d));
        }

        private static int name(List<String> names, String s) {
            int i = names.indexOf(s);
            if (i < 0) {
                names.add(s);
                i = names.size() - 1;
            }
            return i;
        }

        private static Trees unpack(Packed p) {
            Trees out = new Trees();
            out.home = p.home;
            long[] d = p.data.toArray();
            for (int k = 0; k + LONGS <= d.length; k += LONGS) {
                TreeRecord t = new TreeRecord();
                t.y = (int) (d[k] >> 40);
                int s = (int) (d[k] >> 28 & 0xFFF), f = (int) (d[k] >> 16 & 0xFFF);
                if (s >= p.names.size() || f >= p.names.size()) continue;
                t.species = p.names.get(s);
                t.form = p.names.get(f);
                t.flags = (int) (d[k] >> 8 & 0xFF);
                t.x = (int) (d[k] >> 4 & 15);
                t.z = (int) (d[k] & 15);
                t.seed = d[k + 1];
                t.years = Float.intBitsToFloat((int) (d[k + 2] >> 32));
                t.full = Float.intBitsToFloat((int) d[k + 2]);
                t.height = Float.intBitsToFloat((int) d[k + 3]);
                t.fit = (d[k + 3] >> 32 & 0xFF) / 255f;
                t.leanX = (byte) (d[k + 3] >> 40) / 250f;
                t.leanZ = (byte) (d[k + 3] >> 48) / 250f;
                t.seen = d[k + 4];
                int span = (int) (d[k + 3] >>> 56);
                if (span > 0) t.next = t.seen + ticks(span);
                out.list.add(t);
            }
            return out;
        }
    }
}
