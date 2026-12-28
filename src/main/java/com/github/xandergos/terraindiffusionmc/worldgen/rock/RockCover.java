package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * The surface of the land at the time a stage began: what lies above it is younger than all that happened before. Under the
 * first stage of a pile it is a surface to which the land was worn down, with its hills.
 */
final class RockCover extends RockEvent {
    /** Room for rounding (m). */
    static final double EVEN = 1e-6;
    final int pile, stage;
    private final boolean worn;

    RockCover(RockCalendar c, int pile, int stage) {
        super(c.from[stage], stage);
        this.pile = pile;
        this.stage = stage;
        worn = stage == c.first[pile];
    }

    @Override
    int rank() {
        return 0;
    }

    @Override
    boolean reaches(Box b) {
        return true;
    }

    /** Whether all of a box lies above it (1) or below it (-1), 0 if neither is certain. {@code w} has the corners. */
    int side(Corners c, double low, double high) {
        double up = -c.most(pile * RockMaps.PILE + RockMaps.BASE, pile * RockMaps.PILE + RockMaps.RELIEF), down = -c.least(pile * RockMaps.PILE + RockMaps.BASE, pile * RockMaps.PILE + RockMaps.RELIEF);
        boolean over = low + up > EVEN, under = high + down < -EVEN;
        if (!worn) {
            up = -c.most(pile * RockMaps.PILE + RockMaps.BASE, RockMaps.TOPS + stage - 1);
            down = -c.least(pile * RockMaps.PILE + RockMaps.BASE, RockMaps.TOPS + stage - 1);
            over &= low + up > EVEN;
            under |= high + down < -EVEN;
        }
        return over ? 1 : under ? -1 : 0;
    }

    @Override
    boolean undo(RockWalk w) {
        w.place();
        double h = w.y - w.map(pile * RockMaps.PILE + RockMaps.BASE);
        if (h > w.map(pile * RockMaps.PILE + RockMaps.RELIEF) && (worn || h > w.map(RockMaps.TOPS + stage - 1))) {
            w.pile = pile;
            return true;
        }
        w.stage = stage - 1;
        return false;
    }
}
