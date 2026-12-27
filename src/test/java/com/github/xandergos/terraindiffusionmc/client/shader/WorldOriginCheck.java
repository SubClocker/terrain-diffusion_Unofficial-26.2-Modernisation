package com.github.xandergos.terraindiffusionmc.client.shader;

/**
 * The origin the shaders count from: the middle of the world up to a million blocks out, never much more than that from the
 * camera, still while one walks to and fro over a line, and places counted from it true to a sixteenth of a block.
 * Exit 1 if not.
 */
public final class WorldOriginCheck {
    private static int bad;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "WRONG ") + what);
        if (!ok) bad++;
    }

    public static void main(String[] args) {
        java.util.Random r = new java.util.Random(4);
        boolean still = true;
        for (int i = 0; i < 100_000; i++) still &= !WorldOrigin.follow((r.nextDouble() - 0.5) * WorldOrigin.STEP, (r.nextDouble() - 0.5) * WorldOrigin.STEP);
        check(still && WorldOrigin.x() == 0 && WorldOrigin.z() == 0, "up to " + WorldOrigin.STEP / 2 + " blocks out the origin is the middle");

        double far = 0;
        boolean whole = true;
        for (int i = 0; i < 100_000; i++) {
            double x = (r.nextDouble() - 0.5) * 4e7, z = (r.nextDouble() - 0.5) * 4e7;
            WorldOrigin.follow(x, z);
            far = Math.max(far, Math.max(Math.abs(x - WorldOrigin.x()), Math.abs(z - WorldOrigin.z())));
            whole &= WorldOrigin.x() % WorldOrigin.STEP == 0 && (int) (float) WorldOrigin.x() == WorldOrigin.x() && (int) (float) WorldOrigin.z() == WorldOrigin.z();
        }
        check(far <= WorldOrigin.STEP / 2.0 + WorldOrigin.STAY, "20 million blocks out the camera is at most " + Math.round(far) + " blocks from it");
        check(whole, "it is a whole step, exact as a float");

        int moves = 0;
        WorldOrigin.follow(0, 0);
        for (int i = 0; i < 1000; i++) if (WorldOrigin.follow(WorldOrigin.STEP * 0.5 + 8000 * Math.sin(i * 0.1), 0)) moves++;
        check(moves == 0, "to and fro over the line halfway: moved " + moves + " times");
        for (double x = 0; x < 5e6; x += 100) if (WorldOrigin.follow(x, 0)) moves++;
        check(moves == 2, "from the middle to 5.0 million: moved " + moves + " times");

        // a point 300 blocks from the camera: as the shader had it before (camera and point as floats), and as it has it now
        for (double at : new double[]{0, 435_000, 1_871_240, 5_000_000, 19_900_000}) {
            WorldOrigin.follow(at, 0);
            double before = 0, now = 0;
            for (int i = 0; i < 100_000; i++) {
                double camera = at + r.nextDouble() * 16, scene = (r.nextDouble() - 0.5) * 600, fract = camera - Math.floor(camera), p = camera + (float) scene;
                before = Math.max(before, Math.abs((float) Math.floor(camera) + ((float) fract + (float) scene) - p));
                now = Math.max(now, Math.abs((double) ((float) ((int) Math.floor(camera) - WorldOrigin.x()) + ((float) fract + (float) scene)) + WorldOrigin.x() - p));
            }
            check(now <= 0.07 && (at > 1e6 || now == before), String.format(java.util.Locale.ROOT, "%.0f blocks out a point is off by up to %.4f blocks, was %.4f", at, now, before));
        }
        // what the mod itself hands to the shaders: a place up to 300 blocks from the camera, on both axes
        double handed = 0;
        for (int i = 0; i < 100_000; i++) {
            double cx = (r.nextDouble() - 0.5) * 4e7, cz = (r.nextDouble() - 0.5) * 4e7, x = cx + (r.nextDouble() - 0.5) * 600, z = cz + (r.nextDouble() - 0.5) * 600;
            WorldOrigin.follow(cx, cz);
            handed = Math.max(handed, Math.max(Math.abs((double) WorldOrigin.fromX(x) + WorldOrigin.x() - x), Math.abs((double) WorldOrigin.fromZ(z) + WorldOrigin.z() - z)));
        }
        check(handed <= 0.07, String.format(java.util.Locale.ROOT, "a place handed to the shaders is off by up to %.4f blocks, 20 million blocks out as well", handed));
        if (bad > 0) System.exit(1);
    }
}
