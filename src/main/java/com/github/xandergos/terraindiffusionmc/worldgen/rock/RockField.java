package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import java.util.List;

/**
 * The rock of a world at any point: what it is, how hard, how its layers lie, how it is jointed, where the nearest fault is.
 * Caves, cliffs, ores and soils read it. {@link Rocks#field()} gives the one of the world that is open.
 *
 * <h2>Places</h2>
 * World metres: x east and z south (block coordinate times metres per block), y metres above sea level. Every point has an
 * answer, also in the air above the ground (the rock that was there before it was worn away) and under the sea. Doubles
 * throughout: a world is 20,000 km wide and may be asked to the metre.
 *
 * <h2>Threads and order</h2>
 * A field is unchanging to the eye: any number of threads may ask it at once, and an answer depends on the world and the point
 * alone, not on what was asked before. What it is written into ({@link Rock}, {@link RockSection}) belongs to the caller. Take
 * the field once per chunk, not once per world: another world may be opened.
 *
 * <h2>What a question costs</h2>
 * {@link #section} is for blocks, {@link #at} for single points. A whole section is much cheaper than its 4096 points. Ask only
 * for the parts that are needed.
 */
public interface RockField {
    /** Parts of an answer, to be added up. */
    int KIND = 1, PLANE = 2, JOINTS = 4, FAULT = 8, ALL = 15;
    /** For {@link #section}, in place of KIND: only the kind, the layer and the place in it, which is all a block needs. It can be much cheaper. */
    int BLOCKS = 16;

    /** Faults further away than this (m) are not reported by {@link #at} and {@link #section}. */
    double FAULT_REACH = 500.0;

    /** The rock at a point (m). */
    void at(double x, double y, double z, int parts, Rock out);

    /**
     * The rock at 16 x 16 x 16 points, {@code step} metres apart: point (i, j, k) lies at
     * {@code (x0 + (i + 0.5) step, y0 + (j + 0.5) step, z0 + (k + 0.5) step)}. With the corner of a section and the metres
     * per block these are the middles of its blocks ({@link Rocks#section}); a larger step gives a coarse look at more
     * ground. Joints are not part of it: they hardly change within a section, ask {@link #at} for them.
     *
     * <p>It says the same as {@link #at} for each of the points, bit for bit.
     */
    default void section(double x0, double y0, double z0, double step, int parts, RockSection out) {
        if ((parts & BLOCKS) != 0) parts |= KIND;
        Rock r = new Rock();
        RockKind first = null;
        boolean one = true;
        for (int j = 0; j < RockSection.N; j++) {
            for (int k = 0; k < RockSection.N; k++) {
                for (int i = 0; i < RockSection.N; i++) {
                    at(x0 + (i + 0.5) * step, y0 + (j + 0.5) * step, z0 + (k + 0.5) * step, parts & ~JOINTS, r);
                    int q = RockSection.index(i, j, k);
                    if ((parts & KIND) != 0) {
                        out.kind[q] = (byte) r.kind.ordinal();
                        out.layer[q] = r.layer;
                        out.hard[q] = r.hard;
                        out.dissolves[q] = r.dissolves;
                        out.above[q] = r.above;
                        if (first == null) first = r.kind;
                        one &= r.kind == first;
                    }
                    if ((parts & PLANE) != 0) {
                        out.nx[q] = r.nx;
                        out.ny[q] = r.ny;
                        out.nz[q] = r.nz;
                    }
                    if ((parts & FAULT) != 0) {
                        out.faultDistance[q] = r.faultDistance;
                        out.broken[q] = r.broken;
                    }
                }
            }
        }
        if ((parts & KIND) != 0) out.single = one ? first : null;
    }

    /**
     * Whether every block of a section is one bed or body, so that nobody needs to ask for each of them. If so, its kind and
     * layer are put into {@code out}. No is no promise: it may only mean that it could not be told quickly.
     */
    default boolean whole(double x0, double y0, double z0, double step, Rock out) {
        return false;
    }

    /**
     * The layers along the upright line at (x, z) from {@code yLow} to {@code yHigh} (m), their faces to a tenth of a metre. Where
     * the kind changes within a layer (baked by an intrusion, or shore to sea) it begins anew. A layer that is less than a metre
     * thick along the line may be missed if the same rock lies above and below it.
     */
    default void beds(double x, double z, double yLow, double yHigh, RockBeds out) {
        beds(x, z, yLow, yHigh, 1, 0.1, out);
    }

    /**
     * The same more cheaply: a layer less than {@code least} metres thick along the line may be missed if the same rock lies above
     * and below it, and faces are found to within {@code fine} metres.
     */
    default void beds(double x, double z, double yLow, double yHigh, double least, double fine, RockBeds out) {
        out.count = 0;
        out.top = yHigh;
        if (!(yHigh > yLow)) return;
        Rock below = new Rock(), here = new Rock(), mid = new Rock();
        at(x, yLow, z, KIND, below);
        out.add(yLow, below);
        double y0 = yLow;
        while (y0 < yHigh) {
            double y1 = Math.min(yHigh, y0 + least);
            at(x, y1, z, KIND, here);
            if (here.layer != below.layer || here.kind != below.kind) {
                double lo = y0, hi = y1;
                while (hi - lo > fine) {
                    double m = 0.5 * (lo + hi);
                    at(x, m, z, KIND, mid);
                    if (mid.layer == below.layer && mid.kind == below.kind) lo = m;
                    else {
                        hi = m;
                        Rock r = here;
                        here = mid;
                        mid = r;
                    }
                }
                // (what lies right above the face, which may be another one than at the end of the step)
                out.add(hi, here);
                Rock r = below;
                below = here;
                here = r;
                y1 = hi;
            }
            y0 = y1;
        }
    }

    /** The faults whose line at some height may cross a rectangle (m), in an order that is always the same. */
    List<RockFault> faults(double x0, double z0, double x1, double z1);
}
