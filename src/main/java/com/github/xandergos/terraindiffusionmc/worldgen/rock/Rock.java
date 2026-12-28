package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * What a {@link RockField} says about one point. The caller makes it, keeps it and reads it; one per thread. Only the parts
 * asked for ({@link RockField#KIND} ...) are written, the others keep what they held.
 *
 * <p>Directions are unit vectors in the world's axes: x east, y up, z south.
 */
public final class Rock {
    // ---- KIND
    public RockKind kind;
    /**
     * Number of the layer or body of rock: the same wherever that layer goes on, across folds and faults. Two layers of the
     * same kind have two numbers.
     */
    public int layer;
    /** When it was laid down, or cooled, or was last strongly heated (million years ago); NaN if not known. */
    public float age;
    /** Resistance to weathering, -1 (clay) .. 1 (massive rock). Near {@link RockKind.Mass#hard}, but the layer's own. */
    public float hard;
    /** How well it dissolves, 0 .. 1 (clean limestone). */
    public float dissolves;
    /** Metres above the base of its layer, measured across it, and the layer's thickness (m); NaN in rock without beds. */
    public float above, thick;

    // ---- PLANE
    /**
     * Whether the rock parts along a plane here. If not (granite), the normal is straight up and means nothing.
     */
    public boolean layered;
    /** Normal of the layers, towards the younger side: up, but down where a fold has turned the layers over. */
    public float nx, ny = 1f, nz;

    // ---- JOINTS
    /** Sets of joints, 0 to 3 (the parting along the layers is not one of them). */
    public int joints;
    /** Normal of set i at 3 i, 3 i + 1, 3 i + 2, and the mean distance (m) between its joints. */
    public final float[] jointNormal = new float[9], jointSpacing = new float[3];
    /**
     * Where the nearest joint of set i is: this many metres from the point along the set's normal, less than 0 if it lies
     * behind; infinite if there is none within 200 m. Joints may bend slowly, so its normal there can be a little different.
     */
    public final float[] jointDistance = new float[3];
    /** Which joint that is: the same number all along it, another one for every other joint of its set. */
    public final int[] jointNumber = new int[3];
    /** How far (m) it runs before it ends, roughly; infinite if it has no end. */
    public final float[] jointLength = new float[3];

    // ---- FAULT
    /** The nearest fault, or null if none is within {@link RockField#FAULT_REACH}. */
    public RockFault fault;
    /** Distance (m) to it, across its plane; infinite if none. */
    public float faultDistance = Float.POSITIVE_INFINITY;
    /** How broken the rock is by faults: 0 whole .. 1 crushed. */
    public float broken;

    /** Dip of the layers (degrees): 0 flat .. 90 upright. */
    public double dip() {
        return Math.toDegrees(Math.acos(Math.min(1.0, Math.abs(ny))));
    }

    /** Whether the older side is on top. */
    public boolean overturned() {
        return ny < 0f;
    }

    /** Where the layers dip to (degrees clockwise from north); 0 where they lie flat. */
    public double dipDirection() {
        if (nx == 0f && nz == 0f) return 0;
        double up = ny < 0f ? -1 : 1, d = Math.toDegrees(Math.atan2(up * nx, -up * nz));
        return d < 0 ? d + 360 : d;
    }
}
