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

    /**
     * What it does to a box (middle and half widths: x, y, z, hx, hy, hz): 0 or 1 all of it is that part of it, 2 it is outside,
     * -1 not certain. Outside, {@code heat} (least and most) is raised by how much it bakes the box.
     */
    int side(double[] o, double[] heat) {
        double dx = o[0] - cx, dz = o[2] - cz, hu = (Math.abs(ax) * o[3] + Math.abs(az) * o[5]) / a, hv = (Math.abs(az) * o[3] + Math.abs(ax) * o[5]) / b;
        double u = (dx * ax + dz * az) / a, v = (dz * ax - dx * az) / b, y0 = Math.max(0, (o[1] - o[4] - roof) / dome), y1 = Math.max(0, (o[1] + o[4] - roof) / dome);
        // (the waves bend by at most 32)
        double tu = 0.9 * v + at1, tv = 1.1 * u + at2, mu = Math.abs(u + lobe * RockDice.wave(tu)), mv = Math.abs(v + lobe * RockDice.wave(tv));
        double eu = hu + lobe * (0.9 * Math.abs(RockDice.waveSlope(tu)) * hv + 16 * 0.81 * hv * hv), ev = hv + lobe * (1.1 * Math.abs(RockDice.waveSlope(tv)) * hu + 16 * 1.21 * hu * hu);
        double u0 = Math.max(0, mu - eu), u1 = mu + eu, v0 = Math.max(0, mv - ev), v1 = mv + ev;
        double low = Math.sqrt(u0 * u0 + v0 * v0 + y0 * y0), high = Math.sqrt(u1 * u1 + v1 * v1 + y1 * y1);
        // As in outside(): (k - 1) times a ratio. In the squares of u, v and h that ratio's square is one straight line over another, so
        // it is least and greatest at corners of the box.
        double least = Double.POSITIVE_INFINITY, most = 0;
        for (int c = 0; c < 8; c++) {
            double p = (c & 1) == 0 ? u0 * u0 : u1 * u1, q = (c & 2) == 0 ? v0 * v0 : v1 * v1, t = (c & 4) == 0 ? y0 * y0 : y1 * y1, all = p + q + t;
            if (all < 1e-18) continue;
            double ratio = all / (p / (a * a) + q / (b * b) + t / (dome * dome));
            least = Math.min(least, ratio);
            most = Math.max(most, ratio);
        }
        least = Math.sqrt(least);
        most = Math.sqrt(most);
        if (low <= 1 + 1e-9) {
            if (high >= 1 - 1e-9) return -1;
            return (high - 1) * least < -0.12 * b - 1e-6 ? 0 : (low - 1) * most > -0.12 * b + 1e-6 ? 1 : -1;
        }
        double near = (low - 1) * least, far = (high - 1) * most;
        // (far out along one axis it does nothing at all)
        boolean beyond = Math.abs(u) + hu > 1.12 + baking / a || Math.abs(v) + hv > 1.12 + baking / b || y1 > 1.12 + baking / dome;
        heat[0] = Math.max(heat[0], beyond ? 0 : 1 - far / baking);
        heat[1] = Math.max(heat[1], 1 - near / baking + 1e-9);
        return 2;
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
