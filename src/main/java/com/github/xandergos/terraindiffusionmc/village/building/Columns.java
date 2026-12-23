package com.github.xandergos.terraindiffusionmc.village.building;

import java.util.Arrays;

/** A number per column of a plot (and a margin round it), or none: roof heights. */
final class Columns {
    private static final int M = 8, NONE = Integer.MIN_VALUE;
    private final int nx, nz;
    private final int[] v;

    Columns(int w, int d) {
        nx = w + 2 * M;
        nz = d + 2 * M;
        v = new int[nx * nz];
        Arrays.fill(v, NONE);
    }

    private int at(int x, int z) {
        x += M;
        z += M;
        return x < 0 || z < 0 || x >= nx || z >= nz ? -1 : x * nz + z;
    }

    Integer get(int x, int z) {
        int i = at(x, z);
        return i < 0 || v[i] == NONE ? null : (Integer) v[i];
    }

    int get(int x, int z, int none) {
        int i = at(x, z);
        return i < 0 || v[i] == NONE ? none : v[i];
    }

    void put(int x, int z, int n) {
        int i = at(x, z);
        if (i >= 0) v[i] = n;
    }

    /** Keeps the higher of the two. */
    void max(int x, int z, int n) {
        int i = at(x, z);
        if (i >= 0 && n > v[i]) v[i] = n;
    }
}
