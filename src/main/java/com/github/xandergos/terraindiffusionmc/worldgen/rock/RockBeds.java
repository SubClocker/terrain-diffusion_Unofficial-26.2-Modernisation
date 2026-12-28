package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import java.util.Arrays;

/**
 * The layers met along an upright line, from bottom to top ({@link RockField#beds}). The caller makes it and uses it again and
 * again; one per thread. A layer that a fold or a fault brings across the line twice is there twice.
 */
public final class RockBeds {
    /** How many there are; the arrays may be longer. */
    public int count;
    /** Height (m above sea level) of the lower face of each; the first one's is where the line begins. */
    public double[] from = new double[32];
    public RockKind[] kind = new RockKind[32];
    /** As in {@link Rock}. */
    public int[] layer = new int[32];
    public float[] hard = new float[32], dissolves = new float[32];
    /** At the lower face of each: metres over the base of its layer, and that layer's thickness, as in {@link Rock}; NaN in rock without beds. */
    public float[] above = new float[32], thick = new float[32];
    /** Height (m) of the end of the line, the upper face of the last one. */
    public double top;

    /** Upper face (m) of layer i. */
    public double to(int i) {
        return i + 1 < count ? from[i + 1] : top;
    }

    /** One more on top. */
    public void add(double from, Rock of) {
        if (count == this.from.length) {
            int n = 2 * count;
            this.from = Arrays.copyOf(this.from, n);
            kind = Arrays.copyOf(kind, n);
            layer = Arrays.copyOf(layer, n);
            hard = Arrays.copyOf(hard, n);
            dissolves = Arrays.copyOf(dissolves, n);
            above = Arrays.copyOf(above, n);
            thick = Arrays.copyOf(thick, n);
        }
        this.from[count] = from;
        kind[count] = of.kind;
        layer[count] = of.layer;
        hard[count] = of.hard;
        dissolves[count] = of.dissolves;
        above[count] = of.above;
        thick[count++] = of.thick;
    }
}
