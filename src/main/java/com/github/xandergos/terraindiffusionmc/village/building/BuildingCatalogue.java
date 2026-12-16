package com.github.xandergos.terraindiffusionmc.village.building;

import java.util.EnumMap;
import java.util.Map;

/**
 * The design of every {@link BuildingType}. Each type starts with the {@link PlaceholderDesigns placeholder} (simple
 * timber-and-stone boxes with the right footprint, door to the street, beds and job-site blocks); real designs replace
 * them with {@link #register}, e.g. from a static initialiser of the class that holds them, called from
 * {@link #registerDefaults()}.
 */
public final class BuildingCatalogue {
    private static final Map<BuildingType, BuildingDesign> DESIGNS = new EnumMap<>(BuildingType.class);

    static {
        for (BuildingType t : BuildingType.values()) DESIGNS.put(t, PlaceholderDesigns.INSTANCE);
        registerDefaults();
    }

    private BuildingCatalogue() {
    }

    /** Hook for the real designs: register them here so they load with the catalogue. */
    private static void registerDefaults() {
        Dwellings.register();
        Churches.register();
        Works.register();
    }

    /** Replaces the design of a type. */
    public static synchronized void register(BuildingType type, BuildingDesign design) {
        DESIGNS.put(type, design);
    }

    public static BuildingDesign design(BuildingType type) {
        return DESIGNS.get(type);
    }

    /** Draws one building (the parts in the chunk being generated). Returns the beds drawn. */
    public static int build(BuildingSite site, com.github.xandergos.terraindiffusionmc.village.BlockSink sink) {
        BuildingCanvas canvas = new BuildingCanvas(site, sink);
        design(site.type()).build(site, canvas);
        return canvas.beds();
    }
}
