package cubicproof.rock;

import it.unimi.dsi.fastutil.HashCommon;

/** What the window's graph of visible sections does with its list of empty sections: how large it ever had to be, and how often and how long it is copied. */
public final class GraphCount {
    /** The most entries the table was ever asked to have room for: those it had and those that came, before others are taken out. */
    public static volatile long most;
    public static volatile long copies, nanos, longest;

    private GraphCount() {}

    public static void copied(long n) {
        copies++;
        nanos += n;
        longest = Math.max(longest, n);
    }

    public static void reset() {
        copies = nanos = longest = 0;
    }

    /** Places in the table that this many entries need, by the rule of the library: filled to three quarters, a power of two. */
    public static long places(long entries) {
        return Math.max(2, HashCommon.nextPowerOfTwo((long) Math.ceil(entries / 0.75)));
    }
}
