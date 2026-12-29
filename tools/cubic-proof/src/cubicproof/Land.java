package cubicproof;

/** The test land: strips of 1,024 blocks along x, repeated for ever: plain at 0, summit at 8,000, open pit and cave at -10,000. */
public final class Land {
    public static final int SEA = 0, TOP = 1, PIT = 2, CAVE = 3;
    public static final int[] BASE = {0, 8_000, -10_000, -10_000};

    public static int strip(int x) {
        return Math.floorMod(x + 512 >> 10, 4);
    }

    /** The first free block above the ground, near the middle of a strip level, farther out hilly. */
    public static int floor(int x, int z, int strip) {
        int dx = Math.floorMod(x + 512, 1024) - 512, dz = Math.floorMod(z + 512, 1024) - 512;
        double r = Math.max(0, Math.hypot(dx, dz) - 24) / 40;
        double h = 5 * Math.min(r, 1.5) * (Math.sin(dx / 9.0) + Math.cos(dz / 11.0));
        return BASE[strip] + (int) Math.round(strip == TOP ? h - 14 * r : h);
    }
}
