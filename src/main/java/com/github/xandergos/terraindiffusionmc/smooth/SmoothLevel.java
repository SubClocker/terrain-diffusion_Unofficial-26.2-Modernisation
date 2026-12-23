package com.github.xandergos.terraindiffusionmc.smooth;

import org.jspecify.annotations.Nullable;

/** Added to every level: keeps the smooth surface of the places something moves in. */
public interface SmoothLevel {
    /** The level's surface, for the level's own thread only: null when asked from another. */
    @Nullable SurfaceStore terrainDiffusion$surface();

    /** The surface if it was ever asked for; from any thread, but only to tell it of changes. */
    LevelCells terrainDiffusion$cells();
}
