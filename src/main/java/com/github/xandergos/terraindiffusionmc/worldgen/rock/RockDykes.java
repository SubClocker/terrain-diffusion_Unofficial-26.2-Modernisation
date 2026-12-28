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

    @Override
    boolean undo(RockWalk w) {
        double dx = w.x - cx, dz = w.z - cz, g = dx * nx + dz * nz, t = dx * nz - dz * nx;
        if (Math.abs(g) >= halfWidth || Math.abs(t) >= halfLength) return false;
        int k = (int) Math.floor((g + 90 * RockDice.wave(t / 21_000)) / apart);
        long h = RockDice.mix(seed + k);
        double at = (k + 0.5 + 0.3 * (RockDice.unit(h) * 2 - 1)) * apart, thick = 1.5 + 22 * Math.pow(RockDice.unit(RockDice.mix(h + 1)), 3);
        double middle = (RockDice.unit(RockDice.mix(h + 2)) - 0.5) * 1.2 * halfLength, reach = (0.15 + 0.5 * RockDice.unit(RockDice.mix(h + 3))) * halfLength;
        double e = (t - middle) / reach;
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
