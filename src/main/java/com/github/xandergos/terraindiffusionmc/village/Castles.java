package com.github.xandergos.terraindiffusionmc.village;

/** Castles: what one is and where it stands. (The list and the search for the ground come with the search for sites.) */
public final class Castles {
    /** How the ground lies. WATER: a low rise in a river bend, at a meeting of rivers or on an islet, with water on most sides. */
    public enum Place { SPUR, HILLTOP, RIDGE, CRAG, WATER }

    /** What it was built to watch. */
    public enum Watch { TOWN, ROAD, CROSSING, MEETING, HARBOUR, PASS }

    /** Who holds it; NOBODY: a ruin. */
    public enum Holder { TOWN, PILLAGERS, NOBODY }

    /**
     * A castle of the list.
     *
     * @param size   0 watch tower with a yard, 1 small, 2 middle, 3 large
     * @param wealth 0..1
     * @param town   the settlement that runs it; for the others the nearest one, whose style it has
     */
    public record Castle(long id, int x, int z, int size, double wealth, Holder holder, SettlementIndex.Placed town, long seed) {
    }

    /**
     * A castle where it stands. Directions are angles in radians from +X (east) towards +Z (south).
     *
     * @param x      the point most worth holding, with {@code z}; {@code y} its ground
     * @param size   what stands there now, at most {@code most}, the largest size the ground carries
     * @param radius blocks round (x, z) within which everything of it lies, its path too
     * @param facing towards what it watches
     * @param neck   the side from which one can come on level ground
     * @param over   blocks above the mean ground round it
     * @param road   where its path has to end
     */
    public record Site(Castle of, Place place, Watch watch, int x, int z, int y, int size, int most, int radius, Monasteries.Ground ground, float facing, float neck, int over, float weather,
                       Monasteries.Water water, int waterX, int waterZ, int waterY, int watchX, int watchZ, Monasteries.Road road, float meanTemp, float humidity, int settlement) {
    }

    private Castles() {
    }
}
