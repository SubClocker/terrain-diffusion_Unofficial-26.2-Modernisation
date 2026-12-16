package com.github.xandergos.terraindiffusionmc.village.building;

/**
 * The look of one building type. Implementations draw the whole building every time they are called (once per chunk
 * the footprint touches); the canvas keeps only the blocks of the chunk being generated, so a design must be a pure
 * function of its {@link BuildingSite} (use {@link BuildingSite#seed()} for every random choice, never world state).
 *
 * <p>Register designs with {@link BuildingCatalogue#register}. Draw beds with {@link BuildingCanvas#bed} (each bed
 * gets a villager) and job-site blocks with {@link BuildingCanvas#workstation} (a villager with that profession
 * where the building has no beds of its own).
 */
@FunctionalInterface
public interface BuildingDesign {
    void build(BuildingSite site, BuildingCanvas canvas);
}
