package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

/** Which points a piece of passage leaves open. */
final class CaveShape {
    private CaveShape() {
    }

    /** {lowest x, y, z, highest x, y, z} of what a piece can open. */
    static double[] box(Piece p) {
        double r = p.half() + 1, up = p.high() * 2 + 1, down = p.high() + p.slot() + 1;
        return new double[]{Math.min(p.ax(), p.bx()) - r, Math.min(p.ay(), p.by()) - down, Math.min(p.az(), p.bz()) - r,
                Math.max(p.ax(), p.bx()) + r, Math.max(p.ay(), p.by()) + up, Math.max(p.az(), p.bz()) + r};
    }

    static boolean open(Piece p, double x, double y, double z) {
        double dx = p.bx() - p.ax(), dy = p.by() - p.ay(), dz = p.bz() - p.az(), ex = x - p.ax(), ez = z - p.az();
        switch (p.kind()) {
            case ROOM -> {
                // a dome over the blocks that fell from it
                double u = (ex * ex + ez * ez) / (p.half() * p.half()), v = y - p.ay();
                return u < 1 && v > -0.45 * p.high() * (1 - u) - 1 && v < p.high() * Math.sqrt(1 - u);
            }
            case SHAFT -> {
                double t = dy == 0 ? 0 : Math.max(0, Math.min(1, (y - p.ay()) / dy)), hx = ex - t * dx, hz = ez - t * dz;
                return y > Math.min(p.ay(), p.by()) - 1 && y < Math.max(p.ay(), p.by()) + 1.5 && hx * hx + hz * hz < p.half() * p.half();
            }
            default -> {
                double flat = dx * dx + dz * dz, t = flat == 0 ? 0 : Math.max(0, Math.min(1, (ex * dx + ez * dz) / flat));
                double hx = ex - t * dx, hz = ez - t * dz, h2 = hx * hx + hz * hz, v = y - p.ay() - t * dy;
                if (p.kind() == CaveNet.Kind.CANYON || p.kind() == CaveNet.Kind.CLEFT) return h2 < p.half() * p.half() && v > -1.2 && v < 2 * p.high() - 1.2;
                if (p.kind() == CaveNet.Kind.MOUTH || p.kind() == CaveNet.Kind.STREAM) return v > -1.2 && h2 / (p.half() * p.half()) + v * v / (p.high() * p.high()) < 1;
                if (h2 / (p.half() * p.half()) + v * v / (p.high() * p.high()) < 1) return true;
                double s = Math.max(0.8, 0.35 * p.half());
                return p.slot() > 0 && h2 < s * s && v <= 0 && v > -p.high() - p.slot();
            }
        }
    }

    /** Distance (blocks), on the level, from the middle line of a piece. */
    static double aside(Piece p, double x, double z) {
        double dx = p.bx() - p.ax(), dz = p.bz() - p.az(), ex = x - p.ax(), ez = z - p.az(), flat = dx * dx + dz * dz;
        double t = flat == 0 ? 0 : Math.max(0, Math.min(1, (ex * dx + ez * dz) / flat)), hx = ex - t * dx, hz = ez - t * dz;
        return Math.sqrt(hx * hx + hz * hz);
    }

    /** Height up to which the blocks lie that fell from the roof of a room, highest in its middle. */
    static double pile(Piece p, int x, int z, long seed) {
        double ex = x + 0.5 - p.ax(), ez = z + 0.5 - p.az(), u = Math.min(1, (ex * ex + ez * ez) / (p.half() * p.half()));
        double big = CavePlan.unit(seed + Math.floorDiv(x, 3) * 0x4CF5AD43L + Math.floorDiv(z, 3) * 0x2745937FL), small = CavePlan.unit(seed + Math.floorDiv(x, 2) * 0x38B34AE5L + Math.floorDiv(z, 2) * 0x21F0AAADL);
        return p.ay() - 0.45 * p.high() * (1 - u) - 1 + p.high() * (0.1 + (0.3 + 0.35 * (1 - u)) * (0.65 * big + 0.35 * small));
    }
}
