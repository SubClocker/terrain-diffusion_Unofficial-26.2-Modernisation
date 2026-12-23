package com.github.xandergos.terraindiffusionmc.far;

/**
 * What the distant view must know of a world to put land where the game puts it: everything else about far land is in
 * metres and in the terrain model's own points (one every {@link #metresPerPixel}).
 */
public interface FarWorld {
    /** Metres along the ground in one block. */
    double metresPerBlock();

    /** Height of the top of the ground, in blocks over the sea's level, that stands so many metres over the sea; below it where the sea's bed is. */
    double blocksOverSea(double metres);

    /** Height of the surface of a lake or river, in blocks over the sea's level, that stands so many whole metres over the sea: where its blocks of water end. */
    double waterOverSea(int metres);

    /** The sea's own surface: a block of water seen from above is a ninth short of its full height. */
    double SEA = -1.0 / 9;

    /** Metres along the ground between two points of the terrain model. */
    default double metresPerPixel() {
        return com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig.nativeResolution();
    }

    /** Blocks along the ground between two points of the terrain model. */
    default double blocksPerPixel() {
        return metresPerPixel() / metresPerBlock();
    }
}
