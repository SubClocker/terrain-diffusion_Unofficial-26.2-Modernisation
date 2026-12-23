package com.github.xandergos.terraindiffusionmc.village;

/**
 * What a site is settled for, and the point it is about (the crossing, the spring, the head of the pass), in the
 * settlement's own frame. The site choice may hand one to the planner; without one the planner looks at the ground
 * itself.
 */
record Place(Kind kind, int x, int z) {
    enum Kind {
        /** The narrow firm place where a river is crossed. */
        BRIDGE_TOWN, FORD,
        /** The tongue of land between two rivers, or a river's mouth. */
        CONFLUENCE, RIVER_MOUTH,
        /** Sheltered shore with depth of water. */
        HARBOUR, SPRING, PASS, CROSSROADS, MINE
    }

    /** Where places come from; null for a settlement without one. */
    interface Source {
        Place of(SettlementIndex.Settlement s);
    }

    static volatile Source source = s -> null;

    boolean crossing() {
        return kind == Kind.BRIDGE_TOWN || kind == Kind.FORD;
    }

    boolean harbour() {
        return kind == Kind.HARBOUR || kind == Kind.RIVER_MOUTH;
    }
}
