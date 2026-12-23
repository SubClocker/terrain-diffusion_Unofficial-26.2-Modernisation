package com.github.xandergos.terraindiffusionmc.village;

import net.minecraft.core.Direction;

/**
 * A riverside or harbour street: a strip along the bank whose wall stands at the water's edge, houses on its land side.
 * Its columns are counted by {@code a} along the shore and {@code k} towards the water from an origin. The line it can
 * take is known from the beginning; it is built piece by piece as the houses come.
 */
final class Quay {
    /** How it is built, by the size and wealth of the place. */
    enum Kind {
        /** A trodden path, the bank held by posts. */
        BANK,
        /** Rubble wall and gravel. */
        RUBBLE,
        /** Piles and planks. */
        TIMBER,
        /** Dressed stone with a coping, paved. */
        STONE
    }

    final int cx, cz, a0, a1, waterY, y, deep;
    /** The {@code a} of its first landing. */
    int first;
    final Direction sea, side;
    final Kind kind;
    final boolean river;
    /** A terrace on a hillside: a wall and a street without any water, see {@link Terraces}. */
    boolean land;
    /**
     * How far it has come and how it is kept, as with a square: 0 a trodden bank with posts, 1 and 2 gravel and rough stone, 3
     * paved with a few sorts of things on it, 4 and 5 what a rich harbour has; upkeep from 0, let go, to 1.
     */
    int stage;
    double upkeep = 0.7;
    /** By {@code a - a0}: the front's {@code k}, twice the level of the surface, whether the bank can carry it. */
    final int[] front, lv;
    final boolean[] ok;
    /** By {@code a - a0}: 1 + the number of the entry it was built with, 0 where it is not. */
    final short[] built;

    Quay(int cx, int cz, Direction sea, int a0, int a1, int waterY, int y, int deep, Kind kind, boolean river) {
        this.cx = cx;
        this.cz = cz;
        this.sea = sea;
        this.side = sea.getClockWise();
        this.a0 = a0;
        this.a1 = a1;
        this.waterY = waterY;
        this.y = y;
        this.deep = deep;
        this.kind = kind;
        this.river = river;
        int n = a1 - a0 + 1;
        this.front = new int[n];
        this.lv = new int[n];
        java.util.Arrays.fill(lv, 2 * y);
        this.ok = new boolean[n];
        this.built = new short[n];
    }

    int px(int a, int k) {
        return cx + sea.getStepX() * k + side.getStepX() * a;
    }

    int pz(int a, int k) {
        return cz + sea.getStepZ() * k + side.getStepZ() * a;
    }

    /** The {@code a} of a column of the world. */
    int along(double x, double z) {
        return (int) Math.floor((x - cx - 0.5) * side.getStepX() + (z - cz - 0.5) * side.getStepZ() + 0.5);
    }

    private int in(int a) {
        return Math.max(0, Math.min(front.length - 1, a - a0));
    }

    int frontAt(int a) {
        return front[in(a)];
    }

    int lvAt(int a) {
        return lv[in(a)];
    }

    /** The first air above the surface. */
    int yAt(int a) {
        return lv[in(a)] + 1 >> 1;
    }

    /** The middle of the strip, clear of what stands on its edge. */
    int mid(int a) {
        return frontAt(a) - deep / 2;
    }

    /** Whether the street stands at {@code a}. */
    boolean at(int a) {
        return a >= a0 && a <= a1 && built[a - a0] > 0;
    }

    /** Whether it could. */
    boolean could(int a) {
        return a >= a0 && a <= a1 && ok[a - a0];
    }

    int length() {
        int c = 0;
        for (short b : built) if (b > 0) c++;
        return c;
    }

    /** The built end in one direction; {@link Integer#MIN_VALUE} where nothing is built. */
    int end(int dir) {
        for (int i = dir > 0 ? a1 : a0; i >= a0 && i <= a1; i -= dir) if (at(i)) return i;
        return Integer.MIN_VALUE;
    }

    /** Outer row: water in front of it. */
    boolean edge(int a, int k) {
        return k == frontAt(a);
    }
}
