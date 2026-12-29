package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.List;

/**
 * The land over the caves of one cell of the river network ({@link com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork#CELL}):
 * its ground and its rivers, by seed and place alone, whatever has been made beside it. Places are blocks counted from
 * the cell's corner, heights blocks above the sea.
 */
public interface CaveGround {
    /** Blocks along a side of the cell. */
    int size();

    double metresPerBlock();

    /** World metres of the cell's corner: x and z. */
    double originX();

    double originZ();

    /** The top of the ground, blocks above the sea. */
    double top(double x, double z);

    /** Rivers, lakes and the shore: {x, z, surface} at every few blocks along them. */
    List<double[]> water();
}
