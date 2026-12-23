package com.github.xandergos.terraindiffusionmc.village;

/**
 * What the people of a settlement mainly live from. It decides where the settlement can be ({@link SiteClimate},
 * {@link HarbourSites}) and is carried in the listing ({@link SettlementIndex.Settlement#livelihood}), so that its
 * buildings and its land can follow: boats, fish racks and boat sheds, or hay meadows and sheep, instead of wheat.
 */
public enum Livelihood {
    /** Fields of grain and roots, with some stock. */
    FARMING,
    /** Sheep, cattle or reindeer on grass and hay, where grain does not ripen. */
    HERDING,
    /** The sea: fish, seals and birds, from a landing place on a cold coast. */
    FISHING,
    /** Trade by sea, fishing and the fields behind the town together, on coasts where grain ripens. */
    HARBOUR;

    /** Whether the settlement stands at a landing place on the shore. */
    public boolean bySea() {
        return this == FISHING || this == HARBOUR;
    }
}
