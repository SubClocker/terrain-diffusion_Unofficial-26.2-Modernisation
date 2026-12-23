package com.github.xandergos.terraindiffusionmc.smooth;

/** Added to every block state: keeps what {@link SmoothRules} found out about it. */
public interface SmoothState {
    int terrainDiffusion$smooth();

    void terrainDiffusion$smooth(int known);
}
