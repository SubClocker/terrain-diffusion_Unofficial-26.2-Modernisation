package com.github.xandergos.terraindiffusionmc.worldgen.cave;

/**
 * What the cave engine asks of the rock: the questions of the world's rock model, no more of them than it needs, so that it
 * runs on planted rock as well. Places are world metres, y above sea level. An answer depends on the place alone.
 */
public interface CaveRock {
    /** The rock at one point, written into by {@link #at}; one per thread. */
    final class Point {
        /** How well it dissolves: 0 not at all .. 1 clean limestone. */
        public float dissolves;
        /** Number of the layer, the same wherever it goes on. */
        public int layer;
        /** Metres above the base of the layer; NaN in rock without beds. */
        public float above;
        /** Distance (m) to the nearest fault, infinite if there is none near. */
        public float faultDistance;
    }

    void at(double x, double y, double z, Point out);

    /** Normals (level, x and z) of up to two sets of steep joints about a place, and the distance (m) between their joints: 3 numbers a set. */
    double[] joints(double x, double z);
}
