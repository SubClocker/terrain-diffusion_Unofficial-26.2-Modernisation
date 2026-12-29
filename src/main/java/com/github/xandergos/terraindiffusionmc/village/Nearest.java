package com.github.xandergos.terraindiffusionmc.village;

import java.util.Arrays;

/**
 * Cells by what the way to them costs, the cheapest first: a {@link java.util.PriorityQueue} without an object for each.
 * Of cells that cost the same it hands out the same one first as that one does, and which one is first can be seen in the
 * ways that are found.
 */
final class Nearest {
    private long[] cost = new long[64];
    private int[] cell = new int[64];
    private int n;
    /** What the way to the cell handed out last costs. */
    long at;

    boolean isEmpty() {
        return n == 0;
    }

    void add(long c, int i) {
        if (n == cost.length) {
            cost = Arrays.copyOf(cost, 2 * n);
            cell = Arrays.copyOf(cell, 2 * n);
        }
        int k = n++;
        while (k > 0) {
            int up = k - 1 >>> 1;
            if (c >= cost[up]) break;
            cost[k] = cost[up];
            cell[k] = cell[up];
            k = up;
        }
        cost[k] = c;
        cell[k] = i;
    }

    /** Takes out the cheapest cell; {@link #at} says what it costs. */
    int poll() {
        int first = cell[0], i = cell[--n], k = 0;
        at = cost[0];
        long c = cost[n];
        while (k < n >>> 1) {
            int e = 2 * k + 1;
            if (e + 1 < n && cost[e] > cost[e + 1]) e++;
            if (c <= cost[e]) break;
            cost[k] = cost[e];
            cell[k] = cell[e];
            k = e;
        }
        cost[k] = c;
        cell[k] = i;
        return first;
    }

    /** Lets go of everything, the room it took included. */
    void clear() {
        n = 0;
        cost = new long[64];
        cell = new int[64];
    }
}
