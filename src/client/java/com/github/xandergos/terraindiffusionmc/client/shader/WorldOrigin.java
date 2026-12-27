package com.github.xandergos.terraindiffusionmc.client.shader;

/**
 * The place the shaders count the weather's world from (uWorldOrigin, blocks): the corner of a net {@value #STEP} blocks
 * wide that is nearest the camera.
 *
 * <p>A shader reckons in 32-bit floats, which tell only every half block apart 5 million blocks from the middle of the
 * world and every second one at 20 million. Counted from here no place near the camera is much more than a million out,
 * a sixteenth of a block. Within a million blocks of the middle the origin is the middle itself.
 *
 * <p>The clouds' own noise is counted from here too, so their shapes change where the origin does (their amount, kind and
 * place come from the weather and stay). It moves on only {@value #STAY} blocks past the line halfway, so walking to and
 * fro there changes nothing. Pure arithmetic (no Minecraft); moved on the render thread, read from any.
 */
public final class WorldOrigin {
    public static final int STEP = 1 << 21, STAY = 1 << 14;
    private static volatile int x, z;

    private WorldOrigin() {
    }

    /** One frame, the camera over block (px, pz): whether the origin has moved. */
    public static boolean follow(double px, double pz) {
        int nx = next(x, px), nz = next(z, pz);
        if (nx == x && nz == z) return false;
        x = nx;
        z = nz;
        return true;
    }

    private static int next(int now, double p) {
        return Math.abs(p - now) <= STEP / 2 + STAY ? now : (int) Math.floor(p / STEP + 0.5) * STEP;
    }

    public static int x() {
        return x;
    }

    public static int z() {
        return z;
    }

    /** A block's place from the origin, reckoned in double and rounded last. */
    public static float fromX(double worldX) {
        return (float) (worldX - x);
    }

    public static float fromZ(double worldZ) {
        return (float) (worldZ - z);
    }
}
