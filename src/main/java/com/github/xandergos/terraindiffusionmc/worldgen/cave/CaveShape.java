package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

/** Which points a piece of passage leaves open. */
final class CaveShape {
    /** How steep the floor rises from the ends of a narrow passage to its walls: as steep as the steepest that come down to it. */
    private static final double RISES = 0.8;

    private CaveShape() {
    }

    /** {lowest x, y, z, highest x, y, z} of what a piece can open. */
    static double[] box(Piece p) {
        double r = p.half() + 1, up = p.high() * 2 + 1, down = p.high() + p.slot() + 1;
        return new double[]{Math.min(p.ax(), p.bx()) - r, Math.min(p.ay(), p.by()) - down, Math.min(p.az(), p.bz()) - r,
                Math.max(p.ax(), p.bx()) + r, Math.max(p.ay(), p.by()) + up, Math.max(p.az(), p.bz()) + r};
    }

    /** Whether a piece is followed upwards, each height with its place, and not only along the ground. */
    static boolean steep(Piece p) {
        double fall = p.by() - p.ay(), flat = (p.bx() - p.ax()) * (p.bx() - p.ax()) + (p.bz() - p.az()) * (p.bz() - p.az());
        return p.kind() == CaveNet.Kind.SHAFT || p.kind() != CaveNet.Kind.ROOM && fall * fall > flat;
    }

    /** Distance (blocks), on the level, from the middle line beyond which a piece opens nothing. */
    static double wide(Piece p) {
        return Math.max(p.half(), 0.8) + 0.01;
    }

    /** Height of the middle line at the nearest place on it. */
    static double height(Piece p, double x, double z) {
        double dx = p.bx() - p.ax(), dz = p.bz() - p.az(), flat = dx * dx + dz * dz, t = flat == 0 ? 0 : Math.max(0, Math.min(1, ((x - p.ax()) * dx + (z - p.az()) * dz) / flat));
        return p.ay() + t * (p.by() - p.ay());
    }

    static boolean open(Piece p, double x, double y, double z) {
        return open(p, x, y, z, true);
    }

    /** @param both whether steep passages and gentle shafts are followed the other way too; only a check leaves it out */
    static boolean open(Piece p, double x, double y, double z, boolean both) {
        double fall = p.by() - p.ay(), flat = (p.bx() - p.ax()) * (p.bx() - p.ax()) + (p.bz() - p.az()) * (p.bz() - p.az());
        boolean shaft = p.kind() == CaveNet.Kind.SHAFT, room = p.kind() == CaveNet.Kind.ROOM;
        // along a steep piece each height has its place, along a gentle one each place its height
        if (shaft || both && !room && fall * fall > flat) {
            if (level(p, x, y, z)) return true;
            if (shaft && (!both || fall * fall >= flat)) return false;
        }
        return along(p, x, y, z);
    }

    private static boolean level(Piece p, double x, double y, double z) {
        double dy = p.by() - p.ay(), t = dy == 0 ? 0 : Math.max(0, Math.min(1, (y - p.ay()) / dy)), hx = x - p.ax() - t * (p.bx() - p.ax()), hz = z - p.az() - t * (p.bz() - p.az());
        return y > Math.min(p.ay(), p.by()) - 1 && y < Math.max(p.ay(), p.by()) + (p.kind() == CaveNet.Kind.SHAFT ? 1.5 : 1) && hx * hx + hz * hz < p.half() * p.half();
    }

    private static boolean along(Piece p, double x, double y, double z) {
        double dx = p.bx() - p.ax(), dy = p.by() - p.ay(), dz = p.bz() - p.az(), ex = x - p.ax(), ez = z - p.az();
        switch (p.kind()) {
            case ROOM -> {
                // a dome over the blocks that fell from it
                double u = (ex * ex + ez * ez) / (p.half() * p.half()), v = y - p.ay();
                return u < 1 && v > -0.45 * p.high() * (1 - u) - 1 && v < p.high() * Math.sqrt(1 - u);
            }
            default -> {
                double flat = dx * dx + dz * dz, t = flat == 0 ? 0 : Math.max(0, Math.min(1, (ex * dx + ez * dz) / flat));
                double hx = ex - t * dx, hz = ez - t * dz, h2 = hx * hx + hz * hz, v = y - p.ay() - t * dy;
                if (p.kind() == CaveNet.Kind.CANYON || p.kind() == CaveNet.Kind.CLEFT) {
                    if (h2 >= p.half() * p.half() || v <= -1.2 || v >= 2 * p.high() - 1.2) return false;
                    // where it begins and ends its floor rises to the walls: another one that comes down there from any side would end at a step
                    double l = Math.sqrt(flat), in = Math.min(t, 1 - t) * l, u = in / p.half();
                    if (u >= 1) return true;
                    double h = Math.sqrt(h2), up = RISES * h * (1 - u);
                    // (more so away from its middle where it sets out downwards: the one that comes down there may come from nearly the same
                    // side; of made-up windings with a canyon before and behind them 1 in 75 was shut without it, 1 in 400 with it)
                    if (h > 0.7 && t < 0.5 == dy < 0 && dy != 0) {
                        double steep = Math.min(1, Math.abs(dy) / l);
                        up = Math.min(up + 2 * steep * (h - 0.7) * (1 - u) * (1 + steep * u), RISES * (in + Math.sqrt(h2 + in * in)));
                    }
                    return v > -1.2 + up;
                }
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
