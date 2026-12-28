package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;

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

    /** The rock of a world, or any other. For one thread. */
    static CaveRock of(RockField field) {
        Rock r = new Rock();
        return new CaveRock() {
            @Override
            public void at(double x, double y, double z, Point out) {
                field.at(x, y, z, RockField.KIND | RockField.FAULT, r);
                out.dissolves = r.dissolves;
                out.layer = r.layer;
                out.above = r.above;
                out.faultDistance = r.faultDistance;
            }

            @Override
            public double[] joints(double x, double z) {
                field.at(x, 0, z, RockField.JOINTS, r);
                double[] out = new double[6];
                int n = 0;
                for (int k = 0; k < r.joints && n < 2; k++) {
                    double l = Math.hypot(r.jointNormal[3 * k], r.jointNormal[3 * k + 2]);
                    if (l < 0.7) continue;   // a flat set: the beds do that already
                    out[3 * n] = r.jointNormal[3 * k] / l;
                    out[3 * n + 1] = r.jointNormal[3 * k + 2] / l;
                    out[3 * n++ + 2] = r.jointSpacing[k];
                }
                return java.util.Arrays.copyOf(out, 3 * n);
            }
        };
    }
}
