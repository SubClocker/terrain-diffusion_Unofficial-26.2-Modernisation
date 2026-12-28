package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * The surface of the land at the time a stage began: what lies above it is younger than all that happened before. Under the
 * first stage of a pile it is a surface to which the land was worn down, with its hills.
 */
final class RockCover extends RockEvent {
    private final int pile, stage;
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
