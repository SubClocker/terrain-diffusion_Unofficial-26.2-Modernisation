package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/** A fault: a surface along which the rock on one side has moved. Unchanging; any thread may ask it. */
public interface RockFault {
    enum Kind { NORMAL, THRUST, STRIKE_SLIP }

    Kind kind();

    /** The largest movement along it (m); it dies out towards its ends. */
    double slip();

    /** When it moved last (million years ago). */
    double age();

    /** Distance (m) of a point from its plane, positive in the block above it (the hanging wall). Not bounded by its ends. */
    double distance(double x, double y, double z);

    /** Normal of its plane near a point, towards the hanging wall, into {@code out} (x east, y up, z south). */
    void normal(double x, double y, double z, double[] out);

    /** Its line at height y (m) from end to end: x, z, x, z ... (m); empty if it does not reach there. */
    double[] trace(double y);
}
