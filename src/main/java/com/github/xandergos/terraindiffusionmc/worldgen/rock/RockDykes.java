package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/** A swarm of dykes: upright, nearly parallel sheets of dolerite that filled cracks. Their width is left out of the way back. */
final class RockDykes extends RockEvent {
    /** Mean distance between two (m). */
    final double apart;
    final double cx, cz, nx, nz, halfLength, halfWidth;
    private final long seed;

    RockDykes(double age, long id, double cx, double cz, double strike, double halfLength, double halfWidth, double apart, long seed) {
        super(age, id);
        this.cx = cx;
        this.cz = cz;
        nx = -Math.sin(strike);
        nz = Math.cos(strike);
        this.halfLength = halfLength;
        this.halfWidth = halfWidth;
        this.apart = apart;
        this.seed = seed;
    }

    @Override
    boolean reaches(Box b) {
        return Math.abs(b.middle(nx, 0, nz) - cx * nx - cz * nz) - b.half(nx, 0, nz) < halfWidth + 200
                && Math.abs(b.middle(nz, 0, -nx) - cx * nz + cz * nx) - b.half(nz, 0, -nx) < halfLength;
    }

    /** Whether a box (middle and half widths: x, y, z, hx, hy, hz) has nothing to do with any of its dykes, for certain. */
    boolean misses(double[] o) {
        double dx = o[0] - cx, dz = o[2] - cz, g = dx * nx + dz * nz, t = dx * nz - dz * nx, hg = Math.abs(nx) * o[3] + Math.abs(nz) * o[5], ht = Math.abs(nz) * o[3] + Math.abs(nx) * o[5];
        if (Math.abs(g) - hg >= halfWidth || Math.abs(t) - ht >= halfLength) return true;
        // (the waves are at most 8 steep)
        double at = g + 90 * RockDice.wave(t / 21_000), off = hg + 720 * ht / 21_000 + 1e-6;
        int k1 = (int) Math.floor((at + off) / apart);
        for (int k = (int) Math.floor((at - off) / apart); k <= k1; k++) {
            long h = RockDice.mix(seed + k);
            if (Math.abs(at - middle(k, h)) - off < thick(h) && Math.abs(t - along(h)) - ht < reach(h)) return false;
        }
        return true;
    }

    private double middle(int k, long h) {
        return (k + 0.5 + 0.3 * (RockDice.unit(h) * 2 - 1)) * apart;
    }

    private static double thick(long h) {
        return 1.5 + 22 * Math.pow(RockDice.unit(RockDice.mix(h + 1)), 3);
    }

    /** Where along the swarm its middle lies, and half its length. */
    private double along(long h) {
        return (RockDice.unit(RockDice.mix(h + 2)) - 0.5) * 1.2 * halfLength;
    }

    private double reach(long h) {
        return (0.15 + 0.5 * RockDice.unit(RockDice.mix(h + 3))) * halfLength;
    }

    @Override
    boolean undo(RockWalk w) {
        double dx = w.x - cx, dz = w.z - cz, g = dx * nx + dz * nz, t = dx * nz - dz * nx;
        if (Math.abs(g) >= halfWidth || Math.abs(t) >= halfLength) return false;
        int k = (int) Math.floor((g + 90 * RockDice.wave(t / 21_000)) / apart);
        long h = RockDice.mix(seed + k);
        double at = middle(k, h), thick = thick(h), e = (t - along(h)) / reach(h);
        if (e * e >= 1) return false;
        double d = Math.abs(g + 90 * RockDice.wave(t / 21_000) - at) - 0.5 * thick * Math.sqrt(1 - e * e);
        if (d <= 0) {
            w.inPart = k;
            return true;
        }
        double bake = 0.5 * thick;
        if (d < bake && 1 - d / bake > w.baked) {
            w.baked = 1 - d / bake;
            w.bakedAge = age;
        }
        return false;
    }
}
