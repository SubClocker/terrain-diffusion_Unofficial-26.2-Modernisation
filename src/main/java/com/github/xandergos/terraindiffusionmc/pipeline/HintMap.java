package com.github.xandergos.terraindiffusionmc.pipeline;

/**
 * The synthetic hint map the coarse model is conditioned on: five channels per coarse cell
 * ({@code [elev_sqrt, temp, temp_std, precip, precip_std]}), for columns {@code x1..x2} and rows {@code y1..y2}.
 */
public interface HintMap {
    float[][][] sample(int x1, int y1, int x2, int y2);
}
