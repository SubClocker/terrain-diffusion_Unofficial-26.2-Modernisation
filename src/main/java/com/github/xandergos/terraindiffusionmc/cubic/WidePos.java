package com.github.xandergos.terraindiffusionmc.cubic;

import net.minecraft.world.level.dimension.LevelStem;

/**
 * The packed block position of worlds that are taller than the game's 4,064 blocks.
 *
 * <p>The game packs a position into 26 + 26 + 12 bits. A planet of 1 block = 1 metre needs 25.3 + 24.3 + 14.5 bits, which only
 * fits when the three numbers are not rounded up to whole bits: {@code key = x * DX + (z + Z0) * DZ + (y + Y0)}. The parts are:
 * <ul>
 *   <li>a step to a neighbour is one addition;</li>
 *   <li>the low four bits are y inside its section, as in the game's own packing ({@code BlockPos.getFlatIndex} relies on it);</li>
 *   <li>the numbers that are no place lie around {@code Long.MAX_VALUE} and {@code Long.MIN_VALUE}, as in the game's packing,
 *       so a marker that is no place there is none here;</li>
 *   <li>a place outside the range becomes {@link #NOWHERE}, which reads as an x past the end of the world, never as another place;</li>
 *   <li>one section above and one below the light's outermost sections stay unused, so a step out of the light stays outside.</li>
 * </ul>
 *
 * <p>{@code BlockPos} belongs to no world, so the packing is one switch for the whole game: set before a server's first level is
 * made, by that server's dimensions, and taken back once the client has left the world and its server has ended.
 */
public final class WidePos {
    private WidePos() {
    }

    /** Blocks past each edge of the planet that still have a number. */
    public static final int MARGIN = 32_768;
    /** The planet of 1 block = 1 metre with its margin: 5,184 x 2,592 coarse cells of 256 pixels of 30 m. */
    public static final int NX = 5_184 * 256 * 30 + 2 * MARGIN, NZ = 2_592 * 256 * 30 + 2 * MARGIN;
    private static final int CUBES = 1_447;
    private static final int NY = CUBES * 16, Y0 = 11_136;
    private static final int X0 = NX / 2, Z0 = NZ / 2;
    private static final long DZ = NY, DX = (long) NZ * NY;
    private static final long HALF = X0 * DX;

    /** The lowest block and the number of blocks such a world may have: all but the light's section and an unused one at each end. */
    public static final int MIN_Y = 32 - Y0, HEIGHT = NY - 64, MAX_Y = MIN_Y + HEIGHT - 1;
    /** What a place outside the range packs to. */
    public static final long NOWHERE = Long.MAX_VALUE;

    /** Whether the game's packed positions are the wide ones at present. */
    public static boolean on;

    public static long pack(int x, int y, int z) {
        int xi = x + X0, yi = y + Y0, zi = z + Z0;
        if (Integer.compareUnsigned(xi, NX) >= 0 || Integer.compareUnsigned(zi, NZ) >= 0 || Integer.compareUnsigned(yi, NY) >= 0)
            return NOWHERE;
        return x * DX + zi * DZ + yi;
    }

    public static int x(long key) {
        return (int) ((key + HALF >>> 4) / ((long) CUBES * NZ)) - X0;
    }

    public static int y(long key) {
        long k = key + HALF;
        return ((int) ((k >>> 4) % CUBES) << 4 | (int) k & 15) - Y0;
    }

    public static int z(long key) {
        return (int) ((key + HALF >>> 4) / CUBES % NZ) - Z0;
    }

    /** Whether a player may be there: with 1,024 blocks to spare, so that every chunk around him still has numbers. */
    public static boolean inWorld(int x, int z) {
        return x >= 1_024 - X0 && x < X0 - 1_024 && z >= 1_024 - Z0 && z < Z0 - 1_024;
    }

    /** One step along an axis; from {@link #NOWHERE} it leads nowhere. */
    public static long step(long key, int dx, int dy, int dz) {
        return key + dx * DX + dz * DZ + dy;
    }

    /** The section of a packed place, in the packing of {@code SectionPos}. */
    public static long section(long key) {
        long q = key + HALF >>> 4, r = q / CUBES;
        int sy = (int) (q - r * CUBES) - (Y0 >> 4), x = (int) (r / NZ);
        int z = (int) (r - (long) x * NZ);
        return net.minecraft.core.SectionPos.asLong(x - X0 >> 4, sy, z - Z0 >> 4);
    }

    /** Whether a world with these dimensions needs the wide packing. */
    public static boolean needed(Iterable<LevelStem> stems) {
        for (LevelStem s : stems) {
            var t = s.type().value();
            if (t.minY() < -2_032 || t.minY() + t.height() > 2_032) return true;
        }
        return false;
    }
}
