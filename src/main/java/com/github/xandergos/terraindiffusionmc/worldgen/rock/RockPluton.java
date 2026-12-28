package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * Melt that has cooled at depth: an upright column with a domed roof and a lobed outline, down to the bottom. The rock around it
 * is baked, less with distance. It took its room without pushing the rock aside (it melted and swallowed it).
 */
final class RockPluton extends RockEvent {
    final double cx, cz, roof, ax, az, a, b, dome, baking;
    private final double lobe, at1, at2;
    /** What its middle and its rim are made of. */
    final RockKind middle, rim;

    /**
     * @param shoulder height (m) up to which it is a column; its dome rises {@code dome} above that
     * @param a        half its length along {@code turn} (radians), {@code b} across
     */
    RockPluton(double age, long id, double cx, double cz, double turn, double a, double b, double shoulder, double dome, double baking, RockKind middle, RockKind rim, RockDice d) {
        super(age, id);
        this.cx = cx;
        this.cz = cz;
        ax = Math.cos(turn);
        az = Math.sin(turn);
        this.a = a;
        this.b = b;
        this.roof = shoulder;
        this.dome = dome;
        this.baking = baking;
        this.middle = middle;
        this.rim = rim;
        lobe = d.between(0.03, 0.09);
        at1 = d.next();
        at2 = d.next();
    }

    @Override
    boolean reaches(Box o) {
        double most = 1.2 * Math.max(a, b) + baking;
        return o.x0 <= cx + most && o.x1 >= cx - most && o.z0 <= cz + most && o.z1 >= cz - most && o.y0 <= roof + 1.2 * dome + baking;
    }

    /** Distance (m) from its surface, roughly, less than 0 inside; at least the baked zone's width where it does nothing. */
    double outside(double x, double y, double z) {
        double dx = x - cx, dz = z - cz, u = (dx * ax + dz * az) / a, v = (dz * ax - dx * az) / b, h = Math.max(0, (y - roof) / dome);
        if (Math.abs(u) > 1.12 + baking / a || Math.abs(v) > 1.12 + baking / b || h > 1.12 + baking / dome) return baking;
        double u1 = u + lobe * RockDice.wave(0.9 * v + at1), v1 = v + lobe * RockDice.wave(1.1 * u + at2);
        double k = Math.sqrt(u1 * u1 + v1 * v1 + h * h);
        if (k < 1e-6) return -Math.min(b, dome);
        return (k - 1) * k / Math.sqrt(u1 * u1 / (a * a) + v1 * v1 / (b * b) + h * h / (dome * dome));
    }

    @Override
    boolean undo(RockWalk w) {
        double d = outside(w.x, w.y, w.z);
        if (d >= baking) return false;
        if (d <= 0) {
            w.inPart = d > -0.12 * b ? 1 : 0;
            return true;
        }
        double t = 1 - d / baking;
        if (t > w.baked) {
            w.baked = t;
            w.bakedAge = age;
        }
        return false;
    }

    RockKind kind(int part) {
        return part == 0 ? middle : rim;
    }
}
