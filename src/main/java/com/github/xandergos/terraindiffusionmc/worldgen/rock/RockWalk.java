package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/** A point on its way back through the history, and what it met there. One per thread. */
final class RockWalk {
    /** Where the point was before the events undone so far (m). */
    double x, y, z;
    /** Events that moved it, in the order they were undone, and eight numbers of each for the way of a direction back. */
    final RockEvent[] moved = new RockEvent[256];
    final double[] kept = new double[256 * 8];
    int moves;
    /** Room for {@link RockFolds#nearest}. */
    final double[] near = new double[5];
    /** Whether {@link #kept} is wanted. */
    boolean keep;
    /** Pile and youngest stage the point can still be in (stages are numbered through). */
    int pile, stage;
    /** Set by the event whose own rock the point lies in. */
    RockEvent in;
    int inPart;
    /** How strongly an intrusion has baked it, 0 .. 1, and that intrusion's age. */
    double baked, bakedAge;
    /** Nearest fault so far, and how crushed the rock is by it. */
    RockSlip fault;
    double faultDistance, broken;
    boolean crushed;

    // ---- the smooth maps around (x, z)
    private final RockHistory of;
    private RockMaps maps;
    private final RockMaps[] held = new RockMaps[8];
    private int next;
    private double atX = Double.NaN, atZ;
    private int o00, o10, o01, o11;
    private double w00, w10, w01, w11, fx, fz;

    RockWalk(RockHistory of) {
        this.of = of;
    }

    RockWalk start(double x, double y, double z, boolean keep) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.keep = keep;
        moves = 0;
        in = null;
        inPart = 0;
        baked = 0;
        fault = null;
        faultDistance = Double.POSITIVE_INFINITY;
        broken = 0;
        crushed = false;
        pile = RockCalendar.PILES - 1;
        stage = of.calendar.stages - 1;
        return this;
    }

    /** Forgets the maps it holds. */
    void forget() {
        maps = null;
        java.util.Arrays.fill(held, null);
        atX = Double.NaN;
    }

    /**
     * Folds and faults carry points of one section to and fro between blocks of the maps, so the last few are at hand: two
     * that share a place in the common cache would else be made again and again.
     */
    private void turn(long bx, long bz) {
        for (RockMaps m : held) {
            if (m != null && m.bx == bx && m.bz == bz) {
                maps = m;
                return;
            }
        }
        held[next = next + 1 & 7] = maps = of.maps(bx, bz);
    }

    void place() {
        if (x == atX && z == atZ) return;
        double cx = x / RockMaps.CELL, cz = z / RockMaps.CELL;
        long i = (long) Math.floor(cx), k = (long) Math.floor(cz), bx = i >> 3, bz = k >> 3;
        if (maps == null || maps.bx != bx || maps.bz != bz) turn(bx, bz);
        fx = cx - i;
        fz = cz - k;
        int w = maps.width;
        o00 = ((int) (k & 7) * (RockMaps.N + 1) + (int) (i & 7)) * w;
        o10 = o00 + w;
        o01 = o00 + (RockMaps.N + 1) * w;
        o11 = o01 + w;
        w11 = fx * fz;
        w10 = fx - w11;
        w01 = fz - w11;
        w00 = 1 - fx - w01;
        atX = x;
        atZ = z;
    }

    /** Value of a map at (x, z); {@link #place} first. */
    double map(int what) {
        double[] a = maps.at;
        return w00 * a[o00 + what] + w10 * a[o10 + what] + w01 * a[o01 + what] + w11 * a[o11 + what];
    }

    /** Its slope to the east and to the south. */
    double mapX(int what) {
        double[] a = maps.at;
        return ((1 - fz) * (a[o10 + what] - a[o00 + what]) + fz * (a[o11 + what] - a[o01 + what])) / RockMaps.CELL;
    }

    double mapZ(int what) {
        double[] a = maps.at;
        return ((1 - fx) * (a[o01 + what] - a[o00 + what]) + fx * (a[o11 + what] - a[o10 + what])) / RockMaps.CELL;
    }

    /** Takes a plane's normal (or any slope) from where the point was to where it is now. */
    void forward(double[] n) {
        for (int i = moves - 1; i >= 0; i--) moved[i].forward(kept, i * 8, n);
    }
}
