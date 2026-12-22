package com.github.xandergos.terraindiffusionmc.village;

import net.minecraft.core.Direction;

/**
 * A walled waterfront: a paved strip along a shore or river bank whose front stands in straight pieces on the bed. Its
 * columns are counted by {@code a} along the shore and {@code k} towards the water from an origin.
 */
final class Quay {
    /** How it is built, by the wealth of the place. */
    enum Kind {
        /** The bank held by posts. */
        BANK,
        /** Piles and planks. */
        TIMBER,
        /** Dressed stone with a coping. */
        STONE
    }

    final int cx, cz, a0, a1, waterY, y, deep;
    final Direction sea, side;
    final Kind kind;
    final boolean river;
    /** By {@code a - a0}: the front's {@code k}, and whether the quay is built there. */
    final int[] front;
    final boolean[] ok;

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
        this.front = new int[a1 - a0 + 1];
        this.ok = new boolean[a1 - a0 + 1];
    }

    int px(int a, int k) {
        return cx + sea.getStepX() * k + side.getStepX() * a;
    }

    int pz(int a, int k) {
        return cz + sea.getStepZ() * k + side.getStepZ() * a;
    }

    int frontAt(int a) {
        return front[Math.max(0, Math.min(front.length - 1, a - a0))];
    }

    boolean at(int a) {
        return a >= a0 && a <= a1 && ok[a - a0];
    }

    /** Outer row of the strip: water in front of it, or the quay's end. */
    boolean edge(int a, int k) {
        return k == frontAt(a) || !at(a - 1) || !at(a + 1) || k > frontAt(a - 1) || k > frontAt(a + 1);
    }
}
