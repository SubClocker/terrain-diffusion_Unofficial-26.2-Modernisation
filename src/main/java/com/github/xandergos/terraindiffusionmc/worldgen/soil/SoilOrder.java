package com.github.xandergos.terraindiffusionmc.worldgen.soil;

/**
 * Soil orders (World Reference Base names) drawn in the ground of soil-version worlds, with the
 * nominal regolith thickness of their climate zone (metres, before slope, hollow and rock factors)
 * and a 0..1 fertility used by farming.
 */
public enum SoilOrder {
    /** No soil profile: the biome keeps its own layers (sea floors, beaches, dunes, ice, bare rock country). */
    NONE(0f, 0f, false),
    /** Laterite: deep red tropical weathering mantle with a mottled and a pallid zone. */
    FERRALSOL(20f, 0.30f, false),
    /** Red-yellow clay-enriched subtropical soil over saprolite. */
    ACRISOL(8f, 0.40f, false),
    /** Black swelling clay with clay streaks (slickensides). */
    VERTISOL(4f, 0.65f, false),
    /** Bleached E over a dark Bh and rusty Bs, over glacial till. */
    PODZOL(3f, 0.25f, false),
    /** Brown forest soil. */
    CAMBISOL(3f, 0.70f, false),
    /** Red clay on limestone (Mediterranean). */
    TERRA_ROSSA(1.5f, 0.55f, false),
    /** Thin dark soil straight on limestone. */
    RENDZINA(0.8f, 0.50f, false),
    /** Thick black prairie topsoil over pale loess. */
    CHERNOZEM(8f, 0.95f, false),
    /** Chestnut steppe soil with lime nodules over loess. */
    KASTANOZEM(5f, 0.75f, true),
    /** Desert soil with a calcrete (caliche) layer over alluvium. */
    CALCISOL(2f, 0.35f, true),
    /** Waterlogged grey-blue clay with rust mottles. */
    GLEYSOL(4f, 0.50f, false),
    /** Peat. */
    HISTOSOL(4f, 0.40f, false),
    /** Permafrost with ice lenses and ice wedges under a thin active layer. */
    CRYOSOL(2f, 0.10f, false),
    /** Dark volcanic-ash soil over tephra beds. */
    ANDOSOL(4f, 0.85f, false),
    /** Layered river alluvium. */
    FLUVISOL(16f, 0.90f, false),
    /** Thin stony soil on rock. */
    LEPTOSOL(0.5f, 0.20f, false);

    /** Nominal regolith thickness of the zone, metres. */
    public final float zoneMetres;
    public final float fertility;
    public final boolean arid;

    SoilOrder(float zoneMetres, float fertility, boolean arid) {
        this.zoneMetres = zoneMetres;
        this.fertility = fertility;
        this.arid = arid;
    }
}
