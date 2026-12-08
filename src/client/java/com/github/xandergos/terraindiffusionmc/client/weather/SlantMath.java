package com.github.xandergos.terraindiffusionmc.client.weather;

/**
 * The geometry of rain and snow slanted by the wind (#67), free of Minecraft classes so it can be checked on its own.
 *
 * <p>A slant {@code (sx, sz)} is horizontal blocks per block of fall, pointing downwind: the wind over the fall speed,
 * so the world scale cancels. A column through the cell {@code (x, z)} is the line
 * {@code P(y) = (x + 0.5, z + 0.5) - s * (y - camY)}: it stands on its cell at the camera's eye height and leans upwind
 * as it rises. Rain is drawn on that line only where it is above the heightmap of the cell it passes through, which is
 * vanilla's rule (rain above the MOTION_BLOCKING height of its own column) applied along the slanted line: never inside
 * buildings or under eaves, and a rain shadow of about wall height times the slant in the lee of walls.
 */
public final class SlantMath {
    private SlantMath() {
    }

    /** The MOTION_BLOCKING heightmap: the first free y of a column (vanilla's {@code Level.getHeight}). */
    @FunctionalInterface
    public interface Heights {
        int at(int x, int z);
    }

    /** Slant magnitude for a wind of {@code wind} m/s on drops falling at {@code fall} m/s, softly capped at {@code max}. */
    public static double slant(double wind, double fall, double max) {
        if (wind <= 0.0) return 0.0;
        return max * Math.tanh(wind / fall / max);
    }

    /** A steady per-column hash in [-1, 1] that breaks the slanted sheet up a little. */
    public static double jitter(int x, int z) {
        int h = x * 0x27d4eb2d ^ z * 0x165667b1;
        h ^= h >>> 15;
        h *= 0x2c1b3c6d;
        h ^= h >>> 12;
        return ((h & 0xffff) / 32767.5) - 1.0;
    }

    private static int fl(double v) {
        return (int) Math.floor(v);
    }

    /** Height step of the marches: at most half a block sideways per step, so lines do not cut corners. */
    private static double step(double sx, double sz) {
        return 0.5 / Math.max(1.0, Math.abs(sx) + Math.abs(sz));
    }

    /**
     * The lowest y the column of cell {@code (x, z)} is drawn down to, between {@code lowest} and {@code top}
     * (both as vanilla has them: {@code floor(camY) - r} and the top of the column); {@code top} means the column is
     * empty. With no slant this is exactly vanilla's {@code max(lowest, H(x, z))}.
     */
    public static int clipBottom(Heights hs, int x, int z, int top, int lowest, double camY, double sx, double sz) {
        if (sx == 0.0 && sz == 0.0) return Math.min(top, Math.max(lowest, hs.at(x, z)));
        double cx = x + 0.5, cz = z + 0.5;
        if (hs.at(fl(cx - sx * (top - camY)), fl(cz - sz * (top - camY))) > top) return top;
        double dy = step(sx, sz);
        double yPrev = top;
        int pcx = fl(cx - sx * (top - camY)), pcz = fl(cz - sz * (top - camY));
        for (double y = top - dy; ; y -= dy) {
            boolean last = y <= lowest;
            if (last) y = lowest;
            int ncx = fl(cx - sx * (y - camY)), ncz = fl(cz - sz * (y - camY));
            // the cell the line is in now and the one it came from (it left that one somewhere below yPrev), and on a
            // diagonal step the two corner cells it may have cut through
            int h = hs.at(ncx, ncz);
            if (ncx != pcx || ncz != pcz) {
                h = Math.max(h, hs.at(pcx, pcz));
                if (ncx != pcx && ncz != pcz) h = Math.max(h, Math.max(hs.at(pcx, ncz), hs.at(ncx, pcz)));
            }
            if (h > y) {
                // landed on the top of the cell the line entered (exact), or hit the side of a wall: stop in the
                // free cell (at most one step early)
                int bottom = h <= yPrev ? h : (int) Math.ceil(yPrev);
                return Math.min(top, Math.max(lowest, bottom));
            }
            if (last) return lowest;
            yPrev = y;
            pcx = ncx;
            pcz = ncz;
        }
    }

    /**
     * Whether slanted rain reaches the point {@code (px, py, pz)}: nothing stands above the line back up the rain's
     * path (upwind as it rises) within {@code reach} blocks of height.
     */
    public static boolean reaches(Heights hs, double px, double py, double pz, double sx, double sz, double reach) {
        if (sx == 0.0 && sz == 0.0) return true;
        // Measure from the top of the splash's own column (as vanilla rain does): carpets, slabs, snow layers and
        // fluids put the splash below that column's heightmap top, and its own cell must never block it.
        int pcx = fl(px), pcz = fl(pz);
        py = Math.max(py, hs.at(pcx, pcz));
        double dy = step(sx, sz);
        for (double d = dy; d <= reach; d += dy) {
            int ncx = fl(px - sx * d), ncz = fl(pz - sz * d);
            int h = hs.at(ncx, ncz);
            if (ncx != pcx && ncz != pcz) h = Math.max(h, Math.max(hs.at(pcx, ncz), hs.at(ncx, pcz)));
            if (h > py + d) return false;
            pcx = ncx;
            pcz = ncz;
        }
        return true;
    }
}
