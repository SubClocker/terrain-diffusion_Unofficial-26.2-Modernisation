package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * Family of colours of a series of beds, the same all over a world: beds of one time were laid down under one climate and
 * one state of the sea.
 */
public enum RockTone {
    /** Drought: iron rusts, red and brown. */
    RED,
    /** Low sea: sand of coasts and rivers, buff. */
    BUFF,
    /** High sea: mud without air, grey. */
    GREY;

    /** That of a layer, by its number ({@link Rock#layer}); GREY for all that is no bed. */
    static RockTone of(RockCalendar c, int layer) {
        int q;
        if (layer < 0 || layer >= 1000 + c.stages * 1024) return GREY;
        // (what filled a hollow after a stage is numbered from 1000 on, by that stage)
        if (layer >= 1000) q = layer - 1000 >> 10;
        else if (layer < c.firstBed[c.stages]) for (q = 0; layer >= c.firstBed[q + 1]; ) q++;
        else return GREY;
        if (c.dry[q]) return RED;
        double sea = 0;
        for (int b = c.firstBed[q]; b < c.firstBed[q + 1]; b++) sea += c.sea[b];
        return sea > 0 ? GREY : BUFF;
    }
}
