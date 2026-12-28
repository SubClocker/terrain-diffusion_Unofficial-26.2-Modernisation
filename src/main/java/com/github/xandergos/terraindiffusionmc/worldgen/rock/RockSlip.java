package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * A fault: rock on both sides of a surface moved along it, most in the middle, not at all at the ends nor further from it than its
 * reach. The frame (distance from the surface, place along the strike) and the way the movement dies out to the ends,
 * {@code x^4 - 2 x^2 + 1}, are those of the faults in LoopStructural (MIT licence, version 1.13.0). There points are walked back
 * in steps; here all of them move in one straight direction that lies in the surface, so neither coordinate changes on the way
 * and the way back is exact. For the same reason the movement keeps every volume.
 *
 * <p>The surface undulates along the strike and is straight along the movement, like the grooves on real faults.
 */
final class RockSlip extends RockEvent implements RockFault {
    /** Broken rock is one part in this many of the movement thick (real ones: some 30 to 1000, general knowledge). */
    private static final double CORE = 100;

    final Kind kind;
    /** Middle; normal towards the hanging wall; way of the hanging wall; strike. All unit vectors in x, y, z. */
    final double cx, cy, cz, nx, ny, nz, sx, sy, sz, tx, tz;
    /** Half its length, how far from it the rock still moved, the movement in its middle, the hanging wall's part of that (m, 0..1). */
    final double half, reach, slip, upper;
    private final double bend, waves, turn;

    /**
     * @param strike direction (radians, from east towards south) of its line; it falls to the right of it
     * @param dip    radians
     */
    RockSlip(double age, long id, Kind kind, double cx, double cy, double cz, double strike, double dip, double half, double reach, double slip, double upper,
             double bend, double waves, double turn) {
        super(age, id);
        this.kind = kind;
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        tx = Math.cos(strike);
        tz = Math.sin(strike);
        double hx = -tz, hz = tx, sin = Math.sin(dip), cos = Math.cos(dip), way = kind == Kind.THRUST ? -1 : 1;
        nx = sin * hx;
        ny = cos;
        nz = sin * hz;
        sx = way * cos * hx;
        sy = -way * sin;
        sz = way * cos * hz;
        this.half = half;
        this.reach = reach;
        this.slip = slip;
        this.upper = upper;
        this.bend = bend;
        this.waves = waves;
        this.turn = turn;
    }

    /** Place along the strike, -1 .. 1 between its ends. */
    double along(double x, double z) {
        return ((x - cx) * tx + (z - cz) * tz) / half;
    }

    private double across(double x, double y, double z, double q) {
        return (x - cx) * nx + (y - cy) * ny + (z - cz) * nz - bend * RockDice.wave(waves * q + turn);
    }

    /** How far the rock moved here (m), less than 0 below the fault. */
    double moved(double g, double q) {
        double e = 1 - q * q, c = 1 - Math.abs(g) / reach;
        return e <= 0 || c <= 0 ? 0 : slip * e * e * c * c * (g > 0 ? upper : upper - 1);
    }

    @Override
    boolean reaches(Box b) {
        if (Math.abs(b.middle(tx, 0, tz) - cx * tx - cz * tz) - b.half(tx, 0, tz) >= half) return false;
        if (Math.abs(b.middle(nx, ny, nz) - cx * nx - cy * ny - cz * nz) - b.half(nx, ny, nz) >= reach + bend) return false;
        b.grow(slip * Math.hypot(sx, sz), slip * Math.abs(sy));
        return true;
    }

    /** As {@link #reaches}, for a small box: it is grown only by what the fault can really move it. */
    boolean carries(Box b) {
        double x = 0.5 * (b.x0 + b.x1), y = 0.5 * (b.y0 + b.y1), z = 0.5 * (b.z0 + b.z1), wide = b.half(tx, 0, tz) / half, at = along(x, z), q0 = Math.max(0, Math.abs(at) - wide), q1 = Math.abs(at) + wide;
        if (q0 >= 1) return false;
        double g = across(x, y, z, at), off = b.half(nx, ny, nz) + Math.min(2, 8 * waves * wide) * bend + 1e-6, r0 = Math.max(0, Math.abs(g) - off), r1 = Math.abs(g) + off;
        if (r0 >= reach) return false;
        double most = slip * (1 - q0 * q0) * (1 - q0 * q0) * (1 - r0 / reach) * (1 - r0 / reach), least = q1 >= 1 || r1 >= reach ? 0 : slip * (1 - q1 * q1) * (1 - q1 * q1) * (1 - r1 / reach) * (1 - r1 / reach);
        double d0 = r0 <= 0 ? (upper - 1) * most : g > 0 ? upper * least : (upper - 1) * most, d1 = r0 <= 0 ? upper * most : g > 0 ? upper * most : (upper - 1) * least;
        b.x0 -= Math.max(d0 * sx, d1 * sx) + 1e-3;
        b.x1 -= Math.min(d0 * sx, d1 * sx) - 1e-3;
        b.y0 -= Math.max(d0 * sy, d1 * sy) + 1e-3;
        b.y1 -= Math.min(d0 * sy, d1 * sy) - 1e-3;
        b.z0 -= Math.max(d0 * sz, d1 * sz) + 1e-3;
        b.z1 -= Math.min(d0 * sz, d1 * sz) - 1e-3;
        return true;
    }

    /** Whether its surface may cross a box. */
    boolean crosses(Box b) {
        return Math.abs(b.middle(tx, 0, tz) - cx * tx - cz * tz) - b.half(tx, 0, tz) < half
                && Math.abs(b.middle(nx, ny, nz) - cx * nx - cy * ny - cz * nz) - b.half(nx, ny, nz) <= bend;
    }

    /**
     * Moves a box (middle and half widths: x, y, z, hx, hy, hz) back so far that every point of it is in it still, wherever it
     * came from. False if the fault goes through it or has crushed some of it.
     */
    boolean undo(double[] b) {
        double wide = Math.abs(tx) * b[3] + Math.abs(tz) * b[5], q = Math.abs(along(b[0], b[2])), q0 = Math.max(0, q - wide / half), q1 = q + wide / half;
        if (q0 >= 1) return true;
        // (its waves along the strike are at most 8 steep)
        double g = across(b[0], b[1], b[2], along(b[0], b[2])), off = Math.abs(nx) * b[3] + Math.abs(ny) * b[4] + Math.abs(nz) * b[5] + bend * 8 * waves * wide / half + 1e-6, r0 = Math.abs(g) - off,
                r1 = Math.abs(g) + off;
        if (r0 >= reach) return true;
        double most = slip * (1 - q0 * q0) * (1 - q0 * q0);
        if (r0 <= Math.min(25, most / CORE)) return false;
        double c0 = 1 - r0 / reach, c1 = Math.max(0, 1 - r1 / reach), e1 = Math.max(0, 1 - q1 * q1), side = g > 0 ? upper : upper - 1;
        double far = side * most * c0 * c0, near = side * slip * e1 * e1 * c1 * c1, d = 0.5 * (far + near), more = 0.5 * Math.abs(far - near) + 1e-6;
        b[0] -= d * sx;
        b[1] -= d * sy;
        b[2] -= d * sz;
        b[3] += more * Math.abs(sx);
        b[4] += more * Math.abs(sy);
        b[5] += more * Math.abs(sz);
        return true;
    }

    @Override
    boolean undo(RockWalk w) {
        double q = along(w.x, w.z), e = 1 - q * q;
        if (e <= 0) return false;
        double g = across(w.x, w.y, w.z, q), r = Math.abs(g), c = 1 - r / reach;
        if (c <= 0) return false;
        double here = slip * e * e, d = here * c * c * (g > 0 ? upper : upper - 1);
        if (r < w.faultDistance && here > 1) {
            w.faultDistance = r;
            w.fault = this;
        }
        // the shattered zone is some ten times as wide as the core
        double core = Math.min(25, here / CORE), zone = 3 + 10 * core;
        if (r < 8 * zone) {
            w.broken = Math.max(w.broken, Math.min(1, here / 20) * Math.exp(-r / zone));
            if (r < 0.5 * core && here > 1) w.crushed = true;   // (what is not told as a fault has no crushed rock either)
        }
        if (w.keep) {
            double[] k = w.kept;
            int o = w.moves * 8;
            double side = g > 0 ? upper : upper - 1, dg = -2 * here * c * side * Math.signum(g) / reach, dq = -4 * q * e * slip * c * c * side / half;
            // slope of the movement: along the normal, along the strike (the undulation turns the normal a little)
            k[o] = dg;
            k[o + 1] = dq - dg * bend * waves / half * RockDice.waveSlope(waves * q + turn);
        }
        w.moved[w.moves++] = this;
        w.x -= d * sx;
        w.y -= d * sy;
        w.z -= d * sz;
        return false;
    }

    @Override
    void forward(double[] k, int o, double[] n) {
        double f = n[0] * sx + n[1] * sy + n[2] * sz, a = f * k[o], b = f * k[o + 1];
        n[0] -= a * nx + b * tx;
        n[1] -= a * ny;
        n[2] -= a * nz + b * tz;
    }

    // ---- RockFault
    @Override
    public Kind kind() {
        return kind;
    }

    @Override
    public double slip() {
        return slip;
    }

    @Override
    public double age() {
        return age;
    }

    @Override
    public double distance(double x, double y, double z) {
        return across(x, y, z, Math.max(-1, Math.min(1, along(x, z))));
    }

    @Override
    public void normal(double x, double y, double z, double[] out) {
        double q = along(x, z), b = Math.abs(q) < 1 ? bend * waves / half * RockDice.waveSlope(waves * q + turn) : 0;
        double ax = nx - b * tx, az = nz - b * tz, l = Math.sqrt(ax * ax + ny * ny + az * az);
        out[0] = ax / l;
        out[1] = ny / l;
        out[2] = az / l;
    }

    @Override
    public double[] trace(double y) {
        int n = (int) Math.min(200, Math.max(2, Math.ceil(2 * half / 200)));
        double[] line = new double[2 * n + 2];
        double sin2 = nx * nx + nz * nz;
        for (int i = 0; i <= n; i++) {
            double q = 2.0 * i / n - 1, o = (bend * RockDice.wave(waves * q + turn) - (y - cy) * ny) / sin2;
            line[2 * i] = cx + q * half * tx + o * nx;
            line[2 * i + 1] = cz + q * half * tz + o * nz;
        }
        return line;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof RockSlip s && s.id == id && s.age == age;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(id);
    }
}
