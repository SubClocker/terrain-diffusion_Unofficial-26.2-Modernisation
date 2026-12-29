package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * The smooth maps at the four upright edges of a box that lies in one cell of them. Between the corners of a cell a map is
 * linear in each direction, so over the box it is nowhere less than the least of the four and nowhere more than the most.
 */
final class Corners {
    private double[][] at = new double[4][0];

    /** False if the box reaches into another cell. */
    boolean set(RockWalk w, double x0, double z0, double x1, double z1, int width) {
        if (Math.floor(x0 / RockMaps.CELL) != Math.floor(x1 / RockMaps.CELL) || Math.floor(z0 / RockMaps.CELL) != Math.floor(z1 / RockMaps.CELL)) return false;
        if (at[0].length < width) at = new double[4][width];
        for (int c = 0; c < 4; c++) {
            w.x = (c & 1) == 0 ? x0 : x1;
            w.z = c < 2 ? z0 : z1;
            w.place();
            for (int i = 0; i < width; i++) at[c][i] = w.map(i);
        }
        return true;
    }

    double at(int corner, int what) {
        return at[corner][what];
    }

    double least(int what) {
        return Math.min(Math.min(at[0][what], at[1][what]), Math.min(at[2][what], at[3][what]));
    }

    double most(int what) {
        return Math.max(Math.max(at[0][what], at[1][what]), Math.max(at[2][what], at[3][what]));
    }

    /** The same for the sum of two maps. */
    double least(int a, int b) {
        return Math.min(Math.min(at[0][a] + at[0][b], at[1][a] + at[1][b]), Math.min(at[2][a] + at[2][b], at[3][a] + at[3][b]));
    }

    double most(int a, int b) {
        return Math.max(Math.max(at[0][a] + at[0][b], at[1][a] + at[1][b]), Math.max(at[2][a] + at[2][b], at[3][a] + at[3][b]));
    }

    /** Whether a map crosses one of these values somewhere in the box, or could. */
    boolean crosses(int what, double sign, double add, double... cuts) {
        double a = sign * least(what) + add, b = sign * most(what) + add, low = Math.min(a, b) - 1e-9, high = Math.max(a, b) + 1e-9;
        for (double c : cuts) if (c >= low && c <= high) return true;
        return false;
    }
}
