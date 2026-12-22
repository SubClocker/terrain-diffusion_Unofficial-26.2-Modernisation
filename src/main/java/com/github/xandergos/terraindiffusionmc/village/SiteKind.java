package com.github.xandergos.terraindiffusionmc.village;

/** Why a settlement was founded where it is: the feature of the land it stands by ({@link SiteSurvey}). */
public enum SiteKind {
    /** Nothing but the land around it. */
    LAND,
    /** Where a plain meets the mountains: people of both bring their goods to market here. */
    MOUNTAIN_FOOT,
    /** The bank of a river. */
    RIVER_BANK,
    /** Where two rivers meet. */
    CONFLUENCE,
    /** Where a river comes out of a lake. */
    LAKE_OUTLET,
    /** Where a river becomes slow and deep enough for boats. */
    HEAD_OF_NAVIGATION,
    /** Where a river reaches the sea. */
    RIVER_MOUTH,
    /** A bay or a sheltered shore. */
    HARBOUR;

    /** Whether a point of a river or lake makes this place, which the river courses show. */
    public boolean byWater() {
        return this != LAND && this != MOUNTAIN_FOOT && this != HARBOUR;
    }
}
