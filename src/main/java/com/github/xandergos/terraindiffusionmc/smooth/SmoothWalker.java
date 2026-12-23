package com.github.xandergos.terraindiffusionmc.smooth;

import org.jspecify.annotations.Nullable;

/** Every entity: it remembers the smooth ground around it, so that not every move has to gather it again. */
public interface SmoothWalker {
    @Nullable SurfaceCollider terrainDiffusion$ground();

    void terrainDiffusion$ground(@Nullable SurfaceCollider ground);
}
