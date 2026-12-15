package com.github.xandergos.terraindiffusionmc.worldgen.disturbance;

/**
 * The prevailing storm wind used by the disturbance field (fire ellipses, windthrow gaps and the lee slopes
 * that load avalanche paths): from the west (blowing towards +X, as the dunes) turned by a smooth bend of up
 * to about 35 degrees over some 20 km. The single place to swap in a climate model's wind later (that would
 * change generated blocks, so only under a new disturbance version).
 */
public final class WindField {
    private static final long SALT = 0x57A1D;

    private WindField() {
    }

    /** Direction the wind blows towards at (x, z), radians from +X towards +Z. */
    public static double dirAt(long seed, double x, double z) {
        double n = DHash.noise(seed, SALT, x, z, 5300) * 0.7 + DHash.noise(seed, SALT + 1, x, z, 2100) * 0.3;
        return 0.61 * n;
    }
}
