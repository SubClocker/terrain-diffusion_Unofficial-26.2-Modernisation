package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * A belt of folds. In the upright cut across the belt one bed, the leading one, is a line of straight limbs joined by arcs of
 * circles; every other bed runs at the same distance from it all along, as beds do that slide on each other while they are bent
 * (parallel folds, drawn like that by hand since Busk's arc method; general knowledge). So the way back is a distance: how far
 * the point lies from the leading bed is its height above it before, and the nearest place on that bed, measured along the bed
 * between two turning points, is where it lay across the belt.
 *
 * <p>From this follows what real folds do as well: a bed keeps its thickness on the limbs; the core of a fold, further in than
 * the arc's centre, is a sharp crest without any arc; far above and below the folds grow flat and die out.
 *
 * <p>Along the belt the folds rise and sink and leave off. Their cut is worked out every {@value #STEP} m and spread between.
 */
final class RockFolds extends RockEvent {
    static final int STEP = 1024;
    /** Limbs flatter than this are flat (radians); beyond the outermost folds the ground is still (m). */
    private static final double FLAT = 1e-7, EDGE = 3000;
    private static final int W = 14;
    /** Numbers of a half wave: first turning point, first limb's direction and length, arc's centre and radius ... */
    private static final int A = 0, D1U = 1, D1Y = 2, L1 = 3, CU = 4, CY = 5, R = 6, B = 7, D2U = 8, D2Y = 9, L2 = 10, UP = 11, STRETCH = 12, OUT = 13;

    final double cx, cz, ux, uz, vx, vz, halfLength, level, first, last;
    /** Turning points across the belt (m), steepness of the limb there (radians), roundness of the arcs (0..1). */
    private final double[] a, steep, sway, swayAt, fade, fadeAt;
    private final double round, longest, high;
    private final AtomicReferenceArray<double[]> cuts;

    /**
     * @param steep two limbs of a fold must not come to 120 degrees together, or it is higher than wide
     * @param along direction of the belt (radians, from east towards south)
     * @param level height (m) of the leading bed before
     * @param d     dice for how the single folds run
     */
    RockFolds(double age, long id, double cx, double cz, double along, boolean right, double halfLength, double level, double[] a, double[] steep, double round, RockDice d) {
        super(age, id);
        this.cx = cx;
        this.cz = cz;
        vx = Math.cos(along);
        vz = Math.sin(along);
        ux = right ? -vz : vz;
        uz = right ? vx : -vx;
        int nodes = (int) Math.ceil(halfLength / STEP);
        this.halfLength = nodes * (double) STEP;
        this.level = level;
        this.a = a;
        this.steep = steep;
        this.round = round;
        int n = a.length;
        first = a[0] - EDGE;
        last = a[n - 1] + EDGE;
        sway = new double[n];
        swayAt = new double[n];
        fade = new double[n];
        fadeAt = new double[n];
        double most = 0;
        for (int i = 0; i < n; i++) {
            // (a fold sways by a tenth of its width over 40 km and more, and is five to ten times as long as wide)
            sway[i] = i == 0 || i == n - 1 ? 0 : 0.1 * Math.min(a[i] - a[i - 1], a[i + 1] - a[i]);
            swayAt[i] = d.next();
            // (both limbs of an arch leave off together)
            fade[i] = (i & 1) == 0 ? 1 / (d.between(32, 80) * 1000) : fade[i - 1];
            fadeAt[i] = (i & 1) == 0 ? d.next() : fadeAt[i - 1];
            if (i > 0) most = Math.max(most, a[i] - a[i - 1]);
        }
        longest = most;
        double top = 0;
        for (int i = 0; i + 1 < n; i++) top = Math.max(top, 1.2 * (a[i + 1] - a[i]) * Math.sin(steep[i]) * Math.sin(steep[i + 1]) / Math.sin(steep[i] + steep[i + 1]));
        high = top;
        cuts = new AtomicReferenceArray<>(2 * nodes + 1);
    }

    @Override
    int rank() {
        return 2;
    }

    int folds() {
        return a.length;
    }

    /** How steep the limb at a turning point is (radians), and where that point is across the belt (m). */
    double steep(int i) {
        return steep[i];
    }

    /** The same at a node along the belt. */
    double steep(int node, int i) {
        double[] c = cut(node);
        return i * W < c.length ? Math.atan2(Math.abs(c[i * W + D1Y]), c[i * W + D1U]) : Math.atan2(Math.abs(c[(i - 1) * W + D2Y]), c[(i - 1) * W + D2U]);
    }

    double turning(int i) {
        return a[i];
    }

    double longest() {
        return longest;
    }

    @Override
    boolean reaches(Box b) {
        double v = b.middle(vx, 0, vz) - cx * vx - cz * vz, u = b.middle(ux, 0, uz) - cx * ux - cz * uz, hu = b.half(ux, 0, uz);
        if (Math.abs(v) - b.half(vx, 0, vz) >= halfLength || u - hu >= last || u + hu <= first) return false;
        // The nearest place on a line between heights -high and high is no further aside than 2 sqrt(y high) + high from a point at
        // height y, and has come from within its own half wave.
        double y = Math.max(Math.abs(b.y0 - level), Math.abs(b.y1 - level));
        b.grow(2 * Math.sqrt(y * high) + high + 0.7 * longest, high);
        return true;
    }

    /** The cut across the belt at a node along it: {@value #W} numbers per half wave. */
    double[] cut(int node) {
        double[] c = cuts.getAcquire(node);
        if (c == null) cuts.setRelease(node, c = make(node));
        return c;
    }

    private double[] make(int node) {
        int n = a.length;
        double v = node * (double) STEP - halfLength, end = 1 - Math.abs(v) / halfLength, all = RockSource.ramp(0, 0.45, end);
        double[] p = new double[n], t = new double[n], c = new double[(n - 1) * W];
        for (int i = 0; i < n; i++) {
            p[i] = a[i] + sway[i] * RockDice.wave(v / 45_000 + swayAt[i]);
            double low = 0.5 - 0.5 * RockDice.wave(v * fade[i] + fadeAt[i]);
            t[i] = Math.max(FLAT, steep[i] * all * (1 - low * low * low * low));
        }
        for (int i = 0; i + 1 < n; i++) {
            int o = i * W;
            double up = (i & 1) == 0 ? 1 : -1, l = p[i + 1] - p[i], s1 = Math.sin(t[i]), c1 = Math.cos(t[i]), s2 = Math.sin(t[i + 1]), c2 = Math.cos(t[i + 1]);
            double turn = t[i] + t[i + 1], sin = Math.sin(turn), to = l * s2 / sin, back = l * s1 / sin, cutOff = round * Math.min(to, back), r = cutOff / Math.tan(0.5 * turn);
            c[o + A] = p[i];
            c[o + D1U] = c1;
            c[o + D1Y] = up * s1;
            c[o + L1] = to - cutOff;
            c[o + CU] = p[i] + (to - cutOff) * c1 + r * s1;
            c[o + CY] = up * ((to - cutOff) * s1 - r * c1);
            c[o + R] = r;
            c[o + B] = p[i + 1];
            c[o + D2U] = c2;
            c[o + D2Y] = -up * s2;
            c[o + L2] = back - cutOff;
            c[o + UP] = up;
            c[o + STRETCH] = l / (to + back - 2 * cutOff + r * turn);
            // how far limbs that lean over reach out of the space between their turning points
            c[o + OUT] = Math.max(0, Math.max(-to * c1, -back * c2));
        }
        return c;
    }

    @Override
    boolean undo(RockWalk w) {
        double dx = w.x - cx, dz = w.z - cz, v = dx * vx + dz * vz;
        if (Math.abs(v) >= halfLength) return false;
        double u = dx * ux + dz * uz;
        if (u <= first || u >= last) return false;
        double y = w.y - level, at = (v + halfLength) / STEP;
        int node = (int) at;
        at -= node;
        double[] near = w.near;
        nearest(cut(node), u, y, near, w.keep);
        double s0 = near[0], p0 = near[1], a0 = near[2], b0 = near[3], c0 = near[4];
        nearest(cut(node + 1), u, y, near, w.keep);
        double s = s0 + at * (near[0] - s0), p = p0 + at * (near[1] - p0);
        // In the core of a fold the nearest place may be on one limb in one cut and on the other limb in the next: no place
        // between them is meant, so the nearer cut's holds.
        boolean apart = Math.abs(near[1] - p0) > 0.2 * longest, second = at >= 0.5;
        if (apart) p = second ? near[1] : p0;
        if (w.keep) {
            double[] k = w.kept;
            int o = w.moves * 8;
            // slopes of the height above the leading bed, then of the place along it: across, up, along the belt
            k[o] = a0 + at * (near[2] - a0);
            k[o + 1] = b0 + at * (near[3] - b0);
            k[o + 2] = (near[0] - s0) / STEP;
            k[o + 3] = c0 * b0 + at * (near[4] * near[3] - c0 * b0);
            k[o + 4] = -c0 * a0 - at * (near[4] * near[2] - c0 * a0);
            k[o + 5] = (near[1] - p0) / STEP;
            if (apart) {
                k[o + 3] = second ? near[4] * near[3] : c0 * b0;
                k[o + 4] = second ? -near[4] * near[2] : -c0 * a0;
                k[o + 5] = 0;
            }
        }
        w.moved[w.moves++] = this;
        double go = p - u;
        w.x += go * ux;
        w.z += go * uz;
        w.y = level + s;
        return false;
    }

    /**
     * The nearest place on the leading bed. Into {@code out}: how far the point lies above it, the place across the belt
     * before; and if {@code planes}, the bed's normal there (across, up) and how much a step along the bed is there in the
     * place before.
     */
    void nearest(double[] c, double u, double y, double[] out, boolean planes) {
        int n = c.length / W, i;
        // the half wave the point stands over
        if (u < c[A]) i = -1;
        else if (u >= c[(n - 1) * W + B]) i = n;
        else {
            i = (int) ((u - c[A]) / (c[(n - 1) * W + B] - c[A]) * n);
            while (i > 0 && u < c[i * W + A]) i--;
            while (i < n - 1 && u >= c[i * W + B]) i++;
        }
        double best = Double.POSITIVE_INFINITY, s = 0;
        int which = 0, part = 0;
        for (int step = 0; step < 7; step++) {
            int h = i + ((step & 1) == 0 ? step >> 1 : -(step + 1 >> 1));   // 0, -1, 1, -2, 2, -3, 3
            if (h < -1 || h > n) continue;
            if (h == -1 || h == n) {
                // The flat ground beside the belt. The outermost limb meets it at a slight angle, not in an arc: over or under that
                // corner it is the corner that is nearest.
                double e = Math.max(0, h < 0 ? u - c[A] : c[(n - 1) * W + B] - u), d = e == 0 ? Math.abs(y) : Math.sqrt(e * e + y * y);
                if (d < best) {
                    best = d;
                    s = y < 0 ? -d : d;
                    which = h;
                }
                continue;
            }
            int o = h * W;
            double away = h < i ? u - c[o + B] : h > i ? c[o + A] - u : 0;
            if (away - c[o + OUT] >= best) continue;
            double du = u - c[o + A], l = du * c[o + D1U] + y * c[o + D1Y];
            if (l >= 0 && l <= c[o + L1]) {
                double d = y * c[o + D1U] - du * c[o + D1Y];
                if (Math.abs(d) < best) {
                    best = Math.abs(d);
                    s = d;
                    which = h;
                    part = 0;
                }
            }
            double wu = u - c[o + CU], wy = y - c[o + CY];
            // between the normals (-dy, du) of its two limbs?
            if (-c[o + D1Y] * wy - c[o + D1U] * wu <= 0 && -c[o + D2Y] * wy - c[o + D2U] * wu >= 0) {
                double d = c[o + UP] * (Math.sqrt(wu * wu + wy * wy) - c[o + R]);
                if (Math.abs(d) < best) {
                    best = Math.abs(d);
                    s = d;
                    which = h;
                    part = 1;
                }
            }
            double eu = u - c[o + B];
            l = eu * c[o + D2U] + y * c[o + D2Y];
            if (l <= 0 && l >= -c[o + L2]) {
                double d = y * c[o + D2U] - eu * c[o + D2Y];
                if (Math.abs(d) < best) {
                    best = Math.abs(d);
                    s = d;
                    which = h;
                    part = 2;
                }
            }
        }
        out[0] = s;
        if (which == -1 || which == n) {
            out[1] = which < 0 ? Math.min(u, c[A]) : Math.max(u, c[(n - 1) * W + B]);
            if (planes) {
                out[2] = s == 0 ? 0 : (u - out[1]) / s;
                out[3] = s == 0 ? 1 : y / s;
                out[4] = 1;
            }
            return;
        }
        int o = which * W;
        double k = c[o + STRETCH];
        if (part == 0) {
            out[1] = c[o + A] + k * ((u - c[o + A]) * c[o + D1U] + y * c[o + D1Y]);
            if (planes) {
                out[2] = -c[o + D1Y];
                out[3] = c[o + D1U];
                out[4] = k;
            }
        } else if (part == 2) {
            out[1] = c[o + B] + k * ((u - c[o + B]) * c[o + D2U] + y * c[o + D2Y]);
            if (planes) {
                out[2] = -c[o + D2Y];
                out[3] = c[o + D2U];
                out[4] = k;
            }
        } else {
            double wu = u - c[o + CU], wy = y - c[o + CY], r = Math.sqrt(wu * wu + wy * wy), up = c[o + UP], eu = up * wu / r, ey = up * wy / r;
            double d1u = c[o + D1U], d1y = c[o + D1Y], cos = -d1y * eu + d1u * ey, sin = Math.abs(d1u * eu + d1y * ey);
            double turn = 2 * Math.atan(sin / (1 + cos));
            out[1] = c[o + A] + k * (c[o + L1] + c[o + R] * turn);
            if (planes) {
                out[2] = eu;
                out[3] = ey;
                out[4] = k * c[o + R] / r;
            }
        }
    }

    @Override
    void forward(double[] k, int o, double[] n) {
        double across = n[0] * ux + n[2] * uz, along = n[0] * vx + n[2] * vz, up = n[1];
        double u = up * k[o] + across * k[o + 3], v = up * k[o + 2] + across * k[o + 5] + along;
        n[1] = up * k[o + 1] + across * k[o + 4];
        n[0] = u * ux + v * vx;
        n[2] = u * uz + v * vz;
    }
}
