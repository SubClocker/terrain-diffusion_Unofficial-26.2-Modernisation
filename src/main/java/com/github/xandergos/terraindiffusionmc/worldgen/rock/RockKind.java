package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * Kinds of rock a {@link RockField} answers with. More may come: a {@code switch} over them needs a default.
 *
 * <p>Cohesion and friction angle are those of the whole jointed rock mass, not of a hand sample: the five classes
 * {@link com.github.xandergos.terraindiffusionmc.worldgen.RockFaces} already shapes hillsides by. How well a kind
 * dissolves is a rank set by hand (clean limestone 1), not a measured rate.
 */
public enum RockKind {
    LIMESTONE(Group.CARBONATE, Mass.STRONG, 1f, true),
    DOLOMITE(Group.CARBONATE, Mass.STRONG, 0.5f, true),
    CHALK(Group.CARBONATE, Mass.FAIR, 0.9f, true),
    MARL(Group.CARBONATE, Mass.CLAYEY, 0.15f, true),
    GYPSUM(Group.EVAPORITE, Mass.FAIR, 1f, true),
    SALT(Group.EVAPORITE, Mass.WEAK, 1f, true),
    SANDSTONE(Group.CLASTIC, Mass.STRONG, 0f, true),
    ARKOSE(Group.CLASTIC, Mass.FAIR, 0f, true),
    CONGLOMERATE(Group.CLASTIC, Mass.STRONG, 0f, true),
    RED_BEDS(Group.CLASTIC, Mass.FAIR, 0f, true),
    SILTSTONE(Group.CLASTIC, Mass.WEAK, 0f, true),
    SHALE(Group.CLASTIC, Mass.WEAK, 0f, true),
    COAL_MEASURES(Group.CLASTIC, Mass.WEAK, 0f, true),
    MUDSTONE(Group.CLASTIC, Mass.CLAYEY, 0f, true),
    CLAY(Group.CLASTIC, Mass.CLAYEY, 0f, true),
    BASALT(Group.VOLCANIC, Mass.MASSIVE, 0f, true),
    ANDESITE(Group.VOLCANIC, Mass.STRONG, 0f, true),
    RHYOLITE(Group.VOLCANIC, Mass.STRONG, 0f, true),
    TUFF(Group.VOLCANIC, Mass.WEAK, 0f, true),
    VOLCANIC_BRECCIA(Group.VOLCANIC, Mass.FAIR, 0f, true),
    GRANITE(Group.PLUTONIC, Mass.MASSIVE, 0f, false),
    GRANODIORITE(Group.PLUTONIC, Mass.MASSIVE, 0f, false),
    DIORITE(Group.PLUTONIC, Mass.MASSIVE, 0f, false),
    GABBRO(Group.PLUTONIC, Mass.MASSIVE, 0f, false),
    /** Dykes and sills. */
    DOLERITE(Group.PLUTONIC, Mass.MASSIVE, 0f, false),
    KIMBERLITE(Group.PLUTONIC, Mass.FAIR, 0f, false),
    SLATE(Group.METAMORPHIC, Mass.FAIR, 0f, true),
    SCHIST(Group.METAMORPHIC, Mass.FAIR, 0f, true),
    GNEISS(Group.METAMORPHIC, Mass.MASSIVE, 0f, true),
    QUARTZITE(Group.METAMORPHIC, Mass.MASSIVE, 0f, true),
    MARBLE(Group.METAMORPHIC, Mass.STRONG, 0.8f, true),
    /** Baked by an intrusion. */
    HORNFELS(Group.METAMORPHIC, Mass.MASSIVE, 0f, false),
    /** Crushed rock along a fault. */
    FAULT_ROCK(Group.METAMORPHIC, Mass.CLAYEY, 0f, false);

    /** What world maps of the rock at the surface tell apart. */
    public enum Group { CLASTIC, CARBONATE, EVAPORITE, VOLCANIC, PLUTONIC, METAMORPHIC }

    /** Strength of a rock mass: cohesion (kPa), friction angle (degrees), resistance to weathering (-1..1). */
    public enum Mass {
        MASSIVE(900, 40, 1f), STRONG(450, 37, 0.7f), FAIR(140, 32, 0f), WEAK(45, 27, -0.7f), CLAYEY(25, 24, -1f);

        public final float cohesion, friction, hard;

        Mass(float cohesion, float friction, float hard) {
            this.cohesion = cohesion;
            this.friction = friction;
            this.hard = hard;
        }
    }

    public final Group group;
    public final Mass mass;
    /** How well it dissolves in rain and soil water: 0 not at all .. 1 as clean limestone. */
    public final float dissolves;
    /** Whether it has layers (beds, flows or foliation) along which it parts. */
    public final boolean layered;

    RockKind(Group group, Mass mass, float dissolves, boolean layered) {
        this.group = group;
        this.mass = mass;
        this.dissolves = dissolves;
        this.layered = layered;
    }

    private static final RockKind[] KINDS = values();

    /** The kind with this {@link #ordinal()}. */
    public static RockKind of(int ordinal) {
        return KINDS[ordinal];
    }
}
