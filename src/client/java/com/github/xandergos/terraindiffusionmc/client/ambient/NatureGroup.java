package com.github.xandergos.terraindiffusionmc.client.ambient;

/** What sounds in the land around: what the scanner tells apart, with what is heard of it at most and how far. No game classes. */
public enum NatureGroup {
    BROAD(Family.LEAVES, 28), ASPEN(Family.LEAVES, 28), NEEDLE(Family.LEAVES, 28), PALM(Family.LEAVES, 24), BAMBOO(Family.LEAVES, 22), TWIG(Family.LEAVES, 22),
    SHORT(Family.GRASS, 12), TALL(Family.GRASS, 14), DRY(Family.GRASS, 16), REED(Family.GRASS, 18), CROP(Family.GRASS, 16),
    SAND(Family.SAND, 22), SNOW(Family.SAND, 18),
    RIVER(Family.WATER, 48), FALL(Family.WATER, 64), BOULDER(Family.WATER, 28),
    /** Dry leaves on the ground: only events. */
    LITTER(Family.LEAVES, 12),
    WHISTLE(Family.WHISTLE, 12), HUM(Family.WHISTLE, 10), AIR(Family.AIR, 0), EAR(Family.WIND, 0);

    /** The groups the scanner fills. */
    public static final int SCANNED = LITTER.ordinal() + 1;

    /** Sounds that share a volume and a number of places at once. */
    public enum Family {
        LEAVES(3, true, 0), GRASS(2, true, 0), SAND(1, true, 0), WATER(3, false, 0), WHISTLE(1, true, 0), AIR(1, true, 0), WIND(1, true, 0);

        public final int most;
        /** The balance between the families: dB on top of what {@link NatureMix#gain} gives; one number for each. */
        public final float level;
        /** Heard with the weather's volume, else with that of the surroundings. */
        public final boolean weather;

        Family(int most, boolean weather, float level) {
            this.most = most;
            this.weather = weather;
            this.level = level;
        }
    }

    public final Family family;
    /** Not looked for beyond this (blocks). */
    public final float reach;

    NatureGroup(Family family, float reach) {
        this.family = family;
        this.reach = reach;
    }
}
