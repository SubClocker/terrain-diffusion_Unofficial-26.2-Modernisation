package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.Volcanism;

/**
 * What the young volcanoes ({@link Volcanism}) laid over the rock: the last thing that happened to it. It lies on a foot, a surface that goes down deep under
 * the land beside a volcano and comes up through hills and valleys further off, so its edge winds with the ground, and a valley that cuts deep enough shows the
 * old rock again. Its flows fall away from the volcano. Basalt at rifts and hotspots, andesite with ash above sinking plates; about one volcano in six is a
 * pale one, of rhyolite and ash.
 *
 * <p>How thick it lies, how steep, and which volcanoes are pale is chosen, not taken from anywhere. The ground itself is not known here (it may ask for this
 * rock while it is made): only the mean height of the land.
 */
final class RockVolcano extends RockEvent {
    /** Age (million years) told for its rock, mean thickness of a flow (m), and the first number of its layers. */
    static final double AGE = 0.3;
    private static final double FLOW = 16;
    static final int LAYER = 0x08000000;
    /** A foot higher than this (m) is none. */
    private static final double NONE = 30_000;
    /** Height of a volcano's flows over the land around it (m): steep above sinking plates, flat elsewhere. */
    private static final double CONE = 2400, SHIELD = 900;
    /** How deep its rock goes below the ground in the middle, besides what the hills need (m). */
    private static final double ROOT = 600;
    /** Part of the volcanoes that are pale. */
    private static final double PALE = 1 / 6.0;

    private final long seed;
    /** The least height of the foot in the country it was made for. */
    private final double low;

    private RockVolcano(long seed, double low) {
        super(0, 1);
        this.seed = seed;
        this.low = low;
    }

    /** That of the ground under a box, or null if no volcano reaches it. */
    static RockVolcano of(RockHistory h, Box b) {
        if (h.source.volcanoes() == null) return null;
        double low = NONE;
        // (a box that ends where a block of the maps begins needs none of it)
        long x0 = (long) Math.floor(b.x0 / RockMaps.BLOCK), x1 = Math.max(x0, (long) Math.ceil(b.x1 / RockMaps.BLOCK) - 1);
        long z0 = (long) Math.floor(b.z0 / RockMaps.BLOCK), z1 = Math.max(z0, (long) Math.ceil(b.z1 / RockMaps.BLOCK) - 1);
        for (long bz = z0; bz <= z1; bz++) for (long bx = x0; bx <= x1; bx++) low = Math.min(low, h.maps(bx, bz).foot);
        return low < NONE ? new RockVolcano(h.seed, low) : null;
    }

    /** Puts the maps of a corner at (x, z) into {@code at} from o on; returns the height of the foot. */
    static double corner(RockHistory h, Volcanism.Field field, Volcanism.Sample s, double x, double z, double height, double[] at, int o) {
        at[o + RockMaps.FOOT] = 2 * NONE;
        if (field == null) return 2 * NONE;
        field.sample(x, z, s);
        double near = s.young;
        if (near <= 0) return 2 * NONE;
        long d = h.seed;
        double p = h.period, arc = s.kind == Volcanism.Kind.ARC ? 1 : 0, hills = 70 + 0.42 * Math.max(0, height);
        // (near = exp(-u^2): u times its reach from the middle)
        double u = Math.sqrt(-Math.log(Math.min(1, near)));
        double foot = height + hills * Math.max(-1.5, 2.6 * (u - 0.833) - 0.7) - ROOT * near * near + 60 * RockDice.noise(d ^ 0x91, x, z, 7_680, p) + 25 * RockDice.noise(d ^ 0x92, x, z, 3_072, p)
                + 2 * NONE * (1 - RockSource.ramp(0, 0.05, near));
        at[o + RockMaps.FOOT] = foot;
        at[o + RockMaps.FLOWS] = height + (arc * CONE + (1 - arc) * SHIELD) * Math.exp(-2.2 * u) + 20 * RockDice.noise(d ^ 0x93, x, z, 5_120, p);
        at[o + RockMaps.ARCS] = arc;
        at[o + RockMaps.PALE] = RockDice.unit(RockDice.mix(d ^ 0x94 ^ s.centre)) < PALE ? 1 : 0;
        return foot;
    }

    @Override
    int rank() {
        return -1;
    }

    @Override
    boolean reaches(Box b) {
        return b.y1 > low;
    }

    @Override
    boolean undo(RockWalk w) {
        w.place();
        if (w.y <= w.map(RockMaps.FOOT)) return false;
        w.pile = RockCalendar.PILES;
        return true;
    }

    /** Whether all of a box between two heights is its rock (1), or none (-1); 0 if neither is certain. */
    static int side(Corners c, double ya, double yb) {
        return ya - c.most(RockMaps.FOOT) > RockCover.EVEN ? 1 : yb - c.least(RockMaps.FOOT) < -RockCover.EVEN ? -1 : 0;
    }

    /** Whether all of a box of its rock lies in one flow of one kind; if so, that. */
    boolean flow(Corners c, double ya, double yb, Rock out) {
        long k = flowAt(ya - c.most(RockMaps.FLOWS) - RockCover.EVEN);
        if (flowAt(yb - c.least(RockMaps.FLOWS) + RockCover.EVEN) != k) return false;
        long r = hash(k);
        if (c.crosses(RockMaps.PALE, 1, 0, from(r + 1)) || c.crosses(RockMaps.ARCS, 1, 0, from(r + 2))) return false;
        out.kind = kind(r, c.at(0, RockMaps.ARCS), c.at(0, RockMaps.PALE));
        out.layer = layer(k);
        return true;
    }

    private long hash(long k) {
        return RockDice.mix(seed ^ 0xF10EL + k * 0x9E3779B97F4A7C15L);
    }

    /** Where flow k begins, in mean thicknesses. */
    private double start(long k) {
        return k + 0.5 * RockDice.unit(hash(k));
    }

    /** Number of the flow at a height (m) over the volcano's shape. */
    long flowAt(double h) {
        long k = (long) Math.floor(h / FLOW);
        return h / FLOW < start(k) ? k - 1 : k;
    }

    static int layer(long k) {
        return LAYER | (int) k & 0xFFFFFF;
    }

    double above(long k, double h) {
        return h - start(k) * FLOW;
    }

    double thick(long k) {
        return (start(k + 1) - start(k)) * FLOW;
    }

    /** How high the map of a kind has to stand at a flow: another height for each flow, so the rocks of two volcanoes reach into one another. */
    private static double from(long r) {
        return 0.2 + 0.6 * RockDice.unit(RockDice.mix(r));
    }

    /** The rock of flow k where the maps stand so. */
    RockKind rock(long k, double arcs, double pale) {
        return kind(hash(k), arcs, pale);
    }

    private static RockKind kind(long r, double arcs, double pale) {
        double p = RockDice.unit(RockDice.mix(r + 3));
        if (pale > from(r + 1)) return p < 0.45 ? RockKind.RHYOLITE : p < 0.9 ? RockKind.TUFF : RockKind.VOLCANIC_BRECCIA;
        if (arcs > from(r + 2)) return p < 0.5 ? RockKind.ANDESITE : p < 0.64 ? RockKind.BASALT : p < 0.82 ? RockKind.TUFF : p < 0.95 ? RockKind.VOLCANIC_BRECCIA : RockKind.RHYOLITE;
        return p < 0.8 ? RockKind.BASALT : p < 0.9 ? RockKind.TUFF : RockKind.VOLCANIC_BRECCIA;
    }
}
